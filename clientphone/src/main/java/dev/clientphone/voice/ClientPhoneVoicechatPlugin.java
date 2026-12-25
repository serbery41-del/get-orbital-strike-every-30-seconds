package dev.clientphone.voice;

import de.maxhenkel.voicechat.api.Group;
import de.maxhenkel.voicechat.api.VoicechatApi;
import de.maxhenkel.voicechat.api.VoicechatClientApi;
import de.maxhenkel.voicechat.api.VoicechatPlugin;
import de.maxhenkel.voicechat.api.events.ClientVoicechatConnectionEvent;
import de.maxhenkel.voicechat.api.events.ClientVoicechatInitializationEvent;
import de.maxhenkel.voicechat.api.events.EventRegistration;
import de.maxhenkel.voicechat.api.events.JoinGroupEvent;
import de.maxhenkel.voicechat.api.events.LeaveGroupEvent;
import de.maxhenkel.voicechat.api.events.MicrophoneMuteEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.UUID;
import java.util.function.BiConsumer;

/**
 * Simple Voice Chat plugin entrypoint declared under {@code "voicechat"} in {@code fabric.mod.json}.
 * Tracks whether the connected Minecraft server runs Simple Voice Chat and observes private call
 * group creation/joining events for Mode A voice calls.
 */
public final class ClientPhoneVoicechatPlugin implements VoicechatPlugin {
    private static final Logger LOGGER = LoggerFactory.getLogger("ClientPhone/SVC");

    private static volatile VoicechatClientApi clientApi;
    private static volatile boolean serverVoicechatConnected = false;
    private static volatile BiConsumer<UUID, String> groupJoinListener;

    @Override
    public String getPluginId() {
        return "clientphone";
    }

    @Override
    public void initialize(VoicechatApi api) {
        LOGGER.info("ClientPhone attached to Simple Voice Chat API");
    }

    @Override
    public void registerEvents(EventRegistration registration) {
        registration.registerEvent(ClientVoicechatInitializationEvent.class, event -> {
            clientApi = event.getVoicechat();
        });

        registration.registerEvent(ClientVoicechatConnectionEvent.class, event -> {
            clientApi = event.getVoicechat();
            serverVoicechatConnected = event.isConnected();
            LOGGER.info("Simple Voice Chat server connection state: {}", serverVoicechatConnected);
        });

        registration.registerEvent(JoinGroupEvent.class, event -> {
            Group group = event.getGroup();
            if (group != null) {
                BiConsumer<UUID, String> listener = groupJoinListener;
                if (listener != null) {
                    listener.accept(group.getId(), group.getName());
                }
            }
        });

        registration.registerEvent(LeaveGroupEvent.class, event -> {
            LOGGER.debug("Left Simple Voice Chat group");
        });

        registration.registerEvent(MicrophoneMuteEvent.class, event -> {
            LOGGER.debug("SVC mute state changed: {}", event.isDisabled());
        });
    }

    public static VoicechatClientApi getClientApi() {
        return clientApi;
    }

    public static boolean isServerVoicechatConnected() {
        return serverVoicechatConnected;
    }

    public static void setGroupJoinListener(BiConsumer<UUID, String> listener) {
        groupJoinListener = listener;
    }
}
