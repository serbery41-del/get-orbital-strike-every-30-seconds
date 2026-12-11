package com.nullarena;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.NbtComponent;
import net.minecraft.entity.Entity;
import net.minecraft.entity.projectile.thrown.EnderPearlEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Bounded, server-thread simulation of the NULL orbital pearl deployment. */
public final class PearlCannon {
    private static final Logger LOG = LoggerFactory.getLogger("null_arena_pearl");
    private static final String TAG = "nullarena_orbital_pearl";
    private static final int MAX_STRIKES = 4, MAX_PER_STRIKE = 64, MAX_FLIGHTS = 64, PER_TICK = 4;
    private static final long COOLDOWN = 600, LIFETIME = 200;
    private static final Map<UUID, Long> cooldowns = new HashMap<>();
    private static final Deque<Strike> strikes = new ArrayDeque<>();
    private static final Map<UUID, Flight> flights = new HashMap<>();
    private static long tick;
    private record Strike(UUID owner, ServerWorld world, Vec3d target, int spawnY, Deque<GuardManager.DeploymentGuard> guards) { }
    private record Flight(EnderPearlEntity pearl, UUID owner, ServerWorld world, GuardManager.DeploymentGuard guard, long expires) { }
    private PearlCannon() { }

    static ItemStack makeRod() {
        ItemStack rod = new ItemStack(Items.FISHING_ROD);
        NbtCompound data = new NbtCompound(); data.putBoolean("null_arena_pearl_rod", true);
        rod.set(DataComponentTypes.CUSTOM_DATA, NbtComponent.of(data));
        rod.set(DataComponentTypes.CUSTOM_NAME, Text.literal("NULL Orbital Pearl Rod"));
        return rod;
    }
    static boolean isRod(ItemStack stack) {
        NbtComponent data = stack.get(DataComponentTypes.CUSTOM_DATA);
        return stack.isOf(Items.FISHING_ROD) && data != null && data.copyNbt().getBoolean("null_arena_pearl_rod", false);
    }
    static int fire(ServerCommandSource source) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        if (fire(source.getPlayerOrThrow())) return 1;
        source.sendError(Text.literal("Pearl launch failed; see player message."));
        return 0;
    }
    static boolean fire(ServerPlayerEntity owner) {
        ServerWorld world = owner.getEntityWorld();
        if (owner.isSpectator() || !owner.isAlive()) { message(owner, "Cannot fire as a spectator or while dead."); return false; }
        if (cooldowns.getOrDefault(owner.getUuid(), 0L) > tick) { message(owner, "Pearl cannon is cooling down."); return false; }
        if (strikes.size() >= MAX_STRIKES || flights.size() >= MAX_FLIGHTS) { message(owner, "Pearl cannon is busy."); return false; }
        HitResult hit = owner.raycast(128.0, 1.0f, false);
        if (hit.getType() != HitResult.Type.BLOCK) { message(owner, "Aim at a block within 128 blocks."); return false; }
        Vec3d target = hit.getPos();
        int y = Math.min((int) Math.floor(target.y) + 32, world.getTopYInclusive() - 1);
        BlockPos center = BlockPos.ofFloored(target.x, y, target.z);
        if (y <= target.y + 3 || !world.isChunkLoaded(center) || !world.getBlockState(center).isAir()) {
            message(owner, "No clear loaded air above the target."); return false;
        }
        List<GuardManager.DeploymentGuard> guards = GuardManager.deploymentGuards(owner, MAX_PER_STRIKE);
        if (guards.isEmpty()) { message(owner, "No ready NULL guards in this dimension."); return false; }
        strikes.addLast(new Strike(owner.getUuid(), world, target, y, new ArrayDeque<>(guards)));
        cooldowns.put(owner.getUuid(), tick + COOLDOWN);
        message(owner, "NULL orbital pearls incoming: " + guards.size() + " guards queued.");
        LOG.info("NULL pearl strike queued for {} at {} {} {} ({} guards)", owner.getGameProfile().name(), target.x, target.y, target.z, guards.size());
        return true;
    }
    private static void message(ServerPlayerEntity player, String text) { player.sendMessage(Text.literal(text), false); }
    static int status(ServerCommandSource source) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        UUID id = source.getPlayerOrThrow().getUuid();
        long queued = strikes.stream().filter(s -> s.owner().equals(id)).mapToLong(s -> s.guards().size()).sum();
        long active = flights.values().stream().filter(f -> f.owner().equals(id)).count();
        long seconds = (Math.max(0, cooldowns.getOrDefault(id, 0L) - tick) + 19) / 20;
        source.sendFeedback(() -> Text.literal("Your NULL pearls: queued " + queued + ", flying " + active + ", cooldown " + seconds + " seconds."), false);
        return 1;
    }
    static int cancel(ServerCommandSource source) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        UUID id = source.getPlayerOrThrow().getUuid();
        int queued = 0, flying = 0;
        var pending = strikes.iterator();
        while (pending.hasNext()) { Strike strike = pending.next(); if (strike.owner().equals(id)) { queued += strike.guards().size(); pending.remove(); } }
        var active = flights.values().iterator();
        while (active.hasNext()) { Flight flight = active.next(); if (flight.owner().equals(id)) { flight.pearl().discard(); active.remove(); flying++; } }
        int q = queued, f = flying;
        source.sendFeedback(() -> Text.literal("Cancelled " + q + " queued and " + f + " flying NULL pearls; cooldown unchanged."), false);
        return q + f;
    }
    /** A tagged pearl loaded from disk without a live in-memory strike is discarded. */
    static void entityLoad(Entity entity) {
        if (entity instanceof EnderPearlEntity && entity.getCommandTags().contains(TAG) && !flights.containsKey(entity.getUuid())) entity.discard();
    }
    public static boolean allowImpact(EnderPearlEntity pearl) {
        if (!pearl.getCommandTags().contains(TAG)) return true;
        Flight f = flights.get(pearl.getUuid());
        if (f == null || !(pearl.getEntityWorld() instanceof ServerWorld world) || f.world() != world || tick >= f.expires()) return false;
        ServerPlayerEntity bot = GuardManager.deploymentBot(world.getServer(), f.owner(), f.guard(), world);
        return bot != null && pearl.getOwner() == bot;
    }
    public static void reportImpact(EnderPearlEntity pearl) {
        Flight flight = flights.get(pearl.getUuid());
        if (flight == null || !pearl.isRemoved()) return;
        ServerPlayerEntity bot = GuardManager.deploymentBot(flight.world().getServer(), flight.owner(), flight.guard(), flight.world());
        if (bot != null) LOG.info("NULL pearl landed for guard {} at {} {} {}", flight.guard().name(), bot.getX(), bot.getY(), bot.getZ());
    }
    static void tick(MinecraftServer server) {
        tick++;
        cooldowns.entrySet().removeIf(e -> e.getValue() <= tick);
        var live = flights.values().iterator();
        while (live.hasNext()) {
            Flight f = live.next();
            if (f.pearl().isRemoved()) { live.remove(); continue; }
            if (!allowImpact(f.pearl())) { f.pearl().discard(); live.remove(); }
        }
        int budget = PER_TICK;
        while (budget > 0 && !strikes.isEmpty() && flights.size() < MAX_FLIGHTS) {
            Strike strike = strikes.removeFirst();
            GuardManager.DeploymentGuard requested = strike.guards().removeFirst();
            ServerPlayerEntity bot = GuardManager.deploymentBot(server, strike.owner(), requested, strike.world());
            if (bot != null) {
                double x = strike.target().x + (strike.world().random.nextDouble() - 0.5) * 6;
                double z = strike.target().z + (strike.world().random.nextDouble() - 0.5) * 6;
                BlockPos pos = BlockPos.ofFloored(x, strike.spawnY(), z);
                if (strike.world().isChunkLoaded(pos) && strike.world().getBlockState(pos).isAir()) {
                    EnderPearlEntity pearl = new EnderPearlEntity(strike.world(), bot, new ItemStack(Items.ENDER_PEARL));
                    pearl.setPosition(x, strike.spawnY(), z); pearl.setVelocity(0, -1.5, 0); pearl.addCommandTag(TAG);
                    Flight flight = new Flight(pearl, strike.owner(), strike.world(), requested, tick + LIFETIME);
                    flights.put(pearl.getUuid(), flight); // Register before ENTITY_LOAD fires.
                    if (!strike.world().spawnEntity(pearl)) flights.remove(pearl.getUuid());
                    else LOG.info("NULL pearl launched for guard {}", requested.name());
                }
            }
            budget--;
            if (!strike.guards().isEmpty()) strikes.addLast(strike);
        }
    }
    static void stop() {
        for (Flight flight : flights.values()) flight.pearl().discard();
        flights.clear(); strikes.clear(); cooldowns.clear(); tick = 0;
    }
}
