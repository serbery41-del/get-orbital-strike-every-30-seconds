package dev.arena.homebase.modules;

import dev.arena.homebase.core.*;
import io.papermc.paper.event.player.AsyncChatEvent;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

/** Staff features added in 1.1 (the former "Coming soon" entries). */
public final class StaffExtras {
    private StaffExtras() {}

    /** Shared bookkeeping for the anti-cheat checks: violation levels that decay, alerts every N violations. */
    public abstract static class Check extends Mod {
        private final Map<UUID, Double> vl = new HashMap<>();
        private final Map<UUID, Long> grace = new HashMap<>();
        @Override protected void onStart() { every(20, () -> vl.replaceAll((k, v) -> Math.max(0, v - 0.5))); }
        /** Knockback, explosions, wind charges, teleports and respawns all move players legitimately: skip a moment after them. */
        protected boolean graced(Player p) {
            Long g = grace.get(p.getUniqueId());
            return g != null && g > System.currentTimeMillis();
        }
        protected void grace(Player p, long ms) { grace.merge(p.getUniqueId(), System.currentTimeMillis() + ms, Math::max); }
        protected boolean skip(Player p) {
            GameMode g = p.getGameMode();
            return g == GameMode.CREATIVE || g == GameMode.SPECTATOR || p.getAllowFlight() || p.isFlying() || dev.arena.homebase.core.Platform.gliding(p) || p.isInsideVehicle()
                || p.isRiptiding() || exempt(p) || p.hasMetadata("NPC") || hb.vex.isVexBot(p) || graced(p);
        }
        /** Adds to the violation level; tells staff each time it crosses another multiple of "alert_every". Returns the level. */
        protected double flag(Player p, double amount, String detail) {
            double before = vl.getOrDefault(p.getUniqueId(), 0.0), after = before + amount;
            vl.put(p.getUniqueId(), after);
            int every = Math.max(1, i("alert_every"));
            if ((int) (after / every) > (int) (before / every))
                Ui.staff(Component.text("[" + feature.name + "] " + p.getName() + " " + detail + " (VL " + (int) after + ")", Ui.WARN));
            return after;
        }
        @EventHandler public void velocity(PlayerVelocityEvent e) { grace(e.getPlayer(), 2500); }
        @EventHandler public void teleport(PlayerTeleportEvent e) { grace(e.getPlayer(), 1500); }
        @EventHandler public void respawn(PlayerRespawnEvent e) { grace(e.getPlayer(), 3000); }
        @EventHandler public void join(PlayerJoinEvent e) { grace(e.getPlayer(), 5000); }
        @EventHandler(ignoreCancelled = true, priority = EventPriority.MONITOR)
        public void hurt(EntityDamageEvent e) { if (e.getEntity() instanceof Player p) grace(p, 1500); }
        @EventHandler public void quit(PlayerQuitEvent e) { vl.remove(e.getPlayer().getUniqueId()); grace.remove(e.getPlayer().getUniqueId()); }
    }

    static boolean nearGround(Player p) {
        BoundingBox box = p.getBoundingBox().expand(0.4, 0.6, 0.4).shift(0, -0.6, 0);
        World w = p.getWorld();
        for (int x = (int) Math.floor(box.getMinX()); x <= (int) Math.floor(box.getMaxX()); x++)
            for (int y = (int) Math.floor(box.getMinY()); y <= (int) Math.floor(box.getMaxY()); y++)
                for (int z = (int) Math.floor(box.getMinZ()); z <= (int) Math.floor(box.getMaxZ()); z++) {
                    Block b = w.getBlockAt(x, y, z);
                    Material m = b.getType();
                    if (!m.isAir() && (m.isSolid() || b.isLiquid() || m == Material.LADDER || m == Material.VINE || m == Material.SCAFFOLDING || m == Material.COBWEB
                        || m == Material.POWDER_SNOW || m == Material.BUBBLE_COLUMN || Tag.CLIMBABLE.isTagged(m))) return true;
                }
        return false;
    }

    /** Hovering or climbing in the air without any reason (alerts staff; optional pull-back to the last ground spot). */
    public static class AntiFly extends Check {
        private final Map<UUID, Integer> air = new HashMap<>();
        private final Map<UUID, Location> ground = new HashMap<>();
        @EventHandler(ignoreCancelled = true)
        public void move(PlayerMoveEvent e) {
            Player p = e.getPlayer();
            UUID id = p.getUniqueId();
            if (skip(p) || p.hasPotionEffect(PotionEffectType.LEVITATION) || p.hasPotionEffect(PotionEffectType.SLOW_FALLING) || p.isInWater() || p.isSwimming() || nearGround(p)) {
                air.remove(id);
                if (nearGround(p) && p.isOnGround()) ground.put(id, e.getFrom().clone());
                return;
            }
            double dy = e.getTo().getY() - e.getFrom().getY();
            int n = air.merge(id, 1, Integer::sum);
            // Normal jumps rise for ~6 moves and then fall faster every tick; rising or hovering past that is not vanilla.
            if (n > i("air_ticks") && dy > -0.08) {
                flag(p, 1, "stayed in the air for " + n + " moves (dy " + String.format(Locale.ROOT, "%.2f", dy) + ")");
                if (b("setback") && ground.get(id) != null) { Location back = ground.get(id); air.remove(id); later(1, () -> { if (p.isOnline()) p.teleport(back); }); }
            }
        }
        @EventHandler public void left(PlayerQuitEvent e) { air.remove(e.getPlayer().getUniqueId()); ground.remove(e.getPlayer().getUniqueId()); }
    }

    /** Hits from further away than the player's attack reach (spears and the reach attribute are taken into account). */
    public static class AntiReach extends Check {
        @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
        public void hit(EntityDamageByEntityEvent e) {
            if (!(e.getDamager() instanceof Player p) || e.getCause() != EntityDamageEvent.DamageCause.ENTITY_ATTACK || skip(p)) return;
            if (p.getInventory().getItemInMainHand().getType().name().endsWith("_SPEAR")) return;
            AttributeInstance range = p.getAttribute(Attribute.ENTITY_INTERACTION_RANGE);
            double allowed = (range == null ? 3.0 : range.getValue()) + i("margin_tenths") / 10.0;
            Vector eye = p.getEyeLocation().toVector();
            BoundingBox box = e.getEntity().getBoundingBox();
            double dx = Math.max(box.getMinX() - eye.getX(), Math.max(0, eye.getX() - box.getMaxX()));
            double dy = Math.max(box.getMinY() - eye.getY(), Math.max(0, eye.getY() - box.getMaxY()));
            double dz = Math.max(box.getMinZ() - eye.getZ(), Math.max(0, eye.getZ() - box.getMaxZ()));
            double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (dist > allowed) {
                flag(p, 1, String.format(Locale.ROOT, "hit %s from %.2f blocks (allowed %.2f)", e.getEntity().getName(), dist, allowed));
                if (b("cancel")) e.setCancelled(true);
            }
        }
    }

    /** Moving faster than sprint-jumping allows (speed potions, ice, soul speed and dolphins grace are allowed for). */
    public static class AntiSpeed extends Check {
        private final Map<UUID, double[]> window = new HashMap<>();
        @EventHandler(ignoreCancelled = true)
        public void move(PlayerMoveEvent e) {
            Player p = e.getPlayer();
            if (skip(p) || !e.hasChangedPosition()) return;
            double dx = e.getTo().getX() - e.getFrom().getX(), dz = e.getTo().getZ() - e.getFrom().getZ();
            double[] w = window.computeIfAbsent(p.getUniqueId(), k -> new double[] { System.currentTimeMillis(), 0 });
            w[1] += Math.sqrt(dx * dx + dz * dz);
            long elapsed = System.currentTimeMillis() - (long) w[0];
            if (elapsed < 1000) return;
            double perSecond = w[1] * 1000.0 / elapsed;
            w[0] = System.currentTimeMillis(); w[1] = 0;
            double limit = i("max_blocks_per_second_tenths") / 10.0;
            var speed = p.getPotionEffect(PotionEffectType.SPEED);
            if (speed != null) limit *= 1 + 0.2 * (speed.getAmplifier() + 1);
            if (p.hasPotionEffect(PotionEffectType.DOLPHINS_GRACE)) limit *= 3;
            Material under = p.getLocation().subtract(0, 0.6, 0).getBlock().getType();
            if (under.name().contains("ICE")) limit *= 2.6;
            if (under == Material.SOUL_SAND || under == Material.SOUL_SOIL) limit *= 2;
            AttributeInstance ms = p.getAttribute(Attribute.MOVEMENT_SPEED);
            if (ms != null) limit *= Math.max(1, ms.getValue() / 0.1);
            if (perSecond > limit) flag(p, 1 + (perSecond - limit) / 4, String.format(Locale.ROOT, "moved %.1f blocks/s (limit %.1f)", perSecond, limit));
        }
        @EventHandler public void left(PlayerQuitEvent e) { window.remove(e.getPlayer().getUniqueId()); }
    }

    /** Clicks per second above a limit (counted from arm swings). */
    public static class AntiAutoclick extends Check {
        private final Map<UUID, ArrayDeque<Long>> clicks = new HashMap<>();
        @EventHandler(ignoreCancelled = true)
        public void swing(PlayerAnimationEvent e) {
            if (e.getAnimationType() != PlayerAnimationType.ARM_SWING || exempt(e.getPlayer())) return;
            ArrayDeque<Long> q = clicks.computeIfAbsent(e.getPlayer().getUniqueId(), k -> new ArrayDeque<>());
            long now = System.currentTimeMillis();
            q.addLast(now);
            while (!q.isEmpty() && now - q.peekFirst() > 1000) q.removeFirst();
            if (q.size() > i("max_cps")) {
                flag(e.getPlayer(), 0.5, "clicked " + q.size() + " times in one second");
                if (b("cancel")) e.setCancelled(true);
            }
        }
        @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
        public void hit(EntityDamageByEntityEvent e) {
            if (b("cancel") && e.getDamager() instanceof Player p) { ArrayDeque<Long> q = clicks.get(p.getUniqueId()); if (q != null && q.size() > i("max_cps")) e.setCancelled(true); }
        }
        @EventHandler public void left(PlayerQuitEvent e) { clicks.remove(e.getPlayer().getUniqueId()); }
    }

    /** Server events: staff set a spot and open an event; players /event join to go there and /event leave to go back. */
    public static class Events extends Mod {
        private String open;
        private final Map<UUID, Location> back = new HashMap<>();
        @Override protected void onStart() {
            sub("event", (s, a) -> {
                String what = a.length == 0 ? "status" : a[0].toLowerCase(Locale.ROOT);
                switch (what) {
                    case "set" -> { hb.store.set("events.spot", Ui.player(s).getLocation()); Ui.ok(s, "Event spot set here."); }
                    case "start" -> {
                        if (!(hb.store.get("events.spot") instanceof Location)) throw new IllegalStateException("Set a spot first: /homebase event set");
                        open = a.length > 1 ? String.join(" ", Arrays.copyOfRange(a, 1, a.length)) : "Event";
                        Bukkit.getServer().sendMessage(Component.text("★ " + open + " is starting! Type /event join", Ui.WARN));
                        Bukkit.getServer().showTitle(net.kyori.adventure.title.Title.title(Component.text(open, Ui.WARN), Component.text("/event join", Ui.GREY)));
                    }
                    case "stop" -> {
                        if (open == null) throw new IllegalStateException("No event is running.");
                        Bukkit.getServer().sendMessage(Component.text("★ " + open + " has ended. Thanks for playing!", Ui.WARN));
                        open = null;
                        if (b("return_on_stop")) for (Map.Entry<UUID, Location> e : back.entrySet()) { Player p = Bukkit.getPlayer(e.getKey()); if (p != null) p.teleportAsync(e.getValue()); }
                        back.clear();
                    }
                    default -> Ui.info(s, (open == null ? "No event running." : "Running: " + open + " · " + back.size() + " joined") + " · /homebase event set | start <name> | stop");
                }
            });
            command("event", null, (s, a) -> {
                Player p = Ui.player(s);
                String what = a.length == 0 ? "join" : a[0].toLowerCase(Locale.ROOT);
                if (what.equals("leave")) {
                    Location l = back.remove(p.getUniqueId());
                    if (l == null) throw new IllegalStateException("You're not in the event.");
                    p.teleportAsync(l);
                    return;
                }
                if (open == null) throw new IllegalStateException("No event is running right now.");
                if (hb.tags.tagged(p.getUniqueId())) throw new IllegalStateException("Not while in combat.");
                back.putIfAbsent(p.getUniqueId(), p.getLocation());
                p.teleportAsync((Location) hb.store.get("events.spot"));
                Ui.ok(p, "Welcome to " + open + "! /event leave to go back.");
            });
        }
    }

    /** King of the Hill: stand alone in the zone to capture it. Progress shows on a boss bar. */
    public static class Koth extends Mod {
        private final Map<UUID, Integer> held = new HashMap<>();
        private BossBar bar;
        private boolean running;
        private long endsAt;
        private Location centre() { return hb.store.get("koth.centre") instanceof Location l && l.getWorld() != null ? l : null; }
        private boolean inside(Player p, Location c) {
            Location l = p.getLocation();
            int r = i("radius");
            return l.getWorld().equals(c.getWorld()) && Math.abs(l.getX() - c.getX()) <= r && Math.abs(l.getZ() - c.getZ()) <= r && Math.abs(l.getY() - c.getY()) <= 6;
        }
        @Override protected void onStart() {
            bar = BossBar.bossBar(Component.text("King of the Hill"), 0, BossBar.Color.YELLOW, BossBar.Overlay.PROGRESS);
            sub("koth", (s, a) -> {
                String what = a.length == 0 ? "status" : a[0].toLowerCase(Locale.ROOT);
                switch (what) {
                    case "set" -> { hb.store.set("koth.centre", Ui.player(s).getLocation()); Ui.ok(s, "KOTH hill set here (radius " + i("radius") + ")."); }
                    case "start" -> {
                        Location c = centre();
                        if (c == null) throw new IllegalStateException("Set the hill first: /homebase koth set");
                        running = true; held.clear(); endsAt = System.currentTimeMillis() + i("max_minutes") * 60_000L;
                        Bukkit.getServer().sendMessage(Component.text("👑 King of the Hill has started at " + c.getBlockX() + ", " + c.getBlockY() + ", " + c.getBlockZ() + "! Hold it for " + i("capture_seconds") + "s.", Ui.WARN));
                    }
                    case "stop" -> { finish(null); Ui.ok(s, "KOTH stopped."); }
                    default -> Ui.info(s, (running ? "KOTH running" : "KOTH idle") + " · /homebase koth set | start | stop");
                }
            });
            every(20, this::tick);
        }
        private void tick() {
            if (!running) return;
            Location c = centre();
            if (c == null || System.currentTimeMillis() > endsAt) { finish(null); return; }
            List<Player> in = new ArrayList<>();
            for (Player p : c.getWorld().getPlayers()) if (!p.isDead() && p.getGameMode() == GameMode.SURVIVAL && inside(p, c)) in.add(p);
            Player king = in.size() == 1 ? in.get(0) : null;
            if (king != null) {
                int n = held.merge(king.getUniqueId(), 1, Integer::sum);
                bar.name(Component.text("👑 " + king.getName() + " is capturing · " + n + "/" + i("capture_seconds") + "s", Ui.WARN));
                bar.progress(Math.min(1f, n / (float) i("capture_seconds")));
                if (n >= i("capture_seconds")) { finish(king); return; }
            } else bar.name(Component.text(in.isEmpty() ? "👑 The hill is free" : "👑 Contested by " + in.size() + " players", Ui.GREY));
            for (Player p : Bukkit.getOnlinePlayers()) { if (p.getWorld().equals(c.getWorld()) && p.getLocation().distanceSquared(c) < 200 * 200) p.showBossBar(bar); else p.hideBossBar(bar); }
        }
        private void finish(Player winner) {
            running = false;
            for (Player p : Bukkit.getOnlinePlayers()) p.hideBossBar(bar);
            if (winner != null) {
                Bukkit.getServer().sendMessage(Component.text("👑 " + winner.getName() + " won King of the Hill!", Ui.WARN));
                pairs("reward").forEach((k, v) -> { Material m = Material.matchMaterial(k); if (m != null && m.isItem()) winner.getInventory().addItem(new ItemStack(m, v)).values().forEach(l -> winner.getWorld().dropItem(winner.getLocation(), l)); });
            }
            held.clear();
        }
        @Override protected void onStop() { if (bar != null) for (Player p : Bukkit.getOnlinePlayers()) p.hideBossBar(bar); running = false; }
    }

    /** /report <player> <reason>: staff are told right away and can list and close reports with /homebase reports. */
    public static class Reports extends Mod {
        private final Map<UUID, Long> last = new HashMap<>();
        @Override protected void onStart() {
            command("report", null, (s, a) -> {
                Player p = Ui.player(s);
                if (a.length < 2) throw new IllegalArgumentException("/report <player> <reason>");
                long left = last.getOrDefault(p.getUniqueId(), 0L) + i("cooldown") * 1000L - System.currentTimeMillis();
                if (left > 0) throw new IllegalStateException("You can report again in " + Parse.human(left) + ".");
                OfflinePlayer t = dev.arena.homebase.core.Platform.cached(a[0]);
                if (t == null) throw new IllegalArgumentException(a[0] + " has never joined.");
                String why = String.join(" ", Arrays.copyOfRange(a, 1, a.length));
                Location l = p.getLocation();
                String entry = new SimpleDateFormat("yyyy-MM-dd HH:mm").format(new Date()) + " · " + p.getName() + " → " + t.getName() + ": " + why
                    + " @ " + l.getWorld().getName() + " " + l.getBlockX() + "," + l.getBlockY() + "," + l.getBlockZ();
                List<String> list = hb.store.getList("reports");
                list.add(entry);
                while (list.size() > 200) list.remove(0);
                hb.store.set("reports", list);
                last.put(p.getUniqueId(), System.currentTimeMillis());
                Ui.staff(Component.text("[Report] " + entry, Ui.WARN));
                Ui.ok(p, "Thanks, staff have been told.");
            });
            sub("reports", (s, a) -> {
                List<String> list = hb.store.getList("reports");
                if (a.length > 0 && a[0].equalsIgnoreCase("clear")) {
                    if (a.length > 1) { int n = Integer.parseInt(a[1]) - 1; if (n < 0 || n >= list.size()) throw new IllegalArgumentException("No report #" + a[1]); list.remove(n); }
                    else list.clear();
                    hb.store.set("reports", list);
                    Ui.ok(s, "Done. " + list.size() + " open report(s).");
                    return;
                }
                if (list.isEmpty()) { Ui.info(s, "No open reports."); return; }
                for (int n = Math.max(0, list.size() - 15); n < list.size(); n++) Ui.info(s, "#" + (n + 1) + "  " + list.get(n));
                Ui.info(s, "/homebase reports clear [#]");
            });
        }
    }

    /** Ban a connection: /hipban <player|ip> [reason], /hunipban <player|ip>. Addresses are stored only as salted hashes. */
    public static class IpBans extends Mod {
        private final Set<String> banned = ConcurrentHashMap.newKeySet();
        private String salt;
        private String hash(String ip) {
            try {
                byte[] d = MessageDigest.getInstance("SHA-256").digest((salt + ip).getBytes(StandardCharsets.UTF_8));
                return HexFormat.of().formatHex(d, 0, 12);
            } catch (Exception e) { return "x"; }
        }
        private String resolve(String target) {
            if (target.matches("[0-9a-fA-F:.]+") && (target.contains(".") || target.contains(":"))) return target;
            Player p = Bukkit.getPlayerExact(target);
            if (p == null || p.getAddress() == null) throw new IllegalArgumentException(target + " has to be online (or give the IP itself).");
            return p.getAddress().getAddress().getHostAddress();
        }
        @Override protected void onStart() {
            salt = hb.store.getString("server.salt");
            if (salt == null) { salt = UUID.randomUUID().toString(); hb.store.set("server.salt", salt); }
            banned.addAll(hb.store.keys("ipbans"));
            command("hipban", "homebase.staff", (s, a) -> {
                if (a.length < 1) throw new IllegalArgumentException("/hipban <player|ip> [reason]");
                String ip = resolve(a[0]), h = hash(ip);
                String why = a.length > 1 ? String.join(" ", Arrays.copyOfRange(a, 1, a.length)) : "No reason given";
                hb.store.set("ipbans." + h + ".reason", why);
                hb.store.set("ipbans." + h + ".by", s.getName());
                banned.add(h);
                int kicked = 0;
                for (Player p : Bukkit.getOnlinePlayers()) if (p.getAddress() != null && hash(p.getAddress().getAddress().getHostAddress()).equals(h)) { p.kick(Component.text("Your connection is banned: " + why)); kicked++; }
                Ui.ok(s, "Connection banned (" + kicked + " kicked). Undo with /hunipban " + a[0]);
            });
            command("hunipban", "homebase.staff", (s, a) -> {
                if (a.length < 1) throw new IllegalArgumentException("/hunipban <player|ip>");
                String h;
                if (a[0].matches("[0-9a-f]{24}")) h = a[0];
                else if (a[0].contains(".") || a[0].contains(":")) h = hash(a[0]);
                else {
                    OfflinePlayer t = dev.arena.homebase.core.Platform.cached(a[0]);
                    String found = null;
                    if (t != null) for (String k : hb.store.keys("alts")) if (hb.store.getList("alts." + k).contains(t.getUniqueId().toString()) && banned.contains(k)) found = k;
                    if (found == null) throw new IllegalArgumentException("Give the IP (or turn on Alt alerts so names can be matched).");
                    h = found;
                }
                hb.store.set("ipbans." + h, null);
                banned.remove(h);
                Ui.ok(s, "Connection unbanned.");
            });
        }
        @EventHandler(priority = EventPriority.HIGHEST)
        public void login(AsyncPlayerPreLoginEvent e) {
            if (salt == null || !banned.contains(hash(e.getAddress().getHostAddress()))) return;
            e.disallow(AsyncPlayerPreLoginEvent.Result.KICK_BANNED, Component.text("Your connection is banned from this server."));
        }
    }

    /** Undo what a player did, using the Grief log: /homebase undo <player> <30m|2h> [radius]. */
    public static class BlockRollback extends Mod {
        @Override protected void onStart() {
            sub("undo", (s, a) -> {
                if (a.length < 2) throw new IllegalArgumentException("/homebase undo <player> <30m|2h|1d> [radius]");
                StaffMods.GriefLog log = hb.modules.get("grief_log", StaffMods.GriefLog.class);
                if (log == null) throw new IllegalStateException("Turn on Staff › Grief log first: rollback reads from it.");
                long since = System.currentTimeMillis() - Parse.duration(a[1]);
                Integer radius = a.length > 2 ? Integer.parseInt(a[2]) : null;
                Location here = s instanceof Player p ? p.getLocation() : null;
                List<StaffMods.GriefLog.Entry> todo = new ArrayList<>();
                for (StaffMods.GriefLog.Entry e : log.entries()) {
                    if (e.time() < since) break;
                    if (!e.player().equalsIgnoreCase(a[0]) || e.action().equals("open")) continue;
                    if (radius != null && here != null && (!here.getWorld().getName().equals(e.world()) || Math.abs(e.x() - here.getBlockX()) > radius || Math.abs(e.z() - here.getBlockZ()) > radius)) continue;
                    todo.add(e);
                }
                if (todo.isEmpty()) { Ui.info(s, "Nothing to undo for " + a[0] + " in that time (only what's still in the Grief log memory)."); return; }
                Ui.info(s, "Undoing " + todo.size() + " change(s) by " + a[0] + "...");
                Iterator<StaffMods.GriefLog.Entry> it = todo.iterator();
                int[] done = { 0 };
                Bukkit.getScheduler().runTaskTimer(hb, task -> {
                    long start = System.nanoTime();
                    while (it.hasNext() && System.nanoTime() - start < i("ms_per_tick") * 1_000_000L) {
                        StaffMods.GriefLog.Entry e = it.next();
                        World w = Bukkit.getWorld(e.world());
                        if (w == null) continue;
                        Block b = w.getBlockAt(e.x(), e.y(), e.z());
                        if (e.action().equals("place")) { if (b.getType().name().equals(e.block())) { b.setType(Material.AIR, false); done[0]++; } }
                        else {
                            try { BlockData d = Bukkit.createBlockData(e.data()); b.setBlockData(d, false); done[0]++; }
                            catch (IllegalArgumentException ex) { Material m = Material.matchMaterial(e.block()); if (m != null) { b.setType(m, false); done[0]++; } }
                        }
                    }
                    if (!it.hasNext()) { task.cancel(); Ui.ok(s, "Rollback done: " + done[0] + " block(s) restored. Container contents aren't logged, so chests come back empty."); }
                }, 1L, 1L);
            });
        }
    }

    /** Sends chat, joins, leaves and deaths to a Discord channel through a webhook (one way: server → Discord). */
    public static class DiscordBridge extends Mod {
        private HttpClient http;
        private long lastSend;
        @Override protected void onStart() {
            http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
            if (b("start_stop")) send("✅ Server is online");
        }
        @Override protected void onStop() { if (b("start_stop")) send("🛑 Server stopped or the bridge was turned off"); }
        static String json(String s) {
            StringBuilder b = new StringBuilder("\"");
            for (char c : s.toCharArray()) {
                switch (c) {
                    case '"' -> b.append("\\\""); case '\\' -> b.append("\\\\"); case '\n' -> b.append("\\n"); case '\r' -> b.append("\\r"); case '\t' -> b.append("\\t");
                    default -> { if (c < 0x20) b.append(String.format("\\u%04x", (int) c)); else b.append(c); }
                }
            }
            return b.append('"').toString();
        }
        void send(String text) {
            String url = s("webhook").trim();
            if (!url.startsWith("https://")) return;
            if (System.currentTimeMillis() - lastSend < 250 && !text.startsWith("🛑")) return; // Discord rate limits webhooks; drop floods
            lastSend = System.currentTimeMillis();
            String body = "{\"username\":" + json(s("name")) + ",\"content\":" + json(text.length() > 1900 ? text.substring(0, 1900) : text) + ",\"allowed_mentions\":{\"parse\":[]}}";
            HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(8)).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8)).build();
            http.sendAsync(req, HttpResponse.BodyHandlers.discarding()).exceptionally(ex -> { hb.getLogger().warning("Discord webhook failed: " + ex.getMessage()); return null; });
        }
        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void chat(AsyncChatEvent e) { if (b("chat")) send("**" + e.getPlayer().getName() + "**: " + PlainTextComponentSerializer.plainText().serialize(e.message())); }
        @EventHandler(priority = EventPriority.MONITOR) public void join(PlayerJoinEvent e) { if (b("joins")) send("➕ " + e.getPlayer().getName() + " joined"); }
        @EventHandler(priority = EventPriority.MONITOR) public void quit(PlayerQuitEvent e) { if (b("joins")) send("➖ " + e.getPlayer().getName() + " left"); }
        @EventHandler(priority = EventPriority.MONITOR)
        public void death(PlayerDeathEvent e) { if (b("deaths") && e.deathMessage() != null) send("💀 " + PlainTextComponentSerializer.plainText().serialize(e.deathMessage())); }
    }

    /** /homebase export [days]: zips grief logs, punishments and reports into plugins/Homebase/exports. */
    public static class LogExport extends Mod {
        @Override protected void onStart() {
            sub("export", (s, a) -> {
                int days = a.length > 0 ? Integer.parseInt(a[0]) : i("days");
                Path data = hb.getDataFolder().toPath();
                Path out = data.resolve("exports/homebase-logs-" + new SimpleDateFormat("yyyy-MM-dd_HH-mm").format(new Date()) + ".zip");
                long cutoff = System.currentTimeMillis() - days * 86_400_000L;
                StringBuilder punish = new StringBuilder();
                for (String id : hb.store.keys("punish.history")) { OfflinePlayer op = Bukkit.getOfflinePlayer(UUID.fromString(id)); for (String line : hb.store.getList("punish.history." + id)) punish.append(op.getName() == null ? id : op.getName()).append(" ").append(line).append('\n'); }
                String reports = String.join("\n", hb.store.getList("reports"));
                Ui.info(s, "Exporting the last " + days + " day(s) of logs...");
                Bukkit.getScheduler().runTaskAsynchronously(hb, () -> {
                    int files = 0;
                    try {
                        Files.createDirectories(out.getParent());
                        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(out))) {
                            Path logs = data.resolve("logs");
                            if (Files.isDirectory(logs)) try (DirectoryStream<Path> ds = Files.newDirectoryStream(logs)) {
                                for (Path f : ds) if (Files.isRegularFile(f) && Files.getLastModifiedTime(f).toMillis() >= cutoff) {
                                    zip.putNextEntry(new ZipEntry("logs/" + f.getFileName())); Files.copy(f, zip); zip.closeEntry(); files++;
                                }
                            }
                            zip.putNextEntry(new ZipEntry("punishments.txt")); zip.write(punish.toString().getBytes(StandardCharsets.UTF_8)); zip.closeEntry();
                            zip.putNextEntry(new ZipEntry("reports.txt")); zip.write(reports.getBytes(StandardCharsets.UTF_8)); zip.closeEntry();
                        }
                        int n = files;
                        Bukkit.getScheduler().runTask(hb, () -> Ui.ok(s, "Exported " + n + " log file(s) + punishments + reports to " + data.relativize(out)));
                    } catch (IOException ex) {
                        Bukkit.getScheduler().runTask(hb, () -> Ui.err(s, "Export failed: " + ex.getMessage()));
                    }
                });
            });
        }
    }
}
