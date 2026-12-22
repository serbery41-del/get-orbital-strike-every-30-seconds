package dev.arena.homebase.bots;

import dev.arena.homebase.HomebasePlugin;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/**
 * Drives VexBot (by Vortexal2, https://modrinth.com/plugin/vexbot) when it is installed next to Homebase.
 * VexBot is All Rights Reserved, so Homebase never bundles or links it: it only runs VexBot's own documented
 * console commands (spawn, team massspawn, difficulty, follow, attack, goto, kill). VexBot bots are real players,
 * so Homebase can also put gear or a kit on them. Without VexBot every call returns false and Homebase's own
 * Mannequin bots are used instead.
 */
public final class VexBridge {
    private final HomebasePlugin hb;
    /** Set by Combat › VexBot bots. */
    public boolean enabled;
    public String hardPreset = "hard";
    private final Set<String> bots = new LinkedHashSet<>();
    private final Set<String> teams = new LinkedHashSet<>();
    private final Map<String, UUID> owners = new HashMap<>();

    public VexBridge(HomebasePlugin hb) { this.hb = hb; }

    public static boolean installed() {
        Plugin p = Bukkit.getPluginManager().getPlugin("VexBot");
        return p != null && p.isEnabled();
    }
    /** VexBot is installed and the admin switched the bridge on. */
    public boolean active() { return enabled && installed(); }
    public String version() { Plugin p = Bukkit.getPluginManager().getPlugin("VexBot"); return p == null ? "not installed" : p.getPluginMeta().getVersion(); }
    public Set<String> names() { return Collections.unmodifiableSet(bots); }
    public int count() { bots.removeIf(n -> Bukkit.getPlayerExact(n) == null && !pending.contains(n)); return bots.size(); }
    private final Set<String> pending = new HashSet<>();

    /** Runs "vexbot <args>" as the console. Returns false if VexBot isn't active or the command failed. */
    public boolean run(String args) {
        if (!active()) return false;
        try { return Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "vexbot " + args); }
        catch (Exception e) { hb.getLogger().warning("VexBot command failed (vexbot " + args + "): " + e); return false; }
    }

    public String preset(Bot.Tier t) { return switch (t) { case EASY -> "easy"; case NORMAL -> "medium"; case HARD -> hardPreset; }; }

    /** A valid, unused player name (VexBot bots are players, so names must be 3-16 of [A-Za-z0-9_]). */
    public static String name(String wanted) { return name(wanted, x -> false); }
    private static String name(String wanted, java.util.function.Predicate<String> taken) {
        String n = wanted == null ? "" : wanted.replaceAll("[^A-Za-z0-9_]", "");
        if (n.length() < 3) n = "Bot" + n;
        if (n.length() > 16) n = n.substring(0, 16);
        String base = n.substring(0, Math.min(12, n.length()));
        while (Bukkit.getPlayerExact(n) != null || taken.test(n)) n = base + ThreadLocalRandom.current().nextInt(1000);
        return n;
    }
    private static String pos(Location l) { return String.format(Locale.ROOT, "%.1f %.1f %.1f", l.getX(), l.getY(), l.getZ()); }

    /**
     * Spawns one VexBot bot, then (once it has joined) gives it Homebase gear for the archetype, sets its difficulty
     * and makes it follow the owner. Returns the bot's name, or null if VexBot isn't active.
     */
    public String spawn(String wanted, Location at, Bot.Arch arch, Bot.Tier tier, UUID owner) {
        if (!active()) return null;
        String n = name(wanted, bots::contains);
        if (!run("spawn " + n + " " + pos(at))) return null;
        bots.add(n); pending.add(n);
        if (owner != null) owners.put(n, owner);
        Bukkit.getScheduler().runTaskLater(hb, () -> {
            pending.remove(n);
            Player bot = Bukkit.getPlayerExact(n);
            if (bot == null) return;
            if (arch != null) {
                hb.bots.equip(bot.getEquipment(), arch, tier);
                if (hb.bots.dresser != null) hb.bots.dresser.accept(arch, bot.getEquipment());
            }
            run("difficulty player " + n + " preset " + preset(tier));
            Player o = owner == null ? null : Bukkit.getPlayer(owner);
            if (o != null) run("follow " + n + " " + o.getName());
        }, 10L);
        return n;
    }

    /** A VexBot team army: create, mass-spawn with random gear, set difficulty and follow the owner in a circle. */
    public boolean army(String team, int count, Location at, Bot.Tier tier, Player owner) {
        if (!active()) return false;
        String t = team.replaceAll("[^A-Za-z0-9_\\-]", "");
        if (t.isEmpty()) t = "army";
        run("team create " + t);
        if (!run("team " + t + " massspawn " + count + " randomgear " + pos(at))) return false;
        teams.add(t);
        run("team " + t + " difficulty preset " + preset(tier));
        if (owner != null) run("team " + t + " follow " + owner.getName() + " circle 10");
        return true;
    }

    public void follow(String bot, Player p) { run("follow " + bot + " " + p.getName()); }
    public void attack(Player target, String bot) { run("attack " + target.getName() + " " + bot); }
    public void stop(String bot) { run("attack stop " + bot); }
    public void walk(String bot, Location to) { run("goto " + bot + " " + pos(to)); }
    /** Makes an unowned bot this player's bot (when they order it around). */
    public void claim(String bot, UUID owner) { owners.put(bot, owner); }
    public UUID owner(String bot) { return owners.get(bot); }
    public List<String> ownedBy(UUID owner) { List<String> l = new ArrayList<>(); owners.forEach((b, o) -> { if (o.equals(owner)) l.add(b); }); return l; }
    public boolean isVexBot(Player p) { return p != null && bots.contains(p.getName()); }

    public void kill(String bot) { run("kill " + bot); bots.remove(bot); owners.remove(bot); pending.remove(bot); }

    /** Removes every VexBot bot and team Homebase created. Returns how many bots were asked to leave. */
    public int killAll() {
        int n = bots.size();
        for (String b : new ArrayList<>(bots)) run("kill " + b);
        for (String t : teams) run("team delete " + t + " confirm");
        bots.clear(); teams.clear(); owners.clear(); pending.clear();
        return n;
    }
}
