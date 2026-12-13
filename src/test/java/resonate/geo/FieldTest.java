package resonate.geo;

import java.util.*;
import java.util.function.Predicate;

/** Geometric oracles independent of the ray selection and of the mixer. */
public final class FieldTest {
    private static final Acoustics engine=new Acoustics();
    private static final Vec l=new Vec(.5,1.5,.5),s=new Vec(4.5,1.5,.5);
    private static final Grid duct=(x,y,z)->y<0||y>=4?16:0;
    private static void check(boolean yes,String message){if(!yes)throw new AssertionError(message);}
    private static boolean near(double a,double b){return Math.abs(a-b)<1e-6;}
    private static Path find(Result r,Predicate<Path> p){return r.paths().stream().filter(p).findFirst().orElseThrow(()->new AssertionError(r));}
    private static boolean has(Result r,long key){return r.paths().stream().anyMatch(p->p.key()==key);}
    private static void image(){
        Result r=engine.trace(duct,l,s,3);
        Path path=find(r,p->p.order()==2&&near(p.via().y(),0));
        check(near(path.length(),Math.sqrt(4*4+8*8)),"double image length");
        check(near(path.image().y(),-6.5)&&near(path.via().x(),1.25)&&near(path.second().x(),3.25)
              &&near(path.second().y(),4),"ordered specular points");
        Path reverse=find(engine.trace(duct,s,l,3),p->p.order()==2&&near(p.via().y(),4));
        check(near(path.length(),reverse.length())&&near(path.mid(),reverse.mid()),"reciprocity");
        Grid hole1=(x,y,z)->x==1&&y<0?0:duct.block(x,y,z);
        Grid hole2=(x,y,z)->x==3&&y>=4?0:duct.block(x,y,z);
        Grid screen=(x,y,z)->x==2&&y==2?16:duct.block(x,y,z);
        Grid voidTile=(x,y,z)->x==2&&y==2?-1:duct.block(x,y,z);
        for(Grid g:new Grid[]{hole1,hole2,screen,voidTile})
            check(!has(engine.trace(g,l,s,3),path.key()),"no stale echo through missing face, blocker or unknown");
        check(has(engine.trace(duct,new Vec(.55,1.65,.5),s,3),path.key()),"identity persists along plane");
        check(engine.trace(duct,l,s,2).paths().stream().anyMatch(p->p.order()==2),"balanced pair");
        check(engine.trace(duct,l,s,1).paths().stream().noneMatch(p->p.order()==2),"bounded economy");
        Properties cfg=new Properties();
        for(int order=0;order<=2;order++){
            cfg.setProperty("reflectionOrder",String.valueOf(order));
            engine.configure(cfg);
            check(engine.trace(duct,l,s,3).paths().stream().mapToInt(Path::order).max().orElseThrow()==order,"order override");
        }
        engine.configure(new Properties());
        System.out.printf(Locale.ROOT,"IMAGE2 %.5f m, excess %.3f ms; two contacts, reciprocity, holes and occlusion PASS%n",
            path.length(),1000*(path.length()-4)/343);
    }
    private static void size(){
        Grid plate=(x,y,z)->y==4&&x==2&&z==0?16:0;
        Grid wall=(x,y,z)->y>=4?16:0;
        Path small=find(engine.trace(plate,l,s,2),p->p.order()==1);
        Path large=find(engine.trace(wall,l,s,2),p->p.order()==1);
        double lo=small.low()/large.low(),hi=small.high()/large.high();
        check(lo<.6&&hi>.95,"a lone cube is not an infinite bass reflector");
        Properties cfg=new Properties();cfg.setProperty("finiteSurfaces","false");engine.configure(cfg);
        check(near(find(engine.trace(plate,l,s,2),p->p.order()==1).low(),large.low()),"footprint switch");
        engine.configure(new Properties());
        System.out.printf(Locale.ROOT,"PATCH 1m x 1m / full reflector: %.2f / %.2f / %.2f dB (L/M/H)%n",
            20*Math.log10(lo),20*Math.log10(small.mid()/large.mid()),20*Math.log10(hi));
    }
    private static void water(){
        Grid water=(x,y,z)->y<=0?9<<4:0;
        check(engine.trace(water,l,s,2).paths().stream().anyMatch(p->p.order()==1),"water surface");
        Vec a=new Vec(.5,-.4,.5),b=new Vec(4.5,-.4,.5);
        check(engine.trace(water,a,b,2).paths().size()==1,"no mirrors on internal water seams");
        Grid pool=(x,y,z)->y<-2?16:water.block(x,y,z);
        Grid dry=(x,y,z)->y<-2?16:0;
        Path wet=find(engine.trace(pool,a,b,2),p->p.order()==1);
        Path air=find(engine.trace(dry,a,b,2),p->p.order()==1);
        check(wet.high()<.25*air.high()&&wet.low()>.8*air.low(),"liquid depth along reflected segments");
    }
    private static void escape(){
        Grid floor=(x,y,z)->y<0?16:0;
        Grid shell=(x,y,z)->x<0||x>=6||z<-3||z>=4?16:duct.block(x,y,z);
        Result a=engine.trace(floor,l,s,2),b=engine.trace(duct,l,s,2),c=engine.trace(shell,l,s,2);
        check(a.wet()==0&&b.wet()>a.wet()&&c.wet()>b.wet(),"escape into outdoor hemisphere");
        check(c.rtMid()>b.rtMid()&&b.rtMid()>a.rtMid(),"closure changes decay");
        Grid door=(x,y,z)->y<0||y>=4||z<-4||z>=5||x<-5||x>=6||(x>=0&&x<2&&(z!=2||y>=2))?16:0;
        Result linked=engine.trace(door,new Vec(-2.5,1.36,.5),new Vec(4.35,1.36,.5),2);
        Path entry=find(linked,p->p.key()==linked.feedKey());
        check(entry.order()==1&&linked.wet()>.1&&entry.mid()>linked.paths().get(0).mid()*10,
              "reflection off doorway reveal should dominate transmission");
        Properties cfg=new Properties();cfg.setProperty("reflectionOrder","0");engine.configure(cfg);
        Result edge=engine.trace(door,new Vec(-2.5,1.36,.5),new Vec(4.35,1.36,.5),2);
        check(edge.feedKey()>=(1L<<62)&&edge.wet()>.1,"diffracted entry when mirrors are off");
        engine.configure(new Properties());
        System.out.printf(Locale.ROOT,"ESCAPE floor / duct / enclosure: send %.3f %.3f %.3f, RTmid %.3f %.3f %.3f s%n",
            a.wet(),b.wet(),c.wet(),a.rtMid(),b.rtMid(),c.rtMid());
    }
    public static void main(String[] args){
        image();size();water();escape();System.out.println("FIELD_PASS");
    }
}
