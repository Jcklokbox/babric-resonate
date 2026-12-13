package resonate.audio;

import org.lwjgl.BufferUtils;
import org.lwjgl.openal.AL;
import java.nio.*;
import static org.lwjgl.openal.AL10.*;
import static org.lwjgl.openal.ALC10.*;
import java.util.concurrent.locks.LockSupport;

/**
 * Uses exactly one extra stereo source in the game's existing context.
 * No global listener gain, distance model, Doppler factor or system HRTF is edited.
 */
public final class Output implements AutoCloseable {
    private static final int DIRECT=0x1033; // AL_SOFT_direct_channels
    private static final int MAX_BUFFERS=12;
    private final Mixer bus;
    private final ShortBuffer buf=BufferUtils.createShortBuffer(2*Mixer.BLOCK);
    private final short[] pcm=new short[2*Mixer.BLOCK];
    private final int[] ids=new int[MAX_BUFFERS],owned=new int[MAX_BUFFERS];
    private int source,allocated,quiet;
    private volatile int target;
    private final int baseBuffers;
    private final Thread thread;
    private volatile boolean running;
    public volatile long underruns,dspNs,processed,pcmL,pcmR;
    public volatile String failure;
    public final String description;

    public Output(Mixer mixer,int requested){
        bus=mixer;
        if(!AL.isCreated()||AL.getDevice()==null)throw new IllegalStateException("No game OpenAL context");
        boolean direct=alIsExtensionPresent("AL_SOFT_direct_channels");
        if(!direct)throw new IllegalStateException("Driver has no AL_SOFT_direct_channels; keeping original output");
        IntBuffer v=BufferUtils.createIntBuffer(1);
        alcGetInteger(AL.getDevice(),ALC_REFRESH,v);
        int rate=Math.max(20,v.get(0));
        target=requested>=3?Math.min(requested,MAX_BUFFERS):Math.min(MAX_BUFFERS,Math.max(3,1+(int)Math.ceil(48000.0/(rate*Mixer.BLOCK))));
        baseBuffers=target;
        description=alGetString(AL_VERSION)+", direct stereo, refresh="+rate+" Hz, buffers="+target;
        alGetError();
        try{
            source=alGenSources();if(source==0)throw new IllegalStateException("No spare AL source");
            alSourcei(source,DIRECT,AL_TRUE);
            alSourcei(source,AL_SOURCE_RELATIVE,AL_TRUE);
            alSourcef(source,AL_ROLLOFF_FACTOR,0);
            if(alGetSourcei(source,DIRECT)==0)throw new IllegalStateException("Stereo bypass rejected");
            for(int i=0;i<MAX_BUFFERS;i++){ids[i]=owned[i]=alGenBuffers();allocated++;}
            check();
        }catch(RuntimeException e){release();throw e;}
        running=true;
        thread=new Thread(this::stream,"Resonate – stereo out");
        thread.setDaemon(true);
        thread.start();
    }
    private void check(){
        int err=alGetError();if(err!=AL_NO_ERROR)throw new IllegalStateException("OpenAL error "+Integer.toHexString(err));
    }
    private long pausedFor;
    private void fill(int id,int ahead){
        long start=System.nanoTime();
        bus.timelineNs=start-pausedFor+ahead*5_333_333L;
        bus.render(pcm);
        long dt=System.nanoTime()-start;
        if(dt>5_333_333L)bus.overruns++;
        dspNs+=(dt-dspNs)/32;
        long ll=0,rr=0;for(int i=0;i<pcm.length;i+=2){ll+=Math.abs((int)pcm[i]);rr+=Math.abs((int)pcm[i+1]);}
        pcmL+=ll;pcmR+=rr;
        quiet=(ll==0&&rr==0&&!bus.hasWork())?quiet+1:0;
        buf.clear();buf.put(pcm);buf.flip();
        alBufferData(id,AL_FORMAT_STEREO16,buf,48000);
        alSourceQueueBuffers(source,id);
    }
    public void wake(){LockSupport.unpark(thread);}
    /** Stop and detach all queued PCM; the next play cannot restart the old world. */
    private int clearQueue(){
        alSourceStop(source);
        // A queue still in AL_INITIAL can contain data before alSourcePlay.
        // AL_BUFFER = 0 detaches it as well as a stopped streaming queue.
        alSourcei(source,AL_BUFFER,0);
        alSourceRewind(source);
        System.arraycopy(owned,0,ids,0,MAX_BUFFERS);
        return MAX_BUFFERS;
    }
    private void stream(){
        int free=MAX_BUFFERS;
        boolean started=false,suspended=false;
        long localEpoch=0,recoverAt=0,heldAt=0;
        try{
            if(alGetString(AL_VERSION)==null)throw new IllegalStateException("Game context is not accessible to stream thread");
            while(running){
                long sceneEpoch=bus.epoch;
                if(sceneEpoch!=localEpoch){
                    free=clearQueue();bus.resetEpoch(sceneEpoch);
                    localEpoch=sceneEpoch;started=suspended=false;quiet=0;
                }
                if(bus.paused){
                    if(heldAt==0)heldAt=System.nanoTime();
                    if(started&&!suspended&&alGetSourcei(source,AL_SOURCE_STATE)==AL_PLAYING){
                        alSourcePause(source);suspended=true;
                    }
                    LockSupport.parkNanos(2_000_000L);continue;
                }
                if(heldAt!=0){pausedFor+=System.nanoTime()-heldAt;heldAt=0;}
                if(suspended){alSourcePlay(source);suspended=false;}
                if(!started&&!bus.hasWork()){LockSupport.parkNanos(4_000_000L);continue;}
                int available=alGetSourcei(source,AL_BUFFERS_PROCESSED);
                while(available-->0&&free<MAX_BUFFERS){ids[free++]=alSourceUnqueueBuffers(source);processed++;}
                // Stop producing silence after the last tail. An intentional drain isn't
                // an underrun; a fresh voice starts immediately, without a queue of zeros.
                if(quiet>=12&&!bus.hasWork()){
                    if(free==MAX_BUFFERS){started=false;alSourceRewind(source);}
                    LockSupport.parkNanos(1_000_000L);continue;
                }
                if(started&&alGetSourcei(source,AL_SOURCE_STATE)!=AL_PLAYING){
                    // The device may finish another batch between the two AL queries.
                    // Never restart already-played buffers after that race.
                    free=clearQueue();
                    underruns++;started=false;target=Math.min(MAX_BUFFERS,target+2);
                    recoverAt=System.nanoTime()+12_000_000_000L;
                }
                if(target>baseBuffers&&System.nanoTime()>=recoverAt){
                    target--;recoverAt=System.nanoTime()+12_000_000_000L;
                }
                while(running&&MAX_BUFFERS-free<target&&bus.epoch==localEpoch&&!bus.paused){
                    int ahead=MAX_BUFFERS-free;
                    fill(ids[--free],ahead);
                }
                // Queue a coherent block set *before* starting. OpenAL Soft 1.15
                // can consume several at once, leaving a stopped partial queue.
                if(!started&&free<MAX_BUFFERS&&bus.epoch==localEpoch){alSourcePlay(source);started=true;}
                check();
                LockSupport.parkNanos(550000L);
            }
        }catch(Throwable e){failure=e.toString();running=false;}
        finally{
            release();
        }
    }
    private void release(){
        if(!AL.isCreated())return;
        if(source!=0){alSourceStop(source);alDeleteSources(source);source=0;}
        for(int i=0;i<allocated;i++)if(owned[i]!=0)alDeleteBuffers(owned[i]);
    }
    public int buffered(){return target;}
    public void close(){
        running=false;LockSupport.unpark(thread);
        try{thread.join(500);}catch(InterruptedException e){Thread.currentThread().interrupt();}
    }
}
