package dev.arena.homebase.modes;

import dev.arena.homebase.core.Ui;
import java.util.*;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

/** Strength SMP: kills raise a strength level, deaths lower it; each level is a damage percentage. */
public final class StrengthMode extends Mode {
    @Override protected void onStart() {
        giver("strength_shard", () -> SmpItems.make(Material.BLAZE_POWDER, "strength_shard", "Strength Shard", Ui.mode("strength"), "Right-click: +1 strength"));
    }

    public int level(Player p) { return Math.max(i("min"), Math.min(i("max"), pint(p, "level", 0))); }
    private void set(Player p, int v) { pset(p, "level", Math.max(i("min"), Math.min(i("max"), v))); }

    @Override public double damage(Player a) { return 1.0 + level(a) * i("percent") / 100.0; }
    @Override public double power(Player p) { return level(p); }
    @Override public void kill(Player k, Player v, boolean rewarded) {
        if (!rewarded) { spared.add(v.getUniqueId()); return; }
        int before = level(k);
        set(k, before + 1);
        if (level(k) > before) k.sendActionBar(Component.text("Strength " + fmt(level(k)), Ui.mode("strength")));
    }
    @Override public void death(Player v, Player killer) {
        if (killer == null || wasSpared(v)) return;
        set(v, level(v) - 1);
        v.sendMessage(Component.text("You lost a strength level: now " + fmt(level(v)) + ".", Ui.mode("strength")));
    }
    @Override public String suffix(Player p) { int l = level(p); return l == 0 ? null : "⚔" + fmt(l); }
    @Override public List<String> state(Player p) { return List.of("Strength: " + fmt(level(p)) + " (" + (level(p) * i("percent")) + "% damage)"); }
    @Override public String rules() {
        return "Strength: every PvP kill gives +1 strength and every death to a player costs 1 (range " + i("min") + " to +" + i("max") + "). Each level changes your damage by " + i("percent") + "%. Strength Shards give +1.";
    }
    static String fmt(int l) { return l > 0 ? "+" + l : String.valueOf(l); }

    @EventHandler
    public void use(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND || (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK)) return;
        ItemStack held = e.getPlayer().getInventory().getItemInMainHand();
        if (!"strength_shard".equals(SmpItems.tag(held))) return;
        e.setCancelled(true);
        Player p = e.getPlayer();
        if (level(p) >= i("max")) { p.sendActionBar(Component.text("Already at max strength", Ui.WARN)); return; }
        SmpItems.consumeOne(p, held);
        set(p, level(p) + 1);
        p.sendActionBar(Component.text("Strength " + fmt(level(p)), Ui.mode("strength")));
        hb.refreshName(p);
    }
}
