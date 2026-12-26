package com.apexpvp.practice;

import com.apexpvp.ApexPlayer;
import com.apexpvp.ApexPvP;
import com.apexpvp.PlayerState;
import com.apexpvp.arena.Arena;
import com.apexpvp.arena.ChunkPinner;
import com.apexpvp.config.Messages;
import com.apexpvp.kit.Kit;
import com.apexpvp.kit.KitLayoutService;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.title.Title;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Husk;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

/**
 * Solo practice against a plugin-driven bot (Minemen "Modern Practice" style: technique drills with difficulties
 * and personal bests). The bot is a Husk with AI disabled, steered by velocity every other tick — one cheap entity
 * per session. Drills classify landed hits: lunging spear hits (perfect at 2–4.5 blocks), mace smashes, smash
 * chains and the lunge-swap <b>stun slam</b> (smash right after a lunge hit). Sessions never count as matches:
 * no Elo, no stats, lethal damage just resets you to spawn ("down").
 */
public final class PracticeService implements Listener {
    private static final Title.Times TIMES = Title.Times.times(Duration.ofMillis(100), Duration.ofMillis(1800), Duration.ofMillis(400));
    private static final List<String> PRACTICE_KITS = List.of("spear-mace", "spear-clip", "mace", "spear", "sword");

    public enum Difficulty {
        EASY("Easy", 0.8, 26, 5.0), NORMAL("Normal", 1.0, 17, 6.5), HARD("Hard", 1.2, 12, 8.0);
        public final String label;
        final double speedMul;
        final int attackCooldown;
        final double damage;

        Difficulty(String label, double speedMul, int attackCooldown, double damage) {
            this.label = label;
            this.speedMul = speedMul;
            this.attackCooldown = attackCooldown;
            this.damage = damage;
        }

        public static Difficulty parse(String s, Difficulty def) {
            if (s == null) return def;
            return switch (s.trim().toLowerCase(Locale.ROOT)) {
                case "easy", "e", "0" -> EASY;
                case "hard", "h", "2" -> HARD;
                case "normal", "n", "1" -> NORMAL;
                default -> def;
            };
        }
    }

    public static List<String> kitIds() { return PRACTICE_KITS; }

    private static final class Session {
        final UUID owner;
        final PracticeDrill drill;
        final Difficulty difficulty;
        final Kit kit;
        final Arena arena;
        final World world;
        Husk bot;
        final long startedAt = System.currentTimeMillis();
        int hits, lungeHits, perfectLunges, jabs, slams, stunSlams, chain, bestChain, downs, kos;
        long lastLungeTick = -1000, lastSmashTick = -1000, stunUntilTick, nextAttackTick, respawnAtTick;
        int strafeDir = 1;
        long strafeUntilTick, anchorUntilTick, chargeUntilTick;
        final Vector anchor = new Vector();
        final Vector scratch = new Vector();
        final ThreadLocalRandom rng = ThreadLocalRandom.current();

        Session(UUID owner, PracticeDrill drill, Difficulty difficulty, Kit kit, Arena arena, World world) {
            this.owner = owner;
            this.drill = drill;
            this.difficulty = difficulty;
            this.kit = kit;
            this.arena = arena;
            this.world = world;
        }
    }

    private final ApexPvP plugin;
    private final Map<UUID, Session> sessions = new HashMap<>();
    private final Map<UUID, Session> byBot = new HashMap<>();
    private final Map<Arena, Session> byArena = new HashMap<>();
    private BukkitTask task;

    public PracticeService(ApexPvP plugin) { this.plugin = plugin; }

    public void start() {
        // Every tick: at 2-tick intervals bot reactions (stun slowdown, attacks, facing) lag up to 100 ms behind the player's inputs.
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
    }

    public boolean isPracticing(UUID u) { return sessions.containsKey(u); }

    public PracticeDrill drillOf(UUID u) {
        Session s = sessions.get(u);
        return s == null ? null : s.drill;
    }

    /** True when the block is inside this player's practice arena and the practice kit allows building there. */
    public boolean canBuild(UUID u, Block b) {
        Session s = sessions.get(u);
        return s != null && canBuildIn(s, b);
    }

    /** True when the block is inside any live practice arena (world-driven changes: fluids, pistons, ...). */
    public boolean canBuildIn(Block b) {
        Arena a = plugin.arenas().at(b.getWorld(), b.getX(), b.getY(), b.getZ());
        if (a == null) return false;
        Session s = byArena.get(a);
        return s != null && canBuildIn(s, b);
    }

    private boolean canBuildIn(Session s, Block b) {
        return s.world == b.getWorld() && s.kit.rules.build()
            && s.arena.contains(b.getX(), b.getY(), b.getZ())
            && b.getY() <= s.arena.maxY(s.kit.rules.maxBuildHeight());
    }

    // ------------------------------------------------------------------ lifecycle

    public void start(ApexPlayer ap, PracticeDrill drill, Kit kit, Difficulty difficulty) {
        Player p = ap.player();
        if (p == null) return;
        if (sessions.containsKey(ap.uuid())) { plugin.messages().send(p, "practice.already"); return; }
        if (ap.inMatch() || ap.spectating() != null || ap.state() == PlayerState.EDITING) {
            plugin.messages().send(p, "practice.busy");
            return;
        }
        Arena arena = plugin.arenas().reserve(kit, ap.preferredMap);
        if (arena == null) { plugin.messages().send(p, "practice.no-arena"); return; }
        World world = Bukkit.getWorld(arena.worldName);
        if (world == null) { plugin.arenas().release(arena); plugin.messages().send(p, "practice.no-arena"); return; }

        Session s = new Session(ap.uuid(), drill, difficulty, kit, arena, world);
        s.bot = spawnBot(s);
        byBot.put(s.bot.getUniqueId(), s);
        sessions.put(ap.uuid(), s);
        byArena.put(arena, s);
        if (plugin.cfg().pinChunks) ChunkPinner.pin(plugin, world, arena);

        ap.state(PlayerState.MATCH);
        ap.lastKit = kit.id;
        ap.sidebarDirty = true;
        plugin.queues().leave(ap, false);
        p.closeInventory();
        p.closeDialog();
        p.teleport(arena.spawn(world, 1));
        p.setGameMode(GameMode.SURVIVAL);
        p.setInvulnerable(false);
        p.setFlying(false);
        p.setAllowFlight(false);
        plugin.layouts().apply(p, ap, kit);
        plugin.lobby().refreshVisibility();

        p.showTitle(Title.title(
            plugin.messages().get("practice.title", Messages.p("drill", drill.label)),
            plugin.messages().get("practice.subtitle", Messages.p("difficulty", difficulty.label)), TIMES));
        if (ap.settings().sounds) p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.5f, 1.2f);
        plugin.messages().send(p, "practice.started", Messages.p("drill", drill.label), Messages.mini("kitname", kit.displayName),
            Messages.p("difficulty", difficulty.label));
        plugin.messages().send(p, switch (drill) {
            case LUNGE -> "practice.tip-lunge";
            case SLAM -> "practice.tip-slam";
            case SPAR -> "practice.tip-spar";
        });
        plugin.messages().send(p, "practice.stop-hint");
        actionBar(s, p);
    }

    /** Ends a session. {@code toLobby} sends the summary and returns the player to the lobby. */
    public boolean stop(ApexPlayer ap, boolean toLobby) {
        Session s = sessions.remove(ap.uuid());
        if (s == null) return false;
        byArena.remove(s.arena);
        if (s.bot != null) {
            byBot.remove(s.bot.getUniqueId());
            if (s.bot.isValid()) s.bot.remove();
        }
        for (Entity e : s.world.getNearbyEntities(s.arena.box())) if (!(e instanceof Player)) e.remove();
        if (plugin.cfg().pinChunks) ChunkPinner.unpin(plugin, s.world, s.arena);
        plugin.arenas().release(s.arena);

        Player p = ap.player();
        if (p != null) saveBests(ap, s);
        if (toLobby && p != null) {
            long secs = (System.currentTimeMillis() - s.startedAt) / 1000;
            String time = String.format(Locale.ROOT, "%d:%02d", secs / 60, secs % 60);
            plugin.messages().send(p, "practice.summary-title", Messages.p("drill", s.drill.label), Messages.p("time", time));
            plugin.messages().send(p, switch (s.drill) {
                case LUNGE -> "practice.summary-lunge";
                case SLAM -> "practice.summary-slam";
                case SPAR -> "practice.summary-spar";
            }, Messages.p("hits", s.hits), Messages.p("lunges", s.lungeHits), Messages.p("perfect", s.perfectLunges),
                Messages.p("jabs", s.jabs), Messages.p("slams", s.slams), Messages.p("stuns", s.stunSlams),
                Messages.p("chain", s.bestChain), Messages.p("kos", s.kos), Messages.p("downs", s.downs));
            var set = ap.settings();
            plugin.messages().send(p, "practice.summary-best", Messages.p("lunges", set.practiceBestLunges),
                Messages.p("slams", set.practiceBestSlams), Messages.p("sessions", set.practiceSessions));
            plugin.messages().send(p, "practice.stopped");
            plugin.lobby().send(p, ap);
        }
        return true;
    }

    private void saveBests(ApexPlayer ap, Session s) {
        var set = ap.settings();
        boolean improved = false;
        if (s.lungeHits > set.practiceBestLunges) { set.practiceBestLunges = s.lungeHits; improved = true; }
        if (s.stunSlams > set.practiceBestSlams) { set.practiceBestSlams = s.stunSlams; improved = true; }
        set.practiceSessions++;
        set.markDirty();
        plugin.profiles().saveSettings(ap);
        if (improved) {
            Player p = ap.player();
            if (p != null) plugin.messages().send(p, "practice.new-best", Messages.p("lunges", set.practiceBestLunges), Messages.p("slams", set.practiceBestSlams));
        }
    }

    public void shutdown() {
        if (task != null) task.cancel();
        for (Session s : new ArrayList<>(sessions.values())) {
            if (s.bot != null && s.bot.isValid()) s.bot.remove();
            if (plugin.cfg().pinChunks) ChunkPinner.unpin(plugin, s.world, s.arena);
            plugin.arenas().release(s.arena);
        }
        sessions.clear();
        byBot.clear();
        byArena.clear();
    }

    // ------------------------------------------------------------------ bot

    private Husk spawnBot(Session s) {
        Husk h = s.world.spawn(s.arena.spawn(s.world, 2), Husk.class);
        h.setAware(false);
        h.setPersistent(true);
        h.setRemoveWhenFarAway(false);
        h.setSilent(true);
        h.customName(Messages.mm("<red><bold>Practice Bot</bold>"));
        h.setCustomNameVisible(true);
        var max = h.getAttribute(Attribute.MAX_HEALTH);
        if (max != null) max.setBaseValue(40.0);
        h.setHealth(40.0);
        EntityEquipment eq = h.getEquipment();
        if (eq != null) {
            ItemStack[] c = s.kit.contents();
            eq.setHelmet(c[Kit.HELMET]);
            eq.setChestplate(c[Kit.CHEST]);
            eq.setLeggings(c[Kit.LEGS]);
            eq.setBoots(c[Kit.BOOTS]);
            eq.setItemInMainHand(weaponFor(s.drill, c));
            eq.setItemInOffHand(c[Kit.OFFHAND]);
            eq.setHelmetDropChance(0f);
            eq.setChestplateDropChance(0f);
            eq.setLeggingsDropChance(0f);
            eq.setBootsDropChance(0f);
            eq.setItemInMainHandDropChance(0f);
            eq.setItemInOffHandDropChance(0f);
        }
        return h;
    }

    private static ItemStack weaponFor(PracticeDrill drill, ItemStack[] c) {
        String wanted = drill == PracticeDrill.SLAM ? "_MACE" : "_SPEAR";
        for (int i = 0; i < 36; i++) if (c[i] != null && c[i].getType().name().endsWith(wanted)) return c[i];
        return c[0];
    }

    private void tick() {
        int now = Bukkit.getCurrentTick();
        for (Session s : sessions.values()) {
            Player p = Bukkit.getPlayer(s.owner);
            if (p == null || !p.isOnline()) continue;
            if (p.getWorld() != s.world) continue; // pulled into a match somehow: leave the bot parked
            if (s.bot == null || !s.bot.isValid()) {
                if (s.respawnAtTick == 0) s.respawnAtTick = now + 20;
                if (now >= s.respawnAtTick) {
                    s.bot = spawnBot(s);
                    byBot.put(s.bot.getUniqueId(), s);
                    s.respawnAtTick = 0;
                }
                continue;
            }
            driveBot(s, p, now);
            // Void rescue for the player (border walls only apply to matches).
            if (p.getLocation().getY() < s.arena.originY - 4) {
                p.teleport(s.arena.spawn(s.world, 1));
                p.setFallDistance(0f);
            }
            if (now % 10 == 0) {
                actionBar(s, p);
                ApexPlayer ap = plugin.profiles().get(s.owner);
                if (ap != null) ap.sidebarDirty = true;
            }
        }
    }

    private void driveBot(Session s, Player p, int now) {
        Husk bot = s.bot;
        var rng = s.rng;
        Location bl = bot.getLocation();
        Location pl = p.getLocation();
        double dx = pl.getX() - bl.getX(), dz = pl.getZ() - bl.getZ();
        double dist = Math.hypot(dx, dz);
        double inv = dist < 1e-4 ? 0 : 1.0 / dist;
        double ux = dx * inv, uz = dz * inv;              // toward player
        double px = -uz * s.strafeDir, pz = ux * s.strafeDir; // perpendicular (strafe)
        if (now >= s.strafeUntilTick) {
            s.strafeDir = rng.nextBoolean() ? 1 : -1;
            s.strafeUntilTick = now + 25 + rng.nextInt(45);
        }
        double mul = s.difficulty.speedMul * (now < s.stunUntilTick ? 0.35 : 1.0);
        double radial = 0, strafeSpeed = 0.16 * mul;
        switch (s.drill) {
            case SPAR -> {
                radial = dist > 3.1 ? 0.23 * mul : dist < 2.3 ? -0.10 * mul : 0.02 * mul;
                // Catch breath and mend up when the player runs away.
                if (dist > 6.0 && bot.getHealth() < 40.0) bot.setHealth(Math.min(40.0, bot.getHealth() + 0.08));
            }
            case LUNGE -> {
                boolean charging = now < s.chargeUntilTick;
                radial = charging ? 0.34 * mul : dist > 6.8 ? 0.22 * mul : dist < 4.2 ? -0.19 * mul : 0;
                strafeSpeed = charging ? 0.04 * mul : strafeSpeed;
                if (!charging && rng.nextInt(400) == 0) s.chargeUntilTick = now + 22;
            }
            case SLAM -> {
                double anchorDx = s.anchor.getX() - bl.getX(), anchorDz = s.anchor.getZ() - bl.getZ();
                if (now >= s.anchorUntilTick || anchorDx * anchorDx + anchorDz * anchorDz < 1.0) {
                    double a = rng.nextDouble() * Math.PI * 2;
                    double r = 3.2 + rng.nextDouble() * 1.8;
                    s.anchor.setX(pl.getX() + Math.cos(a) * r).setY(bl.getY()).setZ(pl.getZ() + Math.sin(a) * r);
                    s.anchorUntilTick = now + 60 + rng.nextInt(50);
                }
                double ax = s.anchor.getX() - bl.getX(), az = s.anchor.getZ() - bl.getZ();
                double ad = Math.hypot(ax, az);
                if (ad > 0.6) {
                    radial = 0; // handled below via anchor direction
                    ux = ax / ad;
                    uz = az / ad;
                    strafeSpeed = 0; // replace strafe with anchor walk
                    bot.setVelocity(s.scratch.setX(ux * 0.13 * mul).setY(bot.getVelocity().getY()).setZ(uz * 0.13 * mul));
                    face(bot, pl);
                    maybeJump(s, bot, rng, 0.004);
                    return;
                }
                radial = 0;
                strafeSpeed = 0.02 * mul;
            }
        }
        Vector v = bot.getVelocity();
        double vy = v.getY();
        if (bot.isOnGround() && rng.nextDouble() < (s.drill == PracticeDrill.LUNGE ? 0.02 : 0.008)) vy = 0.42;
        bot.setVelocity(s.scratch.setX(ux * radial + px * strafeSpeed).setY(vy).setZ(uz * radial + pz * strafeSpeed));
        face(bot, pl);
        // Keep the bot inside the arena footprint (with a small margin).
        double minX = s.arena.originX + 1, maxX = s.arena.originX + s.arena.sizeX - 1;
        double minZ = s.arena.originZ + 1, maxZ = s.arena.originZ + s.arena.sizeZ - 1;
        if (bl.getX() < minX - 2 || bl.getX() > maxX + 2 || bl.getZ() < minZ - 2 || bl.getZ() > maxZ + 2 || bl.getY() < s.arena.originY - 4) {
            bot.teleport(s.arena.spawn(s.world, 2));
            bot.setVelocity(s.scratch.setX(0).setY(0).setZ(0));
            return;
        }
        // Attacks.
        if (now >= s.nextAttackTick) {
            boolean canHit = switch (s.drill) {
                case SPAR -> dist <= 3.2;
                case LUNGE -> s.difficulty == Difficulty.HARD && now < s.chargeUntilTick && dist <= 3.0;
                case SLAM -> s.difficulty == Difficulty.HARD && dist <= 2.8;
            };
            if (canHit) {
                double dmg = s.drill == PracticeDrill.SPAR ? s.difficulty.damage : s.difficulty.damage * 0.6;
                p.damage(dmg, bot);
                int cd = s.difficulty.attackCooldown;
                s.nextAttackTick = now + (int) (cd * (0.85 + rng.nextDouble() * 0.3));
            }
        }
    }

    private void maybeJump(Session s, Husk bot, ThreadLocalRandom rng, double chance) {
        if (bot.isOnGround() && rng.nextDouble() < chance) {
            Vector v = bot.getVelocity();
            v.setY(0.42);
            bot.setVelocity(v);
        }
    }

    private static void face(Husk bot, Location target) {
        double dx = target.getX() - bot.getX(), dz = target.getZ() - bot.getZ();
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        bot.setRotation(yaw, 0f);
    }

    // ------------------------------------------------------------------ hit classification

    /** Only the session owner may hurt the bot. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void gateBot(EntityDamageByEntityEvent e) {
        Session s = byBot.get(e.getEntity().getUniqueId());
        if (s == null) return;
        Entity d = e.getDamager();
        UUID who = d instanceof Player pl ? pl.getUniqueId()
            : d instanceof Projectile pr && pr.getShooter() instanceof Player pp ? pp.getUniqueId() : null;
        if (who == null || !who.equals(s.owner)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBotHit(EntityDamageByEntityEvent e) {
        Session s = byBot.get(e.getEntity().getUniqueId());
        if (s == null || s.bot == null) return;
        Player p = Bukkit.getPlayer(s.owner);
        if (p == null) return;
        int now = Bukkit.getCurrentTick();
        s.stunUntilTick = now + 8;
        Entity d = e.getDamager();
        if (d instanceof Projectile pr && pr.getShooter() instanceof Player pp && pp.equals(p)) {
            s.hits++;
            return;
        }
        if (!(d instanceof Player) || !d.getUniqueId().equals(s.owner)) return;
        s.hits++;
        ItemStack hand = p.getInventory().getItemInMainHand();
        String type = hand.getType().name();
        Location bl = s.bot.getLocation(), pl = p.getLocation();
        double dx = bl.getX() - pl.getX(), dz = bl.getZ() - bl.getZ();
        double dist = Math.hypot(dx, dz);
        Vector v = p.getVelocity();
        double hs = Math.hypot(v.getX(), v.getZ());
        boolean toward = hs > 1e-4 && dist > 1e-4 && (v.getX() * dx + v.getZ() * dz) / (hs * dist) > 0.55;
        boolean spear = type.endsWith("_SPEAR");
        boolean lunge = spear && hs > 0.32 && toward;
        if (lunge) {
            s.lungeHits++;
            s.lastLungeTick = now;
            if (dist >= 2.0 && dist <= 4.5 && Math.abs(pl.getY() - bl.getY()) < 2.5) {
                s.perfectLunges++;
                p.playSound(pl, Sound.ENTITY_PLAYER_ATTACK_CRIT, 0.7f, 1.4f);
            }
        } else if (spear) {
            s.jabs++;
        }
        if (type.equals("MACE")) {
            boolean falling = p.getFallDistance() >= 1.2 || (v.getY() < -0.35 && p.getFallDistance() > 0.6);
            if (falling) {
                s.slams++;
                s.chain = now - s.lastSmashTick <= 50 ? s.chain + 1 : 1;
                s.lastSmashTick = now;
                if (s.chain > s.bestChain) s.bestChain = s.chain;
                if (now - s.lastLungeTick <= 30) {
                    s.stunSlams++;
                    // Freeze the bot this tick instead of letting it glide on until the next AI pass.
                    var bv = s.bot.getVelocity();
                    s.bot.setVelocity(bv.setX(0).setZ(0));
                    s.bot.getWorld().spawnParticle(Particle.CRIT, s.bot.getLocation().add(0, 1, 0), 14, 0.4, 0.5, 0.4, 0.08);
                    plugin.messages().send(p, "practice.stun");
                    p.playSound(pl, Sound.ENTITY_PLAYER_ATTACK_CRIT, 0.8f, 0.8f);
                } else if (s.chain >= 3) {
                    plugin.messages().send(p, "practice.chain", Messages.p("count", s.chain));
                }
                actionBar(s, p); // counters update on the slam tick, not up to 10 ticks later
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onBotDeath(EntityDeathEvent e) {
        Session s = byBot.remove(e.getEntity().getUniqueId());
        if (s == null) return;
        e.getDrops().clear();
        e.setDroppedExp(0);
        s.kos++;
        s.chain = 0;
        s.respawnAtTick = Bukkit.getCurrentTick() + 20;
        Player p = Bukkit.getPlayer(s.owner);
        if (p != null) {
            plugin.messages().send(p, "practice.ko", Messages.p("count", s.kos));
            p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.5f, 1.4f);
        }
    }

    /** Practice safety: no fall damage, void rescue, and lethal hits become a "down" instead of a death screen. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlayerDamage(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        Session s = sessions.get(p.getUniqueId());
        if (s == null) return;
        EntityDamageEvent.DamageCause cause = e.getCause();
        if (cause == EntityDamageEvent.DamageCause.FALL) {
            e.setCancelled(true);
            return;
        }
        if (cause == EntityDamageEvent.DamageCause.VOID) {
            e.setCancelled(true);
            p.teleport(s.arena.spawn(s.world, 1));
            p.setFallDistance(0f);
            return;
        }
        if (cause == EntityDamageEvent.DamageCause.KILL) return;
        double total = p.getHealth() + p.getAbsorptionAmount();
        if (e.getFinalDamage() < total) return;
        boolean totem = p.getInventory().getItemInMainHand().getType() == Material.TOTEM_OF_UNDYING
            || p.getInventory().getItemInOffHand().getType() == Material.TOTEM_OF_UNDYING;
        if (totem) return; // vanilla resurrect still pops in practice
        e.setCancelled(true);
        s.downs++;
        s.chain = 0;
        KitLayoutService.resetVitals(p);
        for (PotionEffect fx : p.getActivePotionEffects()) p.removePotionEffect(fx.getType());
        p.teleport(s.arena.spawn(s.world, 1));
        plugin.messages().send(p, "practice.down", Messages.p("downs", s.downs));
        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent e) {
        ApexPlayer ap = plugin.profiles().get(e.getPlayer().getUniqueId());
        if (ap != null) stop(ap, false);
    }

    // ------------------------------------------------------------------ display

    private void actionBar(Session s, Player p) {
        double botHp = s.bot != null && s.bot.isValid() ? s.bot.getHealth() / 2.0 : 0;
        String bot = String.format(Locale.ROOT, "%.1f", botHp);
        String line = switch (s.drill) {
            case LUNGE -> "<aqua><bold>Lunge drill</bold> <gray>· Lunges <white>" + s.lungeHits + "</white> · Perfect <green>" + s.perfectLunges
                + "</green> · Jabs <white>" + s.jabs + "</white> <gray>· Bot <red>❤ " + bot;
            case SLAM -> "<gold><bold>Stun-slam drill</bold> <gray>· Slams <white>" + s.slams + "</white> · Stuns <green>" + s.stunSlams
                + "</green> · Chain <white>" + liveChain(s) + "</white> <gray>· Bot <red>❤ " + bot;
            case SPAR -> "<red><bold>Free spar</bold> <gray>· Hits <white>" + s.hits + "</white> · KOs <white>" + s.kos
                + "</white> · Downs <red>" + s.downs + "</red> <gray>· Bot <red>❤ " + bot;
        };
        p.sendActionBar(Messages.mm(line));
    }

    private int liveChain(Session s) {
        return Bukkit.getCurrentTick() - s.lastSmashTick <= 50 ? s.chain : 0;
    }

    /** Sidebar lines for DisplayService while a session is active; empty when not practicing. */
    public List<String> sidebarLines(ApexPlayer ap) {
        Session s = sessions.get(ap.uuid());
        if (s == null) return List.of();
        long secs = (System.currentTimeMillis() - s.startedAt) / 1000;
        String bot = s.bot != null && s.bot.isValid() ? String.format(Locale.ROOT, "%.1f", s.bot.getHealth() / 2.0) : "-";
        List<String> lines = new ArrayList<>();
        lines.add("<gray>Drill: <white>" + s.drill.label + " <dark_gray>(" + s.difficulty.label + ")");
        lines.add("<gray>Time: <white>" + String.format(Locale.ROOT, "%d:%02d", secs / 60, secs % 60));
        lines.add("<gray>Bot HP: <red>❤ <white>" + bot);
        switch (s.drill) {
            case LUNGE -> {
                lines.add("<gray>Lunges: <aqua>" + s.lungeHits + " <dark_gray>(perfect " + s.perfectLunges + ")");
                lines.add("<gray>Jabs: <white>" + s.jabs);
            }
            case SLAM -> {
                lines.add("<gray>Stun slams: <gold>" + s.stunSlams);
                lines.add("<gray>Slams: <white>" + s.slams + " <dark_gray>(chain " + liveChain(s) + ", best " + s.bestChain + ")");
            }
            case SPAR -> {
                lines.add("<gray>Hits: <white>" + s.hits + " <dark_gray>(KOs " + s.kos + ")");
                lines.add("<gray>Downs: <red>" + s.downs);
            }
        }
        lines.add("<dark_gray>/practice stop to finish");
        return lines;
    }
}
