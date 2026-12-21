package dev.arena.homebase.modes;

import dev.arena.homebase.core.Ui;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.potion.*;
import org.bukkit.util.Vector;

/**
 * Bliss SMP (original Homebase design inspired by gem SMPs): carry one gem for a passive; tier 2 unlocks its
 * ability (right-click). Energy 0-10: +1 per rewarded kill, -1 per death; at 0 energy your gem goes dark.
 */
public final class BlissMode extends Mode {
    public enum Gem {
        FIRE("Fire", Material.ORANGE_DYE, 0xF97316, false), SPEED("Speed", Material.LIGHT_BLUE_DYE, 0x38BDF8, false),
        STRENGTH("Strength", Material.RED_DYE, 0xEF4444, false), LIFE("Life", Material.LIME_DYE, 0x22C55E, false),
        PUFF("Puff", Material.WHITE_DYE, 0xE5E7EB, false), WEALTH("Wealth", Material.YELLOW_DYE, 0xEAB308, false),
        ASTRA("Astra", Material.NETHER_STAR, 0xA855F7, true), ECLIPSE("Eclipse", Material.ECHO_SHARD, 0x1E1B4B, true);
        public final String label; public final Material item; public final int colour; public final boolean ultimate;
        Gem(String l, Material m, int c, boolean u) { label = l; item = m; colour = c; ultimate = u; }
    }
    public record Held(Gem gem, int tier) {}

    @Override protected void onStart() {
        for (Gem g : Gem.values()) {
            if (g.ultimate) giver("bliss_" + g.name().toLowerCase(Locale.ROOT), () -> gem(g, 2));
            else for (int t = 1; t <= 2; t++) { int tier = t; giver("bliss_" + g.name().toLowerCase(Locale.ROOT) + "_t" + t, () -> gem(g, tier)); }
        }
        giver("bliss_energy", () -> SmpItems.make(Material.AMETHYST_SHARD, "bliss_energy", "Energy Bottle", Ui.mode("bliss"), "Right-click: +1 energy"));
        giver("bliss_upgrader", () -> SmpItems.make(Material.AMETHYST_CLUSTER, "bliss_upgrader", "Gem Upgrader", Ui.mode("bliss"), "Right-click: upgrade your tier 1 gem to tier 2"));
    }

    public static ItemStack gem(Gem g, int tier) {
        return SmpItems.make(g.item, "bliss_gem:" + g.name() + ":" + tier, g.label + " Gem" + (g.ultimate ? " (Ultimate)" : " · Tier " + tier), TextColor.color(g.colour),
            passive(g, tier), tier >= 2 ? "Right-click: " + ability(g) : "Tier 2 unlocks: " + ability(g));
    }
    static String passive(Gem g, int t) {
        return switch (g) {
            case FIRE -> "Fire resistance"; case SPEED -> "Speed " + (t >= 2 ? "II" : "I"); case STRENGTH -> t >= 2 ? "Strength I" : "+5% damage";
            case LIFE -> "+" + (t >= 2 ? 4 : 2) + " hearts"; case PUFF -> "No fall damage"; case WEALTH -> "Luck and Hero of the Village";
            case ASTRA -> "Resistance I, +3 hearts"; case ECLIPSE -> "Night vision, Strength I";
        };
    }
    static String ability(Gem g) {
        return switch (g) {
            case FIRE -> "set nearby enemies on fire"; case SPEED -> "dash forward"; case STRENGTH -> "Strength II for 8s";
            case LIFE -> "heal 6 hearts"; case PUFF -> "launch up with slow falling"; case WEALTH -> "repair your held item by 25%";
            case ASTRA -> "pull enemies in and weaken them"; case ECLIPSE -> "blind and darken enemies for 6s";
        };
    }

    public static Held held(Player p) {
        String t = SmpItems.carried(p, "bliss_gem:");
        if (t == null) return null;
        String[] parts = t.split(":");
        try { return new Held(Gem.valueOf(parts[1]), Integer.parseInt(parts[2])); } catch (Exception e) { return null; }
    }
    public int energy(Player p) { return Math.max(0, Math.min(10, pint(p, "energy", i("start_energy")))); }
    private void energy(Player p, int v) { pset(p, "energy", Math.max(0, Math.min(10, v))); }
    private Held active(Player p) { Held h = held(p); return h == null || energy(p) <= 0 ? null : h; }

    @Override public void effects(Player p, Effects sink) {
        Held h = active(p);
        if (h == null) return;
        switch (h.gem()) {
            case FIRE -> sink.want(PotionEffectType.FIRE_RESISTANCE, 0);
            case SPEED -> sink.want(PotionEffectType.SPEED, h.tier() >= 2 ? 1 : 0);
            case STRENGTH -> { if (h.tier() >= 2) sink.want(PotionEffectType.STRENGTH, 0); }
            case WEALTH -> { sink.want(PotionEffectType.LUCK, 0); sink.want(PotionEffectType.HERO_OF_THE_VILLAGE, 0); }
            case ASTRA -> sink.want(PotionEffectType.RESISTANCE, 0);
            case ECLIPSE -> { sink.want(PotionEffectType.NIGHT_VISION, 0); sink.want(PotionEffectType.STRENGTH, 0); }
            default -> {}
        }
    }
    @Override public double health(Player p) {
        Held h = active(p);
        if (h == null) return 0;
        return h.gem() == Gem.LIFE ? (h.tier() >= 2 ? 8 : 4) : h.gem() == Gem.ASTRA ? 6 : 0;
    }
    @Override public double damage(Player a) {
        double m = 1.0 + (energy(a) - 5) * 0.02;
        Held h = active(a);
        if (h != null && h.gem() == Gem.STRENGTH && h.tier() == 1) m *= 1.05;
        return m;
    }
    @Override public double power(Player p) { return (energy(p) - 5) * 0.5; }
    @Override public void kill(Player k, Player v, boolean rewarded) { if (!rewarded) spared.add(v.getUniqueId()); else { energy(k, energy(k) + 1); k.sendActionBar(Component.text("Energy " + energy(k) + "/10", Ui.mode("bliss"))); } }
    @Override public void death(Player v, Player killer) {
        if (wasSpared(v)) return;
        energy(v, energy(v) - 1);
        if (energy(v) == 0) v.sendMessage(Component.text("Your energy hit 0: your gem has gone dark until you gain energy.", Ui.mode("bliss")));
    }
    @Override public String suffix(Player p) { return "◆" + energy(p); }
    @Override public List<String> state(Player p) {
        Held h = held(p);
        return List.of("Energy: " + energy(p) + "/10", "Gem: " + (h == null ? "none" : h.gem().label + (h.gem().ultimate ? " (ultimate)" : " tier " + h.tier())));
    }
    @Override public String rules() {
        return "Bliss: carry one gem for its passive. Tier 2 gems unlock a right-click ability (cooldown " + i("cooldown1") + "s, ultimates " + i("cooldown2") + "s). "
            + "Energy goes up by 1 per kill and down by 1 per death (0-10); energy above 5 adds damage, below 5 removes it, and at 0 your gem stops working. "
            + "Gems: Fire, Speed, Strength, Life, Puff, Wealth, plus the Astra and Eclipse ultimate gems.";
    }
    @Override public void starter(Player p) {
        if (!b("starter")) return;
        Gem[] normal = Arrays.stream(Gem.values()).filter(g -> !g.ultimate).toArray(Gem[]::new);
        p.getInventory().addItem(gem(normal[ThreadLocalRandom.current().nextInt(normal.length)], 1));
    }

    @EventHandler(ignoreCancelled = true)
    public void fall(EntityDamageEvent e) {
        if (e.getCause() != EntityDamageEvent.DamageCause.FALL || !(e.getEntity() instanceof Player p)) return;
        Held h = active(p);
        if (h != null && h.gem() == Gem.PUFF) e.setCancelled(true);
    }

    @EventHandler
    public void use(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND || (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK)) return;
        Player p = e.getPlayer();
        ItemStack it = p.getInventory().getItemInMainHand();
        String tag = SmpItems.tag(it);
        if (tag == null) return;
        if (tag.equals("bliss_energy")) {
            e.setCancelled(true);
            if (energy(p) >= 10) { p.sendActionBar(Component.text("Energy is full", Ui.WARN)); return; }
            SmpItems.consumeOne(p, it); energy(p, energy(p) + 1); hb.refreshName(p);
            p.sendActionBar(Component.text("Energy " + energy(p) + "/10", Ui.mode("bliss")));
        } else if (tag.equals("bliss_upgrader")) {
            e.setCancelled(true);
            for (ItemStack i : p.getInventory().getContents()) {
                String t = SmpItems.tag(i);
                if (t != null && t.startsWith("bliss_gem:") && t.endsWith(":1")) {
                    Gem g = Gem.valueOf(t.split(":")[1]);
                    i.setAmount(0);
                    p.getInventory().addItem(gem(g, 2));
                    SmpItems.consumeOne(p, it);
                    p.sendMessage(Component.text(g.label + " gem upgraded to tier 2.", Ui.mode("bliss")));
                    return;
                }
            }
            p.sendActionBar(Component.text("No tier 1 gem to upgrade", Ui.WARN));
        } else if (tag.startsWith("bliss_gem:")) {
            e.setCancelled(true);
            String[] parts = tag.split(":");
            Gem g = Gem.valueOf(parts[1]);
            int tier = Integer.parseInt(parts[2]);
            if (tier < 2) { p.sendActionBar(Component.text("Tier 2 unlocks this gem's ability", Ui.GREY)); return; }
            if (energy(p) <= 0) { p.sendActionBar(Component.text("Your gem is dark (0 energy)", Ui.BAD)); return; }
            long left = cooldown(p, "gem", g.ultimate ? i("cooldown2") : i("cooldown1"));
            if (left > 0) { p.sendActionBar(Component.text(g.label + " ready in " + left + "s", Ui.GREY)); return; }
            ability(p, g);
        }
    }

    private List<LivingEntity> enemies(Player p, double r) {
        List<LivingEntity> l = new ArrayList<>();
        for (Entity en : p.getNearbyEntities(r, r, r))
            if (en instanceof Player o && o.getGameMode() == GameMode.SURVIVAL || en instanceof Mannequin && hb.bots.isBot(en)) l.add((LivingEntity) en);
        return l;
    }

    private void ability(Player p, Gem g) {
        World w = p.getWorld();
        switch (g) {
            case FIRE -> { for (LivingEntity t : enemies(p, 6)) t.setFireTicks(100); w.spawnParticle(Particle.FLAME, p.getLocation(), 80, 3, 1, 3, 0.02); w.playSound(p, Sound.ITEM_FIRECHARGE_USE, 1, 1); }
            case SPEED -> { p.setVelocity(p.getLocation().getDirection().multiply(1.8).setY(0.35)); w.playSound(p, Sound.ENTITY_BREEZE_JUMP, 1, 1.4f); }
            case STRENGTH -> p.addPotionEffect(new PotionEffect(PotionEffectType.STRENGTH, 160, 1));
            case LIFE -> { var max = p.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH); p.setHealth(Math.min(max == null ? 20 : max.getValue(), p.getHealth() + 12)); w.spawnParticle(Particle.HEART, p.getLocation().add(0, 2, 0), 8, 0.5, 0.3, 0.5); }
            case PUFF -> { p.setVelocity(new Vector(0, 1.6, 0)); p.addPotionEffect(new PotionEffect(PotionEffectType.SLOW_FALLING, 120, 0)); w.playSound(p, Sound.ENTITY_WIND_CHARGE_WIND_BURST, 1, 1); }
            case WEALTH -> {
                ItemStack i = p.getInventory().getItemInOffHand();
                if (!(i.getItemMeta() instanceof Damageable d) || i.getType().getMaxDurability() <= 0) { p.sendActionBar(Component.text("Hold a damaged item in your off hand", Ui.WARN)); return; }
                d.setDamage(Math.max(0, d.getDamage() - i.getType().getMaxDurability() / 4)); i.setItemMeta(d);
                w.playSound(p, Sound.BLOCK_ANVIL_USE, 0.6f, 1.6f);
            }
            case ASTRA -> { for (LivingEntity t : enemies(p, 10)) { t.setVelocity(p.getLocation().toVector().subtract(t.getLocation().toVector()).normalize().multiply(1.2).setY(0.3)); t.addPotionEffect(new PotionEffect(PotionEffectType.WEAKNESS, 120, 0)); } w.spawnParticle(Particle.REVERSE_PORTAL, p.getLocation(), 200, 5, 2, 5, 0.1); }
            case ECLIPSE -> { for (LivingEntity t : enemies(p, 12)) { t.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 120, 0)); t.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, 120, 0)); } w.playSound(p, Sound.ENTITY_WARDEN_SONIC_BOOM, 0.6f, 0.6f); }
        }
        p.sendActionBar(Component.text(g.label + " gem used", Ui.mode("bliss")));
    }
}
