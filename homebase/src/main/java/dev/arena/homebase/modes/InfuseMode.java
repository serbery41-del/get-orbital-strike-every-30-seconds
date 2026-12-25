package dev.arena.homebase.modes;

import dev.arena.homebase.core.Ui;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffectType;

/** Infuse SMP (original Homebase design): carry one infusion for a level-1 effect; right-click to spark it to level 2 for a while. */
public final class InfuseMode extends Mode {
    public enum Infusion {
        STRENGTH("Strength", PotionEffectType.STRENGTH, Material.REDSTONE, 0xDC2626), SPEED("Speed", PotionEffectType.SPEED, Material.SUGAR, 0x60A5FA),
        HASTE("Haste", PotionEffectType.HASTE, Material.GOLD_NUGGET, 0xFACC15), REGEN("Regeneration", PotionEffectType.REGENERATION, Material.GHAST_TEAR, 0xF472B6),
        RESISTANCE("Resistance", PotionEffectType.RESISTANCE, Material.IRON_NUGGET, 0x94A3B8), OCEAN("Ocean", PotionEffectType.DOLPHINS_GRACE, Material.PRISMARINE_CRYSTALS, 0x06B6D4),
        FIRE("Fire", PotionEffectType.FIRE_RESISTANCE, Material.MAGMA_CREAM, 0xF97316), JUMP("Leap", PotionEffectType.JUMP_BOOST, Material.RABBIT_FOOT, 0x84CC16);
        public final String label; public final PotionEffectType effect; public final Material item; public final int colour;
        Infusion(String l, PotionEffectType e, Material m, int c) { label = l; effect = e; item = m; colour = c; }
    }
    private final Map<UUID, Long> sparkUntil = new HashMap<>();

    @Override protected void onStart() {
        for (Infusion f : Infusion.values()) giver("infuse_" + f.name().toLowerCase(Locale.ROOT), () -> item(f));
    }
    public static ItemStack item(Infusion f) {
        return SmpItems.make(f.item, "infuse:" + f.name(), f.label + " Infusion", TextColor.color(f.colour), "Carry: " + f.label + " I", "Right-click: spark to level II");
    }
    public static Infusion carried(Player p) {
        String t = SmpItems.carried(p, "infuse:");
        if (t == null) return null;
        try { return Infusion.valueOf(t.substring(7)); } catch (Exception e) { return null; }
    }
    private boolean sparked(Player p) { return sparkUntil.getOrDefault(p.getUniqueId(), 0L) > System.currentTimeMillis(); }

    @Override public void effects(Player p, Effects sink) {
        Infusion f = carried(p);
        if (f == null) return;
        // Fire resistance and dolphin's grace have no level II: sparking them adds a matching bonus effect instead.
        boolean spark = sparked(p);
        if (f == Infusion.FIRE || f == Infusion.OCEAN) {
            sink.want(f.effect, 0);
            if (spark) sink.want(f == Infusion.FIRE ? PotionEffectType.STRENGTH : PotionEffectType.CONDUIT_POWER, 0);
        } else sink.want(f.effect, spark ? 1 : 0);
    }
    @Override public void death(Player v, Player killer) { sparkUntil.remove(v.getUniqueId()); }
    @Override public List<String> state(Player p) {
        Infusion f = carried(p);
        return List.of("Infusion: " + (f == null ? "none" : f.label) + (sparked(p) ? " (sparked)" : ""), "Spark cooldown: " + cooldownLeft(p, "spark") + "s");
    }
    @Override public String rules() {
        return "Infuse: carry one infusion (Strength, Speed, Haste, Regeneration, Resistance, Ocean, Fire or Leap) for its level I effect. Right-click it to spark level II for "
            + i("spark_seconds") + "s (cooldown " + i("spark_cooldown") + "s). Only the first infusion in your inventory counts.";
    }
    @Override public void starter(Player p) {
        if (b("starter")) p.getInventory().addItem(item(Infusion.values()[ThreadLocalRandom.current().nextInt(Infusion.values().length)]));
    }

    @EventHandler
    public void spark(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND || (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK)) return;
        Player p = e.getPlayer();
        String tag = SmpItems.tag(p.getInventory().getItemInMainHand());
        if (tag == null || !tag.startsWith("infuse:")) return;
        e.setCancelled(true);
        long left = cooldown(p, "spark", i("spark_cooldown"));
        if (left > 0) { p.sendActionBar(Component.text("Spark ready in " + left + "s", Ui.GREY)); return; }
        sparkUntil.put(p.getUniqueId(), System.currentTimeMillis() + i("spark_seconds") * 1000L);
        p.getWorld().spawnParticle(Particle.ENCHANT, p.getLocation().add(0, 1, 0), 60, 0.5, 1, 0.5, 0.5);
        p.getWorld().playSound(p, Sound.BLOCK_BEACON_POWER_SELECT, 1, 1.4f);
        p.sendActionBar(Component.text("Sparked for " + i("spark_seconds") + "s", Ui.mode("infuse")));
    }
}
