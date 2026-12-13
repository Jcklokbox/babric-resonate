package resonate.geo;

import resonate.geo.Ray.Hit;
import resonate.geo.Voxel.Box;
import resonate.geo.Voxel.Config;

/**
 * Bounded, separable approximation to a finite reflector, not a diffraction
 * integral. The first Fresnel zone grows like sqrt(lambda*d1*d2/(d1+d2)).
 * Project the ellipse along the two tangents. A thin post cannot send the
 * same coherent bass reflection as a continuous stone floor. Each half-axis
 * stops at a hole, a step, a hidden face or the end of known terrain.
 */
final class Footprint {
    private static final double EPS=1e-5, LIMIT=4.5;
    private static final double LOW=Math.sqrt(343./160), MID=Math.sqrt(343./1000), HIGH=Math.sqrt(343./6000);
    private final Grid grid;
    private final Config config;
    double low,mid,high;
    Footprint(Grid grid,Config config){this.grid=grid;this.config=config;}
    void measure(Hit h,Vec p,Vec incident,double before,double after){
        low=mid=high=1;
        double scale=.70*Math.sqrt(before*after/(before+after));
        double cos=Math.max(.10,Math.abs(incident.axis(h.axis())));
        for(int i=1;i<=2;i++){
            int t=(h.axis()+i)%3;
            double radius=scale*Math.hypot(1,incident.axis(t)/cos);
            double clip=Math.min(LIMIT,radius*LOW);
            double a=extent(h,p,t,-1,clip), b=extent(h,p,t,1,clip);
            if(a>=clip&&b>=clip)continue;
            low*=weight(a,b,clip);
            mid*=weight(a,b,Math.min(LIMIT,radius*MID));
            high*=weight(a,b,Math.min(LIMIT,radius*HIGH));
        }
    }
    private static double weight(double a,double b,double r){return .5*(ramp(a/r)+ramp(b/r));}
    private static double ramp(double x){return x>=1?1:x*(1.5-.5*x*x);}
    private double extent(Hit h,Vec p,int t,int step,double limit){
        int axis=h.axis(),sign=h.normal();
        Vec start=p.axis(axis,h.plane()-sign*EPS);
        double d=0;
        for(int i=0;i<7&&d<limit;i++){
            Vec q=start.axis(t,p.axis(t)+step*(d+EPS));
            int x=Ray.floor(q.x()),y=Ray.floor(q.y()),z=Ray.floor(q.z());
            int state=grid.block(x,y,z);
            if(state<=0)break;
            Vec origin=new Vec(x,y,z);
            if(Ray.solid(grid,config,q.axis(axis,h.plane()+sign*EPS)))break;
            double next=d;
            if(Voxel.liquid(state>>4)){
                if(axis!=1||sign!=1||Math.abs(y+Voxel.liquidTop(grid,x,y,z,state>>4,state&15)-h.plane())>EPS)break;
                next=(origin.axis(t)+(step>0?1:0)-p.axis(t))*step;
            }else{
                for(Box b:Voxel.shape(grid,x,y,z,state,config.shapes())){
                    double face=origin.axis(axis)+(sign>0?b.max(axis):b.min(axis));
                    if(Math.abs(face-h.plane())>EPS)continue;
                    int u=3-axis-t;
                    double v=q.axis(u)-origin.axis(u), w=q.axis(t)-origin.axis(t);
                    if(v<b.min(u)-EPS||v>b.max(u)+EPS||w<b.min(t)||w>b.max(t))continue;
                    double edge=origin.axis(t)+(step>0?b.max(t):b.min(t));
                    next=Math.max(next,(edge-p.axis(t))*step);
                }
            }
            if(next<=d+EPS*.1)break;
            d=next;
        }
        return Math.max(0,d);
    }
}
