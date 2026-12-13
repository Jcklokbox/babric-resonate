package resonate.geo;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.PriorityQueue;
import java.util.Properties;
import java.util.Set;
import resonate.geo.Ray.Hit;
import resonate.geo.Ray.Sample;
import resonate.geo.Voxel.Box;
import resonate.geo.Voxel.Config;
import resonate.geo.Voxel.Material;

/** Bounded deterministic geometric approximation; invoke off the game and audio threads. */
public final class Acoustics {
    private static final double SPEED = 343;
    private static final double AIR_LOW = .00018, AIR_MID = .00135, AIR_HIGH = .0105;
    private static final double MARGIN = .052;
    private static final Vec[] AXES = {new Vec(1,0,0), new Vec(-1,0,0), new Vec(0,1,0),
            new Vec(0,-1,0), new Vec(0,0,1), new Vec(0,0,-1)};
    private static final Vec[][] RAYS = {AXES, directions(12), directions(24), directions(44)};
    private static final Comparator<Path> STRENGTH = Comparator.comparingDouble(Acoustics::strength).reversed().thenComparingLong(Path::key);
    private volatile Config config = Config.from(new Properties());

    /** material.ID[.meta]=absLow,absMid,absHigh,transLow,transMid,transHigh,scatter;
     * shape.ID[.meta]=full | empty | x,y,z,X,Y,Z[;x,y,z,X,Y,Z]. */
    public void configure(Properties props) { config = Config.from(props); }

    public Result trace(Grid map, Vec listener, Vec source, int quality) {
        return trace(map, listener, source, quality, 1);
    }
    public Result trace(Grid map, Vec listener, Vec source, int quality, double referenceDistance) {
        if (!finite(listener) || !finite(source)) return new Result(List.of(), 0, 0, 0, 0);
        double r = (referenceDistance > 0 && Double.isFinite(referenceDistance)) ? referenceDistance : 1;
        return new Solver(map, config, listener, source, Math.max(0, Math.min(3, quality)), r).solve();
    }

    private record Edge(Vec point, long key, double estimate) {}
    private record Room(int count, int total, double mean, double lo, double mi, double hi, double scatter) {
        double closure() { return count / (double) total; }
    }

    private static final class Solver {
        final Grid grid;
        final Config config;
        final Vec listener, source;
        final int quality;
        final double radius, distance;
        final Sample sample = new Sample();
        final double[] intervals = new double[24];
        final List<Path> paths = new ArrayList<>();
        Solver(Grid g, Config c, Vec l, Vec s, int q, double radius) {
            grid = g; config = c; listener = l; source = s; quality = q; this.radius = radius;
            distance = s.sub(l).norm();
        }
        Result solve() {
            Ray.walk(grid, config, listener, source, Ray.TRANSMIT, sample, intervals);
            Hit blocker = sample.hit;
            double thickness = sample.obstruction;
            boolean uncertain = sample.unknown;
            double dl = sample.low, dm = sample.mid, dh = sample.high;
            double depth = sample.liquidDepth, which = sample.water;
            double waterL = immersion(listener), waterS = immersion(source);
            int samples = quality == 0 ? 0 : 4;
            if (samples > 0 && distance > .25) {
                Vec along = source.sub(listener).unit();
                Vec side = along.cross(AXES[2]).unit();
                if (side.norm() < .5) side = AXES[0];
                Vec up = side.cross(along);
                // Compact aperture sampled around the centre ray. Weighted amplitudes avoid an
                // artificial +dB from treating five nearly coincident paths as separate echoes.
                dl *= .40; dm *= .40; dh *= .40;
                double aperture = quality == 3 ? .22 : quality == 2 ? .17 : .13;
                for (Vec v : new Vec[]{side, side.scale(-1), up, up.scale(-1)}) {
                    Ray.walk(grid, config, listener.add(v.scale(aperture)), source.add(v.scale(aperture * .55)), Ray.TRANSMIT, sample, intervals);
                    if (blocker == null && sample.hit != null) blocker = sample.hit;
                    thickness = Math.max(thickness, sample.obstruction * .6);
                    dl += .15 * sample.low; dm += .15 * sample.mid; dh += .15 * sample.high;
                }
            }
            double crossing = Math.abs(waterL - waterS);
            if (depth > .03 && waterL + waterS < .08) crossing = Math.max(crossing, .6 * clamp(depth / .22));
            double immersion = .5 * (waterL + waterS);
            dl *= Math.exp(-depth * .013) * (1 - .24 * crossing);
            dm *= Math.exp(-depth * .069) * (1 - .64 * crossing) * (1 - .20 * immersion);
            dh *= Math.exp(-depth * .23) * (1 - .86 * crossing) * (1 - .62 * immersion);
            if (depth - which > .05) { dm *= .62; dh *= .43; }
            paths.add(path(0, source, distance, dl, dm, dh));
            if (quality == 0) return new Result(paths, 0, 0, 0, 0);

            int beforeBend = paths.size();
            if (!uncertain && blocker != null && thickness > .065 && distance <= 54) diffract(blocker, dm, crossing, immersion);
            boolean around = paths.size() > beforeBend;
            Set<Long> planes = new HashSet<>();
            List<Path> reflections = new ArrayList<>();
            double limit = quality == 1 ? 12 : quality == 2 ? 18 : 24;
            Room l = room(listener, limit, planes, reflections, crossing, immersion);
            Room s = l;
            if (distance > 2.5 && quality >= 2) s = room(source, limit, planes, reflections, crossing, immersion);
            if (quality >= 2 && !uncertain && distance > 2 && distance < 29)
                room(listener.lerp(source, .5), limit * .70, planes, reflections, crossing, immersion);
            reflections.sort(STRENGTH);
            paths.addAll(reflections.subList(0, Math.min(quality == 1 ? 1 : quality == 2 ? 3 : 6, reflections.size())));

            // Estimate mean free flight from hits, and add escape to the loss per flight.
            // Sound from a neighbour room only excites this field through an available path.
            double enclosure = clamp((l.closure() - .28) / .64);
            double coupling = clamp(.68 * dl + .32 * dm);
            if (around) {
                double open = strength(paths.get(beforeBend)) / Math.max(.001, gain(distance));
                coupling = Math.max(coupling, clamp(open * 1.65));
            }
            if (uncertain) coupling *= .32;
            double roomWet = enclosure * (.14 + .42 * l.scatter()) * Math.sqrt(coupling);
            double feed = coupling * s.closure() * .30;
            double low = decay(l, l.lo(), AIR_LOW), mid = decay(l, l.mi(), AIR_MID), high = decay(l, l.hi(), AIR_HIGH);
            return new Result(paths, (float) mixTail(low, decay(s, s.lo(), AIR_LOW), feed),
                    (float) mixTail(mid, decay(s, s.mi(), AIR_MID), feed),
                    (float) mixTail(high, decay(s, s.hi(), AIR_HIGH), feed),
                    (float) (roomWet * (1 - .5 * crossing)));
        }

        private double immersion(Vec p) {
            int x = Ray.floor(p.x()), y = Ray.floor(p.y()), z = Ray.floor(p.z());
            int state = grid.block(x, y, z), id = state >> 4;
            if (!Voxel.water(id)) {
                if (p.y() - y > .25) return 0;
                state = grid.block(x, --y, z); id = state >> 4;
                if (!Voxel.water(id)) return 0;
            }
            double top = y + Voxel.liquidTop(grid, x, y, z, id, state & 15);
            return clamp((top - p.y() + .16) / .32);
        }

        private Path path(long key, Vec via, double len, double low, double mid, double high) {
            double g = gain(len);
            return new Path(key, via, len, (float)(g * low * Math.exp(-AIR_LOW * len)),
                    (float)(g * mid * Math.exp(-AIR_MID * len)), (float)(g * high * Math.exp(-AIR_HIGH * len)));
        }

        private double gain(double len) { return Math.min(1, radius / Math.max(.001, len)); }
        private boolean clear(Vec a, Vec b) {
            Ray.walk(grid, config, a, b, Ray.VISIBILITY, sample, intervals);
            return sample.hit == null && !sample.unknown;
        }

        private void diffract(Hit first, double directMid, double crossing, double wet) {
            int extent = quality == 1 ? 4 : quality == 2 ? 6 : 8;
            int up = quality == 3 ? 3 : 2;
            Vec contact = listener.lerp(source, first.fraction());
            // If the ray enters several layers of a wall, its far side is a second place
            // to look for diffraction edges. World outside both bounded local volumes is not searched.
            Ray.walk(grid, config, source, listener, Ray.VISIBILITY, sample, intervals);
            Hit last = sample.hit;
            Comparator<Edge> order = Comparator.comparingDouble(Edge::estimate).thenComparingLong(Edge::key);
            int capacity = quality == 1 ? 44 : quality == 2 ? 82 : 130;
            PriorityQueue<Edge> candidates = new PriorityQueue<>(capacity, order.reversed());
            Set<Long> keys = new HashSet<>();
            findEdges(first, contact, extent, up, candidates, keys, capacity);
            if (last != null && Math.abs(last.x() - first.x()) + Math.abs(last.y() - first.y()) + Math.abs(last.z() - first.z()) > 1)
                findEdges(last, source.lerp(listener, last.fraction()), extent, up, candidates, keys, capacity);

            ArrayList<Edge> shortlist = new ArrayList<>(candidates);
            shortlist.sort(order);
            ArrayList<Edge> heard = new ArrayList<>(), lit = new ArrayList<>();
            List<Path> bends = new ArrayList<>();
            double shadow = Math.max(.22, 1 - directMid);
            for (Edge e : shortlist) {
                boolean h = clear(listener, e.point()), i = clear(source, e.point());
                if (h && i) bend(bends, e, null, shadow, crossing, wet);
                else if (h || i) {
                    if (h) heard.add(e);
                    if (i) lit.add(e);
                }
            }
            int pairChecks = quality == 1 ? 68 : quality == 2 ? 240 : 560;
            outer: for (Edge a : heard) for (Edge b : lit) {
                double span = b.point().sub(a.point()).norm();
                if (span < .16 || span > (quality == 1 ? 5 : 10)) continue;
                double len = a.point().sub(listener).norm() + span + b.point().sub(source).norm();
                if (len - distance > 2.1 * extent) continue;
                if (--pairChecks < 0) break outer;
                if (clear(a.point(), b.point())) bend(bends, a, b, shadow, crossing, wet);
            }
            bends.sort(STRENGTH);
            List<Path> kept = new ArrayList<>();
            for (Path p : bends) {
                boolean similar = false;
                for (Path other : kept) {
                    Vec a = p.via().sub(listener), b = other.via().sub(listener);
                    if (p.via().sub(other.via()).norm() < .9
                            || (a.unit().dot(b.unit()) > .92 && Math.abs(p.length() - other.length()) < 2)) {
                        similar = true;
                        break;
                    }
                }
                if (!similar) {
                    kept.add(p);
                    if (kept.size() >= (quality <= 2 ? 2 : 3)) break;
                }
            }
            // Avoid an unlimited number of approximations to the same diffracted wavefront.
            double budget = kept.size() <= 1 ? 1 : 1 / Math.sqrt(kept.size());
            for (Path p : kept) paths.add(new Path(p.key(), p.via(), p.length(),
                    (float) (p.low() * budget), (float) (p.mid() * budget), (float) (p.high() * budget)));
        }

        private void findEdges(Hit hit, Vec contact, int extent, int up, PriorityQueue<Edge> heap, Set<Long> keys, int cap) {
            for (int y = hit.y() - up; y <= hit.y() + up; y++)
                for (int z = hit.z() - extent; z <= hit.z() + extent; z++)
                    for (int x = hit.x() - extent; x <= hit.x() + extent; x++) {
                        if (Math.abs(x - hit.x()) + Math.abs(z - hit.z()) > extent + 2) continue;
                        int state = grid.block(x,y,z), id = state >> 4;
                        if (id <= 0 || Voxel.liquid(id) || Voxel.porous(id)) continue;
                        Box[] boxes = Voxel.shape(grid,x,y,z,state,config.shapes());
                        for (Box b : boxes) {
                            int closed = 0;
                            // Reject continuations of a flat full-block face before building edge candidates.
                            if (b.x() == 0 && b.y() == 0 && b.z() == 0 && b.X() == 1 && b.Y() == 1 && b.Z() == 1) {
                                if (potentiallySolid(x - 1,y,z)) closed |= 1;
                                if (potentiallySolid(x + 1,y,z)) closed |= 2;
                                if (potentiallySolid(x,y - 1,z)) closed |= 4;
                                if (potentiallySolid(x,y + 1,z)) closed |= 8;
                                if (potentiallySolid(x,y,z - 1)) closed |= 16;
                                if (potentiallySolid(x,y,z + 1)) closed |= 32;
                                if (Integer.bitCount(closed) >= 5) continue;
                            }
                            Vec cell = new Vec(x,y,z);
                            for (int along = 0; along < 3; along++) {
                                int a = (along + 1) % 3, c = (along + 2) % 3;
                                double origin = cell.axis(along);
                                double cross = Math.max(origin + b.min(along) + .038, Math.min(origin + b.max(along) - .038, contact.axis(along)));
                                for (int an = -1; an <= 1; an += 2) for (int cn = -1; cn <= 1; cn += 2) {
                                    if ((closed & ((1 << (a * 2 + (an + 1) / 2)) | (1 << (c * 2 + (cn + 1) / 2)))) != 0) continue;
                                    double ai = cell.axis(a) + (an < 0 ? b.min(a) : b.max(a));
                                    double ci = cell.axis(c) + (cn < 0 ? b.min(c) : b.max(c));
                                    Vec edge = cell.axis(along, cross).axis(a, ai).axis(c, ci);
                                    Vec node = edge.axis(a, ai + an * MARGIN).axis(c, ci + cn * MARGIN);
                                    double lower = node.sub(listener).norm() + node.sub(source).norm();
                                    if (lower > distance + extent * 2.1 || (heap.size() == cap && lower > heap.peek().estimate())) continue;
                                    if (Ray.solid(grid, config, node)
                                            || Ray.solid(grid, config, node.axis(a, ai - an * .018))
                                            || Ray.solid(grid, config, node.axis(c, ci - cn * .018))) continue;
                                    Vec anchor = node.axis(along, origin + .5);
                                    long k = hash(Math.round(anchor.x() * 256), Math.round(anchor.y() * 256), Math.round(anchor.z() * 256) ^ (long)along << 57);
                                    if (!keys.add(k)) continue;
                                    if (heap.size() == cap) heap.poll();
                                    heap.offer(new Edge(node, k, lower));
                                }
                            }
                        }
                    }
        }

        // Fast buried-cell rejection: only blocks with no partially carved vanilla/default volume.
        private boolean potentiallySolid(int x, int y, int z) {
            int state = grid.block(x, y, z);
            if (state < 0) return true;
            return switch (state >> 4) {
                case 1, 2, 3, 4, 5, 7, 12, 13, 14, 15, 16, 17, 20, 35, 41, 42, 43, 45, 48, 49, 56, 57, 79, 80, 82, 87, 89 -> config.shapes() == null;
                default -> false;
            };
        }

        private void bend(List<Path> out, Edge a, Edge b, double shadow, double crossing, double immersion) {
            Vec u = a.point().sub(listener);
            Vec v = (b == null ? source : b.point()).sub(a.point());
            Vec w = b == null ? v : source.sub(b.point());
            double len = u.norm() + v.norm() + (b == null ? 0 : w.norm());
            double extra = Math.max(0, len - distance);
            if (extra < .015 || u.norm() < .12) return;
            double turn = (1 - u.unit().dot(v.unit())) * .5 + (b == null ? 0 : (1 - v.unit().dot(w.unit())) * .5);
            double loss = Math.sqrt(extra * (1 + turn)) + turn * .65;
            double common = shadow * (b == null ? .74 : .68);
            // Frequency-dependent edge loss models the growing Fresnel number at shorter wavelengths.
            double low = common / (1 + .83 * loss);
            double mid = common / (1 + 1.46 * loss) * (1 - .53 * crossing);
            double high = common / (1 + 3.52 * loss) * (1 - .84 * crossing) * (1 - .55 * immersion);
            long key = ((hash(a.key(), b == null ? 0 : b.key(), 19) & 0x3fffffffffffffffL) | 0x4000000000000000L);
            out.add(path(key, a.point(), len, low, mid, high));
        }

        private Room room(Vec origin, double limit, Set<Long> planes, List<Path> mirrors, double crossing, double immersion) {
            int count = 0;
            double len = 0, lo = 0, mi = 0, hi = 0, sc = 0;
            Vec[] rays = RAYS[quality];
            for (Vec direction : rays) {
                Ray.walk(grid, config, origin, origin.add(direction.scale(limit)), Ray.SURFACE, sample, intervals);
                Hit hit = sample.hit;
                if (hit == null || hit.axis() < 0 || hit.fraction() * limit < .07) continue;
                Material m = Voxel.material(hit.state(), config.materials());
                // Water/foliage do not close a room, but can contribute weak early reflections.
                if (!Voxel.liquid(hit.state() >> 4) && !Voxel.porous(hit.state() >> 4)) {
                    count++;
                    len += hit.fraction() * limit;
                    lo += m.rL(); mi += m.rM(); hi += m.rH(); sc += m.scatter();
                }
                long key = hash(hit.axis(), hit.normal(), Math.round(hit.plane() * 4096)) & 0x3fffffffffffffffL;
                if (!planes.add(key)) continue;
                Path echo = reflect(hit, key == 0 ? 1 : key, crossing, immersion);
                if (echo != null && strength(echo) > .0008) mirrors.add(echo);
            }
            if (count == 0) return new Room(0, rays.length, 0, 0, 0, 0, 0);
            return new Room(count, rays.length, len / count, lo / count, mi / count, hi / count, sc / count);
        }
        private Path reflect(Hit wall, long key, double crossing, double immersion) {
            int axis = wall.axis(), norm = wall.normal();
            double plane = wall.plane();
            double a = (listener.axis(axis) - plane) * norm, b = (source.axis(axis) - plane) * norm;
            if (a < .07 || b < .07) return null;
            Vec image = source.axis(axis, 2 * plane - source.axis(axis));
            Vec bounce = listener.lerp(image, a / (a + b));
            double len = bounce.sub(listener).norm() + bounce.sub(source).norm();
            if (len - distance < .09 || len - distance > (quality == 1 ? 16 : quality == 2 ? 28 : 43)) return null;
            // Testing just beyond the image point makes coplanar sampling robust across blocks,
            // while also distinguishing an actual exposed face from a hole in the same plane.
            Vec beyond = bounce.axis(axis, plane - norm * .037);
            Ray.walk(grid, config, listener, beyond, Ray.SURFACE, sample, intervals);
            Hit actual = sample.hit;
            if (actual == null || actual.axis() != axis || actual.normal() != norm || Math.abs(actual.plane() - plane) > .012) return null;
            if (!clear(source, bounce.axis(axis, plane + norm * .025))) return null;
            Material m = Voxel.material(actual.state(), config.materials());
            double incidence = Math.abs(bounce.sub(listener).unit().axis(axis));
            double spread = Math.sqrt((1 - m.scatter()) * (.23 + .66 * incidence));
            return path(key, bounce, len, spread * Math.sqrt(m.rL()) * (1 - .2 * crossing),
                    spread * Math.sqrt(m.rM()) * (1 - .58 * crossing),
                    spread * Math.sqrt(m.rH()) * (1 - .80 * crossing) * (1 - .63 * immersion));
        }
    }

    private static double decay(Room r, double reflect, double air) {
        if (r.count() == 0) return .09;
        double flight = Math.max(.65, r.mean() * 1.35);
        double survival = Math.max(.015, r.closure() * reflect * Math.exp(-2 * air * flight));
        return Math.max(.08, Math.min(4.5, Math.log(1e6) * flight / (SPEED * -Math.log(Math.min(.997, survival)))));
    }

    private static double mixTail(double a, double b, double k) { return a + Math.max(0, b - a) * k; }

    private static boolean finite(Vec v) { return Double.isFinite(v.x()) && Double.isFinite(v.y()) && Double.isFinite(v.z()); }
    private static double strength(Path p) { return .32 * p.low() + .48 * p.mid() + .20 * p.high(); }
    private static double clamp(double d) { return Math.max(0, Math.min(1, d)); }

    private static Vec[] directions(int n) {
        Vec[] v = new Vec[n + AXES.length];
        System.arraycopy(AXES, 0, v, 0, AXES.length);
        for (int i = 0; i < n; i++) {
            double y = 1 - 2 * (i + .5) / n;
            double r = Math.sqrt(1 - y * y);
            double theta = 2.399963229728653 * i + .37;
            v[AXES.length + i] = new Vec(r * Math.cos(theta), y, r * Math.sin(theta));
        }
        return v;
    }

    private static long hash(long a, long b, long c) {
        long h = (a ^ (a >>> 33)) * 0x9e3779b97f4a7c15L;
        h = Long.rotateLeft(h, 23) ^ (b * 0x94d049bb133111ebL);
        h = Long.rotateLeft(h, 29) ^ (c * 0xbf58476d1ce4e5b9L);
        h = (h ^ (h >>> 30)) * 0xbf58476d1ce4e5b9L;
        return h ^ (h >>> 27);
    }
}
