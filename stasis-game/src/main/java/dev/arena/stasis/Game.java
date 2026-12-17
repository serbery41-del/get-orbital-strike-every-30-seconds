package dev.arena.stasis;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.FaceAttachable;
import org.bukkit.block.data.type.BubbleColumn;
import org.bukkit.block.data.type.Switch;
import org.bukkit.block.data.type.TrapDoor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.Item;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Logger;

/** The whole stasis game: start, chambers, rollback journal, end and crash recovery. */
public final class Game {
    public enum State { IDLE, STARTING, ACTIVE, ENDING }
    public enum DeathMode { SPECTATE, RESPAWN }
    public enum PullResult { PULLED, ALREADY_USED, OWNER_OFFLINE, OWNER_ELIMINATED, OUTSIDE_BORDER, NOT_ACTIVE }

    /**
     * @param chamberOwnerDistance a player's own chamber is placed at least this far from their start spot
     * @param shrinkDelaySeconds   border starts shrinking this long after the start (0 = never)
     * @param shrinkFinalSize      border side length when the shrink is done
     * @param shrinkSeconds        how long the shrink takes
     */
    public record Settings(int borderSize, int edgeMargin, double playerSpacing, double chamberSpacing,
                           DeathMode deathMode, boolean protectChambers, double pullDamage,
                           double chamberOwnerDistance, int shrinkDelaySeconds, int shrinkFinalSize, int shrinkSeconds) {}

    private static final Set<Material> UNSAFE_GROUND = EnumSet.of(Material.LAVA, Material.MAGMA_BLOCK, Material.CACTUS,
            Material.CAMPFIRE, Material.SOUL_CAMPFIRE, Material.POWDER_SNOW, Material.FIRE, Material.SOUL_FIRE,
            Material.SWEET_BERRY_BUSH, Material.POINTED_DRIPSTONE, Material.WITHER_ROSE, Material.COBWEB,
            Material.BEDROCK, Material.SCAFFOLDING);

    private final StasisPlugin plugin;
    private final Logger log;
    private final Random random = new Random(new java.security.SecureRandom().nextLong());
    private final NamespacedKey sessionKey;
    private final Path sessionFile;
    private Settings settings;
    private Kits kits;

    private State state = State.IDLE;
    private String sessionId;
    private World world;
    private Arena arena;
    private double oldBorderX, oldBorderZ, oldBorderSize;
    private final Map<UUID, PlayerSnapshot> participants = new LinkedHashMap<>();
    private final Set<UUID> eliminated = new HashSet<>();
    private final Map<UUID, Location> deathLocations = new HashMap<>();
    private final List<Chamber> chambers = new ArrayList<>();
    private final Map<Pos, Chamber> buttons = new HashMap<>();
    private final Set<Pos> protectedBlocks = new HashSet<>();
    private final List<Location> spawnSpots = new ArrayList<>();
    private final RollbackJournal<Pos, BlockState> journal = new RollbackJournal<>();
    private final Map<UUID, PlayerSnapshot> pending = new LinkedHashMap<>();
    private boolean winnerAnnounced;
    private final java.util.concurrent.atomic.AtomicLong saveSequence = new java.util.concurrent.atomic.AtomicLong();
    private long lastWrittenSequence = -1;
    private BukkitTask autosave;
    private BukkitTask shrinkWarnTask, shrinkTask;

    Game(StasisPlugin plugin, Settings settings, Kits kits) {
        this.plugin = plugin;
        this.log = plugin.getLogger();
        this.settings = settings;
        this.kits = kits;
        this.sessionKey = new NamespacedKey(plugin, "session");
        this.sessionFile = plugin.getDataFolder().toPath().resolve("session.yml");
    }

    void reconfigure(Settings settings, Kits kits) {
        this.settings = settings;
        this.kits = kits;
    }

    // ------------------------------------------------------------------ queries used by listeners

    public State state() { return state; }
    public boolean active() { return state == State.ACTIVE; }
    public boolean recording(World w) { return (state == State.ACTIVE || state == State.STARTING) && world != null && world.equals(w); }
    public boolean isParticipant(UUID id) { return participants.containsKey(id); }
    public boolean isEliminated(UUID id) { return eliminated.contains(id); }
    public boolean isProtected(Block b) { return active() && settings.protectChambers() && b.getWorld().equals(world) && protectedBlocks.contains(pos(b)); }
    public Chamber chamberAtButton(Block b) { return active() && b.getWorld().equals(world) ? buttons.get(pos(b)) : null; }
    public Settings settings() { return settings; }
    public World world() { return world; }
    public String sessionId() { return sessionId; }
    public NamespacedKey sessionKey() { return sessionKey; }

    /** Arena plus a 24-block pad (explosions and flowing liquid at the border). */
    public boolean nearArena(int x, int z) {
        Arena a = arena;
        return a != null && x >= a.minX() - 24 && x <= a.maxX() + 24 && z >= a.minZ() - 24 && z <= a.maxZ() + 24;
    }

    static Pos pos(Block b) { return new Pos(b.getX(), b.getY(), b.getZ()); }

    /** Remembers the original state of a block the first time anything changes it during the game. */
    public void record(Block b) {
        if (!recording(b.getWorld()) || !nearArena(b.getX(), b.getZ())) return;
        journal.recordIfAbsent(pos(b), b::getState);
    }

    public void record(BlockState original) {
        if (!recording(original.getWorld()) || !nearArena(original.getX(), original.getZ())) return;
        journal.recordIfAbsent(new Pos(original.getX(), original.getY(), original.getZ()), () -> original);
    }

    // ------------------------------------------------------------------ start

    public void start(CommandSender sender, World w, int centerX, int centerZ) {
        if (state != State.IDLE) {
            sender.sendMessage(msg("A stasis game is already " + state.name().toLowerCase() + ". Use /stasis end first.", NamedTextColor.RED));
            return;
        }
        if (w.getEnvironment() == World.Environment.NETHER) {
            sender.sendMessage(msg("Stasis games need a world with an open sky (not the Nether).", NamedTextColor.RED));
            return;
        }
        List<Player> players = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers())
            if (!p.hasPermission("stasis.exempt") && !p.isDead()) players.add(p);
        // fresh randomness every game; join order has no influence on who lands where
        random.setSeed(new java.security.SecureRandom().nextLong());
        java.util.Collections.shuffle(players, random);
        if (players.isEmpty()) {
            sender.sendMessage(msg("No players to put in the game (everyone online is exempt or dead).", NamedTextColor.RED));
            return;
        }
        double half = settings.borderSize() / 2.0;
        if (Math.abs(centerX) + half > w.getWorldBorder().getMaxCenterCoordinate() || Math.abs(centerZ) + half > w.getWorldBorder().getMaxCenterCoordinate()) {
            sender.sendMessage(msg("That center is too close to the edge of the world.", NamedTextColor.RED));
            return;
        }
        state = State.STARTING;
        world = w;
        arena = new Arena(centerX, centerZ, settings.borderSize(), settings.edgeMargin());
        sessionId = UUID.randomUUID().toString();
        sender.sendMessage(msg("Finding safe surface spots in the " + settings.borderSize() + "x" + settings.borderSize()
                + " area around " + centerX + ", " + centerZ + "...", NamedTextColor.YELLOW));
        log.info("STASIS_STARTING world=" + w.getName() + " center=" + centerX + "," + centerZ + " players=" + players.size());

        List<int[]> taken = new ArrayList<>();
        findMany(players.size(), settings.playerSpacing(), 0, taken)
                .thenCompose(playerSpots -> {
                    List<int[]> chamberTaken = new ArrayList<>();
                    for (int[] s : playerSpots) chamberTaken.add(new int[]{s[0], s[2]});
                    return findChambers(playerSpots, chamberTaken)
                            .thenApply(chamberSpots -> List.of(playerSpots, chamberSpots));
                })
                .whenComplete((spots, error) -> onMain(() -> {
                    if (!plugin.isEnabled() || state != State.STARTING) return null;
                    if (error != null || spots == null) {
                        log.warning("Stasis start failed: " + error);
                        state = State.IDLE;
                        reset();
                        sender.sendMessage(msg("Could not start: " + (error == null ? "unknown error" : rootMessage(error)), NamedTextColor.RED));
                        return null;
                    }
                    begin(sender, players, spots.get(0), spots.get(1));
                    return null;
                }));
    }

    private void begin(CommandSender sender, List<Player> players, List<int[]> playerSpots, List<int[]> chamberSpots) {
        WorldBorder border = world.getWorldBorder();
        oldBorderX = border.getCenter().getX();
        oldBorderZ = border.getCenter().getZ();
        oldBorderSize = border.getSize();
        border.setCenter(arena.borderCenterX(), arena.borderCenterZ());
        border.setSize(settings.borderSize());

        int index = 0;
        for (Player p : players) {
            int[] spot = playerSpots.get(index);
            int[] chamberSpot = chamberSpots.get(index);
            index++;
            if (!p.isOnline() || p.isDead()) continue;
            participants.put(p.getUniqueId(), PlayerSnapshot.capture(p));
            Location start = new Location(world, spot[0] + 0.5, spot[1] + 1, spot[2] + 0.5, random.nextFloat() * 360f - 180f, 0f);
            spawnSpots.add(start);
            preparePlayer(p);
            List<String> extras = kits.give(p, random, log);
            p.leaveVehicle();
            p.teleportAsync(start, PlayerTeleportEvent.TeleportCause.PLUGIN);
            log.info("STASIS_SCATTER " + p.getName() + " " + spot[0] + " " + (spot[1] + 1) + " " + spot[2]);
            log.info("STASIS_KIT " + p.getName() + " extras=" + extras);

            Chamber chamber = new Chamber(p.getUniqueId(), p.getName(), new Pos(chamberSpot[0], chamberSpot[1] + 1, chamberSpot[2]));
            buildChamber(chamber);
            chambers.add(chamber);
            buttons.put(chamber.button(), chamber);
            protectedBlocks.addAll(chamber.structure());
            Location arrival = chamber.arrival(world);
            log.info("STASIS_CHAMBER " + p.getName() + " base=" + chamber.base.encode() + " button=" + chamber.button().encode()
                    + " arrival=" + arrival.getBlockX() + "," + arrival.getBlockY() + "," + arrival.getBlockZ());
        }
        if (participants.isEmpty()) {
            endInternal(false);
            sender.sendMessage(msg("Everyone left before the game could start.", NamedTextColor.RED));
            return;
        }
        state = State.ACTIVE;
        winnerAnnounced = false;
        saveSession();
        autosave = Bukkit.getScheduler().runTaskTimer(plugin, this::saveSession, 600L, 600L);
        scheduleShrink();

        Title title = Title.title(Component.text("STASIS", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD),
                Component.text(settings.borderSize() + "x" + settings.borderSize() + " - fight!", NamedTextColor.GRAY),
                Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(3), Duration.ofSeconds(1)));
        for (UUID id : participants.keySet()) {
            Player p = Bukkit.getPlayer(id);
            if (p == null) continue;
            p.showTitle(title);
            p.playSound(p.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 0.6f, 1.4f);
        }
        Bukkit.broadcast(msg("Stasis game started with " + participants.size() + " player(s)! Border: "
                + settings.borderSize() + "x" + settings.borderSize() + ".", NamedTextColor.LIGHT_PURPLE));
        Bukkit.broadcast(msg("Everyone has a stasis chamber hidden somewhere in the arena. Press the button on a chamber to pull its owner there (one use each).", NamedTextColor.GRAY));
        if (shrinkTask != null)
            Bukkit.broadcast(msg("The border starts shrinking to " + settings.shrinkFinalSize() + "x" + settings.shrinkFinalSize()
                    + " in " + Arena.describeSeconds(settings.shrinkDelaySeconds()) + ".", NamedTextColor.GRAY));
        sender.sendMessage(msg("Started. /stasis end puts everything back.", NamedTextColor.GREEN));
        log.info("STASIS_STARTED world=" + world.getName() + " center=" + arena.centerX() + "," + arena.centerZ()
                + " size=" + settings.borderSize() + " players=" + participants.size() + " chambers=" + chambers.size());
    }

    // ------------------------------------------------------------------ shrinking border

    private void scheduleShrink() {
        cancelShrink();
        if (settings.shrinkDelaySeconds() <= 0 || settings.shrinkFinalSize() >= settings.borderSize()) return;
        long delay = settings.shrinkDelaySeconds() * 20L;
        if (delay > 30 * 20L) shrinkWarnTask = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (state == State.ACTIVE) Bukkit.broadcast(msg("The border starts shrinking in 30 seconds!", NamedTextColor.RED));
        }, delay - 30 * 20L);
        shrinkTask = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (state != State.ACTIVE || world == null) return;
            WorldBorder border = world.getWorldBorder();
            long ticks = Math.max(1, settings.shrinkSeconds()) * 20L;
            border.changeSize(settings.shrinkFinalSize(), ticks);
            Title title = Title.title(Component.text("BORDER SHRINKING", NamedTextColor.RED, TextDecoration.BOLD),
                    Component.text(settings.borderSize() + " -> " + settings.shrinkFinalSize() + " over " + Arena.describeSeconds(settings.shrinkSeconds()), NamedTextColor.GRAY),
                    Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(3), Duration.ofSeconds(1)));
            for (UUID id : participants.keySet()) {
                Player p = Bukkit.getPlayer(id);
                if (p == null) continue;
                p.showTitle(title);
                p.playSound(p.getLocation(), Sound.BLOCK_BEACON_DEACTIVATE, 1f, 0.6f);
            }
            Bukkit.broadcast(msg("The border is shrinking to " + settings.shrinkFinalSize() + "x" + settings.shrinkFinalSize()
                    + "! Chambers outside it stop working.", NamedTextColor.RED));
            log.info("STASIS_BORDER_SHRINK from=" + settings.borderSize() + " to=" + settings.shrinkFinalSize() + " seconds=" + settings.shrinkSeconds());
        }, delay);
    }

    private void cancelShrink() {
        if (shrinkWarnTask != null) shrinkWarnTask.cancel();
        if (shrinkTask != null) shrinkTask.cancel();
        shrinkWarnTask = null;
        shrinkTask = null;
    }

    private void preparePlayer(Player p) {
        for (PotionEffect e : p.getActivePotionEffects()) p.removePotionEffect(e.getType());
        p.setGameMode(GameMode.SURVIVAL);
        p.setFlying(false);
        p.setAllowFlight(false);
        AttributeInstance max = p.getAttribute(Attribute.MAX_HEALTH);
        p.setHealth(max == null ? 20.0 : max.getValue());
        p.setAbsorptionAmount(0);
        p.setFoodLevel(20);
        p.setSaturation(5f);
        p.setExhaustion(0f);
        p.setFireTicks(0);
        p.setFallDistance(0f);
        p.setRemainingAir(p.getMaximumAir());
    }

    // ------------------------------------------------------------------ surface search

    /** Finds {@code count} spots one after another, relaxing the spacing if the terrain does not allow it. */
    private CompletableFuture<List<int[]>> findMany(int count, double spacing, double minSpacing, List<int[]> taken) {
        List<int[]> found = new ArrayList<>();
        CompletableFuture<Void> chain = CompletableFuture.completedFuture(null);
        for (int i = 0; i < count; i++) {
            chain = chain.thenCompose(v -> findOne(taken, spacing, minSpacing, null, 0, 0).thenAccept(spot -> {
                found.add(spot);
                taken.add(new int[]{spot[0], spot[2]});
            }));
        }
        return chain.thenApply(v -> found);
    }

    /** One chamber per player, anywhere in the arena but far from that player's own start spot. */
    private CompletableFuture<List<int[]>> findChambers(List<int[]> playerSpots, List<int[]> taken) {
        List<int[]> found = new ArrayList<>();
        CompletableFuture<Void> chain = CompletableFuture.completedFuture(null);
        for (int[] owner : playerSpots) {
            int[] avoid = {owner[0], owner[2]};
            chain = chain.thenCompose(v -> findOne(taken, settings.chamberSpacing(), 6, avoid, settings.chamberOwnerDistance(), 0).thenAccept(spot -> {
                found.add(spot);
                taken.add(new int[]{spot[0], spot[2]});
            }));
        }
        return chain.thenApply(v -> found);
    }

    private CompletableFuture<int[]> findOne(List<int[]> taken, double spacing, double minSpacing, int[] avoid, double avoidDistance, int round) {
        if (round >= 6) return CompletableFuture.failedFuture(new IllegalStateException(
                "no safe dry land found in the arena (is it all ocean or lava?)"));
        return attempt(taken, spacing, avoid, avoidDistance, 40).thenCompose(spot -> spot != null
                ? CompletableFuture.completedFuture(spot)
                : findOne(taken, Math.max(minSpacing, round >= 3 ? 0 : spacing / 2), minSpacing, avoid,
                        round >= 4 ? 0 : avoidDistance * 0.6, round + 1));
    }

    private CompletableFuture<int[]> attempt(List<int[]> taken, double spacing, int[] avoid, double avoidDistance, int remaining) {
        if (remaining <= 0) return CompletableFuture.completedFuture(null);
        int[] column = arena.randomColumn(random);
        if (!Arena.farEnough(taken, column[0], column[1], spacing)
                || (avoid != null && !Arena.farEnough(List.of(avoid), column[0], column[1], avoidDistance)))
            return attempt(taken, spacing, avoid, avoidDistance, remaining - 1);
        return world.getChunkAtAsync(column[0] >> 4, column[1] >> 4)
                .thenCompose(chunk -> onMain(() -> surfaceY(column[0], column[1])))
                .thenCompose(y -> y == null ? attempt(taken, spacing, avoid, avoidDistance, remaining - 1)
                        : CompletableFuture.completedFuture(new int[]{column[0], y, column[1]}));
    }

    /** Y of a safe, dry, solid surface block at the column, or null. Must run on the main thread. */
    private Integer surfaceY(int x, int z) {
        int y = world.getHighestBlockYAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES);
        if (y <= world.getMinHeight() + 1 || y + ChamberLayout.HEIGHT + 3 >= world.getMaxHeight()) return null;
        Block ground = world.getBlockAt(x, y, z);
        Material type = ground.getType();
        if (ground.isLiquid() || !type.isSolid() || UNSAFE_GROUND.contains(type)) return null;
        if (ground.getBlockData() instanceof org.bukkit.block.data.Waterlogged wl && wl.isWaterlogged()) return null;
        for (int dy = 1; dy <= 2; dy++) {
            Block above = ground.getRelative(0, dy, 0);
            if (!above.isPassable() || above.isLiquid() || UNSAFE_GROUND.contains(above.getType())) return null;
        }
        return y;
    }

    private <T> CompletableFuture<T> onMain(java.util.function.Supplier<T> task) {
        if (Bukkit.isPrimaryThread()) {
            try {
                return CompletableFuture.completedFuture(task.get());
            } catch (RuntimeException ex) {
                return CompletableFuture.failedFuture(ex);
            }
        }
        CompletableFuture<T> future = new CompletableFuture<>();
        if (!plugin.isEnabled()) {
            future.completeExceptionally(new IllegalStateException("plugin disabled"));
            return future;
        }
        Bukkit.getScheduler().runTask(plugin, () -> {
            try {
                future.complete(task.get());
            } catch (RuntimeException ex) {
                future.completeExceptionally(ex);
            }
        });
        return future;
    }

    // ------------------------------------------------------------------ chambers

    private void buildChamber(Chamber c) {
        for (ChamberLayout.Placement p : ChamberLayout.placements()) {
            Block b = world.getBlockAt(c.base.x() + p.dx(), c.base.y() + p.dy(), c.base.z() + p.dz());
            journal.recordIfAbsent(pos(b), b::getState);
            b.setBlockData(blockFor(p.part()), false);
        }
        Location pearlAt = new Location(world, c.base.x() + 0.5, c.base.y() + ChamberLayout.PEARL_DY, c.base.z() + 0.5);
        ItemDisplay pearl = world.spawn(pearlAt, ItemDisplay.class, d -> {
            d.setItemStack(new ItemStack(Material.ENDER_PEARL));
            d.setBillboard(Display.Billboard.CENTER);
            d.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), new Vector3f(0.45f, 0.45f, 0.45f), new AxisAngle4f()));
            d.getPersistentDataContainer().set(sessionKey, PersistentDataType.STRING, sessionId);
        });
        c.pearlDisplay = pearl.getUniqueId();
        Location labelAt = new Location(world, c.base.x() + 0.5, c.base.y() + ChamberLayout.HEIGHT + 0.4, c.base.z() + 0.5);
        TextDisplay label = world.spawn(labelAt, TextDisplay.class, d -> {
            d.text(labelText(c));
            d.setBillboard(Display.Billboard.CENTER);
            d.setShadowed(true);
            d.getPersistentDataContainer().set(sessionKey, PersistentDataType.STRING, sessionId);
        });
        c.label = label.getUniqueId();
    }

    private static Component labelText(Chamber c) {
        if (c.used) {
            return Component.text(c.ownerName + "'s Stasis", NamedTextColor.DARK_GRAY)
                    .append(Component.newline()).append(Component.text("(already used)", NamedTextColor.GRAY));
        }
        return Component.text(c.ownerName + "'s Stasis", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD)
                .append(Component.newline())
                .append(Component.text("Press the button to pull them here", NamedTextColor.GRAY).decoration(TextDecoration.BOLD, false));
    }

    private static BlockData blockFor(ChamberLayout.Part part) {
        return switch (part) {
            case FOUNDATION -> Material.OBSIDIAN.createBlockData();
            case WALL -> Material.TINTED_GLASS.createBlockData();
            case BUTTON_SUPPORT -> Material.CRYING_OBSIDIAN.createBlockData();
            case SOUL_SAND -> Material.SOUL_SAND.createBlockData();
            case BUBBLE_COLUMN -> {
                BubbleColumn data = (BubbleColumn) Material.BUBBLE_COLUMN.createBlockData();
                data.setDrag(false);
                yield data;
            }
            case TRAPDOOR -> {
                TrapDoor data = (TrapDoor) Material.IRON_TRAPDOOR.createBlockData();
                data.setOpen(true);
                data.setHalf(Bisected.Half.TOP);
                data.setFacing(BlockFace.NORTH);
                data.setWaterlogged(true);
                yield data;
            }
            case BUTTON -> {
                Switch data = (Switch) Material.POLISHED_BLACKSTONE_BUTTON.createBlockData();
                data.setAttachedFace(FaceAttachable.AttachedFace.WALL);
                data.setFacing(BlockFace.SOUTH);
                yield data;
            }
            case CLEAR -> Material.AIR.createBlockData();
        };
    }

    /** Pulls the chamber's owner to it, like breaking a real stasis pearl. One use per chamber. */
    public PullResult pull(Chamber c, String byName) {
        if (!active()) return PullResult.NOT_ACTIVE;
        if (c.used) return PullResult.ALREADY_USED;
        Player owner = Bukkit.getPlayer(c.owner);
        if (owner == null || !owner.isOnline()) return PullResult.OWNER_OFFLINE;
        if (eliminated.contains(c.owner) || owner.isDead()) return PullResult.OWNER_ELIMINATED;
        if (!world.getWorldBorder().isInside(c.arrival(world))) return PullResult.OUTSIDE_BORDER;
        c.used = true;

        Block trapdoor = world.getBlockAt(c.trapdoor().x(), c.trapdoor().y(), c.trapdoor().z());
        if (trapdoor.getBlockData() instanceof TrapDoor td) {
            td.setOpen(false);
            trapdoor.setBlockData(td, false);
        }
        Entity pearl = c.pearlDisplay == null ? null : Bukkit.getEntity(c.pearlDisplay);
        if (pearl != null) pearl.remove();
        Entity label = c.label == null ? null : Bukkit.getEntity(c.label);
        if (label instanceof TextDisplay text) text.text(labelText(c));

        Location from = owner.getLocation();
        Location arrival = c.arrival(world);
        for (int dy = 0; dy <= 1; dy++) {
            Block space = arrival.getBlock().getRelative(0, dy, 0);
            if (!space.isPassable() || space.isLiquid() || space.getType() == Material.COBWEB || space.getType() == Material.FIRE) {
                journal.recordIfAbsent(pos(space), space::getState);
                space.setType(Material.AIR, false);
            }
        }
        world.spawnParticle(Particle.PORTAL, from, 60, 0.4, 0.9, 0.4, 0.4);
        owner.leaveVehicle();
        owner.teleportAsync(arrival, PlayerTeleportEvent.TeleportCause.PLUGIN).thenAccept(ok -> {
            if (!ok || !owner.isOnline()) return;
            owner.setFallDistance(0f);
            world.playSound(arrival, Sound.ENTITY_PLAYER_TELEPORT, 1f, 1f);
            world.spawnParticle(Particle.REVERSE_PORTAL, arrival.clone().add(0, 1, 0), 80, 0.4, 0.9, 0.4, 0.05);
            if (settings.pullDamage() > 0) owner.damage(settings.pullDamage());
        });
        owner.sendMessage(msg(byName.equals(owner.getName()) ? "You triggered your own stasis!"
                : byName + " triggered your stasis! You were pulled to your chamber.", NamedTextColor.LIGHT_PURPLE));
        log.info("STASIS_PULLED " + owner.getName() + " by " + byName);
        saveSession();
        return PullResult.PULLED;
    }

    public Chamber chamberOf(UUID owner) {
        for (Chamber c : chambers) if (c.owner.equals(owner)) return c;
        return null;
    }

    // ------------------------------------------------------------------ deaths & joins

    public void onDeath(Player p) {
        if (!active() || !participants.containsKey(p.getUniqueId())) return;
        if (settings.deathMode() == DeathMode.SPECTATE) {
            eliminated.add(p.getUniqueId());
            deathLocations.put(p.getUniqueId(), p.getLocation());
            int alive = aliveCount();
            Bukkit.broadcast(msg(p.getName() + " is out! " + alive + " player(s) left.", NamedTextColor.GOLD));
            if (alive <= 1 && !winnerAnnounced && participants.size() > 1) {
                winnerAnnounced = true;
                String winner = null;
                UUID winnerId = null;
                for (UUID id : participants.keySet()) if (!eliminated.contains(id)) {
                    winner = participants.get(id).name;
                    winnerId = id;
                }
                Component text = winner == null ? msg("Nobody survived the stasis game!", NamedTextColor.GOLD)
                        : msg(winner + " wins the stasis game!", NamedTextColor.GOLD);
                Bukkit.broadcast(text);
                Bukkit.broadcast(msg("An admin can run /stasis end to put everything back.", NamedTextColor.GRAY));
                log.info("STASIS_WINNER " + winner);
                if (winnerId != null) plugin.rewards().offer(winnerId, winner);
            }
        }
        saveSession();
    }

    /** Where a participant respawns during the game, or null to leave vanilla behaviour. */
    public Location respawnLocation(Player p) {
        if (!active() || !participants.containsKey(p.getUniqueId())) return null;
        if (eliminated.contains(p.getUniqueId())) {
            Location death = deathLocations.get(p.getUniqueId());
            if (death != null && death.getWorld().equals(world) && arena.contains(death.getBlockX(), death.getBlockZ())) {
                Location l = death.clone();
                l.setY(Math.max(l.getY(), world.getMinHeight() + 1));
                return l;
            }
            return spawnSpots.isEmpty() ? null : spawnSpots.get(0);
        }
        List<Location> inside = new ArrayList<>();
        for (Location l : spawnSpots) if (world.getWorldBorder().isInside(l)) inside.add(l);
        if (!inside.isEmpty()) return inside.get(random.nextInt(inside.size()));
        if (spawnSpots.isEmpty()) return null;
        int cx = arena.centerX(), cz = arena.centerZ();
        return new Location(world, cx + 0.5, world.getHighestBlockYAt(cx, cz) + 1, cz + 0.5);
    }

    public void afterRespawn(Player p) {
        if (!active() || !participants.containsKey(p.getUniqueId())) return;
        if (eliminated.contains(p.getUniqueId())) {
            p.setGameMode(GameMode.SPECTATOR);
            p.sendMessage(msg("You are out. You can spectate until the game ends.", NamedTextColor.GRAY));
        } else if (settings.deathMode() == DeathMode.RESPAWN) {
            preparePlayer(p);
            kits.give(p, random, log);
            p.sendMessage(msg("You respawned with a fresh kit.", NamedTextColor.GRAY));
        }
    }

    public void onJoin(Player p) {
        plugin.rewards().onJoin(p);
        PlayerSnapshot snap = pending.remove(p.getUniqueId());
        if (snap != null) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (p.isOnline()) restorePlayer(p, snap, false);
            }, 5L);
            saveSession();
            return;
        }
        if (!holdsInventory(p.getUniqueId())) plugin.rewards().deliverLater(p);
        if (active() && participants.containsKey(p.getUniqueId())) {
            p.sendMessage(msg("You are still in the stasis game.", NamedTextColor.LIGHT_PURPLE));
        } else if (active()) {
            p.sendMessage(msg("A stasis game is running right now.", NamedTextColor.GRAY));
        }
    }

    /** True while the plugin still owns this player's inventory (in the game, or waiting to be restored). */
    public boolean holdsInventory(UUID id) {
        return ((state == State.ACTIVE || state == State.ENDING) && participants.containsKey(id)) || pending.containsKey(id);
    }

    private int aliveCount() {
        int n = 0;
        for (UUID id : participants.keySet()) if (!eliminated.contains(id)) n++;
        return n;
    }

    // ------------------------------------------------------------------ end

    /** Ends the game and puts every block, the border and every player back. */
    public boolean end(CommandSender sender) {
        if (state == State.STARTING) {
            state = State.IDLE;
            reset();
            sender.sendMessage(msg("Start cancelled.", NamedTextColor.YELLOW));
            return true;
        }
        if (state != State.ACTIVE) {
            sender.sendMessage(msg("No stasis game is running.", NamedTextColor.RED));
            return false;
        }
        int[] counts = endInternal(false);
        Bukkit.broadcast(msg("The stasis game is over. Everything has been put back to normal.", NamedTextColor.LIGHT_PURPLE));
        sender.sendMessage(msg("Restored " + counts[0] + " block(s) and " + counts[1] + " player(s)"
                + (counts[2] > 0 ? "; " + counts[2] + " offline player(s) will be restored when they join." : "."), NamedTextColor.GREEN));
        return true;
    }

    /** Called when the plugin is disabled (server stop / reload). */
    void shutdown() {
        if (state == State.ACTIVE) {
            int[] counts = endInternal(true);
            log.info("Server stopping: stasis game ended, restored " + counts[0] + " blocks.");
        } else if (state == State.STARTING) {
            state = State.IDLE;
            reset();
        }
        if (autosave != null) autosave.cancel();
    }

    /** @return {restored blocks, restored online players, pending offline players} */
    private int[] endInternal(boolean shuttingDown) {
        state = State.ENDING;
        cancelShrink();
        if (autosave != null) {
            autosave.cancel();
            autosave = null;
        }
        int blocks = 0;
        for (Map.Entry<Pos, BlockState> e : journal.entries()) {
            try {
                e.getValue().update(true, false);
                blocks++;
            } catch (RuntimeException ex) {
                log.warning("Could not restore block at " + e.getKey().encode() + ": " + ex);
            }
        }
        for (Chamber c : chambers) {
            removeEntity(c.pearlDisplay);
            removeEntity(c.label);
        }
        int entities = sweepEntities();

        WorldBorder border = world.getWorldBorder();
        border.setCenter(oldBorderX, oldBorderZ);
        border.setSize(oldBorderSize);

        int online = 0;
        for (Map.Entry<UUID, PlayerSnapshot> e : participants.entrySet()) {
            Player p = Bukkit.getPlayer(e.getKey());
            if (p != null && p.isOnline()) {
                restorePlayer(p, e.getValue(), shuttingDown);
                online++;
            } else {
                pending.put(e.getKey(), e.getValue());
            }
        }
        log.info("STASIS_ENDED restoredBlocks=" + blocks + " removedEntities=" + entities + " players=" + online + " pending=" + pending.size());
        state = State.IDLE;
        reset();
        saveSession();
        return new int[]{blocks, online, pending.size()};
    }

    private void restorePlayer(Player p, PlayerSnapshot snap, boolean shuttingDown) {
        if (p.isDead()) {
            if (shuttingDown) {
                pending.put(p.getUniqueId(), snap);
                return;
            }
            p.spigot().respawn();
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (p.isOnline()) restorePlayer(p, snap, false);
                else {
                    pending.put(p.getUniqueId(), snap);
                    saveSession();
                }
            }, 2L);
            return;
        }
        p.leaveVehicle();
        snap.applyState(p, log);
        Location back = snap.location();
        if (shuttingDown) p.teleport(back, PlayerTeleportEvent.TeleportCause.PLUGIN);
        else p.teleportAsync(back, PlayerTeleportEvent.TeleportCause.PLUGIN);
        p.updateInventory();
        log.info("STASIS_RESTORED " + p.getName() + " " + back.getBlockX() + " " + back.getBlockY() + " " + back.getBlockZ());
        if (!shuttingDown) plugin.rewards().deliverLater(p);
    }

    private void removeEntity(UUID id) {
        if (id == null) return;
        Entity e = Bukkit.getEntity(id);
        if (e != null) e.remove();
    }

    /** Removes drops, primed TNT, projectiles and falling blocks left in the arena. */
    private int sweepEntities() {
        if (world == null || arena == null) return 0;
        int removed = 0;
        int pad = 32;
        for (Entity e : world.getEntities()) {
            Location l = e.getLocation();
            if (l.getBlockX() < arena.minX() - pad || l.getBlockX() > arena.maxX() + pad
                    || l.getBlockZ() < arena.minZ() - pad || l.getBlockZ() > arena.maxZ() + pad) continue;
            boolean ours = e.getPersistentDataContainer().has(sessionKey, PersistentDataType.STRING);
            if (ours || e instanceof Item || e instanceof ExperienceOrb || e instanceof TNTPrimed || e instanceof FallingBlock
                    || e instanceof AbstractArrow || e instanceof Projectile) {
                e.remove();
                removed++;
            }
        }
        return removed;
    }

    private void reset() {
        participants.clear();
        eliminated.clear();
        deathLocations.clear();
        chambers.clear();
        buttons.clear();
        protectedBlocks.clear();
        spawnSpots.clear();
        journal.clear();
        world = null;
        arena = null;
        sessionId = null;
    }

    /** Removes chamber displays left behind by an older session (e.g. after a crash). */
    public boolean isStaleDisplay(Entity e) {
        String id = e.getPersistentDataContainer().get(sessionKey, PersistentDataType.STRING);
        return id != null && (sessionId == null || !id.equals(sessionId));
    }

    // ------------------------------------------------------------------ status

    public void status(CommandSender sender) {
        if (state == State.IDLE) {
            sender.sendMessage(msg("No stasis game running." + (pending.isEmpty() ? "" : " " + pending.size()
                    + " offline player(s) waiting to be restored."), NamedTextColor.GRAY));
            return;
        }
        if (state != State.ACTIVE) {
            sender.sendMessage(msg("Stasis game is " + state.name().toLowerCase() + "...", NamedTextColor.YELLOW));
            return;
        }
        long used = chambers.stream().filter(c -> c.used).count();
        sender.sendMessage(msg("Stasis game in " + world.getName() + " centered on " + arena.centerX() + ", " + arena.centerZ()
                + " (" + settings.borderSize() + "x" + settings.borderSize() + ")", NamedTextColor.LIGHT_PURPLE));
        sender.sendMessage(msg("Players: " + aliveCount() + " alive / " + participants.size() + " total. Chambers used: "
                + used + "/" + chambers.size() + ". Blocks tracked for rollback: " + journal.size() + ".", NamedTextColor.GRAY));
    }

    public List<String> participantNames() {
        List<String> names = new ArrayList<>();
        for (PlayerSnapshot s : participants.values()) names.add(s.name);
        return names;
    }

    public UUID participantByName(String name) {
        for (Map.Entry<UUID, PlayerSnapshot> e : participants.entrySet())
            if (e.getValue().name.equalsIgnoreCase(name)) return e.getKey();
        return null;
    }

    // ------------------------------------------------------------------ persistence & crash recovery

    /** Writes the session to disk so a crash cannot lose players' real inventories. */
    void saveSession() {
        YamlConfiguration yaml = new YamlConfiguration();
        boolean activeNow = state == State.ACTIVE;
        yaml.set("active", activeNow);
        if (activeNow) {
            yaml.set("id", sessionId);
            yaml.set("world", world.getName());
            yaml.set("border.center-x", oldBorderX);
            yaml.set("border.center-z", oldBorderZ);
            yaml.set("border.size", oldBorderSize);
            for (Map.Entry<UUID, PlayerSnapshot> e : participants.entrySet())
                e.getValue().save(yaml.createSection("participants." + e.getKey()));
            List<String> blocks = new ArrayList<>(journal.size());
            for (Map.Entry<Pos, BlockState> e : journal.entries())
                blocks.add(e.getKey().encode() + "|" + e.getValue().getBlockData().getAsString());
            yaml.set("blocks", blocks);
        }
        for (Map.Entry<UUID, PlayerSnapshot> e : pending.entrySet())
            e.getValue().save(yaml.createSection("pending." + e.getKey()));
        String text = yaml.saveToString();
        boolean empty = !activeNow && pending.isEmpty();
        long sequence = saveSequence.incrementAndGet();
        Runnable write = () -> writeSessionFile(sequence, empty ? null : text);
        if (plugin.isEnabled() && state == State.ACTIVE) Bukkit.getScheduler().runTaskAsynchronously(plugin, write);
        else write.run();
    }

    private synchronized void writeSessionFile(long sequence, String text) {
        if (sequence < lastWrittenSequence) return; // an older autosave finished late; never overwrite newer data
        lastWrittenSequence = sequence;
        try {
            if (text == null) {
                Files.deleteIfExists(sessionFile);
                return;
            }
            Files.createDirectories(sessionFile.getParent());
            Path tmp = sessionFile.resolveSibling("session.yml.tmp");
            Files.writeString(tmp, text, StandardCharsets.UTF_8);
            Files.move(tmp, sessionFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException ex) {
            log.severe("Could not save stasis session: " + ex);
        }
    }

    /** On startup: finish any game interrupted by a crash and load players still waiting to be restored. */
    void recover() {
        if (!Files.exists(sessionFile)) return;
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(sessionFile.toFile());
        ConfigurationSection pend = yaml.getConfigurationSection("pending");
        if (pend != null) {
            for (String key : pend.getKeys(false)) {
                try {
                    pending.put(UUID.fromString(key), PlayerSnapshot.load(pend.getConfigurationSection(key)));
                } catch (IllegalArgumentException ignored) {
                    log.warning("Bad pending player id in session.yml: " + key);
                }
            }
        }
        if (yaml.getBoolean("active")) {
            World w = Bukkit.getWorld(yaml.getString("world", ""));
            if (w == null) {
                log.severe("Interrupted stasis game was in world '" + yaml.getString("world") + "', which is not loaded. "
                        + "Blocks and border were NOT restored; session.yml kept for manual recovery.");
                return;
            }
            int restored = 0;
            for (String line : yaml.getStringList("blocks")) {
                int bar = line.indexOf('|');
                if (bar < 0) continue;
                try {
                    Pos p = Pos.decode(line.substring(0, bar));
                    w.getBlockAt(p.x(), p.y(), p.z()).setBlockData(Bukkit.createBlockData(line.substring(bar + 1)), false);
                    restored++;
                } catch (IllegalArgumentException ex) {
                    log.warning("Skipped bad block line in session.yml: " + line);
                }
            }
            WorldBorder border = w.getWorldBorder();
            border.setCenter(yaml.getDouble("border.center-x"), yaml.getDouble("border.center-z"));
            border.setSize(yaml.getDouble("border.size", 59999968));
            ConfigurationSection parts = yaml.getConfigurationSection("participants");
            if (parts != null) {
                for (String key : parts.getKeys(false)) {
                    try {
                        pending.put(UUID.fromString(key), PlayerSnapshot.load(parts.getConfigurationSection(key)));
                    } catch (IllegalArgumentException ignored) {
                        log.warning("Bad participant id in session.yml: " + key);
                    }
                }
            }
            for (Entity e : w.getEntities()) if (isStaleDisplay(e)) e.remove();
            log.warning("Recovered an interrupted stasis game: restored " + restored + " blocks and the world border; "
                    + pending.size() + " player(s) will be restored when they join. (Chest contents changed during the game cannot be recovered after a crash.)");
            log.info("STASIS_RECOVERED blocks=" + restored + " pending=" + pending.size());
        }
        for (Player p : Bukkit.getOnlinePlayers()) onJoin(p);
        saveSession();
    }

    private static String rootMessage(Throwable t) {
        while (t.getCause() != null) t = t.getCause();
        return t.getMessage() == null ? t.toString() : t.getMessage();
    }

    static Component msg(String text, NamedTextColor color) {
        return Component.text("[Stasis] ", NamedTextColor.DARK_PURPLE).append(Component.text(text, color));
    }
}
