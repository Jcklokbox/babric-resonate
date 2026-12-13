package resonate.audio;

import java.util.Arrays;

/** Four decorrelated feedback delays, orthogonal Hadamard mixing, bandwise RT60. */
final class Decay {
    private static final int[] LEN={1423,1637,1951,2243};
    private final float[][] data=new float[4][],gain=new float[4][3];
    private final int[] at=new int[4];
    private final float[] low=new float[4],wide=new float[4],feed=new float[4];
    private final float[] target={.5f,.5f,.5f};
    Decay(){for(int i=0;i<4;i++)data[i]=new float[LEN[i]];}
    void clear(){for(float[] a:data)Arrays.fill(a,0);Arrays.fill(low,0);Arrays.fill(wide,0);}
    void process(float[] send,float[] l,float[] r,float t0,float t1,float t2){
        if(t1>.001f){target[0]=t0;target[1]=t1;target[2]=t2;}
        for(int i=0;i<4;i++)for(int k=0;k<3;k++){
            float g=(float)Math.exp(-6.907755*LEN[i]/(48000*Math.max(.065,Math.min(4.5,target[k]))));
            gain[i][k]+=.16f*(g-gain[i][k]);
        }
        for(int n=0;n<send.length;n++){
            for(int i=0;i<4;i++){
                float v=data[i][at[i]];
                low[i]+=.043f*(v-low[i]); wide[i]+=.323f*(v-wide[i]);
                feed[i]=gain[i][0]*low[i]+gain[i][1]*(wide[i]-low[i])+gain[i][2]*(v-wide[i]);
            }
            float a=feed[0],b=feed[1],c=feed[2],d=feed[3],s=send[n];
            l[n]+=(a+c-b)*.47f; r[n]+=(b+d-a)*.47f;
            data[0][at[0]]=.5f*(a+b+c+d+s);
            data[1][at[1]]=.5f*(a-b+c-d-s);
            data[2][at[2]]=.5f*(a+b-c-d+s);
            data[3][at[3]]=.5f*(a-b-c+d+s);
            for(int k=0;k<4;k++)if(++at[k]==LEN[k])at[k]=0;
        }
    }
}
