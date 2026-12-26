package com.apexpvp.arena;

import org.bukkit.World;
import org.bukkit.plugin.Plugin;

/** Adds/removes plugin chunk tickets over an arena so it stays loaded while in use. */
public final class ChunkPinner {
    private ChunkPinner() {}

    public static void pin(Plugin plugin, World w, Arena a) {
        for (int cx = a.minX() >> 4; cx <= a.maxX() >> 4; cx++)
            for (int cz = a.minZ() >> 4; cz <= a.maxZ() >> 4; cz++) w.addPluginChunkTicket(cx, cz, plugin);
    }

    public static void unpin(Plugin plugin, World w, Arena a) {
        for (int cx = a.minX() >> 4; cx <= a.maxX() >> 4; cx++)
            for (int cz = a.minZ() >> 4; cz <= a.maxZ() >> 4; cz++) w.removePluginChunkTicket(cx, cz, plugin);
    }
}
