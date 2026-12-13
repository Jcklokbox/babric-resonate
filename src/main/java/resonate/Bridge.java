package resonate;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.*;
import org.lwjgl.input.Keyboard;
import paulscode.sound.SoundSystem;
import resonate.audio.Pose;
import resonate.geo.*;
import resonate.scene.Snapshotter;

/** All entry points except the immutable stats read run on the game thread. */
public final class Bridge {
    private static Engine engine;
    private static Snapshotter map;
    private static class_18 world;
    private static boolean paused,pressed7,pressed8,pressed9;
    private static Thread game;
    private static String lastError="Not started";
    private static final FrameStats stats=new FrameStats();
    private Bridge(){}
    static void log(String s){System.out.println("[Resonate] "+s);}
    public static void initialize(){
        if(engine!=null)return;
        try{
            FabricLoader loader=FabricLoader.getInstance();
            for(String mod:new String[]{"envirosound","sound_physics","sound_physics_remastered","soundphysics","dynamic_surroundings"}){
                if(loader.isModLoaded(mod))throw new IllegalStateException("Competing sound engine: "+mod);
            }
            Settings cfg=new Settings();
            map=new Snapshotter();game=Thread.currentThread();engine=new Engine(cfg);
            log("HRTF "+cfg.hrtf.label+" | "+engine.output.description+" | mode "+cfg.mode);
        }catch(Exception|LinkageError failure){disable(failure.toString());}
    }
    private static void disable(String message){lastError=message;log("Vanilla fallback: "+message);shutdown();}
    public static void shutdown(){
        Engine old=engine;engine=null;
        if(old!=null)old.close();
        world=null;map=null;game=null;paused=false;
    }
    public static void leave(){stats.reset();world=null;if(engine!=null){engine.flush();map.clear();}}
    public static void pause(boolean state){if(state!=paused)stats.gap();paused=state;if(engine!=null)engine.bus.paused=paused;}
    /** Same operation for the keyboard and headless integration check. */
    public static void cycleMode(){if(engine!=null){engine.changeMode();stats.reset();}}
    public static void controls(net.minecraft.client.Minecraft client){
        Engine a=engine;
        if(a==null||!Keyboard.isCreated()||client.field_2816!=null||client.field_2820==null)return;
        boolean ctrl=Keyboard.isKeyDown(Keyboard.KEY_LCONTROL)||Keyboard.isKeyDown(Keyboard.KEY_RCONTROL);
        boolean k7=ctrl&&Keyboard.isKeyDown(Keyboard.KEY_J);
        boolean k8=ctrl&&Keyboard.isKeyDown(Keyboard.KEY_K);
        boolean k9=ctrl&&Keyboard.isKeyDown(Keyboard.KEY_L);
        if(k7&&!pressed7){
            a.quality();stats.reset();
            client.field_2820.method_1949("Resonate: "+new String[]{"","economy","balanced","high"}[a.settings.quality]);
        }
        if(k8&&!pressed8){
            cycleMode();
            client.field_2820.method_1949("Resonate: "+new String[]{"vanilla","HRTF","HRTF + world"}[a.settings.mode]);
        }
        if(k9&&!pressed9){
            log(status()+" "+frameReport());
            client.field_2820.method_1949("Resonate: "+a.bus.voices+" voices, "+a.output.underruns+" underruns. Details in log.");
        }
        pressed7=k7;pressed8=k8;pressed9=k9;
    }
    public static void dirty(class_18 level,int x,int y,int z){
        if(level==world&&map!=null&&Thread.currentThread()==game)map.dirty(x,y,z);
    }
    public static String frameReport(){return stats.report();}
    public static String status(){return engine==null?"inactive: "+lastError:engine.status();}
    public static void update(class_127 e,float dt,float volume){
        Engine a=engine;if(a==null)return;
        if(a.error()!=null){disable(a.error());return;}
        if(e==null){if(world!=null)leave();return;}
        try{
            if(world!=e.field_1596){leave();world=e.field_1596;}
            if(world==null)return;
            long frameStart=System.nanoTime();
            if(a.settings.mode==0){if(!paused)stats.note(frameStart);return;}
            double f=Math.min(1,Math.max(0,dt));
            Vec pos=new Vec(e.field_1597+(e.field_1600-e.field_1597)*f,
                    e.field_1598+(e.field_1601-e.field_1598)*f,e.field_1599+(e.field_1602-e.field_1599)*f);
            double yaw=e.field_1608+Math.IEEEremainder(e.field_1606-e.field_1608,360)*f;
            Pose pose=new Pose(pos,Math.toRadians(yaw),Math.toRadians(e.field_1609+(e.field_1607-e.field_1609)*f));
            if(a.bus.head.distance(pos)>16){a.flush();map.clear();}
            Grid grid=map.capture(world,pos);
            a.frame(pose,grid,map.revision(),volume,paused);
            if(!paused)stats.note(frameStart);
        }catch(RuntimeException|LinkageError failure){disable("Scene: "+failure);}
    }
    public static boolean play(class_266 pool,String key,float x,float y,float z,float gain,float pitch,boolean stream,SoundSystem normal){
        Engine a=engine;
        if(a==null||Thread.currentThread()!=game)return false;
        if(stream)a.stopDisc();
        if(!a.ready()||key==null||gain<=0)return false;
        class_267 file=pool.method_958(key);
        if(file==null)return false;
        if(!a.request(file.field_2127,file.field_2126,new Vec(x,y,z),gain,pitch,stream))return false;
        if(stream&&normal!=null){
            if(normal.playing("streaming"))normal.stop("streaming");
            if(normal.playing("BgMusic"))normal.stop("BgMusic");
        }
        return true;
    }
    public static boolean recordPlaying(){return engine!=null&&engine.isRecord();}
}
