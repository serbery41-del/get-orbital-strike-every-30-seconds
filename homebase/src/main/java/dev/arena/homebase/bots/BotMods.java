package dev.arena.homebase.bots;

import dev.arena.homebase.core.*;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

/** Panel switches for bots. Armies need Practice bots on as well (they share the same AI and limits). */
public final class BotMods {
    private BotMods() {}

    static Bot.Arch arch(String s) {
        try { return Bot.Arch.valueOf(s.toUpperCase(Locale.ROOT)); }
        catch (IllegalArgumentException e) { throw new IllegalArgumentException("Archetypes: stacked, archer, mace, spear, slayer, null, clown"); }
    }
    static Bot.Tier tier(String s) {
        try { return Bot.Tier.valueOf(s.toUpperCase(Locale.ROOT)); }
        catch (IllegalArgumentException e) { throw new IllegalArgumentException("Tiers: easy, normal, hard"); }
    }
    static String nice(Bot.Arch a) { String s = a.name().toLowerCase(Locale.ROOT); return Character.toUpperCase(s.charAt(0)) + s.substring(1); }

    /** Display name for a new bot: NULL get scrambled NULL names, the first of a clown army is its commander. */
    static String botName(Bot.Arch a, int index) {
        return switch (a) {
            case NULL -> Names.nullName();
            case CLOWN -> index == 0 ? Names.clownCommander() : "Clown Soldier #" + index;
            default -> index < 0 ? nice(a) + " Bot" : nice(a) + " #" + (index + 1);
        };
    }

    /** Largest army this host can take right now: config cap, cores, free memory, current MSPT and the global bot limit. */
    public static int hostCap(int configCap, int globalMax, int current) {
        Runtime rt = Runtime.getRuntime();
        long freeMb = (rt.maxMemory() - (rt.totalMemory() - rt.freeMemory())) / 1048576;
        int byCores = rt.availableProcessors() * 15;
        int byMem = (int) Math.max(0, freeMb / 24);
        return Math.max(0, Math.min(Math.min(configCap, globalMax - current), Math.min(byCores, byMem)));
    }

    public static class Bots extends Mod {
        @Override protected void onStart() {
            hb.bots.maxBots = i("max_bots");
            hb.bots.budgetMs = i("budget_ms");
            command("bot", "homebase.admin", this::bot);
        }
        @Override protected void onStop() { hb.bots.removeAll(); }

        private void bot(CommandSender s, String[] a) {
            String sub = a.length == 0 ? "help" : a[0].toLowerCase(Locale.ROOT);
            switch (sub) {
                case "spawn" -> {
                    Player p = Ui.player(s);
                    Bot.Arch arch = a.length > 1 ? arch(a[1]) : Bot.Arch.STACKED;
                    Bot.Tier tier = a.length > 2 ? tier(a[2]) : Bot.Tier.NORMAL;
                    String name = a.length > 3 ? a[3] : botName(arch, -1);
                    if (hb.vex.active() && arch == Bot.Arch.NULL) {
                        hb.vex.nulls(front(p, 3), 1, p.getUniqueId(), false, names -> { if (names.isEmpty()) Ui.err(s, "VexBot couldn't open a Null portal here."); });
                        return;
                    }
                    if (hb.vex.active()) {
                        String n = hb.vex.spawn(name.replace(" ", ""), front(p, 3), arch, tier, null);
                        if (n != null) { Ui.ok(s, "VexBot bot " + n + " joined (" + hb.vex.preset(tier) + ", " + arch.name().toLowerCase(Locale.ROOT) + " gear)."); return; }
                    }
                    hb.bots.spawn(front(p, 3), arch, tier, null, null, name);
                    Ui.ok(s, "Spawned " + tier.name().toLowerCase(Locale.ROOT) + " " + arch.name().toLowerCase(Locale.ROOT) + " bot. It fights anyone in survival nearby.");
                }
                case "trader" -> { Player p = Ui.player(s); hb.bots.spawn(front(p, 2), Bot.Arch.TRADER, Bot.Tier.NORMAL, null, null, "Unstable Trader"); Ui.ok(s, "Trader spawned; right-click to trade."); }
                case "army" -> army(s, a);
                case "walk" -> {
                    Player p = Ui.player(s);
                    Location to;
                    if (a.length >= 3) to = new Location(p.getWorld(), Double.parseDouble(a[1]), p.getLocation().getY(), Double.parseDouble(a[2]));
                    else { Block b = p.getTargetBlockExact(96); to = b == null ? p.getLocation() : b.getLocation().add(0.5, 1, 0.5); }
                    List<Bot> mine = squad(p);
                    List<String> vex = vexSquad(p);
                    if (mine.isEmpty() && vex.isEmpty()) throw new IllegalStateException("No bots nearby. /bot spawn first.");
                    for (String vb : vex) hb.vex.walk(vb, to);
                    int n = 0;
                    for (Bot b : mine) { b.walkTo = to.clone().add((n % 5) - 2, 0, (n / 5) % 5 - 2); b.follow = false; b.target = null; n++; }
                    Ui.ok(s, (n + vex.size()) + " bot(s) walking to " + to.getBlockX() + ", " + to.getBlockZ());
                }
                case "follow" -> {
                    Player p = Ui.player(s);
                    List<Bot> mine = squad(p);
                    List<String> vex = vexSquad(p);
                    for (String vb : vex) hb.vex.follow(vb, p);
                    for (Bot b : mine) { b.follow = true; b.walkTo = null; b.stay = false; if (p.equals(b.target)) b.target = null; }
                    Ui.ok(s, (mine.size() + vex.size()) + " bot(s) following you.");
                }
                case "stay" -> {
                    Player p = Ui.player(s);
                    List<Bot> mine = squad(p);
                    List<String> vex = vexSquad(p);
                    for (String vb : vex) { Player bot = Bukkit.getPlayerExact(vb); hb.vex.walk(vb, bot == null ? p.getLocation() : bot.getLocation()); }
                    for (Bot b : mine) { b.follow = false; b.walkTo = null; b.stay = true; if (p.equals(b.target)) b.target = null; }
                    Ui.ok(s, (mine.size() + vex.size()) + " bot(s) holding position.");
                }
                case "list" -> {
                    Map<String, Integer> by = new TreeMap<>();
                    for (Bot b : hb.bots.all()) by.merge(b.arch.name().toLowerCase(Locale.ROOT) + "/" + b.tier.name().toLowerCase(Locale.ROOT) + (b.team == null ? "" : "/" + b.team), 1, Integer::sum);
                    Ui.info(s, hb.bots.count() + "/" + hb.bots.maxBots + " bots · AI " + String.format(Locale.ROOT, "%.2f", hb.bots.lastTickMs()) + " ms/tick · " + by
                        + (hb.vex.active() ? " · VexBot bots: " + hb.vex.count() + " " + hb.vex.names() : ""));
                }
                case "remove" -> {
                    String what = a.length > 1 ? a[1].toLowerCase(Locale.ROOT) : "near";
                    int n = 0;
                    if (what.equals("all")) n = hb.bots.removeAll() + hb.vex.killAll();
                    else {
                        Player p = Ui.player(s);
                        for (Bot b : new ArrayList<>(hb.bots.all()))
                            if (what.equals("mine") ? p.getUniqueId().equals(b.owner) : b.body.getWorld().equals(p.getWorld()) && b.body.getLocation().distance(p.getLocation()) < 16) { hb.bots.remove(b); n++; }
                        for (String vb : new ArrayList<>(hb.vex.names())) {
                            Player bp = Bukkit.getPlayerExact(vb);
                            boolean hit = what.equals("mine") ? p.getUniqueId().equals(hb.vex.owner(vb)) : bp != null && bp.getWorld().equals(p.getWorld()) && bp.getLocation().distance(p.getLocation()) < 16;
                            if (hit) { hb.vex.kill(vb); n++; }
                        }
                    }
                    Ui.ok(s, "Removed " + n + " bot(s).");
                }
                default -> Ui.info(s, "/bot spawn <stacked|archer|mace|spear|slayer|null|clown> [easy|normal|hard] [name] · /bot army <count> <archetype|mixed> [tier] [team] · /bot walk [x z] · /bot follow · /bot stay · /bot list · /bot remove [near|mine|all] · /bot trader");
            }
        }

        private void army(CommandSender s, String[] a) {
            if (!hb.modules.running("bot_armies")) throw new IllegalStateException("Bot armies is turned off (Combat › Bot armies).");
            Armies cfg = hb.modules.get("bot_armies", Armies.class);
            Player p = Ui.player(s);
            if (a.length < 3) throw new IllegalArgumentException("/bot army <count> <archetype|mixed> [tier] [team]");
            int want = Integer.parseInt(a[1]);
            boolean mixed = a[2].equalsIgnoreCase("mixed");
            Bot.Arch arch = mixed ? null : arch(a[2]);
            Bot.Tier tier = a.length > 3 ? tier(a[3]) : Bot.Tier.NORMAL;
            String team = a.length > 4 ? a[4] : (arch == Bot.Arch.CLOWN ? "clowns-" : arch == Bot.Arch.NULL ? "null-" : "army-") + p.getName();
            if (Bukkit.getAverageTickTime() > cfg.msptLimit()) throw new IllegalStateException(String.format(Locale.ROOT, "Server is busy (%.1f MSPT). Try a smaller army later.", Bukkit.getAverageTickTime()));
            int cap = hostCap(cfg.cap(), hb.bots.maxBots, hb.bots.count());
            int n = Math.min(want, cap);
            if (n <= 0) throw new IllegalStateException("No room for more bots on this host right now.");
            if (n < want) Ui.info(s, "Scaled the army down to " + n + " to protect performance.");
            Location base = front(p, 4);
            if (hb.vex.active() && arch == Bot.Arch.NULL) {
                hb.vex.nulls(base, n, p.getUniqueId(), false, names -> Ui.ok(s, names.size() + " VexBot Null arrived. /bot follow to make them follow you."));
                return;
            }
            // VexBot mass-spawn only offers random gear, so clown armies join one by one with their own names and gear.
            if (hb.vex.active() && arch == Bot.Arch.CLOWN) {
                for (int k = 0; k < n; k++) {
                    int idx = k;
                    later(1 + k * 4, () -> {
                        String bot = hb.vex.spawn(botName(arch, idx).replace(" ", "").replace("#", ""), base, arch, tier, p.getUniqueId(), false);
                        if (bot != null && idx == 0) later(20, () -> {
                            Player cmd = Bukkit.getPlayerExact(bot);
                            if (cmd != null) BotService.trim(cmd.getEquipment(), org.bukkit.inventory.meta.trim.TrimMaterial.GOLD);
                        });
                    });
                }
                Ui.ok(s, "Raising " + n + " Clown VexBot bots. /bot follow to make them follow you.");
                return;
            }
            if (hb.vex.active() && hb.vex.army(team, n, base, tier, p)) {
                Ui.ok(s, "VexBot is raising an army of " + n + " (team " + team + ", " + hb.vex.preset(tier) + "). /bot follow to make them follow you.");
                return;
            }
            Vector fwd = p.getLocation().getDirection().setY(0).normalize(), side = new Vector(-fwd.getZ(), 0, fwd.getX());
            Bot.Arch[] pool = {Bot.Arch.STACKED, Bot.Arch.ARCHER, Bot.Arch.MACE, Bot.Arch.SPEAR};
            int[] spawned = {0};
            int cols = (int) Math.ceil(Math.sqrt(n));
            for (int k = 0; k < n; k++) {
                int idx = k;
                later(1 + k / 4, () -> {
                    if (!p.isOnline() || hb.bots.count() >= hb.bots.maxBots) return;
                    Location at = base.clone().add(side.clone().multiply((idx % cols - cols / 2.0) * 1.6)).add(fwd.clone().multiply((idx / cols) * 1.6));
                    at.setY(standY(at, base.getY()));
                    Bot.Arch ar = arch != null ? arch : pool[ThreadLocalRandom.current().nextInt(pool.length)];
                    Bot b = hb.bots.spawn(at, ar, tier, team, p.getUniqueId(), botName(ar, idx));
                    if (ar == Bot.Arch.CLOWN && idx == 0) BotService.trim(b.body.getEquipment(), org.bukkit.inventory.meta.trim.TrimMaterial.GOLD);
                    spawned[0]++;
                });
            }
            Ui.ok(s, "Raising an army of " + n + " (" + (mixed ? "mixed" : arch.name().toLowerCase(Locale.ROOT)) + ", team " + team + "). /bot follow, /bot walk to march, /bot stay to hold.");
        }

        private List<Bot> mine(Player p) { List<Bot> l = new ArrayList<>(); for (Bot b : hb.bots.all()) if (p.getUniqueId().equals(b.owner)) l.add(b); return l; }
        /** The player's bots, plus unowned practice bots nearby, which join the player when ordered around. */
        private List<Bot> squad(Player p) {
            for (Bot b : hb.bots.all())
                if (b.owner == null && b.arch != Bot.Arch.TRADER && b.body.getWorld().equals(p.getWorld()) && b.body.getLocation().distanceSquared(p.getLocation()) < 32 * 32)
                    b.owner = p.getUniqueId();
            return mine(p);
        }
        private List<String> vexSquad(Player p) {
            for (String n : hb.vex.names()) {
                Player b = Bukkit.getPlayerExact(n);
                if (hb.vex.owner(n) == null && b != null && b.getWorld().equals(p.getWorld()) && b.getLocation().distanceSquared(p.getLocation()) < 32 * 32)
                    hb.vex.claim(n, p.getUniqueId());
            }
            return hb.vex.ownedBy(p.getUniqueId());
        }
    }

    static Location front(Player p, double dist) {
        // Use the yaw only: looking straight up or down must not produce an invalid (NaN) position.
        double yaw = Math.toRadians(p.getLocation().getYaw());
        Location l = p.getLocation().add(-Math.sin(yaw) * dist, 0, Math.cos(yaw) * dist);
        l.setY(standY(l, p.getLocation().getY()));
        return l;
    }

    /** A free two-block space near the wanted height (so bots don't appear on cave or nether roofs). */
    public static double standY(Location at, double y) {
        org.bukkit.World w = at.getWorld();
        int x = at.getBlockX(), z = at.getBlockZ(), base = (int) Math.floor(y);
        for (int d : new int[]{0, 1, -1, 2, -2, 3, -3, 4, -4, 5, -5, 6, -6}) {
            Block feet = w.getBlockAt(x, base + d, z);
            if (feet.getRelative(0, -1, 0).getType().isSolid() && !feet.getType().isSolid() && !feet.getRelative(0, 1, 0).getType().isSolid()) return base + d;
        }
        return y;
    }

    /** Combat › VexBot bots: routes /bot, armies and the Totem of Null to VexBot when it is installed. */
    public static class VexBotBridge extends Mod {
        @Override protected void onStart() {
            hb.vex.enabled = true;
            hb.vex.hardPreset = s("hard_preset");
            if (VexBridge.installed()) {
                hb.getLogger().info("VexBot " + hb.vex.version() + " found: Homebase bots will be VexBot bots (VexBot by Vortexal2, All Rights Reserved; not bundled).");
                if (b("stats_off")) hb.vex.run("settings stats off");
                // Lag savers from VexBot's settings page: no mob spawning around bots, no advancement checks.
                for (String lag : List.of("botspawnmobs off", "botadvancements off")) hb.vex.run("settings " + lag);
            } else hb.getLogger().info("VexBot bots is on, but VexBot isn't installed; Homebase's own bots are used.");
            sub("vexbot", (s, a) -> {
                if (a.length > 0 && a[0].equalsIgnoreCase("run") && a.length > 1) {
                    boolean ok = hb.vex.run(String.join(" ", Arrays.copyOfRange(a, 1, a.length)));
                    if (ok) Ui.ok(s, "Sent to VexBot."); else Ui.err(s, VexBridge.installed() ? "VexBot rejected that command." : "VexBot isn't installed.");
                    return;
                }
                Ui.info(s, "VexBot: " + hb.vex.version() + (hb.vex.active() ? " · in use · " + hb.vex.count() + " bot(s) from Homebase" : " · not in use (Homebase bots)"));
                Ui.info(s, "/homebase vexbot run <vexbot command> · get VexBot from modrinth.com/plugin/vexbot (by Vortexal2)");
            });
        }
        @Override protected void onStop() { hb.vex.killAll(); hb.vex.enabled = false; }

        /** VexBot bots come and go without chat messages. */
        @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.HIGHEST)
        public void join(org.bukkit.event.player.PlayerJoinEvent e) {
            if (hb.vex.isVexBot(e.getPlayer()) || hb.vex.arrivingNear(e.getPlayer().getLocation())) e.joinMessage(null);
        }
        @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.HIGHEST)
        public void quit(org.bukkit.event.player.PlayerQuitEvent e) { if (hb.vex.isVexBot(e.getPlayer())) e.quitMessage(null); }
        @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.HIGHEST)
        public void death(org.bukkit.event.entity.PlayerDeathEvent e) { if (hb.vex.isVexBot(e.getEntity())) e.deathMessage(null); }

        /** Owners' VexBot bots go after any player who hits them. */
        @org.bukkit.event.EventHandler(ignoreCancelled = true, priority = org.bukkit.event.EventPriority.MONITOR)
        public void defend(org.bukkit.event.entity.EntityDamageByEntityEvent e) {
            if (!(e.getEntity() instanceof Player owner)) return;
            org.bukkit.entity.Entity src = e.getDamager() instanceof org.bukkit.entity.Projectile pr && pr.getShooter() instanceof org.bukkit.entity.Entity sh ? sh : e.getDamager();
            if (!(src instanceof Player attacker) || attacker.equals(owner) || hb.vex.isVexBot(attacker) && owner.getUniqueId().equals(hb.vex.owner(attacker.getName()))) return;
            for (String b : hb.vex.ownedBy(owner.getUniqueId())) if (!b.equals(attacker.getName())) hb.vex.attack(attacker, b);
        }
    }

    public static class Armies extends Mod {
        public int cap() { return i("army_cap"); }
        public int msptLimit() { return i("mspt_limit"); }
    }
}
