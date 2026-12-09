package com.nullarena;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.io.IOException;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.nullarena.mixin.FallingBlockEntityInvoker;
import com.nullarena.integration.VexBotAdapter;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.minecraft.block.Blocks;
import net.minecraft.entity.FallingBlockEntity;
import net.minecraft.enchantment.Enchantments;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.NbtComponent;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.item.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.text.TranslatableTextContent;
import net.minecraft.util.ActionResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Development slice: an independent, manually targeted anvil cannon. */
public final class NullArenaMod implements ModInitializer {
    private static final Logger LOGGER = LoggerFactory.getLogger("null_arena");
    private static final int LIMIT_PER_TICK = 6;
    private static final int MAX_QUEUED_STRIKES = 4;
    private static final long COOLDOWN = 20L * 30;
    private static final Deque<Strike> strikes = new ArrayDeque<>();
    private static final Map<UUID, Long> cooldowns = new HashMap<>();
    private static long ticks;
    private static final NullConfig config = new NullConfig();

    private static final class Strike {
        final ServerWorld world;
        final Vec3d target;
        final UUID owner;
        final int y;
        int index;
        int spawned;
        Strike(ServerWorld world, Vec3d target, int y, UUID owner) {
            this.world = world; this.target = target; this.y = y; this.owner = owner;
        }
    }

    private static ItemStack makeRod() {
        ItemStack rod = new ItemStack(Items.FISHING_ROD);
        NbtCompound marker = new NbtCompound();
        marker.putBoolean("null_arena_anvil_rod", true);
        rod.set(DataComponentTypes.CUSTOM_DATA, NbtComponent.of(marker));
        rod.set(DataComponentTypes.CUSTOM_NAME, Text.literal("Anvil Cannon Rod"));
        return rod;
    }

    private static ItemStack makeNullTotem(ServerPlayerEntity player) {
        ItemStack totem = new ItemStack(Items.TOTEM_OF_UNDYING);
        NbtCompound marker = new NbtCompound();
        marker.putBoolean("null_arena_totem", true);
        totem.set(DataComponentTypes.CUSTOM_DATA, NbtComponent.of(marker));
        totem.set(DataComponentTypes.CUSTOM_NAME, Text.literal("Totem of Null"));
        totem.addEnchantment(player.getEntityWorld().getRegistryManager().getEntryOrThrow(Enchantments.VANISHING_CURSE), 1);
        return totem;
    }

    private static boolean isAnvilRod(ItemStack stack) {
        NbtComponent data = stack.get(DataComponentTypes.CUSTOM_DATA);
        return stack.isOf(Items.FISHING_ROD) && data != null
            && data.copyNbt().getBoolean("null_arena_anvil_rod", false);
    }

    private static int giveKit(net.minecraft.server.command.ServerCommandSource source, NullEquipment.Rank rank)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayerEntity player = source.getPlayerOrThrow();
        int empty = 0;
        for (int i = 0; i < 36; i++) if (player.getInventory().getStack(i).isEmpty()) empty++;
        if (empty < 6) { source.sendError(Text.literal("NULL kit needs six empty inventory slots.")); return 0; }
        for (ItemStack item : NullEquipment.kit(player, rank)) player.getInventory().insertStack(item);
        source.sendFeedback(() -> Text.literal("Gave NULL " + rank.name().toLowerCase(java.util.Locale.ROOT) + " kit."), false);
        return 1;
    }
    private static int anvilStatus(net.minecraft.server.command.ServerCommandSource source)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayerEntity player = source.getPlayerOrThrow();
        long queued = strikes.stream().filter(strike -> strike.owner.equals(player.getUuid())).count();
        long seconds = (Math.max(0, cooldowns.getOrDefault(player.getUuid(), 0L) - ticks) + 19) / 20;
        source.sendFeedback(() -> Text.literal("Your anvil strikes: " + queued + " queued, cooldown " + seconds + " seconds."), false);
        return 1;
    }
    private static int anvilCancel(net.minecraft.server.command.ServerCommandSource source)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayerEntity player = source.getPlayerOrThrow();
        int before = strikes.size();
        strikes.removeIf(strike -> strike.owner.equals(player.getUuid()));
        int cancelled = before - strikes.size();
        source.sendFeedback(() -> Text.literal("Cancelled " + cancelled + " queued anvil strikes; already spawned anvils remain and cooldown is unchanged."), false);
        return cancelled;
    }

    private static int guardFormation(net.minecraft.server.command.ServerCommandSource source, String formation)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        String message = GuardManager.formation(source.getPlayerOrThrow(), formation);
        source.sendFeedback(() -> Text.literal(message), false);
        return message.startsWith("No active") ? 0 : 1;
    }

    @Override
    public void onInitialize() {
        UseItemCallback.EVENT.register((user, world, hand) -> {
            if (PearlCannon.isRod(user.getStackInHand(hand))) {
                if (!(world instanceof ServerWorld) || !(user instanceof ServerPlayerEntity player)) return ActionResult.PASS;
                return PearlCannon.fire(player) ? ActionResult.SUCCESS : ActionResult.FAIL;
            }
            if (!isAnvilRod(user.getStackInHand(hand))) return ActionResult.PASS;
            if (!(world instanceof ServerWorld serverWorld) || !(user instanceof ServerPlayerEntity player)) {
                return ActionResult.PASS;
            }
            if (player.isSpectator()) return ActionResult.FAIL;
            long until = cooldowns.getOrDefault(player.getUuid(), 0L);
            if (until > ticks) {
                player.sendMessage(Text.literal("Anvil cannon is cooling down."), true);
                return ActionResult.FAIL;
            }
            if (strikes.size() >= MAX_QUEUED_STRIKES) {
                player.sendMessage(Text.literal("Anvil cannon is busy; try again."), true);
                return ActionResult.FAIL;
            }
            HitResult hit = player.raycast(128.0, 1.0f, false);
            if (hit.getType() != HitResult.Type.BLOCK) {
                player.sendMessage(Text.literal("Aim at a block within 128 blocks."), true);
                return ActionResult.FAIL;
            }
            Vec3d target = hit.getPos();
            int y = Math.min((int) Math.floor(target.y) + 50, serverWorld.getTopYInclusive() - 1);
            if (y <= target.y + 3) {
                player.sendMessage(Text.literal("Not enough height for an anvil strike."), true);
                return ActionResult.FAIL;
            }
            strikes.addLast(new Strike(serverWorld, target, y, player.getUuid()));
            LOGGER.info("Anvil strike queued at {} {} {} with spawn height {} for {}", target.x, target.y, target.z, y, player.getGameProfile().name());
            cooldowns.put(player.getUuid(), ticks + COOLDOWN);
            player.sendMessage(Text.literal("Anvil cannon firing: up to 45 falling anvils."), true);
            return ActionResult.SUCCESS;
        });
        CommandRegistrationCallback.EVENT.register((dispatcher, access, environment) -> dispatcher.register(
            CommandManager.literal("null")
                .then(CommandManager.literal("help").executes(context -> {
                    context.getSource().sendFeedback(() -> Text.literal("NULL commands: /null totem, /null guards, /null kit, /null pearl, /null anvil and /null landmark. Landmark spawn is destructive; back up first."), false);
                    return 1;
                }))
                .then(CommandManager.literal("status").executes(context -> {
                    context.getSource().sendFeedback(() -> Text.literal("Null guards: desired " + config.count()
                        + "/150, " + (config.enabled() ? "enabled" : "disabled")
                        + "; active/pending " + GuardManager.count() + " (global maximum 300)."), false);
                    return 1;
                }))
                .then(CommandManager.literal("count")
                    .requires(CommandManager.requirePermissionLevel(CommandManager.GAMEMASTERS_CHECK))
                    .then(CommandManager.argument("number", StringArgumentType.word()).executes(context -> {
                        String requested = StringArgumentType.getString(context, "number");
                        try {
                            int applied = NullConfig.clampCount(requested);
                            config.update(applied, config.enabled());
                            context.getSource().sendFeedback(() -> Text.literal("Null guard count requested " + requested
                                + "; applied " + applied + " (maximum 150)."), false);
                            return 1;
                        } catch (IllegalArgumentException | IOException error) {
                            context.getSource().sendError(Text.literal("Count not saved: " + error.getMessage()));
                            return 0;
                        }
                    })))
                .then(CommandManager.literal("guards")
                    .requires(CommandManager.requirePermissionLevel(CommandManager.GAMEMASTERS_CHECK))
                    .then(CommandManager.literal("status").executes(context -> {
                        ServerPlayerEntity player = context.getSource().getPlayerOrThrow();
                        context.getSource().sendFeedback(() -> Text.literal(GuardManager.describe(player)), false);
                        return 1;
                    }))
                    .then(CommandManager.literal("roster")
                        .executes(c -> { String result = GuardManager.roster(c.getSource().getPlayerOrThrow(), 1); c.getSource().sendFeedback(() -> Text.literal(result), false); return 1; })
                        .then(CommandManager.argument("page", IntegerArgumentType.integer(1)).executes(c -> {
                            String result = GuardManager.roster(c.getSource().getPlayerOrThrow(), IntegerArgumentType.getInteger(c, "page"));
                            c.getSource().sendFeedback(() -> Text.literal(result), false); return 1;
                        })))
                    .then(CommandManager.literal("ceasefire").executes(context -> {
                        String message = GuardManager.ceasefire(context.getSource().getPlayerOrThrow());
                        context.getSource().sendFeedback(() -> Text.literal(message), false);
                        return message.startsWith("No active") ? 0 : 1;
                    }))
                    .then(CommandManager.literal("formation")
                        .then(CommandManager.literal("line").executes(c -> guardFormation(c.getSource(), "LINE")))
                        .then(CommandManager.literal("column").executes(c -> guardFormation(c.getSource(), "COLUMN")))
                        .then(CommandManager.literal("circle").executes(c -> guardFormation(c.getSource(), "CIRCLE")))
                        .then(CommandManager.literal("none").executes(c -> guardFormation(c.getSource(), "NONE"))))
                    .then(CommandManager.literal("count").then(CommandManager.argument("number", StringArgumentType.word())
                        .executes(context -> {
                            String requested = StringArgumentType.getString(context, "number");
                            try {
                                int applied = NullConfig.clampCount(requested);
                                config.update(applied, config.enabled());
                                context.getSource().sendFeedback(() -> Text.literal("Null guard count requested " + requested
                                    + "; applied " + applied + " (maximum 150)."), false);
                                return 1;
                            } catch (IllegalArgumentException | IOException error) {
                                context.getSource().sendError(Text.literal("Count not saved: " + error.getMessage()));
                                return 0;
                            }
                        })))
                    .then(CommandManager.literal("enabled").then(CommandManager.argument("value", BoolArgumentType.bool())
                        .executes(context -> {
                            boolean enabled = BoolArgumentType.getBool(context, "value");
                            try {
                                config.update(config.count(), enabled);
                                context.getSource().sendFeedback(() -> Text.literal("Null guards "
                                    + (enabled ? "enabled" : "disabled") + "."), false);
                                return 1;
                            } catch (IOException error) {
                                context.getSource().sendError(Text.literal("Setting not saved: " + error.getMessage()));
                                return 0;
                            }
                        }))))
                .then(CommandManager.literal("reload")
                    .requires(CommandManager.requirePermissionLevel(CommandManager.GAMEMASTERS_CHECK))
                    .executes(context -> {
                        try {
                            config.reload();
                            context.getSource().sendFeedback(() -> Text.literal("Null Arena configuration reloaded; guard count "
                                + config.count() + "."), false);
                            return 1;
                        } catch (IOException error) {
                            context.getSource().sendError(Text.literal("Reload failed; settings unchanged: " + error.getMessage()));
                            return 0;
                        }
                    }))
                .then(CommandManager.literal("kit")
                    .requires(CommandManager.requirePermissionLevel(CommandManager.GAMEMASTERS_CHECK))
                    .then(CommandManager.literal("soldier").executes(c -> giveKit(c.getSource(), NullEquipment.Rank.SOLDIER)))
                    .then(CommandManager.literal("general").executes(c -> giveKit(c.getSource(), NullEquipment.Rank.GENERAL)))
                    .then(CommandManager.literal("commander").executes(c -> giveKit(c.getSource(), NullEquipment.Rank.COMMANDER))))
                .then(CommandManager.literal("totem")
                    .requires(CommandManager.requirePermissionLevel(CommandManager.GAMEMASTERS_CHECK))
                    .executes(context -> {
                        ServerPlayerEntity player = context.getSource().getPlayerOrThrow();
                        if (!player.getInventory().insertStack(makeNullTotem(player))) {
                            context.getSource().sendError(Text.literal("Inventory is full."));
                            return 0;
                        }
                        context.getSource().sendFeedback(() -> Text.literal(
                            "Gave Totem of Null. Keep it in your inventory to summon guards."), false);
                        return 1;
                    }))
                .then(CommandManager.literal("botcheck")
                    .requires(CommandManager.requirePermissionLevel(CommandManager.GAMEMASTERS_CHECK))
                    .then(CommandManager.argument("name", StringArgumentType.word()).executes(context -> {
                        String name = StringArgumentType.getString(context, "name");
                        try {
                            boolean bot = VexBotAdapter.isBot(context.getSource().getServer(), name);
                            context.getSource().sendFeedback(() -> Text.literal("VexBot identity " + name + ": " + bot), false);
                            return 1;
                        } catch (IllegalStateException error) {
                            context.getSource().sendError(Text.literal(error.getMessage()));
                            return 0;
                        }
                    })))
                .then(CommandManager.literal("pearl")
                    .requires(CommandManager.requirePermissionLevel(CommandManager.GAMEMASTERS_CHECK))
                    .then(CommandManager.literal("fire").executes(context -> PearlCannon.fire(context.getSource())))
                    .then(CommandManager.literal("status").executes(context -> PearlCannon.status(context.getSource())))
                    .then(CommandManager.literal("arc")
                        .then(CommandManager.literal("high").executes(c -> PearlCannon.arc(c.getSource(), false)))
                        .then(CommandManager.literal("low").executes(c -> PearlCannon.arc(c.getSource(), true))))
                    .then(CommandManager.literal("cancel").executes(context -> PearlCannon.cancel(context.getSource())))
                    .then(CommandManager.literal("rod").executes(context -> {
                        ServerPlayerEntity player = context.getSource().getPlayerOrThrow();
                        if (!player.getInventory().insertStack(PearlCannon.makeRod())) {
                            context.getSource().sendError(Text.literal("Inventory is full."));
                            return 0;
                        }
                        context.getSource().sendFeedback(() -> Text.literal("Gave Pearl Cannon Rod. Face a direction and right-click to launch."), false);
                        return 1;
                    })))
                .then(CommandManager.literal("anvil")
                    .requires(CommandManager.requirePermissionLevel(CommandManager.GAMEMASTERS_CHECK))
                    .executes(context -> StructureBuilder.start(context.getSource(), false))
                    .then(CommandManager.literal("status").executes(c -> anvilStatus(c.getSource())))
                    .then(CommandManager.literal("cancel").executes(c -> anvilCancel(c.getSource())))
                    .then(CommandManager.literal("rod").executes(context -> {
                    ServerPlayerEntity player = context.getSource().getPlayerOrThrow();
                    if (!player.getInventory().insertStack(makeRod())) {
                        context.getSource().sendError(Text.literal("Inventory is full."));
                        return 0;
                    }
                    context.getSource().sendFeedback(() -> Text.literal("Aim at a block and right-click the Anvil Cannon Rod."), false);
                    return 1;
                })))
                .then(CommandManager.literal("landmark")
                    .requires(CommandManager.requirePermissionLevel(CommandManager.GAMEMASTERS_CHECK))
                    .then(CommandManager.literal("spawn")
                    .executes(context -> CapitalBuilder.start(context.getSource())))
                    .then(CommandManager.literal("cancel").executes(context -> CapitalBuilder.cancel(context.getSource()))))));
        if (Boolean.getBoolean("nullarena.testmode")) {
            CommandRegistrationCallback.EVENT.register((dispatcher, access, environment) -> dispatcher.register(
                CommandManager.literal("nullguardprobe")
                    .requires(CommandManager.requirePermissionLevel(CommandManager.GAMEMASTERS_CHECK))
                    .then(CommandManager.literal("spawn").then(CommandManager.argument("name", StringArgumentType.word())
                        .executes(c -> VexBotProbe.spawn(c.getSource(), StringArgumentType.getString(c, "name")))))
                    .then(CommandManager.literal("target").then(CommandManager.argument("name", StringArgumentType.word())
                        .executes(c -> {
                            String name = StringArgumentType.getString(c, "name");
                            if (!VexBotAdapter.isBot(c.getSource().getServer(), name)) {
                                c.getSource().sendError(Text.literal("Not a VexBot.")); return 0;
                            }
                            String value = VexBotAdapter.attackTarget(name);
                            c.getSource().sendFeedback(() -> Text.literal("VexBot target " + name + ": " + value), false);
                            return 1;
                        })))
                    .then(CommandManager.literal("formation").then(CommandManager.argument("name", StringArgumentType.word())
                        .executes(c -> {
                            String name = StringArgumentType.getString(c, "name");
                            if (!VexBotAdapter.isBot(c.getSource().getServer(), name)) {
                                c.getSource().sendError(Text.literal("Not a VexBot.")); return 0;
                            }
                            String value = VexBotAdapter.formation(name);
                            c.getSource().sendFeedback(() -> Text.literal("VexBot formation " + name + ": " + value), false);
                            return 1;
                        })))
                    .then(CommandManager.literal("claim").then(CommandManager.argument("name", StringArgumentType.word())
                        .executes(c -> VexBotProbe.claim(c.getSource(), StringArgumentType.getString(c, "name")))))
                    .then(CommandManager.literal("despawn").then(CommandManager.argument("name", StringArgumentType.word())
                        .executes(c -> VexBotProbe.despawn(c.getSource(), StringArgumentType.getString(c, "name")))))));
        }
        ServerMessageEvents.ALLOW_GAME_MESSAGE.register((server, message, overlay) -> {
            if (message.getContent() instanceof TranslatableTextContent translated) {
                String keyName = translated.getKey();
                // Hide vanilla join announcements only; leave and all other
                // game messages follow the server's normal broadcast behavior.
                return !keyName.equals("multiplayer.player.joined")
                    && !keyName.equals("multiplayer.player.joined.renamed");
            }
            return true;
        });
        ServerLivingEntityEvents.ALLOW_DAMAGE.register(GuardManager::allowDamage);
        ServerLivingEntityEvents.AFTER_DAMAGE.register(GuardManager::afterDamage);
        ServerLivingEntityEvents.AFTER_DEATH.register(GuardManager::afterDeath);
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> { PearlCannon.stop(); GuardManager.stop(server); NullSkins.stop(); });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            GuardManager.tick(server, config);
            PearlCannon.tick(server);
            ticks++;
            StructureBuilder.tick(server);
            CapitalBuilder.tick();
            cooldowns.entrySet().removeIf(entry -> entry.getValue() <= ticks);
            for (int i = 0; i < LIMIT_PER_TICK && !strikes.isEmpty(); i++) {
                Strike strike = strikes.removeFirst();
                spawnNext(strike);
                if (strike.index < 45) strikes.addLast(strike);
                else LOGGER.info("Anvil strike spawned {}/45 falling blocks", strike.spawned);
            }
        });
        ServerLifecycleEvents.SERVER_STARTING.register(server -> {
            VexBotAdapter.verifyApi();
            GuardManager.start(server);
            NullSkins.start(server);
            try {
                config.loadOrCreate();
            } catch (IOException error) {
                LOGGER.error("Cannot load Null Arena settings; keeping defaults: {}", error.getMessage());
            }
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> { strikes.clear(); cooldowns.clear(); StructureBuilder.stop(); CapitalBuilder.stop(); VexBotProbe.stop(); ticks = 0; });
    }

    private static void spawnNext(Strike strike) {
        int index = strike.index++;
        // Three staggered rings: 8 + 15 + 22 = 45, all at least 2 blocks apart.
        int ring = index < 8 ? 0 : index < 23 ? 1 : 2;
        int first = ring == 0 ? 0 : ring == 1 ? 8 : 23;
        int count = ring == 0 ? 8 : ring == 1 ? 15 : 22;
        double radius = (ring + 1) * 4.0;
        double angle = 2.0 * Math.PI * (index - first) / count + ring * 0.13;
        int x = (int) Math.floor(strike.target.x + radius * Math.cos(angle));
        int z = (int) Math.floor(strike.target.z + radius * Math.sin(angle));
        BlockPos pos = new BlockPos(x, strike.y, z);
        // Never force-load or carve out an occupied block when spawning the projectile.
        if (!strike.world.isChunkLoaded(pos) || !strike.world.getBlockState(pos).isAir()) return;
        FallingBlockEntity anvil = FallingBlockEntityInvoker.nullArena$create(strike.world,
            x + 0.5, strike.y, z + 0.5, Blocks.ANVIL.getDefaultState());
        anvil.setHurtEntities(2.0f, 40);
        if (strike.world.spawnEntity(anvil)) strike.spawned++;
    }
}
