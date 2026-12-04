package com.nullarena;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.entity.projectile.thrown.EnderPearlEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.NbtComponent;
import net.minecraft.nbt.NbtCompound;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

/** A bounded simulated launcher for real, player-owned vanilla ender pearls. */
final class PearlCannon {
    private static final Logger LOG = LoggerFactory.getLogger("null_arena_pearl");
    private static final int MAX_ACTIVE = 4;
    private static final long COOLDOWN = 600, LIFETIME = 400;
    private static final Map<UUID, Long> cooldowns = new HashMap<>();
    private static final Map<UUID, Boolean> lowArcs = new HashMap<>();
    private static final ArrayList<Flight> flights = new ArrayList<>();
    private static long tick;
    private record Flight(EnderPearlEntity pearl, UUID owner, ServerWorld world, long expires) { }
    private PearlCannon() { }

    static ItemStack makeRod() {
        ItemStack rod = new ItemStack(Items.FISHING_ROD);
        NbtCompound data = new NbtCompound();
        data.putBoolean("null_arena_pearl_rod", true);
        rod.set(DataComponentTypes.CUSTOM_DATA, NbtComponent.of(data));
        rod.set(DataComponentTypes.CUSTOM_NAME, Text.literal("Pearl Cannon Rod"));
        return rod;
    }
    static boolean isRod(ItemStack stack) {
        NbtComponent data = stack.get(DataComponentTypes.CUSTOM_DATA);
        return stack.isOf(Items.FISHING_ROD) && data != null
            && data.copyNbt().getBoolean("null_arena_pearl_rod", false);
    }
    static int fire(ServerCommandSource source) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayerEntity player = source.getPlayerOrThrow();
        if (cooldowns.getOrDefault(player.getUuid(), 0L) > tick) {
            source.sendError(Text.literal("Pearl cannon is cooling down."));
            return 0;
        }
        if (!fire(player)) { source.sendError(Text.literal("Pearl launch failed; see player message.")); return 0; }
        source.sendFeedback(() -> Text.literal("Pearl cannon fired in your facing direction."), false);
        return 1;
    }
    static boolean fire(ServerPlayerEntity owner) {
        ServerWorld world = owner.getEntityWorld();
        if (owner.isSpectator() || !owner.isAlive()) { message(owner, "Cannot fire as a spectator or while dead."); return false; }
        if (cooldowns.getOrDefault(owner.getUuid(), 0L) > tick) { message(owner, "Pearl cannon is cooling down."); return false; }
        if (flights.size() >= MAX_ACTIVE) { message(owner, "Pearl cannon is busy."); return false; }
        double yaw = Math.toRadians(owner.getYaw());
        Vec3d direction = new Vec3d(-Math.sin(yaw), 0, Math.cos(yaw));
        Vec3d start = owner.getEyePos().add(direction.multiply(2));
        BlockPos pos = BlockPos.ofFloored(start);
        if (pos.getY() >= world.getTopYInclusive() - 2 || !world.isChunkLoaded(pos) || !world.getBlockState(pos).isAir()) {
            message(owner, "Pearl cannon needs clear, loaded space in front of you."); return false;
        }
        EnderPearlEntity pearl = new EnderPearlEntity(world, owner, new ItemStack(Items.ENDER_PEARL));
        pearl.setPosition(start);
        // Vanilla gravity and drag yield an approximately 80-block apex in open air.
        pearl.setVelocity(direction.x * 1.2, lowArcs.getOrDefault(owner.getUuid(), false) ? 0.6 : 2.7, direction.z * 1.2);
        if (!world.spawnEntity(pearl)) { message(owner, "Pearl launch failed."); return false; }
        flights.add(new Flight(pearl, owner.getUuid(), world, tick + LIFETIME));
        cooldowns.put(owner.getUuid(), tick + COOLDOWN);
        message(owner, "Pearl cannon fired in your facing direction.");
        LOG.info("Pearl cannon fired for {}", owner.getGameProfile().name());
        return true;
    }
    private static void message(ServerPlayerEntity player, String text) {
        player.sendMessage(Text.literal(text), false);
    }
    static int arc(ServerCommandSource source, boolean low) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayerEntity player = source.getPlayerOrThrow();
        if (low) lowArcs.put(player.getUuid(), true); else lowArcs.remove(player.getUuid());
        source.sendFeedback(() -> Text.literal("Your pearl arc: " + (low ? "low" : "high") + "."), false);
        return 1;
    }
    static int status(ServerCommandSource source) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayerEntity player = source.getPlayerOrThrow();
        long active = flights.stream().filter(f -> f.owner().equals(player.getUuid()) && !f.pearl().isRemoved()).count();
        long remaining = Math.max(0, cooldowns.getOrDefault(player.getUuid(), 0L) - tick);
        long seconds = (remaining + 19) / 20;
        source.sendFeedback(() -> Text.literal("Your pearl: active " + active + ", cooldown " + seconds + " seconds, arc " + (lowArcs.getOrDefault(player.getUuid(), false) ? "low" : "high") + "."), false);
        return 1;
    }
    static int cancel(ServerCommandSource source) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayerEntity player = source.getPlayerOrThrow();
        int count = 0;
        var it = flights.iterator();
        while (it.hasNext()) {
            Flight flight = it.next();
            if (!flight.owner().equals(player.getUuid())) continue;
            if (!flight.pearl().isRemoved()) { flight.pearl().discard(); count++; }
            it.remove();
        }
        int cancelled = count;
        source.sendFeedback(() -> Text.literal("Cancelled " + cancelled + " of your pearl flights; cooldown is unchanged."), false);
        return cancelled;
    }
    static void tick(MinecraftServer server) {
        tick++;
        cooldowns.entrySet().removeIf(e -> e.getValue() <= tick);
        lowArcs.keySet().removeIf(id -> server.getPlayerManager().getPlayer(id) == null);
        flights.removeIf(flight -> {
            if (flight.pearl().isRemoved()) return true;
            ServerPlayerEntity owner = server.getPlayerManager().getPlayer(flight.owner());
            if (owner == null || !owner.isAlive() || owner.isSpectator() || owner.getEntityWorld() != flight.world() || tick >= flight.expires()) {
                flight.pearl().discard();
                return true;
            }
            return false;
        });
    }
    static void stop() {
        for (Flight flight : flights) if (!flight.pearl().isRemoved()) flight.pearl().discard();
        flights.clear(); cooldowns.clear(); lowArcs.clear(); tick = 0;
    }
}
