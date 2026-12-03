package com.nullarena;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.entity.projectile.thrown.EnderPearlEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

/** A bounded simulated launcher for real, player-owned vanilla ender pearls. */
final class PearlCannon {
    private static final int MAX_ACTIVE = 4;
    private static final long COOLDOWN = 600, LIFETIME = 400;
    private static final Map<UUID, Long> cooldowns = new HashMap<>();
    private static final ArrayList<Flight> flights = new ArrayList<>();
    private static long tick;
    private record Flight(EnderPearlEntity pearl, UUID owner, ServerWorld world, long expires) { }
    private PearlCannon() { }

    static int fire(ServerCommandSource source) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayerEntity owner = source.getPlayerOrThrow();
        ServerWorld world = owner.getEntityWorld();
        if (owner.isSpectator() || !owner.isAlive()) { source.sendError(Text.literal("Cannot fire as a spectator or while dead.")); return 0; }
        if (cooldowns.getOrDefault(owner.getUuid(), 0L) > tick) { source.sendError(Text.literal("Pearl cannon is cooling down.")); return 0; }
        if (flights.size() >= MAX_ACTIVE) { source.sendError(Text.literal("Pearl cannon is busy.")); return 0; }
        double yaw = Math.toRadians(owner.getYaw());
        Vec3d direction = new Vec3d(-Math.sin(yaw), 0, Math.cos(yaw));
        Vec3d start = owner.getEyePos().add(direction.multiply(2));
        BlockPos pos = BlockPos.ofFloored(start);
        if (pos.getY() >= world.getTopYInclusive() - 2 || !world.isChunkLoaded(pos) || !world.getBlockState(pos).isAir()) {
            source.sendError(Text.literal("Pearl cannon needs clear, loaded space in front of you.")); return 0;
        }
        EnderPearlEntity pearl = new EnderPearlEntity(world, owner, new ItemStack(Items.ENDER_PEARL));
        pearl.setPosition(start);
        // Vanilla gravity and drag yield an approximately 80-block apex in open air.
        pearl.setVelocity(direction.x * 1.2, 2.7, direction.z * 1.2);
        if (!world.spawnEntity(pearl)) { source.sendError(Text.literal("Pearl launch failed.")); return 0; }
        flights.add(new Flight(pearl, owner.getUuid(), world, tick + LIFETIME));
        cooldowns.put(owner.getUuid(), tick + COOLDOWN);
        source.sendFeedback(() -> Text.literal("Pearl cannon fired in your facing direction."), false);
        return 1;
    }
    static void tick(MinecraftServer server) {
        tick++;
        cooldowns.entrySet().removeIf(e -> e.getValue() <= tick);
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
        flights.clear(); cooldowns.clear(); tick = 0;
    }
}
