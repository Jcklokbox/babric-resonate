package resonate.audio;

import java.util.*;
import resonate.geo.*;

public final class FieldAudioTest {
    private static final int R=48000,N=Mixer.BLOCK;
    private static void check(boolean pass,String why){if(!pass)throw new AssertionError(why);}
    private static int crossing(double[] edc,double db){
        double threshold=edc[0]*Math.pow(10,db/10);
        for(int i=0;i<edc.length;i++)if(edc[i]<threshold)return i;
        throw new AssertionError("never crossed "+db+" dB");
    }
    private static void tail(float seconds){
        Decay tank=new Decay();
        float[] send=new float[N],a=new float[N],b=new float[N];
        int len=N*480;
        double[] edc=new double[len];
        int audible=0,first=-1,hits=0;
        double ll=0,rr=0,lr=0;
        for(int t=0;t<len;t+=N){
            Arrays.fill(a,0);Arrays.fill(b,0);
            send[0]=t==0?1:0;
            tank.process(send,a,b,seconds,seconds,seconds);
            for(int i=0;i<N;i++){
                double e=a[i]*a[i]+b[i]*b[i];
                check(Double.isFinite(e),"tail finite");
                edc[t+i]=e;
                if(e>1e-12&&first<0)first=t+i;
                if(t+i>=R*.065&&t+i<R*.120){hits++;if(e>1e-10)audible++;}
                if(t+i>=R*.060&&t+i<R*.35){ll+=a[i]*a[i];rr+=b[i]*b[i];lr+=a[i]*b[i];}
            }
        }
        for(int i=len-2;i>=0;i--)edc[i]+=edc[i+1];
        double estimate=3.*(crossing(edc,-25)-crossing(edc,-5))/R;
        double corr=lr/Math.sqrt(ll*rr),density=audible/(double)hits;
        System.out.printf(Locale.ROOT,"TAIL target %.2f s, T20 %.3f s; first %.2f ms; density %.3f; L/R correlation %.3f%n",seconds,estimate,first*1000./R,density,corr);
        if(!Boolean.getBoolean("resonate.reportOnly")){
            check(Math.abs(estimate-seconds)<seconds*.12,"RT60 via integrated decay");
            check(Math.abs(corr)<.28&&density>.85,"sufficient diffusion");
        }
        tank.clear();Arrays.fill(a,0);Arrays.fill(b,0);
        for(int t=0;t<N*24;t+=N){
            tank.process(send,a,b,0,0,0);
            for(int i=0;i<N;i++)check(a[i]==0&&b[i]==0,"tail survives epoch change");
        }
    }
    private record Bursts() implements Signal {
        public int rate(){return R;}
        public long ready(){return R;}
        public boolean finished(){return true;}
        public float mono(long i){return i==0||i==R/2?.7f:0;}
    }
    private static int peak(short[] p,int start,int stop){
        int k=start;for(int i=start;i<stop;i++)if(Math.abs(p[i])>Math.abs(p[k]))k=i;
        check(Math.abs(p[k])>30,"missing echo");return k;
    }
    private static void clock()throws Exception{
        Vec l=new Vec(.5,1.5,.5),s=new Vec(.5,1.5,4.5);
        Mixer m=new Mixer(Hrtf.load(null));m.head=new Pose(l,0,0);m.travel=false;
        Voice v=new Voice(new Bursts(),s,1,1,1,false,0);
        short[] frame=new short[2*N],out=new short[R+N];
        for(int i=0;i<R;i+=N){
            double extra=i==0?6.86:3.43;
            v.solution=new Result(List.of(new Path(0,s,4,.2f,.2f,.2f),new Path(7,s,4+extra,.1f,.1f,.1f)),0,0,0,0);
            if(i==0)m.enqueue(v);
            m.render(frame);for(int j=0;j<N;j++)out[i+j]=frame[2*j];
        }
        int first=peak(out,800,1100)-peak(out,0,128);
        int next=peak(out,24350,24600)-peak(out,24000,24128);
        check(Math.abs(first-960)<=1&&Math.abs(next-480)<=1,"in-flight echo displaced, or clock did not re-arm after silence");
        for(int i=350;i<650;i++)check(out[i]==0,"replayed wavefront");
        System.out.printf(Locale.ROOT,"CLOCK protected in-flight %.2f ms, refreshed after silence %.2f ms%n",first/48.,next/48.);
    }
    public static void main(String[] args)throws Exception{
        tail(.6f);tail(1.6f);
        if(!Boolean.getBoolean("resonate.reportOnly"))clock();
        System.out.println("FIELD_AUDIO_PASS");
    }
}
