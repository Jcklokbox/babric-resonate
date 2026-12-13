package resonate.geo;

/** A read-only view, normally a bounded immutable snapshot of loaded terrain. */
@FunctionalInterface
public interface Grid {
    /** (numeric block ID << 4) | metadata, 0 for air, negative for unknown. */
    int block(int x, int y, int z);
}
