package com.nullarena.integration;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.Vec3d;

/** Checks the pinned VexBot public extension API without bundling or copying VexBot. */
public final class VexBotAdapter {
    private static Method isBot;

    private VexBotAdapter() { }

    public static void verifyApi() {
        try {
            Class<?> api = Class.forName("vexbot.api.VexBotApi");
            Method identity = require(api, "isBot", boolean.class, MinecraftServer.class, String.class);
            require(api, "resolveBot", ServerPlayerEntity.class, MinecraftServer.class, String.class);
            require(api, "spawnBot", boolean.class, MinecraftServer.class, String.class, Vec3d.class, float.class, String.class);
            require(api, "despawnBot", boolean.class, MinecraftServer.class, String.class);
            require(api, "hunt", boolean.class, String.class, String.class);
            require(api, "listBots", List.class);
            isBot = identity;
        } catch (ReflectiveOperationException | LinkageError error) {
            throw new IllegalStateException("Null Arena requires the compatible VexBot 3.2.0 public API; "
                + "check the installed Fabric jar and version.", error);
        }
    }

    private static Method require(Class<?> type, String name, Class<?> result, Class<?>... parameters)
            throws NoSuchMethodException {
        Method method = type.getMethod(name, parameters);
        if (!Modifier.isStatic(method.getModifiers()) || method.getReturnType() != result)
            throw new NoSuchMethodException("Unexpected signature for " + name);
        return method;
    }

    public static boolean isBot(MinecraftServer server, String name) {
        if (isBot == null) throw new IllegalStateException("VexBot API has not been initialized.");
        try {
            return (Boolean) isBot.invoke(null, server, name);
        } catch (IllegalAccessException | InvocationTargetException | RuntimeException error) {
            throw new IllegalStateException("VexBot identity lookup failed; refusing to modify any player.", error);
        }
    }
}
