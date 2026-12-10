package com.nullarena;

import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.nullarena.integration.VexBotAdapter;
import com.nullarena.mixin.FallingBlockEntityInvoker;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.minecraft.block.Blocks;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.NbtComponent;
import net.minecraft.enchantment.Enchantments;
import net.minecraft.entity.FallingBlockEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.ServerCommandSource;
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

/** Server-side Null Arena controller: NULL guards, commander escort, portals, orbital pearls, and structures. */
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
        totem.addEnchantment(
            player.getEntityWorld().getRegistryManager().getEntryOrThrow(Enchantments.VANISHING_CURSE), 1);
        return totem;
    }

    private static boolean isAnvilRod(ItemStack stack) {
        NbtComponent data = stack.get(DataComponentTypes.CUSTOM_DATA);
        return stack.isOf(Items.FISHING_ROD) && data != null
            && data.copyNbt().getBoolean("null_arena_anvil_rod", false);
    }

    private static int giveKit(ServerCommandSource source, NullEquipment.Rank rank)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayerEntity player = source.getPlayerOrThrow();
        var items = NullEquipment.kit(player, rank, GuardManager.ownerWeapon(player), GuardManager.ownerTrim(player));
        for (ItemStack item : items) {
            player.giveOrDropStack(item);
        }
        source.sendFeedback(() -> Text.literal("Gave NULL " + rank.name().toLowerCase(Locale.ROOT)
            + " kit (armor, shield, weapon, end stone, and combat potions)."), false);
        return 1;
    }

    private static int giveHorn(ServerCommandSource source, NullEquipment.HornVariant variant)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayerEntity player = source.getPlayerOrThrow();
        ItemStack horn = NullEquipment.makeHorn(player, variant);
        if (!player.getInventory().insertStack(horn)) {
            player.giveOrDropStack(horn);
        }
        String label = variant == NullEquipment.HornVariant.YEARN ? "Yearn" : "Dream";
        source.sendFeedback(() -> Text.literal(
            "Gave Horn of NULL (" + label + "). Right-click a hostile player to focus, or use in the air to rally."), false);
        return 1;
    }

    private static int anvilStatus(ServerCommandSource source)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayerEntity player = source.getPlayerOrThrow();
        long queued = strikes.stream().filter(strike -> strike.owner.equals(player.getUuid())).count();
        long seconds = (Math.max(0, cooldowns.getOrDefault(player.getUuid(), 0L) - ticks) + 19) / 20;
        source.sendFeedback(() -> Text.literal(
            "Your anvil strikes: " + queued + " queued, cooldown " + seconds + " seconds."), false);
        return 1;
    }

    private static int anvilCancel(ServerCommandSource source)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayerEntity player = source.getPlayerOrThrow();
        int before = strikes.size();
        strikes.removeIf(strike -> strike.owner.equals(player.getUuid()));
        int cancelled = before - strikes.size();
        source.sendFeedback(() -> Text.literal("Cancelled " + cancelled
            + " queued anvil strikes; already spawned anvils remain and cooldown is unchanged."), false);
        return cancelled;
    }

    private static int guardFormation(ServerCommandSource source, String formation)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        String message = GuardManager.formation(source.getPlayerOrThrow(), formation);
        source.sendFeedback(() -> Text.literal(message), false);
        return message.startsWith("No active") ? 0 : 1;
    }

    private static int sendPlayerFeedback(ServerCommandSource source, String message) {
        source.sendFeedback(() -> Text.literal(message), false);
        return message.startsWith("No active") || message.startsWith("Cannot")
            || message.startsWith("Target") || message.startsWith("Invalid") ? 0 : 1;
    }

    @Override
    public void onInitialize() {
        UseItemCallback.EVENT.register((user, world, hand) -> {
            ItemStack held = user.getStackInHand(hand);
            if (NullEquipment.isHorn(held)) {
                if (!(world instanceof ServerWorld) || !(user instanceof ServerPlayerEntity player)) {
                    return ActionResult.PASS;
                }
                return GuardManager.useHorn(player, held) ? ActionResult.SUCCESS : ActionResult.FAIL;
            }
            if (PearlCannon.isRod(held)) {
                if (!(world instanceof ServerWorld) || !(user instanceof ServerPlayerEntity player)) {
                    return ActionResult.PASS;
                }
                return PearlCannon.fire(player) ? ActionResult.SUCCESS : ActionResult.FAIL;
            }
            if (!isAnvilRod(held)) return ActionResult.PASS;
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
            LOGGER.info("Anvil strike queued at {} {} {} with spawn height {} for {}",
                target.x, target.y, target.z, y, player.getGameProfile().name());
            cooldowns.put(player.getUuid(), ticks + COOLDOWN);
            player.sendMessage(Text.literal("Anvil cannon firing: up to 45 falling anvils."), true);
            return ActionResult.SUCCESS;
        });

        CommandRegistrationCallback.EVENT.register((dispatcher, access, environment) -> {
            dispatcher.register(buildRootCommand("null"));
            dispatcher.register(buildRootCommand("nullarena"));
        });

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
            GuardManager.observeLeave(message);
            if (message.getContent() instanceof TranslatableTextContent translated) {
                String keyName = translated.getKey();
                return !keyName.equals("multiplayer.player.joined")
                    && !keyName.equals("multiplayer.player.joined.renamed");
            }
            return true;
        });
        ServerEntityEvents.ENTITY_LOAD.register((entity, world) -> PearlCannon.entityLoad(entity));
        ServerLivingEntityEvents.ALLOW_DAMAGE.register(GuardManager::allowDamage);
        ServerLivingEntityEvents.AFTER_DAMAGE.register(GuardManager::afterDamage);
        ServerLivingEntityEvents.AFTER_DEATH.register(GuardManager::afterDeath);
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            PearlCannon.stop(); GuardManager.stop(server); NullSkins.stop();
        });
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
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            strikes.clear(); cooldowns.clear(); StructureBuilder.stop(); CapitalBuilder.stop(); VexBotProbe.stop(); ticks = 0;
        });
    }

    private static LiteralArgumentBuilder<ServerCommandSource> buildGuardsSubtree(String branchName) {
        return CommandManager.literal(branchName)
            .requires(CommandManager.requirePermissionLevel(CommandManager.GAMEMASTERS_CHECK))
            .then(CommandManager.literal("status").executes(context -> {
                ServerPlayerEntity player = context.getSource().getPlayerOrThrow();
                context.getSource().sendFeedback(() -> Text.literal(GuardManager.describe(player)), false);
                return 1;
            }))
            .then(CommandManager.literal("roster")
                .executes(c -> {
                    String result = GuardManager.roster(c.getSource().getPlayerOrThrow(), 1);
                    c.getSource().sendFeedback(() -> Text.literal(result), false);
                    return 1;
                })
                .then(CommandManager.argument("page", IntegerArgumentType.integer(1)).executes(c -> {
                    String result = GuardManager.roster(
                        c.getSource().getPlayerOrThrow(), IntegerArgumentType.getInteger(c, "page"));
                    c.getSource().sendFeedback(() -> Text.literal(result), false);
                    return 1;
                })))
            .then(CommandManager.literal("dismiss").executes(context ->
                sendPlayerFeedback(context.getSource(), GuardManager.dismissSquad(context.getSource().getPlayerOrThrow()))))
            .then(CommandManager.literal("reset").executes(context ->
                sendPlayerFeedback(context.getSource(), GuardManager.dismissSquad(context.getSource().getPlayerOrThrow()))))
            .then(CommandManager.literal("ceasefire").executes(context ->
                sendPlayerFeedback(context.getSource(), GuardManager.ceasefire(context.getSource().getPlayerOrThrow()))))
            .then(CommandManager.literal("rally").executes(context ->
                sendPlayerFeedback(context.getSource(), GuardManager.rally(context.getSource().getPlayerOrThrow()))))
            .then(CommandManager.literal("focus")
                .then(CommandManager.argument("target", StringArgumentType.word()).executes(c ->
                    sendPlayerFeedback(c.getSource(), GuardManager.focus(
                        c.getSource().getPlayerOrThrow(), StringArgumentType.getString(c, "target"))))))
            .then(CommandManager.literal("stance")
                .then(CommandManager.literal("escort").executes(c ->
                    sendPlayerFeedback(c.getSource(), GuardManager.stance(c.getSource().getPlayerOrThrow(), GuardManager.Stance.ESCORT))))
                .then(CommandManager.literal("aggressive").executes(c ->
                    sendPlayerFeedback(c.getSource(), GuardManager.stance(c.getSource().getPlayerOrThrow(), GuardManager.Stance.AGGRESSIVE))))
                .then(CommandManager.literal("passive").executes(c ->
                    sendPlayerFeedback(c.getSource(), GuardManager.stance(c.getSource().getPlayerOrThrow(), GuardManager.Stance.PASSIVE))))
                .then(CommandManager.literal("hold").executes(c ->
                    sendPlayerFeedback(c.getSource(), GuardManager.stance(c.getSource().getPlayerOrThrow(), GuardManager.Stance.HOLD)))))
            .then(CommandManager.literal("ally")
                .then(CommandManager.literal("add")
                    .then(CommandManager.argument("name", StringArgumentType.word()).executes(c ->
                        sendPlayerFeedback(c.getSource(), GuardManager.addAlly(
                            c.getSource().getPlayerOrThrow(), StringArgumentType.getString(c, "name"))))))
                .then(CommandManager.literal("remove")
                    .then(CommandManager.argument("name", StringArgumentType.word()).executes(c ->
                        sendPlayerFeedback(c.getSource(), GuardManager.removeAlly(
                            c.getSource().getPlayerOrThrow(), StringArgumentType.getString(c, "name"))))))
                .then(CommandManager.literal("list").executes(c ->
                    sendPlayerFeedback(c.getSource(), GuardManager.listAllies(c.getSource().getPlayerOrThrow()))))
                .then(CommandManager.literal("clear").executes(c ->
                    sendPlayerFeedback(c.getSource(), GuardManager.clearAllies(c.getSource().getPlayerOrThrow())))))
            .then(CommandManager.literal("formation")
                .executes(c -> sendPlayerFeedback(
                    c.getSource(), GuardManager.formationInfo(c.getSource().getPlayerOrThrow())))
                .then(CommandManager.literal("ranks").executes(c -> guardFormation(c.getSource(), "RANKS")))
                .then(CommandManager.literal("line").executes(c -> guardFormation(c.getSource(), "LINE")))
                .then(CommandManager.literal("column").executes(c -> guardFormation(c.getSource(), "COLUMN")))
                .then(CommandManager.literal("circle").executes(c -> guardFormation(c.getSource(), "CIRCLE")))
                .then(CommandManager.literal("wedge").executes(c -> guardFormation(c.getSource(), "WEDGE")))
                .then(CommandManager.literal("shieldwall").executes(c -> guardFormation(c.getSource(), "SHIELDWALL")))
                .then(CommandManager.literal("hold").executes(c -> guardFormation(c.getSource(), "HOLD")))
                .then(CommandManager.literal("none").executes(c -> guardFormation(c.getSource(), "NONE")))
                .then(CommandManager.literal("spacing")
                    .then(CommandManager.literal("tight").executes(c ->
                        sendPlayerFeedback(c.getSource(), GuardManager.formationSpacing(c.getSource().getPlayerOrThrow(), "tight"))))
                    .then(CommandManager.literal("normal").executes(c ->
                        sendPlayerFeedback(c.getSource(), GuardManager.formationSpacing(c.getSource().getPlayerOrThrow(), "normal"))))
                    .then(CommandManager.literal("wide").executes(c ->
                        sendPlayerFeedback(c.getSource(), GuardManager.formationSpacing(c.getSource().getPlayerOrThrow(), "wide"))))))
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
                })));
    }

    private static LiteralArgumentBuilder<ServerCommandSource> buildRootCommand(String rootName) {
        return CommandManager.literal(rootName)
            .then(CommandManager.literal("help").executes(context -> {
                context.getSource().sendFeedback(() -> Text.literal(
                    "NULL commands: /null totem [reset], /null horn [dream|yearn], /null guards, /null custom, "
                    + "/null portals [cluster|wave|clear], /null kit, /null pearl, /null anvil and /null landmark. "
                    + "Landmark spawn is destructive; back up first."), false);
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
            .then(buildGuardsSubtree("guards"))
            .then(buildGuardsSubtree("squad"))
            .then(CommandManager.literal("custom")
                .requires(CommandManager.requirePermissionLevel(CommandManager.GAMEMASTERS_CHECK))
                .executes(c -> sendPlayerFeedback(c.getSource(), GuardManager.customStatus(c.getSource().getPlayerOrThrow())))
                .then(CommandManager.literal("status").executes(c ->
                    sendPlayerFeedback(c.getSource(), GuardManager.customStatus(c.getSource().getPlayerOrThrow()))))
                .then(CommandManager.literal("weapon")
                    .then(CommandManager.literal("sword").executes(c ->
                        sendPlayerFeedback(c.getSource(), GuardManager.setCustomWeapon(c.getSource().getPlayerOrThrow(), NullEquipment.WeaponStyle.SWORD))))
                    .then(CommandManager.literal("axe").executes(c ->
                        sendPlayerFeedback(c.getSource(), GuardManager.setCustomWeapon(c.getSource().getPlayerOrThrow(), NullEquipment.WeaponStyle.AXE))))
                    .then(CommandManager.literal("mace").executes(c ->
                        sendPlayerFeedback(c.getSource(), GuardManager.setCustomWeapon(c.getSource().getPlayerOrThrow(), NullEquipment.WeaponStyle.MACE)))))
                .then(CommandManager.literal("trim")
                    .then(CommandManager.literal("default").executes(c ->
                        sendPlayerFeedback(c.getSource(), GuardManager.setCustomTrim(c.getSource().getPlayerOrThrow(), NullEquipment.TrimStyle.DEFAULT))))
                    .then(CommandManager.literal("netherite").executes(c ->
                        sendPlayerFeedback(c.getSource(), GuardManager.setCustomTrim(c.getSource().getPlayerOrThrow(), NullEquipment.TrimStyle.NETHERITE))))
                    .then(CommandManager.literal("quartz").executes(c ->
                        sendPlayerFeedback(c.getSource(), GuardManager.setCustomTrim(c.getSource().getPlayerOrThrow(), NullEquipment.TrimStyle.QUARTZ))))
                    .then(CommandManager.literal("redstone").executes(c ->
                        sendPlayerFeedback(c.getSource(), GuardManager.setCustomTrim(c.getSource().getPlayerOrThrow(), NullEquipment.TrimStyle.REDSTONE))))
                    .then(CommandManager.literal("amethyst").executes(c ->
                        sendPlayerFeedback(c.getSource(), GuardManager.setCustomTrim(c.getSource().getPlayerOrThrow(), NullEquipment.TrimStyle.AMETHYST))))
                    .then(CommandManager.literal("diamond").executes(c ->
                        sendPlayerFeedback(c.getSource(), GuardManager.setCustomTrim(c.getSource().getPlayerOrThrow(), NullEquipment.TrimStyle.DIAMOND))))
                    .then(CommandManager.literal("emerald").executes(c ->
                        sendPlayerFeedback(c.getSource(), GuardManager.setCustomTrim(c.getSource().getPlayerOrThrow(), NullEquipment.TrimStyle.EMERALD))))
                    .then(CommandManager.literal("lapis").executes(c ->
                        sendPlayerFeedback(c.getSource(), GuardManager.setCustomTrim(c.getSource().getPlayerOrThrow(), NullEquipment.TrimStyle.LAPIS)))))
                .then(CommandManager.literal("commander")
                    .then(CommandManager.literal("right").executes(c ->
                        sendPlayerFeedback(c.getSource(), GuardManager.setCommanderSide(c.getSource().getPlayerOrThrow(), false))))
                    .then(CommandManager.literal("left").executes(c ->
                        sendPlayerFeedback(c.getSource(), GuardManager.setCommanderSide(c.getSource().getPlayerOrThrow(), true))))))
            .then(CommandManager.literal("portals")
                .requires(CommandManager.requirePermissionLevel(CommandManager.GAMEMASTERS_CHECK))
                .executes(c -> sendPlayerFeedback(c.getSource(),
                    PortalClusterManager.status(c.getSource().getPlayerOrThrow(), GuardManager.currentTick())))
                .then(CommandManager.literal("status").executes(c ->
                    sendPlayerFeedback(c.getSource(),
                        PortalClusterManager.status(c.getSource().getPlayerOrThrow(), GuardManager.currentTick()))))
                .then(CommandManager.literal("cluster")
                    .executes(c -> sendPlayerFeedback(c.getSource(),
                        PortalClusterManager.manualCluster(c.getSource().getPlayerOrThrow(), GuardManager.currentTick())))
                    .then(CommandManager.argument("count", IntegerArgumentType.integer(1, PortalClusterManager.MAX_CLUSTER_PORTALS))
                        .executes(c -> sendPlayerFeedback(c.getSource(),
                            PortalClusterManager.manualCluster(
                                c.getSource().getPlayerOrThrow(),
                                IntegerArgumentType.getInteger(c, "count"),
                                GuardManager.currentTick())))))
                .then(CommandManager.literal("wave").executes(c ->
                    sendPlayerFeedback(c.getSource(),
                        PortalClusterManager.portalWave(c.getSource().getPlayerOrThrow(), GuardManager.currentTick()))))
                .then(CommandManager.literal("auto")
                    .then(CommandManager.argument("value", BoolArgumentType.bool()).executes(c ->
                        sendPlayerFeedback(c.getSource(),
                            PortalClusterManager.setAuto(c.getSource().getPlayerOrThrow(), BoolArgumentType.getBool(c, "value"))))))
                .then(CommandManager.literal("clear").executes(c ->
                    sendPlayerFeedback(c.getSource(),
                        PortalClusterManager.clear(c.getSource().getPlayerOrThrow())))))
            .then(CommandManager.literal("horn")
                .requires(CommandManager.requirePermissionLevel(CommandManager.GAMEMASTERS_CHECK))
                .executes(c -> giveHorn(c.getSource(), NullEquipment.HornVariant.DREAM))
                .then(CommandManager.literal("dream").executes(c -> giveHorn(c.getSource(), NullEquipment.HornVariant.DREAM)))
                .then(CommandManager.literal("yearn").executes(c -> giveHorn(c.getSource(), NullEquipment.HornVariant.YEARN))))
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
                    ItemStack totem = makeNullTotem(player);
                    if (!player.getInventory().insertStack(totem)) {
                        player.giveOrDropStack(totem);
                    }
                    context.getSource().sendFeedback(() -> Text.literal(
                        "Gave Totem of Null (single squad charge). Carry it to summon guards; they stay if you put it away."), false);
                    return 1;
                })
                .then(CommandManager.literal("reset").executes(c ->
                    sendPlayerFeedback(c.getSource(), GuardManager.resetTotems(c.getSource().getPlayerOrThrow()))))
                .then(CommandManager.literal("recharge").executes(c ->
                    sendPlayerFeedback(c.getSource(), GuardManager.resetTotems(c.getSource().getPlayerOrThrow())))))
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
                .then(CommandManager.literal("cancel").executes(context -> PearlCannon.cancel(context.getSource())))
                .then(CommandManager.literal("rod").executes(context -> {
                    ServerPlayerEntity player = context.getSource().getPlayerOrThrow();
                    if (!player.getInventory().insertStack(PearlCannon.makeRod())) {
                        context.getSource().sendError(Text.literal("Inventory is full."));
                        return 0;
                    }
                    context.getSource().sendFeedback(() -> Text.literal(
                        "Gave NULL Orbital Pearl Rod. Aim at a block and right-click to deploy your guards."), false);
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
                .then(CommandManager.literal("spawn").executes(context -> CapitalBuilder.start(context.getSource())))
                .then(CommandManager.literal("cancel").executes(context -> CapitalBuilder.cancel(context.getSource()))));
    }

    private static void spawnNext(Strike strike) {
        int index = strike.index++;
        int ring = index < 8 ? 0 : index < 23 ? 1 : 2;
        int first = ring == 0 ? 0 : ring == 1 ? 8 : 23;
        int count = ring == 0 ? 8 : ring == 1 ? 15 : 22;
        double radius = (ring + 1) * 4.0;
        double angle = 2.0 * Math.PI * (index - first) / count + ring * 0.13;
        int x = (int) Math.floor(strike.target.x + radius * Math.cos(angle));
        int z = (int) Math.floor(strike.target.z + radius * Math.sin(angle));
        BlockPos pos = new BlockPos(x, strike.y, z);
        if (!strike.world.isChunkLoaded(pos) || !strike.world.getBlockState(pos).isAir()) return;
        FallingBlockEntity anvil = FallingBlockEntityInvoker.nullArena$create(strike.world,
            x + 0.5, strike.y, z + 0.5, Blocks.ANVIL.getDefaultState());
        anvil.setHurtEntities(2.0f, 40);
        if (strike.world.spawnEntity(anvil)) strike.spawned++;
    }
}
