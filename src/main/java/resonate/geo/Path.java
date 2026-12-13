package resonate.geo;

/**
 * Length in metres, three pressure gains. Key 0 = direct; top positive
 * bit = diffracted. via is the actual first contact seen by the listener.
 * image stays fixed during head translation on a plane, unlike that contact.
 */
public record Path(long key, Vec via, double length, float low, float mid, float high, Vec image, Vec second) {
    public Path(long key,Vec via,double length,float low,float mid,float high){
        this(key,via,length,low,mid,high,via,null);
    }
    public boolean bend(){return key>=(1L<<62);}
    public int order(){return key==0||bend()?0:second==null?1:2;}
    Path scale(double k){
        return new Path(key,via,length,(float)(low*k),(float)(mid*k),(float)(high*k),image,second);
    }
}
