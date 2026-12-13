package resonate.audio;

import java.io.*;
import java.util.*;
import javax.sound.sampled.*;
import resonate.geo.*;

/** Impulse checks, equal-level blind drills, a short stereo demo and a render-only stress probe. */
public final class AudioTest {
    private static final int RATE=48000, N=Mixer.BLOCK;
    private static final Vec O=new Vec(.5,1.36,.5);
    private static final Grid AIR=(x,y,z)->0;
    private static final Acoustics engine=new Acoustics();
    private static Hrtf h;
    private static final class Tone implements Signal{
        final float[] values;
        Tone(float[] data){values=data;}
        public long ready(){return values.length;}
        public int rate(){return RATE;}
        public boolean finished(){return true;}
        public float mono(long i){return values[(int)i];}
    }
    private static void require(boolean ok,String name){if(!ok)throw new AssertionError(name);}
    private static double energy(short[] pcm,int ch){double e=0;for(int i=ch;i<pcm.length;i+=2)e+=pcm[i]*(double)pcm[i];return e;}
    private static int first(short[] pcm,int ch){for(int i=ch;i<pcm.length;i+=2)if(Math.abs(pcm[i])>20)return i/2;return -1;}
    private static int peak(short[] pcm,int min,int max){int k=min;for(int i=min;i<max;i++)if(Math.abs(pcm[2*i])>Math.abs(pcm[2*k]))k=i;return k;}
    private static short[] impulse(Vec source,Grid grid,Pose pose,boolean travel){
        Mixer m=new Mixer(h);m.head=pose;m.travel=travel;
        Voice v=new Voice(new Tone(new float[]{.8f}),source,1,1,1,false,0);
        v.solution=engine.trace(grid,pose.pos(),source,2);
        m.enqueue(v);short[] out=new short[32*N],block=new short[2*N];
        for(int i=0;i<16;i++){m.render(block);System.arraycopy(block,0,out,i*2*N,2*N);}
        require(v.done,"voice cleanup");return out;
    }
    private static void impulses(){
        Pose forward=new Pose(O,0,0);
        short[] left=impulse(new Vec(4.5,1.36,.5),AIR,forward,false);
        short[] right=impulse(new Vec(-3.5,1.36,.5),AIR,forward,false);
        require(first(left,0)<first(left,1)&&first(right,0)>first(right,1),"ipsilateral ear arrives first");
        for(int i=0;i<left.length;i++)require(left[i]==right[i^1],"mirror symmetry");
        require(energy(left,0)>energy(left,1)*1.5,"ILD");
        short[] front=impulse(new Vec(.5,1.36,4.5),AIR,forward,false);
        short[] back=impulse(new Vec(.5,1.36,-3.5),AIR,forward,false);
        short[] up=impulse(new Vec(.5,5.36,.5),AIR,forward,false);
        short[] down=impulse(new Vec(.5,-2.64,.5),AIR,forward,false);
        require(shapeDistance(front,back)>.15&&shapeDistance(up,down)>.15,"different normalized spectra");
        short[] turn=impulse(new Vec(.5,1.36,4.5),AIR,new Pose(O,Math.PI,0),false);
        require(shapeDistance(turn,back)<.001,"yaw anchored");
        short[] tilt=impulse(new Vec(.5,1.36,4.5),AIR,new Pose(O,0,Math.PI/2),false);
        require(shapeDistance(tilt,up)<.001,"pitch anchored");
        int propagation=first(impulse(new Vec(.5,1.36,10.5),AIR,forward,true),0)-first(front,0);
        require(Math.abs(propagation-480000.0/343)<3,"distance delay");
        double dy=Math.sqrt(10.86*10.86-16)/2;
        Pose eye=new Pose(new Vec(.5,6-dy,.5),0,0);Vec source=new Vec(.5,6-dy,4.5);
        short[] ceiling=impulse(source,(x,y,z)->y>=6?16:0,eye,false);
        short[] dry=impulse(source,AIR,eye,false);
        int echo=peak(ceiling,950,1088);
        require(Math.abs(echo-peak(ceiling,0,128)-960)<36&&Math.abs(ceiling[echo*2])>30&&dry[echo*2]==0,"20 ms acoustic echo in PCM");
        System.out.printf(Locale.ROOT,"ITD=%.3f ms, ILD=%.2f dB; normalized spectrum difference front/back=%.3f, up/down=%.3f; travel 10m=%.2f ms; echo=%.2f ms%n",
            (first(left,1)-first(left,0))/48.,10*Math.log10(energy(left,0)/energy(left,1)),shapeDistance(front,back),shapeDistance(up,down),propagation/48.,(echo-peak(ceiling,0,128))/48.);
    }
    private static double shapeDistance(short[] a,short[] b){
        double x=0,y=0,z=0;
        for(int k=1;k<=60;k++){
            double ra=0,ia=0,rb=0,ib=0;
            for(int t=0;t<128;t++){double ang=k*Math.PI*t/64,c=Math.cos(ang),s=Math.sin(ang);ra+=a[t*2]*c;ia+=a[t*2]*s;rb+=b[t*2]*c;ib+=b[t*2]*s;}
            double p=Math.hypot(ra,ia),q=Math.hypot(rb,ib);x+=p*p;y+=q*q;z+=p*q;
        }
        return Math.sqrt(Math.max(0,2-2*z/Math.sqrt(x*y)));
    }
    /** A wholly synthetic marimba + droplets, not copied Minecraft audio. */
    private static Tone notes(int seconds){
        Random rng=new Random(41293);
        float[] sample=new float[RATE*seconds];
        int[] scale={0,7,12,10,7,3,5,7};
        for(int beat=0;beat<seconds*4;beat++){
            double freq=329.628*Math.pow(2,scale[beat%8]/12.0);
            for(int i=0;i<19000&&beat*12000+i<sample.length;i++){
                double t=i/(double)RATE,p=t*freq*Math.PI*2;
                double sound=Math.sin(p)*Math.exp(-t*14)+.51*Math.sin(p*2.013)*Math.exp(-t*19)+.30*Math.sin(p*5.79)*Math.exp(-t*55);
                sound+=.55*rng.nextGaussian()*Math.exp(-t*60);
                sample[beat*12000+i]+=(float)((beat%2==0?.41:.25)*sound*(1-Math.exp(-i*.025)));
            }
        }
        return new Tone(sample);
    }
    private static Grid door(int open){
        return (x,y,z)->{
            if(y<0||y>=4)return 16;if(x!=0)return 0;
            if(open==3&&z==0&&y>=1&&y<=2)return 0;
            if((z==3||z==-3)&&y<2)return (64<<4)|(z<0?0:2)|(open==(z<0?1:2)?4:0)|(y==1?8:0);
            return 16;
        };
    }
    private static void demo(File f)throws Exception{
        int seconds=20;short[] out=new short[seconds*RATE*2],pcm=new short[N*2];Tone src=notes(seconds);
        Mixer m=new Mixer(h);Pose head=new Pose(O,0,0);m.head=head;
        Vec target=new Vec(.5,1.36,3.5);
        Voice v=new Voice(src,target,1.9,1,1,false,0);
        v.solution=engine.trace(AIR,O,target,2,1.9);m.enqueue(v);
        double[][] power=new double[4][2];
        int last=-1;
        for(int base=0;base<out.length/2;base+=N){
            double t=base/(double)RATE;
            if(t<8){
                m.head=new Pose(O,-Math.PI*t/4,Math.sin(t*Math.PI/4)*.26);
            }else{
                int k=Math.min(3,(int)((t-8)/3));
                if(k!=last){
                    Vec ear=new Vec(-2.5,1.36,.5),emitter=new Vec(3.35,1.36,.5);
                    m.head=new Pose(ear,-Math.PI/2,0);
                    v.source=emitter;
                    v.solution=engine.trace(door(new int[]{2,1,0,3}[k]),ear,emitter,2,4.5);
                    last=k;
                }
            }
            m.render(pcm);
            if(last>=0&&t>8+3*last+.1)for(int c=0;c<2;c++)power[last][c]+=energy(pcm,c);
            int length=Math.min(pcm.length,out.length-2*base);System.arraycopy(pcm,0,out,2*base,length);
        }
        for(int k=0;k<4;k++)System.out.printf(Locale.ROOT,"Door %d: R/L %.2f dB, power %.1f dB%n",k,10*Math.log10(power[k][1]/power[k][0]),10*Math.log10(power[k][1]+power[k][0]));
        require(power[0][1]>power[0][0]&&power[1][1]<power[1][0],"PCM follows the open doorway");
        require(power[3][0]+power[3][1] >10*(power[2][0]+power[2][1]),"opening a direct path restores level");
        for(int i=0;i<4800;i++){int p=out.length-1-i;out[p]=(short)(out[p]*(i/4800.));}
        wav(f,out);
    }
    private static void wav(File file,short[] data)throws Exception {
        byte[] raw=new byte[data.length*2];
        java.nio.ByteBuffer.wrap(raw).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(data);
        try(AudioInputStream in=new AudioInputStream(new ByteArrayInputStream(raw),new AudioFormat(RATE,16,2,true,false),data.length/2)){
            AudioSystem.write(in,AudioFileFormat.Type.WAVE,file);
        }
    }
    private static void bench(int n){
        Mixer m=new Mixer(h);m.head=new Pose(O,0,0);
        Tone sample=notes(8);
        Grid chamber=(x,y,z)->y<0||y>=6||x<-6||x>=7||z<-6||z>=7?16:0;
        int paths=0;
        for(int i=0;i<n;i++){
            double a=2*Math.PI*i/n;
            Vec p=new Vec(.5+Math.cos(a)*3,1.9,.5+Math.sin(a)*3);
            Voice v=new Voice(sample,p,1,.1f,1,false,0);
            v.slotQuality=i<8?2:0;v.solution=engine.trace(chamber,O,p,v.slotQuality);paths+=v.solution.paths().size();m.enqueue(v);
        }
        short[] pcm=new short[2*N];long[] dt=new long[480],cpu=new long[480];int missed=0;
        java.lang.management.ThreadMXBean clock=java.lang.management.ManagementFactory.getThreadMXBean();
        boolean timed=clock.isCurrentThreadCpuTimeSupported()&&clock.isThreadCpuTimeEnabled();
        for(int i=-160;i<dt.length;i++){
            if(i%3==0)m.head=new Pose(O,i*.007,Math.sin(i*.01)*.2);
            long beginCpu=timed?clock.getCurrentThreadCpuTime():0;
            long start=System.nanoTime();m.render(pcm);long ns=System.nanoTime()-start;
            if(timed&&i>=0)cpu[i]=clock.getCurrentThreadCpuTime()-beginCpu;
            if(i>=0){dt[i]=ns;if(ns>5_333_333)missed++;}
        }
        require(m.voices==n,"dropped sources");
        Arrays.sort(dt);
        if(timed){
            Arrays.sort(cpu);
            System.out.printf(Locale.ROOT,"DSP thread CPU: %d voices p50 %.3f, p95 %.3f, p99 %.3f ms%n",
                 n,cpu[240]*1e-6,cpu[456]*1e-6,cpu[475]*1e-6);
        }
        System.out.printf(Locale.ROOT,"Offline moving listener: %d voices / %d paths; render block 5.333 ms -> p50 %.3f, p95 %.3f, p99 %.3f ms, over budget %d/%d%n",
                n,paths,dt[240]*1e-6,dt[456]*1e-6,dt[475]*1e-6,missed,dt.length);
    }
    private static void overload(){
        Mixer m=new Mixer(h);m.head=new Pose(O,0,0);m.travel=false;
        Vec target=new Vec(3.5,1.36,.5);
        Tone input=notes(2);
        Voice clip=new Voice(input,target,1,1,1,false,0);
        Voice disc=new Voice(input,target,1,1,1,true,0);
        clip.solution=disc.solution=engine.trace(AIR,O,target,0);clip.slotQuality=0;
        m.enqueue(clip);m.enqueue(disc);
        short[] pcm=new short[2*N];m.timelineNs=1000000000L;m.render(pcm);
        m.timelineNs+=900000000L;m.render(pcm);
        require(m.corrections==1&&m.skippedFrames>40000,"only the finite effect rejoins real time");
        for(int i=0;i<230;i++){m.timelineNs+=5333333;m.render(pcm);}
        require(clip.done&&!disc.done,"stalled effects cannot overrun the continuous record");
        m.clear();m.render(pcm);
        require(m.voices==0&&disc.done,"clear removes a live record");
        // Preserve the actual ear delay in a reduced-detail, non-priority path.
        Mixer reduced=new Mixer(h);reduced.head=m.head;reduced.travel=false;
        Voice click=new Voice(new Tone(new float[]{.6f}),target,1,1,1,false,0);
        click.slotQuality=0;click.solution=engine.trace(AIR,O,target,0);
        reduced.enqueue(click);reduced.render(pcm);
        require(first(pcm,1)-first(pcm,0)>=30&&energy(pcm,0)>2*energy(pcm,1),"low-cost arrival retains ITD and ILD");
        System.out.println("Overload checks: PASS | stale effects, uninterrupted disc, reduced FIR ear offsets");
    }
    public static void main(String[] args)throws Exception{
        h=Hrtf.load(null);impulses();overload();
        demo(new File(args.length==0?"Resonate-Binaural.wav":args[0]));
        for(int n:new int[]{1,16,32})bench(n);
        System.out.println("audio checks: PASS");
    }
}
