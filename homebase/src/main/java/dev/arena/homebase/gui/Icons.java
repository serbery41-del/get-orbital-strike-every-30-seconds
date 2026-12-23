package dev.arena.homebase.gui;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.object.ObjectContents;

/**
 * Real Minecraft pictures inside menu text. Since 1.21.9 text can contain "object" components that draw a sprite
 * from one of the game's texture atlases (no resource pack needed). 1.21.11 keeps item textures in the
 * minecraft:items atlas ("item/...") and block textures in minecraft:blocks ("block/..."). The list of texture
 * names that exist in 1.21.11 ships in sprites-1.21.11.txt, so a material that has no flat texture (heads,
 * shields, command blocks) falls back to a text symbol instead of a missing-texture square.
 */
public final class Icons {
    private Icons() {}
    private static final Key ITEMS = Key.key("minecraft", "items"), BLOCKS = Key.key("minecraft", "blocks");
    private static final Set<String> items = new HashSet<>(), blocks = new HashSet<>();
    private static final Map<String, Component> cache = new HashMap<>();
    static {
        try (InputStream in = Icons.class.getResourceAsStream("/sprites-1.21.11.txt")) {
            if (in != null) {
                BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
                String line;
                while ((line = r.readLine()) != null) {
                    if (line.length() < 3) continue;
                    (line.charAt(0) == 'i' ? items : blocks).add(line.substring(2).trim());
                }
            }
        } catch (Exception ignored) {}
    }

    public static int known() { return items.size() + blocks.size(); }

    /** atlas + sprite path for a material name (e.g. "IRON_SWORD"), or null when 1.21.11 has no flat texture for it. */
    public static String[] sprite(String material) {
        if (material == null) return null;
        String m = material.toLowerCase(Locale.ROOT);
        switch (m) {
            case "enchanted_golden_apple" -> m = "golden_apple";
            case "enchanted_book" -> m = "enchanted_book";
            case "tipped_arrow" -> m = "tipped_arrow_head";
            case "clock" -> m = "clock_00";
            case "compass" -> m = "compass_00";
            case "recovery_compass" -> m = "recovery_compass_00";
            case "command_block" -> m = "command_block_front";
            case "shield" -> m = "iron_chestplate";
            case "spawner" -> m = "spawner";
            default -> {}
        }
        if (items.contains(m)) return new String[]{"items", "item/" + m};
        for (String suffix : new String[]{"", "_front", "_side", "_top"})
            if (blocks.contains(m + suffix)) return new String[]{"blocks", "block/" + m + suffix};
        if (m.endsWith("_spear") && items.contains("trident")) return new String[]{"items", "item/trident"};
        return null;
    }

    /** A picture of the material, or the fallback symbol in the given colour. */
    public static Component of(String material, String fallback, TextColor colour, boolean pictures) {
        if (pictures) {
            if (material != null && material.equalsIgnoreCase("PLAYER_HEAD")) return Component.object(ObjectContents.playerHead("MHF_Steve"));
            Component c = cache.computeIfAbsent(material == null ? "" : material, k -> {
                String[] s = sprite(k);
                return s == null ? null : Component.object(ObjectContents.sprite(s[0].equals("items") ? ITEMS : BLOCKS, Key.key("minecraft", s[1])));
            });
            if (c != null) return c;
        }
        return Component.text(fallback == null ? "•" : fallback, colour);
    }

    /** A player's face (uses the server's cached skin for that name). */
    public static Component head(String name) { return Component.object(ObjectContents.playerHead(name)); }
}
