package resonate;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.concurrent.locks.LockSupport;
import java.net.URL;
import resonate.audio.*;
import resonate.geo.*;
import resonate.scene.Snapshotter;

/**
 * Game/calculation/audio never share mutable world structures. Decoder and solver
 * have independent budgets; neither takes an audio lock nor calls into Minecraft.
 */
final class Engine implements AutoCloseable {
    private final Acoustics acoustics=new Acoustics();
    private final Decoder decoder=new Decoder();
    final Settings settings;
    final Mixer bus;
    final Output output;
    private final ThreadPoolExecutor io=new ThreadPoolExecutor(1,1,0,TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(48),r->{Thread t=new Thread(r,"Resonate – samples");t.setDaemon(true);return t;});
    private final Thread worker;
    private final ConcurrentLinkedQueue<Voice> newVoices=new ConcurrentLinkedQueue<>();
    private final ArrayList<Voice> active=new ArrayList<>(40);
    private final Map<Voice,Snapshotter.Trace> footprints=new IdentityHashMap<>();
    private final AtomicInteger preparing=new AtomicInteger();
    private final AtomicLong bypass=new AtomicLong();
    private final Set<String> unsupported=ConcurrentHashMap.newKeySet();
    private final AtomicLong records=new AtomicLong();
    private volatile long pendingRecord;
    private volatile Voice disc;
    private volatile boolean running=true;
    private record Scene(Grid grid,long revision) {}
    private volatile Scene scene;
    private volatile int detail;
    private volatile long paths,traced,failed,traceNs,reused,single,pairs,bends;
    private volatile String solverFault;
    private final AtomicLong accepted=new AtomicLong();
    private long stableSince,overBudget,previousUnder,adaptAt;
    Engine(Settings cfg)throws Exception{
        settings=cfg;acoustics.configure(cfg.p);
        bus=new Mixer(cfg.hrtf);bus.travel=cfg.travel;bus.doppler=cfg.doppler;
        bus.betaRange=cfg.betaRange;bus.profileEQ=cfg.profileEQ;bus.reflectionGuard=cfg.reflectionGuard;
        bus.reflections=cfg.wet;bus.early=cfg.early;bus.edges=cfg.edges;bus.late=cfg.late;detail=cfg.quality;
        output=new Output(bus,cfg.buffers);
        worker=new Thread(this::solve,"Resonate – propagation");worker.setDaemon(true);worker.start();
    }
    void frame(Pose p,Grid grid,long revision,float volume,boolean paused){
        bus.head=p;bus.master=Math.min(1,Math.max(0,volume))*settings.gain;
        bus.paused=paused;
        Scene s=scene;if(s==null||s.revision!=revision||s.grid!=grid)scene=new Scene(grid,revision);
    }
    void changeMode(){
        settings.mode=(settings.mode+1)%3;flush();
        Bridge.log("Ctrl+K: "+new String[]{"vanilla","HRTF","HRTF + world"}[settings.mode]);
    }
    void quality(){
        detail=settings.quality=settings.quality%3+1;
        Bridge.log("Ctrl+J: "+new String[]{"","economy","balanced","high"}[detail]);
    }
    void flush(){
        stopDisc();bus.clear();scene=null;
    }
    boolean isRecord(){
        Voice d=disc;
        return pendingRecord!=0||(d!=null&&!d.stop&&!d.done);
    }
    void stopDisc(){
        records.incrementAndGet();pendingRecord=0;
        Voice d=disc;if(d!=null)d.stop=true;disc=null;
    }
    boolean ready(){
        return running&&settings.mode!=0&&output.failure==null&&solverFault==null&&scene!=null&&!bus.paused;
    }
    boolean request(URL url,String name,Vec position,float volume,float pitch,boolean stream){
        if(!ready()||url==null||name==null||!Float.isFinite(volume)||!Float.isFinite(pitch)
           ||!Double.isFinite(position.x()+position.y()+position.z())||volume<=0||unsupported.contains(name))return false;
        String suffix=name.toLowerCase(Locale.ROOT);
        if(!suffix.endsWith(".ogg")&&!suffix.endsWith(".mus")&&!suffix.endsWith(".wav"))return false;
        if(preparing.incrementAndGet()>48){
            preparing.decrementAndGet();bypass.incrementAndGet();return false;
        }
        long epoch=bus.epoch;
        if(stream)stopDisc();
        long token=stream?records.incrementAndGet():0;
        if(stream)pendingRecord=token;
        try{
            io.execute(()->{
                boolean submitted=false;
                try{
                    if(!running||epoch!=bus.epoch||(stream&&token!=records.get()))return;
                    Signal signal=decoder.open(url,name,stream);
                    if(!running||epoch!=bus.epoch||(stream&&token!=records.get())){signal.close();return;}
                    double radius=stream?4:Math.max(1,volume);
                    Voice v=new Voice(signal,position,radius,stream?.5f:Math.min(1,volume),stream?1:Math.max(.05f,Math.min(pitch,4)),stream,epoch);
                    if(stream){disc=v;if(records.get()!=token)v.stop=true;}
                    newVoices.offer(v);submitted=true;LockSupport.unpark(worker);
                }catch(Exception|LinkageError failure){
                    failed++;
                    if(unsupported.add(name))Bridge.log("Decode failed, subsequent plays use vanilla: "+name+" "+failure);
                }finally{
                    if(!submitted)preparing.decrementAndGet();
                    if(stream&&pendingRecord==token)pendingRecord=0;
                }
            });
            accepted.incrementAndGet();return true;
        }catch(RejectedExecutionException saturated){
            preparing.decrementAndGet();bypass.incrementAndGet();
            if(stream)pendingRecord=0;
            return false;
        }
    }
    private void adapt(long now){
        if(now<adaptAt)return;adaptAt=now+350_000_000L;
        boolean hot=output.underruns>previousUnder||output.dspNs>3_400_000L;
        previousUnder=output.underruns;
        if(hot){stableSince=now;if(++overBudget>=2){detail=Math.max(1,detail-1);overBudget=0;}}
        else{overBudget=0;if(now-stableSince>4_000_000_000L&&detail<settings.quality){detail++;stableSince=now;}}
    }
    private static int rank(Voice v,Pose p){
        return (int)(10000*v.volume/(1+p.distance(v.source)))+(v.stream?2400:0);
    }
    private static final Comparator<Voice> NEAR=(a,b)->Integer.compare(b.priority,a.priority);
    /** Lazy JIT warm-up while the title screen is loading. Never queues any audio. */
    private void warm(){
        Mixer muted=new Mixer(settings.hrtf);
        Signal input=new Signal(){
            public int rate(){return 44100;}
            public long ready(){return 50000;}
            public boolean finished(){return true;}
            public float mono(long frame){return (frame%241)/241f-.5f;}
        };
        Vec source=new Vec(3,1,1);
        Grid chamber=(x,y,z)->y<0||y>=5||x<-4||x>=6||z<-4||z>=6?16:0;
        Voice dry=new Voice(input,source,1,.25f,1,false,0);
        dry.slotQuality=2;
        // Initialize the actual geometric solver, secondary-arrival FIRs and
        // diffuse tank while the title screen is loading, not on the first step.
        dry.solution=acoustics.trace(chamber,new Vec(0,1.55,0),source,2);
        muted.enqueue(dry);short[] scratch=new short[Mixer.BLOCK*2];
        for(int i=0;i<64&&running&&newVoices.isEmpty();i++){
            muted.head=new Pose(new Vec(0,1.55,0),i*.011,.2);
            muted.render(scratch);
            if(i%4==0)LockSupport.parkNanos(300_000L);
        }
        dry.finish();
    }
    private void solve(){
        try{
            warm();
            while(running){
                long now=System.nanoTime();adapt(now);
                Pose head=bus.head;Scene s=scene;
                Voice next;
                while((next=newVoices.poll())!=null){active.add(next);preparing.decrementAndGet();}
                for(int i=active.size()-1;i>=0;i--){
                    Voice v=active.get(i);
                    if(v.stop||v.done||v.epoch!=bus.epoch||s==null){
                        if(v.solution==null)v.finish();else v.stop=true;
                        active.remove(i);footprints.remove(v);
                    }else v.priority=rank(v,head);
                }
                if(s==null||active.isEmpty()||bus.paused){LockSupport.parkNanos(6_000_000L);continue;}
                active.sort(NEAR);
                int budget=1<<(detail+1),n=0;
                for(int i=0;i<active.size();i++){
                    Voice v=active.get(i);if(v.epoch!=bus.epoch||v.stop)continue;
                    int q=i<budget?detail:0;
                    boolean begin=v.solution==null;
                    long delay=now-v.scheduledAt;
                    if(!begin){
                        if(delay<(q==0?32_000_000L:18_000_000L))continue;
                        if(q==v.slotQuality&&head.distance(v.lastPose)<.075&&Pose.distance(v.source,v.lastSource)<.075){
                            if(s.revision==v.lastRevision)continue;
                            Snapshotter.Trace old=footprints.get(v);
                            if(settings.mode==1||old!=null&&old.current(s.grid)){
                                v.lastRevision=s.revision;reused++;continue;
                            }
                        }
                        if(!newVoices.isEmpty())continue;
                    }
                    long start=System.nanoTime();
                    double d=head.distance(v.source);
                    Result result;
                    if(settings.mode==1){
                        float a=(float)Math.min(1,v.radius/Math.max(.001,d));
                        result=new Result(List.of(new Path(0,v.source,d,a,a,a)),0,0,0,0);
                    }else{
                        Snapshotter.Trace watch=Snapshotter.track(s.grid);
                        result=acoustics.trace(watch,head.pos(),v.source,q,v.radius);
                        footprints.put(v,watch);
                    }
                    traceNs+=(System.nanoTime()-start-traceNs)/32;
                    if(v.epoch!=bus.epoch){v.stop=true;if(begin)v.finish();continue;}
                    v.solution=result;v.lastRevision=s.revision;v.slotQuality=q;v.scheduledAt=now;
                    v.lastPose=head.pos();v.lastSource=v.source;
                    if(begin){bus.enqueue(v);output.wake();}
                    traced++;paths+=result.paths().size();n++;
                    for(Path path:result.paths()){
                        if(path.bend())bends++;
                        else if(path.order()==2)pairs++;
                        else if(path.order()==1)single++;
                    }
                }
                LockSupport.parkNanos(n==0?4_000_000L:1_500_000L);
            }
        }catch(Throwable failure){solverFault=failure.toString();}
        finally{
            for(Voice v:active)v.finish();Voice v;while((v=newVoices.poll())!=null)v.finish();
        }
    }
    String error(){return solverFault!=null?solverFault:output.failure;}
    String status(){
        return String.format(Locale.ROOT,"mode=%d quality=%d/%d HRTF=%s events=%d failed=%d voices=%d paths=%d solves=%d trace=%.3fms dsp=%.3fms buffers=%d underruns=%d limited=%d realBuffers=%d L=%d R=%d reused=%d bypass=%d steals=%d corrections=%d skippedFrames=%d single=%d pairs=%d bends=%d",
            settings.mode,detail,settings.quality,settings.hrtf.label,accepted.get(),failed,bus.voices,paths,traced,traceNs*1e-6,
            output.dspNs*1e-6,output.buffered(),output.underruns,bus.saturated,output.processed,output.pcmL,output.pcmR,reused,bypass.get(),bus.steals,bus.corrections,bus.skippedFrames,single,pairs,bends);
    }
    public void close(){
        running=false;flush();io.shutdownNow();LockSupport.unpark(worker);
        output.close();
        try{worker.join(300);}catch(InterruptedException e){Thread.currentThread().interrupt();}
    }
}
