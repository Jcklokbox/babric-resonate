package resonate.audio;

import java.nio.*;
import java.util.*;
import resonate.geo.*;

/** Deterministic isolation, compiled against the stock 0.2.0 API. Reads the
 * local test portal, never writes game PCM or needs a sound device. */
public final class LevelLab {
    private static final int R=48000,N=Mixer.BLOCK,COUNT=410;
    private static final Vec source=new Vec(.5,1.5,.5);
    private static final Grid room=(x,y,z)->y<0||y>=4||z>=5||z<-9||x<-4||x>=5?16:0;
    private static final Grid slab=(x,y,z)->(y==-1||y==5)&&x>=-4&&x<=4&&z>=-8&&z<=2?16:0;
    private static final Grid air=(x,y,z)->0;
    private static final Hrtf h=load();
    private static Hrtf load(){try{return Hrtf.load(null);}catch(Exception e){throw new AssertionError(e);}}
    private static final Acoustics a=new Acoustics();
    private record Sample(float[] v,int rate) implements Signal{
        public boolean finished(){return true;}
        public long ready(){return v.length;}
        public float mono(long frame){return v[(int)frame];}
    }
    private static Vec ear(double distance,boolean motion,double t){
        double u=motion?Math.min(1,(t%.8)/.62):0;
        return new Vec(.5,1.5+5*u*(1-u),.5-distance+(motion?.31*Math.sin(t*5.2):0));
    }
    private static double render(Sample input,Grid g,double distance,boolean motion,String part)throws Exception{
        Mixer m=new Mixer(h);
        Voice v=new Voice(input,source,1,.25f,1,false,0);
        v.slotQuality=2;
        short[] frame=new short[2*N];
        Vec last=null;double power=0;
        for(int i=0;i<COUNT;i++){
            Vec pos=ear(distance,motion,i*N/(double)R);m.head=new Pose(pos,0,0);
            if(last==null||i%4==0&&Pose.distance(last,pos)>=.075){
                last=pos;
                Result r=a.trace(g,pos,source,2);
                Path d=r.paths().get(0);
                float inv=(float)Math.min(1,1/d.length());
                List<Path> paths=r.paths();
                if(part.equals("hrtf"))paths=List.of(new Path(0,source,d.length(),inv,inv,inv));
                if(part.equals("direct")||part.equals("late"))paths=List.of(d);
                boolean late=part.equals("world")||part.equals("late");
                if(part.equals("first"))paths=paths.stream().filter(p->p.order()<2).toList();
                v.solution=new Result(paths,r.rtLow(),r.rtMid(),r.rtHigh(),late?r.wet():0);
                if(i==0)m.enqueue(v);
            }
            m.render(frame);
            if(i>=47)for(short s:frame)power+=s*(double)s;
        }
        if(m.saturated!=0)throw new AssertionError("Limiter in isolation");
        return 10*Math.log10(power);
    }
    private static void report(Sample x,String label,Grid g,double d,boolean motion)throws Exception{
        double ref=render(x,g,d,motion,"hrtf");
        System.out.printf(Locale.ROOT,"%-18s HRTF %.2f dB rel. PCM energy; vs HRTF:",label,ref);
        for(String part:new String[]{"direct","late","first","early","world"}){
            double e=render(x,g,d,motion,part);
            System.out.printf(Locale.ROOT," %s %+.2f",part,e-ref);
        }
        System.out.println();
    }
    public static void main(String[] args)throws Exception{
        byte[] raw=java.nio.file.Files.readAllBytes(java.nio.file.Path.of("portal.f32"));
        float[] x=new float[raw.length/4];ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(x);
        Sample clip=new Sample(x,44100);
        report(clip,"portal empty",air,1.85,true);
        report(clip,"portal floor", (i,j,k)->j<0?16:0,1.85,true);
        report(clip,"portal ceiling",(i,j,k)->j>=5?16:0,1.85,true);
        report(clip,"portal slabs",slab,1.85,true);
        report(clip,"portal slabs still",slab,1.85,false);
        for(int f:new int[]{93,167,440,1000,1800,3200}){
            float[] tone=new float[COUNT*N];
            for(int i=0;i<tone.length;i++)tone[i]=(float)(.6*Math.sin(2*Math.PI*f*i/R));
            report(new Sample(tone,R),"room "+f,room,4.2,true);
        }
    }
}
