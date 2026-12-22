package dev.arena.homebase.modules;

import dev.arena.homebase.core.*;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.*;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

/**
 * Boss fights (original designs). Each boss is a vanilla mob made bigger and tougher, with a health bar for everyone
 * nearby, timed special attacks and its own drops. Spawn with /homebase boss <wither_king|warden|null_titan> [here].
 */
public final class BossMods {
    private BossMods() {}

    public abstract static class Boss extends Mod {
        private final Map<UUID, BossBar> bars = new HashMap<>();
        private int beat;
        protected abstract String key();
        protected abstract String title();
        protected abstract TextColor colour();
        protected abstract BossBar.Color barColour();
        protected abstract EntityType type();
        protected abstract double scale();
        protected abstract void dress(LivingEntity e);
        /** Runs every 2 seconds for each living boss of this kind. */
        protected abstract void attack(LivingEntity boss, List<Player> near, int beat);
        protected abstract List<ItemStack> loot();

        private NamespacedKey tag() { return new NamespacedKey(hb, "boss"); }
        public boolean isBoss(Entity e) { return key().equals(e.getPersistentDataContainer().get(tag(), PersistentDataType.STRING)); }

        @Override protected void onStart() {
            sub(key().replace("_", ""), (s, a) -> {
                String what = a.length == 0 ? "spawn" : a[0].toLowerCase(Locale.ROOT);
                if (what.equals("kill")) {
                    int n = 0;
                    for (UUID id : new ArrayList<>(bars.keySet())) { Entity e = Bukkit.getEntity(id); if (e != null) { e.remove(); n++; } drop(id); }
                    Ui.ok(s, "Removed " + n + " " + title() + ".");
                    return;
                }
                Player p = Ui.player(s);
                if (bars.size() >= i("max_alive")) throw new IllegalStateException("Already " + bars.size() + " " + title() + " alive (max " + i("max_alive") + ").");
                Location at = p.getLocation().add(p.getLocation().getDirection().setY(0).normalize().multiply(6));
                at.setY(p.getWorld().getHighestBlockYAt(at) + 1);
                spawn(at);
                Ui.ok(s, title() + " spawned. /homebase " + key().replace("_", "") + " kill to remove it.");
            });
            every(40, () -> {
                beat++;
                for (UUID id : new ArrayList<>(bars.keySet())) {
                    Entity e = Bukkit.getEntity(id);
                    if (!(e instanceof LivingEntity boss) || boss.isDead() || !boss.isValid()) { drop(id); continue; }
                    List<Player> near = new ArrayList<>();
                    for (Player p : boss.getWorld().getPlayers()) if (p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE) if (p.getLocation().distanceSquared(boss.getLocation()) < 40 * 40) near.add(p);
                    BossBar bar = bars.get(id);
                    for (Player p : Bukkit.getOnlinePlayers()) { if (p.getWorld().equals(boss.getWorld()) && p.getLocation().distanceSquared(boss.getLocation()) < 64 * 64) p.showBossBar(bar); else p.hideBossBar(bar); }
                    if (!near.isEmpty()) {
                        if (boss instanceof Mob m && (m.getTarget() == null || !near.contains(m.getTarget()))) m.setTarget(near.get(ThreadLocalRandom.current().nextInt(near.size())));
                        attack(boss, near, beat);
                    }
                }
            });
        }
        @Override protected void onStop() {
            for (UUID id : new ArrayList<>(bars.keySet())) { Entity e = Bukkit.getEntity(id); if (e != null) e.remove(); drop(id); }
        }
        private void drop(UUID id) { BossBar b = bars.remove(id); if (b != null) for (Player p : Bukkit.getOnlinePlayers()) p.hideBossBar(b); }

        public LivingEntity spawn(Location at) {
            LivingEntity e = (LivingEntity) dev.arena.homebase.core.Platform.spawn(at, type());
            e.getPersistentDataContainer().set(tag(), PersistentDataType.STRING, key());
            e.customName(Component.text(title(), colour()).decorate(TextDecoration.BOLD));
            e.setCustomNameVisible(true);
            e.setRemoveWhenFarAway(false);
            e.setPersistent(false);
            set(e, Attribute.MAX_HEALTH, i("health"));
            e.setHealth(i("health"));
            set(e, Attribute.SCALE, scale());
            set(e, Attribute.KNOCKBACK_RESISTANCE, 0.8);
            AttributeInstance dmg = e.getAttribute(Attribute.ATTACK_DAMAGE);
            if (dmg != null) dmg.setBaseValue(dmg.getBaseValue() * i("damage_percent") / 100.0);
            set(e, Attribute.FOLLOW_RANGE, 48);
            if (e.getEquipment() != null) dress(e);
            BossBar bar = BossBar.bossBar(Component.text(title(), colour()), 1f, barColour(), BossBar.Overlay.NOTCHED_10);
            bars.put(e.getUniqueId(), bar);
            at.getWorld().strikeLightningEffect(at);
            for (Player p : at.getWorld().getPlayers()) if (p.getLocation().distanceSquared(at) < 80 * 80) p.sendMessage(Component.text("☠ " + title() + " has awoken!", colour()));
            return e;
        }
        static void set(LivingEntity e, Attribute a, double v) { AttributeInstance in = e.getAttribute(a); if (in != null) in.setBaseValue(v); }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void hurt(EntityDamageEvent e) {
            if (!(e.getEntity() instanceof LivingEntity boss) || !isBoss(boss)) return;
            BossBar bar = bars.get(boss.getUniqueId());
            AttributeInstance max = boss.getAttribute(Attribute.MAX_HEALTH);
            if (bar != null && max != null) Bukkit.getScheduler().runTask(hb, () -> bar.progress((float) Math.max(0, Math.min(1, boss.getHealth() / max.getValue()))));
        }
        @EventHandler(priority = EventPriority.HIGH)
        public void death(EntityDeathEvent e) {
            if (!isBoss(e.getEntity())) return;
            e.getDrops().clear();
            e.getDrops().addAll(loot());
            e.setDroppedExp(i("xp"));
            drop(e.getEntity().getUniqueId());
            Player k = e.getEntity().getKiller();
            Bukkit.getServer().sendMessage(Component.text("☠ " + title() + " was defeated" + (k == null ? "!" : " by " + k.getName() + "!"), colour()));
        }
        /** Bosses don't take suffocation/fall/drowning damage and can't be pushed into the void by them. */
        @EventHandler(ignoreCancelled = true)
        public void env(EntityDamageEvent e) {
            if (!isBoss(e.getEntity())) return;
            EntityDamageEvent.DamageCause c = e.getCause();
            if (c == EntityDamageEvent.DamageCause.SUFFOCATION || c == EntityDamageEvent.DamageCause.FALL || c == EntityDamageEvent.DamageCause.DROWNING || c == EntityDamageEvent.DamageCause.CRAMMING) e.setCancelled(true);
        }
        /** Minions spawned by a boss don't drop loot (no farming). */
        protected void minion(LivingEntity m) { m.getPersistentDataContainer().set(new NamespacedKey(hb, "boss_minion"), PersistentDataType.BYTE, (byte) 1); m.setPersistent(false); }
        @EventHandler
        public void minionDeath(EntityDeathEvent e) { if (e.getEntity().getPersistentDataContainer().has(new NamespacedKey(hb, "boss_minion"), PersistentDataType.BYTE)) { e.getDrops().clear(); e.setDroppedExp(0); } }

        protected static ItemStack item(Material m, int n) { return new ItemStack(m, n); }
        protected static ItemStack ench(Material m, Enchantment en, int lvl) {
            ItemStack i = new ItemStack(m);
            if (i.getItemMeta() instanceof org.bukkit.inventory.meta.EnchantmentStorageMeta book) { book.addStoredEnchant(en, lvl, true); i.setItemMeta(book); }
            else i.addUnsafeEnchantment(en, lvl);
            return i;
        }
        protected static void pull(Player p, Location to, double strength) {
            Vector v = to.toVector().subtract(p.getLocation().toVector());
            if (v.lengthSquared() < 0.01) return;
            p.setVelocity(v.normalize().multiply(strength).setY(0.35));
        }
    }

    /** A giant wither skeleton king: calls his guard, fires wither skull volleys and leaps at you. */
    public static class WitherKing extends Boss {
        @Override protected String key() { return "wither_king"; }
        @Override protected String title() { return "Wither King"; }
        @Override protected TextColor colour() { return TextColor.color(0x9CA3AF); }
        @Override protected BossBar.Color barColour() { return BossBar.Color.WHITE; }
        @Override protected EntityType type() { return EntityType.WITHER_SKELETON; }
        @Override protected double scale() { return 2.0; }
        @Override protected void dress(LivingEntity e) {
            EntityEquipment q = e.getEquipment();
            q.setHelmet(item(Material.NETHERITE_HELMET, 1)); q.setChestplate(item(Material.NETHERITE_CHESTPLATE, 1));
            q.setItemInMainHand(ench(Material.NETHERITE_SWORD, Enchantment.SHARPNESS, 3));
            q.setHelmetDropChance(0); q.setChestplateDropChance(0); q.setItemInMainHandDropChance(0);
            e.addPotionEffect(new PotionEffect(PotionEffectType.FIRE_RESISTANCE, PotionEffect.INFINITE_DURATION, 0, false, false));
        }
        @Override protected void attack(LivingEntity boss, List<Player> near, int beat) {
            Player t = near.get(ThreadLocalRandom.current().nextInt(near.size()));
            switch (beat % 4) {
                case 0 -> { for (int n = 0; n < 3; n++) { Location l = boss.getLocation().add(ThreadLocalRandom.current().nextInt(-3, 4), 0, ThreadLocalRandom.current().nextInt(-3, 4));
                    LivingEntity g = (LivingEntity) dev.arena.homebase.core.Platform.spawn(l, EntityType.WITHER_SKELETON); minion(g); if (g instanceof Mob m) m.setTarget(t); }
                    boss.getWorld().playSound(boss.getLocation(), Sound.ENTITY_WITHER_AMBIENT, 2f, 0.6f); }
                case 1, 3 -> { for (Player p : near) { WitherSkull sk = boss.launchProjectile(WitherSkull.class, p.getEyeLocation().toVector().subtract(boss.getEyeLocation().toVector()).normalize().multiply(0.8)); sk.setCharged(beat % 8 == 1); } }
                default -> { Vector v = t.getLocation().toVector().subtract(boss.getLocation().toVector()); if (v.lengthSquared() > 4) boss.setVelocity(v.normalize().multiply(1.4).setY(0.6));
                    boss.getWorld().spawnParticle(Particle.SMOKE, boss.getLocation(), 40, 0.6, 0.4, 0.6, 0.02); }
            }
        }
        @Override protected List<ItemStack> loot() { return List.of(item(Material.NETHER_STAR, 1), item(Material.WITHER_SKELETON_SKULL, 3), item(Material.NETHERITE_SCRAP, 4), item(Material.EXPERIENCE_BOTTLE, 32)); }
    }

    /** A tougher Warden that blinds the arena with darkness, sends shockwaves and drags runners back. */
    public static class WardenOverlord extends Boss {
        @Override protected String key() { return "warden"; }
        @Override protected String title() { return "Warden Overlord"; }
        @Override protected TextColor colour() { return TextColor.color(0x0EA5E9); }
        @Override protected BossBar.Color barColour() { return BossBar.Color.BLUE; }
        @Override protected EntityType type() { return EntityType.WARDEN; }
        @Override protected double scale() { return 1.4; }
        @Override protected void dress(LivingEntity e) {}
        @Override protected void attack(LivingEntity boss, List<Player> near, int beat) {
            if (boss instanceof Warden w) for (Player p : near) w.setAnger(p, 150);
            switch (beat % 3) {
                case 0 -> { for (Player p : near) p.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, 120, 0)); boss.getWorld().playSound(boss.getLocation(), Sound.ENTITY_WARDEN_ROAR, 3f, 0.8f); }
                case 1 -> { boss.getWorld().spawnParticle(Particle.SONIC_BOOM, boss.getLocation().add(0, 1, 0), 8, 2, 0.2, 2, 0);
                    for (Player p : near) if (p.getLocation().distanceSquared(boss.getLocation()) < 8 * 8) { p.damage(6 * i("damage_percent") / 100.0, boss); p.setVelocity(p.getLocation().toVector().subtract(boss.getLocation().toVector()).normalize().multiply(1.2).setY(0.5)); } }
                default -> { for (Player p : near) if (p.getLocation().distanceSquared(boss.getLocation()) > 14 * 14) { pull(p, boss.getLocation(), 1.6); p.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 60, 1)); } }
            }
        }
        @Override protected List<ItemStack> loot() { return List.of(item(Material.ECHO_SHARD, 8), item(Material.SCULK_CATALYST, 2), ench(Material.ENCHANTED_BOOK, Enchantment.SWIFT_SNEAK, 3), item(Material.EXPERIENCE_BOTTLE, 32)); }
    }

    /** Null made huge: blinks behind players, pulls everyone into the void rift and summons shades. */
    public static class NullTitan extends Boss {
        @Override protected String key() { return "null_titan"; }
        @Override protected String title() { return "Null Titan"; }
        @Override protected TextColor colour() { return TextColor.color(0x7C3AED); }
        @Override protected BossBar.Color barColour() { return BossBar.Color.PURPLE; }
        @Override protected EntityType type() { return EntityType.ZOMBIE; }
        @Override protected double scale() { return 3.0; }
        @Override protected void dress(LivingEntity e) {
            EntityEquipment q = e.getEquipment();
            ItemStack[] armour = { item(Material.NETHERITE_BOOTS, 1), item(Material.NETHERITE_LEGGINGS, 1), item(Material.NETHERITE_CHESTPLATE, 1), item(Material.NETHERITE_HELMET, 1) };
            q.setArmorContents(armour);
            q.setItemInMainHand(ench(Material.NETHERITE_AXE, Enchantment.SHARPNESS, 4));
            q.setBootsDropChance(0); q.setLeggingsDropChance(0); q.setChestplateDropChance(0); q.setHelmetDropChance(0); q.setItemInMainHandDropChance(0);
            if (e instanceof Zombie z) { z.setAdult(); z.setShouldBurnInDay(false); }
            set(e, Attribute.MOVEMENT_SPEED, 0.3);
            e.addPotionEffect(new PotionEffect(PotionEffectType.FIRE_RESISTANCE, PotionEffect.INFINITE_DURATION, 0, false, false));
        }
        @Override protected void attack(LivingEntity boss, List<Player> near, int beat) {
            Player t = near.get(ThreadLocalRandom.current().nextInt(near.size()));
            World w = boss.getWorld();
            switch (beat % 4) {
                case 0 -> { Location behind = t.getLocation().subtract(t.getLocation().getDirection().setY(0).normalize().multiply(3));
                    behind.setY(w.getHighestBlockYAt(behind) + 1);
                    w.spawnParticle(Particle.PORTAL, boss.getLocation().add(0, 2, 0), 80, 1, 2, 1, 0.5); boss.teleport(behind); w.playSound(behind, Sound.ENTITY_ENDERMAN_TELEPORT, 2f, 0.5f); }
                case 1 -> { for (Player p : near) { pull(p, boss.getLocation(), 1.2); p.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 40, 0)); }
                    w.spawnParticle(Particle.REVERSE_PORTAL, boss.getLocation().add(0, 1, 0), 150, 4, 1, 4, 0.1); }
                case 2 -> { for (int n = 0; n < 2; n++) { LivingEntity s = (LivingEntity) dev.arena.homebase.core.Platform.spawn(boss.getLocation().add(ThreadLocalRandom.current().nextInt(-4, 5), 0, ThreadLocalRandom.current().nextInt(-4, 5)), EntityType.ENDERMAN);
                    minion(s); s.customName(Component.text(dev.arena.homebase.bots.Names.nullName(), colour())); if (s instanceof Mob m) m.setTarget(t); } }
                default -> { w.spawnParticle(Particle.EXPLOSION, boss.getLocation(), 6, 3, 0.2, 3, 0);
                    for (Player p : near) if (p.getLocation().distanceSquared(boss.getLocation()) < 7 * 7) { p.damage(8 * i("damage_percent") / 100.0, boss); p.setVelocity(new Vector(0, 1.1, 0)); } }
            }
        }
        @Override protected List<ItemStack> loot() { return List.of(item(Material.NETHER_STAR, 1), item(Material.CRYING_OBSIDIAN, 16), item(Material.TOTEM_OF_UNDYING, 1), item(Material.ENDER_EYE, 8), item(Material.EXPERIENCE_BOTTLE, 48)); }
    }
}
