package resonate.geo;

import java.lang.reflect.Proxy;
import net.minecraft.class_14;
import net.minecraft.class_17;

/** Pinned Beta's own outline code is the oracle. Only run in an isolated
 * JVM: the game mutates a singleton block's current bounding coordinates. */
public final class BetaShapeTest {
    private static int checked;
    private static void block(int id,int m){
        class_17 b=class_17.field_1937[id];
        class_14 world=(class_14)Proxy.newProxyInstance(BetaShapeTest.class.getClassLoader(),new Class[]{class_14.class},
            (obj,method,argv)->switch(method.getName()){
                case "method_1776" -> id;
                case "method_1778" -> m;
                default -> throw new AssertionError(method);
            });
        b.method_1616(world,0,0,0);
        Voxel.Box expected=new Voxel.Box(b.field_1920,b.field_1921,b.field_1922,b.field_1923,b.field_1924,b.field_1925);
        var boxes=Voxel.shape((x,y,z)->0,0,0,0,(id<<4)|m,null);
        if(boxes.length!=1||!boxes[0].equals(expected))throw new AssertionError(id+":"+m+" expected "+expected);
        checked++;
    }
    public static void main(String[] args){
        for(int id:new int[]{26,44,54,60})block(id,0);
        for(int id:new int[]{64,71})for(int m=0;m<16;m++)block(id,m);
        for(int id:new int[]{78,96})for(int m=0;m<8;m++)block(id,m);
        for(int id:new int[]{29,33})for(int m=0;m<6;m++){block(id,m);block(id,m|8);}
        for(int m=0;m<6;m++)block(92,m);
        System.out.println("BETA_SHAPES_PASS "+checked+" actual client block states");
    }
}
