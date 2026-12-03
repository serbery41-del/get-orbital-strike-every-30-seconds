package com.nullarena;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.zip.GZIPInputStream;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.registry.Registries;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.state.property.Property;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.world.World;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Bounded, destructive placement of the supplied, converted capital capture. */
final class CapitalBuilder {
    private static final Logger LOGGER = LoggerFactory.getLogger("null_arena");
    private static final int WIDTH = 348, LENGTH = 348, HEIGHT = 226;
    private static final int MAX_VISITS_PER_TICK = 12_000;
    private static Template template;
    private static Build active;

    private record Template(BlockState[] states, byte[] indices) {
        BlockState at(int x, int y, int z) {
            int offset = ((y * LENGTH + z) * WIDTH + x) * 2;
            int id = ((indices[offset] & 255) << 8) | (indices[offset + 1] & 255);
            return states[id];
        }
    }
    private static final class Build {
        final ServerWorld world;
        final ServerCommandSource source;
        final BlockPos origin;
        int chunkX, chunkZ, position;
        int changed;
        Build(ServerWorld world, ServerCommandSource source, BlockPos origin) {
            this.world = world; this.source = source; this.origin = origin;
        }
    }

    private static <T extends Comparable<T>> BlockState apply(BlockState state, Property<T> property, String value) throws IOException {
        T parsed = property.parse(value).orElseThrow(() -> new IOException("Invalid " + property.getName() + "=" + value));
        return state.with(property, parsed);
    }

    private static Template readTemplate() throws IOException {
        try (InputStream resource = CapitalBuilder.class.getResourceAsStream("/null-capital.bin.gz")) {
            if (resource == null) throw new IOException("capital template missing");
            try (DataInputStream in = new DataInputStream(new BufferedInputStream(new GZIPInputStream(resource)))) {
                if (in.readInt() != 0x4e414331 || in.readInt() != WIDTH || in.readInt() != HEIGHT || in.readInt() != LENGTH)
                    throw new IOException("capital template dimensions or format invalid");
                int count = in.readInt();
                if (count < 1 || count > 4096) throw new IOException("invalid palette size");
                BlockState[] states = new BlockState[count];
                for (int i = 0; i < count; i++) {
                    String id = in.readUTF();
                    Block block = Registries.BLOCK.getOptionalValue(Identifier.of(id))
                        .orElseThrow(() -> new IOException("Block is unavailable in Minecraft 1.21.11: " + id));
                    BlockState state = block.getDefaultState();
                    int properties = in.readUnsignedShort();
                    if (properties > 32) throw new IOException("invalid property count for " + id);
                    for (int j = 0; j < properties; j++) {
                        String key = in.readUTF(), value = in.readUTF();
                        Property<?> property = block.getStateManager().getProperty(key);
                        if (property == null) throw new IOException("Unknown property " + id + ":" + key);
                        state = apply(state, property, value);
                    }
                    states[i] = state;
                }
                if (!states[0].isAir()) throw new IOException("palette entry zero must be air");
                int bytes = WIDTH * HEIGHT * LENGTH * 2;
                byte[] indices = in.readNBytes(bytes);
                if (indices.length != bytes || in.read() != -1) throw new IOException("capital template length invalid");
                for (int i = 0; i < indices.length; i += 2) {
                    int id = ((indices[i] & 255) << 8) | (indices[i + 1] & 255);
                    if (id >= states.length) throw new IOException("invalid block palette index");
                }
                return new Template(states, indices);
            }
        }
    }

    static boolean isActive() { return active != null; }
    static int start(ServerCommandSource source) {
        if (active != null || StructureBuilder.isActive()) {
            source.sendError(Text.literal("Another Null Arena build is already running."));
            return 0;
        }
        ServerWorld world = source.getWorld();
        if (!world.getRegistryKey().equals(World.OVERWORLD)) {
            source.sendError(Text.literal("The NULL Capital can only be built in the Overworld."));
            return 0;
        }
        ServerPlayerEntity player = source.getPlayer();
        Direction direction = player == null ? Direction.SOUTH : player.getHorizontalFacing();
        BlockPos center = BlockPos.ofFloored(source.getPosition()).offset(direction, 200);
        // Align to chunks for bounded processing; the executing player remains outside the footprint.
        int x = Math.floorDiv(center.getX() - WIDTH / 2, 16) * 16;
        int z = Math.floorDiv(center.getZ() - LENGTH / 2, 16) * 16;
        BlockPos min = new BlockPos(x, center.getY(), z);
        BlockPos max = min.add(WIDTH - 1, HEIGHT - 1, LENGTH - 1);
        if (world.isOutOfHeightLimit(min) || world.isOutOfHeightLimit(max)
            || !world.getWorldBorder().contains(min) || !world.getWorldBorder().contains(max)) {
            source.sendError(Text.literal("Capital needs a 348x226x348 volume within world height and border."));
            return 0;
        }
        try {
            // Validate every palette entry and index before touching the world.
            if (template == null) template = readTemplate();
        } catch (IOException | RuntimeException error) {
            source.sendError(Text.literal("Capital template could not be loaded: " + error.getMessage()));
            return 0;
        }
        active = new Build(world, source, min);
        source.sendFeedback(() -> Text.literal("DESTRUCTIVE: building Blue NULL Capital from " + min.toShortString()
            + " to " + max.toShortString() + "; ALL blocks in this volume are replaced or cleared. "
            + "Back up your world. /null landmark cancel stops future work but cannot undo changes."), true);
        return 1;
    }

    static int cancel(ServerCommandSource source) {
        if (active == null) {
            source.sendError(Text.literal("No NULL Capital build is running."));
            return 0;
        }
        active = null;
        source.sendFeedback(() -> Text.literal("Capital build cancelled. Changes already made remain."), true);
        return 1;
    }

    static void tick() {
        Build job = active;
        if (job == null) return;
        int visited = 0;
        while (visited < MAX_VISITS_PER_TICK && job.chunkZ * 16 < LENGTH) {
            int xBase = job.chunkX * 16, zBase = job.chunkZ * 16;
            int sx = Math.min(16, WIDTH - xBase), sz = Math.min(16, LENGTH - zBase);
            if (job.position == 0) {
                // Loading one chunk at a time bounds the working set, but may generate terrain.
                job.world.getChunk((job.origin.getX() + xBase) >> 4, (job.origin.getZ() + zBase) >> 4);
            }
            // Abort before modifying a chunk occupied by a player. Other entities are not removed.
            int minX = job.origin.getX() + xBase, minZ = job.origin.getZ() + zBase;
            boolean playerInside = job.world.getPlayers().stream().anyMatch(p ->
                p.getX() >= minX && p.getX() < minX + sx && p.getZ() >= minZ && p.getZ() < minZ + sz
                    && p.getY() >= job.origin.getY() - 2 && p.getY() < job.origin.getY() + HEIGHT);
            if (playerInside) {
                job.source.sendError(Text.literal("Capital build stopped: player entered the active chunk. Changes already made remain."));
                active = null; return;
            }
            int total = sx * sz * HEIGHT;
            while (visited < MAX_VISITS_PER_TICK && job.position < total) {
                int i = job.position++;
                int y = i % HEIGHT, x = xBase + (i / HEIGHT) % sx, z = zBase + i / HEIGHT / sx;
                BlockPos pos = job.origin.add(x, y, z);
                BlockState desired = template.at(x, y, z);
                BlockState existing = job.world.getBlockState(pos);
                if (existing != desired) {
                    if (job.world.setBlockState(pos, desired, Block.NOTIFY_LISTENERS)) job.changed++;
                }
                visited++;
            }
            if (job.position == total) {
                job.position = 0;
                if (++job.chunkX * 16 >= WIDTH) {
                    job.chunkX = 0; job.chunkZ++;
                    LOGGER.info("Capital build: completed chunk row {}/{} ({} blocks changed)",
                        job.chunkZ, (LENGTH + 15) / 16, job.changed);
                }
                break; // Avoid generating many chunks in one server tick.
            }
        }
        if (job.chunkZ * 16 >= LENGTH) {
            job.source.sendFeedback(() -> Text.literal("Blue NULL Capital construction complete; changed " + job.changed + " blocks."), true);
            active = null;
        }
    }
    static void stop() { active = null; template = null; }
}
