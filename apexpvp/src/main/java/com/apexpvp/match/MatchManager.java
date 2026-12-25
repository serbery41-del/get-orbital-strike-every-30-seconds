package com.apexpvp.match;

import com.apexpvp.ApexPlayer;
import com.apexpvp.ApexPvP;
import com.apexpvp.PlayerState;
import com.apexpvp.arena.Arena;
import com.apexpvp.arena.ArenaResetter;
import com.apexpvp.arena.ChunkPinner;
import com.apexpvp.config.Messages;
import com.apexpvp.kit.Kit;
import com.apexpvp.kit.KitLayoutService;
import com.apexpvp.rank.EloCalculator;
import com.apexpvp.rank.Tier;
import com.apexpvp.storage.KitRating;
import com.apexpvp.storage.MatchRecord;
import com.apexpvp.storage.ProfileData;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.bukkit.*;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.scheduler.BukkitTask;

/**
 * Drives every match through COUNTDOWN → FIGHTING → ROUND_RESET → (COUNTDOWN | ENDING) (spec section 10), keeps the final
 * inventories for /inv, and flushes stats and rating changes to storage exactly once per match.
 */
public final class MatchManager {
    private static final Title.Times FAST = Title.Times.times(Duration.ZERO, Duration.ofMillis(900), Duration.ofMillis(150));
    private static final Title.Times SLOW = Title.Times.times(Duration.ofMillis(100), Duration.ofMillis(2200), Duration.ofMillis(400));

    private final ApexPvP plugin;
    private final Map<Long, Match> matches = new LinkedHashMap<>();
    private final AtomicLong ids = new AtomicLong();
    private final Map<UUID, InventorySnapshot> lastInventory = new HashMap<>();
    private final LinkedHashMap<Long, List<InventorySnapshot>> byMatch = new LinkedHashMap<>(16, 0.75f, false) {
        @Override protected boolean removeEldestEntry(Map.Entry<Long, List<InventorySnapshot>> e) { return size() > 200; }
    };
    private BukkitTask ticker;

    public MatchManager(ApexPvP plugin) { this.plugin = plugin; }

    public void start() {
        ticker = Bukkit.getScheduler().runTaskTimer(plugin, this::secondTick, 20L, 20L);
    }

    public Collection<Match> active() { return Collections.unmodifiableCollection(matches.values()); }

    public Match get(long id) { return matches.get(id); }

    public int fighting(Kit kit) {
        int n = 0;
        for (Match m : matches.values()) if (m.kit == kit) n += m.participants.size();
        return n;
    }

    public int playersInMatches() {
        int n = 0;
        for (Match m : matches.values()) for (Participant p : m.participants.values()) if (!p.left) n++;
        return n;
    }

    // ------------------------------------------------------------------ creation

    /** Starts a match. Returns null on success or a message key describing why it could not start. */
    public String start(MatchType type, Kit kit, List<List<ApexPlayer>> sides, MatchFormat format, String preferredArena) {
        if (sides.size() < 2) return "match.not-enough-players";
        for (List<ApexPlayer> side : sides) for (ApexPlayer ap : side) {
            Player p = ap.player();
            if (p == null || !p.isOnline()) return "match.player-offline";
            if (ap.inMatch() && ap.match().state != MatchState.ENDING && ap.match().state != MatchState.FINISHED) return "match.player-busy";
            if (plugin.practice() != null && plugin.practice().isPracticing(ap.uuid())) return "match.player-busy";
        }
        Arena arena = plugin.arenas().reserve(kit, preferredArena);
        if (arena == null) return "match.no-arena";
        World world = Bukkit.getWorld(arena.worldName);
        if (world == null) { plugin.arenas().release(arena); return "match.no-arena"; }
        Match m = new Match(ids.incrementAndGet(), type, kit, arena, world, format);
        for (int i = 0; i < sides.size(); i++) {
            Team t = new Team(i);
            for (ApexPlayer ap : sides.get(i)) {
                Participant part = new Participant(ap.uuid(), ap.name(), t, ap.profile());
                if (type.ranked()) part.eloBefore = part.eloAfter = ap.profile().rating(kit.id, plugin.cfg().defaultElo).elo;
                t.members.add(part);
                m.participants.put(ap.uuid(), part);
            }
            m.teams.add(t);
        }
        arena.match(m);
        matches.put(m.id, m);
        if (plugin.cfg().pinChunks) ChunkPinner.pin(plugin, world, arena);
        for (Participant part : m.participants.values()) {
            ApexPlayer ap = plugin.profiles().get(part.uuid);
            if (ap.inMatch()) ap.match(null, null); // leaving a finished match's end screen for a rematch
            plugin.queues().leave(ap, false);
            plugin.duels().clearRequests(ap.uuid());
            if (ap.spectating() != null) removeSpectator(ap, false);
            ap.match(m, part);
            ap.state(PlayerState.MATCH);
            ap.lastKit = kit.id;
            Player p = ap.player();
            p.closeInventory();
            p.closeDialog();
            plugin.messages().send(p, "match.found", Messages.p("kit", plain(kit.displayName)), Messages.mini("kitname", kit.displayName),
                Messages.p("opponents", opponentsOf(m, part)), Messages.p("arena", arena.name), Messages.p("format", format.name()),
                Messages.p("type", type.pretty));
        }
        beginRound(m);
        return null;
    }

    private static String plain(String mini) { return net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(Messages.mm(mini)); }

    private String opponentsOf(Match m, Participant me) {
        StringBuilder sb = new StringBuilder();
        for (Participant o : m.participants.values()) if (o.team != me.team) { if (sb.length() > 0) sb.append(", "); sb.append(o.name); }
        return sb.length() == 0 ? "-" : sb.toString();
    }

    // ------------------------------------------------------------------ rounds

    private void beginRound(Match m) {
        m.round++;
        m.state = MatchState.COUNTDOWN;
        m.countdown = plugin.cfg().countdownSeconds;
        m.winner = null;
        for (Team t : m.teams) {
            for (int i = 0; i < t.members.size(); i++) {
                Participant part = t.members.get(i);
                part.resetRound();
                if (part.left) continue;
                Player p = Bukkit.getPlayer(part.uuid);
                ApexPlayer ap = plugin.profiles().get(part.uuid);
                if (p == null || ap == null) continue;
                Location spawn = m.arena.spawnFor(m.world, t.index, m.teams.size());
                if (t.members.size() > 1) spawn.add(offset(i), 0, offset(i + 7));
                p.teleport(spawn);
                p.setGameMode(GameMode.SURVIVAL);
                p.setInvulnerable(false);
                p.setFlying(false);
                p.setAllowFlight(false);
                plugin.layouts().apply(p, ap, m.kit);
                part.lastHealth = p.getHealth();
                ap.hpDirty = true;
                ap.sidebarDirty = true;
            }
        }
        plugin.lobby().refreshVisibilityForMatch(m);
        String roundLabel = m.format == MatchFormat.BO1 ? "" : "Round " + m.round;
        countdownTick(m, roundLabel);
        m.countdownTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> countdownTick(m, roundLabel), 20L, 20L);
    }

    private static double offset(int i) { return ((i * 37) % 5 - 2) * 0.8; }

    private void countdownTick(Match m, String roundLabel) {
        if (m.state != MatchState.COUNTDOWN) { cancelCountdown(m); return; }
        if (m.countdown <= 0) {
            cancelCountdown(m);
            m.state = MatchState.FIGHTING;
            m.roundStartedAt = System.currentTimeMillis();
            forAll(m, (p, ap) -> {
                p.showTitle(Title.title(plugin.messages().get("match.fight-title"), Component.text(roundLabel), FAST));
                if (ap.settings().sounds) p.playSound(p.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 0.6f, 1.4f);
                ap.sidebarDirty = true;
            });
            return;
        }
        int n = m.countdown--;
        forAll(m, (p, ap) -> {
            p.showTitle(Title.title(plugin.messages().get("match.countdown-title", Messages.p("seconds", n)),
                plugin.messages().get("match.countdown-subtitle", Messages.p("round", roundLabel), Messages.p("score", m.score())), FAST));
            if (ap.settings().sounds) p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 1f, 1f + (3 - Math.min(3, n)) * 0.2f);
        });
    }

    private void cancelCountdown(Match m) {
        if (m.countdownTask != null) { m.countdownTask.cancel(); m.countdownTask = null; }
    }

    private interface PerPlayer { void run(Player p, ApexPlayer ap); }

    private void forAll(Match m, PerPlayer f) {
        for (Participant part : m.participants.values()) {
            if (part.left) continue;
            Player p = Bukkit.getPlayer(part.uuid);
            ApexPlayer ap = plugin.profiles().get(part.uuid);
            if (p != null && ap != null) f.run(p, ap);
        }
        for (UUID s : m.spectators) {
            Player p = Bukkit.getPlayer(s);
            ApexPlayer ap = plugin.profiles().get(s);
            if (p != null && ap != null) f.run(p, ap);
        }
    }

    /** A fighter is out for this round (lethal damage, void, boxing hits, leaving). */
    public void eliminate(Match m, Participant victim, Participant killer, String cause) {
        if (m.state != MatchState.FIGHTING || !victim.alive) return;
        victim.alive = false;
        victim.deaths++;
        if (killer != null && killer != victim) killer.kills++;
        Player vp = Bukkit.getPlayer(victim.uuid);
        Location where = vp != null ? vp.getLocation() : m.arena.center(m.world);
        if (vp != null) snapshotInventory(m, victim, vp);
        String killerName = killer == null ? "" : killer.name;
        double killerHp = 0;
        if (killer != null) {
            Player kp = Bukkit.getPlayer(killer.uuid);
            if (kp != null) killerHp = kp.getHealth() + kp.getAbsorptionAmount();
        }
        String hp = String.format(Locale.ROOT, "%.1f", killerHp / 2.0);
        double kh = killerHp;
        forAll(m, (p, ap) -> {
            if (killer != null) plugin.messages().send(p, "match.killed", Messages.p("victim", victim.name), Messages.p("killer", killerName), Messages.p("hearts", hp), Messages.p("cause", cause));
            else plugin.messages().send(p, "match.died", Messages.p("victim", victim.name), Messages.p("cause", cause));
            if (ap.settings().killEffects) plugin.display().killEffect(p, where);
        });
        if (vp != null && !victim.left) {
            KitLayoutService.resetVitals(vp);
            vp.getInventory().clear();
            for (PotionEffect e : vp.getActivePotionEffects()) vp.removePotionEffect(e.getType());
            vp.setGameMode(GameMode.SPECTATOR);
            vp.teleport(m.arena.center(m.world));
        }
        if (killer != null && kh >= 0) {
            Player kp = Bukkit.getPlayer(killer.uuid);
            ApexPlayer kap = plugin.profiles().get(killer.uuid);
            if (kp != null && kap != null && kap.settings().sounds) kp.playSound(kp.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.7f, 1.6f);
        }
        List<Team> alive = m.aliveTeams();
        if (alive.size() <= 1) endRound(m, alive.isEmpty() ? null : alive.get(0));
    }

    private void snapshotInventory(Match m, Participant part, Player p) {
        ItemStack[] c = com.apexpvp.kit.KitRegistry.capture(p.getInventory());
        List<String> effects = new ArrayList<>();
        for (PotionEffect e : p.getActivePotionEffects()) {
            effects.add(e.getType().getKey().getKey().replace('_', ' ') + " " + (e.getAmplifier() + 1) + (e.isInfinite() ? "" : " (" + e.getDuration() / 20 + "s)"));
        }
        InventorySnapshot s = new InventorySnapshot(part.uuid, part.name, m.id, m.kit.displayName, c, p.getHealth() + p.getAbsorptionAmount(), p.getFoodLevel(),
            effects, part, System.currentTimeMillis());
        lastInventory.put(part.uuid, s);
        List<InventorySnapshot> list = byMatch.computeIfAbsent(m.id, k -> new ArrayList<>());
        list.removeIf(x -> x.owner().equals(part.uuid));
        list.add(s);
    }

    private void endRound(Match m, Team winner) {
        if (m.state != MatchState.FIGHTING) return;
        m.state = MatchState.ROUND_RESET;
        m.roundEndedAt = System.currentTimeMillis();
        m.winner = winner;
        if (winner != null) {
            winner.roundWins++;
            for (Participant p : winner.members) p.roundsWon++;
        }
        boolean decided = winner != null && winner.roundWins >= m.format.winsNeeded;
        boolean timeUp = m.elapsedMillis() > plugin.cfg().maxMatchMinutes * 60_000L;
        String winnerName = winner == null ? "Nobody" : winner.names();
        forAll(m, (p, ap) -> {
            Participant me = m.participant(p.getUniqueId());
            if (me != null && me.alive && !me.left) snapshotInventory(m, me, p);
            if (!decided) {
                p.showTitle(Title.title(plugin.messages().get("match.round-won-title", Messages.p("winner", winnerName)),
                    plugin.messages().get("match.round-won-subtitle", Messages.p("score", m.score())), SLOW));
            }
            ap.sidebarDirty = true;
        });
        // Park everyone safely while the arena restores.
        for (Participant part : m.participants.values()) {
            if (part.left) continue;
            Player p = Bukkit.getPlayer(part.uuid);
            if (p == null) continue;
            p.getInventory().clear();
            p.setItemOnCursor(null);
            KitLayoutService.resetVitals(p);
            for (PotionEffect e : p.getActivePotionEffects()) p.removePotionEffect(e.getType());
            if (part.alive) {
                p.setGameMode(GameMode.ADVENTURE);
                p.setAllowFlight(true);
                p.setFlying(true);
            }
            p.setInvulnerable(true);
            p.closeInventory();
        }
        resetArena(m, () -> {
            Team decidedTeam = null;
            for (Team t : m.teams) if (t.roundWins >= m.format.winsNeeded) decidedTeam = t;
            List<Team> connected = m.connectedTeams();
            if (decidedTeam != null) { endMatch(m, decidedTeam, "won"); return; }
            if (connected.size() <= 1) { endMatch(m, connected.isEmpty() ? null : connected.get(0), "forfeit"); return; }
            if (timeUp) { endMatch(m, leader(m), "time limit"); return; }
            long wait = Math.max(0, plugin.cfg().roundEndSeconds * 1000L - (System.currentTimeMillis() - m.roundEndedAt));
            Bukkit.getScheduler().runTaskLater(plugin, () -> { if (matches.containsKey(m.id) && m.state == MatchState.ROUND_RESET) beginRound(m); }, Math.max(1, wait / 50));
        });
    }

    private static Team leader(Match m) {
        Team best = null;
        boolean tie = false;
        for (Team t : m.teams) {
            if (best == null || t.roundWins > best.roundWins) { best = t; tie = false; }
            else if (t.roundWins == best.roundWins) tie = true;
        }
        return tie ? null : best;
    }

    /** Sweeps entities, then restores the snapshot tick by tick. */
    private void resetArena(Match m, Runnable then) {
        m.resetting = true;
        m.clean = false;
        sweep(m);
        plugin.jobs().add(new ArenaResetter(m.world, m.arena, m.snapshot, plugin.cfg().resetBlocksPerTick, () -> {
            sweep(m);
            m.resetting = false;
            m.clean = true;
            then.run();
        }));
    }

    private void sweep(Match m) {
        for (Entity e : m.world.getNearbyEntities(m.arena.box())) {
            if (e instanceof Player) continue;
            e.remove();
        }
    }

    // ------------------------------------------------------------------ ending

    private void endMatch(Match m, Team winner, String reason) {
        if (m.state == MatchState.ENDING || m.state == MatchState.FINISHED) return;
        cancelCountdown(m);
        boolean abrupt = m.state == MatchState.FIGHTING || m.state == MatchState.COUNTDOWN;
        m.state = MatchState.ENDING;
        m.winner = winner;
        m.endReason = reason;
        long now = System.currentTimeMillis();

        // Rating change: once per match, only for ranked 1v1 queue matches.
        EloCalculator.Result elo = null;
        if (m.ranked() && m.isOneVsOne() && winner != null) {
            Participant w = winner.members.get(0), l = m.opponentOf(w);
            KitRating wr = w.profile.rating(m.kit.id, plugin.cfg().defaultElo), lr = l.profile.rating(m.kit.id, plugin.cfg().defaultElo);
            elo = plugin.ranks().calculator().apply(wr.rating(), lr.rating());
            w.eloBefore = wr.elo; l.eloBefore = lr.elo;
            wr.apply(elo.winner()); lr.apply(elo.loser());
            wr.wins++; lr.losses++;
            wr.lastPlayed = lr.lastPlayed = now;
            w.eloAfter = wr.elo; l.eloAfter = lr.elo;
            m.eloChange = elo.winnerDelta();
        }

        List<ProfileData> snapshots = new ArrayList<>();
        List<String> winners = new ArrayList<>(), losers = new ArrayList<>();
        for (Participant p : m.participants.values()) {
            ProfileData pd = p.profile;
            pd.matches++;
            pd.kills += p.kills;
            pd.deaths += p.deaths;
            if (winner != null && p.team == winner) {
                pd.wins++;
                pd.streak++;
                pd.bestStreak = Math.max(pd.bestStreak, pd.streak);
                winners.add(p.name);
            } else if (winner != null) {
                pd.losses++;
                pd.streak = 0;
                losers.add(p.name);
            } else {
                losers.add(p.name);
            }
            snapshots.add(pd.snapshot());
        }
        plugin.storage().saveMatch(new MatchRecord(m.kit.id, m.ranked(), m.format.name(), winners, losers, m.score(), m.eloChange,
            now - m.createdAt, now, snapshots)).whenComplete((v, t) -> Bukkit.getScheduler().runTask(plugin, () -> {
                for (Participant p : m.participants.values()) if (p.left) plugin.profiles().release(p.uuid);
            }));

        EloCalculator.Result finalElo = elo;
        String winnerName = winner == null ? "Nobody" : winner.names();
        for (Participant part : m.participants.values()) {
            if (part.left) continue;
            Player p = Bukkit.getPlayer(part.uuid);
            ApexPlayer ap = plugin.profiles().get(part.uuid);
            if (p == null || ap == null) continue;
            boolean won = winner != null && part.team == winner;
            String key = winner == null ? "match.draw-title" : won ? "match.victory-title" : "match.defeat-title";
            p.showTitle(Title.title(plugin.messages().get(key), plugin.messages().get("match.end-subtitle", Messages.p("winner", winnerName), Messages.p("score", m.score())), SLOW));
            if (ap.settings().sounds) p.playSound(p.getLocation(), won ? Sound.UI_TOAST_CHALLENGE_COMPLETE : Sound.ENTITY_WITHER_DEATH, 0.5f, won ? 1.2f : 1.6f);
            plugin.messages().send(p, "match.summary", Messages.p("winner", winnerName), Messages.p("score", m.score()), Messages.p("reason", reason),
                Messages.p("kit", plain(m.kit.displayName)), Messages.p("duration", formatDuration(now - m.createdAt)));
            if (finalElo != null) {
                int delta = part.eloAfter - part.eloBefore;
                Tier tier = Tier.of(part.eloAfter);
                plugin.messages().send(p, delta >= 0 ? "rank.elo-gain" : "rank.elo-loss", Messages.p("delta", Math.abs(delta)),
                    Messages.p("elo", part.eloAfter), Messages.mini("tier", tier.mini()));
                if (won && finalElo.winnerPromoted()) plugin.messages().send(p, "rank.promoted", Messages.mini("tier", tier.mini()));
                if (!won && finalElo.loserDemoted()) plugin.messages().send(p, "rank.demoted", Messages.mini("tier", tier.mini()));
                if (!won && finalElo.shieldUsed()) plugin.messages().send(p, "rank.shield-used", Messages.p("left", part.profile.rating(m.kit.id, 0).shield));
            }
            if (m.isOneVsOne()) {
                Participant opp = m.opponentOf(part);
                ap.rematchOpponent = opp.uuid;
                ap.rematchKit = m.kit.id;
                ap.rematchFormat = m.format.name();
                ap.rematchRanked = m.ranked();
                ap.rematchUntil = now + plugin.cfg().rematchSeconds * 1000L;
            }
            ap.lastMatchId = m.id;
            ap.sidebarDirty = true;
            p.setInvulnerable(true);
        }
        for (UUID s : m.spectators) {
            Player p = Bukkit.getPlayer(s);
            if (p != null) p.showTitle(Title.title(plugin.messages().get("match.spectator-end-title", Messages.p("winner", winnerName)), Component.text(m.score()), SLOW));
        }
        // Match-end dialog shortly after the title so the click doesn't get swallowed.
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            for (Participant part : m.participants.values()) {
                if (part.left) continue;
                Player p = Bukkit.getPlayer(part.uuid);
                ApexPlayer ap = plugin.profiles().get(part.uuid);
                if (p == null || ap == null || ap.match() != m) continue;
                if (ap.settings().autoRematchPrompt) plugin.dialogs().matchEnd(p, m);
                else plugin.messages().send(p, "match.end-dialog-hint");
            }
        }, 30L);
        m.finishDue = false;
        Bukkit.getScheduler().runTaskLater(plugin, () -> { m.finishDue = true; tryFinish(m); }, 60L);
        if (abrupt || !m.clean) {
            if (!m.resetting) resetArena(m, () -> tryFinish(m));
        }
    }

    private void tryFinish(Match m) {
        if (m.state != MatchState.ENDING || !m.finishDue || !m.clean) return;
        finish(m);
    }

    private void finish(Match m) {
        m.state = MatchState.FINISHED;
        matches.remove(m.id);
        for (Participant part : m.participants.values()) {
            ApexPlayer ap = plugin.profiles().get(part.uuid);
            if (ap == null || ap.match() != m) continue; // already left or moved on to a rematch
            ap.match(null, null);
            Player p = ap.player();
            if (p != null) {
                p.setInvulnerable(false);
                plugin.lobby().send(p, ap);
            }
        }
        for (UUID s : new ArrayList<>(m.spectators)) {
            ApexPlayer ap = plugin.profiles().get(s);
            if (ap != null) removeSpectator(ap, true);
        }
        m.spectators.clear();
        if (plugin.cfg().pinChunks) ChunkPinner.unpin(plugin, m.world, m.arena);
        plugin.arenas().release(m.arena);
        plugin.queues().arenaFreed();
    }

    public static String formatDuration(long ms) {
        long s = ms / 1000;
        return String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60);
    }

    // ------------------------------------------------------------------ leaving

    /** Quit, /leave or /hub while in a match: counts as an elimination; a team with nobody left forfeits. */
    public void leave(ApexPlayer ap, boolean quitting) {
        Match m = ap.match();
        Participant part = ap.participant();
        if (m == null || part == null) return;
        if (m.state == MatchState.ENDING || m.state == MatchState.FINISHED) {
            ap.match(null, null);
            Player p = ap.player();
            if (!quitting && p != null) { p.setInvulnerable(false); plugin.lobby().send(p, ap); }
            return;
        }
        Participant killer = recentAttacker(m, part);
        if (m.state == MatchState.FIGHTING && part.alive) eliminate(m, part, killer, "left the match");
        part.left = true;
        part.alive = false;
        ap.match(null, null);
        if (quitting) plugin.profiles().retain(part.profile);
        Player p = ap.player();
        if (!quitting && p != null) { p.setInvulnerable(false); plugin.lobby().send(p, ap); }
        List<Team> connected = m.connectedTeams();
        if (connected.size() <= 1 && m.state != MatchState.ENDING && m.state != MatchState.FINISHED) {
            Team w = connected.isEmpty() ? null : connected.get(0);
            if (w != null) w.roundWins = Math.max(w.roundWins, m.format.winsNeeded);
            // While a reset is running its callback sees the decided score and ends the match itself.
            if (!(m.state == MatchState.ROUND_RESET && m.resetting)) endMatch(m, w, "forfeit");
        }
    }

    public Participant recentAttacker(Match m, Participant victim) {
        if (victim.lastAttacker == null || System.currentTimeMillis() - victim.lastAttackedAt > 15_000) return null;
        return m.participant(victim.lastAttacker);
    }

    // ------------------------------------------------------------------ spectators

    public void addSpectator(ApexPlayer ap, Match m) {
        Player p = ap.player();
        if (p == null) return;
        plugin.queues().leave(ap, false);
        if (ap.spectating() != null) removeSpectator(ap, false);
        m.spectators.add(ap.uuid());
        ap.spectating(m);
        ap.state(PlayerState.SPECTATING);
        p.getInventory().clear();
        p.setGameMode(GameMode.SPECTATOR);
        p.teleport(m.arena.center(m.world));
        ap.sidebarDirty = true;
        plugin.messages().send(p, "spectate.now", Messages.p("match", m.title()), Messages.p("kit", plain(m.kit.displayName)));
        for (Participant part : m.participants.values()) {
            Player fp = Bukkit.getPlayer(part.uuid);
            ApexPlayer fap = plugin.profiles().get(part.uuid);
            if (fp != null && fap != null && fap.settings().sounds) plugin.messages().send(fp, "spectate.joined", Messages.p("player", p.getName()));
        }
    }

    public void removeSpectator(ApexPlayer ap, boolean toLobby) {
        Match m = ap.spectating();
        if (m != null) m.spectators.remove(ap.uuid());
        ap.spectating(null);
        Player p = ap.player();
        if (toLobby && p != null) plugin.lobby().send(p, ap);
    }

    // ------------------------------------------------------------------ periodic

    private void secondTick() {
        long now = System.currentTimeMillis();
        for (Match m : matches.values()) { // main-thread task: endRound below never modifies the map
            for (Participant part : m.participants.values()) {
                ApexPlayer ap = plugin.profiles().get(part.uuid);
                if (ap != null) ap.sidebarDirty = true;
                if (part.combo > 0 && now - part.lastComboHitAt > 3000) part.combo = 0;
            }
            for (UUID s : m.spectators) { ApexPlayer ap = plugin.profiles().get(s); if (ap != null) ap.sidebarDirty = true; }
            if (m.state == MatchState.FIGHTING && m.elapsedMillis() > plugin.cfg().maxMatchMinutes * 60_000L) {
                Team best = null;
                double bestHp = -1;
                boolean tie = false;
                for (Team t : m.teams) {
                    double h = t.health();
                    if (h > bestHp) { best = t; bestHp = h; tie = false; } else if (h == bestHp) tie = true;
                }
                forAll(m, (p, ap) -> plugin.messages().send(p, "match.time-limit"));
                endRound(m, tie ? null : best);
            }
        }
    }

    // ------------------------------------------------------------------ inventories

    public InventorySnapshot inventory(UUID owner) { return lastInventory.get(owner); }

    public List<InventorySnapshot> inventories(long matchId) {
        List<InventorySnapshot> l = byMatch.get(matchId);
        return l == null ? List.of() : List.copyOf(l);
    }

    public void forget(UUID owner) { lastInventory.remove(owner); }

    /** Ends everything immediately (plugin disable): arenas are restored synchronously, nobody gets stats. */
    public void shutdown() {
        if (ticker != null) ticker.cancel();
        for (Match m : new ArrayList<>(matches.values())) {
            cancelCountdown(m);
            m.state = MatchState.FINISHED;
            sweep(m);
            new ArenaResetter(m.world, m.arena, m.snapshot, Integer.MAX_VALUE, () -> {}).cancelled();
            for (Participant part : m.participants.values()) {
                ApexPlayer ap = plugin.profiles().get(part.uuid);
                Player p = Bukkit.getPlayer(part.uuid);
                if (ap != null) ap.match(null, null);
                if (p != null) { p.setInvulnerable(false); plugin.lobby().send(p, ap); }
            }
            for (UUID s : m.spectators) {
                ApexPlayer ap = plugin.profiles().get(s);
                Player p = Bukkit.getPlayer(s);
                if (ap != null) ap.spectating(null);
                if (p != null) plugin.lobby().send(p, ap);
            }
            if (plugin.cfg().pinChunks) ChunkPinner.unpin(plugin, m.world, m.arena);
            plugin.arenas().release(m.arena);
        }
        matches.clear();
    }

    /** Admin: end a match now as a draw. */
    public void forceEnd(Match m) {
        if (m.state == MatchState.ENDING || m.state == MatchState.FINISHED) return;
        endMatch(m, null, "ended by staff");
    }
}
