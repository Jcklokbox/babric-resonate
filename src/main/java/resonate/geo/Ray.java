package resonate.geo;

import resonate.geo.Voxel.Box;
import resonate.geo.Voxel.Config;
import resonate.geo.Voxel.Material;

/** Exact finite-segment DDA, with a second slab test in partial voxels. */
final class Ray {
    static final int TRANSMIT = 0, VISIBILITY = 1, SURFACE = 2;
    static final double EPS = 1e-8;
    static final class Sample {
        double low, mid, high, obstruction, water, liquidDepth;
        boolean unknown;
        Hit hit;
        void reset() { low = mid = high = 1; obstruction = water = liquidDepth = 0; unknown = false; hit = null; }
    }
    record Hit(int x, int y, int z, int state, int axis, int normal, double plane, double fraction) {}
    static int floor(double x) { int i = (int) x; return x < i ? i - 1 : i; }
    static boolean solid(Grid map, Config cfg, Vec point) {
        int x = floor(point.x()), y = floor(point.y()), z = floor(point.z());
        int state = map.block(x, y, z);
        if (state < 0) return true;
        if (state >> 4 == 0) return false;
        for (Box b : Voxel.shape(map, x, y, z, state, cfg.shapes()))
            if (b.contains(point.x() - x, point.y() - y, point.z() - z)) return true;
        return false;
    }

    /** Called with scratch owned by the trace. Intervals are disjoint for built-in geometries. */
    static void walk(Grid g, Config cfg, Vec from, Vec to, int mode, Sample out, double[] intervals) {
        out.reset();
        double ax = from.x(), ay = from.y(), az = from.z();
        double dx = to.x() - ax, dy = to.y() - ay, dz = to.z() - az;
        double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (distance < EPS) return;
        int x = floor(ax), y = floor(ay), z = floor(az);
        int sx = dx > EPS ? 1 : dx < -EPS ? -1 : 0;
        int sy = dy > EPS ? 1 : dy < -EPS ? -1 : 0;
        int sz = dz > EPS ? 1 : dz < -EPS ? -1 : 0;
        double ix = sx == 0 ? 1e30 : 1 / dx, iy = sy == 0 ? 1e30 : 1 / dy, iz = sz == 0 ? 1e30 : 1 / dz;
        double tx = sx == 0 ? 1e30 : (x + (sx > 0 ? 1 : 0) - ax) * ix;
        double ty = sy == 0 ? 1e30 : (y + (sy > 0 ? 1 : 0) - ay) * iy;
        double tz = sz == 0 ? 1e30 : (z + (sz > 0 ? 1 : 0) - az) * iz;
        double t = 0;
        int entry = -1;
        for (int step = 0; step < 1056; step++) {
            double next = Math.min(1, Math.min(tx, Math.min(ty, tz)));
            if (next - t > EPS) {
                int state = g.block(x, y, z);
                int id = state >> 4;
                if (state < 0) {
                    out.unknown = true;
                    if (mode != TRANSMIT) return;
                    double d = (next - t) * distance;
                    out.low *= Math.exp(-.075 * d);
                    out.mid *= Math.exp(-.16 * d);
                    out.high *= Math.exp(-.29 * d);
                } else if (Voxel.liquid(id)) {
                    double top = y + Voxel.liquidTop(g, x, y, z, id, state & 15);
                    double a = t, b = next;
                    if (sy == 0) {
                        if (ay >= top) b = t;
                    } else if (sy > 0) b = Math.min(b, (top - ay) * iy);
                    else a = Math.max(a, (top - ay) * iy);
                    // Only the *free surface* is a mirror, not every cell
                    // boundary below it. A reflecting ray does not enter the
                    // liquid; through-rays integrate depth on each segment.
                    if(mode==SURFACE&&sy<0&&b>a&&ay>top+EPS&&Math.abs(ay+a*dy-top)<1e-6){
                        int above=g.block(x,y+1,z);
                        if(above>=0&&!Voxel.liquid(above>>4)){
                            out.hit=new Hit(x,y,z,state,1,1,top,a);return;
                        }
                    }
                    if(b>a){
                        double len=(b-a)*distance;
                        out.liquidDepth+=len;
                        if(Voxel.water(id))out.water+=len;
                    }
                } else if (id > 0) {
                    Box[] boxes = Voxel.shape(g, x, y, z, state, cfg.shapes());
                    int count = 0, firstAxis = -1;
                    double first = 2;
                    double lx = ax - x, ly = ay - y, lz = az - z;
                    for (Box box : boxes) {
                        double loX = sx == 0 ? (lx >= box.x() - EPS && lx <= box.X() + EPS ? -2 : 2) : ((sx > 0 ? box.x() : box.X()) - lx) * ix;
                        double hiX = sx == 0 ? 2 : ((sx > 0 ? box.X() : box.x()) - lx) * ix;
                        double loY = sy == 0 ? (ly >= box.y() - EPS && ly <= box.Y() + EPS ? -2 : 2) : ((sy > 0 ? box.y() : box.Y()) - ly) * iy;
                        double hiY = sy == 0 ? 2 : ((sy > 0 ? box.Y() : box.y()) - ly) * iy;
                        double loZ = sz == 0 ? (lz >= box.z() - EPS && lz <= box.Z() + EPS ? -2 : 2) : ((sz > 0 ? box.z() : box.Z()) - lz) * iz;
                        double hiZ = sz == 0 ? 2 : ((sz > 0 ? box.Z() : box.z()) - lz) * iz;
                        double start = Math.max(loX, Math.max(loY, loZ));
                        double a = Math.max(t, start);
                        double b = Math.min(next, Math.min(hiX, Math.min(hiY, hiZ)));
                        if (b - a <= EPS) continue;
                        // Game positioning often emits a footstep/dig sound inside its own voxel.
                        // Do not mistake the containing endpoint surface for another intervening wall.
                        if (mode != SURFACE && ((t <= EPS && box.contains(lx, ly, lz))
                                || (next >= 1 - EPS && box.contains(lx + dx, ly + dy, lz + dz)))) continue;
                        if (a < first) {
                            first = a;
                            firstAxis = start < t - EPS ? entry : loX == start ? 0 : loY == start ? 1 : 2;
                        }
                        if (mode == TRANSMIT) {
                            // Insert into the short sorted list to union overlapping custom shapes.
                            int i = count;
                            while (i > 0 && intervals[(i - 1) * 2] > a) {
                                intervals[i * 2] = intervals[(i - 1) * 2];
                                intervals[i * 2 + 1] = intervals[(i - 1) * 2 + 1];
                                i--;
                            }
                            intervals[i * 2] = a; intervals[i * 2 + 1] = b; count++;
                        }
                    }
                    if (first < 1) {
                        if (out.hit == null) {
                            int n = firstAxis == 0 ? -sx : firstAxis == 1 ? -sy : firstAxis == 2 ? -sz : 0;
                            double v = firstAxis == 0 ? ax + first * dx : firstAxis == 1 ? ay + first * dy : az + first * dz;
                            out.hit = new Hit(x, y, z, state, firstAxis, n, v, first);
                        }
                        if (mode != TRANSMIT) return;
                        double end = -1, occupied = 0;
                        for (int i = 0; i < count; i++) {
                            double begin = intervals[2*i], finish = intervals[2*i+1];
                            if (finish > end) {
                                occupied += finish - Math.max(end, begin);
                                end = finish;
                            }
                        }
                        double len = occupied * distance;
                        out.obstruction += len;
                        Material m = Voxel.material(state, cfg.materials());
                        // Transmission values are energy fractions for a reference thickness:
                        // 1 m for bulk materials, 18.75 cm for door panels.
                        double thickness = id == 64 || id == 71 || id == 96 ? .1875 : 1;
                        double d = len / (2 * thickness);
                        out.low *= Math.pow(m.tL(), d);
                        out.mid *= Math.pow(m.tM(), d);
                        out.high *= Math.pow(m.tH(), d);
                    }
                }
            }
            if (next >= 1 - EPS) return;
            if (tx <= next + EPS) { tx += Math.abs(ix); x += sx; entry = 0; }
            if (ty <= next + EPS) { ty += Math.abs(iy); y += sy; entry = 1; }
            if (tz <= next + EPS) { tz += Math.abs(iz); z += sz; entry = 2; }
            t = next;
        }
        // Never classify distance beyond the work budget as clear.
        out.unknown = true;
        if (mode == TRANSMIT) { out.low *= .35; out.mid *= .16; out.high *= .06; }
    }
}
