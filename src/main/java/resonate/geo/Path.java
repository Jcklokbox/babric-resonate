package resonate.geo;

/** Path length in metres and linear amplitude gain in each band. Key 0 is direct/transmitted. */
public record Path(long key, Vec via, double length, float low, float mid, float high) {}
