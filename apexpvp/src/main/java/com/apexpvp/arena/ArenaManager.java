package com.apexpvp.arena;

import com.apexpvp.ApexPvP;
import com.apexpvp.kit.Kit;
import com.apexpvp.schematic.BlockGrid;
import com.apexpvp.schematic.BundledMaps;
import com.apexpvp.schematic.FallbackArenaGenerator;
import com.apexpvp.schematic.SchematicPaster;
import com.apexpvp.schematic.SpawnFinder;
import com.apexpvp.util.Packed;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;
import org.bukkit.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

/** Arena grid in the void arena world: allocation, persistence (arenas.yml), pasting and lookups. */
public final class ArenaManager {
    public static final int ORIGIN_Y = 100;
    private static final int GRID_COLUMNS = 32;

    private final ApexPvP plugin;
    private final Map<String, Arena> arenas = new LinkedHashMap<>();
    private final Long2ObjectOpenHashMap<Arena> bySlot = new Long2ObjectOpenHashMap<>();
    private final Set<Long> pendingSlots = new HashSet<>();
    private final File file;
    private World world;
    private int spacing;

    public ArenaManager(ApexPvP plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "arenas.yml");
    }

    public World world() { return world; }

    public void loadWorld() {
        spacing = plugin.cfg().gridSpacing;
        String name = plugin.cfg().arenaWorld;
        World w = Bukkit.getWorld(name);
        if (w == null) {
            w = new WorldCreator(name).generator(new VoidGenerator()).generateStructures(false).environment(World.Environment.NORMAL).createWorld();
        }
        if (w == null) throw new IllegalStateException("Could not create arena world " + name);
        world = w;
        rule(GameRules.ADVANCE_TIME, false);
        rule(GameRules.ADVANCE_WEATHER, false);
        rule(GameRules.SPAWN_MOBS, false);
        rule(GameRules.FIRE_SPREAD_RADIUS_AROUND_PLAYER, 0);
        rule(GameRules.SHOW_ADVANCEMENT_MESSAGES, false);
        rule(GameRules.IMMEDIATE_RESPAWN, true);
        rule(GameRules.KEEP_INVENTORY, true);
        rule(GameRules.SPAWN_PHANTOMS, false);
        rule(GameRules.SPAWN_WANDERING_TRADERS, false);
        rule(GameRules.SPAWN_PATROLS, false);
        rule(GameRules.SHOW_DEATH_MESSAGES, false);
        w.setTime(6000);
        w.setStorm(false);
        w.setThundering(false);
        if (w.getDifficulty() == Difficulty.PEACEFUL) w.setDifficulty(Difficulty.NORMAL);
        w.setSpawnFlags(false, false);
    }

    private <T> void rule(GameRule<T> r, T v) {
        try { world.setGameRule(r, v); } catch (RuntimeException ignored) { /* rule removed in this version */ }
    }

    public void load() {
        arenas.clear();
        bySlot.clear();
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection root = y.getConfigurationSection("arenas");
        if (root == null) return;
        for (String name : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(name);
            if (s == null) continue;
            EnumSet<ArenaTag> tags = EnumSet.noneOf(ArenaTag.class);
            for (String t : s.getStringList("tags")) { ArenaTag tag = ArenaTag.parse(t); if (tag != null) tags.add(tag); }
            List<Integer> grid = s.getIntegerList("grid"), origin = s.getIntegerList("origin"), size = s.getIntegerList("size");
            List<Double> s1 = s.getDoubleList("spawn1"), s2 = s.getDoubleList("spawn2");
            if (grid.size() != 2 || origin.size() != 3 || size.size() != 3 || s1.size() != 4 || s2.size() != 4) {
                plugin.getLogger().warning("arenas.yml: arena " + name + " is incomplete; skipped");
                continue;
            }
            Arena a = new Arena(name, tags, s.getString("world", plugin.cfg().arenaWorld), grid.get(0), grid.get(1), origin.get(0), origin.get(1), origin.get(2),
                size.get(0), size.get(1), size.get(2), toArray(s1), toArray(s2), s.getString("source", "unknown"), s.getInt("quality", 0));
            register(a);
        }
        plugin.getLogger().info("Loaded " + arenas.size() + " arenas");
    }

    private static double[] toArray(List<Double> l) { return new double[]{l.get(0), l.get(1), l.get(2), l.get(3)}; }

    public void save() {
        YamlConfiguration y = new YamlConfiguration();
        for (Arena a : arenas.values()) {
            String p = "arenas." + a.name + ".";
            List<String> tags = new ArrayList<>();
            for (ArenaTag t : a.tags) tags.add(t.name());
            y.set(p + "tags", tags);
            y.set(p + "world", a.worldName);
            y.set(p + "grid", List.of(a.gridX, a.gridZ));
            y.set(p + "origin", List.of(a.originX, a.originY, a.originZ));
            y.set(p + "size", List.of(a.sizeX, a.sizeY, a.sizeZ));
            double[] s1 = a.spawn1Raw(), s2 = a.spawn2Raw();
            y.set(p + "spawn1", List.of(s1[0], s1[1], s1[2], s1[3]));
            y.set(p + "spawn2", List.of(s2[0], s2[1], s2[2], s2[3]));
            y.set(p + "source", a.source);
            y.set(p + "quality", a.quality);
        }
        try { y.save(file); } catch (IOException e) { plugin.getLogger().severe("Could not save arenas.yml: " + e.getMessage()); }
    }

    private void register(Arena a) {
        arenas.put(a.name.toLowerCase(Locale.ROOT), a);
        bySlot.put(Packed.slot(a.gridX, a.gridZ), a);
    }

    public Arena get(String name) { return name == null ? null : arenas.get(name.toLowerCase(Locale.ROOT)); }

    public Collection<Arena> all() { return Collections.unmodifiableCollection(arenas.values()); }

    /** O(1) lookup used by block/entity listeners. */
    public Arena at(World w, int x, int y, int z) {
        if (w != world || bySlot.isEmpty()) return null;
        Arena a = bySlot.get(Packed.slot(Math.floorDiv(x + spacing / 2, spacing), Math.floorDiv(z + spacing / 2, spacing)));
        return a != null && a.contains(x, y, z) ? a : null;
    }

    public int count(ArenaTag tag) {
        int n = 0;
        for (Arena a : arenas.values()) if (a.tags.contains(tag)) n++;
        return n;
    }

    public int count(Kit kit) {
        int n = 0;
        for (Arena a : arenas.values()) if (matches(a, kit)) n++;
        return n;
    }

    public int available(Kit kit) {
        int n = 0;
        for (Arena a : arenas.values()) if (a.available() && matches(a, kit)) n++;
        return n;
    }

    private static boolean matches(Arena a, Kit kit) {
        for (ArenaTag t : kit.arenaTags) if (a.tags.contains(t)) return true;
        return false;
    }

    /** Picks a free arena for a kit, preferring the kit's first tag, and marks it busy. */
    public Arena reserve(Kit kit, String preferred) {
        if (preferred != null) {
            Arena a = get(preferred);
            if (a != null && a.available() && matches(a, kit)) { a.busy(true); return a; }
        }
        for (ArenaTag tag : kit.arenaTags) {
            List<Arena> free = new ArrayList<>();
            for (Arena a : arenas.values()) if (a.available() && a.tags.contains(tag)) free.add(a);
            if (!free.isEmpty()) {
                Arena a = free.get(ThreadLocalRandom.current().nextInt(free.size()));
                a.busy(true);
                return a;
            }
        }
        return null;
    }

    public void release(Arena a) {
        a.match(null);
        a.busy(false);
    }

    private int[] nextSlot() {
        for (int i = 0; i < 4096; i++) {
            int gx = i % GRID_COLUMNS, gz = i / GRID_COLUMNS;
            long key = Packed.slot(gx, gz);
            if (!bySlot.containsKey(key) && !pendingSlots.contains(key)) return new int[]{gx, gz};
        }
        throw new IllegalStateException("Arena grid is full");
    }

    public int maxArenaSize() { return spacing - 2 * Arena.MARGIN - 8; }

    /**
     * Pastes {@code grid} into the next free grid slot and registers the arena when done. The callback receives the
     * arena, or null with an error message.
     */
    public void create(String name, Set<ArenaTag> tags, BlockGrid grid, String source, int quality, Consumer<String> feedback, Consumer<Arena> done) {
        if (get(name) != null) { feedback.accept("An arena called " + name + " already exists"); done.accept(null); return; }
        pendingNames.add(name);
        if (grid.sizeX > maxArenaSize() || grid.sizeZ > maxArenaSize() || grid.sizeY > 200) {
            feedback.accept("Schematic is too big for the grid (" + grid.sizeX + "×" + grid.sizeY + "×" + grid.sizeZ + ", max " + maxArenaSize() + " wide)");
            done.accept(null);
            return;
        }
        int[] slot = nextSlot();
        long key = Packed.slot(slot[0], slot[1]);
        pendingSlots.add(key);
        int ox = slot[0] * spacing - grid.sizeX / 2, oz = slot[1] * spacing - grid.sizeZ / 2, oy = ORIGIN_Y;
        int[][] sp = SpawnFinder.spawns(grid, 0.2);
        double[] s1 = spawnAbs(sp[0], sp[1], ox, oy, oz), s2 = spawnAbs(sp[1], sp[0], ox, oy, oz);
        Arena arena = new Arena(name, tags, world.getName(), slot[0], slot[1], ox, oy, oz, grid.sizeX, grid.sizeY, grid.sizeZ, s1, s2, source, quality);
        arena.busy(true);
        ChunkPinner.pin(plugin, world, arena);
        plugin.jobs().add(new SchematicPaster(world, grid, ox, oy, oz, plugin.cfg().pasteBlocksPerTick, false, (placed, unknown) -> {
            pendingSlots.remove(key);
            pendingNames.remove(name);
            ChunkPinner.unpin(plugin, world, arena);
            register(arena);
            arena.busy(false);
            save();
            feedback.accept("Arena " + name + " ready: " + placed + " blocks" + (unknown > 0 ? ", " + unknown + " unknown block types skipped" : ""));
            done.accept(arena);
        }));
    }

    private static double[] spawnAbs(int[] s, int[] other, int ox, int oy, int oz) {
        double x = ox + s[0] + 0.5, y = oy + s[1], z = oz + s[2] + 0.5;
        double dx = other[0] - s[0], dz = other[2] - s[2];
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        return new double[]{x, y, z, yaw};
    }

    /** Re-pastes an arena from its source over the existing blocks (fixes anything a reset could not track). */
    public void repaste(Arena a, BlockGrid grid, Consumer<String> feedback) {
        if (a.busy()) { feedback.accept("Arena " + a.name + " is in use"); return; }
        a.busy(true);
        ChunkPinner.pin(plugin, world, a);
        plugin.jobs().add(new SchematicPaster(world, grid, a.originX, a.originY, a.originZ, plugin.cfg().pasteBlocksPerTick, true, (placed, unknown) -> {
            ChunkPinner.unpin(plugin, world, a);
            a.busy(false);
            feedback.accept("Arena " + a.name + " re-pasted (" + placed + " blocks changed)");
        }));
    }

    public boolean delete(Arena a, Consumer<String> feedback) {
        if (a.busy()) return false;
        arenas.remove(a.name.toLowerCase(Locale.ROOT));
        bySlot.remove(Packed.slot(a.gridX, a.gridZ));
        save();
        BlockGrid empty = new BlockGrid("clear", "ApexPvP", "generated", a.sizeX, a.sizeY, a.sizeZ, List.of(), new int[0], new int[0], 0, 0, null);
        ChunkPinner.pin(plugin, world, a);
        plugin.jobs().add(new SchematicPaster(world, empty, a.originX, a.originY, a.originZ, plugin.cfg().pasteBlocksPerTick, true, (placed, unknown) -> {
            ChunkPinner.unpin(plugin, world, a);
            feedback.accept("Arena " + a.name + " deleted and cleared");
        }));
        return true;
    }

    /** Builds fallback arenas for every tag that kits use but no arena provides. */
    public void generateMissingFallbacks(Consumer<String> feedback) {
        for (ArenaTag tag : plugin.kits().usedTags()) {
            if (count(tag) > 0) continue;
            // Bundled templates cover every kit tag and paste on first boot; generating procedural
            // fallbacks too would just double the startup paste load. (Disable arenas.bundled to fall back.)
            if (plugin.cfg().bundledArenas && BundledMaps.MAPS.stream().anyMatch(e -> e.tag().equals(tag.name()))) continue;
            generateFallback(tag, plugin.cfg().fallbackCopies, feedback);
        }
    }

    public void generateFallback(ArenaTag tag, int copies, Consumer<String> feedback) {
        if (tag == ArenaTag.TERRAIN) {
            // Custom SMP gets one arena per vanilla biome so queues rotate through varied natural terrain.
            for (String[] biome : new String[][]{{"TERRAIN", "plains"}, {"TERRAIN_TAIGA", "taiga"}, {"TERRAIN_DESERT", "desert"}, {"TERRAIN_FOREST", "forest"}}) {
                BlockGrid grid = FallbackArenaGenerator.generate(biome[0]);
                int quality = plugin.schematics().scorer().score(grid).total();
                for (int i = 1; i <= copies; i++) {
                    String name = uniqueName("terrain-" + biome[1]);
                    create(name, EnumSet.of(ArenaTag.TERRAIN), grid, "builtin:" + biome[0], quality, feedback, a -> {});
                }
            }
            return;
        }
        BlockGrid grid = FallbackArenaGenerator.generate(tag.name());
        int quality = plugin.schematics().scorer().score(grid).total();
        for (int i = 1; i <= copies; i++) {
            String name = uniqueName(tag.name().toLowerCase(Locale.ROOT).replace('_', '-'));
            create(name, EnumSet.of(tag), grid, "builtin:" + tag.name(), quality, feedback, a -> {});
        }
    }

    /**
     * Creates every bundled v2 arena template that {@code arenas.yml} does not have yet (named by map id).
     * Templates paste one at a time in the background so startup stays responsive; existing arenas are
     * skipped, so this is a no-op after the first boot. Called from onEnable when {@code arenas.bundled} is on.
     */
    public void createBundledArenas() {
        List<BundledMaps.Entry> todo = new ArrayList<>();
        for (BundledMaps.Entry e : BundledMaps.MAPS) if (!nameTaken(e.mapId())) todo.add(e);
        if (todo.isEmpty()) return;
        plugin.getLogger().info("Pasting " + todo.size() + " bundled arena(s) in the background...");
        pasteBundled(todo, 0);
    }

    private void pasteBundled(List<BundledMaps.Entry> todo, int i) {
        if (i >= todo.size()) return;
        BundledMaps.Entry e = todo.get(i);
        plugin.schematics().loadBundled(e.mapId()).whenComplete((loaded, err) -> {
            if (err != null || loaded == null) {
                plugin.getLogger().warning("Bundled arena " + e.mapId() + " could not be loaded: " + err);
                plugin.getServer().getScheduler().runTask(plugin, () -> pasteBundled(todo, i + 1));
                return;
            }
            ArenaTag tag = ArenaTag.parse(e.tag());
            Set<ArenaTag> tags = tag == null ? EnumSet.of(ArenaTag.FLAT) : EnumSet.of(tag);
            plugin.getServer().getScheduler().runTask(plugin, () ->
                create(e.mapId(), tags, loaded.grid(), "bundled:" + e.mapId(), loaded.report().total(),
                    msg -> plugin.getLogger().info(msg), a -> pasteBundled(todo, i + 1)));
        });
    }

    /** True if an arena exists or is being pasted under this name. */
    public boolean nameTaken(String name) { return get(name) != null || pendingNames.contains(name.toLowerCase(Locale.ROOT)); }

    public String uniqueName(String base) {
        for (int i = 1; ; i++) {
            String n = base + "-" + i;
            if (get(n) == null && !pendingNames.contains(n)) { pendingNames.add(n); return n; }
        }
    }

    private final Set<String> pendingNames = new HashSet<>();
}
