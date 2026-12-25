package dev.arena.homebase.modes;

import dev.arena.homebase.HomebasePlugin;
import dev.arena.homebase.core.*;
import java.time.LocalDate;
import java.util.*;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.potion.*;
import org.bukkit.scheduler.BukkitTask;

/** Combines all running SMP modes: damage cap, effect max-not-sum, heart ownership, snowball guard, rotation. */
public final class Resolver implements Listener {
    private final HomebasePlugin hb;
    private final NamespacedKey healthKey;
    private final Map<String, Long> lastKill = new HashMap<>();
    private List<Mode> modes = List.of();
    private boolean listening;
    private BukkitTask tick, rotation;

    public Resolver(HomebasePlugin hb) {
        this.hb = hb;
        this.healthKey = new NamespacedKey(hb, "modes_health");
        rotation = Bukkit.getScheduler().runTaskTimer(hb, this::rotate, 200L, 20L * 60 * 10);
    }

    public List<Mode> modes() { return modes; }
    public Set<String> ids() { Set<String> s = new LinkedHashSet<>(); for (Mode m : modes) s.add(m.feature().id); return s; }
    private Feature cfg() { return FeatureRegistry.STACKING; }
    private int ci(String k) { return hb.settings.i(cfg(), k); }

    public List<String> priority() { return Parse.list(hb.settings.s(cfg(), "priority")); }

    public void refresh() {
        List<String> order = priority();
        List<Mode> list = new ArrayList<>();
        for (Feature f : hb.registry.in(Feature.Cat.PLUGINS)) { Mode m = hb.modules.get(f.id, Mode.class); if (m != null) list.add(m); }
        list.sort(Comparator.comparingInt(m -> { int i = order.indexOf(m.feature().id); return i < 0 ? 99 : i; }));
        modes = List.copyOf(list);
        if (!modes.isEmpty() && !listening) {
            Bukkit.getPluginManager().registerEvents(this, hb);
            tick = Bukkit.getScheduler().runTaskTimer(hb, this::tick, 20L, 20L);
            listening = true;
        } else if (modes.isEmpty() && listening) {
            HandlerList.unregisterAll(this);
            tick.cancel();
            listening = false;
            for (Player p : Bukkit.getOnlinePlayers()) setHealth(p, 0);
        }
        for (Player p : Bukkit.getOnlinePlayers()) hb.refreshName(p);
    }

    public List<String> notes() {
        return Stacking.notes(ids(), hb.settings.s(cfg(), "health_owner"), ci("max_damage_percent"), hb.settings.b(cfg(), "snowball_guard"));
    }

    public double power(Player p) { double s = 0; for (Mode m : modes) s += m.power(p); return s; }

    private void tick() {
        int maxLevel = ci("max_effect_level");
        boolean lifestealOwns = hb.settings.s(cfg(), "health_owner").equals("lifesteal") && modes.stream().anyMatch(Mode::ownsHealth);
        for (Player p : Bukkit.getOnlinePlayers()) {
            Map<PotionEffectType, List<Integer>> want = new HashMap<>();
            List<Double> hp = new ArrayList<>();
            for (Mode m : modes) {
                try {
                    m.effects(p, (type, amp) -> want.computeIfAbsent(type, k -> new ArrayList<>()).add(amp));
                    if (!lifestealOwns || m.ownsHealth()) hp.add(m.health(p));
                } catch (Exception e) { hb.getLogger().warning(m.feature().id + " tick failed: " + e); }
            }
            want.forEach((type, amps) -> {
                int amp = Stacking.effect(amps, maxLevel);
                if (amp >= 0) p.addPotionEffect(new PotionEffect(type, 70, amp, true, false, true));
            });
            setHealth(p, Stacking.maxHealth(hp, ci("max_hearts")) - 20);
        }
    }

    private void setHealth(Player p, double bonus) {
        AttributeInstance a = p.getAttribute(Attribute.MAX_HEALTH);
        if (a == null) return;
        AttributeModifier old = a.getModifier(healthKey);
        if (old != null && Math.abs(old.getAmount() - bonus) < 0.01) return;
        if (old != null) a.removeModifier(healthKey);
        if (Math.abs(bonus) > 0.01) a.addModifier(new AttributeModifier(healthKey, bonus, AttributeModifier.Operation.ADD_NUMBER, EquipmentSlotGroup.ANY));
        if (p.getHealth() > a.getValue()) p.setHealth(a.getValue());
    }

    static Player attacker(Entity damager) {
        if (damager instanceof Player p) return p;
        if (damager instanceof Projectile pr && pr.getShooter() instanceof Player p) return p;
        return null;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void damage(EntityDamageByEntityEvent e) {
        Player a = attacker(e.getDamager());
        if (a == null) return;
        List<Double> parts = new ArrayList<>();
        for (Mode m : modes) parts.add(m.damage(a));
        double mult = Stacking.damage(parts, ci("max_damage_percent") / 100.0);
        if (Math.abs(mult - 1.0) > 0.001) e.setDamage(e.getDamage() * mult);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void death(PlayerDeathEvent e) {
        Player victim = e.getEntity();
        Player killer = victim.getKiller();
        if (killer != null && !killer.equals(victim)) {
            String key = killer.getUniqueId() + ">" + victim.getUniqueId();
            long now = System.currentTimeMillis();
            Long last = lastKill.put(key, now);
            boolean rewarded = Stacking.rewarded(hb.settings.b(cfg(), "snowball_guard"), power(killer), power(victim), ci("power_gap"),
                last == null ? -1 : now - last, ci("farm_cooldown_minutes") * 60_000L);
            for (Mode m : modes) { try { m.kill(killer, victim, rewarded); } catch (Exception ex) { hb.getLogger().warning(m.feature().id + " kill failed: " + ex); } }
            if (!rewarded) killer.sendMessage(Component.text("No kill rewards: that player was much weaker or you killed them too recently.", Ui.WARN));
        }
        for (Mode m : modes) { try { m.death(victim, killer); } catch (Exception ex) { hb.getLogger().warning(m.feature().id + " death failed: " + ex); } }
        Bukkit.getScheduler().runTask(hb, () -> { if (victim.isOnline()) hb.refreshName(victim); if (killer != null && killer.isOnline()) hb.refreshName(killer); });
    }

    @EventHandler
    public void join(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        if (!p.hasPlayedBefore()) for (Mode m : modes) m.starter(p);
        hb.refreshName(p);
    }

    /** Seasonal rotation: switches the enabled SMP modes to the current season's set. */
    private void rotate() {
        if (!hb.settings.b(cfg(), "rotation")) return;
        String[] seasons = hb.settings.s(cfg(), "rotation_sets").split("\\|");
        int idx = Stacking.season(LocalDate.now().toEpochDay(), ci("rotation_weeks"), seasons.length);
        if (idx < 0) return;
        Set<String> want = new HashSet<>(Arrays.asList(seasons[idx].trim().split("\\+")));
        boolean changed = false;
        for (Feature f : hb.registry.in(Feature.Cat.PLUGINS)) {
            boolean on = want.contains(f.id);
            if (hb.settings.enabled(f) != on) { hb.settings.setEnabled(f, on); hb.modules.apply(f); changed = true; }
        }
        if (changed) { hb.settings.save(); hb.getLogger().info("Seasonal rotation: active modes now " + want); }
    }

    public void shutdown() {
        if (rotation != null) rotation.cancel();
        if (tick != null) tick.cancel();
        HandlerList.unregisterAll(this);
        for (Player p : Bukkit.getOnlinePlayers()) setHealth(p, 0);
    }
}
