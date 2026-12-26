package com.apexpvp.combat;

import com.apexpvp.ApexPlayer;
import com.apexpvp.ApexPvP;
import com.apexpvp.PlayerState;
import com.apexpvp.match.Match;
import com.apexpvp.match.MatchState;
import com.apexpvp.match.Participant;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.data.type.RespawnAnchor;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

/**
 * Match combat rules: invulnerability outside FIGHTING, friendly fire, boxing and sumo, lethal-hit interception
 * (no death screen; totems still pop), void/sumo falls, regeneration and hunger rules, and buffered per-match stats.
 */
public final class CombatListener implements Listener {
    private final ApexPvP plugin;

    public CombatListener(ApexPvP plugin) { this.plugin = plugin; }

    private ApexPlayer ap(Entity e) { return e instanceof Player p ? plugin.profiles().get(p.getUniqueId()) : null; }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void gate(EntityDamageEvent e) {
        ApexPlayer victim = ap(e.getEntity());
        if (victim == null) return;
        if (!victim.inMatch()) {
            // Lobby, queue, editor and spectators never take damage.
            if (victim.state() != PlayerState.MATCH) e.setCancelled(true);
            return;
        }
        Match m = victim.match();
        if (m.state != MatchState.FIGHTING || !victim.participant().alive) { e.setCancelled(true); return; }
        if (e.getCause() == EntityDamageEvent.DamageCause.FALL && !m.kit.rules.fallDamage()) { e.setCancelled(true); return; }
        if (e instanceof EntityDamageByEntityEvent by) {
            UUID who = plugin.combat().responsible(by.getDamager());
            Participant attacker = who == null ? null : m.participant(who);
            if (who != null && attacker == null && !who.equals(victim.uuid())) { e.setCancelled(true); return; }
            if (attacker != null && attacker != victim.participant() && attacker.team == victim.participant().team) { e.setCancelled(true); return; }
            if (attacker != null && !attacker.alive) { e.setCancelled(true); return; }
        }
        if ((m.kit.rules.boxing() || m.kit.rules.noDamage() || m.kit.rules.sumo()) && e.getCause() != EntityDamageEvent.DamageCause.VOID) {
            e.setDamage(0);
        }
    }

    /** Mace cooldown (kits with mace-cooldown-ticks): no mace damage while cooling down; a landed mace hit re-locks it. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void maceCooldown(EntityDamageByEntityEvent e) {
        if (!(e.getDamager() instanceof Player p)) return;
        if (e.getCause() != EntityDamageEvent.DamageCause.ENTITY_ATTACK && e.getCause() != EntityDamageEvent.DamageCause.ENTITY_SWEEP_ATTACK) return;
        ApexPlayer ap = plugin.profiles().get(p.getUniqueId());
        if (ap == null || !ap.inMatch()) return;
        int cd = ap.match().kit.rules.maceCooldownTicks();
        if (cd <= 0 || p.getInventory().getItemInMainHand().getType() != Material.MACE) return;
        if (p.hasCooldown(Material.MACE)) { e.setCancelled(true); return; }
        p.setCooldown(Material.MACE, cd);
    }

    /**
     * Instant shield breaks: an axe hit on a blocking fighter always disables the shield this
     * tick (vanilla rolls per hit, and a whiffed roll reads as lag), and the defender's hurt
     * time is cleared so the follow-up swing connects immediately. No scheduling anywhere.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void shieldBreak(EntityDamageByEntityEvent e) {
        if (!plugin.cfg().shieldGuaranteedBreak) return;
        ApexPlayer victimAp = ap(e.getEntity());
        if (victimAp == null || !victimAp.inMatch() || !(e.getEntity() instanceof Player victim)) return;
        if (!(e.getDamager() instanceof Player attacker) || attacker.equals(victim)) return;
        if (!victim.isBlocking() || victim.getCooldown(Material.SHIELD) > 0) return;
        if (!attacker.getInventory().getItemInMainHand().getType().name().endsWith("_AXE")) return;
        victim.setCooldown(Material.SHIELD, plugin.cfg().shieldDisableTicks);
        victim.setNoDamageTicks(0);
        victim.playSound(victim.getLocation(), org.bukkit.Sound.ITEM_SHIELD_BREAK, 0.8f, 1f);
        attacker.playSound(attacker.getLocation(), org.bukkit.Sound.ITEM_SHIELD_BREAK, 0.6f, 1.1f);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void boxing(EntityDamageByEntityEvent e) {
        ApexPlayer victim = ap(e.getEntity());
        if (victim == null || !victim.inMatch()) return;
        Match m = victim.match();
        if (!m.kit.rules.boxing() || !(e.getDamager() instanceof Player)) return;
        if (e.getCause() != EntityDamageEvent.DamageCause.ENTITY_ATTACK && e.getCause() != EntityDamageEvent.DamageCause.ENTITY_SWEEP_ATTACK) return;
        Participant attacker = m.participant(e.getDamager().getUniqueId());
        if (attacker == null) return;
        attacker.boxingHits++;
        if (attacker.boxingHits >= m.kit.rules.boxingHits()) {
            Bukkit.getScheduler().runTask(plugin, () -> plugin.matches().eliminate(m, victim.participant(), attacker, attacker.boxingHits + " hits"));
        }
    }

    /** Lethal damage is intercepted so nobody sees a death screen; totems in either hand still work. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void lethal(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        ApexPlayer victim = plugin.profiles().get(p.getUniqueId());
        if (victim == null || !victim.inMatch()) return;
        Match m = victim.match();
        Participant part = victim.participant();
        double total = p.getHealth() + p.getAbsorptionAmount();
        boolean voidDamage = e.getCause() == EntityDamageEvent.DamageCause.VOID;
        if (!voidDamage && e.getFinalDamage() < total) return;
        boolean totem = !voidDamage && e.getCause() != EntityDamageEvent.DamageCause.KILL
            && (p.getInventory().getItemInMainHand().getType() == Material.TOTEM_OF_UNDYING || p.getInventory().getItemInOffHand().getType() == Material.TOTEM_OF_UNDYING);
        if (totem) return;
        e.setCancelled(true);
        recordDamage(m, e, part, Math.min(total, e.getFinalDamage()));
        Participant killer = plugin.matches().recentAttacker(m, part);
        plugin.matches().eliminate(m, part, killer, cause(e));
    }

    private static String cause(EntityDamageEvent e) {
        return switch (e.getCause()) {
            case ENTITY_ATTACK, ENTITY_SWEEP_ATTACK -> "melee";
            case PROJECTILE -> "projectile";
            case ENTITY_EXPLOSION, BLOCK_EXPLOSION -> "explosion";
            case FALL -> "fall damage";
            case VOID -> "the void";
            case FIRE, FIRE_TICK, LAVA, HOT_FLOOR -> "fire";
            case MAGIC, POISON, WITHER -> "magic";
            default -> e.getCause().name().toLowerCase(java.util.Locale.ROOT).replace('_', ' ');
        };
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void stats(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        ApexPlayer victim = plugin.profiles().get(p.getUniqueId());
        if (victim == null || !victim.inMatch()) return;
        recordDamage(victim.match(), e, victim.participant(), e.getFinalDamage());
        victim.hpDirty = true;
        victim.tabDirty = true;
    }

    private void recordDamage(Match m, EntityDamageEvent e, Participant victim, double amount) {
        UUID who = null;
        if (e instanceof EntityDamageByEntityEvent by) who = plugin.combat().responsible(by.getDamager());
        else if (e.getCause() == EntityDamageEvent.DamageCause.BLOCK_EXPLOSION) who = plugin.combat().anchorNear(e.getEntity().getLocation());
        victim.damageTaken += amount;
        if (who == null || who.equals(victim.uuid)) return;
        Participant attacker = m.participant(who);
        if (attacker == null) return;
        victim.lastAttacker = who;
        victim.lastAttackedAt = System.currentTimeMillis();
        attacker.damageDealt += amount;
        boolean melee = e.getCause() == EntityDamageEvent.DamageCause.ENTITY_ATTACK || e.getCause() == EntityDamageEvent.DamageCause.ENTITY_SWEEP_ATTACK;
        if (melee || e.getCause() == EntityDamageEvent.DamageCause.PROJECTILE) {
            attacker.hits++;
            attacker.combo++;
            attacker.lastComboHitAt = victim.lastAttackedAt;
            if (attacker.combo > attacker.maxCombo) attacker.maxCombo = attacker.combo;
            if (melee) victim.combo = 0;
        }
        Player ap = Bukkit.getPlayer(who);
        if (ap != null && e.getEntity() instanceof Player vp) plugin.display().onHit(ap, vp, amount, attacker);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void healed(EntityRegainHealthEvent e) {
        ApexPlayer ap = ap(e.getEntity());
        if (ap != null) {
            ap.hpDirty = true; ap.tabDirty = true;
            if (e.getEntity() instanceof Player p) plugin.display().refreshPlayer(p);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void regen(EntityRegainHealthEvent e) {
        ApexPlayer ap = ap(e.getEntity());
        if (ap == null || !ap.inMatch()) return;
        if (!ap.match().kit.rules.naturalRegen()
            && (e.getRegainReason() == EntityRegainHealthEvent.RegainReason.SATIATED || e.getRegainReason() == EntityRegainHealthEvent.RegainReason.REGEN)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void hunger(FoodLevelChangeEvent e) {
        ApexPlayer ap = ap(e.getEntity());
        if (ap == null) return;
        boolean hungerOn = ap.inMatch() && ap.match().kit.rules.hunger() && ap.match().state == MatchState.FIGHTING;
        if (!hungerOn && e.getFoodLevel() < ((Player) e.getEntity()).getFoodLevel()) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void consume(PlayerItemConsumeEvent e) {
        ApexPlayer ap = plugin.profiles().get(e.getPlayer().getUniqueId());
        if (ap == null || !ap.inMatch()) return;
        Material t = e.getItem().getType();
        if (t == Material.GOLDEN_APPLE || t == Material.ENCHANTED_GOLDEN_APPLE) ap.participant().gapples++;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void launch(ProjectileLaunchEvent e) {
        if (!(e.getEntity().getShooter() instanceof Player p)) return;
        ApexPlayer ap = plugin.profiles().get(p.getUniqueId());
        if (ap == null || !ap.inMatch()) return;
        if (e.getEntity() instanceof EnderPearl) {
            ap.participant().pearls++;
            int cd = ap.match().kit.rules.pearlCooldownTicks();
            if (cd >= 0) p.setCooldown(Material.ENDER_PEARL, cd); // immediate: no extra tick of cooldown latency
        }
        if (e.getEntity() instanceof ThrownPotion) ap.participant().potsThrown++;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void splash(PotionSplashEvent e) {
        if (!(e.getEntity().getShooter() instanceof Player p)) return;
        ApexPlayer ap = plugin.profiles().get(p.getUniqueId());
        if (ap == null || !ap.inMatch()) return;
        // A healing potion counts as missed when it reaches the thrower at under half strength.
        boolean healing = false;
        for (org.bukkit.potion.PotionEffect fx : e.getPotion().getEffects()) if (fx.getType().equals(org.bukkit.potion.PotionEffectType.INSTANT_HEALTH)) healing = true;
        if (!healing && e.getPotion().getPotionMeta().getBasePotionType() != null) {
            org.bukkit.potion.PotionType base = e.getPotion().getPotionMeta().getBasePotionType();
            healing = base == org.bukkit.potion.PotionType.HEALING || base == org.bukkit.potion.PotionType.STRONG_HEALING;
        }
        if (healing && e.getIntensity(p) < 0.5) ap.participant().potsMissed++;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void totem(EntityResurrectEvent e) {
        ApexPlayer ap = ap(e.getEntity());
        if (ap != null && ap.inMatch()) ap.participant().totems++;
        if (ap != null) ap.hpDirty = true;
    }

    /** Ownership for kill credit on crystals and TNT minecarts. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void placeEntity(EntityPlaceEvent e) {
        if (e.getPlayer() == null) return;
        if (e.getEntity() instanceof EnderCrystal || e.getEntity() instanceof org.bukkit.entity.minecart.ExplosiveMinecart) plugin.combat().own(e.getEntity(), e.getPlayer());
    }

    /** The player who breaks a crystal or ignites a cart is responsible for its explosion. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void hitExplosive(EntityDamageByEntityEvent e) {
        if (!(e.getEntity() instanceof EnderCrystal || e.getEntity() instanceof org.bukkit.entity.minecart.ExplosiveMinecart)) return;
        UUID who = plugin.combat().responsible(e.getDamager());
        Player p = who == null ? null : Bukkit.getPlayer(who);
        if (p != null) plugin.combat().own(e.getEntity(), p);
    }

    /** Respawn anchors explode outside the Nether: remember who used it (spec section 5). */
    @EventHandler(priority = EventPriority.MONITOR)
    public void anchor(PlayerInteractEvent e) {
        if (e.getAction() == Action.RIGHT_CLICK_BLOCK || e.getAction() == Action.RIGHT_CLICK_AIR) {
            ApexPlayer ap = plugin.profiles().get(e.getPlayer().getUniqueId());
            if (ap != null) ap.lastRightClickTick = Bukkit.getCurrentTick();
        }
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getHand() != EquipmentSlot.HAND) return;
        Block b = e.getClickedBlock();
        if (b == null || b.getType() != Material.RESPAWN_ANCHOR || b.getWorld().getEnvironment() == org.bukkit.World.Environment.NETHER) return;
        if (!(b.getBlockData() instanceof RespawnAnchor ra) || ra.getCharges() == 0) return;
        ItemStack hand = e.getPlayer().getInventory().getItemInMainHand();
        if (hand.getType() == Material.GLOWSTONE && ra.getCharges() < ra.getMaximumCharges()) return;
        plugin.combat().anchor(b.getLocation(), e.getPlayer());
    }

    /** Void falls and sumo ring-outs. Allocation-free: only compares numbers on players in a fight. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void move(PlayerMoveEvent e) {
        if (e.getPlayer().getWorld() != plugin.arenas().world()) return;
        Location to = e.getTo();
        Location from = e.getFrom();
        if (from.getY() == to.getY() && from.getBlockX() == to.getBlockX() && from.getBlockZ() == to.getBlockZ()) return;
        ApexPlayer ap = plugin.profiles().get(e.getPlayer().getUniqueId());
        if (ap == null || !ap.inMatch()) return;
        Match m = ap.match();
        if (m.state != MatchState.FIGHTING || !ap.participant().alive) return;
        boolean sumo = m.kit.rules.sumo();
        if (to.getY() < m.arena.deathY(sumo || m.kit.rules.voidDeath())
            || (sumo && to.getBlock().isLiquid())) {
            Participant killer = plugin.matches().recentAttacker(m, ap.participant());
            plugin.matches().eliminate(m, ap.participant(), killer, sumo ? "fell off" : "the void");
        } else if (!sumo) {
            borderDamage(e.getPlayer(), m, to);
        }
    }

    /** Cached once at class load instead of a registry lookup + allocation on every border hit. */
    private static final org.bukkit.damage.DamageSource BORDER_SOURCE = createBorderSource();

    private static org.bukkit.damage.DamageSource createBorderSource() {
        var type = org.bukkit.Registry.DAMAGE_TYPE.get(org.bukkit.NamespacedKey.minecraft("world_border"));
        return type == null ? null : org.bukkit.damage.DamageSource.builder(type).build();
    }

    /**
     * Vanilla-style world border: crossing the arena footprint is allowed, but the
     * fighter takes escalating world-border damage the deeper outside they go
     * (throttled naturally by vanilla invulnerability ticks). No push-back, no
     * rubber-banding — allocation-free, only arithmetic on block-change moves.
     */
    private void borderDamage(Player p, Match m, Location to) {
        var a = m.arena;
        double dx = Math.max(a.originX - to.getX(), to.getX() - (a.originX + a.sizeX));
        double dz = Math.max(a.originZ - to.getZ(), to.getZ() - (a.originZ + a.sizeZ));
        double beyond = Math.max(dx, dz);
        if (beyond <= 0) return;
        if (p.getNoDamageTicks() > 0) return; // vanilla throttle: one hit + one warning per invulnerability window
        double amount = Math.min(10.0, Math.max(0.5, beyond * 0.2));
        if (BORDER_SOURCE != null) p.damage(amount, BORDER_SOURCE);
        else p.damage(amount);
        p.sendActionBar(com.apexpvp.config.Messages.mm("<red>Outside the arena — turn back!"));
    }

    /** Freeze during the countdown: rotation allowed, position locked. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void freeze(PlayerMoveEvent e) {
        if (e.getPlayer().getWorld() != plugin.arenas().world()) return;
        Location to = e.getTo(), from = e.getFrom();
        if (from.getX() == to.getX() && from.getZ() == to.getZ() && to.getY() <= from.getY()) return;
        ApexPlayer ap = plugin.profiles().get(e.getPlayer().getUniqueId());
        if (ap == null || !ap.inMatch() || ap.match().state != MatchState.COUNTDOWN) return;
        to.setX(from.getX());
        to.setZ(from.getZ());
        if (to.getY() > from.getY()) to.setY(from.getY());
        e.setTo(to);
    }
}
