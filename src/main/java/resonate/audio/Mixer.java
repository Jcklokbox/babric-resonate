package resonate.audio;

import java.util.Arrays;
import java.util.concurrent.ConcurrentLinkedQueue;
import resonate.geo.*;

/** A fixed-work audio bus; input is fed by one control thread. */
public final class Mixer {
    public static final int BLOCK=256, MAX=32;
    final float[] left=new float[BLOCK],right=new float[BLOCK],send=new float[BLOCK];
    final Hrtf hrtf;
    private final Decay decay=new Decay();
    private final Voice[] playing=new Voice[MAX];
    private final ConcurrentLinkedQueue<Voice> pending=new ConcurrentLinkedQueue<>();
    private final java.util.concurrent.atomic.AtomicInteger waiting=new java.util.concurrent.atomic.AtomicInteger();
    public volatile Pose head=new Pose(new Vec(0,0,0),0,0);
    public volatile long epoch;
    public volatile float reflections=1,master=1,early=1,edges=1,late=1;
    public volatile boolean travel=true,doppler=false,paused=false;
    public volatile boolean betaRange=true,profileEQ=true,reflectionGuard=true;
    public volatile int voices;
    public volatile long blocks,steals,saturated,overruns,corrections,skippedFrames;
    // Only the real output sets this clock. Standalone/offline rendering is sample-exact.
    long timelineNs;
    public volatile float peak;
    private long renderedEpoch;
    private float envelope=1,gain=1;
    private boolean started;
    private final float[] ceiling=new float[BLOCK];
    public Mixer(Hrtf h){hrtf=h;}
    public boolean hasWork(){return voices>0||!pending.isEmpty();}
    public void enqueue(Voice v){
        if(waiting.incrementAndGet()>MAX+16){
            waiting.decrementAndGet();v.finish();steals++;return;
        }
        pending.add(v);
    }
    public void clear(){epoch++;}
    /** Audio owner only. Flush idle and paused worlds too, without manufacturing silent buffers. */
    void resetEpoch(long targetEpoch){
        if(renderedEpoch==targetEpoch)return;
        renderedEpoch=targetEpoch;decay.clear();voices=0;envelope=1;started=false;
        for(int i=0;i<MAX;i++)if(playing[i]!=null){playing[i].finish();playing[i]=null;}
    }
    public void render(short[] pcm){
        Arrays.fill(left,0);Arrays.fill(right,0);Arrays.fill(send,0);
        resetEpoch(epoch);
        Voice v;
        while((v=pending.poll())!=null){
            waiting.decrementAndGet();
            if(v.epoch!=renderedEpoch||v.stop){v.finish();continue;}
            int slot=0;
            for(int i=0;i<MAX;i++){
                if(playing[i]==null){slot=i;break;}
                if(playing[i].priority<playing[slot].priority)slot=i;
            }
            if(playing[slot]!=null){
                steals++;
                if(playing[slot].priority>v.priority){v.finish();continue;}
                playing[slot].finish();
            }
            playing[slot]=v;
        }
        if(paused){Arrays.fill(pcm,(short)0);return;}
        Pose pose=head;
        float w=0,t0=0,t1=0,t2=0; int active=0;
        for(int i=0;i<MAX;i++){
            v=playing[i];if(v==null)continue;
            if(v.stop||v.done){v.finish();playing[i]=null;continue;}
            Result room=v.solution;
            if(room==null||room.paths().isEmpty())continue;
            v.mix(this,pose,room,reflections,travel&&pose.distance(v.source)>1.85,doppler);
            if(room.wet()>0){
                float a=room.wet()*v.volume;w+=a;t0+=a*room.rtLow();t1+=a*room.rtMid();t2+=a*room.rtHigh();
            }
            active++;
        }
        voices=active;
        if(w>0){t0/=w;t1/=w;t2/=w;}
        decay.process(send,left,right,t0,t1,t2);
        // A quiet game slider should not trigger the limiter on the unscaled
        // signal. Look ahead inside this block only; don't delay a game event.
        float nextGain=Math.max(0,Math.min(1,master));
        if(!started){gain=nextGain;started=true;}
        float dg=(nextGain-gain)/BLOCK;
        float m=0;
        for(int t=0;t<BLOCK;t++){
            gain+=dg;
            left[t]*=gain;right[t]*=gain;
            float a=Math.max(Math.abs(left[t]),Math.abs(right[t]));
            ceiling[t]=a>.97f?.97f/a:1;
            m=Math.max(m,a);
        }
        peak=Math.max(peak,m);
        if(m>.97f){
            saturated++;
            for(int t=BLOCK-2;t>=0;t--)ceiling[t]=Math.min(ceiling[t],ceiling[t+1]+1f/144);
        }
        for(int t=0;t<BLOCK;t++){
            // Same gain for both ears; ~100 ms release and up to 3 ms attack.
            envelope=Math.min(ceiling[t],envelope+.00021f*(1-envelope));
            float k=32767*envelope;
            pcm[2*t]=(short)Math.round(left[t]*k);pcm[2*t+1]=(short)Math.round(right[t]*k);
        }
        gain=nextGain;blocks++;
    }
}
