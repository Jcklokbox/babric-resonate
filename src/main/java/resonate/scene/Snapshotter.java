package resonate.scene;

import java.util.Arrays;
import java.util.BitSet;
import java.util.Comparator;
import net.minecraft.class_18;
import net.minecraft.class_43;
import net.minecraft.class_326;
import net.minecraft.class_390;
import net.minecraft.class_455;
import net.minecraft.class_51;
import resonate.geo.Grid;
import resonate.geo.Vec;

/**
 * Main-thread writer. Captures bounded loaded terrain for safe use on workers. A tile is
 * published by replacement: neither tiles nor the directory of a published Grid are mutated.
 */
public final class Snapshotter {
    private static final int H = 9, V = 7, COLUMNS = H * H, N = COLUMNS * V;
    private static final int SIZE = 8, MASK = SIZE - 1, CELLS = SIZE * SIZE * SIZE;
    private static final int[][] ORDERS = new int[V][N], RANKS = new int[V][N];
    private static final int MAX_TILES = 26;
    private static final long BUDGET_NS = 345_000;
    private static final Grid UNKNOWN = (x,y,z) -> -1;
    private static final int[] EMPTY_TILE = new int[CELLS];

    static {
        Integer[] order = new Integer[N];
        for (int i = 0; i < N; i++) order[i] = i;
        for (int layer = 0; layer < V; layer++) {
            int ly = layer;
            Arrays.sort(order, Comparator.comparingInt((Integer i) -> rankDistance(i, ly)).thenComparingInt(i -> i));
            for (int i = 0; i < N; i++) { ORDERS[layer][i] = order[i]; RANKS[layer][order[i]] = i; }
        }
    }

    /** Package-local injection point for synthetic loaded-world tests. */
    interface Reader {
        boolean loaded(int x, int z);
        boolean read(int x, int y, int z, int[] dest);
    }

    private record View(Object epoch, int x, int y, int z, int[][] tiles) implements Grid {
        @Override public int block(int bx, int by, int bz) {
            return read(slot(bx,by,bz), bx, by, bz);
        }

        /** Slot in the immutable directory, or -1 for no coverage / -2 for known vertical void. */
        int slot(int bx, int by, int bz) {
            int dx = (bx >> 3) - x, dy = (by >> 3) - y, dz = (bz >> 3) - z;
            if (dx < 0 || dx >= H || dz < 0 || dz >= H) return -1;
            if (by < 0 || by >= 128) return -2;
            if (dy < 0 || dy >= V) return -1;
            return index(dx,dy,dz);
        }

        int read(int slot, int bx, int by, int bz) {
            if (slot < 0) return slot == -2 ? 0 : -1;
            int[] tile = tiles[slot];
            return tile == null ? -1 : tile[((bx & MASK) << 6) | ((bz & MASK) << 3) | (by & MASK)];
        }
    }

    /** Wrap an immutable acoustic input to record the exact tile dependencies of a solve. */
    public static Trace track(Grid grid) {
        return new Trace(java.util.Objects.requireNonNull(grid, "grid"));
    }

    /**
     * A worker-owned view during tracing. After the solve is safely published, readers may
     * call current concurrently, but no more calls to block should be made on this trace.
     */
    public static final class Trace implements Grid {
        private final Grid source;
        private final View snapshot;
        private final BitSet touched = new BitSet(N);
        private boolean outside;
        private int lastSlot = Integer.MIN_VALUE;

        private Trace(Grid source) {
            this.source = source;
            this.snapshot = source instanceof View view ? view : null;
        }

        @Override public int block(int x, int y, int z) {
            if (snapshot == null) return source.block(x,y,z);
            int i = snapshot.slot(x,y,z);
            if (i != lastSlot) {
                if (i < 0) outside = true;
                else touched.set(i);
                lastSlot = i;
            }
            return snapshot.read(i,x,y,z);
        }

        /**
         * True only when the same snapshot epoch still covers the observed tiles and their
         * immutable payloads are unchanged. A foreign grid cannot provide this guarantee.
         */
        public boolean current(Grid grid) {
            if (snapshot == null || !(grid instanceof View next) || next.epoch != snapshot.epoch) return false;
            if (next == snapshot) return true;
            int sx = snapshot.x - next.x, sy = snapshot.y - next.y, sz = snapshot.z - next.z;
            if ((sx | sy | sz) == 0) {
                for (int i = touched.nextSetBit(0); i >= 0; i = touched.nextSetBit(i+1))
                    if (next.tiles[i] != snapshot.tiles[i]) return false;
                return true;
            }
            // Reads in the vertical void or outside the directory don't have a slot. A
            // different window may change their coverage, so invalidate these conservatively.
            if (outside) return false;
            for (int i = touched.nextSetBit(0); i >= 0; i = touched.nextSetBit(i+1)) {
                int x = i % H + sx, y = i / COLUMNS + sy, z = i / H % H + sz;
                if (x < 0 || x >= H || y < 0 || y >= V || z < 0 || z >= H
                        || next.tiles[index(x,y,z)] != snapshot.tiles[i]) return false;
            }
            return true;
        }
    }

    private final GameReader game = new GameReader();
    private final BitSet pending = new BitSet(N), priority = new BitSet(N);
    private final int[] scratch = new int[CELLS];
    private int[][] tiles;
    private boolean[] columns;
    private Object owner, epoch;
    private int ox, oy, oz, centreY, columnCursor, sweep, nearby;
    private int[] order, ranks;
    private boolean changed;
    private View result;
    private long revision;

    public Snapshotter() {}

    public Grid capture(class_18 world, Vec listener) {
        if (world == null) {
            if (owner != null) clear();
            return UNKNOWN;
        }
        game.begin(world.method_259());
        try {
            return capture(world, game, listener, BUDGET_NS);
        } finally {
            // The snapshot operation is the only consumer of live chunk/provider references.
            game.begin(null);
        }
    }

    Grid capture(Object identity, Reader reader, Vec listener, long budgetNs) {
        if (identity == null || listener == null) return UNKNOWN;
        long deadline = System.nanoTime() + budgetNs;
        if (owner != identity) {
            clear();
            owner = identity;
            epoch = new Object();
        }
        int x = (floor(listener.x()) >> 3) - H / 2, z = (floor(listener.z()) >> 3) - H / 2;
        int eye = Math.max(0, Math.min(15, floor(listener.y()) >> 3));
        int y = Math.max(0, Math.min(16 - V, eye - V / 2));
        if (tiles == null || x != ox || y != oy || z != oz || eye - y != centreY) recenter(x,y,z,eye-y);

        // A rolling presence audit ejects unloaded chunk columns without banking on a block-update
        // hook. All checks are non-loading, even for the unreliable multiplayer exists method.
        int checks = 0;
        do {
            int c = columnCursor;
            int cx = c % H, cz = c / H;
            columnCursor = (c + 1) % COLUMNS;
            boolean loaded = reader.loaded((ox + cx) << 3, (oz + cz) << 3);
            boolean formerlyLoaded = columns[c];
            columns[c] = loaded;
            if (loaded != formerlyLoaded) {
                for (int cy = 0; cy < V; cy++) {
                    int i = index(cx, cy, cz), rank = ranks[i];
                    if (loaded) pending.set(rank);
                    else {
                        pending.clear(rank);
                        priority.clear(rank);
                        if (tiles[i] != null) { tiles[i] = null; changed = true; }
                    }
                }
            }
        } while (++checks < 9 && System.nanoTime() < deadline);

        int reads = 0;
        // Pending vanilla mutation wins over ordinary nearest-first fill. Always allow one tile
        // on a normal frame so doors don't have to wait behind filling the far field.
        int rank;
        while ((reads == 0 || System.nanoTime() < deadline) && reads < MAX_TILES
                && ((rank = priority.nextSetBit(0)) >= 0 || (rank = pending.nextSetBit(0)) >= 0)) {
            priority.clear(rank);
            pending.clear(rank);
            update(reader, order[rank]);
            reads++;
        }

        // Quiet-time fallback for mod writes which bypass the vanilla World mutators. Near
        // listening space is sampled much more often than the complete bounds of the scene.
        if (reads == 0 && System.nanoTime() < deadline) {
            for (int i = 0; i < 3 && System.nanoTime() < deadline; i++) {
                update(reader, order[nearby]);
                nearby = (nearby + 1) % 35;
            }
            if (System.nanoTime() < deadline) {
                update(reader, order[sweep]);
                sweep = (sweep + 1) % N;
            }
        }
        if (changed) {
            result = new View(epoch, ox, oy, oz, tiles.clone());
            revision++;
            changed = false;
        }
        return result == null ? UNKNOWN : result;
    }

    /** Mark a changed live block (including metadata) for priority sampling at the next capture. */
    public void dirty(int x, int y, int z) {
        if (tiles == null) return;
        int dx = (x >> 3) - ox, dy = (y >> 3) - oy, dz = (z >> 3) - oz;
        if (dx < 0 || dx >= H || dy < 0 || dy >= V || dz < 0 || dz >= H) return;
        priority.set(ranks[index(dx,dy,dz)]);
    }

    /** Monotonic published revision. Call on the same thread as capture. */
    public long revision() { return revision; }

    /** Drop all main-thread references, but do not modify any outstanding worker view. */
    public void clear() {
        if (owner != null || result != null) revision++;
        pending.clear(); priority.clear(); owner = null; epoch = null;
        tiles = null; columns = null; result = null;
        columnCursor = sweep = nearby = 0;
        changed = false;
    }

    private void update(Reader r, int i) {
        int x = i % H, z = i / H % H, y = i / COLUMNS;
        if (!r.read((ox+x) << 3, (oy+y) << 3, (oz+z) << 3, scratch)) {
            if (tiles[i] != null) { tiles[i] = null; changed = true; }
            return;
        }
        columns[x + z * H] = true;
        if (!Arrays.equals(tiles[i], scratch)) {
            tiles[i] = Arrays.equals(scratch, EMPTY_TILE) ? EMPTY_TILE : scratch.clone();
            changed = true;
        }
    }

    private void recenter(int x, int y, int z, int layer) {
        int[][] next = new int[N][];
        boolean[] nextColumns = new boolean[COLUMNS];
        BitSet oldPriority = (BitSet) priority.clone();
        int[] oldRanks = ranks;
        centreY = layer;
        ranks = RANKS[layer]; order = ORDERS[layer];
        priority.clear(); pending.clear();
        pending.set(0, N);
        if (tiles != null) {
            for (int cz = 0; cz < H; cz++) for (int cx = 0; cx < H; cx++) {
                int px = x + cx - ox, pz = z + cz - oz;
                if (px < 0 || px >= H || pz < 0 || pz >= H) continue;
                nextColumns[cx + cz * H] = columns[px + pz * H];
                for (int cy = 0; cy < V; cy++) {
                    int py = y + cy - oy;
                    if (py < 0 || py >= V) continue;
                    int ir = index(cx,cy,cz), ip = index(px,py,pz);
                    next[ir] = tiles[ip];
                    if (next[ir] != null) pending.clear(ranks[ir]);
                    if (oldPriority.get(oldRanks[ip])) priority.set(ranks[ir]);
                }
            }
        }
        tiles = next; columns = nextColumns;
        ox = x; oy = y; oz = z;
        columnCursor = sweep = nearby = 0;
        changed = true;
    }

    private static int rankDistance(int i, int ly) {
        int x = i % H - H / 2, z = i / H % H - H / 2, y = i / COLUMNS - ly;
        return x*x + z*z + 2*y*y;
    }
    private static int index(int x, int y, int z) { return x + H*z + COLUMNS*y; }
    private static int floor(double x) { int i = (int) x; return x < i ? i - 1 : i; }

    static final class GameReader implements Reader {
        private class_51 provider;
        private class_43 recentChunk;
        private int recentX, recentZ;
        private boolean tried;

        void begin(class_51 p) {
            // Only providers verified against the pinned client. An unknown provider may treat
            // "exists" as "can be generated"; never risk invoking it as part of acoustic capture.
            Class<?> type = p == null ? null : p.getClass();
            provider = type == class_326.class || type == class_390.class || type == class_455.class ? p : null;
            tried = false; recentChunk = null;
        }

        private class_43 get(int x, int z) {
            int cx = x >> 4, cz = z >> 4;
            if (tried && cx == recentX && cz == recentZ) return recentChunk;
            tried = true; recentX = cx; recentZ = cz; recentChunk = null;
            if (provider == null || !provider.method_1802(cx, cz)) return null;
            class_43 c = provider.method_1806(cx, cz);
            // MultiplayerChunkCache says every chunk exists; method_1806 is a pure lookup
            // there, and an EmptyChunk sentinel (method_886) means terrain is unavailable.
            if (c != null && !c.method_886() && c.field_962 == cx && c.field_963 == cz) recentChunk = c;
            return recentChunk;
        }

        @Override public boolean loaded(int x, int z) { return get(x,z) != null; }

        @Override public boolean read(int x, int y, int z, int[] dest) {
            class_43 chunk = get(x,z);
            if (chunk == null) return false;
            int lx = x & 15, lz = z & 15, i = 0;
            for (int dx = 0; dx < SIZE; dx++) for (int dz = 0; dz < SIZE; dz++) for (int dy = 0; dy < SIZE; dy++) {
                int id = chunk.method_859(lx+dx,y+dy,lz+dz);
                dest[i++] = id == 0 ? 0 : (id << 4) | (chunk.method_875(lx+dx,y+dy,lz+dz) & 15);
            }
            return true;
        }
    }
}
