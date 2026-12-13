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
    static void scene(String id,Sample input,Grid g,int mode,double distance)throws Exception{
        Mixer m=new Mixer(h);
        Voice v=new Voice(input,source,1,1,1,false,0);
        v.slotQuality=2;
        short[] out=new short[2*N];ByteBuffer bytes=ByteBuffer.allocate(4*N*COUNT).order(ByteOrder.LITTLE_ENDIAN);
        Vec pos=new Vec(.5,1.5,.5-distance);
        m.head=new Pose(pos,0,0);
        Result r=a.trace(g,pos,source,2);
        v.solution=mode==5?new Result(List.of(r.paths().get(0)),0,0,0,0):r;
        m.enqueue(v);
        for(int i=0;i<COUNT;i++){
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
        // A separate real-sample regression. Never included in the exported WAV.
        for(int i=0;i<11;i++){
            double d=1.0+i*.49;
            int width=3+i%3,end=2+i%4;
            for(int mode:new int[]{2,5})scene("bass-"+i+"-"+mode,portal,room(width,5,end),mode,d);
        }
    }
}
