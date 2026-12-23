package dev.arena.homebase.gui;

import dev.arena.homebase.core.Ui;
import dev.arena.homebase.kits.KitLibrary;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.inventory.ItemStack;

/** Draws a kit like an inventory: armour + offhand, hotbar and the three inventory rows as item pictures. */
public final class KitPreview {
    private KitPreview() {}

    private static Component cell(ItemStack i, boolean pictures) {
        if (i == null || i.getType().isAir()) return Component.text("·", Ui.DIM);
        Component c = Icons.of(i.getType().name(), String.valueOf(Character.toUpperCase(i.getType().name().charAt(0))), Ui.WHITE, pictures);
        if (i.getAmount() > 1) c = c.append(Component.text(String.valueOf(i.getAmount()), Ui.GREY));
        return c;
    }

    private static Component line(String label, TextColor colour, ItemStack[] items, int from, int to, boolean pictures) {
        Component c = Component.text(label, colour);
        for (int n = from; n < to; n++) c = c.append(Component.text(" ")).append(cell(items[n], pictures));
        return c;
    }

    public static List<DialogBody> body(KitLibrary.Kit k, boolean pictures) {
        List<DialogBody> out = new ArrayList<>();
        ItemStack[] inv = k.inv();
        ItemStack[] armour = {inv[39], inv[38], inv[37], inv[36], inv[40]};
        out.add(DialogBody.plainMessage(line("Armour ", Ui.GREY, armour, 0, 4, pictures).append(Component.text("   Offhand ", Ui.GREY)).append(cell(inv[40], pictures)), 420));
        out.add(DialogBody.plainMessage(line("Hotbar ", Ui.GREY, inv, 0, 9, pictures), 420));
        for (int row = 0; row < 3; row++) out.add(DialogBody.plainMessage(line("Row " + (row + 1) + "  ", Ui.DIM, inv, 9 + row * 9, 18 + row * 9, pictures), 420));
        boolean ender = Arrays.stream(k.ender()).anyMatch(i -> i != null && !i.getType().isAir());
        if (ender) for (int row = 0; row < 3; row++) out.add(DialogBody.plainMessage(line("Ender " + (row + 1), Ui.DIM, k.ender(), row * 9, row * 9 + 9, pictures), 420));
        // Hover-able tooltips (enchantments, trims, potion effects) for the main pieces.
        int shown = 0;
        for (int slot : new int[]{0, 1, 38, 40}) {
            ItemStack i = inv[slot];
            if (i == null || i.getType().isAir() || shown >= 3) continue;
            out.add(DialogBody.item(i).showTooltip(true).showDecorations(true)
                .description(DialogBody.plainMessage(Component.text(Panel.cut(names(i), 60), Ui.GREY), 360)).build());
            shown++;
        }
        return out;
    }

    private static String names(ItemStack i) {
        String n = i.getType().name().toLowerCase(Locale.ROOT).replace('_', ' ');
        if (!i.getEnchantments().isEmpty()) {
            List<String> e = new ArrayList<>();
            i.getEnchantments().forEach((en, lvl) -> e.add(en.getKey().getKey().replace('_', ' ') + " " + lvl));
            n += " · " + String.join(", ", e);
        }
        return n;
    }
}
