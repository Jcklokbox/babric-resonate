package resonate.geo;

import java.util.Arrays;
import java.util.List;
import java.util.Properties;

public final class GeometryTest {
    private static final long DIFFRACTION = 1L << 62;
    private static final Grid AIR = (x,y,z) -> 0;
    private static final Grid FLOOR = (x,y,z) -> y < 0 ? 16 : 0;
    private final Acoustics a = new Acoustics();

    public static void main(String[] args) {
        GeometryTest t = new GeometryTest();
        t.distance();
        t.reflector();
        t.portals();
        t.material();
        t.partial();
        t.boundary();
        t.timing();
        System.out.println("geometry acceptance: PASS");
    }

    private void distance() {
        Vec l = new Vec(.5, 1.5, .5);
        Path at4 = direct(a.trace(AIR, l, l.add(new Vec(4,0,0)), 2));
        Path at8 = direct(a.trace(AIR, l, l.add(new Vec(8,0,0)), 2));
        check(Math.abs(20 * Math.log10(at8.mid() / at4.mid()) + 6.02) < .20, "1/r attenuation");
        check(direct(a.trace(AIR,l,l,0)).mid() == 1, "clamped near field");
        check(direct(a.trace(AIR,l,l.add(new Vec(4,0,0)),0,2)).mid() > 1.99 * at4.mid(), "reference distance");
        check(a.trace(FLOOR,l,l.add(new Vec(4,0,0)),2).wet() < .08, "outdoor floor doesn't create a room");
    }

    private void reflector() {
        double dy = Math.sqrt(Math.pow(4 + 6.86, 2) - 16) / 2;
        Vec listener = new Vec(.5, 6 - dy,.5), source = new Vec(4.5,6 - dy,.5);
        Grid ceiling = (x,y,z) -> y >= 6 ? 16 : 0;
        Result yes = a.trace(ceiling,listener,source,2);
        Path echo = yes.paths().stream().filter(p -> p.key() > 0 && p.key() < DIFFRACTION).findFirst().orElseThrow();
        check(Math.abs((echo.length()-4) / 343 * 1000 - 20) < .15, "20 ms image-source echo");
        check(Math.abs(echo.via().y() - 6) < 1e-9, "actual reflective point");
        check(a.trace(AIR, listener, source, 2).paths().size() == 1, "remove wall, remove corresponding arrival");
        Grid perforated = (x,y,z) -> x != 2 && y >= 6 ? 16 : 0;
        check(a.trace(perforated, listener, source, 2).paths().stream().noneMatch(p -> p.key() > 0 && p.via().y() == 6),
                "plane hit does not reflect from a hole at the image point");
        double wood = bounce((x,y,z) -> y >= 6 ? 5 << 4 : 0, listener, source).high();
        check(echo.high() > wood, "material shapes reflected spectrum");
    }

    private Path bounce(Grid g, Vec l, Vec s) {
        return a.trace(g,l,s,2).paths().stream().filter(p -> p.key() > 0 && p.key() < DIFFRACTION).findFirst().orElseThrow();
    }

    /** Partition x=0, floor y=-1, ceiling y=4, doors at z=-3 and +3, direct ray z=0.5. */
    private static Grid partition(int opens, boolean hole) {
        return (x,y,z) -> {
            if (y < 0 || y >= 4) return 16;
            if (x != 0) return 0;
            if (hole && z == 0 && (y == 1 || y == 2)) return 0;
            if ((z == -3 || z == 3) && (y == 0 || y == 1)) {
                boolean open = (opens & (z < 0 ? 1 : 2)) != 0;
                // Swing flat against the exterior jambs; upper half repeats orientation/open state.
                int facing = z < 0 ? 0 : 2;
                return (64 << 4) | facing | (open ? 4 : 0) | (y == 1 ? 8 : 0);
            }
            return 16;
        };
    }

    private void portals() {
        Vec l = new Vec(-2.5, 1.36, .5), s = new Vec(3.35, 1.36, .5);
        Path left = strongestBend(a.trace(partition(1,false),l,s,2));
        Result rr = a.trace(partition(2,false),l,s,2);
        Path right = strongestBend(rr);
        check(left.via().z() < -1 && right.via().z() > 2, "left/right passage sets arrival direction");
        check(right.length() > s.sub(l).norm() && right.low() > right.mid() && right.mid() > right.high(), "diffracted path length / low pass");
        check(right.mid() > direct(rr).mid(), "open route beats transmission in mid band");
        check(bends(a.trace(partition(0,false),l,s,2)).isEmpty(), "closed doors remove the clear bypass");
        check(direct(a.trace(partition(0,true),l,s,2)).mid() > direct(rr).mid() * 5, "breaking wall restores direct path");
        check(a.trace(partition(2,false),l,s,2).equals(rr), "deterministic output");
        Path moved = strongestBend(a.trace(partition(2,false),l.add(new Vec(0,.01,0)),s,2));
        check(right.key() == moved.key(), "persistent edge key for small movement");
        Vec openLineL = new Vec(l.x(),l.y(),3.5), openLineS = new Vec(s.x(),s.y(),3.5);
        check(direct(a.trace(partition(2,false),openLineL,openLineS,0)).high()
                > 4 * direct(a.trace(partition(0,false),openLineL,openLineS,0)).high(), "door physically rotates");
        Grid outerCorner = (x,y,z) -> x == 0 && z <= 0 ? 16 : 0;
        check(strongestBend(a.trace(outerCorner,l,s,2)).via().z() > .5, "external corner bypass");
    }

    private void material() {
        Vec l = new Vec(-4.2,1.3,.5), s = new Vec(6.7,1.3,.5);
        Grid one = (x,y,z) -> x == 0 ? 16 : 0;
        Grid three = (x,y,z) -> x >= 0 && x <= 2 ? 16 : 0;
        Path direct1 = direct(a.trace(one,l,s,0)), direct3 = direct(a.trace(three,l,s,0));
        check(direct3.mid() < direct1.mid() / 100, "transmission through thick stone");
        Vec diagonal = new Vec(s.x(),s.y(),9.2);
        double lossNormal = direct1.mid() / direct(a.trace(AIR,l,s,0)).mid();
        double lossDiagonal = direct(a.trace(one,l,diagonal,0)).mid() / direct(a.trace(AIR,l,diagonal,0)).mid();
        check(lossDiagonal < lossNormal * .7, "exact slabs are thicker at oblique incidence");
        Result stone = a.trace(shell(1),new Vec(2.5,2.1,2.5),new Vec(4,2.4,4),2);
        Result wool = a.trace(shell(35),new Vec(2.5,2.1,2.5),new Vec(4,2.4,4),2);
        check(wool.rtHigh() < stone.rtHigh() * .5, "wool shortens high-frequency decay");
        check(stone.wet() > .1 && stone.rtLow() > stone.rtHigh(), "closed bright room has diffuse feedback");
        Properties p = new Properties();
        p.setProperty("material.1", "0,0,0,0.7,0.7,0.7,0.1");
        p.setProperty("material.1.1", "0,0,0,0.04,0.02,0.01,0.45");
        p.setProperty("shape.1.2", "empty");
        a.configure(p);
        check(direct(a.trace(one,l,s,0)).high() > direct1.high() * 10, "numeric material override");
        check(direct(a.trace((x,y,z) -> x == 0 ? 17 : 0,l,s,0)).high()
                < direct(a.trace(one,l,s,0)).high() / 4, "state material override precedence");
        check(direct(a.trace((x,y,z) -> x == 0 ? 18 : 0,l,s,0)).high() == direct(a.trace(AIR,l,s,0)).high(), "state geometry override");
        p.setProperty("shape.1.2", "0,0,0,0.6,1,1;0.4,0,0,1,1,1");
        a.configure(p);
        check(Math.abs(direct(a.trace((x,y,z) -> x == 0 ? 18 : 0,l,s,0)).low() - direct(a.trace(one,l,s,0)).low()) < 1e-6,
                "overlap union prevents double attenuation");
        a.configure(new Properties());
    }

    private static Grid shell(int id) {
        return (x,y,z) -> x < 0 || x >= 8 || y < 0 || y >= 5 || z < 0 || z >= 8 ? id << 4 : 0;
    }

    private void partial() {
        Vec l = new Vec(-3.2,.35,.75), s = new Vec(3.2,.35,.75);
        Vec lift = new Vec(0,.40,0);
        Grid slab = (x,y,z) -> x == 0 && y == 0 ? 44 << 4 : 0;
        check(direct(a.trace(slab,l,s,0)).high() < direct(a.trace(AIR,l,s,0)).high() / 10, "bottom half solid");
        check(direct(a.trace(slab,l.add(lift),s.add(lift),0)).high() == direct(a.trace(AIR,l,s,0)).high(), "upper half clear");
        float a1 = direct(a.trace(slab,l.add(new Vec(0,.07,0)),s.add(new Vec(0,.07,0)),2)).high();
        float a2 = direct(a.trace(slab,l.add(new Vec(0,.23,0)),s.add(new Vec(0,.23,0)),2)).high();
        check(a1 > .01 && a2 > a1 && a2 < direct(a.trace(AIR,l,s,0)).high(), "aperture integrates rays on both sides of edge");
        Grid stairs = (x,y,z) -> x == 0 && y == 0 ? (53 << 4) | 2 : 0;
        check(direct(a.trace(stairs,l.add(lift),s.add(lift),0)).high() < .5 * direct(a.trace(AIR,l,s,0)).high(), "stair riser solid");
        Grid hatch = (x,y,z) -> x == 0 && y == 0 ? 96 << 4 : 0;
        check(direct(a.trace(hatch,l,s,0)).high() == direct(a.trace(AIR,l,s,0)).high(), "horizontal trapdoor height");
    }

    private void boundary() {
        Vec l = new Vec(-3.7, 1.5,.5), s = new Vec(5.1,1.5,.5);
        Grid unknown = (x,y,z) -> x >= 0 ? -1 : 0;
        Result r = a.trace(unknown,l,s,3);
        check(r.paths().size() == 1 && direct(r).high() < .6 * direct(a.trace(AIR,l,s,0)).high(), "unloaded cannot generate false air paths");
        Vec l2 = new Vec(-.25, 1, .5), s2 = new Vec(.25, .48, .5);
        Grid water = (x,y,z) -> y == 0 && x >= 0 ? 9 << 4 : 0;
        Path w = direct(a.trace(water, l2, s2, 0));
        check(w.high() < .35 * direct(a.trace(AIR,l2,s2,0)).high() && w.low() > w.high(), "crossing water surface filters sound");
        Vec s3 = new Vec(.25,.97,.5);
        Path above = direct(a.trace(water, l2, s3, 0));
        check(above.high() > w.high(), "emerging from water increases highs");
    }

    private void timing() {
        Vec l = new Vec(-2.5,1.35,.67), s=new Vec(3.4,1.4,.51);
        Grid closed = partition(0,false), open = partition(2,false);
        for (int q = 0; q <= 3; q++) {
            for (int i = 0; i < 250; i++) a.trace((i & 1) == 0 ? closed : open,l,s,q);
            long[] times = new long[1000];
            for (int i = 0; i < times.length; i++) {
                long n = System.nanoTime();
                a.trace((i & 1) == 0 ? closed : open,l,s,q);
                times[i] = System.nanoTime() - n;
            }
            Arrays.sort(times);
            System.out.printf("partition mode=%d p50=%.3f ms p95=%.3f ms (1 source, %d runs)%n",
                    q, times[times.length / 2]/1e6, times[(int)(times.length*.95)]/1e6, times.length);
        }
    }

    private static List<Path> bends(Result r) { return r.paths().stream().filter(p -> p.key() >= DIFFRACTION).toList(); }
    private static Path strongestBend(Result r) { return bends(r).stream().findFirst().orElseThrow(() -> new AssertionError(r)); }
    private static Path direct(Result r) { return r.paths().get(0); }
    private static void check(boolean yes, String message) { if (!yes) throw new AssertionError(message); }
}
