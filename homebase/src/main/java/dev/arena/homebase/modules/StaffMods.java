package dev.arena.homebase.modules;

import dev.arena.homebase.core.*;
import io.papermc.paper.event.player.AsyncChatEvent;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.regex.Pattern;
import java.util.zip.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextReplacementConfig;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.*;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.ItemStack;

/** Staff features. Punishments live in data.yml under punish.* */
public final class StaffMods {
    private StaffMods() {}

    static OfflinePlayer target(String name) {
        OfflinePlayer t = dev.arena.homebase.core.Platform.cached(name);
        if (t == null) throw new IllegalArgumentException(name + " has never joined.");
        return t;
    }
    static String reason(String[] a, int from) { return a.length > from ? String.join(" ", Arrays.copyOfRange(a, from, a.length)) : "No reason given"; }
    static String by(CommandSender s) { return s instanceof Player p ? p.getName() : "Console"; }
    static void history(Mod m, dev.arena.homebase.HomebasePlugin hb, UUID id, String entry) {
        List<String> h = hb.store.getList("punish.history." + id);
        h.add(new SimpleDateFormat("yyyy-MM-dd HH:mm").format(new Date()) + " " + entry);
        hb.store.set("punish.history." + id, h);
    }

    public static class Bans extends Mod {
        @Override protected void onStart() {
            command("hban", "homebase.staff", (s, a) -> {
                if (a.length < 2) throw new IllegalArgumentException("/hban <player> <30m|2h|7d|perm> [reason]");
                OfflinePlayer t = target(a[0]);
                long ms = Parse.duration(a[1]);
                String why = reason(a, 2);
                ban(hb, t, ms, why, by(s));
                Ui.ok(s, "Banned " + t.getName() + " (" + Parse.human(ms) + "): " + why);
            });
            command("hunban", "homebase.staff", (s, a) -> {
                if (a.length < 1) throw new IllegalArgumentException("/hunban <player>");
                OfflinePlayer t = target(a[0]);
                hb.store.set("punish.bans." + t.getUniqueId(), null);
                history(this, hb, t.getUniqueId(), "UNBAN by " + by(s));
                Ui.ok(s, "Unbanned " + t.getName());
            });
        }
        public static void ban(dev.arena.homebase.HomebasePlugin hb, OfflinePlayer t, long ms, String why, String by) {
            String path = "punish.bans." + t.getUniqueId();
            hb.store.set(path + ".until", ms < 0 ? -1L : System.currentTimeMillis() + ms);
            hb.store.set(path + ".reason", why);
            hb.store.set(path + ".by", by);
            history(null, hb, t.getUniqueId(), "BAN " + Parse.human(ms) + " by " + by + ": " + why);
            Player online = t.getPlayer();
            if (online != null) online.kick(Component.text("You are banned (" + Parse.human(ms) + "): " + why));
        }
        @EventHandler(priority = EventPriority.HIGHEST)
        public void login(AsyncPlayerPreLoginEvent e) {
            String path = "punish.bans." + e.getUniqueId();
            long until = hb.store.getLong(path + ".until", 0);
            if (until == 0) return;
            if (until > 0 && until < System.currentTimeMillis()) return;
            e.disallow(AsyncPlayerPreLoginEvent.Result.KICK_BANNED, Component.text("You are banned" + (until < 0 ? "." : " for " + Parse.human(until - System.currentTimeMillis()) + ".")
                + "\n" + hb.store.getString(path + ".reason")));
        }
    }

    public static class Mutes extends Mod {
        @Override protected void onStart() {
            command("hmute", "homebase.staff", (s, a) -> {
                if (a.length < 2) throw new IllegalArgumentException("/hmute <player> <30m|2h|perm> [reason]");
                OfflinePlayer t = target(a[0]);
                long ms = Parse.duration(a[1]);
                hb.store.set("punish.mutes." + t.getUniqueId(), ms < 0 ? -1L : System.currentTimeMillis() + ms);
                history(this, hb, t.getUniqueId(), "MUTE " + Parse.human(ms) + " by " + by(s) + ": " + reason(a, 2));
                if (t.getPlayer() != null) Ui.err(t.getPlayer(), "You have been muted (" + Parse.human(ms) + ").");
                Ui.ok(s, "Muted " + t.getName());
            });
            command("hunmute", "homebase.staff", (s, a) -> {
                if (a.length < 1) throw new IllegalArgumentException("/hunmute <player>");
                OfflinePlayer t = target(a[0]);
                hb.store.set("punish.mutes." + t.getUniqueId(), null);
                Ui.ok(s, "Unmuted " + t.getName());
            });
        }
        @EventHandler(priority = EventPriority.LOWEST)
        public void chat(AsyncChatEvent e) {
            long until = hb.store.getLong("punish.mutes." + e.getPlayer().getUniqueId(), 0);
            if (until == 0 || (until > 0 && until < System.currentTimeMillis())) return;
            e.setCancelled(true);
            e.getPlayer().sendMessage(Component.text("You are muted" + (until < 0 ? "." : " for " + Parse.human(until - System.currentTimeMillis()) + "."), Ui.BAD));
        }
    }

    public static class Kicks extends Mod {
        @Override protected void onStart() {
            command("hkick", "homebase.staff", (s, a) -> {
                if (a.length < 1) throw new IllegalArgumentException("/hkick <player> [reason]");
                Player t = Ui.online(a[0]);
                String why = reason(a, 1);
                history(this, hb, t.getUniqueId(), "KICK by " + by(s) + ": " + why);
                t.kick(Component.text("Kicked: " + why));
                Ui.ok(s, "Kicked " + t.getName());
            });
        }
    }

    public static class Warnings extends Mod {
        @Override protected void onStart() {
            command("hwarn", "homebase.staff", (s, a) -> {
                if (a.length < 1) throw new IllegalArgumentException("/hwarn <player> [reason]");
                OfflinePlayer t = target(a[0]);
                String why = reason(a, 1);
                int n = hb.store.getInt("punish.warns." + t.getUniqueId(), 0) + 1;
                hb.store.set("punish.warns." + t.getUniqueId(), n);
                history(this, hb, t.getUniqueId(), "WARN #" + n + " by " + by(s) + ": " + why);
                if (t.getPlayer() != null) t.getPlayer().sendMessage(Component.text("Warning #" + n + ": " + why, Ui.WARN));
                Ui.ok(s, "Warned " + t.getName() + " (#" + n + ")");
                if (i("auto_ban_at") > 0 && n >= i("auto_ban_at")) {
                    StaffMods.Bans.ban(hb, t, Parse.duration(s("auto_ban_for")), "Too many warnings", "Auto");
                    hb.store.set("punish.warns." + t.getUniqueId(), 0);
                }
            });
        }
    }

    public static class History extends Mod {
        @Override protected void onStart() {
            command("history", "homebase.staff", (s, a) -> {
                if (a.length < 1) throw new IllegalArgumentException("/history <player>");
                OfflinePlayer t = target(a[0]);
                List<String> h = hb.store.getList("punish.history." + t.getUniqueId());
                Ui.info(s, t.getName() + ": " + h.size() + " entries");
                for (String line : h.subList(Math.max(0, h.size() - 15), h.size())) Ui.info(s, "  " + line);
            });
        }
    }

    public static class Vanish extends Mod {
        private final Set<UUID> hidden = new HashSet<>();
        public boolean vanished(Player p) { return hidden.contains(p.getUniqueId()); }
        public void set(Player p, boolean on) {
            if (on) hidden.add(p.getUniqueId()); else hidden.remove(p.getUniqueId());
            for (Player o : Bukkit.getOnlinePlayers()) {
                if (o.equals(p)) continue;
                if (on && !o.hasPermission("homebase.staff")) o.hidePlayer(hb, p); else o.showPlayer(hb, p);
            }
        }
        @Override protected void onStart() {
            command("vanish", "homebase.staff", (s, a) -> { Player p = Ui.player(s); set(p, !vanished(p)); Ui.ok(p, vanished(p) ? "You are vanished." : "You are visible."); });
        }
        @Override protected void onStop() { for (UUID id : new HashSet<>(hidden)) { Player p = Bukkit.getPlayer(id); if (p != null) set(p, false); } hidden.clear(); }
        @EventHandler
        public void join(PlayerJoinEvent e) {
            if (e.getPlayer().hasPermission("homebase.staff")) return;
            for (UUID id : hidden) { Player p = Bukkit.getPlayer(id); if (p != null) e.getPlayer().hidePlayer(hb, p); }
        }
        @EventHandler public void quit(PlayerQuitEvent e) { hidden.remove(e.getPlayer().getUniqueId()); }
    }

    public static class StaffMode extends Mod {
        private record Saved(ItemStack[] inv, ItemStack[] armour, GameMode mode, Location loc) {}
        private final Map<UUID, Saved> saved = new HashMap<>();
        @Override protected void onStart() {
            command("staffmode", "homebase.staff", (s, a) -> {
                Player p = Ui.player(s);
                if (saved.containsKey(p.getUniqueId())) { restore(p); Ui.ok(p, "Staff mode off; inventory restored."); return; }
                saved.put(p.getUniqueId(), new Saved(p.getInventory().getContents(), p.getInventory().getArmorContents(), p.getGameMode(), p.getLocation()));
                p.getInventory().clear();
                p.setGameMode(GameMode.CREATIVE);
                Vanish v = hb.modules.get("vanish", Vanish.class);
                if (v != null) v.set(p, true);
                Ui.ok(p, "Staff mode on: inventory stored, creative" + (v != null ? ", vanished" : "") + ". /staffmode again to leave.");
            });
        }
        private void restore(Player p) {
            Saved sv = saved.remove(p.getUniqueId());
            if (sv == null) return;
            p.getInventory().setContents(sv.inv());
            p.getInventory().setArmorContents(sv.armour());
            p.setGameMode(sv.mode());
            p.teleportAsync(sv.loc());
            Vanish v = hb.modules.get("vanish", Vanish.class);
            if (v != null) v.set(p, false);
        }
        @EventHandler public void quit(PlayerQuitEvent e) { restore(e.getPlayer()); }
        @Override protected void onStop() { for (UUID id : new HashSet<>(saved.keySet())) { Player p = Bukkit.getPlayer(id); if (p != null) restore(p); } }
    }

    public static class Freeze extends Mod {
        private final Set<UUID> frozen = new HashSet<>();
        @Override protected void onStart() {
            command("freeze", "homebase.staff", (s, a) -> {
                if (a.length < 1) throw new IllegalArgumentException("/freeze <player>");
                Player t = Ui.online(a[0]);
                if (!frozen.remove(t.getUniqueId())) { frozen.add(t.getUniqueId()); t.sendMessage(Component.text("You have been frozen by staff. Don't log out.", Ui.BAD)); Ui.ok(s, "Froze " + t.getName()); }
                else { t.sendMessage(Component.text("You can move again.", Ui.ON)); Ui.ok(s, "Unfroze " + t.getName()); }
            });
        }
        @EventHandler(ignoreCancelled = true)
        public void move(PlayerMoveEvent e) {
            if (!frozen.contains(e.getPlayer().getUniqueId()) || e.getTo() == null) return;
            if (e.getFrom().getX() != e.getTo().getX() || e.getFrom().getZ() != e.getTo().getZ() || e.getTo().getY() > e.getFrom().getY()) {
                Location back = e.getFrom().clone();
                back.setYaw(e.getTo().getYaw()); back.setPitch(e.getTo().getPitch());
                e.setTo(back);
            }
        }
        @EventHandler public void quit(PlayerQuitEvent e) { if (frozen.remove(e.getPlayer().getUniqueId())) Ui.staff(Component.text(e.getPlayer().getName() + " logged out while frozen.", Ui.BAD)); }
    }

    public static class Invsee extends Mod {
        @Override protected void onStart() { command("invsee", "homebase.staff", (s, a) -> { if (a.length < 1) throw new IllegalArgumentException("/invsee <player>"); Ui.player(s).openInventory(Ui.online(a[0]).getInventory()); }); }
    }

    public static class Endersee extends Mod {
        @Override protected void onStart() { command("endersee", "homebase.staff", (s, a) -> { if (a.length < 1) throw new IllegalArgumentException("/endersee <player>"); Ui.player(s).openInventory(Ui.online(a[0]).getEnderChest()); }); }
    }

    /** Block break/place/container-open log: in-memory ring for lookups + daily CSV files written off the main thread. */
    public static class GriefLog extends Mod {
        /** One logged action; data is the full block state (so a rollback can put stairs, chests etc. back exactly). */
        public record Entry(long time, String player, String action, String world, int x, int y, int z, String block, String data) {}
        /** Newest first. */
        public List<Entry> entries() { List<Entry> l = new ArrayList<>(ring); Collections.reverse(l); return l; }
        private final ArrayDeque<Entry> ring = new ArrayDeque<>();
        private final ConcurrentLinkedQueue<String> pending = new ConcurrentLinkedQueue<>();
        private void log(Player p, String action, Block b) {
            Entry e = new Entry(System.currentTimeMillis(), p.getName(), action, b.getWorld().getName(), b.getX(), b.getY(), b.getZ(), b.getType().name(), b.getBlockData().getAsString());
            ring.addLast(e);
            while (ring.size() > i("memory")) ring.removeFirst();
            pending.add(e.time + "," + e.player + "," + e.action + "," + e.world + "," + e.x + "," + e.y + "," + e.z + "," + e.block);
        }
        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true) public void brk(BlockBreakEvent e) { log(e.getPlayer(), "break", e.getBlock()); }
        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true) public void place(BlockPlaceEvent e) { log(e.getPlayer(), "place", e.getBlock()); }
        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void open(InventoryOpenEvent e) {
            if (e.getPlayer() instanceof Player p && e.getInventory().getLocation() != null) log(p, "open", e.getInventory().getLocation().getBlock());
        }
        @Override protected void onStart() {
            every(100, this::flush);
            sub("grief", (s, a) -> {
                Player p = Ui.player(s);
                int r = a.length > 0 ? Integer.parseInt(a[0]) : i("radius");
                Location l = p.getLocation();
                List<Entry> hits = new ArrayList<>();
                Iterator<Entry> it = ring.descendingIterator();
                while (it.hasNext() && hits.size() < 15) {
                    Entry e = it.next();
                    if (e.world.equals(l.getWorld().getName()) && Math.abs(e.x - l.getBlockX()) <= r && Math.abs(e.y - l.getBlockY()) <= r && Math.abs(e.z - l.getBlockZ()) <= r) hits.add(e);
                }
                Ui.info(p, "Last " + hits.size() + " actions within " + r + " blocks:");
                for (Entry e : hits) Ui.info(p, "  " + Parse.human(System.currentTimeMillis() - e.time) + " ago · " + e.player + " " + e.action + " " + e.block + " @ " + e.x + "," + e.y + "," + e.z);
            });
        }
        @Override protected void onStop() { flush(); }
        private void flush() {
            if (pending.isEmpty()) return;
            List<String> lines = new ArrayList<>();
            String l;
            while ((l = pending.poll()) != null) lines.add(l);
            Path file = hb.getDataFolder().toPath().resolve("logs/grief-" + new SimpleDateFormat("yyyy-MM-dd").format(new Date()) + ".csv");
            Runnable write = () -> {
                try {
                    Files.createDirectories(file.getParent());
                    Files.write(file, lines, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
                } catch (IOException ex) { hb.getLogger().warning("Grief log write failed: " + ex); }
            };
            if (hb.isEnabled()) Bukkit.getScheduler().runTaskAsynchronously(hb, write); else write.run();
        }
    }

    public static class XrayAlerts extends Mod {
        private final Map<UUID, ArrayDeque<Long>> mined = new HashMap<>();
        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void brk(BlockBreakEvent e) {
            Material m = e.getBlock().getType();
            if (m != Material.DIAMOND_ORE && m != Material.DEEPSLATE_DIAMOND_ORE && m != Material.ANCIENT_DEBRIS) return;
            ArrayDeque<Long> q = mined.computeIfAbsent(e.getPlayer().getUniqueId(), k -> new ArrayDeque<>());
            long now = System.currentTimeMillis();
            q.addLast(now);
            while (!q.isEmpty() && now - q.peekFirst() > 300_000) q.removeFirst();
            if (q.size() == i("threshold")) Ui.staff(Component.text("[X-ray?] " + e.getPlayer().getName() + " mined " + q.size() + " diamond/debris ores in 5 minutes near "
                + e.getBlock().getX() + ", " + e.getBlock().getY() + ", " + e.getBlock().getZ(), Ui.WARN));
        }
    }

    public static class CommandSpy extends Mod {
        @EventHandler(priority = EventPriority.MONITOR)
        public void cmd(PlayerCommandPreprocessEvent e) {
            if (e.getPlayer().hasPermission("homebase.staff")) return;
            Component msg = Component.text("[Spy] " + e.getPlayer().getName() + ": " + e.getMessage(), Ui.DIM);
            for (Player p : Bukkit.getOnlinePlayers()) if (p.hasPermission("homebase.staff")) p.sendMessage(msg);
        }
    }

    public static class StaffChat extends Mod {
        @Override protected void onStart() {
            command("sc", "homebase.staff", (s, a) -> {
                if (a.length == 0) throw new IllegalArgumentException("/sc <message>");
                Ui.staff(Component.text("[Staff] " + by(s) + ": ", Ui.WARN).append(Component.text(String.join(" ", a), Ui.WHITE)));
            });
        }
    }

    public static class ChatFilter extends Mod {
        private Pattern pattern;
        @Override protected void onStart() {
            List<String> words = Parse.list(s("words"));
            pattern = words.isEmpty() ? null : Pattern.compile("(?i)\\b(" + String.join("|", words.stream().map(Pattern::quote).toList()) + ")\\b");
        }
        @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
        public void chat(AsyncChatEvent e) {
            if (pattern == null) return;
            String plain = PlayerMods.plain(e.message());
            if (!pattern.matcher(plain).find()) return;
            if (s("mode").equals("block")) { e.setCancelled(true); e.getPlayer().sendMessage(Component.text("Your message was blocked by the chat filter.", Ui.BAD)); return; }
            e.message(e.message().replaceText(TextReplacementConfig.builder().match(pattern).replacement(b -> Component.text("*".repeat(Math.max(3, b.content().length())))).build()));
        }
    }

    public static class SlowChat extends Mod {
        private final Map<UUID, Long> last = new java.util.concurrent.ConcurrentHashMap<>();
        @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
        public void chat(AsyncChatEvent e) {
            if (e.getPlayer().hasPermission("homebase.staff")) return;
            long now = System.currentTimeMillis();
            Long l = last.get(e.getPlayer().getUniqueId());
            if (l != null && now - l < i("seconds") * 1000L) { e.setCancelled(true); e.getPlayer().sendMessage(Component.text("Slow chat is on: wait a moment.", Ui.WARN)); return; }
            last.put(e.getPlayer().getUniqueId(), now);
        }
    }

    public static class ClearChat extends Mod {
        @Override protected void onStart() {
            command("clearchat", "homebase.staff", (s, a) -> {
                for (Player p : Bukkit.getOnlinePlayers()) {
                    if (p.hasPermission("homebase.staff")) continue;
                    for (int n = 0; n < 100; n++) p.sendMessage(Component.empty());
                }
                dev.arena.homebase.core.Platform.broadcast(Component.text("Chat was cleared by staff.", Ui.GREY));
            });
        }
    }

    public static class Announcements extends Mod {
        private int idx;
        @Override protected void onStart() {
            every(i("minutes") * 60L * 20L, () -> {
                String[] msgs = s("messages").split("\\|");
                if (msgs.length == 0) return;
                dev.arena.homebase.core.Platform.broadcast(Ui.mm(msgs[idx++ % msgs.length].trim()));
            });
        }
    }

    public static class Broadcast extends Mod {
        @Override protected void onStart() {
            command("bc", "homebase.staff", (s, a) -> {
                if (a.length == 0) throw new IllegalArgumentException("/bc <message>");
                dev.arena.homebase.core.Platform.broadcast(Component.text("[Broadcast] ", Ui.WARN).append(Ui.mm(String.join(" ", a))));
            });
        }
    }

    public static class Maintenance extends Mod {
        @Override protected void onStart() {
            for (Player p : Bukkit.getOnlinePlayers()) if (!p.hasPermission("homebase.staff") && !p.isOp()) p.kick(Component.text(s("message")));
        }
        @EventHandler(priority = EventPriority.HIGHEST)
        public void login(AsyncPlayerPreLoginEvent e) {
            OfflinePlayer o = Bukkit.getOfflinePlayer(e.getUniqueId());
            if (!o.isOp() && !o.isWhitelisted()) e.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, Component.text(s("message")));
        }
    }

    /** Stores salted SHA-256 hashes of addresses (never raw IPs) and alerts staff about shared ones. */
    public static class AltAlerts extends Mod {
        private String hash(String ip) {
            try {
                String salt = hb.store.getString("server.salt");
                if (salt == null) { salt = UUID.randomUUID().toString(); hb.store.set("server.salt", salt); }
                byte[] d = MessageDigest.getInstance("SHA-256").digest((salt + ip).getBytes(StandardCharsets.UTF_8));
                return HexFormat.of().formatHex(d, 0, 12);
            } catch (Exception e) { return "x"; }
        }
        @EventHandler
        public void join(PlayerJoinEvent e) {
            Player p = e.getPlayer();
            if (p.getAddress() == null) return;
            String h = hash(p.getAddress().getAddress().getHostAddress());
            List<String> ids = hb.store.getList("alts." + h);
            if (!ids.contains(p.getUniqueId().toString())) { ids.add(p.getUniqueId().toString()); hb.store.set("alts." + h, ids); }
            List<String> others = new ArrayList<>();
            for (String id : ids) if (!id.equals(p.getUniqueId().toString())) { String n = Bukkit.getOfflinePlayer(UUID.fromString(id)).getName(); others.add(n == null ? id : n); }
            if (!others.isEmpty()) Ui.staff(Component.text("[Alts] " + p.getName() + " shares a connection with: " + String.join(", ", others), Ui.WARN));
        }
    }

    public static class CommandBlocker extends Mod {
        private boolean blocked(String label) {
            String l = label.toLowerCase(Locale.ROOT);
            int colon = l.indexOf(':');
            if (colon >= 0) return true;
            return Parse.list(s("commands")).contains(l);
        }
        @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
        public void cmd(PlayerCommandPreprocessEvent e) {
            if (e.getPlayer().hasPermission("homebase.staff")) return;
            String label = e.getMessage().substring(1).split(" ")[0];
            if (blocked(label)) { e.setCancelled(true); e.getPlayer().sendMessage(Component.text("Unknown command.", Ui.BAD)); }
        }
        @EventHandler
        public void tab(PlayerCommandSendEvent e) { if (!e.getPlayer().hasPermission("homebase.staff")) e.getCommands().removeIf(this::blocked); }
    }

    public static class StaffList extends Mod {
        @Override protected void onStart() {
            command("staff", null, (s, a) -> {
                Vanish v = hb.modules.get("vanish", Vanish.class);
                List<String> names = new ArrayList<>();
                for (Player p : Bukkit.getOnlinePlayers()) if (p.hasPermission("homebase.staff") && (v == null || !v.vanished(p))) names.add(p.getName());
                Ui.info(s, "Staff online: " + (names.isEmpty() ? "none" : String.join(", ", names)));
            });
        }
    }

    public static class LagReport extends Mod {
        @Override protected void onStart() {
            sub("lag", (s, a) -> {
                double[] tps = Bukkit.getTPS();
                Ui.info(s, String.format(Locale.ROOT, "TPS %.1f / %.1f / %.1f · MSPT %.1f", tps[0], tps[1], tps[2], Bukkit.getAverageTickTime()));
                for (World w : Bukkit.getWorlds()) Ui.info(s, "  " + w.getName() + ": " + w.getEntityCount() + " entities, " + w.getLoadedChunks().length + " chunks, " + w.getPlayers().size() + " players");
                Ui.info(s, "  Bots: " + hb.bots.count() + " (AI " + String.format(Locale.ROOT, "%.2f", hb.bots.lastTickMs()) + " ms/tick) · edits running: " + hb.edits.active()
                    + " (max " + String.format(Locale.ROOT, "%.1f", hb.edits.maxTickMs()) + " ms/tick)");
                Runtime rt = Runtime.getRuntime();
                Ui.info(s, "  Memory: " + (rt.totalMemory() - rt.freeMemory()) / 1048576 + " / " + rt.maxMemory() / 1048576 + " MB · cores " + rt.availableProcessors());
            });
        }
    }

    /** Zips plugins/Homebase (minus old backups) and optionally world folders, off the main thread. */
    public static class Backups extends Mod {
        @Override protected void onStart() {
            sub("backup", (s, a) -> run(s));
            if (i("hours") > 0) every(i("hours") * 72000L, () -> run(Bukkit.getConsoleSender()));
        }
        public void run(CommandSender s) {
            boolean worlds = b("worlds");
            List<Path> roots = new ArrayList<>(List.of(hb.getDataFolder().toPath()));
            if (worlds) for (World w : Bukkit.getWorlds()) { w.save(); roots.add(w.getWorldFolder().toPath()); }
            Path out = hb.getDataFolder().toPath().resolve("backups/homebase-" + new SimpleDateFormat("yyyyMMdd-HHmmss").format(new Date()) + ".zip");
            int keep = i("keep");
            Ui.info(s, "Backing up" + (worlds ? " Homebase data and worlds" : " Homebase data") + "...");
            Bukkit.getScheduler().runTaskAsynchronously(hb, () -> {
                try {
                    Files.createDirectories(out.getParent());
                    long count = 0;
                    try (ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(out)))) {
                        for (Path root : roots) {
                            Path base = root.getParent();
                            try (var walk = Files.walk(root)) {
                                for (Path f : (Iterable<Path>) walk::iterator) {
                                    if (Files.isDirectory(f) || f.startsWith(out.getParent()) || f.getFileName().toString().equals("session.lock")) continue;
                                    zip.putNextEntry(new ZipEntry(base.relativize(f).toString().replace('\\', '/')));
                                    try { Files.copy(f, zip); } catch (IOException ignored) {}
                                    zip.closeEntry();
                                    count++;
                                }
                            }
                        }
                    }
                    try (var list = Files.list(out.getParent())) {
                        List<Path> zips = list.filter(p -> p.getFileName().toString().startsWith("homebase-") && p.toString().endsWith(".zip")).sorted(Comparator.reverseOrder()).toList();
                        for (int n = keep; n < zips.size(); n++) Files.deleteIfExists(zips.get(n));
                    }
                    long files = count;
                    Bukkit.getScheduler().runTask(hb, () -> s.sendMessage(Component.text("Backup done: " + out.getFileName() + " (" + files + " files)", Ui.ON)));
                } catch (Exception e) {
                    Bukkit.getScheduler().runTask(hb, () -> s.sendMessage(Component.text("Backup failed: " + e.getMessage(), Ui.BAD)));
                }
            });
        }
    }
}
