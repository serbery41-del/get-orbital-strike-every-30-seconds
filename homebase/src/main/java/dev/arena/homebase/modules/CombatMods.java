package dev.arena.homebase.modules;

import dev.arena.homebase.core.*;
import java.util.*;
import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.ItemStack;

/** Combat features. Each class is one panel switch. */
public final class CombatMods {
    private CombatMods() {}

    /** Bans a fixed set of materials (patterns like *_SPEAR allowed). Enforcement is shared in core.Bans. */
    public static class FixedBan extends Mod implements Bans.Source {
        private final String pattern;
        public FixedBan(String pattern) { this.pattern = pattern; }
        @Override public Map<Material, String> bans() {
            Map<Material, String> m = new EnumMap<>(Material.class);
            for (Material x : Parse.materials(pattern)) m.put(x, feature.name);
            return m;
        }
    }

    public static class NetheriteBan extends Mod implements Bans.Source {
        @Override public Map<Material, String> bans() {
            String scope = s("scope");
            Map<Material, String> m = new EnumMap<>(Material.class);
            for (Material x : Material.values()) {
                if (x.isLegacy() || !x.name().startsWith("NETHERITE_")) continue;
                boolean armour = x.name().endsWith("_HELMET") || x.name().endsWith("_CHESTPLATE") || x.name().endsWith("_LEGGINGS") || x.name().endsWith("_BOOTS") || x.name().endsWith("HORSE_ARMOR");
                boolean tool = x.name().endsWith("_SWORD") || x.name().endsWith("_AXE") || x.name().endsWith("_PICKAXE") || x.name().endsWith("_SHOVEL") || x.name().endsWith("_HOE") || x.name().endsWith("_SPEAR");
                if ((armour && !scope.equals("tools")) || (tool && !scope.equals("armour"))) m.put(x, feature.name);
            }
            return m;
        }
    }

    public static class TotemCooldown extends Mod {
        private final Map<UUID, Long> last = new HashMap<>();
        @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
        public void pop(EntityResurrectEvent e) {
            if (!(e.getEntity() instanceof Player p)) return;
            long now = System.currentTimeMillis(), cd = i("seconds") * 1000L;
            Long l = last.get(p.getUniqueId());
            if (l != null && now - l < cd) { e.setCancelled(true); p.sendMessage(Component.text("Your totem was on cooldown.", Ui.BAD)); return; }
            last.put(p.getUniqueId(), now);
            p.setCooldown(Material.TOTEM_OF_UNDYING, i("seconds") * 20);
        }
    }

    public static class TotemLimit extends Mod {
        @Override protected void onStart() { every(40, () -> { for (Player p : Bukkit.getOnlinePlayers()) if (!exempt(p)) Inv.cap(p, EnumSet.of(Material.TOTEM_OF_UNDYING), i("max")); }); }
    }

    public static class NoTotems extends Mod {
        @EventHandler(ignoreCancelled = true) public void pop(EntityResurrectEvent e) { if (e.getEntity() instanceof Player) e.setCancelled(true); }
    }

    public static class PearlCooldown extends Mod {
        @EventHandler(ignoreCancelled = true, priority = EventPriority.MONITOR)
        public void launch(ProjectileLaunchEvent e) {
            if (e.getEntity() instanceof EnderPearl && e.getEntity().getShooter() instanceof Player p)
                later(1, () -> p.setCooldown(Material.ENDER_PEARL, i("seconds") * 20));
        }
    }

    /** Pearl cannons: "block" removes pearls caught in explosions and refuses very long pearl teleports. */
    public static class PearlCannon extends Mod {
        @EventHandler(ignoreCancelled = true)
        public void explode(EntityExplodeEvent e) {
            if (!s("mode").equals("block")) return;
            for (Entity n : e.getLocation().getWorld().getNearbyEntities(e.getLocation(), 6, 6, 6)) if (n instanceof EnderPearl) n.remove();
        }
        @EventHandler(ignoreCancelled = true)
        public void teleport(PlayerTeleportEvent e) {
            if (!s("mode").equals("block") || e.getCause() != PlayerTeleportEvent.TeleportCause.ENDER_PEARL || e.getTo() == null) return;
            if (!e.getFrom().getWorld().equals(e.getTo().getWorld()) || e.getFrom().distance(e.getTo()) > i("max_distance")) {
                e.setCancelled(true);
                e.getPlayer().sendMessage(Component.text("Pearl cannons are turned off on this server.", Ui.BAD));
            }
        }
    }

    /** Caps damage from hits made while holding the given weapon(s). */
    public static class WeaponCap extends Mod {
        private final Set<Material> weapons;
        public WeaponCap(String pattern) { weapons = Parse.materials(pattern); }
        @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
        public void hit(EntityDamageByEntityEvent e) {
            if (e.getDamager() instanceof Player p && weapons.contains(p.getInventory().getItemInMainHand().getType()) && e.getEntity() instanceof Player)
                e.setDamage(Math.min(e.getDamage(), i("cap")));
        }
    }

    public static class MaceCooldown extends Mod {
        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void hit(EntityDamageByEntityEvent e) {
            if (e.getDamager() instanceof Player p && p.getInventory().getItemInMainHand().getType() == Material.MACE)
                p.setCooldown(Material.MACE, i("seconds") * 20);
        }
    }

    public static class CrystalCap extends Mod {
        @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
        public void hit(EntityDamageByEntityEvent e) {
            if (e.getDamager() instanceof EnderCrystal && e.getEntity() instanceof Player) e.setDamage(Math.min(e.getDamage(), i("cap")));
        }
    }

    public static class AnchorBan extends Mod {
        @EventHandler(ignoreCancelled = true)
        public void use(PlayerInteractEvent e) {
            if (e.getAction() == Action.RIGHT_CLICK_BLOCK && e.getClickedBlock() != null && e.getClickedBlock().getType() == Material.RESPAWN_ANCHOR
                && e.getClickedBlock().getWorld().getEnvironment() != World.Environment.NETHER) {
                e.setCancelled(true);
                e.getPlayer().sendActionBar(Component.text("Anchor bombing is turned off", Ui.BAD));
            }
        }
    }

    public static class BedBombing extends Mod {
        @EventHandler(ignoreCancelled = true)
        public void use(PlayerInteractEvent e) {
            if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getClickedBlock() == null || !Tag.BEDS.isTagged(e.getClickedBlock().getType())) return;
            if (e.getClickedBlock().getWorld().getEnvironment() != World.Environment.NORMAL) {
                e.setCancelled(true);
                e.getPlayer().sendActionBar(Component.text("Bed bombing is turned off", Ui.BAD));
            }
        }
    }

    public static class CombatLog extends Mod {
        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void hit(EntityDamageByEntityEvent e) {
            Player a = Inv.attacker(e.getDamager());
            if (a == null || !(e.getEntity() instanceof Player v) || a.equals(v)) return;
            long ms = i("seconds") * 1000L;
            hb.tags.tag(a.getUniqueId(), ms);
            hb.tags.tag(v.getUniqueId(), ms);
        }
        @Override protected void onStart() {
            every(10, () -> {
                for (UUID id : hb.tags.all()) {
                    Player p = Bukkit.getPlayer(id);
                    long left = hb.tags.remaining(id);
                    if (p == null) continue;
                    p.sendActionBar(left > 0 ? Component.text("⚔ In combat · " + (left / 1000 + 1) + "s", Ui.BAD) : Component.text("Out of combat", Ui.ON));
                }
            });
        }
        @EventHandler public void death(PlayerDeathEvent e) { hb.tags.clear(e.getEntity().getUniqueId()); }
        @EventHandler
        public void quit(PlayerQuitEvent e) {
            Player p = e.getPlayer();
            if (!hb.tags.tagged(p.getUniqueId()) || exempt(p)) return;
            hb.tags.clear(p.getUniqueId());
            if (s("punish").equals("kill")) p.setHealth(0);
            if (b("broadcast")) dev.arena.homebase.core.Platform.broadcast(Component.text(p.getName() + " logged out in combat.", Ui.BAD));
        }
        @Override protected void onStop() { for (UUID id : hb.tags.all()) hb.tags.clear(id); }
    }

    public static class CombatCommands extends Mod {
        @EventHandler(ignoreCancelled = true)
        public void cmd(PlayerCommandPreprocessEvent e) {
            if (!hb.tags.tagged(e.getPlayer().getUniqueId()) || exempt(e.getPlayer())) return;
            String label = e.getMessage().substring(1).split(" ")[0].toLowerCase(Locale.ROOT);
            if (Parse.list(s("allowed")).contains(label)) return;
            e.setCancelled(true);
            e.getPlayer().sendMessage(Component.text("You can't use commands in combat.", Ui.BAD));
        }
    }

    public static class CombatElytra extends Mod {
        @EventHandler(ignoreCancelled = true)
        public void glide(EntityToggleGlideEvent e) {
            if (e.isGliding() && e.getEntity() instanceof Player p && hb.tags.tagged(p.getUniqueId()) && !exempt(p)) e.setCancelled(true);
        }
    }

    public static class NoPvp extends Mod {
        @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
        public void hit(EntityDamageByEntityEvent e) {
            Player a = Inv.attacker(e.getDamager());
            if (a != null && e.getEntity() instanceof Player v && !a.equals(v)) e.setCancelled(true);
        }
    }

    public static class MaxDamage extends Mod {
        @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
        public void hit(EntityDamageByEntityEvent e) { if (e.getEntity() instanceof Player) e.setDamage(Math.min(e.getDamage(), i("cap"))); }
    }

    public static class EatCooldown extends Mod {
        private final Material food;
        public EatCooldown(String food) { this.food = Material.valueOf(food); }
        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void eat(PlayerItemConsumeEvent e) {
            if (e.getItem().getType() == food) { Player p = e.getPlayer(); later(1, () -> p.setCooldown(food, i("seconds") * 20)); }
        }
    }

    public static class WindCooldown extends Mod {
        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void launch(ProjectileLaunchEvent e) {
            if (e.getEntity() instanceof WindCharge && e.getEntity().getShooter() instanceof Player p)
                later(1, () -> p.setCooldown(Material.WIND_CHARGE, i("seconds") * 20));
        }
    }

    public static class KillStreaks extends Mod {
        private final Map<UUID, Integer> streak = new HashMap<>();
        @EventHandler(priority = EventPriority.MONITOR)
        public void death(PlayerDeathEvent e) {
            Player v = e.getEntity();
            Integer lost = streak.remove(v.getUniqueId());
            Player k = v.getKiller();
            if (lost != null && lost >= 3) dev.arena.homebase.core.Platform.broadcast(Component.text(v.getName() + "'s " + lost + "-kill streak was ended" + (k != null ? " by " + k.getName() : "") + ".", Ui.WARN));
            if (k == null || k.equals(v)) return;
            int n = streak.merge(k.getUniqueId(), 1, Integer::sum);
            for (String at : Parse.list(s("announce_at"))) if (at.equals(String.valueOf(n)))
                dev.arena.homebase.core.Platform.broadcast(Component.text(k.getName() + " is on a " + n + "-kill streak!", Ui.WARN));
        }
    }

    public static class NewbieProtection extends Mod {
        private boolean fresh(Player p) { return p.getStatistic(Statistic.PLAY_ONE_MINUTE) < i("minutes") * 60 * 20; }
        @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
        public void hit(EntityDamageByEntityEvent e) {
            Player a = Inv.attacker(e.getDamager());
            if (a == null || !(e.getEntity() instanceof Player v) || a.equals(v)) return;
            if (fresh(v)) { e.setCancelled(true); a.sendActionBar(Component.text(v.getName() + " is a new player and protected for now", Ui.WARN)); }
            else if (fresh(a)) { e.setCancelled(true); a.sendActionBar(Component.text("You can't fight while new-player protection is on", Ui.WARN)); }
        }
    }
}
