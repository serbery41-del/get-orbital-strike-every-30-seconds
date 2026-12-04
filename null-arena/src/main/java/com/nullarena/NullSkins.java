package com.nullarena;

import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Uses VexBot's skin service; all profile mutations are on the server thread. */
final class NullSkins {
    private static final Logger LOG = LoggerFactory.getLogger("null_arena_skins");
    private static final String SKIN = "null_arena_guard_black";
    private static final Set<UUID> applied = new HashSet<>();
    private static Method apply, forget;
    private static CompletableFuture<?> pending;
    private static String[] texture;
    private NullSkins() { }

    static void start(MinecraftServer server) {
        try {
            Class<?> storage = Class.forName("vexbot.nick.SkinStorage");
            Class<?> nick = Class.forName("vexbot.nick.NickManager");
            Method directory = storage.getMethod("dir", MinecraftServer.class);
            Method load = storage.getMethod("getTexture", MinecraftServer.class, String.class);
            apply = nick.getMethod("apply", ServerPlayerEntity.class, String.class, String[].class);
            forget = nick.getMethod("forget", UUID.class);
            Path folder = (Path) directory.invoke(null, server);
            Path file = folder.resolve(SKIN + ".png");
            byte[] image;
            try (InputStream stream = NullSkins.class.getResourceAsStream("/assets/null_arena/null_guard_skin.png")) {
                if (stream == null) throw new IllegalStateException("Bundled skin missing");
                image = stream.readAllBytes();
            }
            if (Files.exists(file) && !Arrays.equals(Files.readAllBytes(file), image)) {
                throw new IllegalStateException("Skin path already contains a different file; not overwriting " + file);
            }
            if (!Files.exists(file)) Files.write(file, image);
            // VexBot may upload this generated, all-black PNG to MineSkin for a signed texture.
            pending = (CompletableFuture<?>) load.invoke(null, server, SKIN);
            LOG.info("Preparing black NULL guard skin through VexBot");
        } catch (Exception error) {
            LOG.warn("NULL black skin unavailable; guards keep their normal VexBot skins", error);
            pending = null; apply = null; forget = null;
        }
    }
    static void tick() {
        if (pending == null || !pending.isDone()) return;
        try {
            Object result = pending.join();
            if (!(result instanceof String[] values) || values.length < 2 || values[0] == null || values[0].isBlank() || values[1] == null || values[1].isBlank())
                throw new IllegalStateException("Invalid VexBot texture response");
            texture = values.clone();
            LOG.info("Black NULL guard skin is ready");
        } catch (Exception error) {
            LOG.warn("Cannot obtain black NULL guard skin; guards keep their normal VexBot skins", error);
        } finally { pending = null; }
    }
    static boolean apply(ServerPlayerEntity bot) {
        if (texture == null || apply == null || applied.contains(bot.getUuid())) return false;
        try {
            // Same name and UUID, just change the skin; VexBot refreshes tracking clients.
            apply.invoke(null, bot, bot.getGameProfile().name(), texture);
            applied.add(bot.getUuid());
            return true;
        } catch (Exception error) {
            LOG.warn("Could not apply NULL skin to {}", bot.getGameProfile().name(), error);
            // Avoid a failing profile update every tick.
            applied.add(bot.getUuid());
            return false;
        }
    }
    static void forget(UUID uuid) {
        if (uuid == null || !applied.remove(uuid) || forget == null) return;
        try { forget.invoke(null, uuid); }
        catch (Exception error) { LOG.warn("Could not clear VexBot skin bookkeeping for {}", uuid, error); }
    }
    static void stop() {
        pending = null; texture = null; applied.clear(); apply = null; forget = null;
    }
}
