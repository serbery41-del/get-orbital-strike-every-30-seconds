package com.nullarena;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.world.World;

/** A small, bounded, non-destructive construction queue for the two prototypes. */
final class StructureBuilder {
    private static final int BLOCKS_PER_TICK = 100;
    private static Build active;
    private record Placement(BlockPos pos, BlockState state) { }
    private static final class Build {
        final ServerWorld world;
        final ServerCommandSource source;
        final String name;
        final List<Placement> blocks;
        int next;
        Build(ServerWorld world, ServerCommandSource source, String name, List<Placement> blocks) {
            this.world = world; this.source = source; this.name = name; this.blocks = blocks;
        }
    }

    static boolean isActive() { return active != null; }

    static int start(ServerCommandSource source, boolean capital) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        if (active != null || CapitalBuilder.isActive()) {
            source.sendError(Text.literal("Another Null Arena structure is already being built."));
            return 0;
        }
        ServerWorld world = source.getWorld();
        ServerPlayerEntity player = source.getPlayer();
        if (capital && !world.getRegistryKey().equals(World.OVERWORLD)) {
            source.sendError(Text.literal("The blue Overworld capital can only be built in the Overworld."));
            return 0;
        }
        BlockPos origin = BlockPos.ofFloored(source.getPosition());
        Direction facing = player == null ? Direction.SOUTH : player.getHorizontalFacing();
        BlockPos center = origin.offset(facing, capital ? 40 : 17);
        int radius = capital ? 24 : 5;
        int height = capital ? 31 : 20;
        // Require a completely empty volume: do not silently overwrite blocks, fluids or builds.
        for (int x = -radius; x <= radius; x++) for (int z = -radius; z <= radius; z++) {
            for (int y = 0; y <= height; y++) {
                BlockPos pos = center.add(x, y, z);
                if (world.isOutOfHeightLimit(pos) || !world.getWorldBorder().contains(pos)
                    || !world.isChunkLoaded(pos) || !world.getBlockState(pos).isAir()) {
                    source.sendError(Text.literal("Build area blocked, unloaded, or out of bounds at " + pos.toShortString() + ". Clear an area at your feet height and try again."));
                    return 0;
                }
            }
        }
        Box area = new Box(center.getX() - radius, center.getY(), center.getZ() - radius,
            center.getX() + radius + 1, center.getY() + height + 1, center.getZ() + radius + 1);
        if (!world.getOtherEntities(null, area).isEmpty()) {
            source.sendError(Text.literal("Move entities out of the build area first."));
            return 0;
        }
        Map<BlockPos, BlockState> plan = capital ? capital(center) : cannon(center);
        List<Placement> placements = new ArrayList<>(plan.size());
        plan.forEach((pos, state) -> placements.add(new Placement(pos, state)));
        String name = capital ? "Blue NULL Capital" : "Anvil Cannon Machine";
        active = new Build(world, source, name, placements);
        source.sendFeedback(() -> Text.literal("Building " + name + " at " + center.toShortString() + " (" + placements.size() + " blocks)."), false);
        return 1;
    }

    static void tick(MinecraftServer server) {
        if (active == null) return;
        Build build = active;
        for (int i = 0; i < BLOCKS_PER_TICK && build.next < build.blocks.size(); i++) {
            Placement p = build.blocks.get(build.next);
            // If a player modifies the area during the build, stop rather than overwrite it.
            if (!build.world.isChunkLoaded(p.pos()) || !build.world.getBlockState(p.pos()).isAir()
                || !build.world.getOtherEntities(null, new Box(p.pos())).isEmpty()
                || !build.world.setBlockState(p.pos(), p.state(), Block.NOTIFY_ALL)) {
                tell(build.source, build.name + " stopped at " + p.pos().toShortString()
                    + "; the area changed or unloaded. Already placed blocks remain.");
                active = null;
                return;
            }
            build.next++;
        }
        if (build.next == build.blocks.size()) {
            tell(build.source, build.name + " construction complete.");
            active = null;
        }
    }

    static void stop() { active = null; }
    private static void tell(ServerCommandSource source, String message) {
        source.sendFeedback(() -> Text.literal(message), false);
    }
    private static void put(Map<BlockPos, BlockState> plan, BlockPos center, int x, int y, int z, Block block) {
        plan.put(center.add(x, y, z), block.getDefaultState());
    }

    private static Map<BlockPos, BlockState> cannon(BlockPos c) {
        Map<BlockPos, BlockState> p = new LinkedHashMap<>();
        // Steel and blue launch platform, with a central pillar and a ring-shaped orbital muzzle.
        for (int x = -5; x <= 5; x++) for (int z = -5; z <= 5; z++) {
            put(p, c, x, 0, z, Math.abs(x) == 5 || Math.abs(z) == 5 ? Blocks.POLISHED_DEEPSLATE : Blocks.IRON_BLOCK);
        }
        for (int y = 1; y <= 16; y++) {
            for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++)
                put(p, c, x, y, z, (y % 4 == 0 ? Blocks.BLUE_CONCRETE : Blocks.DEEPSLATE_TILES));
            for (int a : new int[]{-4, 4}) {
                if (y <= 8) {
                    put(p, c, a, y, a, Blocks.IRON_BLOCK);
                    put(p, c, a, y, -a, Blocks.IRON_BLOCK);
                }
            }
        }
        for (int x = -5; x <= 5; x++) for (int z = -5; z <= 5; z++) {
            double distance = Math.sqrt(x * x + z * z);
            if (distance >= 3.4 && distance <= 5.2) {
                put(p, c, x, 17, z, Blocks.IRON_BLOCK);
                put(p, c, x, 18, z, Blocks.BLUE_CONCRETE);
            }
        }
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++)
            put(p, c, x, 19, z, Blocks.DARK_PRISMARINE);
        return p;
    }

    /** Original, scaled-down interpretation: two roads, houses and a central castle.
     * The reference is the Overworld NULL capital, not the similarly named Capital City.
     */
    private static Map<BlockPos, BlockState> capital(BlockPos c) {
        Map<BlockPos, BlockState> p = new LinkedHashMap<>();
        // Circular foundations and paths: dark outer road, pale inner road, central avenue.
        for (int x = -24; x <= 24; x++) for (int z = -24; z <= 24; z++) {
            double r = Math.sqrt(x*x + z*z);
            if (r > 24.0) continue;
            Block block = r > 21.0 ? Blocks.DEEPSLATE_BRICKS
                : (r >= 13 && r <= 15) ? Blocks.SMOOTH_STONE
                : (Math.abs(x) <= 2 && z < -8) ? Blocks.SMOOTH_STONE
                : Blocks.STONE_BRICKS;
            put(p, c, x, 0, z, block);
        }
        // Low outer parapet and a wide northern entrance, leaving the city open to explore.
        for (int x = -24; x <= 24; x++) for (int z = -24; z <= 24; z++) {
            double r = Math.sqrt(x*x + z*z);
            if (r < 23 || r > 24 || (z < 0 && Math.abs(x) <= 3)) continue;
            put(p, c, x, 1, z, Blocks.DEEPSLATE_BRICK_WALL);
        }
        // Six small houses between the inner and outer roads, each with a walkable doorway.
        for (int hx : new int[]{-17, 17}) for (int hz : new int[]{-11, 0, 11}) {
            for (int y = 1; y <= 5; y++) for (int dx = -3; dx <= 3; dx++) for (int dz = -3; dz <= 3; dz++) {
                if (Math.abs(dx) != 3 && Math.abs(dz) != 3) continue;
                boolean door = dx == (hx < 0 ? 3 : -3) && dz == 0 && y <= 3;
                if (door) continue;
                Block wall = (y == 3 && ((Math.abs(dx) == 3 && Math.abs(dz) == 1)
                    || (Math.abs(dz) == 3 && Math.abs(dx) == 1))) ? Blocks.LIGHT_BLUE_STAINED_GLASS
                    : (Math.abs(dx) == 3 && Math.abs(dz) == 3) ? Blocks.POLISHED_DEEPSLATE
                    : Blocks.STONE_BRICKS;
                put(p, c, hx + dx, y, hz + dz, wall);
            }
            for (int y = 6; y <= 9; y++) {
                int width = 9 - y;
                for (int dx = -width; dx <= width; dx++) for (int dz = -3; dz <= 3; dz++)
                    put(p, c, hx + dx, y, hz + dz, y == 9 ? Blocks.LIGHT_BLUE_CONCRETE : Blocks.BLUE_CONCRETE);
            }
            put(p, c, hx, 5, hz, Blocks.SEA_LANTERN);
        }
        // Main keep: hollow nave, blue buttresses, tall windows and an open north doorway.
        for (int y = 1; y <= 16; y++) for (int a = -8; a <= 8; a++) {
            boolean doorway = Math.abs(a) <= 2 && y <= 5;
            Block wall = (Math.abs(a) == 8 || y % 5 == 0) ? Blocks.POLISHED_DEEPSLATE
                : ((Math.abs(a) == 4 || Math.abs(a) == 5) && y >= 5 && y <= 11)
                    ? Blocks.LIGHT_BLUE_STAINED_GLASS : Blocks.BLUE_CONCRETE;
            if (!doorway) put(p, c, a, y, -8, wall);
            put(p, c, a, y, 8, wall);
            put(p, c, -8, y, a, wall);
            put(p, c, 8, y, a, wall);
        }
        // Blue stepped roofs and a taller central spire for a recognizable silhouette.
        for (int y = 17; y <= 22; y++) {
            int width = 25 - y;
            for (int x = -width; x <= width; x++) for (int z = -width; z <= width; z++)
                put(p, c, x, y, z, (y % 2 == 0) ? Blocks.BLUE_CONCRETE : Blocks.DARK_PRISMARINE);
        }
        for (int y = 23; y <= 28; y++) {
            int width = Math.max(0, (28 - y) / 2);
            for (int x = -width; x <= width; x++) for (int z = -width; z <= width; z++)
                put(p, c, x, y, z, Blocks.LIGHT_BLUE_CONCRETE);
        }
        put(p, c, 0, 29, 0, Blocks.SEA_LANTERN);
        // Four distinct corner towers and crenellations.
        for (int tx : new int[]{-8, 8}) for (int tz : new int[]{-8, 8}) {
            for (int y = 1; y <= 20; y++) for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) {
                if (Math.abs(dx) != 2 && Math.abs(dz) != 2) continue;
                put(p, c, tx + dx, y, tz + dz, y % 5 == 0 ? Blocks.LIGHT_BLUE_CONCRETE : Blocks.DEEPSLATE_BRICKS);
            }
            for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) {
                put(p, c, tx + dx, 21, tz + dz, Blocks.BLUE_CONCRETE);
                if ((Math.abs(dx) == 2 || Math.abs(dz) == 2) && (dx + dz) % 2 == 0)
                    put(p, c, tx + dx, 22, tz + dz, Blocks.LIGHT_BLUE_CONCRETE);
            }
            put(p, c, tx, 23, tz, Blocks.SEA_LANTERN);
        }
        // Mark a central meeting table inside the keep, while keeping the entrance open.
        for (int x = -3; x <= 3; x++) put(p, c, x, 1, 2, Blocks.POLISHED_DEEPSLATE);
        return p;
    }
}
