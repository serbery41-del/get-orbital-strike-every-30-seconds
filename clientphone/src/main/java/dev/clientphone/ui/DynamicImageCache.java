package dev.clientphone.ui;

import com.mojang.blaze3d.platform.NativeImage;
import dev.clientphone.ClientPhoneMod;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Decodes PNG/JPEG photos & live low-FPS camera frames off the render thread and uploads/updates
 * Blaze3D {@link DynamicTexture} instances strictly on {@code Minecraft.getInstance().execute(...)}.
 */
public final class DynamicImageCache {
    private static final Logger LOGGER = LoggerFactory.getLogger("ClientPhone/Textures");
    private static final int MAX_CACHED_PHOTOS = 48;

    public record TextureEntry(Identifier id, int width, int height) {
    }

    private static final class LiveStreamSlot {
        final Identifier id;
        DynamicTexture texture;
        int width;
        int height;

        LiveStreamSlot(Identifier id) {
            this.id = id;
        }
    }

    private final Map<String, TextureEntry> photoLru = new LinkedHashMap<>(64, 0.75f, true);
    private final Set<String> inflightLoads = ConcurrentHashMap.newKeySet();
    private final Map<String, LiveStreamSlot> liveVideoSlots = new ConcurrentHashMap<>();

    private final ExecutorService decodePool = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "ClientPhone-ImgDecode");
        t.setDaemon(true);
        return t;
    });

    public synchronized TextureEntry getOrLoadPhoto(String imageId, Path fallbackDiskFile) {
        if (imageId == null || imageId.isBlank()) return null;
        TextureEntry cached = photoLru.get(imageId);
        if (cached != null) {
            return cached;
        }
        if (fallbackDiskFile != null && Files.isRegularFile(fallbackDiskFile) && inflightLoads.add(imageId)) {
            decodePool.execute(() -> {
                try {
                    byte[] bytes = Files.readAllBytes(fallbackDiskFile);
                    decodeAndRegisterPhoto(imageId, bytes);
                } catch (Exception e) {
                    LOGGER.debug("Failed reading cached photo {}", fallbackDiskFile, e);
                } finally {
                    inflightLoads.remove(imageId);
                }
            });
        }
        return null;
    }

    public void preloadPhotoBytesAsync(String imageId, byte[] bytes) {
        if (imageId == null || bytes == null || bytes.length == 0) return;
        if (!inflightLoads.add(imageId)) return;
        decodePool.execute(() -> {
            try {
                decodeAndRegisterPhoto(imageId, bytes);
            } finally {
                inflightLoads.remove(imageId);
            }
        });
    }

    /**
     * Updates a caller's live FaceTime video frame without allocating new texture IDs each frame.
     */
    public void updateLiveVideoFrameAsync(String peerCode, byte[] jpegBytes) {
        if (peerCode == null || jpegBytes == null || jpegBytes.length == 0) return;
        String safeKey = peerCode.replaceAll("[^A-Za-z0-9_-]", "_").toLowerCase();
        String lockKey = "vid_" + safeKey;
        if (!inflightLoads.add(lockKey)) {
            // Drop frame if previous frame decode is still in flight
            return;
        }
        decodePool.execute(() -> {
            try {
                BufferedImage img = ImageIO.read(new ByteArrayInputStream(jpegBytes));
                if (img == null) return;
                int w = img.getWidth();
                int h = img.getHeight();
                int[] argb = img.getRGB(0, 0, w, h, null, 0, w);

                Minecraft mc = Minecraft.getInstance();
                mc.execute(() -> {
                    LiveStreamSlot slot = liveVideoSlots.computeIfAbsent(
                            safeKey,
                            k -> new LiveStreamSlot(ClientPhoneMod.id("live_video/" + k))
                    );
                    if (slot.texture == null || slot.width != w || slot.height != h) {
                        if (slot.texture != null) {
                            mc.getTextureManager().release(slot.id);
                        }
                        NativeImage ni = new NativeImage(w, h, false);
                        copyArgbToNative(argb, w, h, ni);
                        DynamicTexture dt = new DynamicTexture(() -> "clientphone_live_" + safeKey, ni);
                        mc.getTextureManager().register(slot.id, dt);
                        slot.texture = dt;
                        slot.width = w;
                        slot.height = h;
                    } else {
                        NativeImage pixels = slot.texture.getPixels();
                        if (pixels != null) {
                            copyArgbToNative(argb, w, h, pixels);
                            slot.texture.upload();
                        }
                    }
                });
            } catch (Exception ignored) {
            } finally {
                inflightLoads.remove(lockKey);
            }
        });
    }

    public TextureEntry getLiveVideoTexture(String peerCode) {
        if (peerCode == null) return null;
        String safeKey = peerCode.replaceAll("[^A-Za-z0-9_-]", "_").toLowerCase();
        LiveStreamSlot slot = liveVideoSlots.get(safeKey);
        if (slot == null || slot.texture == null || slot.width <= 0 || slot.height <= 0) {
            return null;
        }
        return new TextureEntry(slot.id, slot.width, slot.height);
    }

    private void decodeAndRegisterPhoto(String imageId, byte[] bytes) {
        try {
            BufferedImage img = ImageIO.read(new ByteArrayInputStream(bytes));
            if (img == null) return;
            int w = img.getWidth();
            int h = img.getHeight();
            int[] argb = img.getRGB(0, 0, w, h, null, 0, w);
            String safeSlug = imageId.replaceAll("[^A-Za-z0-9._-]", "_").toLowerCase();
            Identifier texId = ClientPhoneMod.id("photo/" + safeSlug);

            Minecraft mc = Minecraft.getInstance();
            mc.execute(() -> {
                NativeImage ni = new NativeImage(w, h, false);
                copyArgbToNative(argb, w, h, ni);
                DynamicTexture dyn = new DynamicTexture(() -> "clientphone_photo_" + safeSlug, ni);
                mc.getTextureManager().register(texId, dyn);
                synchronized (this) {
                    photoLru.put(imageId, new TextureEntry(texId, w, h));
                    evictOverflow(mc);
                }
            });
        } catch (Exception e) {
            LOGGER.debug("Could not decode photo {}", imageId, e);
        }
    }

    private void evictOverflow(Minecraft mc) {
        Iterator<Map.Entry<String, TextureEntry>> it = photoLru.entrySet().iterator();
        while (photoLru.size() > MAX_CACHED_PHOTOS && it.hasNext()) {
            Map.Entry<String, TextureEntry> oldest = it.next();
            mc.getTextureManager().release(oldest.getValue().id());
            it.remove();
        }
    }

    private static void copyArgbToNative(int[] argb, int w, int h, NativeImage target) {
        int idx = 0;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                target.setPixel(x, y, argb[idx++] | 0xFF000000);
            }
        }
    }

    public synchronized void shutdown() {
        decodePool.shutdownNow();
        Minecraft mc = Minecraft.getInstance();
        if (mc != null) {
            mc.execute(() -> {
                synchronized (this) {
                    for (TextureEntry e : photoLru.values()) {
                        mc.getTextureManager().release(e.id());
                    }
                    photoLru.clear();
                    for (LiveStreamSlot slot : liveVideoSlots.values()) {
                        mc.getTextureManager().release(slot.id);
                    }
                    liveVideoSlots.clear();
                }
            });
        }
    }
}
