package dev.arena.homebase.modules;

import dev.arena.homebase.core.Mod;
import dev.arena.homebase.core.Platform;
import dev.arena.homebase.core.Ui;
import java.util.*;
import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

/** Ten extra silent SMP & scripted-scene features (zero sound effects). */
public final class ScriptedExtras {
    private ScriptedExtras() {}

    /** Disables fall damage for players in Survival/Adventure. */
    public static class NoFallDamage extends Mod {
        @EventHandler(ignoreCancelled = true)
        public void damage(EntityDamageEvent e) {
            if (e.getCause() != EntityDamageEvent.DamageCause.FALL || !(e.getEntity() instanceof Player p)) return;
            if (p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR) return;
            if (e.getEntity().getFallDistance() < i("min_blocks")) return;
            e.setCancelled(true);
        }
    }

    /** Keeps hunger and saturation topped up so players/actors never starve mid-scene. */
    public static class NoHunger extends Mod {
        @EventHandler(ignoreCancelled = true)
        public void food(FoodLevelChangeEvent e) {
            if (!(e.getEntity() instanceof Player p)) return;
            if (e.getFoodLevel() < p.getFoodLevel()) {
                e.setCancelled(true);
                p.setFoodLevel(20);
                p.setSaturation(20f);
            }
        }
    }

    /** Prevents natural withers and wither skulls from breaking blocks (Homebase cannon skulls bypass this). */
    public static class NoWitherGrief extends Mod {
        @EventHandler(ignoreCancelled = true)
        public void explode(EntityExplodeEvent e) {
            if (e.getEntity().hasMetadata("homebase_strike")) return;
            if (e.getEntityType() == EntityType.WITHER || e.getEntityType() == EntityType.WITHER_SKULL) {
                e.blockList().clear();
            }
        }

        @EventHandler(ignoreCancelled = true)
        public void change(EntityChangeBlockEvent e) {
            if (e.getEntityType() == EntityType.WITHER) e.setCancelled(true);
        }
    }

    /** Keeps inventory and XP on death without modifying server gamerules. */
    public static class KeepInventory extends Mod {
        @EventHandler(priority = EventPriority.HIGH)
        public void death(PlayerDeathEvent e) {
            e.setKeepInventory(true);
            e.getDrops().clear();
            if (b("keep_xp")) {
                e.setKeepLevel(true);
                e.setDroppedExp(0);
            }
        }
    }

    /** Automatically respawns players immediately on death (zero death-screen wait). */
    public static class InstantRespawn extends Mod {
        @EventHandler(priority = EventPriority.MONITOR)
        public void death(PlayerDeathEvent e) {
            Player p = e.getEntity();
            Bukkit.getScheduler().runTaskLater(hb, () -> {
                if (p.isOnline() && p.isDead()) p.spigot().respawn();
            }, 1L);
        }
    }

    /** Automatically places a torch from the player's inventory when mining in low light. */
    public static class AutoTorch extends Mod {
        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void mine(BlockBreakEvent e) {
            Player p = e.getPlayer();
            if (p.getGameMode() != GameMode.SURVIVAL) return;
            Block b = e.getBlock();
            if (b.getLightLevel() > i("max_light")) return;
            Block below = b.getRelative(0, -1, 0);
            if (!below.getType().isSolid()) return;
            int slot = p.getInventory().first(Material.TORCH);
            if (slot < 0) return;
            Bukkit.getScheduler().runTaskLater(hb, () -> {
                if (b.getType().isAir() && below.getType().isSolid()) {
                    b.setType(Material.TORCH, true);
                    ItemStack st = p.getInventory().getItem(slot);
                    if (st != null && st.getType() == Material.TORCH) {
                        st.setAmount(st.getAmount() - 1);
                        p.getInventory().setItem(slot, st.getAmount() <= 0 ? null : st);
                    }
                }
            }, 1L);
        }
    }

    /** Smooth Survival double-jump with configurable power, cooldown, and safe fall. */
    public static class DoubleJump extends Mod {
        private final Map<UUID, Long> cooldowns = new HashMap<>();
        private final Set<UUID> granted = new HashSet<>();
        private final Map<UUID, Long> safeFall = new HashMap<>();

        @Override protected void onStart() {
            every(10, () -> {
                for (Player p : Bukkit.getOnlinePlayers()) {
                    if (p.getGameMode() != GameMode.SURVIVAL && p.getGameMode() != GameMode.ADVENTURE) continue;
                    if (p.isOnGround() && !p.getAllowFlight()) {
                        p.setAllowFlight(true);
                        granted.add(p.getUniqueId());
                    }
                }
            });
        }

        @Override protected void onStop() {
            for (UUID id : granted) {
                Player p = Bukkit.getPlayer(id);
                if (p != null && (p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE)) {
                    p.setFlying(false);
                    p.setAllowFlight(false);
                }
            }
            granted.clear();
        }

        @EventHandler(ignoreCancelled = true)
        public void toggle(PlayerToggleFlightEvent e) {
            Player p = e.getPlayer();
            if (p.getGameMode() != GameMode.SURVIVAL && p.getGameMode() != GameMode.ADVENTURE) return;
            if (!granted.contains(p.getUniqueId())) return;
            e.setCancelled(true);
            p.setAllowFlight(false);
            p.setFlying(false);
            long now = System.currentTimeMillis();
            if (now < cooldowns.getOrDefault(p.getUniqueId(), 0L)) return;
            cooldowns.put(p.getUniqueId(), now + i("cooldown") * 1000L);
            double power = Math.max(0.5, i("power") / 10.0);
            Vector dir = p.getLocation().getDirection().multiply(power * 0.9).setY(Math.max(0.55, power * 0.72));
            p.setVelocity(dir);
            p.getWorld().spawnParticle(Particle.CLOUD, p.getLocation(), 10, 0.3, 0.1, 0.3, 0.04);
            if (b("no_fall")) safeFall.put(p.getUniqueId(), now + 4000L);
        }

        @EventHandler(ignoreCancelled = true)
        public void fall(EntityDamageEvent e) {
            if (e.getCause() != EntityDamageEvent.DamageCause.FALL || !(e.getEntity() instanceof Player p)) return;
            if (System.currentTimeMillis() < safeFall.getOrDefault(p.getUniqueId(), 0L)) {
                e.setCancelled(true);
                safeFall.remove(p.getUniqueId());
            }
        }

        @EventHandler public void quit(PlayerQuitEvent e) { granted.remove(e.getPlayer().getUniqueId()); }
    }

    /** Hides join and quit broadcast messages so filming stays completely clean. */
    public static class SilentJoin extends Mod {
        @EventHandler(priority = EventPriority.HIGHEST)
        public void join(PlayerJoinEvent e) {
            if (!b("all_players") && !e.getPlayer().hasPermission("homebase.admin")) return;
            e.joinMessage(null);
        }

        @EventHandler(priority = EventPriority.HIGHEST)
        public void quit(PlayerQuitEvent e) {
            if (!b("all_players") && !e.getPlayer().hasPermission("homebase.admin")) return;
            e.quitMessage(null);
        }
    }

    /** Rescues players who fall into the void by teleporting them back to spawn or safe sky height. */
    public static class NoVoidDeath extends Mod {
        @EventHandler(ignoreCancelled = true)
        public void move(PlayerMoveEvent e) {
            Player p = e.getPlayer();
            if (p.getGameMode() == GameMode.SPECTATOR || e.getTo() == null) return;
            World w = p.getWorld();
            int triggerY = w.getMinHeight() - i("depth");
            if (e.getTo().getY() >= triggerY) return;
            Location dest = w.getSpawnLocation().clone();
            dest.setY(Math.max(dest.getY(), w.getHighestBlockYAt(dest) + 1));
            p.setFallDistance(0);
            p.teleport(dest, PlayerTeleportEvent.TeleportCause.PLUGIN);
            p.getWorld().spawnParticle(Particle.PORTAL, dest.clone().add(0, 1, 0), 30, 0.4, 0.6, 0.4, 0.2);
            p.sendActionBar(Component.text("Saved from the void.", Ui.ON));
        }
    }

    /** Silent dramatic visual impact flash on heavy mace slams and totem pops. */
    public static class HitFreezeFrame extends Mod {
        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void hit(EntityDamageByEntityEvent e) {
            if (!(e.getDamager() instanceof Player p) || !(e.getEntity() instanceof LivingEntity t)) return;
            if (e.getFinalDamage() < i("min_damage")) return;
            t.getWorld().spawnParticle(Particle.CRIT, t.getLocation().add(0, t.getHeight() * 0.6, 0), 18, 0.4, 0.4, 0.4, 0.25);
            t.getWorld().spawnParticle(Particle.FLASH, t.getLocation().add(0, t.getHeight() * 0.6, 0), 1);
            if (b("brief_slow") && t instanceof Player tp && !tp.isDead()) {
                tp.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 6, 3, false, false, false));
            }
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void totem(EntityResurrectEvent e) {
            if (e.getEntity() instanceof LivingEntity le) {
                le.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, le.getLocation().add(0, 1, 0), 35, 0.4, 0.6, 0.4, 0.35);
            }
        }
    }
}
