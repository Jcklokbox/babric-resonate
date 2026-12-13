package resonate.audio;

import java.util.Arrays;

/**
 * Late field: allpass input diffusion, eight fixed incommensurate delays
 * and a normalized Hadamard feedback matrix. Neither delay nor pitch is
 * modulated. The loss is specified per flight time, separately by band.
 * All storage belongs to the single stereo bus, not each playing voice.
 */
final class Decay {
    private static final int[] LEN={919,1061,1237,1423,1637,1951,2243,2539};
    private static final float H=.3535533905932738f; // 1/sqrt(8)
    private final float[][] data=new float[8][],gain=new float[8][3];
    private final int[] at=new int[8];
    private final float[] low=new float[8],wide=new float[8],feed=new float[8];
    private final float[] target={.5f,.5f,.5f};
    private final Allpass a0=new Allpass(31,.58f),a1=new Allpass(53,-.63f),
                          a2=new Allpass(89,.55f),a3=new Allpass(113,.60f);
    private float bassSide;
    private boolean primed;
    private static final class Allpass {
        final float[] buf;
        final float g;
        int pos;
        Allpass(int frames,float g){buf=new float[frames];this.g=g;}
        float apply(float x){
            float y=buf[pos]-g*x;buf[pos]=x+g*y;
            if(++pos==buf.length)pos=0;
            return y;
        }
        void clear(){pos=0;Arrays.fill(buf,0);}
    }
    Decay(){for(int i=0;i<8;i++)data[i]=new float[LEN[i]];}
    void clear(){
        for(float[] a:data)Arrays.fill(a,0);
        Arrays.fill(at,0);Arrays.fill(low,0);Arrays.fill(wide,0);
        Arrays.fill(target,.5f);primed=false;bassSide=0;
        a0.clear();a1.clear();a2.clear();a3.clear();
    }
    void process(float[] send,float[] l,float[] r,float t0,float t1,float t2){
        if(t1>.001f){target[0]=t0;target[1]=t1;target[2]=t2;}
        if(!primed&&t1<=.001f)return;
        for(int i=0;i<8;i++)for(int k=0;k<3;k++){
            float g=(float)Math.exp(-6.907755*LEN[i]/(48000*Math.max(.065,Math.min(4.5,target[k]))));
            if(!primed)gain[i][k]=g;
            else gain[i][k]+=.12f*(g-gain[i][k]);
        }
        primed=true;
        for(int n=0;n<send.length;n++){
            float s=a3.apply(a2.apply(a1.apply(a0.apply(send[n]))));
            for(int i=0;i<8;i++){
                float v=data[i][at[i]];
                low[i]+=.043f*(v-low[i]);wide[i]+=.323f*(v-wide[i]);
                feed[i]=gain[i][0]*low[i]+gain[i][1]*(wide[i]-low[i])+gain[i][2]*(v-wide[i]);
            }
            float a=feed[0],b=feed[1],c=feed[2],d=feed[3],e=feed[4],f=feed[5],g=feed[6],h=feed[7];
            float ab=a+b,cd=c+d,ef=e+f,gh=g+h,ba=a-b,dc=c-d,fe=e-f,hg=g-h;
            float u=ab+cd,v=ba+dc,w=ab-cd,x=ba-dc,y=ef+gh,z=fe+hg,m=ef-gh,o=fe-hg;
            // Two orthogonal decodes. Bass is more coherent at ear spacing
            // than treble, so narrow only the bottom of the diffuse field.
            float left=(v+z)*.31f,right=(w-m)*.31f;
            bassSide+=.028f*(.5f*(left-right)-bassSide);
            l[n]+=left-.58f*bassSide;r[n]+=right+.58f*bassSide;
            data[0][at[0]]=H*(u+y+s);
            data[1][at[1]]=H*(v+z-s);
            data[2][at[2]]=H*(w+m+s);
            data[3][at[3]]=H*(x+o+s);
            data[4][at[4]]=H*(u-y-s);
            data[5][at[5]]=H*(v-z+s);
            data[6][at[6]]=H*(w-m-s);
            data[7][at[7]]=H*(x-o-s);
            for(int i=0;i<8;i++)if(++at[i]==LEN[i])at[i]=0;
        }
    }
}
