package dev.arena.homebase.modes;

import dev.arena.homebase.core.Ui;
import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.potion.PotionEffectType;

/** Level SMP (original Homebase design): points from kills, mobs and ores build levels; levels give hearts and perks. */
public final class LevelMode extends Mode {
    /** Points needed to reach a level: 25 * L^2 (pure, unit tested). */
    public static int levelFor(int points, int max) { return Math.min(max, (int) Math.floor(Math.sqrt(Math.max(0, points) / 25.0))); }
    public static int pointsFor(int level) { return 25 * level * level; }

    static int orePoints(Material m) {
        return switch (m) {
            case COAL_ORE, DEEPSLATE_COAL_ORE, COPPER_ORE, DEEPSLATE_COPPER_ORE, NETHER_QUARTZ_ORE -> 1;
            case IRON_ORE, DEEPSLATE_IRON_ORE, REDSTONE_ORE, DEEPSLATE_REDSTONE_ORE, LAPIS_ORE, DEEPSLATE_LAPIS_ORE, NETHER_GOLD_ORE -> 2;
            case GOLD_ORE, DEEPSLATE_GOLD_ORE -> 3;
            case DIAMOND_ORE, DEEPSLATE_DIAMOND_ORE, EMERALD_ORE, DEEPSLATE_EMERALD_ORE -> 10;
            case ANCIENT_DEBRIS -> 25;
            default -> 0;
        };
    }

    public int points(Player p) { return pint(p, "points", 0); }
    public int level(Player p) { return levelFor(points(p), i("max")); }
    private void add(Player p, int n) {
        int before = level(p);
        pset(p, "points", Math.max(0, points(p) + n));
        int after = level(p);
        if (after > before) {
            p.showTitle(Title.title(Component.text("Level " + after, Ui.mode("level")), Component.text(perkAt(after), Ui.GREY)));
            p.playSound(p, Sound.ENTITY_PLAYER_LEVELUP, 1, 1.2f);
            hb.refreshName(p);
        }
    }
    String perkAt(int lvl) {
        if (lvl % Math.max(1, i("hearts_every")) == 0) return "+1 heart";
        return switch (lvl) { case 5 -> "Haste I"; case 10 -> "Speed I"; case 15 -> "Resistance I"; default -> "Next: level " + (lvl + 1) + " at " + pointsFor(lvl + 1) + " points"; };
    }

    @Override public void effects(Player p, Effects sink) {
        int l = level(p);
        if (l >= 5) sink.want(PotionEffectType.HASTE, 0);
        if (l >= 10) sink.want(PotionEffectType.SPEED, 0);
        if (l >= 15) sink.want(PotionEffectType.RESISTANCE, 0);
    }
    @Override public double health(Player p) { return (level(p) / Math.max(1, i("hearts_every"))) * 2.0; }
    @Override public double power(Player p) { return level(p) / 4.0; }
    @Override public void kill(Player k, Player v, boolean rewarded) { if (rewarded) add(k, 50); }
    @Override public void death(Player v, Player killer) {
        int lose = points(v) / 10;
        if (lose > 0) { add(v, -lose); v.sendMessage(Component.text("You lost " + lose + " level points.", Ui.mode("level"))); }
    }
    @Override public String suffix(Player p) { return "Lv" + level(p); }
    @Override public List<String> state(Player p) { return List.of("Level " + level(p) + " (" + points(p) + " points, next at " + pointsFor(level(p) + 1) + ")"); }
    @Override public String rules() {
        return "Level: earn points from player kills (50), mob kills (5) and ores (1-25). Level L needs 25×L² points (max level " + i("max") + "). Every "
            + i("hearts_every") + " levels gives +1 heart; level 5 Haste, 10 Speed, 15 Resistance. Dying costs 10% of your points.";
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void ore(BlockBreakEvent e) {
        int n = orePoints(e.getBlock().getType());
        if (n > 0 && !e.getPlayer().getInventory().getItemInMainHand().containsEnchantment(org.bukkit.enchantments.Enchantment.SILK_TOUCH)) add(e.getPlayer(), n);
    }
    @EventHandler(priority = EventPriority.MONITOR)
    public void mob(EntityDeathEvent e) {
        if (e.getEntity() instanceof Monster && e.getEntity().getKiller() != null) add(e.getEntity().getKiller(), 5);
    }
}
