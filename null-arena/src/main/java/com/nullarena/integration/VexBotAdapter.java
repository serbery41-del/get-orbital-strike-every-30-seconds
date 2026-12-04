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
    private static Method spawnBot;
    private static Method despawnBot;
    private static Method resolveBot;
    private static Method follow;
    private static Method followFormation;
    private static Method getFormation;
    private static Method getAttack;
    private static Class<?> formationType;
    private static Method clearAttack;
    private static Method attack;

    private VexBotAdapter() { }

    public static void verifyApi() {
        try {
            Class<?> api = Class.forName("vexbot.api.VexBotApi");
            Method identity = require(api, "isBot", boolean.class, MinecraftServer.class, String.class);
            Method resolve = require(api, "resolveBot", ServerPlayerEntity.class, MinecraftServer.class, String.class);
            Method spawn = require(api, "spawnBot", boolean.class, MinecraftServer.class, String.class, Vec3d.class, float.class, String.class);
            Method despawn = require(api, "despawnBot", boolean.class, MinecraftServer.class, String.class);
            require(api, "hunt", boolean.class, String.class, String.class);
            Class<?> manager = Class.forName("vexbot.bot.BotManager");
            Method followMethod = require(manager, "setFollowTarget", void.class, String.class, String.class);
            Method attackMethod = require(manager, "setAttackTarget", void.class, String.class, String.class);
            Method clearAttackMethod = require(manager, "clearAttackTarget", void.class, String.class);
            Class<?> formation = Class.forName("vexbot.bot.ai.FollowFormation$Type");
            Method setFormation = require(manager, "setFollowTarget", void.class, String.class, String.class, formation);
            Method readFormation = require(manager, "getFollowFormation", formation, String.class);
            getAttack = require(manager, "getAttackTarget", String.class, String.class);
            for (String required : List.of("LINE", "COLUMN", "CIRCLE")) {
                boolean found = false;
                for (Object option : formation.getEnumConstants()) if (((Enum<?>) option).name().equals(required)) found = true;
                if (!found) throw new NoSuchMethodException("Missing VexBot formation " + required);
            }
            formationType = formation; followFormation = setFormation; getFormation = readFormation;
            require(api, "listBots", List.class);
            isBot = identity; resolveBot = resolve; spawnBot = spawn; despawnBot = despawn; attack = attackMethod; follow = followMethod; clearAttack = clearAttackMethod;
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

    public static void follow(String name, String target) {
        try { clearAttack.invoke(null, name); follow.invoke(null, name, target); }
        catch (IllegalAccessException | InvocationTargetException | RuntimeException error) {
            throw new IllegalStateException("VexBot follow failed.", error);
        }
    }

    public static void follow(String name, String target, String formation) {
        if (formation == null) { follow(name, target); return; }
        try {
            Object selected = null;
            for (Object option : formationType.getEnumConstants()) {
                if (((Enum<?>) option).name().equals(formation)) selected = option;
            }
            if (selected == null) throw new IllegalArgumentException("Unknown VexBot formation");
            clearAttack.invoke(null, name);
            followFormation.invoke(null, name, target, selected);
        } catch (IllegalAccessException | InvocationTargetException | RuntimeException error) {
            throw new IllegalStateException("VexBot formation follow failed.", error);
        }
    }
    public static String formation(String name) {
        try { Object value = getFormation.invoke(null, name); return value == null ? "NONE" : ((Enum<?>) value).name(); }
        catch (IllegalAccessException | InvocationTargetException | RuntimeException error) {
            throw new IllegalStateException("VexBot formation lookup failed.", error);
        }
    }

    public static String attackTarget(String name) {
        try { String value = (String) getAttack.invoke(null, name); return value == null ? "none" : value; }
        catch (IllegalAccessException | InvocationTargetException | RuntimeException error) {
            throw new IllegalStateException("VexBot target lookup failed.", error);
        }
    }
    public static void attack(String name, String target) {
        try { attack.invoke(null, name, target); }
        catch (IllegalAccessException | InvocationTargetException | RuntimeException error) {
            throw new IllegalStateException("VexBot hunt failed.", error);
        }
    }

    public static boolean spawnBot(MinecraftServer server, String name, Vec3d pos, float yaw, String dimension) {
        if (spawnBot == null) throw new IllegalStateException("VexBot API has not been initialized.");
        try {
            return (Boolean) spawnBot.invoke(null, server, name, pos, yaw, dimension);
        } catch (IllegalAccessException | InvocationTargetException | RuntimeException error) {
            throw new IllegalStateException("VexBot spawn failed.", error);
        }
    }

    public static ServerPlayerEntity resolveBot(MinecraftServer server, String name) {
        if (resolveBot == null) throw new IllegalStateException("VexBot API has not been initialized.");
        try {
            return (ServerPlayerEntity) resolveBot.invoke(null, server, name);
        } catch (IllegalAccessException | InvocationTargetException | RuntimeException error) {
            throw new IllegalStateException("VexBot lookup failed.", error);
        }
    }

    /** Callers must independently verify ownership and UUID before using this kill API. */
    public static boolean despawnBot(MinecraftServer server, String name) {
        if (despawnBot == null) throw new IllegalStateException("VexBot API has not been initialized.");
        try {
            return (Boolean) despawnBot.invoke(null, server, name);
        } catch (IllegalAccessException | InvocationTargetException | RuntimeException error) {
            throw new IllegalStateException("VexBot removal failed.", error);
        }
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
