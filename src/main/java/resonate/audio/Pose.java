package resonate.audio;
import resonate.geo.Vec;

/** Minecraft yaw 0 = +Z; pitch +90 looks down. Angles in radians here. */
public record Pose(Vec pos,double yaw,double pitch){
    public double distance(Vec v){return distance(pos,v);}
    public static double distance(Vec a,Vec b){double x=a.x()-b.x(),y=a.y()-b.y(),z=a.z()-b.z();return Math.sqrt(x*x+y*y+z*z);}
    public double angle(Vec v,boolean vertical){
        double x=v.x()-pos.x(),y=v.y()-pos.y(),z=v.z()-pos.z();
        double s=Math.sin(yaw),c=Math.cos(yaw),f=z*c-x*s,r=-x*c-z*s;
        double sp=Math.sin(pitch),cp=Math.cos(pitch);
        if(Math.abs(x)+Math.abs(y)+Math.abs(z)<.001)return 0;
        if(vertical) return Math.atan2(y*cp+f*sp,Math.hypot(r,f*cp-y*sp));
        return Math.atan2(r,f*cp-y*sp);
    }
}
