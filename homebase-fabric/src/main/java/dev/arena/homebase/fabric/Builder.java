package dev.arena.homebase.fabric;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.arena.homebase.common.MapPack;
import dev.arena.homebase.common.Schem;
import dev.arena.homebase.common.Structures;
import dev.arena.homebase.edit.Litematic;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/** Pastes schematics a slice per tick, and reads map packs from config/homebase/maps. */
final class Builder {
    static final List<String> BUILT_IN = List.of("war_arena", "null_fort", "clown_circus", "null_capital", "blue_null_capital");
    private static final long PASTE_NANOS = 8_000_000L;

    private static final class Job {
        final ServerLevel level;
        final BlockPos origin;
        final Litematic build;
        final BlockState[] palette;
        final Consumer<String> status;
        int next;
        Job(ServerLevel level, BlockPos origin, Litematic build, BlockState[] palette, Consumer<String> status) {
            this.level = level; this.origin = origin; this.build = build; this.palette = palette; this.status = status;
        }
    }

    private final ArrayDeque<Job> jobs = new ArrayDeque<>();

    Path dir() { return FabricLoader.getInstance().getConfigDir().resolve("homebase").resolve("maps"); }

    void init() {
        try { Files.createDirectories(dir()); }
        catch (IOException e) { HomebaseFabric.LOG.warn("Can't create {}", dir(), e); }
    }

    void clear() { jobs.clear(); }

    static Litematic builtIn(String id) throws IOException {
        if (Structures.NAMES.contains(id)) return Structures.build(id);
        try (InputStream in = Builder.class.getResourceAsStream("/schematics/" + id + ".litematic")) {
            if (in == null) throw new FileNotFoundException("Missing built-in schematic " + id);
            return Litematic.read(in);
        }
    }

    void list(Consumer<String> status) {
        status.accept("Built in: " + String.join(", ", BUILT_IN));
        Path packs = dir();
        CompletableFuture.supplyAsync(() -> {
            try {
                List<MapPack.Found> found = MapPack.scan(packs);
                return found.isEmpty() ? "Put map zips or schematics in config/homebase/maps"
                    : String.join(", ", found.stream().map(f -> f.id() + (f.kind() == MapPack.Kind.WORLD ? " (world)" : "")).toList());
            } catch (IOException e) { return "Map scan failed: " + e.getMessage(); }
        }).thenAccept(status);
    }

    private record Loaded(Litematic build, String message) {}

    /** Reads off the server thread, then queues the paste with its corner at origin. Worlds are unpacked for use as a level. */
    void load(ServerLevel level, BlockPos origin, String id, Consumer<String> status) {
        status.accept("Reading " + id + "...");
        Path packs = dir(), game = FabricLoader.getInstance().getGameDir();
        CompletableFuture.supplyAsync(() -> {
            try {
                if (BUILT_IN.contains(id)) return new Loaded(builtIn(id), null);
                for (MapPack.Found f : MapPack.scan(packs)) {
                    if (!f.id().equalsIgnoreCase(id)) continue;
                    if (f.kind() == MapPack.Kind.WORLD) {
                        MapPack.extractWorld(f, game.resolve("hbmap_" + f.id()));
                        return new Loaded(null, "Unpacked to hbmap_" + f.id() + ". To play it, set level-name=hbmap_" + f.id() + " in server.properties and restart.");
                    }
                    InputStream in = new ByteArrayInputStream(MapPack.schematicBytes(f));
                    return new Loaded(MapPack.fileName(f).toLowerCase(Locale.ROOT).endsWith(".schem") ? Schem.read(id, in) : Litematic.read(in), null);
                }
                return new Loaded(null, "No map called " + id);
            } catch (Exception e) { return new Loaded(null, "Couldn't load " + id + ": " + e.getMessage()); }
        }).thenAccept(result -> level.getServer().execute(() -> {
            if (result.build == null) { status.accept(result.message); return; }
            paste(level, origin, result.build, status);
        }));
    }

    static BlockState state(String text) {
        for (String s : new String[]{text, text.replaceAll("\\[.*", "")}) {
            try { return BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK, s, false).blockState(); }
            catch (CommandSyntaxException ignored) { /* try without properties */ }
        }
        return null;
    }

    void paste(ServerLevel level, BlockPos origin, Litematic build, Consumer<String> status) {
        BlockState[] palette = new BlockState[build.palette.size()];
        for (int i = 0; i < palette.length; i++) palette[i] = state(build.palette.get(i));
        jobs.add(new Job(level, origin, build, palette, status));
        status.accept("Pasting " + build.blocks() + " blocks");
    }

    void tick() {
        Job j = jobs.peek();
        if (j == null) return;
        long start = System.nanoTime();
        Litematic b = j.build;
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        while (j.next < b.blocks() && System.nanoTime() - start < PASTE_NANOS) {
            for (int n = 0; n < 64 && j.next < b.blocks(); n++, j.next++) {
                int packed = b.pos[j.next];
                BlockState state = j.palette[b.pal[j.next]];
                p.set(j.origin.getX() + packed % b.sizeX, j.origin.getY() + packed / (b.sizeX * b.sizeZ), j.origin.getZ() + (packed / b.sizeX) % b.sizeZ);
                if (state != null && !j.level.isOutsideBuildHeight(p)) j.level.setBlock(p, state, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            }
        }
        if (j.next >= b.blocks()) {
            jobs.poll();
            j.status.accept("Finished pasting " + b.name);
        }
    }
}
