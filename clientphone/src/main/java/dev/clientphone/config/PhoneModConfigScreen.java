package dev.clientphone.config;

import dev.clientphone.ClientPhoneMod;
import dev.clientphone.ui.BlazeUiDraw;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.Locale;

/**
 * Blaze3D configuration screen opened via Mod Menu (or from inside the Smartphone Settings app).
 */
public final class PhoneModConfigScreen extends Screen {
    private static final String[] WALLPAPERS = {"aurora", "midnight", "sunset", "emerald", "cyber"};
    private static final String[] RINGTONES = {"classic", "synth", "marimba"};

    private final Screen parent;
    private EditBox relayUrlBox;
    private String statusNote = "";

    public PhoneModConfigScreen(Screen parent) {
        super(Component.literal("ClientPhone Settings"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        ClientPhoneMod mod = ClientPhoneMod.getInstance();
        PhoneConfig cfg = mod.getConfigManager().get();

        int cx = width / 2;
        int left = cx - 155;
        int top = Math.max(24, height / 2 - 106);

        relayUrlBox = new EditBox(font, left, top + 28, 226, 20, Component.literal("Relay WebSocket URL"));
        relayUrlBox.setMaxLength(512);
        relayUrlBox.setValue(cfg.relayUrl);
        addRenderableWidget(relayUrlBox);

        addRenderableWidget(Button.builder(Component.literal("Reconnect"), b -> {
            cfg.relayUrl = relayUrlBox.getValue().trim();
            mod.getConfigManager().save();
            mod.getRelayClient().connectNow();
            statusNote = "Connecting to " + cfg.relayUrl;
        }).bounds(left + 230, top + 28, 80, 20).build());

        addRenderableWidget(Button.builder(dndLabel(cfg), b -> {
            cfg.doNotDisturb = !cfg.doNotDisturb;
            if (cfg.doNotDisturb) mod.getSoundManager().stopRinging();
            mod.getConfigManager().save();
            b.setMessage(dndLabel(cfg));
        }).bounds(left, top + 56, 152, 20).build());

        addRenderableWidget(Button.builder(wallpaperLabel(cfg), b -> {
            cfg.wallpaperPreset = nextInCycle(WALLPAPERS, cfg.wallpaperPreset);
            mod.getConfigManager().save();
            b.setMessage(wallpaperLabel(cfg));
        }).bounds(left + 158, top + 56, 152, 20).build());

        addRenderableWidget(Button.builder(ringtoneLabel(cfg), b -> {
            cfg.ringtonePreset = nextInCycle(RINGTONES, cfg.ringtonePreset);
            mod.getConfigManager().save();
            b.setMessage(ringtoneLabel(cfg));
            mod.getSoundManager().playRingtonePreview();
        }).bounds(left, top + 82, 152, 20).build());

        addRenderableWidget(Button.builder(ringVolLabel(cfg), b -> {
            int pct = Math.round(cfg.ringtoneVolume * 100);
            pct = (pct + 25) > 100 ? 0 : (pct + 25);
            cfg.ringtoneVolume = pct / 100.0f;
            mod.getConfigManager().save();
            b.setMessage(ringVolLabel(cfg));
            mod.getSoundManager().playRingtonePreview();
        }).bounds(left + 158, top + 82, 152, 20).build());

        addRenderableWidget(Button.builder(svcModeLabel(cfg), b -> {
            cfg.preferSvcWhenAvailable = !cfg.preferSvcWhenAvailable;
            mod.getConfigManager().save();
            b.setMessage(svcModeLabel(cfg));
        }).bounds(left, top + 108, 152, 20).build());

        addRenderableWidget(Button.builder(svcPrivacyLabel(cfg), b -> {
            cfg.svcIsolatedGroup = !cfg.svcIsolatedGroup;
            mod.getConfigManager().save();
            b.setMessage(svcPrivacyLabel(cfg));
        }).bounds(left + 158, top + 108, 152, 20).build());

        addRenderableWidget(Button.builder(Component.literal("Copy Friend Code (" + mod.getIdentityManager().getFriendCode() + ")"), b -> {
            Minecraft.getInstance().keyboardHandler.setClipboard(mod.getIdentityManager().getFriendCode());
            statusNote = "Copied Friend Code " + mod.getIdentityManager().getFriendCode() + " to clipboard!";
        }).bounds(left, top + 134, 310, 20).build());

        addRenderableWidget(Button.builder(Component.literal("Save & Done"), b -> {
            cfg.relayUrl = relayUrlBox.getValue().trim();
            mod.getConfigManager().save();
            onClose();
        }).bounds(left + 75, top + 166, 160, 20).build());
    }

    private static Component dndLabel(PhoneConfig cfg) {
        return Component.literal("Do Not Disturb: " + (cfg.doNotDisturb ? "ON" : "OFF"));
    }

    private static Component wallpaperLabel(PhoneConfig cfg) {
        return Component.literal("Wallpaper: " + cfg.wallpaperPreset.toUpperCase(Locale.ROOT));
    }

    private static Component ringtoneLabel(PhoneConfig cfg) {
        return Component.literal("Ringtone: " + cfg.ringtonePreset.toUpperCase(Locale.ROOT));
    }

    private static Component ringVolLabel(PhoneConfig cfg) {
        return Component.literal("Ring Volume: " + Math.round(cfg.ringtoneVolume * 100) + "%");
    }

    private static Component svcModeLabel(PhoneConfig cfg) {
        return Component.literal("Voice: " + (cfg.preferSvcWhenAvailable ? "Auto SVC + Opus" : "Opus Relay Only"));
    }

    private static Component svcPrivacyLabel(PhoneConfig cfg) {
        return Component.literal("SVC Group: " + (cfg.svcIsolatedGroup ? "Isolated" : "Open Proximity"));
    }

    private static String nextInCycle(String[] opts, String current) {
        for (int i = 0; i < opts.length; i++) {
            if (opts[i].equalsIgnoreCase(current)) {
                return opts[(i + 1) % opts.length];
            }
        }
        return opts[0];
    }

    @Override
    public void onClose() {
        Minecraft.getInstance().gui.setScreen(parent);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        int cx = width / 2;
        int panelX = cx - 168;
        int panelY = Math.max(12, height / 2 - 118);
        BlazeUiDraw.drawSoftShadow(g, panelX, panelY, 336, 218, 12);
        BlazeUiDraw.drawRoundedBorder(g, panelX, panelY, 336, 218, 12, 1, 0xFF334155, 0xEB0F172A);

        super.extractRenderState(g, mouseX, mouseY, delta);

        ClientPhoneMod mod = ClientPhoneMod.getInstance();
        g.centeredText(font, Component.literal("📱 ClientPhone Configuration (MC 26.2)"), cx, panelY + 10, 0xFFF8FAFC);
        g.text(font, "Relay Server (WS/WSS):", cx - 155, panelY + 28, 0xFF94A3B8, false);

        String relayState = "Relay Status: " + mod.getRelayClient().getStatusDetail();
        g.centeredText(font, Component.literal(statusNote.isEmpty() ? relayState : statusNote), cx, panelY + 202, 0xFF38BDF8);
    }
}
