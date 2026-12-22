package dev.arena.homebase.modules;

import dev.arena.homebase.core.Mod;
import dev.arena.homebase.core.Parse;
import dev.arena.homebase.core.Platform;
import dev.arena.homebase.core.Ui;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.block.Chest;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

/** Six extra SMP features: Blood Moon, Last Stand, Grappling Hook, Auto Smelt, Supply Drops and Player Warps. */
public final class ExtraMods {
    private ExtraMods() {}

    /** Periodic or manual Blood Moon nights: stronger, faster mobs that drop extra loot and XP. */
    public static class BloodMoon extends Mod {
        private boolean active;
        private long endsAt;
        private long lastNight = -1;

        @Override protected void onStart() {
            every(40, this::check);
            sub("bloodmoon", (s, a) -> {
                if (a.length > 0 && a[0].equalsIgnoreCase("stop")) { stopMoon(); Ui.ok(s, "Blood moon ended."); return; }
                int mins = a.length > 0 ? Math.max(1, Math.min(60, Integer.parseInt(a[0]))) : Math.max(1, i("minutes"));
                startMoon(mins * 60_000L);
                Ui.ok(s, "Blood moon started for " + mins + " minute(s).");
            });
        }
        @Override protected void onStop() { active = false; }

        private void startMoon(long durationMs) {
            active = true;
            endsAt = System.currentTimeMillis() + durationMs;
            World w = Bukkit.getWorlds().get(0);
            if (w != null) {
                w.setTime(13500);
                for (Player p : w.getPlayers()) p.playSound(p.getLocation(), Sound.AMBIENT_CAVE, 1f, 0.6f);
            }
            Platform.broadcast(Component.text("☾ A Blood Moon rises! Monsters grow stronger and drop extra loot.", Ui.BAD));
        }

        private void stopMoon() {
            if (!active) return;
            active = false;
            Platform.broadcast(Component.text("☀ The Blood Moon fades.", Ui.ON));
        }

        private void check() {
            if (active && System.currentTimeMillis() >= endsAt) { stopMoon(); return; }
            World w = Bukkit.getWorlds().get(0);
            if (w == null) return;
            long day = w.getFullTime() / 24000L, tod = w.getTime();
            if (active && tod >= 0 && tod < 12000) { stopMoon(); return; }
            if (!active && tod >= 12800 && tod <= 13600 && day != lastNight) {
                lastNight = day;
                if (ThreadLocalRandom.current().nextInt(100) < i("chance")) startMoon(i("minutes") * 60_000L);
            }
        }

        @EventHandler(ignoreCancelled = true)
        public void spawn(CreatureSpawnEvent e) {
            if (!active || !(e.getEntity() instanceof Monster m)) return;
            m.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 20 * 60 * 5, 0, false, false));
            m.getWorld().spawnParticle(Particle.CRIMSON_SPORE, m.getLocation().add(0, 1, 0), 8, 0.3, 0.4, 0.3, 0.02);
        }

        @EventHandler(ignoreCancelled = true)
        public void hit(EntityDamageByEntityEvent e) {
            if (!active || !(e.getDamager() instanceof Monster)) return;
            e.setDamage(e.getDamage() * (1.0 + i("damage_bonus") / 100.0));
        }

        @EventHandler
        public void death(EntityDeathEvent e) {
            if (!active || !(e.getEntity() instanceof Monster)) return;
            int extra = Math.max(1, i("loot_multiplier"));
            e.setDroppedExp(e.getDroppedExp() * extra);
            if (extra > 1) {
                List<ItemStack> copy = new ArrayList<>();
                for (ItemStack d : e.getDrops()) copy.add(d.clone());
                for (int n = 1; n < extra; n++) for (ItemStack d : copy) e.getDrops().add(d.clone());
            }
        }
    }

    /** Adrenaline burst when a player drops to low health. */
    public static class LastStand extends Mod {
        private final Map<UUID, Long> cooldowns = new HashMap<>();

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void damage(EntityDamageEvent e) {
            if (!(e.getEntity() instanceof Player p) || p.isDead()) return;
            double after = p.getHealth() - e.getFinalDamage();
            if (after <= 0 || after > i("health")) return;
            long now = System.currentTimeMillis();
            if (now < cooldowns.getOrDefault(p.getUniqueId(), 0L)) return;
            cooldowns.put(p.getUniqueId(), now + i("cooldown") * 1000L);
            int ticks = Math.max(1, i("seconds")) * 20;
            p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, ticks, 1, false, true));
            p.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, ticks, 0, false, true));
            p.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, p.getLocation().add(0, 1, 0), 18, 0.4, 0.6, 0.4, 0.15);
            p.playSound(p.getLocation(), Sound.ITEM_TOTEM_USE, 0.5f, 1.6f);
            p.sendActionBar(Component.text("Last Stand!", Ui.WARN));
        }
    }

    /** Special fishing rod that pulls the player toward the hook. */
    public static class GrapplingHook extends Mod {
        private static final NamespacedKey KEY = new NamespacedKey("homebase", "grappling_hook");
        private final Map<UUID, Long> cooldowns = new HashMap<>();
        private final Map<UUID, Long> safeFall = new HashMap<>();

        private ItemStack hook() {
            ItemStack item = new ItemStack(Material.FISHING_ROD);
            ItemMeta m = item.getItemMeta();
            m.displayName(Component.text("Grappling Hook", Ui.ACCENT));
            m.lore(List.of(Component.text("Cast and reel in to launch yourself", Ui.DIM)));
            m.getPersistentDataContainer().set(KEY, PersistentDataType.BYTE, (byte) 1);
            item.setItemMeta(m);
            return item;
        }

        private boolean isHook(ItemStack i) {
            return i != null && i.getType() == Material.FISHING_ROD && i.hasItemMeta()
                && i.getItemMeta().getPersistentDataContainer().has(KEY, PersistentDataType.BYTE);
        }

        @Override protected void onStart() { giver("grappling_hook", this::hook); }

        @EventHandler(ignoreCancelled = true)
        public void fish(PlayerFishEvent e) {
            Player p = e.getPlayer();
            if (!isHook(p.getInventory().getItemInMainHand()) && !isHook(p.getInventory().getItemInOffHand())) return;
            PlayerFishEvent.State st = e.getState();
            if (st != PlayerFishEvent.State.IN_GROUND && st != PlayerFishEvent.State.REEL_IN && st != PlayerFishEvent.State.CAUGHT_ENTITY) return;
            long now = System.currentTimeMillis();
            if (now < cooldowns.getOrDefault(p.getUniqueId(), 0L)) {
                long left = (cooldowns.get(p.getUniqueId()) - now + 999) / 1000;
                p.sendActionBar(Component.text("Grapple ready in " + left + "s", Ui.WARN));
                return;
            }
            Location to = e.getHook().getLocation();
            Vector dir = to.toVector().subtract(p.getLocation().toVector());
            if (dir.lengthSquared() < 1.0) return;
            double scale = Math.max(0.8, i("power") / 10.0);
            Vector vel = dir.normalize().multiply(Math.min(2.6, 0.9 + dir.length() * 0.08 * scale)).setY(Math.min(1.15, Math.max(0.45, dir.getY() * 0.12 + 0.5)));
            p.setVelocity(vel);
            p.getWorld().playSound(p.getLocation(), Sound.ENTITY_FISHING_BOBBER_RETRIEVE, 1f, 1.3f);
            p.getWorld().spawnParticle(Particle.CLOUD, p.getLocation(), 10, 0.25, 0.15, 0.25, 0.05);
            cooldowns.put(p.getUniqueId(), now + i("cooldown") * 1000L);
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
    }

    /** Mined ores automatically smelt into ingots or scrap, respecting Fortune. */
    public static class AutoSmelt extends Mod {
        private static final Map<Material, Material> SMELT = Map.of(
            Material.IRON_ORE, Material.IRON_INGOT,
            Material.DEEPSLATE_IRON_ORE, Material.IRON_INGOT,
            Material.GOLD_ORE, Material.GOLD_INGOT,
            Material.DEEPSLATE_GOLD_ORE, Material.GOLD_INGOT,
            Material.NETHER_GOLD_ORE, Material.GOLD_INGOT,
            Material.COPPER_ORE, Material.COPPER_INGOT,
            Material.DEEPSLATE_COPPER_ORE, Material.COPPER_INGOT,
            Material.ANCIENT_DEBRIS, Material.NETHERITE_SCRAP
        );

        @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
        public void mine(BlockBreakEvent e) {
            Player p = e.getPlayer();
            if (p.getGameMode() == GameMode.CREATIVE) return;
            Material out = SMELT.get(e.getBlock().getType());
            if (out == null) return;
            ItemStack tool = p.getInventory().getItemInMainHand();
            if (!tool.getType().name().endsWith("_PICKAXE")) return;
            if (b("skip_silk") && tool.containsEnchantment(Enchantment.SILK_TOUCH)) return;
            e.setDropItems(false);
            int fortune = tool.getEnchantmentLevel(Enchantment.FORTUNE);
            int base = out == Material.COPPER_INGOT ? ThreadLocalRandom.current().nextInt(2, 6) : 1;
            int bonus = fortune > 0 && out != Material.ANCIENT_DEBRIS ? ThreadLocalRandom.current().nextInt(0, fortune + 1) : 0;
            Location at = e.getBlock().getLocation().add(0.5, 0.5, 0.5);
            at.getWorld().dropItemNaturally(at, new ItemStack(out, base + bonus));
            e.setExpToDrop(e.getExpToDrop() + Math.max(0, i("bonus_xp")));
            at.getWorld().spawnParticle(Particle.FLAME, at, 6, 0.25, 0.25, 0.25, 0.01);
        }
    }

    /** Periodic or manual loot crates that drop near spawn with broadcast coordinates and flare particles. */
    public static class SupplyDrops extends Mod {
        private final List<Location> active = new ArrayList<>();

        @Override protected void onStart() {
            every(20L * 60 * Math.max(1, i("minutes")), () -> {
                if (!Bukkit.getOnlinePlayers().isEmpty()) drop(Bukkit.getWorlds().get(0));
            });
            every(40L, () -> {
                active.removeIf(l -> l.getWorld() == null || l.getBlock().getType() != Material.CHEST);
                for (Location l : active)
                    l.getWorld().spawnParticle(Particle.FLAME, l.clone().add(0.5, 1.5, 0.5), 14, 0.15, 2.5, 0.15, 0.02);
            });
            sub("supplydrop", (s, a) -> {
                World w = s instanceof Player p ? p.getWorld() : Bukkit.getWorlds().get(0);
                Location l = drop(w);
                Ui.ok(s, "Supply drop landed at " + l.getBlockX() + ", " + l.getBlockY() + ", " + l.getBlockZ());
            });
        }

        private Location drop(World w) {
            var rng = ThreadLocalRandom.current();
            int r = Math.max(20, i("radius"));
            Location c = w.getSpawnLocation();
            int x = c.getBlockX() + rng.nextInt(-r, r + 1), z = c.getBlockZ() + rng.nextInt(-r, r + 1);
            Block top = w.getHighestBlockAt(x, z);
            Block box = top.getRelative(0, 1, 0);
            box.setType(Material.CHEST, true);
            if (box.getState() instanceof Chest ch) {
                Inventory inv = ch.getInventory();
                List<String> entries = Parse.list(s("loot"));
                for (String entry : entries) {
                    String[] parts = entry.split(":");
                    Material m = Material.matchMaterial(parts[0].trim());
                    if (m == null) continue;
                    int max = parts.length > 1 ? Math.max(1, Integer.parseInt(parts[1].trim())) : 1;
                    int amt = rng.nextInt(1, max + 1);
                    inv.setItem(rng.nextInt(inv.getSize()), new ItemStack(m, amt));
                }
            }
            Location at = box.getLocation();
            active.add(at);
            w.strikeLightningEffect(at);
            Platform.broadcast(Component.text("★ Supply drop landed at " + x + ", " + at.getBlockY() + ", " + z + " in " + w.getName() + "!", Ui.ACCENT));
            return at;
        }
    }

    /** Public player warps: /pwarp set|del|list|<name>. */
    public static class PlayerWarps extends Mod {
        private final Map<UUID, Long> cooldowns = new HashMap<>();

        @Override protected void onStart() {
            command("pwarp", null, (s, a) -> {
                if (a.length == 0 || a[0].equalsIgnoreCase("list")) {
                    Set<String> names = hb.store.keys("pwarps");
                    Ui.info(s, names.isEmpty() ? "No player warps yet. /pwarp set <name>" : "Player warps: " + String.join(", ", names));
                    return;
                }
                Player p = Ui.player(s);
                String sub = a[0].toLowerCase(Locale.ROOT);
                if (sub.equals("set")) {
                    if (a.length < 2) throw new IllegalArgumentException("/pwarp set <name>");
                    String name = clean(a[1]);
                    String owner = hb.store.getString("pwarps." + name + ".owner");
                    if (owner != null && !owner.equals(p.getUniqueId().toString()) && !p.hasPermission("homebase.admin"))
                        throw new IllegalStateException("That warp belongs to someone else.");
                    if (owner == null && owned(p.getUniqueId()) >= i("max_per_player") && !p.hasPermission("homebase.admin"))
                        throw new IllegalStateException("You already have " + i("max_per_player") + " warps.");
                    hb.store.set("pwarps." + name + ".owner", p.getUniqueId().toString());
                    hb.store.set("pwarps." + name + ".by", p.getName());
                    hb.store.set("pwarps." + name + ".loc", p.getLocation());
                    Ui.ok(s, "Public warp '" + name + "' set.");
                    return;
                }
                if (sub.equals("del") || sub.equals("delete") || sub.equals("remove")) {
                    if (a.length < 2) throw new IllegalArgumentException("/pwarp del <name>");
                    String name = clean(a[1]);
                    String owner = hb.store.getString("pwarps." + name + ".owner");
                    if (owner == null) throw new IllegalArgumentException("No warp called '" + name + "'.");
                    if (!owner.equals(p.getUniqueId().toString()) && !p.hasPermission("homebase.admin"))
                        throw new IllegalStateException("That warp belongs to someone else.");
                    hb.store.set("pwarps." + name, null);
                    Ui.ok(s, "Removed warp '" + name + "'.");
                    return;
                }
                String name = clean(a[0]);
                if (!(hb.store.get("pwarps." + name + ".loc") instanceof Location loc) || loc.getWorld() == null) throw new IllegalArgumentException("No warp called '" + name + "'. Try /pwarp list.");
                long now = System.currentTimeMillis();
                if (now < cooldowns.getOrDefault(p.getUniqueId(), 0L) && !exempt(p)) {
                    long left = (cooldowns.get(p.getUniqueId()) - now + 999) / 1000;
                    throw new IllegalStateException("Warp cooldown: " + left + "s.");
                }
                cooldowns.put(p.getUniqueId(), now + i("cooldown") * 1000L);
                p.teleportAsync(loc);
                Ui.ok(s, "Teleported to '" + name + "'.");
            });
        }

        private int owned(UUID id) {
            int n = 0;
            for (String k : hb.store.keys("pwarps")) if (id.toString().equals(hb.store.getString("pwarps." + k + ".owner"))) n++;
            return n;
        }

        private static String clean(String raw) {
            String name = raw.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]", "");
            if (name.isEmpty() || name.length() > 24) throw new IllegalArgumentException("Use 1-24 letters, numbers, _ or -.");
            return name;
        }
    }
}
