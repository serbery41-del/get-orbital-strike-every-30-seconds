package dev.clientphone;

import com.mojang.blaze3d.platform.InputConstants;
import dev.clientphone.config.PhoneConfigManager;
import dev.clientphone.identity.IdentityManager;
import dev.clientphone.network.RelayClient;
import dev.clientphone.storage.ChatStorageManager;
import dev.clientphone.storage.ContactManager;
import dev.clientphone.ui.CameraCaptureManager;
import dev.clientphone.ui.DynamicImageCache;
import dev.clientphone.ui.NotificationManager;
import dev.clientphone.ui.PhoneHudOverlay;
import dev.clientphone.ui.PhoneScreen;
import dev.clientphone.ui.PhoneSoundManager;
import dev.clientphone.voice.VoiceCallController;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.resources.Identifier;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 100% client-side entrypoint for ClientPhone on Minecraft 26.2 (unobfuscated, Java 25).
 */
public final class ClientPhoneMod implements ClientModInitializer {
    public static final String MOD_ID = "clientphone";
    private static final Logger LOGGER = LoggerFactory.getLogger("ClientPhone");

    private static volatile ClientPhoneMod instance;

    private PhoneConfigManager configManager;
    private IdentityManager identityManager;
    private ContactManager contactManager;
    private ChatStorageManager chatStorage;
    private DynamicImageCache imageCache;
    private PhoneSoundManager soundManager;
    private NotificationManager notifications;
    private CameraCaptureManager cameraManager;
    private VoiceCallController callController;
    private RelayClient relayClient;

    private KeyMapping openPhoneKey;
    private KeyMapping answerCallKey;
    private KeyMapping declineCallKey;
    private int tabListSyncCooldown = 0;

    public static ClientPhoneMod getInstance() {
        return instance;
    }

    public static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(MOD_ID, path);
    }

    @Override
    public void onInitializeClient() {
        instance = this;
        Path gameDir = FabricLoader.getInstance().getGameDir();
        Path modConfigDir = FabricLoader.getInstance().getConfigDir().resolve(MOD_ID);

        this.configManager = new PhoneConfigManager(modConfigDir);
        this.configManager.load();

        String initialIgn = resolveCurrentIgn();
        this.identityManager = new IdentityManager(modConfigDir);
        this.identityManager.loadOrCreate(initialIgn);

        this.contactManager = new ContactManager(modConfigDir);
        this.contactManager.load();

        this.chatStorage = new ChatStorageManager(modConfigDir);
        this.chatStorage.loadAll();

        this.imageCache = new DynamicImageCache();
        this.soundManager = new PhoneSoundManager(configManager);
        this.notifications = new NotificationManager(configManager, soundManager);
        this.cameraManager = new CameraCaptureManager(gameDir, configManager, chatStorage, imageCache);
        this.cameraManager.setShutterSoundCallback(soundManager::playCameraShutter);

        this.callController = new VoiceCallController(configManager, identityManager, contactManager);
        this.callController.setSoundCallbacks(
                soundManager::startRinging,
                soundManager::stopRinging,
                soundManager::playCallEnd
        );

        this.relayClient = new RelayClient(configManager, identityManager, contactManager, chatStorage, callController);
        this.callController.bindRelay(relayClient);
        this.relayClient.setUiSink(new RelayClient.UiEventSink() {
            @Override
            public void onToastNotification(String title, String subtitle, String conversationId) {
                notifications.pushToast(title, subtitle, conversationId);
            }

            @Override
            public void onPhotoAttachmentBytes(String imageId, byte[] jpegOrPngBytes) {
                imageCache.preloadPhotoBytesAsync(imageId, jpegOrPngBytes);
            }

            @Override
            public void onCallVideoFrame(String callId, String senderCode, byte[] jpegBytes) {
                imageCache.updateLiveVideoFrameAsync(senderCode, jpegBytes);
            }

            @Override
            public String getOpenConversationId() {
                Minecraft mc = Minecraft.getInstance();
                if (mc != null && mc.gui != null && mc.gui.screen() instanceof PhoneScreen ps) {
                    return ps.getCurrentlyViewedConversationId();
                }
                return null;
            }
        });

        registerKeyMappings();
        registerLifecycleAndHudHooks();
        this.relayClient.start();

        LOGGER.info("ClientPhone initialized for '{}' with Friend Code {}", initialIgn, identityManager.getFriendCode());
    }

    private void registerKeyMappings() {
        KeyMapping.Category category = KeyMapping.Category.register(id("general"));
        openPhoneKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.clientphone.open_phone",
                InputConstants.Type.KEYSYM,
                GLFW.GLFW_KEY_P,
                category
        ));
        answerCallKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.clientphone.answer_call",
                InputConstants.Type.KEYSYM,
                GLFW.GLFW_KEY_LEFT_BRACKET,
                category
        ));
        declineCallKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.clientphone.decline_call",
                InputConstants.Type.KEYSYM,
                GLFW.GLFW_KEY_RIGHT_BRACKET,
                category
        ));
    }

    private void registerLifecycleAndHudHooks() {
        HudElementRegistry.addLast(id("hud_overlay"), PhoneHudOverlay::extract);

        // Allow clicking the Incoming Call Answer/Decline HUD banner when Chat/Inventory cursor is unlocked
        ScreenEvents.BEFORE_INIT.register((client, screen, scaledWidth, scaledHeight) -> {
            if (!(screen instanceof PhoneScreen)) {
                ScreenMouseEvents.allowMouseClick(screen).register((scr, click) -> {
                    if (PhoneHudOverlay.tryClickIncomingBanner(click.x(), click.y())) {
                        return false;
                    }
                    return true;
                });
            }
        });

        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
            String ign = resolveCurrentIgn();
            identityManager.updateCurrentIgn(ign);
            ServerData sd = client.getCurrentServer();
            String label = client.isLocalServer()
                    ? "In-Game (Singleplayer)"
                    : (sd != null ? "In-Game • " + sd.ip : "In-Game");
            relayClient.updateWorldStatus(label);
            refreshTabListSnapshot(client);
        });

        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            contactManager.updateTabListSnapshot(Map.of(), identityManager.getCurrentIgn());
            relayClient.updateWorldStatus("Main Menu");
        });

        ClientTickEvents.END_CLIENT_TICK.register(this::onClientTick);

        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            callController.terminateLocalCall(false);
            relayClient.shutdown();
            cameraManager.shutdown();
            imageCache.shutdown();
            contactManager.saveSyncAndShutdown();
            chatStorage.shutdown();
            configManager.save();
        });
    }

    private void onClientTick(Minecraft client) {
        while (openPhoneKey.consumeClick()) {
            if (client.gui.screen() instanceof PhoneScreen) {
                client.gui.setScreen(null);
            } else if (client.gui.screen() == null) {
                identityManager.updateCurrentIgn(resolveCurrentIgn());
                client.gui.setScreen(new PhoneScreen());
            }
        }

        while (answerCallKey.consumeClick()) {
            if (callController.getState() == VoiceCallController.State.INCOMING_RINGING) {
                callController.answerIncomingCall();
            }
        }

        while (declineCallKey.consumeClick()) {
            if (callController.getState() == VoiceCallController.State.INCOMING_RINGING) {
                callController.declineIncomingCall();
            } else if (callController.getState() != VoiceCallController.State.IDLE) {
                callController.hangUp();
            }
        }

        soundManager.tick();
        callController.tick();
        cameraManager.tickLiveCallVideoStream(callController, relayClient);

        if (++tabListSyncCooldown >= 60) {
            tabListSyncCooldown = 0;
            refreshTabListSnapshot(client);
        }
    }

    private void refreshTabListSnapshot(Minecraft client) {
        ClientPacketListener conn = client.getConnection();
        if (conn == null) return;
        Map<String, UUID> snapshot = new HashMap<>();
        for (PlayerInfo info : conn.getOnlinePlayers()) {
            if (info != null && info.getProfile() != null && info.getProfile().name() != null) {
                snapshot.put(info.getProfile().name(), info.getProfile().id());
            }
        }
        contactManager.updateTabListSnapshot(snapshot, identityManager.getCurrentIgn());
    }

    public boolean isOpenPhoneKey(KeyEvent event) {
        return openPhoneKey != null && openPhoneKey.matches(event);
    }

    private static String resolveCurrentIgn() {
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc != null && mc.getUser() != null && mc.getUser().getName() != null) {
                return mc.getUser().getName();
            }
        } catch (Throwable ignored) {
        }
        return "Player";
    }

    public PhoneConfigManager getConfigManager() {
        return configManager;
    }

    public IdentityManager getIdentityManager() {
        return identityManager;
    }

    public ContactManager getContactManager() {
        return contactManager;
    }

    public ChatStorageManager getChatStorage() {
        return chatStorage;
    }

    public DynamicImageCache getImageCache() {
        return imageCache;
    }

    public PhoneSoundManager getSoundManager() {
        return soundManager;
    }

    public NotificationManager getNotifications() {
        return notifications;
    }

    public CameraCaptureManager getCameraManager() {
        return cameraManager;
    }

    public VoiceCallController getCallController() {
        return callController;
    }

    public RelayClient getRelayClient() {
        return relayClient;
    }
}
