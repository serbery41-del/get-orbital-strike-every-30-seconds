package dev.arena.homebase.modules;

import dev.arena.homebase.core.*;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.*;
import org.bukkit.event.weather.WeatherChangeEvent;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.generator.WorldInfo;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.noise.SimplexOctaveGenerator;

/** World features. */
public final class WorldMods {
    private WorldMods() {}

    /** Async chunk pregeneration with a bounded number of chunks in flight; never blocks the main thread. */
    public static class Pregen extends Mod {
        private World world;
        private List<int[]> queue = List.of();
        private int next, done, inFlight;
        private long started;
        private CommandSender who;

        @Override protected void onStart() {
            sub("pregen", (s, a) -> {
                if (a.length > 0 && a[0].equalsIgnoreCase("cancel")) { queue = List.of(); Ui.ok(s, "Pregen cancelled."); return; }
                if (a.length > 0 && a[0].equalsIgnoreCase("status")) { Ui.info(s, status()); return; }
                World w = a.length > 0 ? Bukkit.getWorld(a[0]) : (s instanceof Player p ? p.getWorld() : Bukkit.getWorlds().get(0));
                if (w == null) throw new IllegalArgumentException("Unknown world");
                int r = a.length > 1 ? Integer.parseInt(a[1]) : i("radius");
                if (next < queue.size()) throw new IllegalStateException("A pregen is already running: " + status());
                start(s, w, r);
                Ui.ok(s, "Pregenerating " + queue.size() + " chunks in " + w.getName() + " (radius " + r + "). /homebase pregen status");
            });
            every(1, this::pump);
        }
        public void start(CommandSender s, World w, int radius) {
            world = w; who = s; next = 0; done = 0; inFlight = 0; started = System.currentTimeMillis();
            Location c = w.getWorldBorder().getCenter();
            queue = Parse.spiral(c.getBlockX() >> 4, c.getBlockZ() >> 4, radius);
        }
        public boolean finished() { return next >= queue.size() && inFlight == 0; }
        public int done() { return done; }
        public String status() {
            if (queue.isEmpty()) return "No pregen running.";
            double secs = Math.max(1, (System.currentTimeMillis() - started) / 1000.0);
            return String.format(Locale.ROOT, "Pregen %s: %d/%d chunks (%.0f%%), %.1f chunks/s", world.getName(), done, queue.size(), 100.0 * done / queue.size(), done / secs);
        }
        private void pump() {
            if (world == null || queue.isEmpty()) return;
            if (finished()) {
                if (who != null) { who.sendMessage(Component.text("Pregen finished: " + done + " chunks in " + world.getName(), Ui.ON)); who = null; }
                return;
            }
            double mspt = Bukkit.getAverageTickTime();
            int parallel = mspt > 45 ? 1 : i("parallel");
            while (inFlight < parallel && next < queue.size()) {
                int[] c = queue.get(next++);
                inFlight++;
                List<int[]> mine = queue;
                world.getChunkAtAsync(c[0], c[1], true).whenComplete((chunk, err) -> Bukkit.getScheduler().runTask(hb, () -> {
                    if (mine != queue) return;
                    inFlight--; done++;
                    if (who != null && done % Math.max(1, queue.size() / 10) == 0) who.sendMessage(Component.text(status(), Ui.GREY));
                }));
            }
        }
    }

    /** Re-applies gamerules saved from the panel on every start. */
    public static class GameRules extends Mod {
        @Override protected void onStart() {
            var names = hb.getConfig().getConfigurationSection("features.gamerules.names");
            if (names == null) return;
            for (String k : names.getKeys(false)) {
                GameRule<?> r = GameRule.getByName(names.getString(k, k));
                String v = hb.getConfig().getString("features.gamerules.values." + k);
                if (r == null || v == null) continue;
                for (World w : b("all_worlds") ? Bukkit.getWorlds() : List.of(Bukkit.getWorlds().get(0))) Gr.set(w, r, v);
            }
        }
    }

    public static class Border extends Mod {
        @Override protected void onStart() {
            World w = Bukkit.getWorld(s("world"));
            if (w == null) { hb.getLogger().warning("World border: no world called " + s("world")); return; }
            w.getWorldBorder().setCenter(i("center_x") + 0.5, i("center_z") + 0.5);
            w.getWorldBorder().setSize(i("size"));
        }
    }

    public static class BorderShrink extends Mod {
        @Override protected void onStart() {
            World w = Bukkit.getWorld(s("world"));
            if (w == null) { hb.getLogger().warning("Border shrink: no world called " + s("world")); return; }
            w.getWorldBorder().changeSize(i("target"), i("minutes") * 60L * 20L);
            dev.arena.homebase.core.Platform.broadcast(Component.text("The world border is shrinking to " + i("target") + " blocks over " + i("minutes") + " minutes!", Ui.WARN));
        }
    }

    /** Vein miner (ores, pickaxe) or tree feller (logs, axe). Breaks connected blocks with normal drops and tool wear. */
    public static class VeinMiner extends Mod {
        private final boolean trees;
        public VeinMiner(boolean trees) { this.trees = trees; }
        private boolean group(Material m) { return trees ? Tag.LOGS.isTagged(m) : (m.name().endsWith("_ORE") || m == Material.ANCIENT_DEBRIS); }
        private boolean same(Material origin, Material m) {
            if (trees) return Tag.LOGS.isTagged(m);
            return m == origin || m.name().replace("DEEPSLATE_", "").equals(origin.name().replace("DEEPSLATE_", ""));
        }
        @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
        public void brk(BlockBreakEvent e) {
            Player p = e.getPlayer();
            Material origin = e.getBlock().getType();
            ItemStack tool = p.getInventory().getItemInMainHand();
            if (!group(origin) || (b("sneak") && !p.isSneaking()) || p.getGameMode() == GameMode.CREATIVE) return;
            if (!tool.getType().name().endsWith(trees ? "_AXE" : "_PICKAXE")) return;
            Deque<Block> todo = new ArrayDeque<>(List.of(e.getBlock()));
            Set<Block> seen = new HashSet<>(todo);
            List<Block> found = new ArrayList<>();
            while (!todo.isEmpty() && found.size() < i("max")) {
                Block b = todo.poll();
                for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
                    Block n = b.getRelative(dx, dy, dz);
                    if (seen.add(n) && same(origin, n.getType())) { todo.add(n); found.add(n); }
                }
            }
            for (Block b : found) {
                if (p.getInventory().getItemInMainHand().getType().isAir()) break;
                b.breakNaturally(p.getInventory().getItemInMainHand());
                p.damageItemStack(EquipmentSlot.HAND, 1);
            }
        }
    }

    public static class VillagerNoTrade extends Mod {
        @EventHandler(ignoreCancelled = true)
        public void click(PlayerInteractEntityEvent e) {
            if ((e.getRightClicked() instanceof Villager || e.getRightClicked() instanceof WanderingTrader) && !hb.bots.isBot(e.getRightClicked())) {
                e.setCancelled(true);
                e.getPlayer().sendActionBar(Component.text("Villager trading is turned off", Ui.WARN));
            }
        }
    }

    public static class MobCap extends Mod {
        @EventHandler(ignoreCancelled = true)
        public void spawn(CreatureSpawnEvent e) {
            CreatureSpawnEvent.SpawnReason r = e.getSpawnReason();
            if (r != CreatureSpawnEvent.SpawnReason.NATURAL && r != CreatureSpawnEvent.SpawnReason.SPAWNER && r != CreatureSpawnEvent.SpawnReason.BREEDING
                && r != CreatureSpawnEvent.SpawnReason.EGG && r != CreatureSpawnEvent.SpawnReason.DISPENSE_EGG) return;
            int count = 0;
            for (Entity n : e.getLocation().getChunk().getEntities()) if (n instanceof LivingEntity && !(n instanceof Player)) count++;
            if (count >= i("per_chunk")) e.setCancelled(true);
        }
    }

    public static class NoSpawn extends Mod {
        private final EntityType type;
        public NoSpawn(String type) { this.type = EntityType.valueOf(type); }
        @EventHandler(ignoreCancelled = true)
        public void spawn(CreatureSpawnEvent e) { if (e.getEntityType() == type && e.getSpawnReason() == CreatureSpawnEvent.SpawnReason.NATURAL) e.setCancelled(true); }
    }

    public static class NoExplodeGrief extends Mod {
        private final EntityType type;
        public NoExplodeGrief(String type) { this.type = EntityType.valueOf(type); }
        @EventHandler(ignoreCancelled = true)
        public void boom(EntityExplodeEvent e) { if (e.getEntityType() == type) e.blockList().clear(); }
    }

    public static class NoEndermanGrief extends Mod {
        @EventHandler(ignoreCancelled = true)
        public void take(EntityChangeBlockEvent e) { if (e.getEntity() instanceof Enderman) e.setCancelled(true); }
    }

    public static class NoWitherBuild extends Mod {
        @EventHandler(ignoreCancelled = true)
        public void spawn(CreatureSpawnEvent e) { if (e.getSpawnReason() == CreatureSpawnEvent.SpawnReason.BUILD_WITHER) e.setCancelled(true); }
    }

    public static class PortalBlock extends Mod {
        private final World.Environment env;
        public PortalBlock(String env) { this.env = World.Environment.valueOf(env); }
        @EventHandler(ignoreCancelled = true)
        public void portal(PlayerPortalEvent e) {
            if (e.getTo() != null && e.getTo().getWorld() != null && e.getTo().getWorld().getEnvironment() == env && !exempt(e.getPlayer())) {
                e.setCancelled(true);
                e.getPlayer().sendActionBar(Component.text("That dimension is closed", Ui.WARN));
            }
        }
        @EventHandler(ignoreCancelled = true)
        public void entityPortal(EntityPortalEvent e) {
            if (e.getTo() != null && e.getTo().getWorld() != null && e.getTo().getWorld().getEnvironment() == env) e.setCancelled(true);
        }
    }

    public static class CropTrample extends Mod {
        @EventHandler(ignoreCancelled = true)
        public void step(PlayerInteractEvent e) {
            if (e.getAction() == org.bukkit.event.block.Action.PHYSICAL && e.getClickedBlock() != null && e.getClickedBlock().getType() == Material.FARMLAND) e.setCancelled(true);
        }
        @EventHandler(ignoreCancelled = true)
        public void mob(EntityInteractEvent e) { if (e.getBlock().getType() == Material.FARMLAND) e.setCancelled(true); }
    }

    public static class IceMelt extends Mod {
        @EventHandler(ignoreCancelled = true)
        public void fade(BlockFadeEvent e) {
            Material m = e.getBlock().getType();
            if (m == Material.ICE || m == Material.SNOW || m == Material.SNOW_BLOCK || m == Material.FROSTED_ICE) e.setCancelled(true);
        }
    }

    public static class FireSpread extends Mod {
        @EventHandler(ignoreCancelled = true)
        public void spread(BlockSpreadEvent e) { if (e.getSource().getType() == Material.FIRE) e.setCancelled(true); }
        @EventHandler(ignoreCancelled = true)
        public void burn(BlockBurnEvent e) { e.setCancelled(true); }
    }

    public static class RandomTp extends Mod {
        private final Map<UUID, Long> last = new HashMap<>();
        @Override protected void onStart() {
            command("rtp", null, (s, a) -> {
                Player p = Ui.player(s);
                long now = System.currentTimeMillis(), cd = i("cooldown") * 1000L;
                Long l = last.get(p.getUniqueId());
                if (l != null && now - l < cd && !exempt(p)) throw new IllegalStateException("You can /rtp again in " + Parse.human(cd - (now - l)));
                if (hb.tags.tagged(p.getUniqueId())) throw new IllegalStateException("Not while in combat.");
                last.put(p.getUniqueId(), now);
                Ui.info(p, "Finding a safe spot...");
                attempt(p, p.getWorld(), 0);
            });
        }
        private void attempt(Player p, World w, int tries) {
            if (tries >= 10 || !p.isOnline()) { if (p.isOnline()) Ui.err(p, "Couldn't find a safe spot, try again."); return; }
            Location c = w.getWorldBorder().getCenter();
            int r = (int) Math.min(i("radius"), w.getWorldBorder().getSize() / 2 - 16);
            int x = c.getBlockX() + ThreadLocalRandom.current().nextInt(-r, r + 1), z = c.getBlockZ() + ThreadLocalRandom.current().nextInt(-r, r + 1);
            w.getChunkAtAsync(x >> 4, z >> 4, true).thenAccept(chunk -> Bukkit.getScheduler().runTask(hb, () -> {
                Block top = w.getHighestBlockAt(x, z);
                if (top.isLiquid() || top.getType() == Material.MAGMA_BLOCK || top.getType() == Material.CACTUS || w.getEnvironment() != World.Environment.NORMAL) { attempt(p, w, tries + 1); return; }
                p.teleportAsync(top.getLocation().add(0.5, 1, 0.5)).thenAccept(ok -> { if (ok) Ui.ok(p, "Teleported to " + x + ", " + z); });
            }));
        }
    }

    public static class WeatherLock extends Mod {
        @Override protected void onStart() { for (World w : Bukkit.getWorlds()) { w.setStorm(false); w.setThundering(false); } }
        @EventHandler(ignoreCancelled = true)
        public void weather(WeatherChangeEvent e) { if (e.toWeatherState()) e.setCancelled(true); }
    }

    public static class ItemCleanup extends Mod {
        @Override protected void onStart() {
            long period = i("minutes") * 60L * 20L;
            every(period, () -> {
                if (b("warn")) dev.arena.homebase.core.Platform.broadcast(Component.text("Ground items will be cleared in 30 seconds.", Ui.WARN));
                later(b("warn") ? 600 : 1, () -> {
                    int n = 0;
                    for (World w : Bukkit.getWorlds()) for (org.bukkit.entity.Item it : w.getEntitiesByClass(org.bukkit.entity.Item.class)) { it.remove(); n++; }
                    dev.arena.homebase.core.Platform.broadcast(Component.text("Cleared " + n + " ground items.", Ui.GREY));
                });
            });
        }
    }

    // ---------------- broken worlds ----------------

    public static class BrokenWorlds extends Mod {
        public static final List<String> NAMES = List.of("farlands", "shattered", "null", "warfront", "kingdom", "skylands");
        @Override protected void onStart() {
            sub("worlds", (s, a) -> {
                if (a.length == 0 || a[0].equalsIgnoreCase("list")) {
                    for (String n : NAMES) Ui.info(s, n + ": " + (Bukkit.getWorld("homebase_" + n) != null ? "loaded" : "not created"));
                    return;
                }
                if (a.length < 2) throw new IllegalArgumentException("/homebase worlds <create|go|unload> <" + String.join("|", NAMES) + ">");
                String n = a[1].toLowerCase(Locale.ROOT);
                if (!NAMES.contains(n)) throw new IllegalArgumentException("Worlds: " + NAMES);
                switch (a[0].toLowerCase(Locale.ROOT)) {
                    case "create" -> { World w = create(n); Ui.ok(s, "Ready: " + w.getName()); }
                    case "go" -> { Player p = Ui.player(s); World w = create(n); p.teleportAsync(spawn(w)); }
                    case "unload" -> {
                        World w = Bukkit.getWorld("homebase_" + n);
                        if (w == null) throw new IllegalArgumentException("Not loaded");
                        for (Player p : w.getPlayers()) p.teleportAsync(Bukkit.getWorlds().get(0).getSpawnLocation());
                        Ui.ok(s, Bukkit.unloadWorld(w, true) ? "Unloaded " + w.getName() : "Couldn't unload yet; try again.");
                    }
                    default -> throw new IllegalArgumentException("/homebase worlds <create|go|unload> <name>");
                }
            });
        }
        public static Location spawn(World w) {
            int y = switch (w.getName()) { case "homebase_farlands" -> 201; case "homebase_shattered" -> 121; case "homebase_skylands" -> 101; default -> 65; };
            return new Location(w, 0.5, y, 0.5);
        }
        public static World create(String n) {
            World w = Bukkit.getWorld("homebase_" + n);
            if (w != null) return w;
            if (dev.arena.homebase.core.Platform.CARDBOARD) throw new IllegalStateException("Custom worlds need Paper: the Cardboard layer on Fabric can't create worlds.");
            ChunkGenerator g = switch (n) { case "farlands" -> new FarLands(); case "shattered" -> new Shattered();
                case "warfront" -> new Warfront(); case "kingdom" -> new Kingdom(); case "skylands" -> new Skylands(); default -> new NullVoid(); };
            w = new WorldCreator("homebase_" + n).generator(g).environment(n.equals("null") ? World.Environment.THE_END : n.equals("kingdom") ? World.Environment.NETHER : World.Environment.NORMAL).generateStructures(false).createWorld();
            if (w == null) throw new IllegalStateException("World creation failed");
            w.setSpawnLocation(spawn(w));
            return w;
        }
    }

    private abstract static class Gen extends ChunkGenerator {
        private volatile SimplexOctaveGenerator noise;
        protected SimplexOctaveGenerator noise(WorldInfo info) {
            SimplexOctaveGenerator n = noise;
            if (n == null) synchronized (this) {
                if (noise == null) { SimplexOctaveGenerator s = new SimplexOctaveGenerator(new Random(info.getSeed()), 4); s.setScale(1 / 64.0); noise = s; }
                n = noise;
            }
            return n;
        }
        protected static void platform(ChunkData d, int chunkX, int chunkZ, int y, Material m) {
            if (chunkX != 0 || chunkZ != 0) return;
            for (int x = 0; x < 8; x++) for (int z = 0; z < 8; z++) d.setBlock(x, y, z, m);
        }
    }

    /** Far Lands: tall stone walls riddled with horizontal gaps, water below sea level. */
    public static class FarLands extends Gen {
        @Override public void generateNoise(WorldInfo info, Random random, int cx, int cz, ChunkData d) {
            SimplexOctaveGenerator n = noise(info);
            int min = Math.max(info.getMinHeight(), -64), top = Math.min(info.getMaxHeight() - 1, 250);
            for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++) {
                int wx = cx * 16 + x, wz = cz * 16 + z;
                d.setBlock(x, min, z, Material.BEDROCK);
                for (int y = min + 1; y < top; y++) {
                    double v = n.noise(wx * 0.6, y * 3.0, wz * 0.6, 0.5, 0.5, true);
                    if (v > -0.15 + (y - 60) / 400.0) d.setBlock(x, y, z, y < 0 ? Material.DEEPSLATE : Material.STONE);
                    else if (y < 63) d.setBlock(x, y, z, Material.WATER);
                }
            }
            platform(d, cx, cz, 200, Material.GLASS);
            if (cx == 0 && cz == 0) for (int x = 0; x < 8; x++) for (int z = 0; z < 8; z++) for (int y = 201; y < 205; y++) d.setBlock(x, y, z, Material.AIR);
        }
    }

    /** Shattered: terrain where whole chunks are missing or lifted, like a world that broke apart. */
    public static class Shattered extends Gen {
        @Override public void generateNoise(WorldInfo info, Random random, int cx, int cz, ChunkData d) {
            long h = (cx * 341873128712L + cz * 132897987541L) ^ info.getSeed();
            int kind = (int) Math.floorMod(h, 5L);
            if (kind == 0 && !(cx == 0 && cz == 0)) return;
            int lift = kind == 1 ? 40 + (int) Math.floorMod(h >> 8, 40L) : 0;
            SimplexOctaveGenerator n = noise(info);
            for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++) {
                int wx = cx * 16 + x, wz = cz * 16 + z;
                int height = 64 + (int) (n.noise(wx, wz, 0.5, 0.5, true) * 24);
                int bottom = lift > 0 ? height + lift - 12 - (int) Math.floorMod(h >> (x + z), 6L) : Math.max(info.getMinHeight(), -64);
                for (int y = bottom; y <= height + lift; y++) {
                    Material m = y == height + lift ? Material.GRASS_BLOCK : y > height + lift - 4 ? Material.DIRT : (y < 0 ? Material.DEEPSLATE : Material.STONE);
                    d.setBlock(x, y, z, y == -64 ? Material.BEDROCK : m);
                }
            }
            platform(d, cx, cz, 120, Material.MOSSY_COBBLESTONE);
        }
    }

    /** Null: an endless void with crying-obsidian spikes and a small obsidian platform at spawn. */
    public static class NullVoid extends Gen {
        @Override public void generateNoise(WorldInfo info, Random random, int cx, int cz, ChunkData d) {
            platform(d, cx, cz, 64, Material.OBSIDIAN);
            long h = (cx * 73428767L) ^ (cz * 912931L) ^ info.getSeed();
            if (Math.floorMod(h, 6L) != 0) return;
            int px = (int) Math.floorMod(h >> 4, 12L) + 2, pz = (int) Math.floorMod(h >> 9, 12L) + 2;
            int base = 20 + (int) Math.floorMod(h >> 13, 30L), height = 20 + (int) Math.floorMod(h >> 17, 60L);
            for (int y = 0; y < height; y++) {
                int r = Math.max(0, 2 - y * 3 / height);
                for (int dx = -r; dx <= r; dx++) for (int dz = -r; dz <= r; dz++)
                    d.setBlock(px + dx, base + y, pz + dz, (y + dx + dz) % 4 == 0 ? Material.CRYING_OBSIDIAN : Material.OBSIDIAN);
            }
        }
    }

    /** War front: a cratered field with trench lines and two camp walls (NULL black in the west, clown red in the east). */
    public static class Warfront extends Gen {
        @Override public void generateNoise(WorldInfo info, Random random, int cx, int cz, ChunkData d) {
            SimplexOctaveGenerator n = noise(info);
            for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++) {
                int wx = cx * 16 + x, wz = cz * 16 + z, ax = Math.abs(wx);
                boolean spawn = ax < 8 && Math.abs(wz) < 8;
                int height = spawn ? 64 : 64 + (int) Math.round(n.noise(wx, wz, 0.5, 0.5, true) * 3);
                if (!spawn && n.noise(wx * 4.0, 500, wz * 4.0, 0.5, 0.5, true) > 0.45) height -= 3; // craters
                if (ax >= 36 && ax <= 38 && Math.floorMod(wz, 40) > 5) height -= 3; // trenches, with crossings
                d.setBlock(x, -64, z, Material.BEDROCK);
                for (int y = -63; y <= height; y++)
                    d.setBlock(x, y, z, y == height ? (spawn || height >= 64 ? Material.COARSE_DIRT : Material.GRAVEL) : y > height - 4 ? Material.DIRT : y < 0 ? Material.DEEPSLATE : Material.STONE);
                boolean gate = Math.abs(wz) < 4;
                if (ax >= 70 && ax <= 71 && Math.abs(wz) <= 48 && !gate) {
                    int top = 72 + (Math.floorMod(wz, 2) == 0 ? 1 : 0);
                    for (int y = height + 1; y <= top; y++) d.setBlock(x, y, z, wx < 0 ? Material.BLACK_CONCRETE : Material.RED_NETHER_BRICKS);
                }
            }
        }
    }

    /** Nether Kingdom: a blackstone keep with gold-capped corner towers in a lava sea. */
    public static class Kingdom extends Gen {
        @Override public void generateNoise(WorldInfo info, Random random, int cx, int cz, ChunkData d) {
            SimplexOctaveGenerator n = noise(info);
            for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++) {
                int wx = cx * 16 + x, wz = cz * 16 + z, ax = Math.abs(wx), az = Math.abs(wz), edge = Math.max(ax, az);
                d.setBlock(x, 0, z, Material.BEDROCK);
                int ground = 44 + (int) (n.noise(wx, wz, 0.5, 0.5, true) * 16);
                for (int y = 1; y <= Math.max(ground, 48); y++) d.setBlock(x, y, z, y <= ground ? Material.NETHERRACK : Material.LAVA);
                if (edge <= 32) {
                    for (int y = 48; y <= 64; y++) d.setBlock(x, y, z, y == 64 ? Material.POLISHED_BLACKSTONE : Material.BLACKSTONE);
                    boolean tower = ax >= 27 && az >= 27, wall = edge >= 31 && Math.min(ax, az) > 4;
                    int top = tower ? 82 : wall ? 72 + ((wx + wz) & 1) : 64;
                    for (int y = 65; y <= top; y++) d.setBlock(x, y, z, tower && y == top ? Material.GILDED_BLACKSTONE : Material.POLISHED_BLACKSTONE_BRICKS);
                } else if (Math.min(ax, az) <= 2 && edge <= 96) d.setBlock(x, 64, z, Material.NETHER_BRICKS); // bridges
            }
        }
    }

    /** Sky islands over the void, one per 48-block cell, for wind charge and pearl cannon fights. */
    public static class Skylands extends Gen {
        @Override public void generateNoise(WorldInfo info, Random random, int cx, int cz, ChunkData d) {
            for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++) {
                int wx = cx * 16 + x, wz = cz * 16 + z;
                int gx = Math.floorDiv(wx + 24, 48), gz = Math.floorDiv(wz + 24, 48);
                long h = (gx * 341873128712L + gz * 132897987541L) ^ info.getSeed();
                h ^= h >>> 17;
                boolean home = gx == 0 && gz == 0;
                int radius = home ? 14 : 7 + (int) Math.floorMod(h, 10L);
                int y = home ? 100 : 80 + (int) Math.floorMod(h >> 8, 45L);
                double dist = Math.hypot(wx - gx * 48, wz - gz * 48);
                if (dist > radius) continue;
                int depth = 2 + (int) ((radius - dist) * 0.8);
                for (int k = 0; k <= depth; k++)
                    d.setBlock(x, y - k, z, k == 0 ? Material.GRASS_BLOCK : k < 3 ? Material.DIRT : Material.STONE);
            }
        }
    }
}
