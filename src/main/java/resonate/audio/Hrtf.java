package resonate.audio;

import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.util.Arrays;

/**
 * Compact one-distance MHR03 reader. The file contains minimum-phase responses and
 * separate quarter-sample delays. Interpolate these independently, then reintroduce
 * ITD with a fractional shift. OpenAL angles run clockwise from the nose.
 */
public final class Hrtf {
    public static final int RATE=48000, MAX=128;
    private final int[] count,offset;
    private final int taps, channels;
    private final float[][] data;
    private final float[] delays;
    public final String label;
    final boolean builtin;

    public static Hrtf load(Path optional) throws IOException {
        if(optional!=null) {
            if(Files.size(optional)>16_777_216L) throw new IOException("HRTF too large");
            try(InputStream in=Files.newInputStream(optional)){return new Hrtf(in,optional.getFileName().toString(),false);}
        }
        try(InputStream in=Hrtf.class.getResourceAsStream("/Resonate.mhr")){
            if(in==null) throw new FileNotFoundException("Missing HRTF");
            return new Hrtf(in,"SADIE II D1",true);
        }
    }
    private Hrtf(InputStream in,String name,boolean builtin) throws IOException {
        this.builtin=builtin;
        label=name;
        ByteBuffer b=ByteBuffer.wrap(in.readAllBytes()).order(ByteOrder.LITTLE_ENDIAN);
        byte[] sig=new byte[8]; b.get(sig);
        if(!"MinPHR03".equals(new String(sig,java.nio.charset.StandardCharsets.US_ASCII))||b.getInt()!=RATE)
            throw new IOException("Require MinPHR03 48000 Hz");
        channels=1+(b.get()&255); taps=b.get()&255;
        if(channels>2||taps<8||taps>64||b.get()!=1) throw new IOException("Require single distance, 8..64 taps");
        b.getShort();
        int n=b.get()&255;
        if(n<2)throw new IOException("HRTF has no elevation");
        count=new int[n]; offset=new int[n]; int points=0;
        for(int i=0;i<n;i++){
            count[i]=b.get()&255; if(count[i]==0)throw new IOException("empty azimuth row");
            offset[i]=points; points+=count[i];
        }
        if(points*channels*(3*taps+1)!=b.remaining())throw new IOException("Bad HRTF length");
        data=new float[points*channels][taps];delays=new float[data.length];
        for(int p=0;p<points;p++) for(int t=0;t<taps;t++)for(int ch=0;ch<channels;ch++){
            int coeff=(b.get()&255)|((b.get()&255)<<8)|(b.get()<<16);
            data[p*channels+ch][t]=coeff*(1f/8388608);
        }
        for(int p=0;p<delays.length;p++)delays[p]=(b.get()&255)*.25f;
    }

    /** Reused by one arrival only. Ear responses share a time origin. */
    public static final class Filter {
        final float[] l=new float[MAX],r=new float[MAX],tmp=new float[64];
        int n,firstL,firstR,span;
        public float[] left(){return l;}
        public float[] right(){return r;}
        public int length(){return n;}
    }

    public void interpolate(double az,double el,Filter dest) {
        double row=Math.max(0,Math.min(count.length-1,(el/Math.PI+.5)*(count.length-1)));
        int i=(int)row;float blend=(float)(row-i);
        az/=2*Math.PI; az-=Math.floor(az);
        dest.n=0;
        for(int ear=0;ear<2;ear++){
            float[] out=ear==0?dest.l:dest.r;
            Arrays.fill(dest.tmp,0);Arrays.fill(out,0);
            float delay=accum(i,az,ear,1-blend,dest.tmp);
            if(blend>0)delay+=accum(i+1,az,ear,blend,dest.tmp);
            int k=(int)delay; float frac=delay-k;
            if(ear==0)dest.firstL=k;else dest.firstR=k;
            dest.span=taps+1;
            for(int t=0;t<taps;t++){
                float h=dest.tmp[t]; out[k+t]+=h*(1-frac); out[k+t+1]+=h*frac;
            }
            dest.n=Math.max(dest.n,k+taps+1);
        }
    }
    private float accum(int row,double az,int ear,float w,float[] tmp) {
        int n=count[row];double u=(channels==1&&ear==1?1-az:az)*n;
        int a=(int)u; float f=(float)(u-a);
        int p=channels*(offset[row]+a%n)+(channels==1?0:ear);
        int q=channels*(offset[row]+(a+1)%n)+(channels==1?0:ear);
        float s=w*(1-f),t=w*f;
        float[] x=data[p],y=data[q];for(int k=0;k<taps;k++)tmp[k]+=x[k]*s+y[k]*t;
        return s*delays[p]+t*delays[q];
    }
}
