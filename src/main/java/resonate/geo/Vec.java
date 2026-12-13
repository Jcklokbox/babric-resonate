package resonate.geo;

/** World coordinates in metres (one block = one metre). */
public record Vec(double x, double y, double z) {
    Vec add(Vec v) { return new Vec(x + v.x, y + v.y, z + v.z); }
    Vec sub(Vec v) { return new Vec(x - v.x, y - v.y, z - v.z); }
    Vec scale(double k) { return new Vec(x * k, y * k, z * k); }
    Vec cross(Vec v) { return new Vec(y * v.z - z * v.y, z * v.x - x * v.z, x * v.y - y * v.x); }
    double dot(Vec v) { return x * v.x + y * v.y + z * v.z; }
    double norm() { return Math.sqrt(dot(this)); }
    Vec unit() { double n = norm(); return n > 1e-10 ? scale(1 / n) : this; }
    Vec lerp(Vec v, double t) { return new Vec(x + (v.x - x) * t, y + (v.y - y) * t, z + (v.z - z) * t); }
    double axis(int a) { return a == 0 ? x : a == 1 ? y : z; }
    Vec axis(int a, double v) { return a == 0 ? new Vec(v, y, z) : a == 1 ? new Vec(x, v, z) : new Vec(x, y, v); }
}
