package resonate.audio;

import resonate.geo.*;
import java.util.Arrays;

/**
 * One emitter. Mono samples enter the delay line only once; each path reads at a
 * different delay. Coordinates and room metrics arrive via immutable snapshots.
 * Preallocated on the producer thread, not in the real-time render loop.
 */
public final class Voice {
    public final double radius;
    public final boolean stream;
    public final long epoch;
    public final Signal signal;
    public final float volume,pitch;
    public volatile Vec source;
    public volatile Result solution;
    public volatile boolean stop,done;
    public volatile long scheduledAt;
    public final long born=System.nanoTime();
    public volatile int priority;
    public volatile int slotQuality=-1;
    public volatile Vec lastPose,lastSource;
    public volatile long lastRevision;
    public double previousDistance=-1;
    public volatile long starvation;
    private static final int SIZE=32768, MASK=SIZE-1, TAPS=Hrtf.MAX, N=Mixer.BLOCK;
    private final float[] history=new float[SIZE],side;
    private final Arrival[] arrivals=new Arrival[14];
    private final ReflectionGuard guard=new ReflectionGuard();
    private double read;
    private long firstBlockNs,omitted;
    private int write,ended=-1,lastTail=0;
    private float modulation=1;
    private boolean first=true;
    // The flight time delays the onset of an event. Re-scheduling the same
    // wave every time its source-listener distance changes adds false vibrato.
    private int onset;
    // Number of consecutive nearly silent input samples, independent of filters,
    // paths and room gain. Only the audio thread touches these counters.
    private int silence,quietBefore;
    private static final double FRAMES_PER_METRE=48000.0/343;
    private float tonal,tonalEnergy,lag1,lag2,lag3,energy1,energy2,energy3;
    private float earlyLow=1,diffuseLow=1;
    private static float correlation(float xy,float xx,float yy){
        return Math.abs(xy)*2/(xx+yy+1e-10f);
    }

    /**
     * Coherent low notes can feed the same few delay-line modes over and over.
     * Identify repeating content from three lags of *this voice*, not its file
     * name, pitch or loudness. A transient has no matching energy at prior lags.
     * Only the low band of strong reflected energy is budgeted; the direct
     * sound and diffracted routes are never passed through this controller.
     */
    private void roomBudget(Result room,int base){
        if(room.paths().size()==1&&room.wet()==0){
            earlyLow=diffuseLow=1;return;
        }
        float e=0,u=0,v=0,w=0,eu=0,ev=0,ew=0;
        for(int i=base;i<base+N;i+=4){
            float x=history[i&MASK],a=history[(i-192)&MASK],b=history[(i-384)&MASK],c=history[(i-576)&MASK];
            e+=x*x;u+=x*a;v+=x*b;w+=x*c;eu+=a*a;ev+=b*b;ew+=c*c;
        }
        tonalEnergy+=.12f*(e-tonalEnergy);
        energy1+=.12f*(eu-energy1);energy2+=.12f*(ev-energy2);energy3+=.12f*(ew-energy3);
        lag1+=.12f*(u-lag1);lag2+=.12f*(v-lag2);lag3+=.12f*(w-lag3);
        float c=Math.max(correlation(lag1,tonalEnergy,energy1),
                Math.max(correlation(lag2,tonalEnergy,energy2),correlation(lag3,tonalEnergy,energy3)));
        float target=Math.max(0,Math.min(1,(c-.40f)/.34f));
        tonal+=(target-tonal)*(target>tonal?.105f:.064f);
        float sum=0;
        for(int i=1;i<room.paths().size();i++){
            Path p=room.paths().get(i);if(p.key()<(1L<<62))sum+=p.low()*p.low();
        }
        float direct=room.paths().get(0).low();
        float ratio=Math.min(2,sum/(direct*direct+1e-6f));
        earlyLow=(float)(1/Math.sqrt(1+tonal*3.5f*ratio));
        float pressure=room.wet()*Math.min(3,room.rtLow());
        diffuseLow+=.18f*(1/(1+tonal*5.5f*pressure)-diffuseLow);
    }
    private Result seen;

    public Voice(Signal clip,Vec position,double radius,float gain,float pitch,boolean stream,long epoch){
        signal=clip;source=position;this.radius=radius;volume=gain;this.pitch=pitch;this.stream=stream;this.epoch=epoch;
        side=clip.stereo()?new float[SIZE]:null;
        for(int i=0;i<arrivals.length;i++)arrivals[i]=new Arrival();
    }
    public void finish(){done=true;signal.close();}
    private void update(Result result){
        if(result==seen)return;
        boolean retry=false;
        for(Arrival a:arrivals)a.live=false;
        for(int i=0;i<result.paths().size();i++){
            Path p=result.paths().get(i);Arrival matched=null,free=null;
            for(Arrival a:arrivals){
                if(a.path!=null&&a.path.key()==p.key()){matched=a;break;}
                if(a.path==null&&free==null)free=a;
            }
            Arrival a=matched!=null?matched:free;
            if(a!=null){if(a.path==null)a.reset();a.path=p;a.live=true;}else retry=true;
        }
        // Old routes may still occupy slots while fading. Retry rather than
        // dropping a valid new route until the next movement of the player.
        seen=retry?null:result;
    }
    /**
     * Beta 1.7.3 SoundManager uses Paulscode ATTENUATION_LINEAR: 16 blocks
     * per unit of radius. The path solver already has min(1,radius/length).
     * Convert at the emitter ONCE, relative to the direct free-field ray.
     * This preserves each longer route's geometric spreading, and doesn't
     * undo air, water, partial obstructions, or a wall's transmission loss.
     */
    static float range(double distance,double radius){
        double x=distance/radius;
        return (float)(Math.max(0,1-x/16)*Math.max(1,x));
    }

    void mix(Mixer bus,Pose head,Result room,float wet,boolean travel,boolean doppler){
        update(room);
        int base=write;
        double distance=head.distance(source);
        // Only a continuous, spatially tracked source qualifies for Doppler.
        float shift=1;
        if(doppler&&stream&&previousDistance>=0){
            double dr=distance-previousDistance;
            if(Math.abs(dr)<.6)shift=(float)Math.max(.85,Math.min(1.15,1-dr*48000/(343*N)));
        }
        previousDistance=distance;
        modulation+=.09f*(shift-modulation);
        double step=signal.rate()/48000.0*pitch*modulation;
        long ready=signal.ready();
        // When the device starves for >100ms, obsolete effects must not pile up.
        // Rejoin their live position over 2ms. Pause time is excluded by Output.
        // Streaming music and offline comparisons are never time-compressed.
        double oldRead=read;
        boolean catchUp=false;
        if(!stream&&bus.timelineNs!=0&&ended<0&&signal.finished()){
            if(firstBlockNs==0)firstBlockNs=bus.timelineNs;
            long behind=(long)((bus.timelineNs-firstBlockNs)*.000048)-write-omitted;
            if(behind>4800){
                long missing=Math.min(behind-768,(long)((ready-read)/step));
                if(missing>0){
                    read+=missing*step;omitted+=missing;bus.corrections++;bus.skippedFrames+=missing;
                    catchUp=true;
                }
            }
        }
        quietBefore=silence;
        boolean starved=false;
        for(int t=0;t<N;t++,write++){
            long frame=(long)read;float f=(float)(read-frame);int k=write&MASK;
            if(frame+1>=ready&&!signal.finished()){
                starved=true;history[k]=0;if(side!=null)side[k]=0;continue;
            }
            if(frame>=ready){
                if(ended<0)ended=write;
                history[k]=0;if(side!=null)side[k]=0;continue;
            }
            long next=Math.min(ready-1,frame+1);
            history[k]=volume*(signal.mono(frame)*(1-f)+signal.mono(next)*f);
            if(side!=null)side[k]=volume*(signal.side(frame)*(1-f)+signal.side(next)*f);
            if(catchUp&&t<96){
                long at=(long)(oldRead+t*step);
                if(at<ready){
                    float blend=(t+1f)/96;
                    history[k]=history[k]*blend+volume*signal.mono(at)*(1-blend);
                    if(side!=null)side[k]=side[k]*blend+volume*signal.side(at)*(1-blend);
                }
            }
            read+=step;
        }
        if(!starved&&ended<0){
            // Scanning backwards usually visits exactly one sample. Below -84 dBFS
            // there is no audible transient to skip or to replay on a clock reset.
            int k=N;
            while(k>0&&Math.abs(history[(base+k-1)&MASK])<.00006f)k--;
            silence=k==0?Math.min(SIZE,silence+N):N-k;
        }else silence=0;
        if(starved)starvation++;
        signal.consumed((long)read);
        double shortest=room.paths().get(0).length();
        if(first)onset=travel?(int)Math.round(FRAMES_PER_METRE*shortest):0;
        roomBudget(room,base);
        float emitter=bus.betaRange?range(shortest,radius):1;
        boolean stage=false;
        if(bus.reflectionGuard)for(Arrival a:arrivals){
            if(a.path!=null&&a.path.order()>0){stage=true;break;}
        }
        if(stage)guard.begin();else guard.clear();
        for(Arrival a:arrivals)if(a.path!=null){
            Path p=a.path;
            // Geometry sets the desired delay. The arrival decides whether the
            // current wavefront has already committed to a playback clock.
            double delay=onset+FRAMES_PER_METRE*Math.max(0,p.length()-shortest);
            delay=Math.min(delay,SIZE-N-3);
            lastTail=Math.max(lastTail,(int)Math.ceil(Math.max(a.offset,delay))+TAPS+N);
            boolean direct=p.key()==0;
            // Keep the entire measured impulse on priority direct and diffracted paths.
            // Lower-priority arrivals retain the leading response and BOTH ear delays.
            boolean reflected=p.order()>0;
            int cap=65;
            if(slotQuality==0)cap=24;
            else if(p.order()==2)cap=slotQuality==2?26:40;
            else if(reflected&&slotQuality<=2)cap=slotQuality==1?28:40;
            float amount=direct?1:wet*(reflected?bus.early:bus.edges);
            float send=room.feedKey()==p.key()?room.wet()*wet*bus.late:0;
            // Only stage the direct path and mirrors of THIS emitter.
            // Diffraction, the stereo side signal and the diffuse send bypass it.
            float[] left=!stage?bus.left:direct?guard.dryL:reflected?guard.wetL:bus.left;
            float[] right=!stage?bus.right:direct?guard.dryR:reflected?guard.wetR:bus.right;
            a.apply(this,bus,head,base,delay,first,amount*emitter,send*emitter,cap,reflected,left,right);
            if(!a.live&&a.remaining<=0)a.path=null;
        }
        if(stage){
            double transmission=room.paths().get(0).mid()*Math.max(1,shortest/radius);
            guard.sum(bus.left,bus.right,transmission);
        }
        first=false;
        if(ended>=0&&write-ended>lastTail)finish();
    }

    private static final class Arrival {
        Path path;
        boolean live,initialized;
        Hrtf.Filter filter=new Hrtf.Filter(),prev=new Hrtf.Filter();
        final float[] input=new float[N+TAPS];
        float low,wide,g0,g1,g2,s0,s1,s2;
        final ProfileEq eq=new ProfileEq();
        double az=100,el=100;
        double offset;
        int previousCap=65,remaining;
        final float[] accL=new float[N],accR=new float[N],oldL=new float[N],oldR=new float[N];
        private static void convolve(float[] x,Hrtf.Filter h,float[] l,float[] r,int cap){
            Arrays.fill(l,0);Arrays.fill(r,0);
            int count=Math.min(h.span,cap);
            for(int t=0;t<count;t++){
                float tail=count<h.span&&count-t<=4?(count-t)*.2f:1;
                float a=h.l[h.firstL+t]*tail,b=h.r[h.firstR+t]*tail;
                int left=TAPS-t-h.firstL,right=TAPS-t-h.firstR;
                for(int i=0;i<N;i++){
                    l[i]+=x[left+i]*a;r[i]+=x[right+i]*b;
                }
            }
        }
        void reset(){
            initialized=false;offset=0;az=el=100;low=wide=g0=g1=g2=s0=s1=s2=0;
            Arrays.fill(input,0);eq.clear();
        }
        void apply(Voice voice,Mixer bus,Pose pose,int base,double delay,boolean first,float amount,float late,int cap,boolean reflected,float[] destL,float[] destR){
            Vec via=path.image();
            double a=pose.angle(via,false),e=pose.angle(via,true);
            boolean changed=Math.abs(a-az)+Math.abs(e-el)>.003;
            boolean morph=initialized&&(changed||cap!=previousCap);
            if(changed){
                az=a;el=e;Hrtf.Filter old=prev;prev=filter;filter=old;
                bus.hrtf.interpolate(a,e,filter);
            }
            // A moving read head is a pitch shifter: y(t)=x(t-D(t)) has
            // instantaneous frequency f*(1-D'). Never glide or cross-fade two
            // taps of a sounding route. Track the direction and gain live, but
            // re-time only at path birth or after BOTH cursors and the whole
            // interval between them are clear, including the FIR tail. A new
            // event always starts with the current geometry. Optional stream
            // Doppler belongs to the single shared source clock, not the taps.
            if(!initialized || (live&&voice.quietBefore>=Math.max(offset,delay)+TAPS+32)){
                offset=delay;
                initialized=true;
            }
            if(live)remaining=4;
            float target=live?amount:0;
            float b0=path.low()*target*(reflected?voice.earlyLow:1),b1=path.mid()*target,b2=path.high()*target;
            float feed=live?late:0;
            float w0=feed*path.low()*voice.diffuseLow,w1=feed*path.mid(),w2=feed*path.high();
            if(first){g0=b0;g1=b1;g2=b2;s0=w0;s1=w1;s2=w2;}
            // Keep brief changes in the set of early arrivals from sounding
            // like a switched comb filter. Lost paths take four blocks to exit.
            float slew=(live?(path.key()==0?.52f:.32f):1f/Math.max(1,remaining))/N;
            if(!live)remaining--;
            float d0=(b0-g0)*slew,d1=(b1-g1)*slew,d2=(b2-g2)*slew;
            // Independent, tapered feed. Its spectrum is already that of the
            // winning route, with no second multiplication by reflection gain.
            float e0=(w0-s0)*slew,e1=(w1-s1)*slew,e2=(w2-s2)*slew;
            boolean diffuse=feed!=0||Math.abs(s0)+Math.abs(s1)+Math.abs(s2)>1e-8f;
            float[] history=voice.history;
            float[] side=voice.side;
            int integer=(int)offset;
            // Cubic Lagrange at a constant fractional delay: compute the four
            // coefficients only once per block. At zero lag never look ahead.
            float t=(float)(offset-integer);
            float cp=integer==0?0:-t*(1-t)*(2-t)/6;
            float cx=integer==0?1-t:(1+t)*(1-t)*(2-t)/2;
            float cy=integer==0?t:t*(1+t)*(2-t)/2;
            float cq=integer==0?0:-t*(1+t)*(1-t)/6;
            for(int i=0;i<N;i++){
                int k=base+i-integer;
                float s=history[k&MASK];
                if(t!=0)s=s*cx+history[(k-1)&MASK]*cy+history[(k+1)&MASK]*cp+history[(k-2)&MASK]*cq;
                low+=.043f*(s-low);wide+=.323f*(s-wide);
                g0+=d0;g1+=d1;g2+=d2;
                float sample=low*g0+(wide-low)*g1+(s-wide)*g2;
                input[i+TAPS]=sample;
                if(diffuse){
                    s0+=e0;s1+=e1;s2+=e2;
                    bus.send[i]+=low*s0+(wide-low)*s1+(s-wide)*s2;
                }
                if(side!=null&&path.key()==0){
                    float spread=side[(base+i-integer)&MASK]*.47f*g1;
                    bus.left[i]+=spread;bus.right[i]-=spread;
                }
            }
            if(bus.profileEQ&&bus.hrtf.builtin)eq.process(input,TAPS,N,cap);
            // Transposed loop: contiguous PCM vectors, one immutable coefficient per tap.
            // Avoid re-running the entire previous filter when the head is still.
            convolve(input,filter,accL,accR,cap);
            if(morph)convolve(input,changed?prev:filter,oldL,oldR,previousCap);
            previousCap=cap;
            for(int i=0;i<N;i++){
                float l=accL[i],r=accR[i];
                if(morph){
                    float u=(i+1f)/N;
                    l=oldL[i]+u*(l-oldL[i]); r=oldR[i]+u*(r-oldR[i]);
                }
                destL[i]+=l;destR[i]+=r;
            }
            System.arraycopy(input,N,input,0,TAPS);
        }
    }
}
