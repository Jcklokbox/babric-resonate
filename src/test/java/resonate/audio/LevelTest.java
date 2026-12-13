package resonate.audio;

import java.util.*;
import resonate.geo.*;

/** Deterministic gain, occlusion, polarity and headroom regressions in the shipping mixer. */
public final class LevelTest {
    private static final Vec O=new Vec(.5,1.5,.5);
    private static final int R=Hrtf.RATE,N=Mixer.BLOCK;
    private static final Acoustics a=new Acoustics();
    private static Hrtf h;
    private static void check(boolean ok,String name){if(!ok)throw new AssertionError(name);}
    private static final class Tone implements Signal {
        private final float[] data=new float[R];
        Tone(int hz){for(int i=0;i<R;i++)data[i]=(float)Math.sin(2*Math.PI*hz*i/R);}
        public long ready(){return R;}
        public int rate(){return R;}
        public boolean finished(){return true;}
        public float mono(long i){return data[(int)i];}
    }
    private record Reading(double l,double r,int peak,long limited){
        double power(){return l+r;}
        double balance(){return 10*Math.log10(l/r);}
        double db(Reading other){return 10*Math.log10(power()/other.power());}
    }
    private static Reading measure(Result field,int hz,int quality,int voices,float master,boolean beta,boolean eq,boolean guard){
        Mixer m=new Mixer(h);
        m.travel=false;m.head=new Pose(O,0,0);m.master=master;
        m.betaRange=beta;m.profileEQ=eq;m.reflectionGuard=guard;
        Tone input=new Tone(hz);
        for(int i=0;i<voices;i++){
            Voice v=new Voice(input,field.paths().get(0).via(),1,voices==1?.1f:1,1,false,0);
            v.slotQuality=quality;v.solution=field;m.enqueue(v);
        }
        short[] frame=new short[2*N];int peak=0;double l=0,r=0;
        for(int i=0;i<94;i++){
            m.render(frame);
            for(short x:frame)peak=Math.max(peak,Math.abs((int)x));
            if(i<34)continue;
            for(int j=0;j<frame.length;j+=2){
                l+=frame[j]*(double)frame[j];r+=frame[j+1]*(double)frame[j+1];
            }
        }
        check(m.voices==voices&&m.steals==0,"missing sources");
        return new Reading(l,r,peak,m.saturated);
    }
    private static Reading normal(Result field,int hz){
        return measure(field,hz,3,1,1,true,true,true);
    }
    private static Result dry(double d,boolean side){
        float g=(float)Math.min(1,1/d);
        Vec s=new Vec(O.x()+(side?d:0),O.y(),O.z()+(side?0:d));
        return new Result(List.of(new Path(0,s,d,g,g,g)),0,0,0,0);
    }
    private static void distance(){
        for(double r:new double[]{1,2,4,8})for(double d:new double[]{0,.5,1,2,4,8,12,15.9,16,24,32,63,64,100}){
            double actual=Math.min(1,r/Math.max(.001,d))*Voice.range(d,r);
            check(Math.abs(actual-Math.max(0,1-d/(16*r)))<1e-6,"distance/radius "+d+"/"+r);
        }
        Reading at1=normal(dry(1,false),1000);
        for(double d:new double[]{.5,2,4,8,14,15.5,16,17}){
            Reading at=normal(dry(d,false),1000);
            if(d>=16)check(at.peak==0,"range cutoff");
            else check(Math.abs(at.db(at1)-20*Math.log10((16-d)/15))<.08,"linear output "+d);
        }
        double inverse=measure(dry(8,false),1000,3,1,1,false,true,true).db(
                measure(dry(4,false),1000,3,1,1,false,true,true));
        check(Math.abs(inverse+6.02)<.05,"opt-in inverse distance");
        System.out.printf(Locale.ROOT,"RANGE 4/8 blocks: beta %+.2f dB; inverse %+.2f dB; cutoff and extended range PASS%n",
                normal(dry(8,false),1000).db(normal(dry(4,false),1000)),inverse);
    }
    private static void colour(){
        Result side=dry(4,true);
        for(int f:new int[]{100,200,1000,2400,6000}){
            Reading on=normal(side,f),off=measure(side,f,3,1,1,true,false,true);
            Reading reduced=measure(side,f,0,1,1,true,true,true);
            double diff=Math.abs(on.balance()-off.balance());
            check(diff<.12,"interaural level difference "+f);
            if(f==100)check(on.db(off)>8&&on.db(off)<11,"common bass compensation");
            if(f>=1000)check(on.db(off)>0&&on.db(off)<3,"no full-band bass boost");
            System.out.printf(Locale.ROOT,"PROFILE %d Hz side: EQ %+.2f dB; ILD change %.3f dB; short FIR vs full %+.2f dB%n",
                    f,on.db(off),diff,reduced.db(on));
        }
    }
    private static void walls(){
        Vec s=new Vec(.5,1.5,6.5);
        Grid wall=(x,y,z)->z==3?16:0;
        Result closed=a.trace(wall,O,s,2),open=a.trace((x,y,z)->0,O,s,2);
        double lo=normal(closed,100).db(normal(open,100)),hi=normal(closed,4000).db(normal(open,4000));
        check(lo<-10&&hi<lo-6,"opaque wall not muffled");
        System.out.printf(Locale.ROOT,"WALL 1 m stone vs open: 100 Hz %.2f dB, 4000 Hz %.2f dB%n",lo,hi);
    }
    private static void phase(){
        Result d=dry(2,false);
        Path p=d.paths().get(0);
        Reading ref=normal(d,1000);
        for(int lag:new int[]{24,48}){
            Path q=new Path(10,p.via(),2+lag*343./R,.35f,.35f,.35f);
            Result field=new Result(List.of(p,q),0,0,0,0);
            double raw=measure(field,1000,3,1,1,true,true,false).db(ref),safe=normal(field,1000).db(ref);
            if(lag==24)check(raw<-5&&safe>-1.2&&safe<0,"destructive pressure control");
            else check(Math.abs(safe-raw)<.01&&safe>2,"unnecessary attenuation");
            System.out.printf(Locale.ROOT,"PHASE lag=%d frames, unguarded %.2f dB guarded %.2f dB vs direct%n",lag,raw,safe);
        }
    }
    private static void stress(){
        Result side=dry(1,true);
        Reading loud=measure(side,1000,3,32,1,true,true,true);
        Reading quiet=measure(side,1000,3,32,.01f,true,true,true);
        Reading mute=measure(side,1000,3,32,0,true,true,true);
        check(loud.limited>0&&loud.peak<=31785&&loud.peak>31000,"stereo ceiling");
        check(quiet.limited==0&&quiet.peak>2000&&mute.peak==0&&mute.limited==0,"post-slider protection");
        System.out.printf(Locale.ROOT,"PEAK 32 coincident full-level voices: %d/32767; limited blocks %d; 1%% slider: %d/32767, limited %d; mute: %d%n",
                loud.peak,loud.limited,quiet.peak,quiet.limited,mute.peak);
    }
    public static void main(String[] args)throws Exception{
        h=Hrtf.load(null);distance();colour();walls();phase();stress();
        System.out.println("LEVEL_TEST_PASS");
    }
}
