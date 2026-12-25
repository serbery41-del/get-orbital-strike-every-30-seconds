package com.apexpvp.gui;

import com.apexpvp.config.Messages;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;

/** Small helpers for button items. */
public final class GuiItems {
    private GuiItems() {}

    public static ItemStack button(Material m, String nameMini, String... loreMini) {
        ItemStack it = ItemStack.of(m);
        it.editMeta(meta -> {
            meta.displayName(noItalic(Messages.mm(nameMini)));
            if (loreMini.length > 0) {
                List<Component> lore = new ArrayList<>();
                for (String l : loreMini) lore.add(noItalic(Messages.mm(l)));
                meta.lore(lore);
            }
            meta.addItemFlags(ItemFlag.values());
        });
        return it;
    }

    public static ItemStack filler() { return button(Material.GRAY_STAINED_GLASS_PANE, " "); }

    public static Component noItalic(Component c) { return c.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE); }
}
