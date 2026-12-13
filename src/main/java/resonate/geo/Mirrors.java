package resonate.geo;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.HashSet;
import resonate.geo.Ray.Hit;
import resonate.geo.Ray.Sample;
import resonate.geo.Voxel.Config;
import resonate.geo.Voxel.Material;

/** Ordered planar image sources. Probes only propose planes, never a path.
 * Every specular point is recomputed analytically and tested against the
 * actual voxel at that location. In particular, both walls of a two-bounce
 * route and the segment joining them must exist and be visible.
 */
final class Mirrors {
    private record Plane(Hit hit,long key,double score) {
        double side(Vec p){return (p.axis(hit.axis())-hit.plane())*hit.normal();}
        Vec image(Vec p){return p.axis(hit.axis(),2*hit.plane()-p.axis(hit.axis()));}
        Vec point(Vec from,Vec virtual){
            double a=side(from),b=-side(virtual);
            return a<.055||b<.055?null:from.lerp(virtual,a/(a+b));
        }
    }
    private static final long MASK=(1L<<62)-1;
    private static final Comparator<Path> ORDER=Comparator.comparingDouble(Acoustics::strength).reversed().thenComparingLong(Path::key);
    private final Grid grid;
    private final Config config;
    private final Vec listener,source;
    private final int quality,order;
    private final double distance,radius,crossing,immersion;
    private final Footprint patch;
    private final double[] intervals=new double[24];
    private final Sample sample=new Sample();
    private final List<Plane> planes=new ArrayList<>(10);
    private final HashSet<Long> keys=new HashSet<>();
    private double low,mid,high,depth,lava;

    Mirrors(Grid grid,Config config,Vec listener,Vec source,int quality,double distance,double radius,double crossing,double immersion){
        this.grid=grid;this.config=config;this.listener=listener;this.source=source;
        this.quality=quality;this.distance=distance;this.radius=radius;
        this.crossing=crossing;this.immersion=immersion;
        order=quality==1?Math.min(config.order(),1):config.order();
        patch=config.finiteSurfaces()&&quality>=2?new Footprint(grid,config):null;
    }

    void consider(Hit h){
        if(order==0||h.axis()<0||h.normal()==0)return;
        long key=Acoustics.hash(h.axis(),h.normal(),Math.round(h.plane()*4096))&MASK;
        if(key==0)key=1;
        if(!keys.add(key))return;
        double score=Math.abs(listener.axis(h.axis())-h.plane())+Math.abs(source.axis(h.axis())-h.plane());
        planes.add(new Plane(h,key,score));
    }

    void append(List<Path> result){
        if(planes.isEmpty())return;
        planes.sort(Comparator.comparingDouble(Plane::score).thenComparingLong(Plane::key));
        int max=Math.min(quality==1?8:quality==2?14:22,planes.size());
        List<Path> one=new ArrayList<>(6),two=new ArrayList<>(4);
        for(int i=0;i<max;i++){
            Plane a=planes.get(i);
            Vec image=a.image(source),p=a.point(listener,image);
            if(p!=null)trace(one,a,null,p,null,image);
        }
        // A fixed ceiling on *attempts*, not just the number which pass.
        // 30 ordered pairs at balanced, 72 at high. No recursive search.
        int n=Math.min(quality==2?6:9,max);
        if(order>=2)for(int i=0;i<n;i++)for(int j=0;j<n;j++){
            if(i==j)continue;
            Plane a=planes.get(i),b=planes.get(j);
            Hit x=a.hit(),y=b.hit();
            if(x.axis()==y.axis()&&x.normal()==y.normal())continue;
            Vec inner=b.image(source),image=a.image(inner);
            Vec p=a.point(listener,image);
            if(p==null)continue;
            Vec q=b.point(p,inner);
            if(q==null||a.side(q)<.055||p.sub(q).norm()<.15)continue;
            trace(two,a,b,p,q,image);
        }
        one.sort(ORDER);two.sort(ORDER);
        int start=result.size();
        result.addAll(one.subList(0,Math.min(quality==1?1:quality==2?3:6,one.size())));
        result.addAll(two.subList(0,Math.min(quality==2?1:2,two.size())));
        // A family of ideal images should not dominate the emitter in a tiny
        // mirrored chamber. Bound their incoherent power relative to free field;
        // never attenuate the direct signal or a diffracted opening.
        double energy=0;
        for(int i=start;i<result.size();i++){
            Path p=result.get(i);
            double a=Math.max(p.low(),Math.max(p.mid(),p.high()));energy+=a*a;
        }
        double ceiling=.88*Math.min(1,radius/Math.max(.001,distance));
        if(energy>ceiling*ceiling){
            double scale=ceiling/Math.sqrt(energy);
            for(int i=start;i<result.size();i++)result.set(i,result.get(i).scale(scale));
        }
    }

    private void trace(List<Path> paths,Plane a,Plane b,Vec p,Vec q,Vec image){
        double len=image.sub(listener).norm();
        if(len-distance<.09||len-distance>(quality==1?16:quality==2?28:43))return;
        double first=p.sub(listener).norm();
        depth=lava=0;
        low=mid=high=1;
        if(!bounce(listener,p,a,first,len-first))return;
        Vec last=p;Plane end=a;long key=a.key();
        if(b!=null){
            double tail=q.sub(source).norm();
            Vec start=p.axis(a.hit.axis(),a.hit.plane()+a.hit.normal()*.0001);
            if(!bounce(start,q,b,len-tail,tail))return;
            last=q;end=b;
            key=Acoustics.hash(a.key(),b.key(),0x25bd)&MASK;
            if(key==0)key=2;
        }
        Hit wall=end.hit;
        Vec outside=last.axis(wall.axis(),wall.plane()+wall.normal()*.0001);
        Ray.walk(grid,config,source,outside,Ray.VISIBILITY,sample,intervals);
        if(sample.unknown||sample.hit!=null)return;
        depth+=sample.liquidDepth;lava+=sample.liquidDepth-sample.water;
        double surface=Math.max(crossing,immersion<.04?.6*Math.min(1,depth/.22):0);
        low*=Math.exp(-depth*.013)*(1-.24*surface);
        mid*=Math.exp(-depth*.069)*(1-.64*surface)*(1-.20*immersion)*(lava>.05?.62:1);
        high*=Math.exp(-depth*.23)*(1-.86*surface)*(1-.62*immersion)*(lava>.05?.43:1);
        Path path=Acoustics.makePath(key,p,len,radius,low,mid,high,image,q);
        if(Acoustics.strength(path)>.0008)paths.add(path);
    }

    private boolean bounce(Vec from,Vec p,Plane plane,double before,double after){
        Hit wall=plane.hit;
        Vec incident=p.sub(from).unit();
        // Advance on the ray, not along the normal: the latter may move a
        // grazing specular point across a voxel seam or a narrow aperture.
        Ray.walk(grid,config,from,p.add(incident.scale(.004)),Ray.SURFACE,sample,intervals);
        Hit h=sample.hit;
        if(sample.unknown||h==null||h.axis()!=wall.axis()||h.normal()!=wall.normal()
           ||Math.abs(h.plane()-wall.plane())>.00005)return false;
        depth+=sample.liquidDepth;lava+=sample.liquidDepth-sample.water;
        Material m=Voxel.material(h.state(),config.materials());
        double incidence=Math.abs(incident.axis(h.axis()));
        double gain=Math.sqrt((1-m.scatter())*(.23+.66*incidence));
        low*=gain*Math.sqrt(m.rL());mid*=gain*Math.sqrt(m.rM());high*=gain*Math.sqrt(m.rH());
        if(patch!=null){
            patch.measure(h,p,incident,before,after);
            low*=patch.low;mid*=patch.mid;high*=patch.high;
        }
        return true;
    }
}
