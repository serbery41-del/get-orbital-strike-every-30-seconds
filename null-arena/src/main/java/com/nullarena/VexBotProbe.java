package com.nullarena;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import com.nullarena.integration.VexBotAdapter;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;

/** Integration test helpers, registered only with -Dnullarena.testmode=true. */
final class VexBotProbe {
    private static final Map<String, UUID> spawned = new HashMap<>();

    static int spawn(ServerCommandSource source, String name) {
        var server = source.getServer();
        if (!name.matches("[A-Za-z0-9_]{1,16}") || spawned.containsKey(name)
            || server.getPlayerManager().getPlayer(name) != null || VexBotAdapter.isBot(server, name)) {
            source.sendError(Text.literal("Probe refused existing or invalid name.")); return 0;
        }
        if (!VexBotAdapter.spawnBot(server, name, source.getPosition(), source.getRotation().y, null)) {
            source.sendError(Text.literal("Probe spawn rejected by VexBot.")); return 0;
        }
        ServerPlayerEntity bot = VexBotAdapter.resolveBot(server, name);
        if (bot == null || !VexBotAdapter.isBot(server, name)) {
            source.sendError(Text.literal("Spawn accepted but bot identity was not immediately available.")); return 0;
        }
        spawned.put(name, bot.getUuid());
        source.sendFeedback(() -> Text.literal("Probe spawned verified VexBot " + name), false);
        return 1;
    }

    static int despawn(ServerCommandSource source, String name) {
        UUID owned = spawned.get(name);
        ServerPlayerEntity bot = VexBotAdapter.resolveBot(source.getServer(), name);
        if (owned == null || bot == null || !owned.equals(bot.getUuid()) || !VexBotAdapter.isBot(source.getServer(), name)) {
            source.sendError(Text.literal("Probe refused to remove an unverified bot.")); return 0;
        }
        if (!VexBotAdapter.despawnBot(source.getServer(), name)) {
            source.sendError(Text.literal("VexBot rejected probe removal.")); return 0;
        }
        spawned.remove(name);
        source.sendFeedback(() -> Text.literal("Probe removed verified VexBot " + name), false);
        return 1;
    }

    static void stop() { spawned.clear(); }
}
