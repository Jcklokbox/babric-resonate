package resonate.audio;

/**
 * Approximate inverse of the *common* spectral tilt of the bundled MHR.
 * Measured across all 828 directions against unit mono power in two ears.
 * A smooth shelf, not notch inversion or per-ear/per-source normalization.
 * Two real poles per mono arrival; same input to BOTH HRTF filters. Short
 * tapered impulses have a different bass response and need less correction.
 */
final class ProfileEq {
    private record Shelf(float slow,float fast,float lift) {
        private static float pole(double hz){return (float)-Math.expm1(-2*Math.PI*hz/Hrtf.RATE);}
        static Shelf fit(double slow,double fast,double dcDb){
            return new Shelf(pole(slow),pole(fast),(float)Math.pow(10,dcDb/20)-MID);
        }
    }
    private static final float MID=1.32f; // +2.41 dB
    private static final Shelf FULL=Shelf.fit(84,655,13.1),Q40=Shelf.fit(395,590,7.55),
        Q28=Shelf.fit(755,755,5.80),Q26=Shelf.fit(840,840,5.50),Q24=Shelf.fit(925,925,5.2);
    private float u,v,lift;
    private boolean primed;
    void clear(){u=v=lift=0;primed=false;}
    void process(float[] x,int start,int n,int cap){
        Shelf s=switch(cap){case 24->Q24;case 26->Q26;case 28->Q28;case 40->Q40;default->FULL;};
        if(!primed){lift=s.lift;primed=true;}
        float step=(s.lift-lift)/n;
        for(int i=start;i<start+n;i++){
            float a=x[i];
            u+=s.slow*(a-u);v+=s.fast*(u-v);
            lift+=step;
            x[i]=MID*a+lift*v;
        }
        lift=s.lift;
        if(Math.abs(u)+Math.abs(v)<1e-22f)u=v=0;
    }
}
