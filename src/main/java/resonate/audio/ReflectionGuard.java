package resonate.audio;

import java.util.Arrays;

/**
 * Geometry may pin the same sustained note in a deep cancellation for the
 * entire life of a voice. Keep short combs, reverberation and stereo cues;
 * ease back ONLY coherent, persistently destructive specular pressure.
 * No normalisation of the source, no re-timing or polarity flip.
 */
final class ReflectionGuard {
    private static final int N=Mixer.BLOCK;
    final float[] dryL=new float[N],dryR=new float[N],wetL=new float[N],wetR=new float[N];
    private float dry,wet,cross,level=1;
    void clear(){dry=wet=cross=0;level=1;}
    void begin(){
        Arrays.fill(dryL,0);Arrays.fill(dryR,0);
        Arrays.fill(wetL,0);Arrays.fill(wetR,0);
    }
    void sum(float[] l,float[] r,double transmission){
        float d=0,e=0,c=0;
        for(int i=0;i<N;i++){
            d+=dryL[i]*dryL[i]+dryR[i]*dryR[i];
            e+=wetL[i]*wetL[i]+wetR[i]*wetR[i];
            c+=dryL[i]*wetL[i]+dryR[i]*wetR[i];
        }
        // ~50 ms memory. Predicted power of the sum is D + 2*C + E;
        // it must actually be LOWER than D, not just negatively correlated.
        dry+=.10f*(d-dry);wet+=.10f*(e-wet);cross+=.10f*(c-cross);
        float target=1;
        if(transmission>.55&&dry>1e-10f&&2*cross+wet<-.08f*dry){
            float loss=-(2*cross+wet)/dry;
            float protect=Math.min(1,(loss-.08f)/.12f);
            protect*=protect*(3-2*protect);
            protect*=(float)Math.min(1,(transmission-.55)/.3);
            // Bound the *negative* cross term to 18% of the original power.
            // Leave all positive and decorrelated contributions alone.
            target-=protect*Math.max(0,1-.18f*dry/(-2*cross));
        }
        float step=(target-level)*(target<level?.22f:.05f)/N;
        for(int i=0;i<N;i++){
            level+=step;
            l[i]+=dryL[i]+level*wetL[i];r[i]+=dryR[i]+level*wetR[i];
        }
    }
}
