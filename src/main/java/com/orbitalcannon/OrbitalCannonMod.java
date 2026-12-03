package com.orbitalcannon;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.TntEntity;
import net.minecraft.entity.projectile.WitherSkullEntity;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.math.Vec3d;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** All state is accessed on the server thread. No client-side components are needed. */
public final class OrbitalCannonMod implements ModInitializer {
    private static final Logger LOGGER = LoggerFactory.getLogger("orbital_cannon");
    private static final int TICKS_PER_SECOND = 20;
    private static final int WARNING_TICKS = 3 * TICKS_PER_SECOND;
    private static final int DEFAULT_INTERVAL = 30 * TICKS_PER_SECOND;
    private static final int SKULL_LIFETIME_TICKS = 200;
    private static final int MAX_SPAWNS_PER_TICK = 12;
    private static final double TNT_SPACING = 2.0;
    private static final double SPIRAL_SPACING = 2.0;
    private static final double GOLDEN_ANGLE = Math.PI * (3.0 - Math.sqrt(5.0));
    private static final int MAX_INTERVAL_SECONDS = Integer.MAX_VALUE / TICKS_PER_SECOND;

    private enum Mode { STAB, NUKE, WITHER }

    private enum Difficulty {
        EASY(36, 48, 48, 11), MEDIUM(90, 120, 120, 17), HARD(360, 480, 240, 29);

        private final int stabCount;
        private final int nukeCount;
        private final int skullCount;
        private final int stabFuseSpread;

        Difficulty(int stabCount, int nukeCount, int skullCount, int stabFuseSpread) {
            this.stabCount = stabCount;
            this.nukeCount = nukeCount;
            this.skullCount = skullCount;
            this.stabFuseSpread = stabFuseSpread;
        }
    }

    private record Strike(ServerWorld world, double x, double y, double z,
                          Mode mode, Difficulty difficulty, long fireAtTick) { }

    private record SkullExpiry(WitherSkullEntity skull, long discardAtTick) { }

    private static final class PayloadBatch {
        final Strike strike;
        final double topY;
        final int count;
        final int width;
        int nextIndex;
        int spawned;

        PayloadBatch(Strike strike) {
            this.strike = strike;
            this.topY = Math.min(strike.y() + 50.0, strike.world().getTopYInclusive() - 1.0);
            this.count = switch (strike.mode()) {
                case STAB -> strike.difficulty().stabCount;
                case NUKE -> strike.difficulty().nukeCount;
                case WITHER -> strike.difficulty().skullCount;
            };
            int layers = Math.max(1, (int) Math.floor(Math.max(0, topY - strike.y()) / TNT_SPACING) + 1);
            int columns = (count + layers - 1) / layers;
            this.width = Math.max(6, (int) Math.ceil(Math.sqrt(columns)));
        }
    }

    private final Deque<PayloadBatch> payloads = new ArrayDeque<>();
    private final List<SkullExpiry> skulls = new ArrayList<>();
    private final List<Strike> pending = new ArrayList<>();
    private final Map<UUID, Long> warningUntil = new HashMap<>();
    private boolean enabled = true;
    private boolean hud = true;
    private Mode mode = Mode.STAB;
    private Difficulty difficulty = Difficulty.MEDIUM;
    private int intervalTicks = DEFAULT_INTERVAL;
    private int ticksUntilLock = DEFAULT_INTERVAL;
    private long tick;

    @Override
    public void onInitialize() {
        ServerLifecycleEvents.SERVER_STARTED.register(server -> reset());
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> reset());
        ServerTickEvents.END_SERVER_TICK.register(this::onServerTick);
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
            dispatcher.register(CommandManager.literal("orbitalcannon")
                .requires(CommandManager.requirePermissionLevel(CommandManager.GAMEMASTERS_CHECK))
                .then(CommandManager.literal("toggle").executes(context -> toggle(context.getSource())))
                .then(CommandManager.literal("status").executes(context -> status(context.getSource())))
                .then(CommandManager.literal("fire").executes(context -> fire(context.getSource())))
                .then(CommandManager.literal("interval")
                    .then(CommandManager.argument("seconds", IntegerArgumentType.integer(5, MAX_INTERVAL_SECONDS))
                        .executes(context -> setInterval(context.getSource(),
                            IntegerArgumentType.getInteger(context, "seconds")))))
                .then(CommandManager.literal("mode")
                    .then(CommandManager.literal("stab")
                        .executes(context -> setMode(context.getSource(), Mode.STAB)))
                    .then(CommandManager.literal("nuke")
                        .executes(context -> setMode(context.getSource(), Mode.NUKE)))
                    .then(CommandManager.literal("wither")
                        .executes(context -> setMode(context.getSource(), Mode.WITHER))))
                .then(CommandManager.literal("difficulty")
                    .then(CommandManager.literal("easy")
                        .executes(context -> setDifficulty(context.getSource(), Difficulty.EASY)))
                    .then(CommandManager.literal("medium")
                        .executes(context -> setDifficulty(context.getSource(), Difficulty.MEDIUM)))
                    .then(CommandManager.literal("hard")
                        .executes(context -> setDifficulty(context.getSource(), Difficulty.HARD))))
                .then(CommandManager.literal("hud").executes(context -> toggleHud(context.getSource())))));
    }

    private void reset() {
        pending.clear();
        payloads.clear();
        skulls.clear();
        warningUntil.clear();
        enabled = true;
        hud = true;
        mode = Mode.STAB;
        difficulty = Difficulty.MEDIUM;
        intervalTicks = DEFAULT_INTERVAL;
        ticksUntilLock = intervalTicks;
        tick = 0;
    }

    private void onServerTick(MinecraftServer server) {
        tick++;
        // Clean up missed skulls even while the cannon is paused.
        for (Iterator<SkullExpiry> it = skulls.iterator(); it.hasNext();) {
            SkullExpiry expiry = it.next();
            if (expiry.skull().isRemoved()) {
                it.remove();
            } else if (tick >= expiry.discardAtTick()) {
                expiry.skull().discard();
                it.remove();
            }
        }
        if (!enabled) return;

        for (Iterator<Strike> it = pending.iterator(); it.hasNext();) {
            Strike strike = it.next();
            if (tick >= strike.fireAtTick()) {
                payloads.addLast(new PayloadBatch(strike));
                it.remove();
            }
        }
        // A single global budget prevents all targets from spawning hundreds of entities in one tick.
        // Rotate batches so simultaneous targets make progress fairly.
        for (int budget = MAX_SPAWNS_PER_TICK; budget > 0 && !payloads.isEmpty(); budget--) {
            PayloadBatch batch = payloads.removeFirst();
            spawnNext(batch);
            if (batch.nextIndex < batch.count) {
                payloads.addLast(batch);
            } else {
                logPayload(batch.strike, batch.spawned, batch.count);
            }
        }
        warningUntil.entrySet().removeIf(entry -> entry.getValue() <= tick);

        if (--ticksUntilLock <= 0) {
            lockOn(server);
            ticksUntilLock = intervalTicks;
        }
        if (hud && tick % TICKS_PER_SECOND == 0) {
            int seconds = 1 + (ticksUntilLock - 1) / TICKS_PER_SECOND;
            for (ServerPlayerEntity player : server.getPlayerManager().getPlayerList()) {
                if (!warningUntil.containsKey(player.getUuid())) {
                    player.sendMessage(Text.literal("Orbital cannon: " + seconds + "s until lock-on"), true);
                }
            }
        }
    }

    private int lockOn(MinecraftServer server) {
        int targets = 0;
        for (ServerPlayerEntity player : server.getPlayerManager().getPlayerList()) {
            if (player.isCreative() || player.isSpectator()) continue;
            ServerWorld world = player.getEntityWorld();
            double x = player.getX(), y = player.getY(), z = player.getZ();
            pending.add(new Strike(world, x, y, z, mode, difficulty, tick + WARNING_TICKS));
            targets++;
            warningUntil.put(player.getUuid(), tick + WARNING_TICKS);
            player.sendMessage(Text.literal(String.format(Locale.ROOT,
                "⚠ ORBITAL CANNON LOCKED: [%.1f, %.1f] — 3s TO IMPACT", x, z)), true);
            world.playSound(null, x, y, z, SoundEvents.BLOCK_PISTON_EXTEND, SoundCategory.BLOCKS, 1.0f, 1.0f);
            world.playSound(null, x, y, z, SoundEvents.BLOCK_DISPENSER_DISPENSE, SoundCategory.BLOCKS, 1.0f, 1.0f);
        }
        return targets;
    }

    private void spawnNext(PayloadBatch batch) {
        Strike strike = batch.strike;
        int i = batch.nextIndex++;
        if (strike.mode() == Mode.WITHER) {
            double angle = i * GOLDEN_ANGLE;
            double radius = SPIRAL_SPACING * Math.sqrt(i);
            WitherSkullEntity skull = new WitherSkullEntity(EntityType.WITHER_SKULL, strike.world());
            skull.setPos(strike.x() + radius * Math.cos(angle), batch.topY,
                         strike.z() + radius * Math.sin(angle));
            skull.setCharged(true);
            skull.setVelocity(new Vec3d(0, -2.0, 0));
            skull.accelerationPower = 0.35;
            if (strike.world().spawnEntity(skull)) {
                batch.spawned++;
                skulls.add(new SkullExpiry(skull, tick + SKULL_LIFETIME_TICKS));
            }
            return;
        }

        double x, y, z, vx = 0, vz = 0;
        if (strike.mode() == Mode.STAB) {
            int layerSize = batch.width * batch.width;
            int column = i % layerSize;
            x = strike.x() + (column % batch.width - (batch.width - 1) / 2.0) * TNT_SPACING;
            z = strike.z() + (column / batch.width - (batch.width - 1) / 2.0) * TNT_SPACING;
            y = batch.topY - (i / layerSize) * TNT_SPACING;
        } else {
            double angle = i * GOLDEN_ANGLE;
            double radius = SPIRAL_SPACING * Math.sqrt(i);
            x = strike.x() + radius * Math.cos(angle);
            z = strike.z() + radius * Math.sin(angle);
            y = batch.topY;
            double speed = 0.16 + 0.56 * i / (batch.count - 1.0);
            vx = Math.cos(angle) * speed;
            vz = Math.sin(angle) * speed;
        }
        TntEntity tnt = new TntEntity(strike.world(), x, y, z, null);
        tnt.setVelocity(new Vec3d(vx, -1.0, vz));
        int travelTicks = estimateFallTicks(Math.max(0.0, y - strike.y()));
        int offset = strike.mode() == Mode.STAB
            ? i * strike.difficulty().stabFuseSpread / (batch.count - 1) : 0;
        tnt.setFuse(travelTicks + offset);
        if (strike.world().spawnEntity(tnt)) batch.spawned++;
    }

    private void logPayload(Strike strike, int spawned, int expected) {
        LOGGER.info("Orbital {} {} payload: spawned {}/{} entities at [{}, {}, {}] in {}",
            strike.mode().name().toLowerCase(Locale.ROOT), strike.difficulty().name().toLowerCase(Locale.ROOT),
            spawned, expected, strike.x(), strike.y(), strike.z(), strike.world().getRegistryKey().getValue());
        if (spawned != expected) {
            LOGGER.warn("Some orbital payload entities could not be spawned; check server logs and loaded chunks.");
        }
    }

    /** Estimate TNT flight in clear air using vanilla gravity and drag, in ticks. */
    private static int estimateFallTicks(double distance) {
        double fallen = 0.0;
        double velocity = 1.0;
        int ticks = 0;
        while (fallen < distance && ticks < 80) {
            velocity += 0.04;
            fallen += velocity;
            velocity *= 0.98;
            ticks++;
        }
        return Math.max(1, ticks);
    }

    private int status(ServerCommandSource source) {
        return reply(source, "Orbital cannon: " + (enabled ? "enabled" : "paused")
            + ", mode " + mode.name().toLowerCase(Locale.ROOT)
            + ", difficulty " + difficulty.name().toLowerCase(Locale.ROOT)
            + ", next lock-on in " + (1 + (ticksUntilLock - 1) / TICKS_PER_SECOND)
            + "s, " + payloads.size() + " active payload(s).");
    }

    private int fire(ServerCommandSource source) {
        if (!enabled) {
            source.sendError(Text.literal("Orbital cannon is paused; use /orbitalcannon toggle to enable it."));
            return 0;
        }
        int targets = lockOn(source.getServer());
        if (targets == 0) {
            source.sendError(Text.literal("No online Survival or Adventure players to target."));
            return 0;
        }
        return reply(source, "Orbital cannon locked onto " + targets + " player(s). Payload releases in 3 seconds.");
    }

    private int toggle(ServerCommandSource source) {
        enabled = !enabled;
        // Cancel warnings and queued entities. Already spawned entities remain in the world.
        pending.clear();
        payloads.clear();
        warningUntil.clear();
        ticksUntilLock = intervalTicks;
        return reply(source, "Orbital cannon " + (enabled ? "enabled" : "paused") + ".");
    }

    private int setInterval(ServerCommandSource source, int seconds) {
        intervalTicks = seconds * TICKS_PER_SECOND;
        ticksUntilLock = intervalTicks;
        return reply(source, "Orbital cannon lock-on interval set to " + seconds + " seconds.");
    }

    private int setMode(ServerCommandSource source, Mode newMode) {
        mode = newMode;
        return reply(source, "Orbital cannon mode set to " + mode.name().toLowerCase(Locale.ROOT) + ".");
    }

    private int setDifficulty(ServerCommandSource source, Difficulty newDifficulty) {
        difficulty = newDifficulty;
        return reply(source, "Orbital cannon difficulty set to " + difficulty.name().toLowerCase(Locale.ROOT) + ".");
    }

    private int toggleHud(ServerCommandSource source) {
        hud = !hud;
        return reply(source, "Orbital cannon countdown HUD " + (hud ? "enabled" : "disabled") + ".");
    }

    private int reply(ServerCommandSource source, String message) {
        source.sendFeedback(() -> Text.literal(message), true);
        return 1;
    }
}
