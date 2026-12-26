package com.apexpvp.kit;

import java.util.*;
import org.bukkit.inventory.ItemStack;

/**
 * Multiset of the rearrangeable items in a kit (main inventory + offhand). A saved layout is accepted only if it
 * contains exactly the same items in the same total amounts — nothing added, nothing removed, nothing modified.
 */
public final class KitManifest {
    private final List<ItemStack> prototypes;
    private final int[] totals;

    private KitManifest(List<ItemStack> prototypes, int[] totals) {
        this.prototypes = prototypes;
        this.totals = totals;
    }

    public static KitManifest of(ItemStack[] kitContents) {
        List<ItemStack> protos = new ArrayList<>();
        List<Integer> totals = new ArrayList<>();
        for (int i = 0; i < kitContents.length; i++) {
            if (i >= 36 && i != Kit.OFFHAND) continue;
            add(protos, totals, kitContents[i]);
        }
        int[] t = new int[totals.size()];
        for (int i = 0; i < t.length; i++) t[i] = totals.get(i);
        return new KitManifest(protos, t);
    }

    private static int add(List<ItemStack> protos, List<Integer> totals, ItemStack item) {
        if (item == null || item.isEmpty()) return -2;
        for (int k = 0; k < protos.size(); k++) {
            if (protos.get(k).isSimilar(item)) { totals.set(k, totals.get(k) + item.getAmount()); return k; }
        }
        ItemStack p = item.clone();
        p.setAmount(1);
        protos.add(p);
        totals.add(item.getAmount());
        return protos.size() - 1;
    }

    /** Returns null when the layout matches, otherwise a short human-readable reason. */
    public String validate(ItemStack[] layout37) {
        if (layout37 == null || layout37.length != 37) return "layout has the wrong size";
        int[] seen = new int[totals.length];
        for (ItemStack item : layout37) {
            if (item == null || item.isEmpty()) continue;
            int match = -1;
            for (int k = 0; k < prototypes.size(); k++) if (prototypes.get(k).isSimilar(item)) { match = k; break; }
            if (match < 0) return "contains an item that is not in this kit (" + item.getType().getKey().getKey() + ")";
            seen[match] += item.getAmount();
            if (item.getAmount() > item.getMaxStackSize()) return "a stack is larger than allowed";
        }
        for (int k = 0; k < totals.length; k++) {
            if (seen[k] != totals[k]) {
                String name = prototypes.get(k).getType().getKey().getKey();
                return seen[k] < totals[k] ? "missing " + (totals[k] - seen[k]) + "× " + name : "has " + (seen[k] - totals[k]) + " extra " + name;
            }
        }
        return null;
    }

    public int distinctItems() { return totals.length; }
}
