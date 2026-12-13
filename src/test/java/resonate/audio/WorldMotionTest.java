package resonate.audio;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.util.List;
import java.util.Locale;
import resonate.geo.*;

/** A direct-only motion test cannot expose a pitch shift of the reflection.
 * Runnable against the stock 0.1.3 JAR with -Dresonate.reportOnly=true.
 * Serialize the rendered PCM only on request, for an independent FFT or A/B.
 */
public final class WorldMotionTest {
    private static final int R=48000, N=Mixer.BLOCK, BLOCKS=750, LENGTH=N*BLOCKS;
    private static final Vec SOURCE=new Vec(.5,1.5,.5);
    private static final Hrtf h=load();
    private static final Acoustics engine=new Acoustics();
    private static final Grid FLOOR=(x,y,z)->y<0?16:0;
    private static final Grid STONE=(x,y,z)->y<0||y>=4||z>=5||z<-9||x<-4||x>=5?16:0;
    private static final Grid CEILING=(x,y,z)->y>=4?16:0;
    private static Hrtf load(){try{return Hrtf.load(null);}catch(IOException e){throw new AssertionError(e);}}
    private record Tone(float[] data) implements Signal {
        public int rate(){return R;}
        public long ready(){return data.length;}
        public boolean finished(){return true;}
        public float mono(long i){return data[(int)i];}
    }
    private static Tone tone(int f){
        float[] x=new float[LENGTH];
        for(int i=0;i<x.length;i++){
            double t=2*Math.PI*i/R;
            x[i]=(float)(f==0?.09*Math.sin(440*t)+.06*Math.sin(660*t)+.042*Math.sin(880*t)
                +.033*Math.sin(1760*t)+.021*Math.sin(2640*t):.12*Math.sin(f*t));
        }
        return new Tone(x);
    }
    private static Vec eye(String movement,double t){
        double u=Math.min(1,(t%.8)/.62), j=movement.equals("jump")?5*u*(1-u):0;
        double d=4.2+(movement.equals("walk")?1.8-3.6*Math.abs((t%2)-1):0);
        return new Vec(.5,1.5+j,.5-d);
    }
    private static Result scene(Vec head,String name){
        Result r=engine.trace(name.equals("floor")?FLOOR:name.equals("ceiling")?CEILING:STONE,head,SOURCE,2);
        Path dry=r.paths().get(0);
        switch(name){
            case "hrtf":
                float gain=(float)(1/dry.length());
                return new Result(List.of(new Path(0,SOURCE,dry.length(),gain,gain,gain)),0,0,0,0);
            case "direct": return new Result(List.of(dry),0,0,0,0);
            case "early": return new Result(r.paths(),0,0,0,0);
            case "late": return new Result(List.of(dry),r.rtLow(),r.rtMid(),r.rtHigh(),r.wet());
            case "isolated": case "edge":
                // Same gains and arrival directions at *every* block. The
                // only independent variable is the excess propagation time.
                Vec up=new Vec(head.x(),10,head.z()),down=new Vec(head.x(),-10,head.z());
                double extra=Math.hypot(4.2,head.y()+1.5)-dry.length();
                long key=name.equals("edge")?(1L<<62)+7:7;
                return new Result(List.of(new Path(0,up,4.2,.23f,.23f,.23f),
                   new Path(key,down,4.2+extra,.145f,.145f,.145f)),0,0,0,0);
            default: return r;
        }
    }
    static short[] render(String room,String movement,int f)throws IOException{
        Mixer m=new Mixer(h);
        Voice v=new Voice(tone(f),SOURCE,1,1,1,false,0);
        v.slotQuality=2;
        short[] frame=new short[2*N],out=new short[2*LENGTH];
        Vec last=null;int tick=0;
        for(int i=0;i<BLOCKS;i++){
            Vec pos=eye(movement,i*N/(double)R);m.head=new Pose(pos,0,0);
            if(last==null||(i-tick>=4&&Pose.distance(pos,last)>=.075)){
                tick=i;last=pos;v.solution=scene(pos,room);
                if(i==0)m.enqueue(v);
            }
            m.render(frame);System.arraycopy(frame,0,out,i*2*N,2*N);
        }
        if(m.saturated!=0||m.steals!=0||m.corrections!=0)throw new AssertionError("Invalid signal control: clipping, lost voice or timeline correction");
        String dir=System.getProperty("resonate.pcm");
        if(dir!=null){
            ByteBuffer data=ByteBuffer.allocate(out.length*2).order(ByteOrder.LITTLE_ENDIAN);
            data.asShortBuffer().put(out);
            Files.write(java.nio.file.Path.of(dir,room+"-"+movement+"-"+f+".pcm"),data.array());
        }
        return out;
    }
    // Parseval minus the narrow band, both ears jointly. 4 complete jumps
    // after 0.8 seconds of warm-up. Hann window suppresses leakage at endpoints.
    private static double outside(short[] pcm,int f){
        int n=R*32/10,first=LENGTH-n;
        double total=0,inside=0;
        double[] x=new double[n],y=new double[n];
        for(int i=0;i<n;i++){
            double hann=.5-.5*Math.cos(i*2*Math.PI/n);
            x[i]=pcm[2*(i+first)]*hann;y[i]=pcm[2*(i+first)+1]*hann;
            total+=x[i]*x[i]+y[i]*y[i];
        }
        for(int k=(int)Math.ceil((f-13)*n/(double)R);k<=(f+13)*n/(double)R;k++){
            double step=2*Math.PI*k/n,c=Math.cos(step),s=Math.sin(step);
            double a=1,b=0,l=0,m=0,r=0,w=0;
            for(int i=0;i<n;i++){
                l+=a*x[i];m+=b*x[i];r+=a*y[i];w+=b*y[i];
                double t=a*c-b*s;b=b*c+a*s;a=t;
            }
            inside+=l*l+m*m+r*r+w*w;
        }
        if(!(total>1e6))throw new AssertionError("Silence");
        return 10*Math.log10(Math.max(1e-12,1-2*inside/(total*n)));
    }
    public static void main(String[] args)throws Exception{
        boolean ok=true;
        for(String name:new String[]{"isolated","edge","hrtf","direct","late","early","floor","ceiling","room"}){
            short[] wave=render(name,"jump",1800);
            double db=outside(wave,1800);
            System.out.printf(Locale.ROOT,"WORLD_MOTION %s: %.2f dB outside 1800 +/- 13 Hz%n",name,db);
            if(name.equals("isolated")||name.equals("edge")){
                short[] control=render(name,"still",1800);
                if(!java.util.Arrays.equals(wave,control)||db>-65)ok=false;
            }else if(db>-19)ok=false;
        }
        if(!ok&&!Boolean.getBoolean("resonate.reportOnly"))throw new AssertionError("Delay modulation with Doppler off");
        if(ok)System.out.println("WORLD_MOTION_PASS");
        if(System.getProperty("resonate.pcm")!=null)
            for(String name:new String[]{"room","floor","ceiling","direct","late","early"})
                for(String motion:new String[]{"jump","walk","still"})
                    for(int f:new int[]{0,440,1000,1800,3200})
                        if(f!=1800||!motion.equals("jump"))render(name,motion,f);
    }
}
