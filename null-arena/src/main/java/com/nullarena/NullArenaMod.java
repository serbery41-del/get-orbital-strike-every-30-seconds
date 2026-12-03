package com.nullarena;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import com.nullarena.mixin.FallingBlockEntityInvoker;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.minecraft.block.Blocks;
import net.minecraft.entity.FallingBlockEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.text.TranslatableTextContent;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

/** Development slice: an independent, manually targeted anvil cannon. */
public final class NullArenaMod implements ModInitializer {
    private static final int LIMIT_PER_TICK = 6;
    private static final int MAX_QUEUED_STRIKES = 4;
    private static final long COOLDOWN = 20L * 30;
    private static final Deque<Strike> strikes = new ArrayDeque<>();
    private static final Map<UUID, Long> cooldowns = new HashMap<>();
    private static long ticks;
    private static Item anvilRod;

    private static final class Strike {
        final ServerWorld world;
        final Vec3d target;
        final int y;
        int index;
        int spawned;
        Strike(ServerWorld world, Vec3d target, int y) {
            this.world = world; this.target = target; this.y = y;
        }
    }

    private static final class AnvilRod extends Item {
        AnvilRod(Settings settings) { super(settings); }
        @Override
        public ActionResult use(World world, PlayerEntity user, Hand hand) {
            if (!(world instanceof ServerWorld serverWorld) || !(user instanceof ServerPlayerEntity player)) {
                return ActionResult.SUCCESS;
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
            strikes.addLast(new Strike(serverWorld, target, y));
            cooldowns.put(player.getUuid(), ticks + COOLDOWN);
            player.sendMessage(Text.literal("Anvil cannon firing: 45 falling anvils."), true);
            return ActionResult.SUCCESS;
        }
    }

    @Override
    public void onInitialize() {
        RegistryKey<Item> key = RegistryKey.of(RegistryKeys.ITEM, Identifier.of("null_arena", "anvil_cannon_rod"));
        anvilRod = Registry.register(Registries.ITEM, key, new AnvilRod(new Item.Settings().registryKey(key).maxCount(1)));
        CommandRegistrationCallback.EVENT.register((dispatcher, access, environment) -> dispatcher.register(
            CommandManager.literal("null").requires(CommandManager.requirePermissionLevel(CommandManager.GAMEMASTERS_CHECK))
                .then(CommandManager.literal("anvil")
                    .executes(context -> StructureBuilder.start(context.getSource(), false))
                    .then(CommandManager.literal("rod").executes(context -> {
                    ServerPlayerEntity player = context.getSource().getPlayerOrThrow();
                    if (!player.getInventory().insertStack(new ItemStack(anvilRod))) {
                        context.getSource().sendError(Text.literal("Inventory is full."));
                        return 0;
                    }
                    context.getSource().sendFeedback(() -> Text.literal("Aim at a block and right-click the Anvil Cannon Rod."), false);
                    return 1;
                })))
                .then(CommandManager.literal("landmark").then(CommandManager.literal("spawn")
                    .executes(context -> StructureBuilder.start(context.getSource(), true))))));
        ServerMessageEvents.ALLOW_GAME_MESSAGE.register((server, message, overlay) -> {
            if (message.getContent() instanceof TranslatableTextContent translated) {
                String keyName = translated.getKey();
                return !keyName.equals("multiplayer.player.joined")
                    && !keyName.equals("multiplayer.player.joined.renamed")
                    && !keyName.equals("multiplayer.player.left");
            }
            return true;
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            ticks++;
            StructureBuilder.tick(server);
            cooldowns.entrySet().removeIf(entry -> entry.getValue() <= ticks);
            for (int i = 0; i < LIMIT_PER_TICK && !strikes.isEmpty(); i++) {
                Strike strike = strikes.removeFirst();
                spawnNext(strike);
                if (strike.index < 45) strikes.addLast(strike);
            }
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> { strikes.clear(); cooldowns.clear(); StructureBuilder.stop(); ticks = 0; });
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
