package dev.clientphone.ui;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.NativeImage;
import dev.clientphone.config.PhoneConfigManager;
import dev.clientphone.network.RelayClient;
import dev.clientphone.storage.ChatStorageManager;
import dev.clientphone.voice.VoiceCallController;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * Captures clean HUD-free Rear POV and Front Selfie frames via Blaze3D
 * {@link Screenshot#takeScreenshot(RenderTarget, Consumer)} (Vulkan + OpenGL compatible) and
 * streams low-FPS compressed frames during active FaceTime calls.
 */
public final class CameraCaptureManager {
    private static final Logger LOGGER = LoggerFactory.getLogger("ClientPhone/Camera");
    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss");

    public record CapturedPhoto(String imageId, Path pngFile, byte[] compressedJpeg, int width, int height, long createdAtMs) {
    }

    private final Path screenshotsDir;
    private final PhoneConfigManager configManager;
    private final ChatStorageManager chatStorage;
    private final DynamicImageCache imageCache;

    private final List<CapturedPhoto> recentPhotos = new CopyOnWriteArrayList<>();
    private final ExecutorService encodeExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "ClientPhone-CameraEncode");
        t.setDaemon(true);
        return t;
    });

    // Clean-capture state machine so phone UI is hidden on the captured frame
    private volatile int cleanCaptureCountdownFrames = 0;
    private volatile boolean pendingSelfieMode = false;
    private volatile CameraType savedCameraType = null;
    private volatile Consumer<CapturedPhoto> pendingPhotoCallback = null;
    private volatile Runnable shutterSoundCallback = null;

    private volatile long lastStreamFrameMs = 0L;
    private volatile boolean streamReadbackInFlight = false;

    public CameraCaptureManager(
            Path gameDir,
            PhoneConfigManager configManager,
            ChatStorageManager chatStorage,
            DynamicImageCache imageCache
    ) {
        this.screenshotsDir = gameDir.resolve("screenshots").resolve("clientphone");
        this.configManager = configManager;
        this.chatStorage = chatStorage;
        this.imageCache = imageCache;
        scanExistingGalleryAsync();
    }

    public void setShutterSoundCallback(Runnable shutterSoundCallback) {
        this.shutterSoundCallback = shutterSoundCallback;
    }

    public Path getScreenshotsDir() {
        return screenshotsDir;
    }

    public List<CapturedPhoto> getRecentPhotos() {
        return recentPhotos;
    }

    /**
     * Returns {@code true} while a clean photo capture is suppressing the phone UI overlay.
     */
    public boolean isSuppressingPhoneOverlay() {
        return cleanCaptureCountdownFrames > 0;
    }

    /**
     * Triggers a clean Rear (POV) or Front (Selfie 3rd-person) capture without the phone overlay.
     */
    public void triggerCleanPhotoCapture(boolean frontSelfie, Consumer<CapturedPhoto> onComplete) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || cleanCaptureCountdownFrames > 0) {
            return;
        }
        this.pendingSelfieMode = frontSelfie;
        this.pendingPhotoCallback = onComplete;
        if (frontSelfie) {
            this.savedCameraType = mc.options.getCameraType();
            mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT);
        } else {
            this.savedCameraType = null;
        }
        // Wait 2 render frames so camera perspective updates and phone UI is suppressed cleanly
        this.cleanCaptureCountdownFrames = 2;
    }

    /**
     * Called at the end of a rendered frame from HUD/Screen render extraction to schedule GPU readback
     * once the clean frame has been drawn.
     */
    public void onFrameRendered() {
        int c = cleanCaptureCountdownFrames;
        if (c <= 0) return;
        c--;
        cleanCaptureCountdownFrames = c;
        if (c == 0) {
            Minecraft mc = Minecraft.getInstance();
            mc.execute(this::executePhotoReadback);
        }
    }

    private void executePhotoReadback() {
        Minecraft mc = Minecraft.getInstance();
        RenderTarget target = mc.gameRenderer.mainRenderTarget();
        CameraType restoreCam = this.savedCameraType;
        this.savedCameraType = null;
        Consumer<CapturedPhoto> callback = this.pendingPhotoCallback;
        this.pendingPhotoCallback = null;

        if (shutterSoundCallback != null) {
            shutterSoundCallback.run();
        }

        Screenshot.takeScreenshot(target, nativeImage -> {
            if (restoreCam != null) {
                mc.options.setCameraType(restoreCam);
            }
            int srcW = nativeImage.getWidth();
            int srcH = nativeImage.getHeight();
            int[] argb = extractArgbAndClose(nativeImage);

            encodeExecutor.execute(() -> {
                try {
                    Files.createDirectories(screenshotsDir);
                    String stamp = LocalDateTime.now().format(TS_FMT);
                    String imageId = "snap_" + stamp + "_" + UUID.randomUUID().toString().substring(0, 4);
                    Path pngOut = screenshotsDir.resolve(imageId + ".png");

                    BufferedImage fullImg = toBufferedImage(argb, srcW, srcH, pendingSelfieMode);
                    ImageIO.write(fullImg, "PNG", pngOut.toFile());

                    // Create crisp 320w compressed JPEG for instant chat sharing
                    int shareW = 320;
                    int shareH = Math.max(180, Math.round((float) srcH / Math.max(1, srcW) * shareW));
                    BufferedImage scaled = scaleBufferedImage(fullImg, shareW, shareH);
                    byte[] jpeg = encodeJpeg(scaled, 0.74f);

                    chatStorage.saveMediaBytesAsync(imageId, jpeg);
                    imageCache.preloadPhotoBytesAsync(imageId, jpeg);

                    CapturedPhoto photo = new CapturedPhoto(
                            imageId, pngOut, jpeg, shareW, shareH, System.currentTimeMillis()
                    );
                    recentPhotos.add(0, photo);
                    while (recentPhotos.size() > 24) {
                        recentPhotos.remove(recentPhotos.size() - 1);
                    }
                    if (callback != null) {
                        mc.execute(() -> callback.accept(photo));
                    }
                } catch (Exception e) {
                    LOGGER.error("Failed to encode captured photo", e);
                }
            });
        });
    }

    /**
     * Periodically captures and streams downscaled low-FPS frames during an active FaceTime call.
     */
    public void tickLiveCallVideoStream(VoiceCallController callController, RelayClient relayClient) {
        if (callController.getState() != VoiceCallController.State.ACTIVE
                || !callController.isLocalCameraEnabled()
                || streamReadbackInFlight
                || cleanCaptureCountdownFrames > 0) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;

        int fps = Math.clamp(configManager.get().cameraStreamFps, 1, 10);
        long intervalMs = 1000L / fps;
        long now = System.currentTimeMillis();
        if (now - lastStreamFrameMs < intervalMs) {
            return;
        }
        lastStreamFrameMs = now;
        streamReadbackInFlight = true;

        boolean mirror = callController.isSelfieCameraMode();
        String callId = callController.getActiveCallId();
        String selfCode = "LOCAL_SELF";

        Screenshot.takeScreenshot(mc.gameRenderer.mainRenderTarget(), nativeImage -> {
            int srcW = nativeImage.getWidth();
            int srcH = nativeImage.getHeight();
            int[] argb = extractArgbAndClose(nativeImage);

            encodeExecutor.execute(() -> {
                try {
                    BufferedImage full = toBufferedImage(argb, srcW, srcH, mirror);
                    BufferedImage tiny = scaleBufferedImage(full, 128, 72);
                    byte[] jpeg = encodeJpeg(tiny, 0.56f);
                    imageCache.updateLiveVideoFrameAsync(selfCode, jpeg);
                    relayClient.sendCallVideoFrame(callId, jpeg);
                } catch (Exception ignored) {
                } finally {
                    streamReadbackInFlight = false;
                }
            });
        });
    }

    private void scanExistingGalleryAsync() {
        encodeExecutor.execute(() -> {
            try {
                if (!Files.isDirectory(screenshotsDir)) return;
                List<Path> files = new ArrayList<>();
                try (DirectoryStream<Path> ds = Files.newDirectoryStream(screenshotsDir, "*.png")) {
                    for (Path p : ds) files.add(p);
                }
                files.sort(Comparator.comparingLong((Path p) -> p.toFile().lastModified()).reversed());
                int limit = Math.min(12, files.size());
                for (int i = 0; i < limit; i++) {
                    Path p = files.get(i);
                    BufferedImage bi = ImageIO.read(p.toFile());
                    if (bi == null) continue;
                    int shareW = 320;
                    int shareH = Math.max(180, Math.round((float) bi.getHeight() / Math.max(1, bi.getWidth()) * shareW));
                    BufferedImage scaled = scaleBufferedImage(bi, shareW, shareH);
                    byte[] jpeg = encodeJpeg(scaled, 0.72f);
                    String stem = p.getFileName().toString().replaceFirst("\\.png$", "");
                    imageCache.preloadPhotoBytesAsync(stem, jpeg);
                    recentPhotos.add(new CapturedPhoto(stem, p, jpeg, shareW, shareH, p.toFile().lastModified()));
                }
            } catch (Exception e) {
                LOGGER.debug("Gallery scan skipped", e);
            }
        });
    }

    private static int[] extractArgbAndClose(NativeImage image) {
        try (image) {
            int w = image.getWidth();
            int h = image.getHeight();
            int[] out = new int[w * h];
            int idx = 0;
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    out[idx++] = image.getPixel(x, y) | 0xFF000000;
                }
            }
            return out;
        }
    }

    private static BufferedImage toBufferedImage(int[] argb, int w, int h, boolean mirrorHorizontal) {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        if (!mirrorHorizontal) {
            img.setRGB(0, 0, w, h, argb, 0, w);
        } else {
            int[] mirrored = new int[w * h];
            for (int y = 0; y < h; y++) {
                int row = y * w;
                for (int x = 0; x < w; x++) {
                    mirrored[row + (w - 1 - x)] = argb[row + x];
                }
            }
            img.setRGB(0, 0, w, h, mirrored, 0, w);
        }
        return img;
    }

    private static BufferedImage scaleBufferedImage(BufferedImage src, int targetW, int targetH) {
        BufferedImage dst = new BufferedImage(targetW, targetH, BufferedImage.TYPE_INT_RGB);
        Graphics2D g2 = dst.createGraphics();
        g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g2.drawImage(src, 0, 0, targetW, targetH, null);
        g2.dispose();
        return dst;
    }

    public static byte[] encodeJpeg(BufferedImage image, float quality) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(16_384);
        Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("jpeg");
        if (!writers.hasNext()) {
            ImageIO.write(image, "png", baos);
            return baos.toByteArray();
        }
        ImageWriter writer = writers.next();
        try (MemoryCacheImageOutputStream ios = new MemoryCacheImageOutputStream(baos)) {
            writer.setOutput(ios);
            ImageWriteParam param = writer.getDefaultWriteParam();
            if (param.canWriteCompressed()) {
                param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                param.setCompressionQuality(Math.clamp(quality, 0.1f, 0.95f));
            }
            writer.write(null, new IIOImage(image, null, null), param);
        } finally {
            writer.dispose();
        }
        return baos.toByteArray();
    }

    public void shutdown() {
        encodeExecutor.shutdownNow();
    }
}
