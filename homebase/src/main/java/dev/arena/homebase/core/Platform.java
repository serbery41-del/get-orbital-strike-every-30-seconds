package dev.arena.homebase.core;

import java.util.function.Consumer;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.entity.Pose;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

/**
 * Where the server differs: on Fabric the plugin runs through Cardboard, which (in 1.21.11-18) has a World#spawn that
 * knows only a handful of entity types (and recurses forever with a spawn reason), and reports the world's height
 * instead of its top as getMaxHeight. createEntity + addEntity goes through its complete implementation.
 */
public final class Platform {
    private Platform() {}
    public static final boolean CARDBOARD = exists("org.cardboardpowered.CardboardMod");

    private static boolean exists(String name) {
        try { Class.forName(name, false, Platform.class.getClassLoader()); return true; }
        catch (ClassNotFoundException | LinkageError e) { return false; }
    }

    public static <T extends Entity> T spawn(Location at, Class<T> type, Consumer<T> setup) {
        if (!CARDBOARD) return at.getWorld().spawn(at, type, setup::accept);
        T entity = at.getWorld().createEntity(at, type);
        setup.accept(entity);
        return at.getWorld().addEntity(entity);
    }

    public static Entity spawn(Location at, org.bukkit.entity.EntityType type) {
        if (!CARDBOARD) return at.getWorld().spawnEntity(at, type);
        return at.getWorld().addEntity(at.getWorld().createEntity(at, type.getEntityClass()));
    }

    // Cardboard leaves the Component overloads (and a few others) as empty stubs; these go round them.

    public static void broadcast(Component message) {
        if (!CARDBOARD) { Bukkit.broadcast(message); return; }
        for (Player p : Bukkit.getOnlinePlayers()) p.sendMessage(message);
        Bukkit.getConsoleSender().sendMessage(message);
    }

    public static Inventory inventory(InventoryHolder holder, int size, Component title) {
        if (!CARDBOARD) return Bukkit.createInventory(holder, size, title);
        return Bukkit.createInventory(holder, size, LegacyComponentSerializer.legacySection().serialize(title));
    }

    public static OfflinePlayer cached(String name) {
        if (!CARDBOARD) return Bukkit.getOfflinePlayerIfCached(name);
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) return online;
        for (OfflinePlayer o : Bukkit.getOfflinePlayers()) if (name.equalsIgnoreCase(o.getName())) return o;
        return null;
    }

    public static boolean gliding(Player p) { return CARDBOARD ? p.getPose() == Pose.FALL_FLYING : p.isGliding(); }

    /** Cardboard reports 0 for every block, which would let cannons eat bedrock and obsidian. */
    public static float blastResistance(Material m) {
        float r = m.getBlastResistance();
        if (!CARDBOARD || r > 0) return r;
        String n = m.name();
        return switch (n) {
            case "BEDROCK", "BARRIER", "COMMAND_BLOCK", "CHAIN_COMMAND_BLOCK", "REPEATING_COMMAND_BLOCK", "END_PORTAL_FRAME", "END_PORTAL",
                "END_GATEWAY", "NETHER_PORTAL", "STRUCTURE_BLOCK", "JIGSAW", "LIGHT" -> 3600000;
            case "OBSIDIAN", "CRYING_OBSIDIAN", "ANCIENT_DEBRIS", "NETHERITE_BLOCK", "ENCHANTING_TABLE", "ANVIL", "CHIPPED_ANVIL", "DAMAGED_ANVIL",
                "RESPAWN_ANCHOR", "REINFORCED_DEEPSLATE" -> 1200;
            case "ENDER_CHEST" -> 600;
            case "WATER", "LAVA" -> 100;
            case "END_STONE" -> 9;
            default -> !m.isBlock() || m.isAir() ? 0 : Math.min(8, m.getHardness());
        };
    }

    /** One above the highest buildable block. */
    public static int maxY(World w) {
        int max = w.getMaxHeight();
        // A world with a negative floor whose "max height" is outside the world is reporting its height.
        if (CARDBOARD && w.getMinHeight() < 0 && w.getBlockAt(0, max - 1, 0).getType() == Material.VOID_AIR) max += w.getMinHeight();
        return max;
    }
}
