package resonate.audio;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import resonate.geo.*;

/** Deterministic, no sound driver. A steady carrier exposes phase hops during movement. */
public final class MotionTest {
    private static final int R=48000, N=Mixer.BLOCK, BLOCKS=606;
    private static final Vec SOURCE=new Vec(.5,1.5,.5);
    private static final double F=1800;
    private static final class Tone implements Signal{
        final float[] samples=new float[4*R];
        Tone(){for(int i=0;i<samples.length;i++)samples[i]=(float)(.22*Math.sin(2*Math.PI*F*i/R));}
        public long ready(){return samples.length;}
        public int rate(){return R;}
        public boolean finished(){return true;}
        public float mono(long i){return samples[(int)i];}
    }
    private static final Tone test=new Tone();
    private static Vec eye(String pattern,double t){
        double y=1.5,d=4.2;
        if(pattern.equals("walk"))d+=1.8-3.6*Math.abs((t%2)-1);
        if(pattern.equals("near"))d=1.85+Math.sin(4*Math.PI*t)*.145;
        if(pattern.equals("jump")){double u=Math.min(1,(t%.8)/.62);y+=5*u*(1-u);d=1.66;}
        return new Vec(.5,y,.5-d);
    }
    static double[] measure(Hrtf h,String movement,boolean travel){
        Mixer m=new Mixer(h);m.travel=travel;
        Voice v=new Voice(test,SOURCE,1,1,1,false,0);
        short[] frame=new short[2*N],left=new short[N*BLOCKS];
        Vec last=null;int tick=0;
        for(int i=0;i<BLOCKS;i++){
            Vec pos=eye(movement,i*N/(double)R);m.head=new Pose(pos,0,0);
            if(last==null||(i-tick>=4&&Pose.distance(pos,last)>=.075)){
                tick=i;last=pos;
                double d=Pose.distance(pos,SOURCE);float a=(float)(1/d);
                v.solution=new Result(List.of(new Path(0,SOURCE,d,a,a,a)),0,0,0,0);
                if(i==0)m.enqueue(v);
            }
            m.render(frame);for(int j=0;j<N;j++)left[i*N+j]=frame[j*2];
        }
        // 5 ms = exactly nine cycles. Compare each window against 45 ms local
        // energy, and measure unwrapped phase concentration separately.
        double[] power=new double[left.length/240],dip=new double[power.length];
        int n=0,k=0;double sumX=0,sumY=0;
        for(int i=0;i<power.length;i++){
            double x=0,y=0;
            for(int j=0;j<240;j++){
                double a=left[i*240+j],phase=2*Math.PI*F*j/R;
                power[i]+=a*a;x+=a*Math.cos(phase);y+=a*Math.sin(phase);
            }
            if(i>22){
                double length=Math.max(1,Math.hypot(x,y));
                sumX+=x/length;sumY+=y/length;n++;
            }
        }
        for(int i=23;i<power.length-5;i++){
            double local=0;for(int j=i-4;j<=i+4;j++)local+=power[j];
            dip[k++]=10*Math.log10(Math.max(.0000001,9*power[i]/Math.max(1,local)));
        }
        Arrays.sort(dip,0,k);
        return new double[]{dip[k/100],Math.hypot(sumX,sumY)/n};
    }
    public static void main(String[] args)throws Exception{
        Hrtf h=Hrtf.load(null);boolean ok=true;
        for(String motion:new String[]{"still","walk","near","jump"}){
            double[] normal=measure(h,motion,true),control=measure(h,motion,false);
            System.out.printf(Locale.ROOT,"MOTION %s: p01 dip %.3f dB; phase concentration %.4f, travel-off control %.4f%n",motion,normal[0],normal[1],control[1]);
            if(normal[0]<-1.6||normal[1]+.015<control[1])ok=false;
        }
        if(!ok&&!Boolean.getBoolean("resonate.reportOnly"))throw new AssertionError("Carrier repeatedly cancelled while moving");
        if(ok)System.out.println("MOTION_PASS");
    }
}
