package resonate.geo;

import java.util.HashMap;
import java.util.Map;
import java.util.Properties;

final class Voxel {
    private Voxel() {}
    record Box(double x, double y, double z, double X, double Y, double Z) {
        double min(int a) { return a == 0 ? x : a == 1 ? y : z; }
        double max(int a) { return a == 0 ? X : a == 1 ? Y : Z; }
        boolean contains(double a, double b, double c) { return a > x + 1e-8 && a < X - 1e-8 && b > y + 1e-8 && b < Y - 1e-8 && c > z + 1e-8 && c < Z - 1e-8; }
    }

    record Material(double aL, double aM, double aH, double tL, double tM, double tH, double scatter) {
        static Material of(double aL, double aM, double aH, double tL, double tM, double tH, double s) {
            return new Material(aL, aM, aH, tL, tM, tH, s);
        }
        double rL() { return Math.max(0, 1 - aL - tL); }
        double rM() { return Math.max(0, 1 - aM - tM); }
        double rH() { return Math.max(0, 1 - aH - tH); }
    }
    static final Material STONE = Material.of(.04, .08, .11, .047, .0028, .0003, .19);
    static final Material UNKNOWN = Material.of(.13, .22, .32, .055, .004, .0007, .35);
    static final Material WOOD = Material.of(.11, .16, .24, .12, .028, .009, .25);
    static final Material DOOR = Material.of(.13, .18, .24, .085, .012, .002, .22);
    static final Material SOIL = Material.of(.16, .34, .55, .077, .012, .003, .63);
    static final Material SOFT = Material.of(.23, .53, .78, .16, .05, .016, .44);
    static final Material GLASS = Material.of(.04, .065, .058, .12, .016, .005, .075);
    static final Material METAL = Material.of(.025, .04, .055, .019, .0011, .00018, .11);
    static final Material LEAVES = Material.of(.045, .18, .28, .83, .56, .28, .75);
    static final Material WATER = Material.of(.12, .20, .45, .68, .47, .24, .12);
    static final Material LAVA = Material.of(.25, .48, .72, .43, .22, .09, .27);

    // Air and objects much smaller than the three modelled wavelengths have no solid volume.
    private static final Box[] NONE = {};
    private static final Box[] FULL = box(0, 0, 0, 1, 1, 1);
    private static final Box[] LOWER = box(0, 0, 0, 1, .5, 1);
    private static final Box[] FARMLAND = box(0, 0, 0, 1, .9375, 1);
    private static final Box[] CACTUS = box(.0625, 0, .0625, .9375, .9375, .9375);
    private static final Box[] BED = box(0, 0, 0, 1, .5625, 1);
    private static final Box[][] CAKE = new Box[7][];
    // The Beta chest still occupies the whole cube; do not use modern bounds.
    private static final Box[] LADDER[] = {
        NONE, NONE, box(0, 0, .875, 1, 1, 1), box(0, 0, 0, 1, 1, .125),
        box(.875, 0, 0, 1, 1, 1), box(0, 0, 0, .125, 1, 1), NONE, NONE
    };
    private static final Box[][] DOORS = {
        box(0, 0, 0, .1875, 1, 1), box(0, 0, 0, 1, 1, .1875),
        box(.8125, 0, 0, 1, 1, 1), box(0, 0, .8125, 1, 1, 1)
    };
    private static final Box[][] STAIRS = {
        {LOWER[0], new Box(.5, .5, 0, 1, 1, 1)},
        {LOWER[0], new Box(0, .5, 0, .5, 1, 1)},
        {LOWER[0], new Box(0, .5, .5, 1, 1, 1)},
        {LOWER[0], new Box(0, .5, 0, 1, 1, .5)}
    };
    private static final Box[][] TRAPDOORS = {
        box(0, 0, 0, 1, .1875, 1), box(0, 0, .8125, 1, 1, 1),
        box(0, 0, 0, 1, 1, .1875), box(.8125, 0, 0, 1, 1, 1),
        box(0, 0, 0, .1875, 1, 1)
    };
    private static final Box[][] FENCES = new Box[16][];
    private static final Box[][] SNOW = new Box[8][];
    private static final Box[][] PISTON = {
        box(0, .25, 0, 1, 1, 1), box(0, 0, 0, 1, .75, 1),
        box(0, 0, .25, 1, 1, 1), box(0, 0, 0, 1, 1, .75),
        box(.25, 0, 0, 1, 1, 1), box(0, 0, 0, .75, 1, 1)
    };
    private static final Box[][] PISTON_HEAD = {
        {new Box(0, 0, 0, 1, .25, 1), new Box(.375, .25, .375, .625, 1, .625)},
        {new Box(0, .75, 0, 1, 1, 1), new Box(.375, 0, .375, .625, .75, .625)},
        {new Box(0, 0, 0, 1, 1, .25), new Box(.375, .375, .25, .625, .625, 1)},
        {new Box(0, 0, .75, 1, 1, 1), new Box(.375, .375, 0, .625, .625, .75)},
        {new Box(0, 0, 0, .25, 1, 1), new Box(.25, .375, .375, 1, .625, .625)},
        {new Box(.75, 0, 0, 1, 1, 1), new Box(0, .375, .375, .75, .625, .625)}
    };
    static {
        for (int mask = 0; mask < 16; mask++) {
            Box[] b = new Box[Integer.bitCount(mask) * 2 + 1];
            b[0] = new Box(.375, 0, .375, .625, 1, .625);
            int i = 1;
            for (int j = 0; j < 4; j++) if ((mask & (1 << j)) != 0) {
                for (double y : new double[]{.38, .72}) {
                    b[i++] = switch (j) {
                        case 0 -> new Box(0, y, .4375, .375, y + .14, .5625);
                        case 1 -> new Box(.625, y, .4375, 1, y + .14, .5625);
                        case 2 -> new Box(.4375, y, 0, .5625, y + .14, .375);
                        default -> new Box(.4375, y, .625, .5625, y + .14, 1);
                    };
                }
            }
            FENCES[mask] = b;
        }
        for(int i=0;i<CAKE.length;i++) CAKE[i]=box((1+2*i)/16.,0,.0625,.9375,.5,.9375);
        for (int i = 0; i < 8; i++) SNOW[i] = box(0, 0, 0, 1, (i + 1) / 8.0, 1);
    }
    private static Box[] box(double x, double y, double z, double X, double Y, double Z) {
        return new Box[]{new Box(x, y, z, X, Y, Z)};
    }
    static boolean liquid(int id) { return id >= 8 && id <= 11; }
    static boolean water(int id) { return id == 8 || id == 9; }
    static boolean porous(int id) { return id == 18 || id == 30 || id == 65 || id == 85; }
    static double liquidTop(Grid g, int x, int y, int z, int id, int metadata) {
        int above = g.block(x, y + 1, z);
        if (above >= 0 && (above >> 4) >= 8 && (above >> 4) <= 11 && water(above >> 4) == water(id)) return 1;
        return 1 - (((metadata & 8) != 0 ? 0 : metadata & 7) + 1) / 9.0;
    }
    static Box[] shape(Grid g, int x, int y, int z, int state, Map<Integer, Box[]> overrides) {
        if (state < 0) return FULL;
        int id = state >> 4, m = state & 15;
        if (overrides != null) {
            Box[] custom = overrides.get(state);
            if (custom == null) custom = overrides.get(~id);
            if (custom != null) return custom;
        }
        return switch (id) {
            case 0, 6, 8, 9, 10, 11, 27, 28, 31, 32, 37, 38, 39, 40, 50, 51, 55,
                    59, 63, 66, 68, 69, 70, 72, 75, 76, 77, 83, 90, 93, 94 -> NONE;
            case 26 -> BED;
            case 29, 33 -> (m & 8) != 0 && (m & 7) < 6 ? PISTON[m & 7] : FULL;
            case 34 -> (m & 7) < 6 ? PISTON_HEAD[m & 7] : FULL;
            case 36 -> NONE;  // moving piston has a block entity, not a stable voxel shape
            case 44 -> LOWER;
            case 53, 67 -> STAIRS[m & 3];
            case 54 -> FULL;
            case 60 -> FARMLAND;
            case 64, 71 -> DOORS[((m & 3) + ((m & 4) != 0 ? 1 : 0)) & 3];
            case 65 -> LADDER[m & 7];
            case 78 -> SNOW[m & 7];
            case 81 -> CACTUS;
            case 85 -> FENCES[(joins(g.block(x - 1, y, z)) ? 1 : 0) | (joins(g.block(x + 1, y, z)) ? 2 : 0)
                    | (joins(g.block(x, y, z - 1)) ? 4 : 0) | (joins(g.block(x, y, z + 1)) ? 8 : 0)];
            case 92 -> CAKE[Math.min(m,6)];
            case 96 -> TRAPDOORS[(m & 4) == 0 ? 0 : 1 + (m & 3)];
            default -> FULL;
        };
    }
    private static boolean joins(int b) {
        if (b < 0) return false;
        int id = b >> 4;
        return id == 85 || id == 1 || id == 4 || id == 5 || id == 45 || id == 17;
    }
    static Material material(int state, Map<Integer, Material> overrides) {
        int id = state >> 4;
        if (overrides != null) {
            Material m = overrides.get(state);
            if (m == null) m = overrides.get(~id);
            if (m != null) return m;
        }
        return builtin(id);
    }
    private static Material builtin(int id) {
        return switch (id) {
            case 1, 4, 7, 14, 15, 16, 21, 22, 23, 24, 43, 44, 45, 48, 49, 56, 61, 62, 67, 87, 89 -> STONE;
            case 64, 96 -> DOOR;
            case 5, 17, 25, 47, 53, 54, 58, 65, 84, 85 -> WOOD;
            case 2, 3, 12, 13, 60, 82, 88 -> SOIL;
            case 19, 26, 35, 78, 80, 91, 92 -> SOFT;
            case 20, 79 -> GLASS;
            case 29, 33, 34, 41, 42, 57, 66, 71 -> METAL;
            case 18, 30, 81 -> LEAVES;
            case 8, 9 -> WATER;
            case 10, 11 -> LAVA;
            default -> UNKNOWN;
        };
    }
    record Config(Map<Integer, Material> materials, Map<Integer, Box[]> shapes,int order,boolean finiteSurfaces) {
        static Config from(Properties p) {
            Map<Integer, Material> materials = new HashMap<>();
            Map<Integer, Box[]> shapes = new HashMap<>();
            for (String name : p.stringPropertyNames()) {
                try {
                    String[] k = name.split("\\.");
                    if (k.length < 2 || k.length > 3) continue;
                    int id = Integer.parseInt(k[1]), meta = k.length == 3 ? Integer.parseInt(k[2]) : -1;
                    if (id < 1 || id > 0x7ffffff || meta < -1 || meta > 15) continue;
                    int key = meta < 0 ? ~id : (id << 4) | meta;
                    String v = p.getProperty(name).trim();
                    if (k[0].equals("material")) {
                        double[] a = numbers(v);
                        if (a.length != 7 || a[0]+a[3] > 1 || a[1]+a[4] > 1 || a[2]+a[5] > 1) continue;
                        materials.put(key, Material.of(a[0], a[1], a[2], a[3], a[4], a[5], a[6]));
                    } else if (k[0].equals("shape")) {
                        if (v.equals("empty")) shapes.put(key, NONE);
                        else if (v.equals("full")) shapes.put(key, FULL);
                        else {
                            String[] groups = v.split(";");
                            if (groups.length > 12) continue;
                            Box[] list = new Box[groups.length];
                            for (int i = 0; i < groups.length; i++) {
                                double[] a = numbers(groups[i]);
                                if (a.length != 6 || a[0] >= a[3] || a[1] >= a[4] || a[2] >= a[5]) throw new IllegalArgumentException();
                                list[i] = new Box(a[0], a[1], a[2], a[3], a[4], a[5]);
                            }
                            shapes.put(key, list);
                        }
                    }
                } catch (IllegalArgumentException ignored) { /* Discard malformed override, keep built-in. */ }
            }
            int order=2;
            try{order=Math.max(0,Math.min(2,Integer.parseInt(p.getProperty("reflectionOrder","2").trim())));}
            catch(NumberFormatException ignored){}
            boolean finite=!"false".equalsIgnoreCase(p.getProperty("finiteSurfaces","true").trim());
            return new Config(materials.isEmpty() ? null : Map.copyOf(materials), shapes.isEmpty() ? null : Map.copyOf(shapes),order,finite);
        }
        private static double[] numbers(String value) {
            String[] split = value.split(",");
            double[] a = new double[split.length];
            for (int i = 0; i < a.length; i++) {
                a[i] = Double.parseDouble(split[i].trim());
                if (!(a[i] >= 0 && a[i] <= 1)) throw new IllegalArgumentException();
            }
            return a;
        }
    }
}
