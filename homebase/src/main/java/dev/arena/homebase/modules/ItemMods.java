package dev.arena.homebase.modules;

import dev.arena.homebase.core.*;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import java.util.*;
import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.enchantment.EnchantItemEvent;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.event.world.LootGenerateEvent;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.*;
import org.bukkit.potion.PotionType;

/** Items & Recipes features. */
public final class ItemMods {
    private ItemMods() {}

    public static class BannedItems extends Mod implements Bans.Source {
        @Override public Map<Material, String> bans() {
            Map<Material, String> m = new EnumMap<>(Material.class);
            for (Material x : mats("items")) m.put(x, "Server ban list");
            return m;
        }
    }

    public static class ItemLimits extends Mod {
        @Override protected void onStart() {
            Map<Material, Integer> limits = new EnumMap<>(Material.class);
            pairs("limits").forEach((k, v) -> { Material m = Material.matchMaterial(k); if (m != null) limits.put(m, v); });
            every(40, () -> {
                for (Player p : Bukkit.getOnlinePlayers()) {
                    if (exempt(p)) continue;
                    limits.forEach((m, max) -> { if (Inv.cap(p, EnumSet.of(m), max) > 0) p.sendActionBar(Component.text("You can carry at most " + max + " " + Bans.pretty(m), Ui.WARN)); });
                }
            });
        }
    }

    public static class ShulkerLimit extends Mod {
        @Override protected void onStart() {
            Set<Material> boxes = EnumSet.noneOf(Material.class);
            for (Material m : Material.values()) if (!m.isLegacy() && m.name().endsWith("SHULKER_BOX")) boxes.add(m);
            every(40, () -> { for (Player p : Bukkit.getOnlinePlayers()) if (!exempt(p) && Inv.cap(p, boxes, i("max")) > 0) p.sendActionBar(Component.text("Too many shulker boxes", Ui.WARN)); });
        }
    }

    /** Clamps enchantment levels on enchanting, anvils and (every 5 s) in inventories. */
    public static class EnchantLimits extends Mod {
        private final Map<Enchantment, Integer> max = new HashMap<>();
        @Override protected void onStart() {
            var reg = RegistryAccess.registryAccess().getRegistry(RegistryKey.ENCHANTMENT);
            pairs("limits").forEach((k, v) -> {
                Enchantment e = reg.get(NamespacedKey.minecraft(k.toLowerCase(Locale.ROOT)));
                if (e != null) max.put(e, Math.max(0, v));
                else hb.getLogger().warning("Enchant limits: unknown enchantment " + k);
            });
            every(100, () -> { for (Player p : Bukkit.getOnlinePlayers()) if (!exempt(p)) clampAll(p.getInventory()); });
        }
        private void clampAll(PlayerInventory inv) { for (ItemStack i : inv.getContents()) clamp(i); }
        private boolean clamp(ItemStack i) {
            if (i == null || i.getType().isAir() || !i.hasItemMeta()) return false;
            ItemMeta meta = i.getItemMeta();
            boolean changed = false;
            for (Map.Entry<Enchantment, Integer> e : max.entrySet()) {
                int cap = e.getValue();
                if (meta.hasEnchant(e.getKey()) && meta.getEnchantLevel(e.getKey()) > cap) {
                    meta.removeEnchant(e.getKey());
                    if (cap > 0) meta.addEnchant(e.getKey(), cap, true);
                    changed = true;
                }
                if (meta instanceof EnchantmentStorageMeta book && book.hasStoredEnchant(e.getKey()) && book.getStoredEnchantLevel(e.getKey()) > cap) {
                    book.removeStoredEnchant(e.getKey());
                    if (cap > 0) book.addStoredEnchant(e.getKey(), cap, true);
                    changed = true;
                }
            }
            if (changed) i.setItemMeta(meta);
            return changed;
        }
        @EventHandler(ignoreCancelled = true)
        public void enchant(EnchantItemEvent e) {
            Map<Enchantment, Integer> add = e.getEnchantsToAdd();
            for (Map.Entry<Enchantment, Integer> cap : max.entrySet())
                if (add.containsKey(cap.getKey()) && add.get(cap.getKey()) > cap.getValue()) {
                    if (cap.getValue() <= 0) add.remove(cap.getKey()); else add.put(cap.getKey(), cap.getValue());
                }
        }
        @EventHandler
        public void anvil(PrepareAnvilEvent e) {
            ItemStack r = e.getResult();
            if (r != null && clamp(r)) e.setResult(r);
        }
    }

    public static class DisableRecipes extends Mod {
        @EventHandler
        public void prepare(PrepareItemCraftEvent e) {
            ItemStack r = e.getInventory().getResult();
            if (r != null && mats("items").contains(r.getType())) e.getInventory().setResult(null);
        }
        @EventHandler(ignoreCancelled = true)
        public void craft(CraftItemEvent e) { if (mats("items").contains(e.getRecipe().getResult().getType())) e.setCancelled(true); }
    }

    public static class OneTimeCrafts extends Mod {
        @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
        public void craft(CraftItemEvent e) {
            Material m = e.getRecipe().getResult().getType();
            if (!mats("items").contains(m)) return;
            String key = "onetime." + m.name();
            if (hb.store.getString(key) != null) {
                e.setCancelled(true);
                e.getWhoClicked().sendMessage(Component.text(Bans.pretty(m) + " has already been crafted on this server.", Ui.BAD));
                return;
            }
            if (e.isShiftClick()) { e.setCancelled(true); e.getWhoClicked().sendMessage(Component.text("Craft this one without shift-clicking.", Ui.WARN)); return; }
            hb.store.set(key, e.getWhoClicked().getName());
            dev.arena.homebase.core.Platform.broadcast(Component.text(e.getWhoClicked().getName() + " crafted the server's only " + Bans.pretty(m) + "!", Ui.WARN));
        }
    }

    public static class PotionLimits extends Mod {
        private Set<PotionType> banned() {
            Set<PotionType> out = new HashSet<>();
            for (String s : Parse.list(s("potions"))) { try { out.add(PotionType.valueOf(s.toUpperCase(Locale.ROOT))); } catch (IllegalArgumentException ignored) {} }
            return out;
        }
        private boolean bad(ItemStack i) {
            return i != null && i.getItemMeta() instanceof PotionMeta pm && pm.getBasePotionType() != null && banned().contains(pm.getBasePotionType());
        }
        @EventHandler(ignoreCancelled = true)
        public void drink(PlayerItemConsumeEvent e) { if (!exempt(e.getPlayer()) && bad(e.getItem())) { e.setCancelled(true); e.getPlayer().sendActionBar(Component.text("That potion is banned", Ui.BAD)); } }
        @EventHandler(ignoreCancelled = true)
        public void thrown(ProjectileLaunchEvent e) {
            if (e.getEntity() instanceof ThrownPotion tp && bad(tp.getItem()) && !(tp.getShooter() instanceof Player p && exempt(p))) {
                e.setCancelled(true);
                if (tp.getShooter() instanceof Player p) p.sendActionBar(Component.text("That potion is banned", Ui.BAD));
            }
        }
        @EventHandler(ignoreCancelled = true)
        public void brew(org.bukkit.event.inventory.BrewEvent e) { e.getResults().replaceAll(i -> bad(i) ? new ItemStack(Material.GLASS_BOTTLE) : i); }
    }

    public static class MendingOff extends Mod {
        private boolean mending(ItemStack i) {
            if (i == null || !i.hasItemMeta()) return false;
            ItemMeta m = i.getItemMeta();
            return m.hasEnchant(Enchantment.MENDING) || (m instanceof EnchantmentStorageMeta b && b.hasStoredEnchant(Enchantment.MENDING));
        }
        @EventHandler(ignoreCancelled = true)
        public void trade(VillagerAcquireTradeEvent e) { if (mending(e.getRecipe().getResult())) e.setCancelled(true); }
        @EventHandler(ignoreCancelled = true)
        public void loot(LootGenerateEvent e) {
            List<ItemStack> loot = new ArrayList<>(e.getLoot());
            if (loot.removeIf(this::mending)) e.setLoot(loot);
        }
    }

    public static class Durability extends Mod {
        private final Random rng = new Random();
        @EventHandler(ignoreCancelled = true)
        public void wear(PlayerItemDamageEvent e) {
            double scaled = e.getDamage() * i("percent") / 100.0;
            int whole = (int) scaled;
            if (rng.nextDouble() < scaled - whole) whole++;
            if (whole <= 0) e.setCancelled(true); else e.setDamage(whole);
        }
    }

    public static class NetheriteUpgradeOff extends Mod {
        @EventHandler
        public void smith(PrepareSmithingEvent e) {
            ItemStack r = e.getResult();
            if (r != null && r.getType().name().startsWith("NETHERITE_")) e.setResult(null);
        }
    }
}
