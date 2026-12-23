package dev.arena.homebase.kits;

import dev.arena.homebase.bots.Bot;
import dev.arena.homebase.core.*;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.EntityEquipment;

/** Kits area switches: player kit claims, a respawn kit, and bots that wear kits. */
public final class KitMods {
    private KitMods() {}

    /** True when name matches one of the comma-separated patterns (* wildcards). */
    public static boolean matches(String name, String patterns) {
        for (String p : Parse.list(patterns)) {
            String rx = "\\Q" + p.toLowerCase(Locale.ROOT).replace("*", "\\E.*\\Q") + "\\E";
            if (name.matches(rx)) return true;
        }
        return false;
    }

    /** /kits menu and /kit <name> for players, with a per-kit cooldown. */
    public static class Kits extends Mod {
        @Override protected void onStart() {
            command("kits", null, (s, a) -> {
                Player p = Ui.player(s);
                if (a.length > 0) { claim(p, a[0]); return; }
                hb.pages.kitsMenu(p);
            });
        }
        public boolean allowed(Player p, String name) {
            return hb.kits.exists(name) && (p.hasPermission("homebase.admin") || matches(name, s("allowed")));
        }
        public List<String> claimable(Player p) { return hb.kits.names().stream().filter(n -> allowed(p, n)).toList(); }
        public long left(Player p, String name) {
            long until = hb.store.getLong(hb.store.p(p.getUniqueId(), "kit_cd." + name), 0);
            return Math.max(0, (until - System.currentTimeMillis()) / 1000);
        }
        public void claim(Player p, String raw) {
            String name = KitLibrary.clean(raw);
            if (!allowed(p, name)) throw new IllegalArgumentException("You can't take that kit. /kits shows the ones you can.");
            if (b("combat_block") && hb.tags.tagged(p.getUniqueId()) && !exempt(p)) throw new IllegalStateException("Not while in combat.");
            long left = exempt(p) ? 0 : left(p, name);
            if (left > 0) throw new IllegalStateException("You can take " + name + " again in " + Parse.human(left * 1000) + ".");
            KitLibrary.Kit k = hb.kits.load(name);
            if (k == null) throw new IllegalArgumentException("That kit is missing.");
            int[] r = hb.kits.apply(p, k, b("replace"), false);
            if (i("cooldown") > 0) hb.store.set(hb.store.p(p.getUniqueId(), "kit_cd." + name), System.currentTimeMillis() + i("cooldown") * 1000L);
            Ui.ok(p, "You got the " + name + " kit (" + r[0] + " items" + (r[1] > 0 ? ", " + r[1] + " banned item(s) left out" : "") + ").");
        }
    }

    /** Gives a chosen kit every time a player respawns (and on first join if wanted). */
    public static class RespawnKit extends Mod {
        private void give(Player p) {
            String name = s("kit").toLowerCase(Locale.ROOT).trim();
            KitLibrary.Kit k = name.isEmpty() ? null : hb.kits.load(name);
            if (k == null) { if (!name.isEmpty()) hb.getLogger().warning("Respawn kit '" + name + "' doesn't exist."); return; }
            hb.kits.apply(p, k, b("replace"), false);
        }
        @EventHandler(priority = EventPriority.MONITOR)
        public void respawn(PlayerRespawnEvent e) { Player p = e.getPlayer(); Bukkit.getScheduler().runTaskLater(hb, () -> { if (p.isOnline() && !p.isDead()) give(p); }, 2L); }
        @EventHandler(priority = EventPriority.MONITOR)
        public void join(PlayerJoinEvent e) { if (b("first_join") && !e.getPlayer().hasPlayedBefore()) Bukkit.getScheduler().runTaskLater(hb, () -> give(e.getPlayer()), 5L); }
    }

    /** Bots (Homebase bots and VexBot bots) wear kits from the library instead of their default gear. */
    public static class BotKits extends Mod {
        @Override protected void onStart() { hb.bots.dresser = this::dress; }
        @Override protected void onStop() { if (hb.bots.dresser != null) hb.bots.dresser = null; }
        /** Picks the kit for an archetype: per-archetype setting first, then a random kit from the army list. */
        public String pick(Bot.Arch arch) {
            String own = arch == Bot.Arch.CLOWN ? "clownsoldier" : s(arch.name().toLowerCase(Locale.ROOT)).trim();
            if (!own.isEmpty() && hb.kits.exists(own)) return own;
            List<String> pool = new ArrayList<>();
            for (String n : Parse.list(s("army_kits"))) if (hb.kits.exists(n.toLowerCase(Locale.ROOT))) pool.add(n.toLowerCase(Locale.ROOT));
            return pool.isEmpty() ? null : pool.get(ThreadLocalRandom.current().nextInt(pool.size()));
        }
        public void dress(Bot.Arch arch, EntityEquipment eq) {
            if (arch == Bot.Arch.TRADER) return;
            String name = pick(arch);
            KitLibrary.Kit k = name == null ? null : hb.kits.load(name);
            if (k != null) hb.kits.wear(eq, k);
        }
    }
}
