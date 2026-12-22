package dev.arena.homebase.modules;

import java.util.*;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/** Inventory helpers shared by limit features. */
public final class Inv {
    private Inv() {}

    /** Drops anything above max of the given materials at the player's feet. Returns how many were dropped. */
    public static int cap(Player p, Set<Material> types, int max) {
        ItemStack[] c = p.getInventory().getContents();
        int seen = 0, dropped = 0;
        boolean changed = false;
        for (int n = 0; n < c.length; n++) {
            ItemStack i = c[n];
            if (i == null || !types.contains(i.getType())) continue;
            int amount = i.getAmount();
            if (seen + amount <= max) { seen += amount; continue; }
            int keep = Math.max(0, max - seen);
            seen += keep;
            ItemStack extra = i.clone();
            extra.setAmount(amount - keep);
            p.getWorld().dropItemNaturally(p.getLocation(), extra);
            dropped += amount - keep;
            if (keep == 0) c[n] = null; else { i.setAmount(keep); c[n] = i; }
            changed = true;
        }
        if (changed) p.getInventory().setContents(c);
        return dropped;
    }

    public static Player attacker(org.bukkit.entity.Entity damager) {
        if (damager instanceof Player p) return p;
        if (damager instanceof org.bukkit.entity.Projectile pr && pr.getShooter() instanceof Player p) return p;
        return null;
    }
}
