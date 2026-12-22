package dev.arena.homebase.modes;

import dev.arena.homebase.core.Ui;
import dev.arena.homebase.modules.StaffMods;
import java.util.*;
import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ShapedRecipe;

/** Lifesteal SMP: kills steal a heart, deaths lose one; /withdraw turns hearts into items. Owns the base heart count. */
public final class LifestealMode extends Mode {
    private NamespacedKey recipeKey;

    @Override protected void onStart() {
        giver("lifesteal_heart", LifestealMode::heart);
        command("withdraw", null, (s, a) -> {
            Player p = Ui.player(s);
            int n = a.length > 0 ? Integer.parseInt(a[0]) : 1;
            if (n < 1) throw new IllegalArgumentException("/withdraw <hearts>");
            if (hearts(p) - n < 1) throw new IllegalArgumentException("You must keep at least 1 heart.");
            set(p, hearts(p) - n);
            ItemStack h = heart(); h.setAmount(n);
            p.getInventory().addItem(h).values().forEach(x -> p.getWorld().dropItem(p.getLocation(), x));
            Ui.ok(p, "Withdrew " + n + " heart(s). You have " + hearts(p) + ".");
        });
        sub("hearts", (s, a) -> {
            if (a.length < 2) throw new IllegalArgumentException("/homebase hearts <player> <amount>");
            Player t = Ui.online(a[0]);
            set(t, Integer.parseInt(a[1]));
            if (t.getGameMode() == GameMode.SPECTATOR && hearts(t) > 0 && "spectator".equals(pstr(t, "eliminated"))) { t.setGameMode(GameMode.SURVIVAL); pset(t, "eliminated", null); }
            Ui.ok(s, t.getName() + " now has " + hearts(t) + " hearts.");
        });
        if (b("recipe")) {
            recipeKey = new NamespacedKey(hb, "lifesteal_heart");
            ShapedRecipe r = new ShapedRecipe(recipeKey, heart());
            r.shape("DND", "NTN", "DND");
            r.setIngredient('D', Material.DIAMOND_BLOCK); r.setIngredient('N', Material.NETHERITE_INGOT); r.setIngredient('T', Material.TOTEM_OF_UNDYING);
            Bukkit.addRecipe(r, true);
        }
    }
    @Override protected void onStop() { if (recipeKey != null) Bukkit.removeRecipe(recipeKey, true); recipeKey = null; }

    public static ItemStack heart() { return SmpItems.make(Material.RED_DYE, "lifesteal_heart", "Heart", Ui.mode("lifesteal"), "Right-click: +1 max heart"); }

    public int hearts(Player p) { return Math.max(0, Math.min(i("max"), pint(p, "hearts", i("start")))); }
    private void set(Player p, int v) { pset(p, "hearts", Math.max(0, Math.min(i("max"), v))); }

    @Override public boolean ownsHealth() { return true; }
    @Override public double health(Player p) { return Math.max(1, hearts(p)) * 2.0 - 20; }
    @Override public double power(Player p) { return (hearts(p) - i("start")) / 2.0; }
    @Override public String suffix(Player p) { return "❤" + hearts(p); }
    @Override public List<String> state(Player p) { return List.of("Hearts: " + hearts(p) + "/" + i("max")); }
    @Override public String rules() {
        return "Lifesteal: you start with " + i("start") + " hearts (max " + i("max") + "). Killing a player steals one heart; dying to a player loses one"
            + (b("natural") ? ", and so does any other death" : "") + ". /withdraw turns hearts into items" + (b("recipe") ? "; hearts can also be crafted" : "") + ". At 0 hearts: "
            + switch (s("elimination")) { case "ban" -> "you are banned until revived."; case "spectator" -> "you become a spectator until revived."; default -> "you stay at 1 heart."; };
    }

    @Override public void kill(Player k, Player v, boolean rewarded) {
        if (!rewarded) { spared.add(v.getUniqueId()); return; }
        if (hearts(k) >= i("max")) { k.sendActionBar(Component.text("Max hearts: the heart dropped instead", Ui.WARN)); k.getWorld().dropItem(v.getLocation(), heart()); return; }
        set(k, hearts(k) + 1);
        k.sendActionBar(Component.text("+1 heart (" + hearts(k) + ")", Ui.mode("lifesteal")));
    }
    @Override public void death(Player v, Player killer) {
        if (wasSpared(v) || killer == null && !b("natural")) return;
        set(v, hearts(v) - 1);
        if (hearts(v) > 0) return;
        switch (s("elimination")) {
            case "spectator" -> { pset(v, "eliminated", "spectator"); Bukkit.getScheduler().runTask(hb, () -> v.setGameMode(GameMode.SPECTATOR)); }
            case "ban" -> {
                if (hb.modules.running("bans")) Bukkit.getScheduler().runTask(hb, () -> StaffMods.Bans.ban(hb, v, -1, "Out of hearts (Lifesteal)", "Lifesteal"));
                else { set(v, 1); v.sendMessage(Component.text("You ran out of hearts.", Ui.mode("lifesteal"))); }
            }
            default -> set(v, 1);
        }
        Bukkit.getServer().sendMessage(Component.text(v.getName() + " ran out of hearts!", Ui.mode("lifesteal")));
    }

    @EventHandler
    public void use(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND || (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK)) return;
        Player p = e.getPlayer();
        ItemStack it = p.getInventory().getItemInMainHand();
        if (!"lifesteal_heart".equals(SmpItems.tag(it))) return;
        e.setCancelled(true);
        if (hearts(p) >= i("max")) { p.sendActionBar(Component.text("Already at max hearts", Ui.WARN)); return; }
        SmpItems.consumeOne(p, it);
        set(p, hearts(p) + 1);
        hb.refreshName(p);
        p.sendActionBar(Component.text("+1 heart (" + hearts(p) + ")", Ui.mode("lifesteal")));
    }
}
