package resonate.audio;
import java.io.*;
import java.util.*;
import java.nio.*;
import java.nio.file.Files;
import resonate.geo.*;
public class ListeningLab {
    static final int R=48000, N=256, COUNT=816;
    static final Vec source=new Vec(.5,1.5,.5);
    static Hrtf h;
    static final Acoustics a=new Acoustics();
    static final Grid air=(x,y,z)->0;
    static Grid room(int width,int height,int end){
        return (x,y,z)->{
            if(y<0||y>=height||x<1-width||x>width||z<-8||z>=end)return 16;
            if(z==0&&x>=-1&&x<=2&&y<=4)return (x==-1||x==2||y==0||y==4?49:90)<<4;
            return 0;
        };
    }
    static class Sample implements Signal{
        int fs;float[] x;
        Sample(int fs,float[] x){this.fs=fs;this.x=x;}
        public int rate(){return fs;}
        public boolean finished(){return true;}
        public long ready(){return x.length;}
        public float mono(long frame){return x[(int)frame];}
    }
    static Sample carrier(int f){
        float[] x=new float[5*R];for(int i=0;i<x.length;i++)x[i]=(float)(.22*Math.sin(2*Math.PI*f*i/R));return new Sample(R,x);
    }
    static Vec eye(String motion,double t,double d){
        double x=.5,y=1.5;
        if(motion.equals("walk"))d+=1.8-3.6*Math.abs((t%2)-1);
        if(motion.equals("jump")){double u=Math.min(1,(t%.8)/.62);y+=4*1.25*u*(1-u);}
        if(motion.equals("near"))d+=Math.sin(t*4*Math.PI)*.145;
        if(motion.equals("circle")){x+=Math.sin(Math.PI*t)*d;d*=Math.cos(Math.PI*t);}
        return new Vec(x,y,.5-d);
    }
    static void scene(String id,Sample input,Grid g,int mode,boolean travel,String movement,double start,boolean show)throws Exception{
        Mixer m=new Mixer(h);m.travel=travel;
        Voice v=new Voice(input,source,1,1,1,false,0);
        v.slotQuality=2;
        short[] out=new short[2*N];ByteBuffer bytes=ByteBuffer.allocate(4*N*COUNT).order(ByteOrder.LITTLE_ENDIAN);
        Vec last=null;int tick=0;int refreshes=0;
        for(int i=0;i<COUNT;i++){
            double t=i*N/(double)R;
            Vec p=eye(movement,t,start);
            m.head=new Pose(p,0,0);
            double distance=m.head.distance(source);
            if(last==null||(i-tick>=4&&m.head.distance(last)>=.075)){
                refreshes++;last=p;tick=i;
                float gain=(float)Math.min(1,1/distance);
                Result r=mode==1?new Result(List.of(new resonate.geo.Path(0,source,distance,gain,gain,gain)),0,0,0,0):a.trace(g,p,source,2);
                if(mode==3)r=new Result(r.paths(),0,0,0,0);
                if(mode==4)r=new Result(List.of(r.paths().get(0)),r.rtLow(),r.rtMid(),r.rtHigh(),r.wet());
                if(mode==5)r=new Result(List.of(r.paths().get(0)),0,0,0,0);
                v.solution=r;
                if(i==0){m.enqueue(v);}
            }
            m.render(out);for(short sample:out)bytes.putShort(sample);
        }
        if(m.saturated>0)System.out.println(id+" limiter="+m.saturated);
        Files.write(java.nio.file.Path.of(dir,id+".pcm"),bytes.array());
    }
    static String dir;
    public static void main(String[] args)throws Exception{
        dir=args[0];Files.createDirectories(java.nio.file.Path.of(dir));h=Hrtf.load(null);
        byte[] raw=Files.readAllBytes(java.nio.file.Path.of("portal.f32"));
        float[] x=new float[raw.length/4];ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(x);
        Sample portal=new Sample(44100,x);
        // Original tones only for the shareable A/B; no game sample here.
        float[] pad=new float[R*5],hum=new float[R*5];
        for(int i=0;i<pad.length;i++){
            double t=2*Math.PI*i/R;
            pad[i]=(float)(.14*Math.sin(440*t)+.115*Math.sin(660*t)+.065*Math.sin(880*t)+.048*Math.sin(1760*t)+.028*Math.sin(2640*t));
            hum[i]=(float)(.19*Math.sin(101*t+.19*Math.sin(1.3*t))+.035*Math.sin(202*t)+.011*Math.sin(505*t)+.009*Math.sin(808*t));
        }
        scene("chord-walk",new Sample(R,pad),air,1,true,"walk",4.2,false);
        scene("chord-jump",new Sample(R,pad),air,1,true,"jump",1.66,false);
        scene("drone",new Sample(R,hum),room(5,5,2),2,true,"still",4.92,false);
        String[] moves={"walk","near","jump","still"};
        for(String motion:moves){
            double d=motion.equals("near")?1.85:motion.equals("jump")?1.66:4.2;
            for(int f:new int[]{440,1000,1800,3200}){
                String name=motion+"-"+f;
                scene(name+"-shift",carrier(f),air,1,true,motion,d,false);
                if(f==1800)scene(name+"-dry",carrier(f),air,1,false,motion,d,false);
            }
            for(int mode=1;mode<=5;mode++)scene(motion+"-portal-"+mode,portal,room(4,5,4),mode,true,motion,d,mode==2);
        }
        for(int i=0;i<11;i++){
            double d=1.0+i*.49;
            int width=3+i%3,end=2+i%4;
            for(int mode:new int[]{2,5})scene("bass-"+i+"-"+mode,portal,room(width,5,end),mode,true,"still",d,mode==2);
        }
    }
}
