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
    private final Arrival[] arrivals=new Arrival[12];
    private double read;
    private long firstBlockNs,omitted;
    private int write,ended=-1,lastTail=0;
    private float modulation=1;
    private boolean first=true;
    // The flight time delays the onset of an event. Re-scheduling the same
    // wave every time its source-listener distance changes adds false vibrato.
    private int onset;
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
        for(Arrival a:arrivals)a.live=false;
        for(int i=0;i<result.paths().size();i++){
            Path p=result.paths().get(i);Arrival matched=null,free=null;
            for(Arrival a:arrivals){
                if(a.path!=null&&a.path.key()==p.key()){matched=a;break;}
                if(a.path==null&&free==null)free=a;
            }
            Arrival a=matched!=null?matched:free;
            if(a!=null){if(a.path==null)a.reset();a.path=p;a.live=true;}
        }
        seen=result;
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
        if(starved)starvation++;
        signal.consumed((long)read);
        double shortest=room.paths().get(0).length();
        if(first)onset=travel?(int)Math.round(FRAMES_PER_METRE*shortest):0;
        roomBudget(room,base);
        for(Arrival a:arrivals)if(a.path!=null){
            Path p=a.path;
            // The common arrival clock never jumps, including across the
            // near-field exemption. Only the excess route changes in flight.
            double delay=onset+FRAMES_PER_METRE*Math.max(0,p.length()-shortest);
            delay=Math.min(delay,SIZE-N-3);
            lastTail=Math.max(lastTail,(int)Math.ceil(delay)+TAPS+N);
            boolean direct=p.key()==0;
            // Keep the entire measured impulse on priority direct and diffracted paths.
            // Lower-priority arrivals retain the leading response and BOTH ear delays.
            boolean reflected=!direct&&p.key()<(1L<<62);
            int cap=slotQuality==0?24:reflected&&slotQuality==1?28:reflected&&slotQuality==2?40:65;
            a.apply(this,bus,head,base,delay,first,direct?1:wet,direct?room.wet()*wet:0,cap,reflected);
            if(!a.live&&a.remaining<=0)a.path=null;
        }
        first=false;
        if(ended>=0&&write-ended>lastTail)finish();
    }

    private static final class Arrival {
        Path path;
        boolean live,initialized;
        Hrtf.Filter filter=new Hrtf.Filter(),prev=new Hrtf.Filter();
        final float[] input=new float[N+TAPS];
        float low,wide,g0,g1,g2;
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
            initialized=false;az=el=100;low=wide=g0=g1=g2=0;
            Arrays.fill(input,0);
        }
        /** Cubic Lagrange interpolation of adjacent samples, not a blend of
         * two independently delayed copies of a tone. Positive lag reads backwards. */
        static float readAt(float[] h,int now,double lag){
            int d=(int)lag;
            float t=(float)(lag-d);int k=now-d;
            float x=h[k&MASK],y=h[(k-1)&MASK];
            if(d==0)return x+(y-x)*t;
            float p=h[(k+1)&MASK],q=h[(k-2)&MASK];
            return x+t*((-2*p-3*x+6*y-q)+t*((3*p-6*x+3*y)+t*(-p+3*x-3*y+q)))*(1f/6f);
        }
        void apply(Voice voice,Mixer bus,Pose pose,int base,double delay,boolean first,float amount,float late,int cap,boolean reflected){
            Vec via=path.via();
            double a=pose.angle(via,false),e=pose.angle(via,true);
            boolean changed=Math.abs(a-az)+Math.abs(e-el)>.003;
            boolean morph=initialized&&(changed||cap!=previousCap);
            if(changed){
                az=a;el=e;Hrtf.Filter old=prev;prev=filter;filter=old;
                bus.hrtf.interpolate(a,e,filter);
            }
            if(!initialized){offset=delay;initialized=true;}
            if(live)remaining=4;
            float target=live?amount:0;
            float b0=path.low()*target*(reflected?voice.earlyLow:1),b1=path.mid()*target,b2=path.high()*target;
            if(first){g0=b0;g1=b1;g2=b2;}
            // Keep brief changes in the set of early arrivals from sounding
            // like a switched comb filter. Lost paths take four blocks to exit.
            float slew=(live?(path.key()==0?.52f:.32f):1f/Math.max(1,remaining))/N;
            if(!live)remaining--;
            float d0=(b0-g0)*slew,d1=(b1-g1)*slew,d2=(b2-g2)*slew;
            float[] history=voice.history;
            float[] side=voice.side;
            double change=live?delay-offset:0;
            double step=Math.abs(change)<.01?change/N:Math.max(-6.5,Math.min(6.5,change*.18))/N;
            int integer=(int)offset;
            boolean fixed=step==0&&offset==integer;
            for(int i=0;i<N;i++){
                float s=fixed?history[(base+i-integer)&MASK]:readAt(history,base+i,offset+step*(i+1));
                low+=.043f*(s-low);wide+=.323f*(s-wide);
                g0+=d0;g1+=d1;g2+=d2;
                float sample=low*g0+(wide-low)*g1+(s-wide)*g2;
                input[i+TAPS]=sample;
                if(late!=0)bus.send[i]+=late*(sample-(1-voice.diffuseLow)*low*g0);
                if(side!=null&&path.key()==0){
                    float spread=side[(base+i-integer)&MASK]*.47f*g1;
                    bus.left[i]+=spread;bus.right[i]-=spread;
                }
            }
            offset+=step*N;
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
                bus.left[i]+=l;bus.right[i]+=r;
            }
            System.arraycopy(input,N,input,0,TAPS);
        }
    }
}
