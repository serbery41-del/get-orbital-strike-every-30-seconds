package dev.arena.homebase.core;

import java.util.function.Consumer;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Entity;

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

    /** One above the highest buildable block. */
    public static int maxY(World w) {
        int max = w.getMaxHeight();
        // A world with a negative floor whose "max height" is outside the world is reporting its height.
        if (CARDBOARD && w.getMinHeight() < 0 && w.getBlockAt(0, max - 1, 0).getType() == Material.VOID_AIR) max += w.getMinHeight();
        return max;
    }
}
