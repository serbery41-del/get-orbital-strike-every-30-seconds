package dev.arena.homebase.bots;

import dev.arena.homebase.common.PlayStyle;
import java.util.UUID;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

/** What makes a bot fight like a particular player: their gear, their supplies and their habits. */
public final class Mimic {
    /** A copy of a player's inventory (41 slots as Bukkit numbers them: 36 boots .. 39 helmet, 40 off hand). */
    public record Kit(ItemStack[] slots, int held, double maxHealth) {
        public Kit copy() {
            ItemStack[] c = new ItemStack[41];
            for (int n = 0; n < 41 && n < slots.length; n++) c[n] = slots[n] == null ? null : slots[n].clone();
            return new Kit(c, held, maxHealth);
        }
        public ItemStack holding() { return slots[held]; }
        public int count(Material m) {
            int n = 0;
            for (ItemStack i : slots) if (i != null && i.getType() == m) n += i.getAmount();
            return n;
        }
    }

    public final Kit kit;
    public final UUID creator;
    public PlayStyle.Profile profile;
    /** Still being shown: follows along and spars, but never hits back. */
    public boolean learning;
    public int gapples, pearls, winds, pearlCd, critJump;

    public Mimic(Kit kit, PlayStyle.Profile profile, UUID creator, boolean learning) {
        this.kit = kit; this.profile = profile; this.creator = creator; this.learning = learning;
        refill();
    }

    public void refill() {
        gapples = kit.count(Material.GOLDEN_APPLE) + kit.count(Material.ENCHANTED_GOLDEN_APPLE);
        pearls = kit.count(Material.ENDER_PEARL);
        winds = kit.count(Material.WIND_CHARGE);
    }

    /** First item in the kit whose type name ends with one of the suffixes. */
    public ItemStack find(String... suffixes) {
        for (String s : suffixes) for (int n = 0; n < 36; n++)
            if (kit.slots()[n] != null && kit.slots()[n].getType().name().endsWith(s)) return kit.slots()[n];
        return null;
    }
}
