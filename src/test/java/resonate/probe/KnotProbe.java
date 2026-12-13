package resonate.probe;

import java.io.File;
import java.util.regex.*;
import net.fabricmc.loader.api.entrypoint.PreLaunchEntrypoint;
import net.minecraft.*;
import resonate.Bridge;

/**
 * Test-only jar in a disposable game directory. Knot has remapped Minecraft and
 * enabled production mixins; run the game's actual sound API before opening AWT.
 * Uses synthetic chunks in the vanilla chunk cache; no network or save.
 */
public final class KnotProbe implements PreLaunchEntrypoint {
    public void onPreLaunch(){
        try{
            boolean afterThis=false;
            for(var c:net.fabricmc.loader.api.FabricLoader.getInstance().getEntrypointContainers("preLaunch",PreLaunchEntrypoint.class)){
                if(c.getProvider().getMetadata().getId().equals("resonate_integration_probe"))afterThis=true;
                else if(afterThis){System.out.println("Completing preLaunch: "+c.getProvider().getMetadata().getId());c.getEntrypoint().onPreLaunch();}
            }
            // The headless harness skips the graphical init hook, so fire its real dimension registry event.
            if(net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("stationapi")){
                Object bus=Class.forName("net.modificationstation.stationapi.api.StationAPI").getField("EVENT_BUS").get(null);
                Class<?> event=Class.forName("net.mine_diver.unsafeevents.Event");
                Object registration=Class.forName("net.modificationstation.stationapi.api.event.registry.DimensionRegistryEvent").getConstructor().newInstance();
                bus.getClass().getMethod("post",event).invoke(bus,registration);
            }
            run();System.out.println("KNOT_PROBE_PASS");System.exit(0);
        }catch(Throwable failure){failure.printStackTrace();System.exit(3);}
    }
    private static long stat(String name){
        Matcher m=Pattern.compile(" "+name+"=(\\d+)").matcher(" "+Bridge.status());
        if(!m.find())throw new AssertionError(Bridge.status());return Long.parseLong(m.group(1));
    }
    private static void run()throws Exception{
        System.out.println("PROBE: real SoundManager and game codecs");
        Class.forName("net.minecraft.client.Minecraft",false,KnotProbe.class.getClassLoader());
        class_322 options=new class_322(null,new File("."));
        options.field_1456=0; options.field_1457=1;
        class_617 manager=new class_617();
        manager.method_2012(options);
        try{
            System.out.println(Bridge.status());
            manager.method_2011("step/stone1.ogg",new File("resources/sound/step/stone1.ogg"));
            manager.method_2011("liquid/water.ogg",new File("resources/sound/liquid/water.ogg"));
            manager.method_2011("portal/portal.ogg",new File("resources/sound/portal/portal.ogg"));
            manager.method_2016("probe.ogg",new File("resources/sound/liquid/water.ogg"));
            class_52 storage=new class_52(){
                public class_7 method_1737(){return new class_7(47L,"Resonate Lab");}
                public void method_1735(){}
                public class_243 method_1734(class_50 dimension){return null;}
                public void method_1733(class_7 state,java.util.List entities){}
                public void method_1732(class_7 state){}
                public File method_1736(String name){return new File("testdata",name);}
            };
            class_18 level=new class_18(storage,"Resonate Lab",class_50.method_1767(0),47L){
                @Override protected class_51 method_197(){
                    class_18 w=this;
                    return new class_326(w,null,new class_51(){
                        public boolean method_1802(int x,int z){return true;}
                        public class_43 method_1806(int x,int z){return new class_43(w,new byte[32768],x,z);}
                        public class_43 method_1807(int x,int z){return method_1806(x,z);}
                        public void method_1803(class_51 p,int x,int z){}
                        public boolean method_1804(boolean a,class_62 b){return false;}
                        public boolean method_1801(){return false;}
                        public boolean method_1805(){return false;}
                        public String method_1808(){return "Lab";}
                    });
                }
            };
            for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)level.method_259().method_1807(x,z);
            class_127 player=new class_127(level){};
            player.field_1597=player.field_1600=0.5;
            player.field_1598=player.field_1601=64.5;
            player.field_1599=player.field_1602=0.5;
            player.field_1606=player.field_1608=0;player.field_1607=player.field_1609=0;
            for(int i=0;i<110;i++)manager.method_2013(player,1);
            levels(manager,player,options);
            long startEvents=stat("events"),startL=stat("L"),startR=stat("R");
            manager.method_2009("step.stone",.5f,1);
            if(stat("events")!=startEvents)throw new AssertionError("UI intercepted");
            manager.method_2015("step.stone",-3.5f,64.5f,.5f,1,1);
            for(int i=0;i<70;i++){manager.method_2013(player,1);Thread.sleep(10);}
            System.out.println("RIGHT: "+Bridge.status());
            if(stat("events")!=startEvents+1||stat("realBuffers")==0||stat("R")-startR<=stat("L")-startL)throw new AssertionError("Right source");
            long oldL=stat("L"),oldR=stat("R");
            player.field_1608=player.field_1606=180;
            manager.method_2013(player,1);
            manager.method_2015("step.stone",-3.5f,64.5f,.5f,1,1);
            for(int i=0;i<70;i++){manager.method_2013(player,1);Thread.sleep(10);}
            System.out.println("TURN: "+Bridge.status());
            if(stat("L")-oldL<=stat("R")-oldR)throw new AssertionError("World anchoring");
            manager.method_2010("probe",.5f,64.5f,5.5f,1,1);
            for(int i=0;i<60;i++){
                if(i==20){
                    for(int x=-6;x<=6;x++)for(int y=61;y<=68;y++)level.method_200(x,y,3,1);
                }
                if(i==35)level.method_200(0,64,3,0);
                manager.method_2013(player,1);Thread.sleep(10);
            }
            System.out.println("WORLD: "+Bridge.status());
            if(!Bridge.frameReport().contains("p95Scene="))throw new AssertionError("frame metrics unavailable");
            if(stat("events")!=startEvents+3||stat("failed")!=0||stat("solves")<4)throw new AssertionError("Record or block update");
            manager.method_2010(null,0,0,0,0,0);
            Bridge.leave();Thread.sleep(160);
            if(Bridge.recordPlaying()||stat("voices")>0)throw new AssertionError("Stuck on leave");
            for(int i=0;i<50;i++)manager.method_2013(player,1);
            options.field_1457=0;manager.method_2013(player,1);
            manager.method_2015("step.stone",-3.5f,64.5f,.5f,1,1);
            if(stat("events")!=startEvents+3)throw new AssertionError("mute");
            options.field_1457=1;
            Bridge.cycleMode();manager.method_2013(player,1);
            manager.method_2015("step.stone",-3.5f,64.5f,.5f,1,1);
            if(stat("mode")!=0||stat("events")!=startEvents+3)throw new AssertionError("vanilla bypass");
            Bridge.cycleMode();manager.method_2013(player,1);
            manager.method_2015("liquid.water",-3.5f,64.5f,.5f,1,1);
            for(int k=0;k<200&&stat("voices")==0;k++)Thread.sleep(10);
            if(stat("mode")!=1||stat("events")!=startEvents+4||stat("voices")==0)throw new AssertionError("HRTF mode");
            Bridge.pause(true);Thread.sleep(150);long held=stat("realBuffers");Thread.sleep(120);
            if(stat("realBuffers")!=held)throw new AssertionError("pause");
            Bridge.pause(false);
            for(int k=0;k<120&&stat("realBuffers")==held;k++)Thread.sleep(10);
            if(stat("realBuffers")==held)throw new AssertionError("resume");
            Bridge.cycleMode();
            for(int i=0;i<100;i++)manager.method_2013(player,1);
            if(stat("mode")!=2)throw new AssertionError("world mode");
            System.out.println("CONTROL_PASS: mute, vanilla, HRTF, pause/resume, world");
            portal(manager,level,player);
            carrier(manager,player);
            int seconds=Integer.getInteger("resonate.soak",0);
            if(seconds>0)soak(manager,player,Math.min(seconds,3600));
            Bridge.pause(true);Bridge.leave();Thread.sleep(200);
            if(stat("voices")>0||Bridge.recordPlaying())throw new AssertionError("paused world teardown");
            Bridge.pause(false);
        }finally{manager.method_2014();}
        if(!Bridge.status().startsWith("inactive:"))throw new AssertionError("shutdown");
    }

    /** New, mutually isolated events in empty loaded chunks. Measure energy
     * across the complete clip, not just the loudest sample or a particular
     * pan channel. The native control must finish before the next trigger. */
    private static void levels(class_617 m,class_127 p,class_322 options)throws Exception{
        File wave=new File("driver.wav"),probe=new File("calibration.wav");
        int rate=48000,frames=8640;
        byte[] raw=new byte[frames*2];
        var pcm=java.nio.ByteBuffer.wrap(raw).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer();
        int[] tones={83,167,331,659,1031,1733,2659,3691,4717,6701};
        for(int i=0;i<frames;i++){
            double x=0,fade=Math.min(1,Math.min(i,frames-i)/480.);
            for(int f:tones)x+=Math.sin(i*(2*Math.PI*f/rate)+.4*f);
            pcm.put((short)Math.round(1050*fade*x));
        }
        try(var in=new javax.sound.sampled.AudioInputStream(new java.io.ByteArrayInputStream(raw),
                new javax.sound.sampled.AudioFormat(rate,16,1,true,false),frames)){
            javax.sound.sampled.AudioSystem.write(in,javax.sound.sampled.AudioFileFormat.Type.WAVE,probe);
        }
        m.method_2011("tone/level.wav",probe);
        int[][] xyz={{0,0,1},{0,0,2},{0,0,4},{0,0,8},{0,0,14},{-4,0,0},{4,0,0},{0,0,-4},
                     {0,4,0},{0,-4,0},{0,0,8},{0,0,4},{0,-2,0},{-4,0,0}};
        for(int mode=0;mode<3;mode++){
            Bridge.cycleMode();
            for(int j=0;j<110;j++)m.method_2013(p,1);
            Thread.sleep(110);
            if(stat("mode")!=mode)throw new AssertionError("Wrong level mode");
            for(int n=0;n<xyz.length;n++){
                int[] d=xyz[n];
                boolean step=n>=12;
                float gain=n==10?2:1;
                options.field_1457=n==11?.25f:1;
                m.method_2013(p,1);
                long events=stat("events"),a=wave.length(),drops=stat("underruns");
                m.method_2015(step?"step.stone":"tone.level",.5f+d[0],64.5f+d[1],.5f+d[2],gain,1);
                Thread.sleep(step?855:435);
                System.out.printf("LEVEL mode=%d id=%d bytes=%d..%d drops=%d%n",mode,n,a,wave.length(),stat("underruns")-drops);
                if(stat("events")-events!=(mode==0?0:1))throw new AssertionError("Expected a single new event");
            }
        }
        System.out.println("LEVEL_END: "+Bridge.status());
        if(stat("failed")!=0||stat("limited")!=0)throw new AssertionError("Dry level check failed");
    }

    /**
     * Real Paulscode position updates and an official ambient OGG. A private
     * OpenAL Soft wave sink checks the final driver mix in all three modes.
     * Byte windows are analysed by build.py; no Mojang audio leaves the tempdir.
     */
    private static void portal(class_617 manager,class_18 level,class_127 player)throws Exception{
        File wave=new File("driver.wav");
        for(int x=-4;x<=4;x++)for(int z=-7;z<=3;z++){
            level.method_200(x,62,z,1);level.method_200(x,68,z,1);
        }
        player.field_1608=player.field_1606=0;
        player.field_1599=player.field_1602=-.35;
        player.field_1598=player.field_1601=64.5;
        for(int mode=0;mode<3;mode++){
            Bridge.cycleMode();
            for(int i=0;i<100;i++)manager.method_2013(player,1);
            Thread.sleep(150);
            if(stat("mode")!=mode)throw new AssertionError("wrong portal mode");
            long events=stat("events"),solves=stat("solves"),last=stat("realBuffers");
            long from=wave.length(),start=System.nanoTime();
            manager.method_2015("portal.portal",.5f,64.5f,1.5f,1,1);
            for(int j=0;j<133;j++){
                double t=(System.nanoTime()-start)*1e-9;
                double u=Math.min(1,(t%.8)/.62);
                player.field_1598=player.field_1601;
                player.field_1601=64.5+5*u*(1-u);
                player.field_1599=player.field_1602;
                player.field_1602=-.35+.31*Math.sin(t*5.2);
                manager.method_2013(player,1);Thread.sleep(16);
            }
            System.out.printf("PORTAL mode=%d bytes=%d..%d active=%d solves=%d buffers=%d%n",
                mode,from,wave.length(),stat("events")-events,stat("solves")-solves,stat("realBuffers")-last);
            if(mode==0){
                if(stat("events")!=events)throw new AssertionError("native portal intercepted");
                // Do not let a native one-shot bleed into HRTF mode.
                long wait=5340-(System.nanoTime()-start)/1000000L;
                if(wait>0)Thread.sleep(wait);
            }else if(stat("events")!=events+1||stat("solves")<=solves+1||stat("realBuffers")<=last||stat("failed")!=0)
                throw new AssertionError("portal did not traverse the audio pipeline");
        }
        Bridge.leave();
        player.field_1598=player.field_1601=64.5;player.field_1599=player.field_1602=.5;
        for(int i=0;i<100;i++)manager.method_2013(player,1);
    }

/** One invented carrier, one real sound event. Controller motion and
     * scheduling are deliberately real time here, unlike WorldMotionTest. */
    private static void carrier(class_617 manager,class_127 player)throws Exception{
        int fs=48000;
        byte[] raw=new byte[fs*2*4];
        java.nio.ShortBuffer pcm=java.nio.ByteBuffer.wrap(raw).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer();
        for(int i=0;i<pcm.capacity();i++)pcm.put((short)Math.round(4800*Math.sin(2*Math.PI*1800*i/fs)));
        File test=new File("steady.wav");
        try(var in=new javax.sound.sampled.AudioInputStream(new java.io.ByteArrayInputStream(raw),
                new javax.sound.sampled.AudioFormat(fs,16,1,true,false),raw.length/2)){
            javax.sound.sampled.AudioSystem.write(in,javax.sound.sampled.AudioFileFormat.Type.WAVE,test);
        }
        manager.method_2011("tone/steady.wav",test);
        File wave=new File("driver.wav");
        Bridge.cycleMode(); // World -> native, then HRTF -> World in the loop
        for(int mode=1;mode<=2;mode++){
            Bridge.cycleMode();
            player.field_1599=player.field_1602=-3.7;
            player.field_1598=player.field_1601=64.5;
            for(int i=0;i<100;i++)manager.method_2013(player,1);
            Thread.sleep(120);
            if(stat("mode")!=mode)throw new AssertionError("Wrong carrier mode");
            long events=stat("events"),solves=stat("solves"),underruns=stat("underruns");
            long from=wave.length(),start=System.nanoTime();
            manager.method_2015("tone.steady",.5f,64.5f,.5f,1,1);
            while(System.nanoTime()-start<2_950_000_000L){
                double t=(System.nanoTime()-start)*1e-9;
                double u=Math.min(1,(t%.8)/.62);
                player.field_1598=player.field_1601;
                player.field_1601=64.5+5*u*(1-u);
                manager.method_2013(player,1);Thread.sleep(16);
            }
            System.out.printf("CARRIER mode=%d bytes=%d..%d active=%d solves=%d underruns=%d%n",
                mode,from,wave.length(),stat("events")-events,stat("solves")-solves,stat("underruns")-underruns);
            System.out.println("CARRIER_END: "+Bridge.status());
            if(stat("events")!=events+1||stat("solves")<=solves+1||stat("failed")!=0||stat("voices")>1)
                throw new AssertionError("Expected one successfully decoded moving carrier");
        }
        Bridge.leave();
        player.field_1598=player.field_1601=64.5;player.field_1599=player.field_1602=.5;
        for(int i=0;i<100;i++)manager.method_2013(player,1);
    }

    /** Re-issue 2.578-second game sounds at a fixed cadence while the player turns. */
    private static void soak(class_617 manager,class_127 player,int seconds)throws Exception{
        long start=System.nanoTime(),next=start,end=start+seconds*1000000000L;
        long before=stat("underruns"),events=stat("events"),max=0,polled=0,samples=0;
        int n=0,skipped=0;
        while(System.nanoTime()<end){
            long now=System.nanoTime();
            if(now>=next){
                double a=(n%16)*Math.PI/8;
                manager.method_2015("liquid.water",.5f+3*(float)Math.cos(a),64.5f,.5f+3*(float)Math.sin(a),.08f,1);
                n++;next+=161_152_000L;
                // Don't inject stale bursts if the test host was taken off CPU for a long time.
                while(now>=next){next+=161_152_000L;skipped++;}
            }
            player.field_1608=player.field_1606;
            player.field_1606=(float)((now-start)*27e-9);
            manager.method_2013(player,1);
            if(now-start>=3_000_000_000L){
                long count=stat("voices");max=Math.max(max,count);polled+=count;samples++;
            }
            Thread.sleep(16);
        }
        System.out.printf(java.util.Locale.ROOT,
            "SOAK: %ds, target 16, requested %d, accepted %d, skipped schedule %d, mean active %.2f, peak %d, new underruns %d%n",
            seconds,n,stat("events")-events,skipped,polled/(double)Math.max(1,samples),max,stat("underruns")-before);
        System.out.println("SOAK_END: "+Bridge.status());
        if(stat("failed")!=0||stat("events")==events)throw new AssertionError("soak processing failed");
    }
}
