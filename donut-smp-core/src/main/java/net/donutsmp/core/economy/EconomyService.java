package net.donutsmp.core.economy;

import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import net.donutsmp.core.DonutSMPCore;
import net.donutsmp.core.config.Messages;
import net.donutsmp.core.dialogue.Dialogs;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/**
 * Dual-currency economy (Money in exact cents + Shards) with an immutable audit ledger.
 * Every mutation holds the per-player lock(s) and runs as ONE transaction:
 * conditional UPDATE (balance >= cost) -> ledger INSERT -> COMMIT, so a crash mid-transfer can never
 * create or destroy money. Balances are cached in memory and always mirror committed rows.
 */
public final class EconomyService implements Listener {
    public static final String MONEY = "MONEY";
    public static final String SHARD = "SHARD";

    public static final class Account {
        public final UUID uuid;
        public String name = "";
        public long balanceCents;
        public long shards;
        public int kills, deaths, streak, bestStreak, crystalKills, elo = 1000, combatTagsLogged;
        public long playtimeSeconds;
        public String settingsJson = "{}";
        // runtime-only activity tracking (shard accrual anti-AFK)
        public long activeSeconds;
        public long lastActiveMs;
        public double lastX, lastY, lastZ;
        public float lastYaw, lastPitch;

        Account(UUID uuid) { this.uuid = uuid; }
    }

    private final DonutSMPCore plugin;
    private final Map<UUID, Account> cache = new ConcurrentHashMap<>();
    private final Map<UUID, ReentrantLock> locks = new ConcurrentHashMap<>();

    public EconomyService(DonutSMPCore plugin) {
        this.plugin = plugin;
    }

    public ReentrantLock lockFor(UUID uuid) {
        return locks.computeIfAbsent(uuid, k -> new ReentrantLock());
    }

    public Account account(UUID uuid) { return cache.get(uuid); }

    public long balance(UUID uuid) {
        Account a = cache.get(uuid);
        return a == null ? -1 : a.balanceCents;
    }

    public long shards(UUID uuid) {
        Account a = cache.get(uuid);
        return a == null ? -1 : a.shards;
    }

    // ---------------------------------------------------------------- loading

    private Account rowToAccount(ResultSet rs) throws SQLException {
        Account a = new Account(UUID.fromString(rs.getString("uuid")));
        a.name = rs.getString("username");
        a.balanceCents = rs.getLong("balance");
        a.shards = rs.getLong("shards");
        a.kills = rs.getInt("kills");
        a.deaths = rs.getInt("deaths");
        a.streak = rs.getInt("killstreak");
        a.bestStreak = rs.getInt("best_killstreak");
        a.crystalKills = rs.getInt("crystal_kills");
        a.elo = rs.getInt("duel_elo");
        a.playtimeSeconds = rs.getLong("playtime_seconds");
        a.combatTagsLogged = rs.getInt("combat_tags_logged");
        String settings = rs.getString("settings_json");
        a.settingsJson = settings == null || settings.isBlank() ? "{}" : settings;
        return a;
    }

    /** Blocking DB load-or-create; call from async threads only. */
    public Account loadOrCreate(UUID uuid, String name) throws SQLException {
        ReentrantLock lock = lockFor(uuid);
        lock.lock();
        try {
            return plugin.db().tx(c -> {
                Account a = select(c, uuid);
                long now = System.currentTimeMillis();
                if (a == null) {
                    a = new Account(uuid);
                    a.name = name;
                    a.balanceCents = plugin.cfg().startingBalanceCents;
                    a.elo = plugin.cfg().duelDefaultElo;
                    insert(c, a, now);
                    if (a.balanceCents != 0) ledger(c, uuid, MONEY, a.balanceCents, a.balanceCents, "join_grant", null);
                    return a;
                }
                a.name = name;
                try (PreparedStatement ps = c.prepareStatement("UPDATE players SET username = ?, last_seen = ? WHERE uuid = ?")) {
                    ps.setString(1, name);
                    ps.setLong(2, now);
                    ps.setString(3, uuid.toString());
                    ps.executeUpdate();
                }
                return a;
            });
        } finally {
            lock.unlock();
        }
    }

    /** Blocking lookup by username (case-insensitive); null when the player never joined. */
    public UUID findUuidByName(String name) {
        try {
            return plugin.db().tx(c -> {
                try (PreparedStatement ps = c.prepareStatement("SELECT uuid FROM players WHERE LOWER(username) = LOWER(?) LIMIT 1")) {
                    ps.setString(1, name);
                    try (ResultSet rs = ps.executeQuery()) {
                        return rs.next() ? UUID.fromString(rs.getString(1)) : null;
                    }
                }
            });
        } catch (SQLException e) {
            plugin.getLogger().warning("findUuidByName failed: " + e.getMessage());
            return null;
        }
    }

    /** Blocking fetch of any account (cache first, then DB); null when unknown. */
    public Account fetch(UUID uuid) {
        Account cached = cache.get(uuid);
        if (cached != null) return cached;
        try {
            return plugin.db().tx(c -> select(c, uuid));
        } catch (SQLException e) {
            return null;
        }
    }

    private Account select(Connection c, UUID uuid) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT * FROM players WHERE uuid = ?")) {
            ps.setString(1, uuid.toString());
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rowToAccount(rs) : null;
            }
        }
    }

    private void insert(Connection c, Account a, long now) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
            "INSERT INTO players (uuid, username, balance, shards, kills, deaths, killstreak, best_killstreak, crystal_kills, duel_elo, playtime_seconds, combat_tags_logged, settings_json, first_join, last_seen) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
            ps.setString(1, a.uuid.toString());
            ps.setString(2, a.name);
            ps.setLong(3, a.balanceCents);
            ps.setLong(4, a.shards);
            ps.setInt(5, a.kills);
            ps.setInt(6, a.deaths);
            ps.setInt(7, a.streak);
            ps.setInt(8, a.bestStreak);
            ps.setInt(9, a.crystalKills);
            ps.setInt(10, a.elo);
            ps.setLong(11, a.playtimeSeconds);
            ps.setInt(12, a.combatTagsLogged);
            ps.setString(13, a.settingsJson);
            ps.setLong(14, now);
            ps.setLong(15, now);
            ps.executeUpdate();
        }
    }

    private void ledger(Connection c, UUID uuid, String currency, long delta, long after, String reason, String ref) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
            "INSERT INTO economy_ledger (uuid, currency, delta, balance_after, reason, ref_id, created_at) VALUES (?, ?, ?, ?, ?, ?, ?)")) {
            ps.setString(1, uuid.toString());
            ps.setString(2, currency);
            ps.setLong(3, delta);
            ps.setLong(4, after);
            ps.setString(5, reason);
            ps.setString(6, ref);
            ps.setLong(7, System.currentTimeMillis());
            ps.executeUpdate();
        }
    }

    // ---------------------------------------------------------------- atomic mutations (blocking; call async)

    /** Conditional debit: succeeds only when the balance covers the cost. One transaction with the ledger row. */
    public boolean debit(UUID uuid, long cents, String reason, String ref) {
        if (cents <= 0) return cents == 0;
        ReentrantLock lock = lockFor(uuid);
        lock.lock();
        try {
            long[] after = {0};
            boolean ok = plugin.db().tx(c -> {
                int updated;
                try (PreparedStatement ps = c.prepareStatement("UPDATE players SET balance = balance - ? WHERE uuid = ? AND balance >= ?")) {
                    ps.setLong(1, cents);
                    ps.setString(2, uuid.toString());
                    ps.setLong(3, cents);
                    updated = ps.executeUpdate();
                }
                if (updated != 1) return false;
                try (PreparedStatement ps = c.prepareStatement("SELECT balance FROM players WHERE uuid = ?")) {
                    ps.setString(1, uuid.toString());
                    try (ResultSet rs = ps.executeQuery()) { if (!rs.next()) return false; after[0] = rs.getLong(1); }
                }
                ledger(c, uuid, MONEY, -cents, after[0], reason, ref);
                return true;
            });
            if (ok) {
                Account a = cache.get(uuid);
                if (a != null) a.balanceCents = after[0];
                plugin.redis().publish("balance", uuid + " -" + cents + " " + reason);
            }
            return ok;
        } catch (SQLException e) {
            plugin.getLogger().warning("debit failed: " + e.getMessage());
            return false;
        } finally {
            lock.unlock();
        }
    }

    public boolean credit(UUID uuid, long cents, String reason, String ref) {
        if (cents <= 0) return cents == 0;
        ReentrantLock lock = lockFor(uuid);
        lock.lock();
        try {
            long[] after = {0};
            boolean ok = plugin.db().tx(c -> {
                int updated;
                try (PreparedStatement ps = c.prepareStatement("UPDATE players SET balance = balance + ? WHERE uuid = ?")) {
                    ps.setLong(1, cents);
                    ps.setString(2, uuid.toString());
                    updated = ps.executeUpdate();
                }
                if (updated != 1) return false;
                try (PreparedStatement ps = c.prepareStatement("SELECT balance FROM players WHERE uuid = ?")) {
                    ps.setString(1, uuid.toString());
                    try (ResultSet rs = ps.executeQuery()) { if (!rs.next()) return false; after[0] = rs.getLong(1); }
                }
                ledger(c, uuid, MONEY, cents, after[0], reason, ref);
                return true;
            });
            if (ok) {
                Account a = cache.get(uuid);
                if (a != null) a.balanceCents = after[0];
                plugin.redis().publish("balance", uuid + " +" + cents + " " + reason);
            }
            return ok;
        } catch (SQLException e) {
            plugin.getLogger().warning("credit failed: " + e.getMessage());
            return false;
        } finally {
            lock.unlock();
        }
    }

    /** Atomic two-account transfer in one transaction, locks taken in UUID order to avoid deadlock. */
    public boolean transfer(UUID from, UUID to, long cents, String reason, String ref) {
        if (cents <= 0) return cents == 0;
        if (from.equals(to)) return false;
        UUID first = from.compareTo(to) < 0 ? from : to;
        UUID second = first == from ? to : from;
        ReentrantLock l1 = lockFor(first);
        ReentrantLock l2 = lockFor(second);
        l1.lock();
        l2.lock();
        try {
            long[] afterFrom = {0};
            long[] afterTo = {0};
            boolean ok = plugin.db().tx(c -> {
                int debited;
                try (PreparedStatement ps = c.prepareStatement("UPDATE players SET balance = balance - ? WHERE uuid = ? AND balance >= ?")) {
                    ps.setLong(1, cents);
                    ps.setString(2, from.toString());
                    ps.setLong(3, cents);
                    debited = ps.executeUpdate();
                }
                if (debited != 1) return false;
                int credited;
                try (PreparedStatement ps = c.prepareStatement("UPDATE players SET balance = balance + ? WHERE uuid = ?")) {
                    ps.setLong(1, cents);
                    ps.setString(2, to.toString());
                    credited = ps.executeUpdate();
                }
                if (credited != 1) return false;
                try (PreparedStatement ps = c.prepareStatement("SELECT balance FROM players WHERE uuid = ?")) {
                    ps.setString(1, from.toString());
                    try (ResultSet rs = ps.executeQuery()) { if (rs.next()) afterFrom[0] = rs.getLong(1); }
                    ps.setString(1, to.toString());
                    try (ResultSet rs2 = ps.executeQuery()) { if (rs2.next()) afterTo[0] = rs2.getLong(1); }
                }
                ledger(c, from, MONEY, -cents, afterFrom[0], reason, ref);
                ledger(c, to, MONEY, cents, afterTo[0], reason, ref);
                return true;
            });
            if (ok) {
                Account a = cache.get(from);
                if (a != null) a.balanceCents = afterFrom[0];
                Account b = cache.get(to);
                if (b != null) b.balanceCents = afterTo[0];
                plugin.redis().publish("pay", from + "->" + to + " " + cents);
            }
            return ok;
        } catch (SQLException e) {
            plugin.getLogger().warning("transfer failed: " + e.getMessage());
            return false;
        } finally {
            l2.unlock();
            l1.unlock();
        }
    }

    public boolean debitShards(UUID uuid, long shards, String reason, String ref) {
        if (shards <= 0) return shards == 0;
        ReentrantLock lock = lockFor(uuid);
        lock.lock();
        try {
            long[] after = {0};
            boolean ok = plugin.db().tx(c -> {
                int updated;
                try (PreparedStatement ps = c.prepareStatement("UPDATE players SET shards = shards - ? WHERE uuid = ? AND shards >= ?")) {
                    ps.setLong(1, shards);
                    ps.setString(2, uuid.toString());
                    ps.setLong(3, shards);
                    updated = ps.executeUpdate();
                }
                if (updated != 1) return false;
                try (PreparedStatement ps = c.prepareStatement("SELECT shards FROM players WHERE uuid = ?")) {
                    ps.setString(1, uuid.toString());
                    try (ResultSet rs = ps.executeQuery()) { if (!rs.next()) return false; after[0] = rs.getLong(1); }
                }
                ledger(c, uuid, SHARD, -shards, after[0], reason, ref);
                return true;
            });
            if (ok) {
                Account a = cache.get(uuid);
                if (a != null) a.shards = after[0];
            }
            return ok;
        } catch (SQLException e) {
            plugin.getLogger().warning("debitShards failed: " + e.getMessage());
            return false;
        } finally {
            lock.unlock();
        }
    }

    public boolean creditShards(UUID uuid, long shards, String reason, String ref) {
        if (shards <= 0) return true;
        ReentrantLock lock = lockFor(uuid);
        lock.lock();
        try {
            long[] after = {0};
            boolean ok = plugin.db().tx(c -> {
                int updated;
                try (PreparedStatement ps = c.prepareStatement("UPDATE players SET shards = shards + ? WHERE uuid = ?")) {
                    ps.setLong(1, shards);
                    ps.setString(2, uuid.toString());
                    updated = ps.executeUpdate();
                }
                if (updated != 1) return false;
                try (PreparedStatement ps = c.prepareStatement("SELECT shards FROM players WHERE uuid = ?")) {
                    ps.setString(1, uuid.toString());
                    try (ResultSet rs = ps.executeQuery()) { if (!rs.next()) return false; after[0] = rs.getLong(1); }
                }
                ledger(c, uuid, SHARD, shards, after[0], reason, ref);
                return true;
            });
            if (ok) {
                Account a = cache.get(uuid);
                if (a != null) a.shards = after[0];
            }
            return ok;
        } catch (SQLException e) {
            plugin.getLogger().warning("creditShards failed: " + e.getMessage());
            return false;
        } finally {
            lock.unlock();
        }
    }

    /** Admin set (blocking). Writes a ledger row for the delta. */
    public void setBalance(UUID uuid, long cents, String reason) {
        ReentrantLock lock = lockFor(uuid);
        lock.lock();
        try {
            long[] after = {cents};
            plugin.db().tx(c -> {
                long old = 0;
                try (PreparedStatement ps = c.prepareStatement("SELECT balance FROM players WHERE uuid = ?")) {
                    ps.setString(1, uuid.toString());
                    try (ResultSet rs = ps.executeQuery()) { if (rs.next()) old = rs.getLong(1); }
                }
                try (PreparedStatement ps = c.prepareStatement("UPDATE players SET balance = ? WHERE uuid = ?")) {
                    ps.setLong(1, cents);
                    ps.setString(2, uuid.toString());
                    ps.executeUpdate();
                }
                ledger(c, uuid, MONEY, cents - old, cents, reason, null);
                return null;
            });
            Account a = cache.get(uuid);
            if (a != null) a.balanceCents = after[0];
        } catch (SQLException e) {
            plugin.getLogger().warning("setBalance failed: " + e.getMessage());
        } finally {
            lock.unlock();
        }
    }

    /** Combat stats update (blocking): victim death + streak reset, killer credit when attributed. */
    public void recordDeath(UUID victim, UUID killer, boolean crystal) {
        ReentrantLock vLock = lockFor(victim);
        vLock.lock();
        ReentrantLock kLock = killer != null && !killer.equals(victim) ? lockFor(killer) : null;
        if (kLock != null) kLock.lock();
        try {
            plugin.db().tx(c -> {
                try (PreparedStatement ps = c.prepareStatement("UPDATE players SET deaths = deaths + 1, killstreak = 0 WHERE uuid = ?")) {
                    ps.setString(1, victim.toString());
                    ps.executeUpdate();
                }
                if (killer != null && !killer.equals(victim)) {
                    try (PreparedStatement ps = c.prepareStatement("SELECT killstreak FROM players WHERE uuid = ?")) {
                        ps.setString(1, killer.toString());
                        int streak = 0;
                        try (ResultSet rs = ps.executeQuery()) { if (rs.next()) streak = rs.getInt(1); }
                        int newStreak = streak + 1;
                        try (PreparedStatement up = c.prepareStatement(
                            "UPDATE players SET kills = kills + 1, killstreak = ?, best_killstreak = MAX(best_killstreak, ?), crystal_kills = crystal_kills + ? WHERE uuid = ?")) {
                            up.setInt(1, newStreak);
                            up.setInt(2, newStreak);
                            up.setInt(3, crystal ? 1 : 0);
                            up.setString(4, killer.toString());
                            up.executeUpdate();
                        }
                    }
                }
                return null;
            });
            Account v = cache.get(victim);
            if (v != null) { v.deaths++; v.streak = 0; }
            if (killer != null && !killer.equals(victim)) {
                Account k = cache.get(killer);
                if (k != null) { k.kills++; k.streak++; k.bestStreak = Math.max(k.bestStreak, k.streak); if (crystal) k.crystalKills++; }
            }
        } catch (SQLException e) {
            plugin.getLogger().warning("recordDeath failed: " + e.getMessage());
        } finally {
            if (kLock != null) kLock.unlock();
            vLock.unlock();
        }
    }

    /** ELO transfer for a duel result (blocking). Returns the winner's delta. */
    public int applyDuelElo(UUID winner, UUID loser) {
        Account w = fetch(winner);
        Account l = fetch(loser);
        int rw = w == null ? plugin.cfg().duelDefaultElo : w.elo;
        int rl = l == null ? plugin.cfg().duelDefaultElo : l.elo;
        double ew = 1.0 / (1.0 + Math.pow(10.0, (rl - rw) / 400.0));
        int rawDelta = (int) Math.round(plugin.cfg().duelKFactor * (1.0 - ew));
        final int delta = Math.max(0, rawDelta);
        try {
            plugin.db().tx(c -> {
                try (PreparedStatement ps = c.prepareStatement("UPDATE players SET duel_elo = duel_elo + ? WHERE uuid = ?")) {
                    ps.setInt(1, delta);
                    ps.setString(2, winner.toString());
                    ps.executeUpdate();
                }
                try (PreparedStatement ps = c.prepareStatement("UPDATE players SET duel_elo = MAX(duel_elo - ?, 0) WHERE uuid = ?")) {
                    ps.setInt(1, delta);
                    ps.setString(2, loser.toString());
                    ps.executeUpdate();
                }
                return null;
            });
            Account wc = cache.get(winner);
            if (wc != null) wc.elo += delta;
            Account lc = cache.get(loser);
            if (lc != null) lc.elo = Math.max(0, lc.elo - delta);
        } catch (SQLException e) {
            plugin.getLogger().warning("applyDuelElo failed: " + e.getMessage());
        }
        return delta;
    }

    public void addCombatLog(UUID uuid) {
        try {
            plugin.db().tx(c -> {
                try (PreparedStatement ps = c.prepareStatement("UPDATE players SET combat_tags_logged = combat_tags_logged + 1 WHERE uuid = ?")) {
                    ps.setString(1, uuid.toString());
                    ps.executeUpdate();
                }
                return null;
            });
            Account a = cache.get(uuid);
            if (a != null) a.combatTagsLogged++;
        } catch (SQLException e) {
            plugin.getLogger().warning("addCombatLog failed: " + e.getMessage());
        }
    }

    public void flushPlaytime(UUID uuid) {
        Account a = cache.get(uuid);
        if (a == null) return;
        long seconds = a.playtimeSeconds;
        try {
            plugin.db().tx(c -> {
                try (PreparedStatement ps = c.prepareStatement("UPDATE players SET playtime_seconds = ? WHERE uuid = ?")) {
                    ps.setLong(1, seconds);
                    ps.setString(2, uuid.toString());
                    ps.executeUpdate();
                }
                return null;
            });
        } catch (SQLException e) {
            plugin.getLogger().warning("flushPlaytime failed: " + e.getMessage());
        }
    }

    public void saveSettings(UUID uuid, String json) {
        Account a = cache.get(uuid);
        if (a != null) a.settingsJson = json;
        plugin.async(() -> {
            try {
                plugin.db().tx(c -> {
                    try (PreparedStatement ps = c.prepareStatement("UPDATE players SET settings_json = ? WHERE uuid = ?")) {
                        ps.setString(1, json);
                        ps.setString(2, uuid.toString());
                        ps.executeUpdate();
                    }
                    return null;
                });
            } catch (SQLException e) {
                plugin.getLogger().warning("saveSettings failed: " + e.getMessage());
            }
        });
    }

    public boolean settingBool(UUID uuid, String key, boolean def) {
        Account a = cache.get(uuid);
        if (a == null || a.settingsJson == null) return def;
        String needle = "\"" + key + "\":true";
        String needleFalse = "\"" + key + "\":false";
        String compact = a.settingsJson.replace(" ", "");
        if (compact.contains(needle)) return true;
        if (compact.contains(needleFalse)) return false;
        return def;
    }

    public void setSettingBool(UUID uuid, String key, boolean value) {
        Account a = cache.get(uuid);
        String json = a == null ? "{}" : a.settingsJson;
        String pattern = "\"" + key + "\":(true|false)";
        String replacement = "\"" + key + "\":" + value;
        if (json.matches("(?s).*" + pattern + ".*")) json = json.replaceFirst(pattern, replacement);
        else {
            String trimmed = json.trim();
            if (trimmed.startsWith("{") && trimmed.endsWith("}")) trimmed = trimmed.substring(1, trimmed.length() - 1).trim();
            json = "{" + (trimmed.isEmpty() ? "" : trimmed + ",") + replacement + "}";
        }
        saveSettings(uuid, json);
    }

    // ---------------------------------------------------------------- join/quit + shard accrual

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        plugin.async(() -> {
            try {
                Account a = loadOrCreate(p.getUniqueId(), p.getName());
                a.lastActiveMs = System.currentTimeMillis();
                var loc = p.getLocation();
                a.lastX = loc.getX(); a.lastY = loc.getY(); a.lastZ = loc.getZ();
                a.lastYaw = loc.getYaw(); a.lastPitch = loc.getPitch();
                cache.put(p.getUniqueId(), a);
            } catch (SQLException ex) {
                plugin.getLogger().warning("Player load failed for " + p.getName() + ": " + ex.getMessage());
            }
        });
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        flushPlaytime(id);
        locks.remove(id);
    }

    @EventHandler
    public void onMove(PlayerMoveEvent e) {
        Account a = cache.get(e.getPlayer().getUniqueId());
        if (a == null) return;
        var to = e.getTo();
        double moved = Math.abs(to.getX() - a.lastX) + Math.abs(to.getY() - a.lastY) + Math.abs(to.getZ() - a.lastZ);
        float look = Math.abs(to.getYaw() - a.lastYaw) + Math.abs(to.getPitch() - a.lastPitch);
        if (moved > 0.5 || look > 2.0f) {
            a.lastActiveMs = System.currentTimeMillis();
            a.lastX = to.getX(); a.lastY = to.getY(); a.lastZ = to.getZ();
            a.lastYaw = to.getYaw(); a.lastPitch = to.getPitch();
        }
    }

    @EventHandler
    public void onInteract(PlayerInteractEvent e) {
        Account a = cache.get(e.getPlayer().getUniqueId());
        if (a != null) a.lastActiveMs = System.currentTimeMillis();
    }

    /** One-second heartbeat: playtime, anti-AFK shard accrual, periodic playtime flush. Runs on the main thread (Paper). */
    public void tickSecond() {
        long now = System.currentTimeMillis();
        for (Player p : Bukkit.getOnlinePlayers()) {
            Account a = cache.get(p.getUniqueId());
            if (a == null) continue;
            a.playtimeSeconds++;
            if (now - a.lastActiveMs <= plugin.cfg().shardAfkSeconds * 1000L) {
                a.activeSeconds++;
                if (a.activeSeconds >= plugin.cfg().shardIntervalSeconds) {
                    a.activeSeconds -= plugin.cfg().shardIntervalSeconds;
                    UUID id = p.getUniqueId();
                    plugin.async(() -> {
                        if (creditShards(id, 1, "passive_shards", null)) {
                            plugin.onPlayer(p, () -> {
                                if (p.isOnline()) Messages.actionBar(p, "<" + Messages.CYAN + ">+1 Shard</" + Messages.CYAN + "> <gray>· balance " + Messages.shards(shards(id)) + "</gray>");
                            });
                        }
                    });
                }
            }
            if (a.playtimeSeconds % 300 == 0) plugin.async(() -> flushPlaytime(idOf(p)));
        }
    }

    private static UUID idOf(Player p) { return p.getUniqueId(); }

    public void startTasks() {
        Bukkit.getScheduler().runTaskTimer(plugin, this::tickSecond, 20L, 20L);
    }

    // ---------------------------------------------------------------- /bal and /pay

    public void balCommand(CommandSender sender, String[] args) {
        Player target = null;
        if (args.length >= 1) {
            target = Bukkit.getPlayerExact(args[0]);
            if (target == null) {
                plugin.async(() -> {
                    UUID id = findUuidByName(args[0]);
                    if (id == null) {
                        Messages.send(sender instanceof Player p ? p : null, "<" + Messages.RED + ">Player not found: " + args[0] + "</" + Messages.RED + ">");
                        return;
                    }
                    Account a = fetch(id);
                    sendBal(sender, a);
                });
                return;
            }
        } else if (sender instanceof Player p) {
            target = p;
        }
        if (target == null) {
            Messages.send(sender instanceof Player p ? p : null, "<" + Messages.RED + ">Usage: /bal [player]</" + Messages.RED + ">");
            return;
        }
        Account a = account(target.getUniqueId());
        if (a == null) {
            Messages.send(target, "<gray>Your account is still loading…</gray>");
            return;
        }
        sendBal(sender, a);
    }

    private void sendBal(CommandSender sender, Account a) {
        if (a == null) {
            if (sender instanceof Player p) p.sendMessage(Messages.mm("<" + Messages.RED + ">Unknown player.</" + Messages.RED + ">"));
            return;
        }
        String line = "<" + Messages.GREEN + ">" + Messages.money(a.balanceCents) + "</" + Messages.GREEN
            + "> <gray>·</gray> <" + Messages.CYAN + ">" + Messages.shards(a.shards) + " shards</" + Messages.CYAN + ">";
        if (sender instanceof Player p) {
            p.sendMessage(Messages.mm("<" + Messages.PINK + "><bold>" + a.name + "</bold></" + Messages.PINK + "> " + line));
            p.sendActionBar(Messages.mm(line));
        } else {
            sender.sendMessage(Messages.plain(Messages.mm(line)));
        }
    }

    public void payCommand(Player sender, String[] args) {
        if (args.length < 2) {
            openPayDialog(sender, null, args.length == 1 ? args[0] : "", "", false);
            return;
        }
        String amountText = args[1];
        openPayDialog(sender, null, args[0], amountText, false);
    }

    /** Send Payment dialogue with validation banners and large-payment confirmation. */
    public void openPayDialog(Player p, String error, String playerPreset, String amountPreset, boolean confirm) {
        Dialogs d = plugin.dialogues().dialogs();
        List<DialogBody> body = new ArrayList<>();
        if (error != null) body.add(Dialogs.text("<" + Messages.RED + "><bold>" + error + "</bold></" + Messages.RED + ">"));
        Account me = account(p.getUniqueId());
        long bal = me == null ? 0 : me.balanceCents;
        body.add(Dialogs.text("<gray>Balance</gray> <" + Messages.GREEN + ">" + Messages.money(bal) + "</" + Messages.GREEN + ">"
            + (confirm ? "\n<" + Messages.RED + "><bold>This payment is large — press Confirm Payment to send it.</bold></" + Messages.RED + ">" : "")));
        List<io.papermc.paper.registry.data.dialog.input.DialogInput> inputs = new ArrayList<>();
        inputs.add(DialogInput.text("player", Messages.mm("<gray>Recipient name</gray>")).width(Dialogs.WIDE).maxLength(16)
            .initial(playerPreset == null ? "" : playerPreset).build());
        inputs.add(DialogInput.text("amount", Messages.mm("<gray>Amount ($) — try 250, 1.5k, 2M</gray>")).width(Dialogs.WIDE).maxLength(24)
            .initial(amountPreset == null ? "" : amountPreset).build());
        inputs.add(DialogInput.text("memo", Messages.mm("<gray>Memo (optional)</gray>")).width(Dialogs.WIDE).maxLength(64).build());
        UUID token = plugin.dialogues().freshToken(p.getUniqueId());
        List<ActionButton> buttons = new ArrayList<>();
        buttons.add(d.button(p, Messages.mm(confirm ? "<" + Messages.RED + "><bold>Confirm Payment</bold></" + Messages.RED + ">" : "<" + Messages.GREEN + "><bold>Send Payment</bold></" + Messages.GREEN + ">"),
            Messages.mm("<gray>Atomic transfer with ledger entry</gray>"), Dialogs.W, (pl, v) -> {
                String playerName = v.getText("player") == null ? "" : v.getText("player").trim();
                String amountText = v.getText("amount") == null ? "" : v.getText("amount").trim();
                String memo = v.getText("memo") == null ? "" : v.getText("memo").trim();
                if (!plugin.dialogues().consume(pl.getUniqueId(), token)) {
                    plugin.dialogues().error(pl, "This dialog has expired — reopened fresh.");
                    openPayDialog(pl, "Dialog expired. Please review and resend.", playerName, amountText, confirm);
                    return;
                }
                long cents;
                try {
                    cents = Messages.parseMoney(amountText);
                } catch (IllegalArgumentException ex) {
                    plugin.dialogues().error(pl, ex.getMessage());
                    openPayDialog(pl, ex.getMessage(), playerName, amountText, confirm);
                    return;
                }
                if (cents <= 0) {
                    plugin.dialogues().error(pl, "Amount must be positive.");
                    openPayDialog(pl, "Amount must be positive.", playerName, amountText, confirm);
                    return;
                }
                Account senderAcc = account(pl.getUniqueId());
                long senderBal = senderAcc == null ? 0 : senderAcc.balanceCents;
                if (cents > senderBal) {
                    String msg = "You only have " + Messages.money(senderBal) + " — not " + Messages.money(cents) + ".";
                    plugin.dialogues().error(pl, msg);
                    openPayDialog(pl, msg, playerName, amountText, confirm);
                    return;
                }
                if (!confirm && senderBal > 0 && cents * 100L > senderBal * (long) plugin.cfg().payConfirmPercent) {
                    openPayDialog(pl, null, playerName, amountText, true);
                    return;
                }
                plugin.async(() -> {
                    UUID targetId = findUuidByName(playerName);
                    if (targetId == null || targetId.equals(pl.getUniqueId())) {
                        plugin.onPlayer(pl, () -> {
                            String msg = targetId == null ? "Player not found: " + playerName : "You cannot pay yourself.";
                            plugin.dialogues().error(pl, msg);
                            openPayDialog(pl, msg, playerName, amountText, confirm);
                        });
                        return;
                    }
                    boolean ok = transfer(pl.getUniqueId(), targetId, cents, "pay", memo.isEmpty() ? null : memo);
                    plugin.onPlayer(pl, () -> {
                        if (!p.isOnline()) return;
                        if (ok) {
                            pl.closeDialog();
                            pl.playSound(pl.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.6f, 1.2f);
                            Messages.send(pl, "<" + Messages.GREEN + ">Sent " + Messages.money(cents) + "</" + Messages.GREEN + "><gray> to </gray><white>" + playerName + "</white><gray>.</gray>");
                            Account target = account(targetId);
                            if (target != null) {
                                Player online = Bukkit.getPlayer(targetId);
                                if (online != null && online.isOnline()) {
                                    Messages.actionBar(online, "<" + Messages.GREEN + ">+" + Messages.money(cents) + " from " + pl.getName() + "</" + Messages.GREEN + ">");
                                    online.playSound(online.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.5f, 1.3f);
                                }
                            }
                        } else {
                            String msg = "Transfer failed — balance too low.";
                            plugin.dialogues().error(pl, msg);
                            openPayDialog(pl, msg, playerName, amountText, confirm);
                        }
                    });
                });
            }));
        var dialog = d.multi(Messages.mm("<" + Messages.PINK + "><bold>Send Payment</bold></" + Messages.PINK + ">"), body, inputs, buttons, 1, d.close(p));
        plugin.dialogues().open(p, dialog);
    }

    public String uuidName(UUID uuid) {
        Account a = cache.get(uuid);
        if (a != null) return a.name;
        Player online = Bukkit.getPlayer(uuid);
        if (online != null) return online.getName();
        Account fetched = fetch(uuid);
        return fetched == null ? uuid.toString().substring(0, 8) : fetched.name;
    }

    /** Pure helper for tests: pay-confirmation rule. */
    public static boolean needsConfirmation(long amountCents, long balanceCents, int percent) {
        return balanceCents > 0 && amountCents * 100L > balanceCents * (long) percent;
    }

    @SuppressWarnings("unused")
    private static String unused(Locale l) { return l.toString(); }
}
