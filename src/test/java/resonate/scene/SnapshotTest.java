package resonate.scene;

import java.util.Arrays;
import net.minecraft.class_43;
import net.minecraft.class_455;
import resonate.geo.Grid;
import resonate.geo.Vec;

public final class SnapshotTest {
    private static final long OPEN_BUDGET = 5_000_000;
    private static final long FRAME_BUDGET = 345_000;
    private static final Vec EYE = new Vec(-.6, 2.4, .45);

    private static final class FakeReader implements Snapshotter.Reader {
        boolean nearbyLoaded = true;
        int door = (64 << 4);
        int far;
        int reads;
        final Thread writer = Thread.currentThread();

        @Override public boolean loaded(int x, int z) {
            check(Thread.currentThread() == writer, "only the game thread may read terrain");
            return (x >> 4) != -1 || nearbyLoaded || (z >> 4) != 0;
        }

        @Override public boolean read(int x, int y, int z, int[] dest) {
            reads++;
            if (!loaded(x,z)) return false;
            for (int i = 0; i < dest.length; i++) {
                int px = x + (i >> 6), pz = z + ((i >> 3) & 7), py = y + (i & 7);
                dest[i] = px == -1 && pz == 0 && (py == 2 || py == 3) ? door
                        : px == 24 && pz == 0 && py == 2 ? far : py == 0 ? 16 : 0;
            }
            return true;
        }
    }

    public static void main(String[] args) throws InterruptedException {
        FakeReader reader = new FakeReader();
        Snapshotter s = new Snapshotter();
        Object world = new Object();
        // Artificial zero-length budget: one tile is still sampled, and always the eye first.
        Grid first = s.capture(world, reader, EYE, 0);
        check(first.block(-1,2,0) == 1024, "negative x floor and low-altitude prioritization");
        check(first.block(30,2,0) == -1, "unsampled is unknown rather than air");
        check(reader.reads == 1, "one tile is guaranteed, even on a frame with no time remaining");
        long oldRevision = s.revision();
        reader.door |= 4;
        s.dirty(-1,2,0);
        Grid opened = s.capture(world, reader, EYE, 0);
        check(s.revision() > oldRevision && opened.block(-1,2,0) == 1028, "one capture for metadata-only mutation");
        check(opened.block(-1,3,0) == 1028, "upper door shows metadata from same snapshot");
        check(first.block(-1,2,0) == 1024, "old immutable snapshot");
        final Throwable[] error = {null};
        Thread bg = new Thread(() -> {
            try { for (int i = 0; i < 10_000; i++) check(first.block(-1,2,0) == 1024, "async grid has no live reads"); }
            catch (Throwable t) { error[0] = t; }
        });
        bg.start();
        Grid settled = opened;
        for (int i = 0; i < 100; i++) settled = s.capture(world, reader, EYE, OPEN_BUDGET);
        bg.join();
        check(error[0] == null, "immutable worker view");
        check(settled.block(30,2,0) == 0 && settled.block(-1,0,0) == 16, "incremental outer snapshot");
        long revision = s.revision();
        check(s.capture(world, reader, EYE, OPEN_BUDGET) == settled && s.revision() == revision, "quiet capture reuses the same snapshot");
        reader.door |= 8;
        s.dirty(-1,2,0);
        Grid moved = s.capture(world, reader, new Vec(EYE.x()+10,EYE.y(),EYE.z()), 0);
        check(moved.block(-1,2,0) == 1036, "recenter keeps overlapping dirty tiles");
        reader.nearbyLoaded = false;
        for (int i = 0; i < 20; i++) moved = s.capture(world, reader, EYE, OPEN_BUDGET);
        check(moved.block(-1,2,0) == -1, "unloaded columns invalidate old data");
        check(opened.block(-1,2,0) == 1028, "older view stays immutable through chunk unload");
        reader.nearbyLoaded = true;
        for (int i = 0; i < 100; i++) moved = s.capture(world, reader, EYE, OPEN_BUDGET);
        check(moved.block(-1,2,0) == 1036, "loaded columns reenter priority fill");
        reader.door = 0;
        Grid newWorld = s.capture(new Object(), reader, EYE, 0);
        check(newWorld.block(-1,2,0) == 0 && newWorld.block(20,2,0) == -1, "dimension change discards previous terrain");
        s.clear();
        Grid noWorld = s.capture(null, EYE);
        check(noWorld.block(-1,2,0) == -1, "null world is conservative");
        betaProvider();
        traceDependencies();
        benchmark();
        System.out.println("snapshot acceptance: PASS");
    }

    private static void betaProvider() {
        class_455 provider = new class_455(null);
        Snapshotter.GameReader reader = new Snapshotter.GameReader();
        reader.begin(provider);
        check(provider.method_1802(-1,0) && !reader.loaded(-8,0), "Beta's actual multiplayer cache reports an empty sentinel as absent");
        class_43 chunk = provider.method_1807(-1,0);
        chunk.field_954[15 << 11 | 2] = 64;
        chunk.method_876(15,2,0,9);
        reader.begin(provider);
        check(reader.loaded(-8,0), "Beta provider exposes an existing negative-coordinate chunk");
        Snapshotter snapshot = new Snapshotter();
        Grid view = snapshot.capture(provider, reader, EYE, OPEN_BUDGET);
        check(view.block(-1,2,0) == 1033 && view.block(-2,2,0) == 0, "snapshot reads actual chunk block ID and nibble metadata");
        check(view.block(0,2,0) == -1, "adjacent missing Beta chunk remains unknown");
        reader.begin(null);
    }

    private static void traceDependencies() {
        Snapshotter s = new Snapshotter();
        FakeReader reader = new FakeReader();
        Object owner = new Object();
        Grid first = s.capture(owner, reader, EYE, 0);
        Snapshotter.Trace near = Snapshotter.track(first), pending = Snapshotter.track(first);
        check(near.block(-1,2,0) == 1024 && near.current(first), "tracked direct input");
        check(pending.block(24,2,0) == -1 && pending.current(first), "unfilled tile is a tracked dependency");

        Grid complete = first;
        for (int i = 0; i < 80; i++) complete = s.capture(owner, reader, EYE, OPEN_BUDGET);
        check(near.current(complete), "filling unvisited tiles does not invalidate a path");
        check(!pending.current(complete), "unknown becoming known invalidates the dependent path");
        Snapshotter.Trace far = Snapshotter.track(complete), edge = Snapshotter.track(complete);
        check(far.block(24,2,0) == 0 && edge.block(40,2,0) == -1, "distant and out-of-window reads");

        reader.far = 16;
        s.dirty(24,2,0);
        Grid changed = s.capture(owner, reader, EYE, 0);
        check(changed.block(24,2,0) == 16 && !far.current(changed), "edited far tile invalidates its own path");
        check(near.current(changed) && edge.current(changed), "unrelated edit leaves both validated paths intact");

        Vec moved = new Vec(14, EYE.y(), EYE.z());
        Grid shifted = s.capture(owner, reader, moved, 0);
        check(near.current(shifted), "recenter preserves dependencies that stay in the window");
        check(!edge.current(shifted), "out-of-window reads invalidate on recenter");
        Vec farEye = new Vec(74, EYE.y(), EYE.z());
        Grid past = s.capture(owner, reader, farEye, 0);
        check(!near.current(past), "moving out of a previously seen tile invalidates");
        reader.door |= 4;
        s.dirty(-1,2,0);
        Grid opened = s.capture(owner, reader, EYE, 0);
        check(!near.current(opened), "metadata edit invalidates touched rays");

        Snapshotter.Trace newNear = Snapshotter.track(opened);
        check(newNear.block(-1,2,0) == 1028, "return captured the latest door");
        reader.nearbyLoaded = false;
        for (int i = 0; i < 20; i++) opened = s.capture(owner, reader, EYE, OPEN_BUDGET);
        check(!newNear.current(opened), "known tile becoming unknown invalidates");
        Snapshotter.Trace unknown = Snapshotter.track(opened);
        check(unknown.block(-1,2,0) == -1, "inside window but unloaded");
        reader.nearbyLoaded = true;
        for (int i = 0; i < 60; i++) opened = s.capture(owner, reader, EYE, OPEN_BUDGET);
        check(!unknown.current(opened), "reloaded dependency invalidates");

        Snapshotter.Trace empty = Snapshotter.track(opened);
        check(empty.block(0,3,0) == 0, "observed air");
        Grid newWorld = s.capture(new Object(), reader, new Vec(.25, EYE.y(), EYE.z()), 0);
        check(newWorld.block(0,3,0) == 0 && !empty.current(newWorld), "equivalent terrain in another world cannot validate");
        Grid foreign = (x,y,z) -> 0;
        Snapshotter.Trace standalone = Snapshotter.track(foreign);
        check(standalone.block(0,3,0) == 0 && !standalone.current(foreign), "unverifiable Grid delegates only");
    }

    private static void benchmark() {
        Snapshotter t = new Snapshotter();
        FakeReader reader = new FakeReader();
        Object world = new Object();
        for (int i = 0; i < 1200; i++) {
            t.dirty(-1,2,0);
            t.capture(world, reader, EYE, FRAME_BUDGET);
        }
        long[] times = new long[1000];
        for (int i = 0; i < times.length; i++) {
            if (i % 3 == 0) { reader.door ^= 4; t.dirty(-1,2,0); }
            long start = System.nanoTime();
            t.capture(world, reader, EYE, FRAME_BUDGET);
            times[i] = System.nanoTime() - start;
        }
        Arrays.sort(times);
        System.out.printf("snapshot synthetic steady+door p50=%.3f ms p95=%.3f ms%n", times[500]/1e6, times[950]/1e6);
    }

    private static void check(boolean yes, String message) { if (!yes) throw new AssertionError(message); }
}
