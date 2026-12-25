package com.apexpvp.schematic;

import java.util.*;

/**
 * Arena quality score out of 100 (spec section 9): 25 points each for symmetry, footprint and line of sight, palette
 * diversity, and performance/safety. Every deduction or bonus is reported as a human-readable reason.
 */
public final class QualityScorer {

    /** Tunables (arena-quality.yml). */
    public record Settings(double symmetryFloor, int minSide, int maxSide, int maxHeight, double minAspect,
                           double coverMin, double coverMax, double coverZero, int paletteMin, int paletteMax,
                           double dominanceOk, int maxTiles, int maxEntities, int maxRedstone, int maxBlocks, double maxLiquidShare) {
        public static Settings defaults() {
            return new Settings(0.55, 15, 160, 96, 0.35, 0.02, 0.35, 0.75, 5, 45, 0.75, 16, 8, 24, 450_000, 0.03);
        }
    }

    public record Report(int total, int symmetry, int footprint, int palette, int performance, List<String> reasons, int[][] spawns) {
        public String grade() { return QualityScorer.grade(total); }
        public String summary() { return total + "/100 — " + grade(); }
    }

    public static String grade(int score) {
        if (score >= 85) return "A+";
        if (score >= 78) return "A";
        if (score >= 70) return "B";
        if (score >= 60) return "C";
        if (score >= 50) return "D";
        return "F";
    }

    private final Settings s;

    public QualityScorer(Settings s) { this.s = s; }

    public static QualityScorer defaults() { return new QualityScorer(Settings.defaults()); }

    private static double clamp01(double v) { return Math.max(0, Math.min(1, v)); }

    public Report score(BlockGrid g) {
        List<String> reasons = new ArrayList<>();
        if (g.blocks() == 0) return new Report(0, 0, 0, 0, 0, List.of("- schematic is empty"), null);
        int[] dense = g.dense();
        String[] base = new String[g.palette.size()];
        for (int i = 0; i < base.length; i++) base[i] = BlockCategory.base(g.palette.get(i));

        int sym = symmetry(g, dense, base, reasons);
        boolean[] solid = SpawnFinder.solidMask(g);
        int[][] spawns = SpawnFinder.spawns(g, 0.2);
        int foot = footprint(g, dense, solid, reasons);
        int pal = palette(g, base, reasons);
        int perf = performance(g, dense, reasons);
        int total = sym + foot + pal + perf;
        return new Report(total, sym, foot, pal, perf, List.copyOf(reasons), spawns);
    }

    private int symmetry(BlockGrid g, int[] d, String[] base, List<String> reasons) {
        long n = 0, mx = 0, mz = 0, rot = 0;
        int sx = g.sizeX, sz = g.sizeZ, layer = sx * sz;
        for (int i = 0; i < g.pos.length; i++) {
            int p = g.pos[i], x = p % sx, z = (p / sx) % sz, yo = (p / layer) * layer;
            String b = base[g.pal[i]];
            n += 2;
            mx += credit(b, d[yo + z * sx + (sx - 1 - x)], base);
            mz += credit(b, d[yo + (sz - 1 - z) * sx + x], base);
            rot += credit(b, d[yo + (sz - 1 - z) * sx + (sx - 1 - x)], base);
        }
        long bestCredit = Math.max(mx, Math.max(mz, rot));
        double best = bestCredit / (double) n;
        String kind = bestCredit == mx ? "mirror (X)" : bestCredit == mz ? "mirror (Z)" : "rotational";
        int pts = (int) Math.round(25 * clamp01((best - s.symmetryFloor) / (1 - s.symmetryFloor)));
        int pct = (int) Math.round(best * 100);
        if (pts >= 22) reasons.add("+ " + kind + " symmetry " + pct + "% — fair for both spawns");
        else if (pts >= 12) reasons.add("~ partial " + kind + " symmetry " + pct + "%");
        else reasons.add("- asymmetric layout (" + pct + "% best match) — one side may be favoured");
        return pts;
    }

    /** 2 = same block mirrored, 1 = some block mirrored, 0 = air on the other side. */
    private static int credit(String b, int other, String[] base) {
        if (other < 0) return 0;
        return base[other].equals(b) ? 2 : 1;
    }

    private int footprint(BlockGrid g, int[] d, boolean[] solid, List<String> reasons) {
        int longSide = Math.max(g.sizeX, g.sizeZ), shortSide = Math.min(g.sizeX, g.sizeZ);
        double size;
        if (longSide < s.minSide) size = longSide / (double) s.minSide;
        else if (longSide > s.maxSide) size = clamp01(1 - (longSide - s.maxSide) / (double) s.maxSide);
        else size = 1;
        double aspect = clamp01((shortSide / (double) longSide) / s.minAspect);
        double height = g.sizeY <= s.maxHeight ? 1 : clamp01(1 - (g.sizeY - s.maxHeight) / (double) s.maxHeight);
        int sizePts = (int) Math.round(10 * size * aspect * height);
        if (sizePts >= 9) reasons.add("+ footprint " + g.sizeX + "×" + g.sizeZ + " (h " + g.sizeY + ") suits a duel");
        else reasons.add("- footprint " + g.sizeX + "×" + g.sizeZ + " (h " + g.sizeY + ") is " + (longSide < s.minSide ? "cramped" : "awkward"));

        // Floor coverage and the most common standing height.
        int columns = g.sizeX * g.sizeZ, standable = 0;
        int[] ys = new int[g.sizeY + 2];
        int[] colY = new int[columns];
        for (int z = 0; z < g.sizeZ; z++)
            for (int x = 0; x < g.sizeX; x++) {
                int y = SpawnFinder.standableY(g, solid, x, z);
                colY[z * g.sizeX + x] = y;
                if (y > 0) { standable++; ys[y]++; }
            }
        double coverage = standable / (double) columns;
        int floorPts = (int) Math.round(5 * clamp01(coverage / 0.6));
        if (floorPts >= 4) reasons.add("+ " + Math.round(coverage * 100) + "% of the area is walkable");
        else reasons.add("- only " + Math.round(coverage * 100) + "% of the area is walkable");

        int floor = 0;
        for (int y = 1; y < ys.length; y++) if (ys[y] > ys[floor]) floor = y;
        // Cover: share of walkable columns whose body band at floor+1..floor+2 is blocked by opaque blocks.
        int band = 0, blocked = 0;
        boolean[] transparent = new boolean[g.palette.size()];
        for (int i = 0; i < transparent.length; i++) transparent[i] = BlockCategory.isTransparent(g.palette.get(i));
        for (int z = 0; z < g.sizeZ; z++)
            for (int x = 0; x < g.sizeX; x++) {
                if (floor <= 0) break;
                int c = colY[z * g.sizeX + x];
                if (c <= 0) continue;
                band++;
                for (int y = floor; y <= floor + 1 && y < g.sizeY; y++) {
                    int p = d[g.pack(x, y, z)];
                    if (p >= 0 && solid[g.pack(x, y, z)] && !transparent[p]) { blocked++; break; }
                }
            }
        double cover = band == 0 ? 0 : blocked / (double) band;
        double los;
        if (cover < s.coverMin) los = 0.7;
        else if (cover <= s.coverMax) los = 1;
        else los = clamp01(1 - (cover - s.coverMax) / (s.coverZero - s.coverMax));
        int losPts = (int) Math.round(10 * los);
        int pct = (int) Math.round(cover * 100);
        if (cover < s.coverMin) reasons.add("~ open sight lines (" + pct + "% cover) — no hiding spots");
        else if (cover <= s.coverMax) reasons.add("+ balanced cover (" + pct + "%) keeps sight lines readable");
        else reasons.add("- heavy cover (" + pct + "%) blocks line of sight");
        return sizePts + floorPts + losPts;
    }

    private int palette(BlockGrid g, String[] base, List<String> reasons) {
        Map<String, Integer> counts = new HashMap<>();
        for (int p : g.pal) counts.merge(base[p], 1, Integer::sum);
        int distinct = counts.size(), total = g.pal.length;
        double distinctScore;
        if (distinct < s.paletteMin) distinctScore = (distinct - 1) / (double) Math.max(1, s.paletteMin - 1);
        else if (distinct <= s.paletteMax) distinctScore = 1;
        else distinctScore = clamp01(1 - (distinct - s.paletteMax) / (double) (s.paletteMax * 2));
        double h = 0;
        int top = 0;
        for (int c : counts.values()) {
            double q = c / (double) total;
            h -= q * (Math.log(q) / Math.log(2));
            top = Math.max(top, c);
        }
        double dominance = top / (double) total;
        int pts = (int) Math.round(12 * clamp01(distinctScore)) + (int) Math.round(8 * clamp01(h / 2.0))
            + (int) Math.round(5 * clamp01((1 - dominance) / (1 - s.dominanceOk)));
        String fmtH = String.format(Locale.ROOT, "%.1f", h);
        if (pts >= 20) reasons.add("+ " + distinct + " block types, entropy " + fmtH + " bits — visually rich");
        else if (pts >= 12) reasons.add("~ " + distinct + " block types, entropy " + fmtH + " bits");
        else reasons.add("- bland palette (" + distinct + " types, top block " + Math.round(dominance * 100) + "%)");
        return pts;
    }

    private int performance(BlockGrid g, int[] d, List<String> reasons) {
        double pts = 25;
        int redstone = 0, hazards = 0, liquids = 0, unsupported = 0, lights = 0;
        boolean[] isRed = new boolean[g.palette.size()], isHaz = new boolean[isRed.length], isLiq = new boolean[isRed.length],
            isFall = new boolean[isRed.length], isLight = new boolean[isRed.length];
        for (int i = 0; i < isRed.length; i++) {
            String st = g.palette.get(i);
            isRed[i] = BlockCategory.isRedstone(st);
            isHaz[i] = BlockCategory.isHazard(st);
            isLiq[i] = BlockCategory.isLiquid(st) && !st.contains("waterlogged=true");
            isFall[i] = BlockCategory.isFalling(st);
            isLight[i] = BlockCategory.isLight(st);
        }
        int layer = g.sizeX * g.sizeZ;
        for (int i = 0; i < g.pos.length; i++) {
            int p = g.pal[i];
            if (isRed[p]) redstone++;
            if (isHaz[p]) hazards++;
            if (isLiq[p]) liquids++;
            if (isLight[p]) lights++;
            if (isFall[p]) {
                int below = g.pos[i] - layer;
                if (below >= 0 && d[below] < 0) unsupported++;
            }
        }
        int tiles = g.tileEntities;
        if (tiles > s.maxTiles) { double c = Math.min(7, 1 + (tiles - s.maxTiles) / 4.0); pts -= c; reasons.add("- " + tiles + " block entities (chests, signs…) cost tick time"); }
        if (g.entities > s.maxEntities) { double c = Math.min(5, 1 + (g.entities - s.maxEntities) / 2.0); pts -= c; reasons.add("- " + g.entities + " stored entities would be spawned every reset"); }
        if (redstone > s.maxRedstone) { double c = Math.min(4, 1 + (redstone - s.maxRedstone) / 16.0); pts -= c; reasons.add("- " + redstone + " redstone components can lag or be abused"); }
        if (hazards > 0) { double c = Math.min(6, 1 + hazards / 40.0); pts -= c; reasons.add("- " + hazards + " hazard blocks (lava, fire, cactus…)"); }
        if (unsupported > 0) { double c = Math.min(4, 1 + unsupported / 20.0); pts -= c; reasons.add("- " + unsupported + " floating sand/gravel blocks will fall on paste"); }
        double liquidShare = liquids / (double) g.blocks();
        if (liquidShare > s.maxLiquidShare) { pts -= 3; reasons.add("- " + Math.round(liquidShare * 100) + "% liquids slow down resets"); }
        if (g.blocks() > s.maxBlocks) { double c = Math.min(6, 1 + (g.blocks() - s.maxBlocks) / 100_000.0); pts -= c; reasons.add("- " + g.blocks() + " blocks makes paste/reset slow"); }
        if (lights == 0 && g.blocks() > 2000) reasons.add("~ no light sources — relies on daylight");
        int result = (int) Math.max(0, Math.round(pts));
        if (result >= 23) reasons.add("+ lightweight: " + g.blocks() + " blocks, " + tiles + " block entities, " + g.entities + " entities");
        return result;
    }
}
