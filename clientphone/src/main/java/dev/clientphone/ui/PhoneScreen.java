package dev.clientphone.ui;

import dev.clientphone.ClientPhoneMod;
import dev.clientphone.config.PhoneConfig;
import dev.clientphone.config.PhoneModConfigScreen;
import dev.clientphone.identity.IdentityManager;
import dev.clientphone.network.RelayClient;
import dev.clientphone.storage.ChatMessage;
import dev.clientphone.storage.Contact;
import dev.clientphone.storage.Conversation;
import dev.clientphone.voice.VoiceCallController;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.lwjgl.glfw.GLFW;

import java.nio.file.Path;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Full client-side in-game Smartphone Screen for Minecraft 26.2.
 *
 * <p>Rendered 100% via Blaze3D {@link GuiGraphicsExtractor} (compatible with both OpenGL and
 * Vulkan backends), non-pausing ({@link #isPauseScreen()} = {@code false}), and draggable anywhere
 * on screen.
 */
public final class PhoneScreen extends Screen {
    public enum App {
        HOME,
        MESSAGES,
        PHONE,
        CONTACTS,
        CAMERA,
        SETTINGS
    }

    private static final int PHONE_W = 204;
    private static final int PHONE_H = 356;
    private static final int BEZEL = 7;
    private static final int SCREEN_W = PHONE_W - BEZEL * 2;
    private static final int SCREEN_H = PHONE_H - BEZEL * 2;
    private static final DateTimeFormatter REAL_CLOCK_FMT = DateTimeFormatter.ofPattern("HH:mm");

    private static final String[] WALLPAPER_PRESETS = {"aurora", "midnight", "sunset", "emerald", "cyber"};
    private static final String[] RINGTONE_PRESETS = {"classic", "synth", "marimba"};

    private record HitAction(int x, int y, int w, int h, Runnable action) {
    }

    private static App rememberedApp = App.HOME;
    private static String rememberedConvId = null;

    private App activeApp;
    private String activeConvId;

    // Group creation sub-state inside Messages
    private boolean creatingGroup = false;
    private final Set<String> selectedGroupMembers = new HashSet<>();

    // Photo lightbox & share sheet state
    private String enlargedPhotoId = null;
    private CameraCaptureManager.CapturedPhoto photoPendingShare = null;
    private boolean choosingPhotoForChat = false;

    // Phone app sub-state
    private boolean addingPersonModal = false;
    private String selectedVolumePeerCode = null;

    // Contacts sub-state
    private boolean showingBlockedTab = false;
    private String feedbackToastText = "";
    private long feedbackToastUntilMs = 0L;

    // Camera sub-state
    private boolean cameraFrontSelfie = false;

    // Scroll offsets
    private int messagesScroll = 0;
    private int contactsScroll = 0;
    private int settingsScroll = 0;

    // Dragging & slider dragging
    private boolean draggingPhone = false;
    private int dragOffsetX, dragOffsetY;
    private String activeSliderId = null;

    // Computed phone geometry
    private int phoneX, phoneY;
    private int innerX, innerY;

    // Single versatile EditBox repositioned cleanly per active app
    private EditBox inputBox;
    private String lastTypedConvPing = "";
    private long lastTypingSentMs = 0L;

    private final List<HitAction> frameButtons = new ArrayList<>();

    public PhoneScreen() {
        super(Component.literal("Smartphone"));
        ClientPhoneMod mod = ClientPhoneMod.getInstance();
        if (mod != null && mod.getCallController().getState() == VoiceCallController.State.INCOMING_RINGING) {
            this.activeApp = App.PHONE;
        } else {
            this.activeApp = rememberedApp;
        }
        this.activeConvId = rememberedConvId;
    }

    public String getCurrentlyViewedConversationId() {
        if (activeApp == App.MESSAGES && !creatingGroup && enlargedPhotoId == null) {
            return activeConvId;
        }
        return null;
    }

    @Override
    protected void init() {
        ClientPhoneMod mod = ClientPhoneMod.getInstance();
        PhoneConfig cfg = mod.getConfigManager().get();

        if (cfg.phonePanelX < 0 || cfg.phonePanelY < 0) {
            phoneX = Math.max(8, width - PHONE_W - 18);
            phoneY = Math.max(8, (height - PHONE_H) / 2);
        } else {
            phoneX = Math.clamp(cfg.phonePanelX, 4, Math.max(4, width - PHONE_W - 4));
            phoneY = Math.clamp(cfg.phonePanelY, 4, Math.max(4, height - PHONE_H - 4));
        }
        innerX = phoneX + BEZEL;
        innerY = phoneY + BEZEL;

        String prevText = inputBox != null ? inputBox.getValue() : "";
        clearWidgets();
        inputBox = new EditBox(font, innerX + 10, innerY + SCREEN_H - 36, SCREEN_W - 48, 14, Component.literal("Input"));
        inputBox.setMaxLength(320);
        inputBox.setBordered(false);
        inputBox.setTextColor(0xFFF8FAFC);
        inputBox.setValue(prevText);
        inputBox.setResponder(this::onInputChanged);
        addRenderableWidget(inputBox);
        syncInputBoxPlacement();
    }

    private void onInputChanged(String text) {
        if (activeApp == App.MESSAGES && activeConvId != null && !creatingGroup && !text.isBlank()) {
            long now = System.currentTimeMillis();
            if (!text.equals(lastTypedConvPing) && now - lastTypingSentMs > 2_000L) {
                lastTypedConvPing = text;
                lastTypingSentMs = now;
                ClientPhoneMod mod = ClientPhoneMod.getInstance();
                Conversation conv = mod.getChatStorage().getConversation(activeConvId);
                if (conv != null) {
                    mod.getRelayClient().sendTyping(conv);
                }
            }
        }
    }

    private void switchApp(App next) {
        this.activeApp = next;
        rememberedApp = next;
        this.creatingGroup = false;
        this.addingPersonModal = false;
        this.enlargedPhotoId = null;
        this.photoPendingShare = null;
        this.choosingPhotoForChat = false;
        if (inputBox != null) {
            if (next == App.SETTINGS) {
                inputBox.setValue(ClientPhoneMod.getInstance().getConfigManager().get().relayUrl);
            } else {
                inputBox.setValue("");
            }
        }
        syncInputBoxPlacement();
    }

    private void syncInputBoxPlacement() {
        if (inputBox == null) return;
        innerX = phoneX + BEZEL;
        innerY = phoneY + BEZEL;

        boolean visible = false;
        int bx = innerX + 12;
        int by = innerY + SCREEN_H - 34;
        int bw = SCREEN_W - 24;

        if (enlargedPhotoId != null || photoPendingShare != null || choosingPhotoForChat) {
            visible = false;
        } else if (activeApp == App.MESSAGES) {
            if (creatingGroup) {
                visible = true;
                bx = innerX + 12;
                by = innerY + 50;
                bw = SCREEN_W - 24;
            } else if (activeConvId != null) {
                visible = true;
                bx = innerX + 46;
                by = innerY + SCREEN_H - 33;
                bw = SCREEN_W - 76;
            }
        } else if (activeApp == App.CONTACTS && !showingBlockedTab) {
            visible = true;
            bx = innerX + 12;
            by = innerY + 48;
            bw = SCREEN_W - 50;
        } else if (activeApp == App.PHONE) {
            VoiceCallController.State st = ClientPhoneMod.getInstance().getCallController().getState();
            if (st == VoiceCallController.State.IDLE) {
                visible = true;
                bx = innerX + 12;
                by = innerY + 50;
                bw = SCREEN_W - 56;
            } else if (addingPersonModal) {
                visible = true;
                bx = innerX + 16;
                by = innerY + 92;
                bw = SCREEN_W - 68;
            }
        } else if (activeApp == App.SETTINGS) {
            visible = true;
            bx = innerX + 12;
            by = innerY + SCREEN_H - 54;
            bw = SCREEN_W - 58;
        }

        inputBox.visible = visible;
        inputBox.active = visible;
        inputBox.setX(bx);
        inputBox.setY(by);
        inputBox.setWidth(bw);
        if (visible) {
            setFocused(inputBox);
            inputBox.setFocused(true);
        }
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float a) {
        // Keep the live 3D game world crystal-clear without menu blur!
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        ClientPhoneMod mod = ClientPhoneMod.getInstance();
        if (mod == null) return;

        // Clean camera capture: hide the entire smartphone overlay for the capture frames!
        if (mod.getCameraManager().isSuppressingPhoneOverlay()) {
            mod.getCameraManager().onFrameRendered();
            return;
        }

        frameButtons.clear();
        syncInputBoxPlacement();

        // 1. Smartphone Outer Titanium Chassis & Bezel
        BlazeUiDraw.drawSoftShadow(g, phoneX, phoneY, PHONE_W, PHONE_H, 18);
        BlazeUiDraw.drawRoundedBorder(g, phoneX, phoneY, PHONE_W, PHONE_H, 18, 2, 0xFF94A3B8, 0xFF090D16);
        BlazeUiDraw.fillRoundedRect(g, innerX, innerY, SCREEN_W, SCREEN_H, 13, 0xFF0F172A);

        // Side physical volume/power button accents
        g.fill(phoneX - 2, phoneY + 66, phoneX, phoneY + 90, 0xFF64748B);
        g.fill(phoneX - 2, phoneY + 98, phoneX, phoneY + 122, 0xFF64748B);
        g.fill(phoneX + PHONE_W, phoneY + 82, phoneX + PHONE_W + 2, phoneY + 114, 0xFF64748B);

        // 2. Wallpaper (skipped in Camera viewfinder so the live 3D world shines through!)
        if (activeApp != App.CAMERA) {
            drawWallpaper(g, mod);
        } else {
            // Subtle camera frame tint leaving center clean
            g.fill(innerX, innerY, innerX + SCREEN_W, innerY + 42, 0xCC090D16);
            g.fill(innerX, innerY + SCREEN_H - 86, innerX + SCREEN_W, innerY + SCREEN_H, 0xDD090D16);
        }

        // 3. Status Bar & Dynamic Island
        drawStatusBar(g, mod);

        // 4. Active App Body clipped to screen interior
        g.enableScissor(innerX, innerY + 20, innerX + SCREEN_W, innerY + SCREEN_H - 14);
        switch (activeApp) {
            case HOME -> drawHomeApp(g, mx, my, mod);
            case MESSAGES -> drawMessagesApp(g, mx, my, mod);
            case PHONE -> drawPhoneCallApp(g, mx, my, mod);
            case CONTACTS -> drawContactsApp(g, mx, my, mod);
            case CAMERA -> drawCameraApp(g, mx, my, mod);
            case SETTINGS -> drawSettingsApp(g, mx, my, mod);
        }
        if (photoPendingShare != null) {
            drawSharePhotoOverlay(g, mx, my, mod);
        } else if (enlargedPhotoId != null) {
            drawPhotoLightbox(g, mod);
        }
        g.disableScissor();

        // Render EditBox on top of input pill when visible
        if (inputBox != null && inputBox.visible) {
            BlazeUiDraw.drawRoundedBorder(
                    g,
                    inputBox.getX() - 4,
                    inputBox.getY() - 3,
                    inputBox.getWidth() + 8,
                    18,
                    7,
                    1,
                    0xFF38BDF8,
                    0xEE0F172A
            );
            super.extractRenderState(g, mx, my, delta);
        }

        // Feedback mini-pill inside phone
        if (!feedbackToastText.isEmpty() && System.currentTimeMillis() < feedbackToastUntilMs) {
            String msg = BlazeUiDraw.ellipsize(font, feedbackToastText, SCREEN_W - 20);
            int tw = font.width(msg) + 12;
            int tx = innerX + (SCREEN_W - tw) / 2;
            int ty = innerY + SCREEN_H - 56;
            BlazeUiDraw.fillRoundedRect(g, tx, ty, tw, 15, 6, 0xEE1E293B);
            g.text(font, msg, tx + 6, ty + 4, 0xFF38BDF8, false);
        }

        // 5. Bottom Home Bar
        int hbW = 68;
        int hbX = innerX + (SCREEN_W - hbW) / 2;
        int hbY = innerY + SCREEN_H - 8;
        boolean hbHover = BlazeUiDraw.inside(mx, my, hbX - 8, hbY - 4, hbW + 16, 10);
        BlazeUiDraw.fillRoundedRect(g, hbX, hbY, hbW, 4, 2, hbHover ? 0xFFFFFFFF : 0xBBF8FAFC);
        registerButton(hbX - 8, hbY - 5, hbW + 16, 12, () -> {
            if (enlargedPhotoId != null) {
                enlargedPhotoId = null;
            } else if (photoPendingShare != null) {
                photoPendingShare = null;
            } else if (choosingPhotoForChat) {
                choosingPhotoForChat = false;
            } else {
                switchApp(App.HOME);
            }
        });
    }

    private void drawWallpaper(GuiGraphicsExtractor g, ClientPhoneMod mod) {
        PhoneConfig cfg = mod.getConfigManager().get();
        if ("custom".equalsIgnoreCase(cfg.wallpaperPreset) && !cfg.customWallpaperPath.isBlank()) {
            DynamicImageCache.TextureEntry custom = mod.getImageCache().getOrLoadPhoto(
                    "wp_custom",
                    Path.of(cfg.customWallpaperPath)
            );
            if (custom != null) {
                g.blit(RenderPipelines.GUI_TEXTURED, custom.id(), innerX, innerY, 0, 0, SCREEN_W, SCREEN_H, SCREEN_W, SCREEN_H);
                g.fill(innerX, innerY, innerX + SCREEN_W, innerY + SCREEN_H, 0x44000000);
                return;
            }
        }
        String preset = switch (cfg.wallpaperPreset.toLowerCase(Locale.ROOT)) {
            case "midnight", "sunset", "emerald", "cyber" -> cfg.wallpaperPreset.toLowerCase(Locale.ROOT);
            default -> "aurora";
        };
        Identifier tex = ClientPhoneMod.id("textures/gui/wallpaper_" + preset + ".png");
        g.blit(RenderPipelines.GUI_TEXTURED, tex, innerX, innerY, 0, 0, SCREEN_W, SCREEN_H, SCREEN_W, SCREEN_H);
    }

    private void drawStatusBar(GuiGraphicsExtractor g, ClientPhoneMod mod) {
        String clockText = computeClockString();
        g.text(font, clockText, innerX + 8, innerY + 6, 0xFFF8FAFC, true);

        // Dynamic Island pill
        int islandW = 54;
        int islandX = innerX + (SCREEN_W - islandW) / 2;
        BlazeUiDraw.fillRoundedRect(g, islandX, innerY + 4, islandW, 11, 5, 0xFF05070C);

        VoiceCallController calls = mod.getCallController();
        if (calls.getState() != VoiceCallController.State.IDLE && activeApp != App.PHONE) {
            BlazeUiDraw.fillRoundedRect(g, islandX + 4, innerY + 6, 6, 6, 3, 0xFF22C55E);
            g.text(font, "Call", islandX + 14, innerY + 5, 0xFF34D399, false);
            registerButton(islandX, innerY + 3, islandW, 13, () -> switchApp(App.PHONE));
        }

        if (mod.getConfigManager().get().doNotDisturb) {
            g.text(font, "🌙", innerX + SCREEN_W - 44, innerY + 5, 0xFFC084FC, false);
        }

        RelayClient.ConnectionStatus st = mod.getRelayClient().getStatus();
        int bars = st == RelayClient.ConnectionStatus.CONNECTED ? 4
                : (st == RelayClient.ConnectionStatus.DISCONNECTED ? 0 : 2);
        BlazeUiDraw.drawSignalBars(g, innerX + SCREEN_W - 32, innerY + 5, bars, st == RelayClient.ConnectionStatus.DISCONNECTED);
        BlazeUiDraw.drawBattery(g, innerX + SCREEN_W - 18, innerY + 5, 96);
    }

    // ============================================================================================
    // 1. HOME SCREEN APP
    // ============================================================================================

    private void drawHomeApp(GuiGraphicsExtractor g, int mx, int my, ClientPhoneMod mod) {
        // Identity & status glass widget
        int wx = innerX + 10;
        int wy = innerY + 26;
        int ww = SCREEN_W - 20;
        BlazeUiDraw.drawRoundedBorder(g, wx, wy, ww, 52, 10, 1, 0x44FFFFFF, 0x880F172A);

        String ign = mod.getIdentityManager().getCurrentIgn();
        String code = mod.getIdentityManager().getFriendCode();
        UUID selfUuid = Minecraft.getInstance().player != null ? Minecraft.getInstance().player.getUUID() : null;
        BlazeUiDraw.drawAvatar(g, font, wx + 8, wy + 8, 28, ign, selfUuid, false);

        g.text(font, BlazeUiDraw.ellipsize(font, ign, 96), wx + 42, wy + 8, 0xFFF8FAFC, true);
        g.text(font, "Code: " + code, wx + 42, wy + 20, 0xFF38BDF8, false);

        String netSummary = mod.getRelayClient().getStatus() == RelayClient.ConnectionStatus.CONNECTED
                ? "● Relay Online"
                : "○ " + mod.getRelayClient().getStatusDetail();
        g.text(font, BlazeUiDraw.ellipsize(font, netSummary, ww - 16), wx + 8, wy + 39, 0xFFCBD5E1, false);

        // Copy button on Friend Code card
        int copyX = wx + ww - 36;
        int copyY = wy + 8;
        BlazeUiDraw.fillRoundedRect(g, copyX, copyY, 28, 13, 4, 0x5538BDF8);
        g.text(font, "Copy", copyX + 3, copyY + 3, 0xFFF8FAFC, false);
        registerButton(copyX, copyY, 28, 13, () -> {
            Minecraft.getInstance().keyboardHandler.setClipboard(code);
            showFeedback("Copied " + code + "!");
        });

        // Active / Incoming Call quick banner if call is active
        VoiceCallController calls = mod.getCallController();
        int gridStartY = wy + 66;
        if (calls.getState() != VoiceCallController.State.IDLE) {
            BlazeUiDraw.fillRoundedRect(g, wx, wy + 58, ww, 22, 7, 0xDD15803D);
            String callTxt = calls.getState() == VoiceCallController.State.INCOMING_RINGING
                    ? "📞 Incoming: " + calls.getIncomingCallerIgn() + " (Tap)"
                    : "📞 Active Call • Tap to Return";
            g.text(font, BlazeUiDraw.ellipsize(font, callTxt, ww - 12), wx + 6, wy + 65, 0xFFFFFFFF, true);
            registerButton(wx, wy + 58, ww, 22, () -> switchApp(App.PHONE));
            gridStartY += 24;
        }

        // App Grid (3 columns × 2 rows)
        record AppTile(App app, String icon, String title, int color, int badge) {
        }
        int unreadTotal = mod.getChatStorage().getTotalUnreadCount();
        List<AppTile> tiles = List.of(
                new AppTile(App.MESSAGES, "💬", "Messages", 0xFF2563EB, unreadTotal),
                new AppTile(App.PHONE, "📞", "Phone", 0xFF16A34A, calls.getState() == VoiceCallController.State.INCOMING_RINGING ? 1 : 0),
                new AppTile(App.CONTACTS, "👥", "Contacts", 0xFF7C3AED, 0),
                new AppTile(App.CAMERA, "📷", "Camera", 0xFFEA580C, 0),
                new AppTile(App.SETTINGS, "⚙", "Settings", 0xFF475569, 0)
        );

        int iconSize = 38;
        int colGap = (SCREEN_W - 28 - iconSize * 3) / 2;
        for (int i = 0; i < tiles.size(); i++) {
            AppTile tile = tiles.get(i);
            int col = i % 3;
            int row = i / 3;
            int ix = innerX + 14 + col * (iconSize + colGap);
            int iy = gridStartY + row * 62;

            boolean hover = BlazeUiDraw.inside(mx, my, ix, iy, iconSize, iconSize);
            if (hover) {
                BlazeUiDraw.fillRoundedRect(g, ix - 2, iy - 2, iconSize + 4, iconSize + 4, 11, 0x44FFFFFF);
            }
            BlazeUiDraw.fillRoundedRect(g, ix, iy, iconSize, iconSize, 10, tile.color());
            g.centeredText(font, Component.literal(tile.icon()), ix + iconSize / 2, iy + 14, 0xFFFFFFFF);
            g.centeredText(font, Component.literal(tile.title()), ix + iconSize / 2, iy + iconSize + 4, 0xFFF8FAFC);

            if (tile.badge() > 0) {
                BlazeUiDraw.drawUnreadBadge(g, font, ix + iconSize - 2, iy + 3, tile.badge());
            }
            registerButton(ix, iy, iconSize, iconSize + 12, () -> switchApp(tile.app()));
        }

        // Bottom Quick Control Dock (DND + Quick Coords Copy + Reconnect)
        int dockY = innerY + SCREEN_H - 48;
        BlazeUiDraw.drawRoundedBorder(g, wx, dockY, ww, 30, 10, 1, 0x33FFFFFF, 0x880F172A);

        boolean dnd = mod.getConfigManager().get().doNotDisturb;
        int dndCol = dnd ? 0xFF9333EA : 0xFF1E293B;
        BlazeUiDraw.fillRoundedRect(g, wx + 6, dockY + 5, 76, 20, 6, dndCol);
        g.centeredText(font, Component.literal(dnd ? "🌙 DND ON" : "🔔 Alerts ON"), wx + 44, dockY + 11, 0xFFFFFFFF);
        registerButton(wx + 6, dockY + 5, 76, 20, () -> {
            mod.getConfigManager().get().doNotDisturb = !dnd;
            if (mod.getConfigManager().get().doNotDisturb) mod.getSoundManager().stopRinging();
            mod.getConfigManager().save();
        });

        BlazeUiDraw.fillRoundedRect(g, wx + 88, dockY + 5, ww - 94, 20, 6, 0xFF0284C7);
        g.centeredText(font, Component.literal("🔄 Sync"), wx + 88 + (ww - 94) / 2, dockY + 11, 0xFFFFFFFF);
        registerButton(wx + 88, dockY + 5, ww - 94, 20, () -> {
            mod.getRelayClient().connectNow();
            showFeedback("Syncing with relay...");
        });
    }

    // ============================================================================================
    // 2. MESSAGES APP (1-on-1 DMs, Group Chats, Coords, Inline Photos, Typing)
    // ============================================================================================

    private void drawMessagesApp(GuiGraphicsExtractor g, int mx, int my, ClientPhoneMod mod) {
        g.fill(innerX, innerY + 20, innerX + SCREEN_W, innerY + SCREEN_H - 14, 0xEA0B1120);

        if (creatingGroup) {
            drawCreateGroupView(g, mod);
            return;
        }

        if (activeConvId == null) {
            drawConversationListView(g, mx, my, mod);
            return;
        }

        Conversation conv = mod.getChatStorage().getConversation(activeConvId);
        if (conv == null) {
            activeConvId = null;
            rememberedConvId = null;
            syncInputBoxPlacement();
            return;
        }

        mod.getChatStorage().markRead(conv.conversationId);

        // Thread Header
        g.fill(innerX, innerY + 20, innerX + SCREEN_W, innerY + 46, 0xFF111827);
        g.text(font, "‹", innerX + 8, innerY + 28, 0xFF38BDF8, false);
        registerButton(innerX + 2, innerY + 22, 18, 22, () -> {
            activeConvId = null;
            rememberedConvId = null;
            choosingPhotoForChat = false;
            messagesScroll = 0;
            syncInputBoxPlacement();
        });

        UUID peerUuid = conv.group ? null : mod.getContactManager().resolveMcUuid(conv.peerFriendCode);
        BlazeUiDraw.drawAvatar(g, font, innerX + 20, innerY + 24, 18, conv.title, peerUuid, false);

        String headerTitle = BlazeUiDraw.ellipsize(font, conv.title, 96);
        g.text(font, headerTitle, innerX + 42, innerY + 24, 0xFFF8FAFC, true);

        String subLine;
        if (conv.group) {
            subLine = conv.memberCodes.size() + " members";
        } else {
            Contact c = mod.getContactManager().findByCodeOrIgn(conv.peerFriendCode);
            subLine = (c != null && c.online) ? "● Online" : conv.peerFriendCode;
        }
        g.text(font, BlazeUiDraw.ellipsize(font, subLine, 102), innerX + 42, innerY + 35, 0xFF94A3B8, false);

        // Quick Voice Call button in chat header
        BlazeUiDraw.fillRoundedRect(g, innerX + SCREEN_W - 26, innerY + 24, 20, 18, 5, 0xFF16A34A);
        g.text(font, "📞", innerX + SCREEN_W - 21, innerY + 29, 0xFFFFFFFF, false);
        registerButton(innerX + SCREEN_W - 26, innerY + 24, 20, 18, () -> {
            if (conv.group) {
                // Start call with first non-self group member, then merge others
                String self = mod.getIdentityManager().getFriendCode();
                boolean started = false;
                for (String member : conv.memberCodes) {
                    if (member.equalsIgnoreCase(self)) continue;
                    if (!started) {
                        started = mod.getCallController().startOutgoingCall(member);
                    } else {
                        mod.getCallController().addPersonToActiveCall(member);
                    }
                }
            } else {
                mod.getCallController().startOutgoingCall(conv.peerFriendCode);
            }
            switchApp(App.PHONE);
        });

        if (choosingPhotoForChat) {
            drawInlinePhotoPickerForChat(g, mod, conv);
            return;
        }

        // Message Bubbles Area
        int msgTop = innerY + 48;
        int msgBottom = innerY + SCREEN_H - 42;
        g.enableScissor(innerX + 2, msgTop, innerX + SCREEN_W - 2, msgBottom);

        String selfCode = mod.getIdentityManager().getFriendCode();
        List<ChatMessage> msgs = conv.messages;
        int yCursor = msgBottom - 6 + messagesScroll;

        for (int i = msgs.size() - 1; i >= 0; i--) {
            ChatMessage m = msgs.get(i);
            boolean mine = selfCode.equalsIgnoreCase(m.senderCode);

            if (m.kind == ChatMessage.Kind.IMAGE && !m.imageId.isBlank()) {
                int boxW = 118;
                int boxH = 78;
                yCursor -= (boxH + 6);
                int bx = mine ? (innerX + SCREEN_W - boxW - 8) : (innerX + 8);
                if (yCursor + boxH >= msgTop && yCursor <= msgBottom) {
                    BlazeUiDraw.fillRoundedRect(g, bx, yCursor, boxW, boxH, 7, mine ? 0xFF1D4ED8 : 0xFF1E293B);
                    DynamicImageCache.TextureEntry tex = mod.getImageCache().getOrLoadPhoto(
                            m.imageId,
                            mod.getChatStorage().resolveMediaFile(m.imageId)
                    );
                    if (tex != null) {
                        g.blit(RenderPipelines.GUI_TEXTURED, tex.id(), bx + 3, yCursor + 3, 0, 0, boxW - 6, boxH - 18, boxW - 6, boxH - 18);
                    } else {
                        g.centeredText(font, Component.literal("Loading photo..."), bx + boxW / 2, yCursor + 28, 0xFFCBD5E1);
                    }
                    String cap = BlazeUiDraw.ellipsize(font, (mine ? "" : m.senderIgn + ": ") + "🔍 Tap to enlarge", boxW - 8);
                    g.text(font, cap, bx + 4, yCursor + boxH - 12, 0xFFE2E8F0, false);
                    String photoId = m.imageId;
                    registerButton(bx, yCursor, boxW, boxH, () -> enlargedPhotoId = photoId);
                }
                continue;
            }

            String prefix = (!mine && conv.group && m.senderIgn != null && !m.senderIgn.isEmpty())
                    ? (m.senderIgn + ": ")
                    : "";
            List<String> lines = wrapText(prefix + m.text, SCREEN_W - 44);
            int bubbleH = lines.size() * 10 + 8;
            int maxLineW = 36;
            for (String ln : lines) {
                maxLineW = Math.max(maxLineW, font.width(ln));
            }
            int bubbleW = Math.min(SCREEN_W - 26, maxLineW + 12);
            yCursor -= (bubbleH + 4);

            if (yCursor + bubbleH >= msgTop && yCursor <= msgBottom) {
                int bx = mine ? (innerX + SCREEN_W - bubbleW - 8) : (innerX + 8);
                int bg = m.kind == ChatMessage.Kind.COORDS
                        ? 0xFF065F46
                        : (mine ? 0xFF2563EB : 0xFF1E293B);
                BlazeUiDraw.fillRoundedRect(g, bx, yCursor, bubbleW, bubbleH, 7, bg);
                int ty = yCursor + 4;
                for (String ln : lines) {
                    g.text(font, ln, bx + 6, ty, 0xFFF8FAFC, false);
                    ty += 10;
                }
                if (m.kind == ChatMessage.Kind.COORDS) {
                    String clip = m.coordX + " " + m.coordY + " " + m.coordZ;
                    registerButton(bx, yCursor, bubbleW, bubbleH, () -> {
                        Minecraft.getInstance().keyboardHandler.setClipboard(clip);
                        showFeedback("Copied coords: " + clip);
                    });
                }
            }
        }
        g.disableScissor();

        // Typing indicator line
        String typing = mod.getChatStorage().getTypingIndicator(conv.conversationId);
        if (!typing.isEmpty()) {
            g.text(font, BlazeUiDraw.ellipsize(font, typing, SCREEN_W - 16), innerX + 8, msgBottom - 9, 0xFF38BDF8, false);
        }

        // Composer Controls: [📍 Coords] [📷 Photo] [EditBox] [➤ Send]
        int barY = innerY + SCREEN_H - 36;
        BlazeUiDraw.fillRoundedRect(g, innerX + 6, barY, 16, 18, 5, 0xFF059669);
        g.text(font, "📍", innerX + 9, barY + 5, 0xFFFFFFFF, false);
        registerButton(innerX + 6, barY, 16, 18, () -> sendPlayerCoords(mod, conv));

        BlazeUiDraw.fillRoundedRect(g, innerX + 24, barY, 16, 18, 5, 0xFFEA580C);
        g.text(font, "📷", innerX + 27, barY + 5, 0xFFFFFFFF, false);
        registerButton(innerX + 24, barY, 16, 18, () -> {
            choosingPhotoForChat = true;
            syncInputBoxPlacement();
        });

        int sendX = innerX + SCREEN_W - 24;
        BlazeUiDraw.fillRoundedRect(g, sendX, barY, 18, 18, 5, 0xFF2563EB);
        g.text(font, "➤", sendX + 5, barY + 5, 0xFFFFFFFF, false);
        registerButton(sendX, barY, 18, 18, () -> sendCurrentChatInput(mod, conv));
    }

    private void drawConversationListView(GuiGraphicsExtractor g, int mx, int my, ClientPhoneMod mod) {
        g.text(font, "Messages", innerX + 10, innerY + 26, 0xFFF8FAFC, true);

        // "+ Group" button
        int grpBtnX = innerX + SCREEN_W - 56;
        BlazeUiDraw.fillRoundedRect(g, grpBtnX, innerY + 23, 48, 15, 5, 0xFF2563EB);
        g.text(font, "+ Group", grpBtnX + 6, innerY + 27, 0xFFFFFFFF, false);
        registerButton(grpBtnX, innerY + 23, 48, 15, () -> {
            creatingGroup = true;
            selectedGroupMembers.clear();
            inputBox.setValue("Squad Chat");
            syncInputBoxPlacement();
        });

        List<Conversation> convs = mod.getChatStorage().listConversations();
        int y = innerY + 44;
        if (convs.isEmpty()) {
            g.centeredText(font, Component.literal("No chats yet"), innerX + SCREEN_W / 2, innerY + 110, 0xFF94A3B8);
            g.centeredText(font, Component.literal("Add a friend in Contacts"), innerX + SCREEN_W / 2, innerY + 124, 0xFF64748B);
            BlazeUiDraw.fillRoundedRect(g, innerX + 42, innerY + 144, SCREEN_W - 84, 20, 6, 0xFF2563EB);
            g.centeredText(font, Component.literal("Open Contacts"), innerX + SCREEN_W / 2, innerY + 150, 0xFFFFFFFF);
            registerButton(innerX + 42, innerY + 144, SCREEN_W - 84, 20, () -> switchApp(App.CONTACTS));
            return;
        }

        for (Conversation conv : convs) {
            if (y + 38 > innerY + SCREEN_H - 18) break;
            boolean hover = BlazeUiDraw.inside(mx, my, innerX + 8, y, SCREEN_W - 16, 36);
            BlazeUiDraw.fillRoundedRect(g, innerX + 8, y, SCREEN_W - 16, 36, 7, hover ? 0xFF1E293B : 0xFF131C2E);

            UUID u = conv.group ? null : mod.getContactManager().resolveMcUuid(conv.peerFriendCode);
            BlazeUiDraw.drawAvatar(g, font, innerX + 14, y + 6, 24, conv.title, u, false);

            String title = BlazeUiDraw.ellipsize(font, (conv.group ? "👥 " : "") + conv.title, SCREEN_W - 72);
            String preview = BlazeUiDraw.ellipsize(font, conv.previewLine(), SCREEN_W - 64);
            g.text(font, title, innerX + 44, y + 7, 0xFFF8FAFC, false);
            g.text(font, preview, innerX + 44, y + 20, 0xFF94A3B8, false);

            if (conv.unreadCount > 0) {
                BlazeUiDraw.drawUnreadBadge(g, font, innerX + SCREEN_W - 20, y + 12, conv.unreadCount);
            }
            String cid = conv.conversationId;
            registerButton(innerX + 8, y, SCREEN_W - 16, 36, () -> {
                activeConvId = cid;
                rememberedConvId = cid;
                messagesScroll = 0;
                mod.getChatStorage().markRead(cid);
                syncInputBoxPlacement();
            });
            y += 40;
        }
    }

    private void drawCreateGroupView(GuiGraphicsExtractor g, ClientPhoneMod mod) {
        g.text(font, "‹ Back", innerX + 8, innerY + 26, 0xFF38BDF8, false);
        registerButton(innerX + 6, innerY + 24, 38, 14, () -> {
            creatingGroup = false;
            syncInputBoxPlacement();
        });
        g.text(font, "New Group", innerX + 52, innerY + 26, 0xFFF8FAFC, true);
        g.text(font, "Group Name:", innerX + 10, innerY + 39, 0xFF94A3B8, false);

        g.text(font, "Select Contacts:", innerX + 10, innerY + 72, 0xFF94A3B8, false);
        int y = innerY + 84;
        for (Contact c : mod.getContactManager().listContacts()) {
            if (c.friendCode.isBlank()) continue;
            if (y + 24 > innerY + SCREEN_H - 44) break;
            boolean picked = selectedGroupMembers.contains(c.friendCode);
            BlazeUiDraw.fillRoundedRect(g, innerX + 10, y, SCREEN_W - 20, 22, 6, picked ? 0xFF1D4ED8 : 0xFF1E293B);
            g.text(font, (picked ? "☑ " : "☐ ") + BlazeUiDraw.ellipsize(font, c.bestTitle() + " (" + c.friendCode + ")", SCREEN_W - 34), innerX + 16, y + 7, 0xFFF8FAFC, false);
            String fc = c.friendCode;
            registerButton(innerX + 10, y, SCREEN_W - 20, 22, () -> {
                if (!selectedGroupMembers.remove(fc)) {
                    selectedGroupMembers.add(fc);
                }
            });
            y += 25;
        }

        int btnY = innerY + SCREEN_H - 38;
        BlazeUiDraw.fillRoundedRect(g, innerX + 16, btnY, SCREEN_W - 32, 20, 6, 0xFF16A34A);
        g.centeredText(font, Component.literal("Create Group (" + selectedGroupMembers.size() + ")"), innerX + SCREEN_W / 2, btnY + 6, 0xFFFFFFFF);
        registerButton(innerX + 16, btnY, SCREEN_W - 32, 20, () -> {
            if (selectedGroupMembers.isEmpty()) {
                showFeedback("Pick at least 1 contact!");
                return;
            }
            List<String> members = new ArrayList<>(selectedGroupMembers);
            members.add(mod.getIdentityManager().getFriendCode());
            String title = inputBox.getValue().isBlank() ? "Group Chat" : inputBox.getValue().trim();
            String gid = "grp_" + UUID.randomUUID().toString().substring(0, 8);
            Conversation created = mod.getChatStorage().getOrCreateGroup(gid, title, members);
            ChatMessage sys = ChatMessage.text(
                    UUID.randomUUID().toString(),
                    mod.getIdentityManager().getFriendCode(),
                    mod.getIdentityManager().getCurrentIgn(),
                    "👋 Created group \"" + title + "\"",
                    System.currentTimeMillis()
            );
            mod.getChatStorage().appendMessage(created.conversationId, sys, false);
            mod.getRelayClient().sendChatMessage(created, sys, null);
            creatingGroup = false;
            activeConvId = created.conversationId;
            rememberedConvId = activeConvId;
            inputBox.setValue("");
            syncInputBoxPlacement();
        });
    }

    private void drawInlinePhotoPickerForChat(GuiGraphicsExtractor g, ClientPhoneMod mod, Conversation conv) {
        g.text(font, "Send a Selfie / Photo:", innerX + 10, innerY + 54, 0xFFF8FAFC, true);

        // Instant Snap & Send button
        BlazeUiDraw.fillRoundedRect(g, innerX + 10, innerY + 68, SCREEN_W - 20, 20, 6, 0xFFEA580C);
        g.centeredText(font, Component.literal("📸 Snap Clean POV & Send"), innerX + SCREEN_W / 2, innerY + 74, 0xFFFFFFFF);
        registerButton(innerX + 10, innerY + 68, SCREEN_W - 20, 20, () -> {
            choosingPhotoForChat = false;
            syncInputBoxPlacement();
            mod.getCameraManager().triggerCleanPhotoCapture(false, photo -> sendCapturedPhoto(mod, conv, photo));
        });

        BlazeUiDraw.fillRoundedRect(g, innerX + 10, innerY + 92, SCREEN_W - 20, 20, 6, 0xFF7C3AED);
        g.centeredText(font, Component.literal("🤳 Snap Selfie & Send"), innerX + SCREEN_W / 2, innerY + 98, 0xFFFFFFFF);
        registerButton(innerX + 10, innerY + 92, SCREEN_W - 20, 20, () -> {
            choosingPhotoForChat = false;
            syncInputBoxPlacement();
            mod.getCameraManager().triggerCleanPhotoCapture(true, photo -> sendCapturedPhoto(mod, conv, photo));
        });

        g.text(font, "Recent Gallery:", innerX + 10, innerY + 120, 0xFF94A3B8, false);
        List<CameraCaptureManager.CapturedPhoto> photos = mod.getCameraManager().getRecentPhotos();
        int gx = innerX + 10;
        int gy = innerY + 132;
        for (int i = 0; i < Math.min(4, photos.size()); i++) {
            CameraCaptureManager.CapturedPhoto p = photos.get(i);
            int px = gx + (i % 2) * 86;
            int py = gy + (i / 2) * 58;
            BlazeUiDraw.fillRoundedRect(g, px, py, 80, 52, 6, 0xFF1E293B);
            DynamicImageCache.TextureEntry tex = mod.getImageCache().getOrLoadPhoto(p.imageId(), p.pngFile());
            if (tex != null) {
                g.blit(RenderPipelines.GUI_TEXTURED, tex.id(), px + 2, py + 2, 0, 0, 76, 48, 76, 48);
            }
            registerButton(px, py, 80, 52, () -> {
                choosingPhotoForChat = false;
                syncInputBoxPlacement();
                sendCapturedPhoto(mod, conv, p);
            });
        }

        BlazeUiDraw.fillRoundedRect(g, innerX + 40, innerY + SCREEN_H - 40, SCREEN_W - 80, 18, 6, 0xFF334155);
        g.centeredText(font, Component.literal("Cancel"), innerX + SCREEN_W / 2, innerY + SCREEN_H - 35, 0xFFFFFFFF);
        registerButton(innerX + 40, innerY + SCREEN_H - 40, SCREEN_W - 80, 18, () -> {
            choosingPhotoForChat = false;
            syncInputBoxPlacement();
        });
    }

    private void sendCurrentChatInput(ClientPhoneMod mod, Conversation conv) {
        String text = inputBox.getValue().trim();
        if (text.isEmpty()) return;
        inputBox.setValue("");
        ChatMessage msg = ChatMessage.text(
                UUID.randomUUID().toString(),
                mod.getIdentityManager().getFriendCode(),
                mod.getIdentityManager().getCurrentIgn(),
                text,
                System.currentTimeMillis()
        );
        mod.getChatStorage().appendMessage(conv.conversationId, msg, false);
        mod.getRelayClient().sendChatMessage(conv, msg, null);
        messagesScroll = 0;
    }

    private void sendPlayerCoords(ClientPhoneMod mod, Conversation conv) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) {
            showFeedback("Join a world to send coords!");
            return;
        }
        int x = mc.player.getBlockX();
        int y = mc.player.getBlockY();
        int z = mc.player.getBlockZ();
        String dim = mc.level.dimension().identifier().toString();

        ChatMessage msg = ChatMessage.coords(
                UUID.randomUUID().toString(),
                mod.getIdentityManager().getFriendCode(),
                mod.getIdentityManager().getCurrentIgn(),
                x, y, z, dim,
                System.currentTimeMillis()
        );
        mod.getChatStorage().appendMessage(conv.conversationId, msg, false);
        mod.getRelayClient().sendChatMessage(conv, msg, null);
        showFeedback("Sent coordinates!");
    }

    private void sendCapturedPhoto(ClientPhoneMod mod, Conversation conv, CameraCaptureManager.CapturedPhoto photo) {
        if (photo == null) return;
        ChatMessage msg = ChatMessage.image(
                UUID.randomUUID().toString(),
                mod.getIdentityManager().getFriendCode(),
                mod.getIdentityManager().getCurrentIgn(),
                photo.imageId(),
                photo.width(),
                photo.height(),
                "📷 Selfie",
                System.currentTimeMillis()
        );
        mod.getChatStorage().appendMessage(conv.conversationId, msg, false);
        mod.getRelayClient().sendChatMessage(conv, msg, photo.compressedJpeg());
        showFeedback("Photo sent!");
    }

    // ============================================================================================
    // 3. PHONE / FACETIME CALL APP
    // ============================================================================================

    private void drawPhoneCallApp(GuiGraphicsExtractor g, int mx, int my, ClientPhoneMod mod) {
        g.fill(innerX, innerY + 20, innerX + SCREEN_W, innerY + SCREEN_H - 14, 0xEE090E1A);
        VoiceCallController calls = mod.getCallController();

        if (calls.getState() == VoiceCallController.State.IDLE) {
            drawPhoneDialerIdle(g, mx, my, mod);
            return;
        }

        if (calls.getState() == VoiceCallController.State.INCOMING_RINGING) {
            drawIncomingCallScreen(g, mod, calls);
            return;
        }

        // OUTGOING_RINGING or ACTIVE FaceTime / Voice Call
        String modeLabel = calls.getBackendMode() == VoiceCallController.BackendMode.SVC_GROUP
                ? "🟢 SVC Group Voice"
                : "🟣 Opus Relay Voice";
        g.centeredText(font, Component.literal(modeLabel), innerX + SCREEN_W / 2, innerY + 25, 0xFF34D399);

        String subTimer = calls.getState() == VoiceCallController.State.OUTGOING_RINGING
                ? "Ringing..."
                : String.format(Locale.ROOT, "%02d:%02d", calls.getCallDurationSeconds() / 60, calls.getCallDurationSeconds() % 60);
        g.centeredText(font, Component.literal(subTimer), innerX + SCREEN_W / 2, innerY + 36, 0xFFCBD5E1);

        // Participant Video / Avatar Tiles
        List<VoiceCallController.Participant> peers = calls.listParticipants();
        int tileAreaY = innerY + 48;
        int tileCount = Math.max(1, peers.size());

        for (int i = 0; i < Math.min(4, peers.size()); i++) {
            VoiceCallController.Participant p = peers.get(i);
            int tx, ty, tw, th;
            if (tileCount == 1) {
                tx = innerX + 12;
                ty = tileAreaY;
                tw = SCREEN_W - 24;
                th = 148;
            } else {
                tx = innerX + 10 + (i % 2) * ((SCREEN_W - 24) / 2 + 4);
                ty = tileAreaY + (i / 2) * 76;
                tw = (SCREEN_W - 24) / 2;
                th = 72;
            }

            boolean talking = calls.isPeerTalking(p.friendCode);
            int borderCol = talking ? 0xFF22C55E : (p.friendCode.equals(selectedVolumePeerCode) ? 0xFF38BDF8 : 0xFF334155);
            BlazeUiDraw.drawRoundedBorder(g, tx, ty, tw, th, 8, 1, borderCol, 0xFF131C2E);

            DynamicImageCache.TextureEntry liveVideo = p.cameraEnabled
                    ? mod.getImageCache().getLiveVideoTexture(p.friendCode)
                    : null;
            if (liveVideo != null) {
                g.blit(RenderPipelines.GUI_TEXTURED, liveVideo.id(), tx + 2, ty + 2, 0, 0, tw - 4, th - 16, tw - 4, th - 16);
            } else {
                UUID u = mod.getContactManager().resolveMcUuid(p.friendCode);
                int avSz = tileCount == 1 ? 42 : 24;
                BlazeUiDraw.drawAvatar(g, font, tx + (tw - avSz) / 2, ty + (th - 14 - avSz) / 2, avSz, p.ign, u, talking);
            }

            String statusTag = !p.joined ? " (Ringing)" : (p.muted ? " 🔇" : "");
            String label = BlazeUiDraw.ellipsize(font, p.ign + statusTag, tw - 8);
            g.text(font, label, tx + 5, ty + th - 11, 0xFFF8FAFC, true);

            String pCode = p.friendCode;
            registerButton(tx, ty, tw, th, () -> {
                selectedVolumePeerCode = pCode.equals(selectedVolumePeerCode) ? null : pCode;
            });
        }

        // Local Self-View PiP when local camera is ON
        if (calls.isLocalCameraEnabled()) {
            int pipW = 52, pipH = 34;
            int pipX = innerX + SCREEN_W - pipW - 14;
            int pipY = tileAreaY + 4;
            BlazeUiDraw.drawRoundedBorder(g, pipX, pipY, pipW, pipH, 5, 1, 0xFF38BDF8, 0xFF0F172A);
            DynamicImageCache.TextureEntry selfVid = mod.getImageCache().getLiveVideoTexture("LOCAL_SELF");
            if (selfVid != null) {
                g.blit(RenderPipelines.GUI_TEXTURED, selfVid.id(), pipX + 1, pipY + 1, 0, 0, pipW - 2, pipH - 2, pipW - 2, pipH - 2);
            } else {
                g.centeredText(font, Component.literal(calls.isSelfieCameraMode() ? "Selfie" : "POV"), pipX + pipW / 2, pipY + 13, 0xFFE2E8F0);
            }
            registerButton(pipX, pipY, pipW, pipH, () -> {
                calls.flipCameraSelfie();
                showFeedback(calls.isSelfieCameraMode() ? "Selfie Mirror ON" : "Rear POV Mode");
            });
        }

        // Per-Caller Individual Volume Slider (defaults to first peer if none clicked)
        String volTarget = selectedVolumePeerCode != null
                ? selectedVolumePeerCode
                : (!peers.isEmpty() ? peers.get(0).friendCode : null);
        if (volTarget != null) {
            int vy = innerY + 206;
            float curVol = mod.getConfigManager().get().getCallerVolume(volTarget);
            g.text(font, BlazeUiDraw.ellipsize(font, "Vol (" + volTarget + "): " + Math.round(curVol * 100) + "%", SCREEN_W - 24), innerX + 12, vy, 0xFF94A3B8, false);
            BlazeUiDraw.drawSlider(g, innerX + 12, vy + 11, SCREEN_W - 24, curVol / 2.0f);
            registerButton(innerX + 12, vy + 8, SCREEN_W - 24, 14, () -> {
                float next = Math.clamp((float) (mx - (innerX + 12)) / (SCREEN_W - 24) * 2.0f, 0.0f, 2.0f);
                calls.setPeerVolume(volTarget, next);
                activeSliderId = "caller_vol:" + volTarget;
            });
        }

        if (addingPersonModal) {
            drawAddPersonOverlay(g, mod, calls);
            return;
        }

        // Bottom 5-button Call Control Dock: Mute | Deafen | Camera | +Add | HangUp
        int dockY = innerY + SCREEN_H - 64;
        record CallBtn(String icon, String label, int bg, Runnable act) {
        }
        List<CallBtn> btns = List.of(
                new CallBtn(calls.isLocalMuted() ? "🔇" : "🎙", "Mute", calls.isLocalMuted() ? 0xFFEF4444 : 0xFF1E293B, calls::toggleMute),
                new CallBtn(calls.isLocalDeafened() ? "🙉" : "🎧", "Deaf", calls.isLocalDeafened() ? 0xFFEF4444 : 0xFF1E293B, calls::toggleDeafen),
                new CallBtn("📹", "Cam", calls.isLocalCameraEnabled() ? 0xFF2563EB : 0xFF1E293B, calls::toggleCamera),
                new CallBtn("➕", "Add", 0xFF7C3AED, () -> {
                    addingPersonModal = true;
                    inputBox.setValue("");
                    syncInputBoxPlacement();
                }),
                new CallBtn("📕", "End", 0xFFDC2626, calls::hangUp)
        );
        int bw = 31;
        int gap = (SCREEN_W - 16 - bw * 5) / 4;
        for (int i = 0; i < btns.size(); i++) {
            CallBtn b = btns.get(i);
            int bx = innerX + 8 + i * (bw + gap);
            BlazeUiDraw.fillRoundedRect(g, bx, dockY, bw, 28, 8, b.bg());
            g.centeredText(font, Component.literal(b.icon()), bx + bw / 2, dockY + 6, 0xFFFFFFFF);
            g.centeredText(font, Component.literal(b.label()), bx + bw / 2, dockY + 31, 0xFFCBD5E1);
            registerButton(bx, dockY, bw, 38, b.act());
        }
    }

    private void drawPhoneDialerIdle(GuiGraphicsExtractor g, int mx, int my, ClientPhoneMod mod) {
        g.text(font, "Phone & FaceTime", innerX + 10, innerY + 26, 0xFFF8FAFC, true);
        g.text(font, "Enter Friend Code or IGN:", innerX + 10, innerY + 38, 0xFF94A3B8, false);

        int callBtnX = innerX + SCREEN_W - 40;
        BlazeUiDraw.fillRoundedRect(g, callBtnX, innerY + 46, 32, 18, 6, 0xFF16A34A);
        g.centeredText(font, Component.literal("Call"), callBtnX + 16, innerY + 51, 0xFFFFFFFF);
        registerButton(callBtnX, innerY + 46, 32, 18, () -> {
            String target = inputBox.getValue().trim();
            if (!target.isEmpty()) {
                inputBox.setValue("");
                mod.getCallController().startOutgoingCall(target);
                syncInputBoxPlacement();
            }
        });

        g.text(font, "Quick Call Contacts:", innerX + 10, innerY + 74, 0xFF94A3B8, false);
        int y = innerY + 86;
        for (Contact c : mod.getContactManager().listContacts()) {
            if (y + 32 > innerY + SCREEN_H - 20) break;
            boolean hover = BlazeUiDraw.inside(mx, my, innerX + 8, y, SCREEN_W - 16, 30);
            BlazeUiDraw.fillRoundedRect(g, innerX + 8, y, SCREEN_W - 16, 30, 7, hover ? 0xFF1E293B : 0xFF131C2E);
            UUID u = mod.getContactManager().resolveMcUuid(c.friendCode);
            BlazeUiDraw.drawAvatar(g, font, innerX + 14, y + 5, 20, c.bestTitle(), u, false);
            g.text(font, BlazeUiDraw.ellipsize(font, c.bestTitle(), 94), innerX + 40, y + 6, 0xFFF8FAFC, false);
            g.text(font, c.online ? "● Online" : c.friendCode, innerX + 40, y + 17, c.online ? 0xFF34D399 : 0xFF64748B, false);

            BlazeUiDraw.fillRoundedRect(g, innerX + SCREEN_W - 34, y + 6, 20, 18, 5, 0xFF16A34A);
            g.text(font, "📞", innerX + SCREEN_W - 29, y + 11, 0xFFFFFFFF, false);
            String codeOrIgn = !c.friendCode.isBlank() ? c.friendCode : c.ign;
            registerButton(innerX + 8, y, SCREEN_W - 16, 30, () -> {
                mod.getCallController().startOutgoingCall(codeOrIgn);
                syncInputBoxPlacement();
            });
            y += 34;
        }
    }

    private void drawIncomingCallScreen(GuiGraphicsExtractor g, ClientPhoneMod mod, VoiceCallController calls) {
        String callerIgn = calls.getIncomingCallerIgn();
        String callerCode = calls.getIncomingCallerCode();
        UUID u = mod.getContactManager().resolveMcUuid(callerCode);

        g.centeredText(font, Component.literal("Incoming Call"), innerX + SCREEN_W / 2, innerY + 46, 0xFF34D399);
        BlazeUiDraw.drawAvatar(g, font, innerX + (SCREEN_W - 56) / 2, innerY + 74, 56, callerIgn, u, true);
        g.centeredText(font, Component.literal(callerIgn), innerX + SCREEN_W / 2, innerY + 142, 0xFFF8FAFC);
        g.centeredText(font, Component.literal(callerCode), innerX + SCREEN_W / 2, innerY + 156, 0xFF94A3B8);

        String modeHint = mod.getConfigManager().get().preferSvcWhenAvailable
                ? "Voice: Auto SVC / Opus"
                : "Voice: Opus Relay";
        g.centeredText(font, Component.literal(modeHint), innerX + SCREEN_W / 2, innerY + 176, 0xFF64748B);

        int btnY = innerY + SCREEN_H - 78;
        BlazeUiDraw.fillRoundedRect(g, innerX + 18, btnY, 68, 30, 10, 0xFFDC2626);
        g.centeredText(font, Component.literal("Decline"), innerX + 52, btnY + 11, 0xFFFFFFFF);
        registerButton(innerX + 18, btnY, 68, 30, () -> {
            calls.declineIncomingCall();
            syncInputBoxPlacement();
        });

        BlazeUiDraw.fillRoundedRect(g, innerX + SCREEN_W - 86, btnY, 68, 30, 10, 0xFF16A34A);
        g.centeredText(font, Component.literal("Answer"), innerX + SCREEN_W - 52, btnY + 11, 0xFFFFFFFF);
        registerButton(innerX + SCREEN_W - 86, btnY, 68, 30, () -> {
            calls.answerIncomingCall();
            syncInputBoxPlacement();
        });
    }

    private void drawAddPersonOverlay(GuiGraphicsExtractor g, ClientPhoneMod mod, VoiceCallController calls) {
        int ox = innerX + 8;
        int oy = innerY + 64;
        int ow = SCREEN_W - 16;
        int oh = SCREEN_H - 96;
        BlazeUiDraw.drawRoundedBorder(g, ox, oy, ow, oh, 10, 1, 0xFF7C3AED, 0xF50F172A);
        g.text(font, "Merge Into Group Call", ox + 8, oy + 8, 0xFFF8FAFC, true);
        g.text(font, "✕", ox + ow - 14, oy + 8, 0xFF94A3B8, false);
        registerButton(ox + ow - 18, oy + 4, 16, 16, () -> {
            addingPersonModal = false;
            syncInputBoxPlacement();
        });

        BlazeUiDraw.fillRoundedRect(g, innerX + SCREEN_W - 48, innerY + 89, 36, 18, 5, 0xFF16A34A);
        g.centeredText(font, Component.literal("Ring"), innerX + SCREEN_W - 30, innerY + 94, 0xFFFFFFFF);
        registerButton(innerX + SCREEN_W - 48, innerY + 89, 36, 18, () -> {
            String q = inputBox.getValue().trim();
            if (!q.isEmpty()) {
                calls.addPersonToActiveCall(q);
                addingPersonModal = false;
                inputBox.setValue("");
                syncInputBoxPlacement();
                showFeedback("Ringing " + q + "...");
            }
        });

        int y = innerY + 114;
        for (Contact c : mod.getContactManager().listContacts()) {
            if (y + 24 > oy + oh - 8) break;
            BlazeUiDraw.fillRoundedRect(g, ox + 6, y, ow - 12, 22, 6, 0xFF1E293B);
            g.text(font, "➕ " + BlazeUiDraw.ellipsize(font, c.bestTitle() + " (" + c.friendCode + ")", ow - 26), ox + 12, y + 7, 0xFFF8FAFC, false);
            String target = !c.friendCode.isBlank() ? c.friendCode : c.ign;
            registerButton(ox + 6, y, ow - 12, 22, () -> {
                calls.addPersonToActiveCall(target);
                addingPersonModal = false;
                syncInputBoxPlacement();
                showFeedback("Merging " + c.bestTitle() + "...");
            });
            y += 25;
        }
    }

    // ============================================================================================
    // 4. CONTACTS & BLOCK LIST APP
    // ============================================================================================

    private void drawContactsApp(GuiGraphicsExtractor g, int mx, int my, ClientPhoneMod mod) {
        g.fill(innerX, innerY + 20, innerX + SCREEN_W, innerY + SCREEN_H - 14, 0xEC0B1120);
        g.text(font, "Contacts", innerX + 10, innerY + 26, 0xFFF8FAFC, true);

        int tabBtnX = innerX + SCREEN_W - 68;
        int blockedCount = mod.getContactManager().listBlocked().size();
        BlazeUiDraw.fillRoundedRect(g, tabBtnX, innerY + 23, 60, 15, 5, showingBlockedTab ? 0xFFDC2626 : 0xFF334155);
        g.centeredText(font, Component.literal(showingBlockedTab ? "‹ Contacts" : "Blocked (" + blockedCount + ")"), tabBtnX + 30, innerY + 27, 0xFFFFFFFF);
        registerButton(tabBtnX, innerY + 23, 60, 15, () -> {
            showingBlockedTab = !showingBlockedTab;
            syncInputBoxPlacement();
        });

        if (showingBlockedTab) {
            int y = innerY + 46;
            List<String> blocked = mod.getContactManager().listBlocked();
            if (blocked.isEmpty()) {
                g.centeredText(font, Component.literal("No blocked players"), innerX + SCREEN_W / 2, innerY + 120, 0xFF64748B);
            }
            for (String token : blocked) {
                if (y + 24 > innerY + SCREEN_H - 20) break;
                BlazeUiDraw.fillRoundedRect(g, innerX + 10, y, SCREEN_W - 20, 22, 6, 0xFF1E293B);
                g.text(font, BlazeUiDraw.ellipsize(font, token, 100), innerX + 16, y + 7, 0xFFF8FAFC, false);
                BlazeUiDraw.fillRoundedRect(g, innerX + SCREEN_W - 60, y + 3, 46, 16, 4, 0xFF059669);
                g.centeredText(font, Component.literal("Unblock"), innerX + SCREEN_W - 37, y + 7, 0xFFFFFFFF);
                registerButton(innerX + SCREEN_W - 60, y + 3, 46, 16, () -> {
                    mod.getContactManager().unblock(token);
                    mod.getRelayClient().syncBlockList();
                    showFeedback("Unblocked " + token);
                });
                y += 25;
            }
            return;
        }

        // Add by Friend Code or IGN bar
        BlazeUiDraw.fillRoundedRect(g, innerX + SCREEN_W - 34, innerY + 45, 26, 18, 5, 0xFF2563EB);
        g.centeredText(font, Component.literal("Add"), innerX + SCREEN_W - 21, innerY + 50, 0xFFFFFFFF);
        registerButton(innerX + SCREEN_W - 34, innerY + 45, 26, 18, () -> addContactFromQuery(mod, inputBox.getValue()));

        // Server Tab-List Auto-Suggest chips
        List<String> suggestions = mod.getContactManager().getTabListSuggestions(
                inputBox.getValue(),
                mod.getIdentityManager().getCurrentIgn()
        );
        int listTopY = innerY + 68;
        if (!suggestions.isEmpty()) {
            g.text(font, "Server Tab-List:", innerX + 10, listTopY, 0xFF64748B, false);
            int sx = innerX + 10;
            int sy = listTopY + 10;
            for (String sug : suggestions) {
                int chipW = Math.min(82, font.width("+ " + sug) + 10);
                if (sx + chipW > innerX + SCREEN_W - 8) break;
                BlazeUiDraw.fillRoundedRect(g, sx, sy, chipW, 14, 5, 0xFF1E293B);
                g.text(font, BlazeUiDraw.ellipsize(font, "+ " + sug, chipW - 6), sx + 4, sy + 3, 0xFF38BDF8, false);
                registerButton(sx, sy, chipW, 14, () -> addContactFromQuery(mod, sug));
                sx += chipW + 4;
            }
            listTopY += 28;
        }

        // Contact Cards
        List<Contact> contacts = mod.getContactManager().listContacts();
        int y = listTopY + 2 - contactsScroll;
        g.enableScissor(innerX + 4, listTopY, innerX + SCREEN_W - 4, innerY + SCREEN_H - 18);
        for (Contact c : contacts) {
            if (y + 42 >= listTopY && y <= innerY + SCREEN_H - 18) {
                BlazeUiDraw.fillRoundedRect(g, innerX + 8, y, SCREEN_W - 16, 38, 7, 0xFF131C2E);
                UUID u = mod.getContactManager().resolveMcUuid(c.friendCode);
                BlazeUiDraw.drawAvatar(g, font, innerX + 13, y + 7, 24, c.bestTitle(), u, false);

                g.text(font, BlazeUiDraw.ellipsize(font, c.bestTitle(), 76), innerX + 41, y + 6, 0xFFF8FAFC, false);
                String codeAndStatus = (c.online ? "● " : "○ ") + (!c.friendCode.isBlank() ? c.friendCode : c.serverStatus);
                g.text(font, BlazeUiDraw.ellipsize(font, codeAndStatus, 82), innerX + 41, y + 17, c.online ? 0xFF34D399 : 0xFF64748B, false);
                g.text(font, BlazeUiDraw.ellipsize(font, c.serverStatus, 86), innerX + 41, y + 27, 0xFF94A3B8, false);

                // Action buttons: 💬 DM | 📞 Call | 🚫 Block | ✕ Remove
                int ax = innerX + SCREEN_W - 68;
                BlazeUiDraw.fillRoundedRect(g, ax, y + 4, 16, 14, 4, 0xFF2563EB);
                g.text(font, "💬", ax + 3, y + 7, 0xFFFFFFFF, false);
                Contact targetC = c;
                registerButton(ax, y + 4, 16, 14, () -> {
                    String peerKey = !targetC.friendCode.isBlank() ? targetC.friendCode : targetC.ign;
                    Conversation dm = mod.getChatStorage().getOrCreateDm(
                            mod.getIdentityManager().getFriendCode(),
                            peerKey,
                            targetC.bestTitle()
                    );
                    activeConvId = dm.conversationId;
                    rememberedConvId = activeConvId;
                    switchApp(App.MESSAGES);
                });

                BlazeUiDraw.fillRoundedRect(g, ax + 18, y + 4, 16, 14, 4, 0xFF16A34A);
                g.text(font, "📞", ax + 21, y + 7, 0xFFFFFFFF, false);
                registerButton(ax + 18, y + 4, 16, 14, () -> {
                    String peerKey = !targetC.friendCode.isBlank() ? targetC.friendCode : targetC.ign;
                    mod.getCallController().startOutgoingCall(peerKey);
                    switchApp(App.PHONE);
                });

                boolean isBlk = mod.getContactManager().isBlocked(targetC.friendCode, targetC.ign);
                BlazeUiDraw.fillRoundedRect(g, ax + 36, y + 4, 18, 14, 4, isBlk ? 0xFF059669 : 0xFFB91C1C);
                g.text(font, isBlk ? "✓" : "🚫", ax + 41, y + 7, 0xFFFFFFFF, false);
                registerButton(ax + 36, y + 4, 18, 14, () -> {
                    String key = !targetC.friendCode.isBlank() ? targetC.friendCode : targetC.ign;
                    if (isBlk) {
                        mod.getContactManager().unblock(key);
                        showFeedback("Unblocked " + targetC.bestTitle());
                    } else {
                        mod.getContactManager().block(key);
                        showFeedback("Blocked " + targetC.bestTitle());
                    }
                    mod.getRelayClient().syncBlockList();
                });

                BlazeUiDraw.fillRoundedRect(g, ax + 36, y + 21, 18, 13, 4, 0xFF334155);
                g.text(font, "✕", ax + 42, y + 24, 0xFFCBD5E1, false);
                registerButton(ax + 36, y + 21, 18, 13, () -> {
                    mod.getContactManager().remove(targetC.keyId());
                });
            }
            y += 42;
        }
        g.disableScissor();
    }

    private void addContactFromQuery(ClientPhoneMod mod, String rawQuery) {
        String q = rawQuery == null ? "" : rawQuery.trim();
        if (q.isEmpty()) return;
        inputBox.setValue("");
        mod.getContactManager().addOrUpdate(q, IdentityManager.looksLikeFriendCode(q) ? "" : q, "");
        mod.getRelayClient().lookupContactOnRelay(q, (found, note) -> showFeedback(note));
        showFeedback("Saved " + q + "!");
    }

    // ============================================================================================
    // 5. CAMERA / SELFIE APP
    // ============================================================================================

    private void drawCameraApp(GuiGraphicsExtractor g, int mx, int my, ClientPhoneMod mod) {
        g.text(font, "📷 Camera", innerX + 10, innerY + 26, 0xFFF8FAFC, true);

        // Rear POV <-> Front Selfie toggle button
        int flipW = 78;
        int flipX = innerX + SCREEN_W - flipW - 8;
        BlazeUiDraw.fillRoundedRect(g, flipX, innerY + 23, flipW, 15, 6, 0xFF2563EB);
        g.centeredText(font, Component.literal(cameraFrontSelfie ? "🤳 Selfie Cam" : "🏞 Rear POV"), flipX + flipW / 2, innerY + 27, 0xFFFFFFFF);
        registerButton(flipX, innerY + 23, flipW, 15, () -> cameraFrontSelfie = !cameraFrontSelfie);

        // Clean viewfinder corner reticle guides over transparent world cutout
        int vfX = innerX + 12;
        int vfY = innerY + 48;
        int vfW = SCREEN_W - 24;
        int vfH = SCREEN_H - 140;
        g.outline(vfX, vfY, vfW, vfH, 0x66FFFFFF);

        // Recent captured thumbnails strip + Shutter Button
        int bottomY = innerY + SCREEN_H - 82;
        List<CameraCaptureManager.CapturedPhoto> recent = mod.getCameraManager().getRecentPhotos();
        if (!recent.isEmpty()) {
            CameraCaptureManager.CapturedPhoto latest = recent.get(0);
            BlazeUiDraw.drawRoundedBorder(g, innerX + 14, bottomY + 12, 42, 30, 5, 1, 0xFF94A3B8, 0xFF1E293B);
            DynamicImageCache.TextureEntry tex = mod.getImageCache().getOrLoadPhoto(latest.imageId(), latest.pngFile());
            if (tex != null) {
                g.blit(RenderPipelines.GUI_TEXTURED, tex.id(), innerX + 15, bottomY + 13, 0, 0, 40, 28, 40, 28);
            }
            registerButton(innerX + 14, bottomY + 12, 42, 30, () -> enlargedPhotoId = latest.imageId());

            // 1-click "Send Latest to Chat" button
            BlazeUiDraw.fillRoundedRect(g, innerX + SCREEN_W - 58, bottomY + 15, 46, 24, 6, 0xFF2563EB);
            g.centeredText(font, Component.literal("Send ➤"), innerX + SCREEN_W - 35, bottomY + 23, 0xFFFFFFFF);
            registerButton(innerX + SCREEN_W - 58, bottomY + 15, 46, 24, () -> photoPendingShare = latest);
        }

        // Big iOS-style Shutter Button
        int shutSz = 38;
        int shutX = innerX + (SCREEN_W - shutSz) / 2;
        int shutY = bottomY + 8;
        BlazeUiDraw.drawRoundedBorder(g, shutX, shutY, shutSz, shutSz, shutSz / 2, 3, 0xFFFFFFFF, 0xFFE2E8F0);
        registerButton(shutX, shutY, shutSz, shutSz, () -> {
            mod.getCameraManager().triggerCleanPhotoCapture(cameraFrontSelfie, photo -> {
                showFeedback("Saved " + photo.pngFile().getFileName());
            });
        });

        g.centeredText(font, Component.literal("Clean HUD-Free Capture"), innerX + SCREEN_W / 2, bottomY + 52, 0xFF94A3B8);
    }

    // ============================================================================================
    // 6. SETTINGS APP
    // ============================================================================================

    private void drawSettingsApp(GuiGraphicsExtractor g, int mx, int my, ClientPhoneMod mod) {
        g.fill(innerX, innerY + 20, innerX + SCREEN_W, innerY + SCREEN_H - 14, 0xEE0B1120);
        g.text(font, "Settings", innerX + 10, innerY + 26, 0xFFF8FAFC, true);

        // Full screen config launcher shortcut
        BlazeUiDraw.fillRoundedRect(g, innerX + SCREEN_W - 56, innerY + 23, 48, 15, 5, 0xFF334155);
        g.centeredText(font, Component.literal("Expand"), innerX + SCREEN_W - 32, innerY + 27, 0xFFE2E8F0);
        registerButton(innerX + SCREEN_W - 56, innerY + 23, 48, 15, () -> {
            Minecraft.getInstance().gui.setScreen(new PhoneModConfigScreen(this));
        });

        PhoneConfig cfg = mod.getConfigManager().get();
        int x = innerX + 10;
        int w = SCREEN_W - 20;
        int y = innerY + 44 - settingsScroll;

        // Identity Row
        BlazeUiDraw.fillRoundedRect(g, x, y, w, 28, 6, 0xFF131C2E);
        String code = mod.getIdentityManager().getFriendCode();
        g.text(font, "ID: " + code, x + 6, y + 5, 0xFF38BDF8, false);
        g.text(font, "Ed25519 Offline/Premium Ready", x + 6, y + 16, 0xFF64748B, false);
        BlazeUiDraw.fillRoundedRect(g, x + w - 34, y + 6, 28, 15, 4, 0xFF2563EB);
        g.text(font, "Copy", x + w - 31, y + 10, 0xFFFFFFFF, false);
        registerButton(x + w - 34, y + 6, 28, 15, () -> {
            Minecraft.getInstance().keyboardHandler.setClipboard(code);
            showFeedback("Copied " + code);
        });
        y += 32;

        // Do Not Disturb Toggle
        BlazeUiDraw.fillRoundedRect(g, x, y, w, 22, 6, 0xFF131C2E);
        g.text(font, "🌙 Do Not Disturb", x + 6, y + 7, 0xFFF8FAFC, false);
        BlazeUiDraw.drawToggle(g, x + w - 32, y + 4, 26, 14, cfg.doNotDisturb);
        registerButton(x, y, w, 22, () -> {
            cfg.doNotDisturb = !cfg.doNotDisturb;
            if (cfg.doNotDisturb) mod.getSoundManager().stopRinging();
            mod.getConfigManager().save();
        });
        y += 26;

        // Wallpaper Selector (including latest gallery photo!)
        BlazeUiDraw.fillRoundedRect(g, x, y, w, 22, 6, 0xFF131C2E);
        g.text(font, "Wallpaper: " + cfg.wallpaperPreset.toUpperCase(Locale.ROOT), x + 6, y + 7, 0xFFF8FAFC, false);
        registerButton(x, y, w, 22, () -> {
            if ("cyber".equalsIgnoreCase(cfg.wallpaperPreset) && !mod.getCameraManager().getRecentPhotos().isEmpty()) {
                cfg.wallpaperPreset = "custom";
                cfg.customWallpaperPath = mod.getCameraManager().getRecentPhotos().get(0).pngFile().toString();
            } else {
                cfg.wallpaperPreset = cycleArray(WALLPAPER_PRESETS, cfg.wallpaperPreset);
            }
            mod.getConfigManager().save();
        });
        y += 26;

        // Ringtone Selector + Preview
        BlazeUiDraw.fillRoundedRect(g, x, y, w, 22, 6, 0xFF131C2E);
        g.text(font, "Ringtone: " + cfg.ringtonePreset.toUpperCase(Locale.ROOT) + " (Tap)", x + 6, y + 7, 0xFFF8FAFC, false);
        registerButton(x, y, w, 22, () -> {
            cfg.ringtonePreset = cycleArray(RINGTONE_PRESETS, cfg.ringtonePreset);
            mod.getConfigManager().save();
            mod.getSoundManager().playRingtonePreview();
        });
        y += 26;

        // Ringtone Volume Slider
        BlazeUiDraw.fillRoundedRect(g, x, y, w, 26, 6, 0xFF131C2E);
        g.text(font, "Ring Vol: " + Math.round(cfg.ringtoneVolume * 100) + "%", x + 6, y + 4, 0xFFCBD5E1, false);
        BlazeUiDraw.drawSlider(g, x + 6, y + 14, w - 12, cfg.ringtoneVolume);
        int rvy = y;
        registerButton(x + 6, rvy + 12, w - 12, 12, () -> {
            cfg.ringtoneVolume = Math.clamp((float) (mx - (x + 6)) / (w - 12), 0.0f, 1.0f);
            mod.getConfigManager().save();
            activeSliderId = "ring_vol";
        });
        y += 30;

        // Mic Gain Slider
        BlazeUiDraw.fillRoundedRect(g, x, y, w, 26, 6, 0xFF131C2E);
        g.text(font, "Mic Gain: " + Math.round(cfg.micGain * 100) + "%", x + 6, y + 4, 0xFFCBD5E1, false);
        BlazeUiDraw.drawSlider(g, x + 6, y + 14, w - 12, cfg.micGain / 2.0f);
        int mgy = y;
        registerButton(x + 6, mgy + 12, w - 12, 12, () -> {
            cfg.micGain = Math.clamp((float) (mx - (x + 6)) / (w - 12) * 2.0f, 0.0f, 2.0f);
            mod.getConfigManager().save();
            activeSliderId = "mic_gain";
        });
        y += 30;

        // SVC Mode A vs Opus Mode B Toggle
        BlazeUiDraw.fillRoundedRect(g, x, y, w, 22, 6, 0xFF131C2E);
        g.text(font, cfg.preferSvcWhenAvailable ? "Voice: Auto SVC + Opus" : "Voice: Force Opus Relay", x + 6, y + 7, 0xFFF8FAFC, false);
        registerButton(x, y, w, 22, () -> {
            cfg.preferSvcWhenAvailable = !cfg.preferSvcWhenAvailable;
            mod.getConfigManager().save();
        });
        y += 26;

        // SVC Group Privacy Toggle
        BlazeUiDraw.fillRoundedRect(g, x, y, w, 22, 6, 0xFF131C2E);
        g.text(font, "SVC Call: " + (cfg.svcIsolatedGroup ? "Isolated Private" : "Open Proximity"), x + 6, y + 7, 0xFFF8FAFC, false);
        registerButton(x, y, w, 22, () -> {
            cfg.svcIsolatedGroup = !cfg.svcIsolatedGroup;
            mod.getConfigManager().save();
        });

        // Relay URL Bar pinned at bottom
        g.text(font, "Relay WS/WSS URL:", x, innerY + SCREEN_H - 68, 0xFF94A3B8, false);
        int saveBtnX = innerX + SCREEN_W - 42;
        int saveBtnY = innerY + SCREEN_H - 57;
        BlazeUiDraw.fillRoundedRect(g, saveBtnX, saveBtnY, 34, 18, 5, 0xFF16A34A);
        g.centeredText(font, Component.literal("Save"), saveBtnX + 17, saveBtnY + 5, 0xFFFFFFFF);
        registerButton(saveBtnX, saveBtnY, 34, 18, () -> {
            cfg.relayUrl = inputBox.getValue().trim();
            mod.getConfigManager().save();
            mod.getRelayClient().connectNow();
            showFeedback("Connecting to relay...");
        });

        g.text(font, BlazeUiDraw.ellipsize(font, mod.getRelayClient().getStatusDetail(), w), x, innerY + SCREEN_H - 34, 0xFF38BDF8, false);
    }

    // ============================================================================================
    // Lightbox & Share Overlays
    // ============================================================================================

    private void drawPhotoLightbox(GuiGraphicsExtractor g, ClientPhoneMod mod) {
        g.fill(innerX, innerY + 20, innerX + SCREEN_W, innerY + SCREEN_H - 14, 0xF2050811);
        DynamicImageCache.TextureEntry tex = mod.getImageCache().getOrLoadPhoto(
                enlargedPhotoId,
                mod.getChatStorage().resolveMediaFile(enlargedPhotoId)
        );
        if (tex != null) {
            int maxW = SCREEN_W - 12;
            int maxH = SCREEN_H - 90;
            float aspect = (float) tex.width() / Math.max(1, tex.height());
            int dw = maxW;
            int dh = Math.round(dw / aspect);
            if (dh > maxH) {
                dh = maxH;
                dw = Math.round(dh * aspect);
            }
            int dx = innerX + (SCREEN_W - dw) / 2;
            int dy = innerY + 24 + (maxH - dh) / 2;
            BlazeUiDraw.drawRoundedBorder(g, dx - 2, dy - 2, dw + 4, dh + 4, 6, 1, 0xFF38BDF8, 0xFF000000);
            g.blit(RenderPipelines.GUI_TEXTURED, tex.id(), dx, dy, 0, 0, dw, dh, dw, dh);
        }
        BlazeUiDraw.fillRoundedRect(g, innerX + 44, innerY + SCREEN_H - 46, SCREEN_W - 88, 20, 6, 0xFF334155);
        g.centeredText(font, Component.literal("Close Photo"), innerX + SCREEN_W / 2, innerY + SCREEN_H - 40, 0xFFFFFFFF);
        registerButton(innerX, innerY + 20, SCREEN_W, SCREEN_H - 34, () -> enlargedPhotoId = null);
    }

    private void drawSharePhotoOverlay(GuiGraphicsExtractor g, int mx, int my, ClientPhoneMod mod) {
        g.fill(innerX, innerY + 20, innerX + SCREEN_W, innerY + SCREEN_H - 14, 0xF2090D16);
        g.text(font, "Send Photo To:", innerX + 10, innerY + 28, 0xFFF8FAFC, true);
        g.text(font, "✕", innerX + SCREEN_W - 18, innerY + 28, 0xFF94A3B8, false);
        registerButton(innerX + SCREEN_W - 22, innerY + 24, 18, 18, () -> photoPendingShare = null);

        int y = innerY + 46;
        for (Conversation conv : mod.getChatStorage().listConversations()) {
            if (y + 26 > innerY + SCREEN_H - 24) break;
            BlazeUiDraw.fillRoundedRect(g, innerX + 10, y, SCREEN_W - 20, 24, 6, 0xFF1E293B);
            g.text(font, BlazeUiDraw.ellipsize(font, conv.title, SCREEN_W - 34), innerX + 16, y + 8, 0xFFF8FAFC, false);
            Conversation targetConv = conv;
            registerButton(innerX + 10, y, SCREEN_W - 20, 24, () -> {
                CameraCaptureManager.CapturedPhoto snap = photoPendingShare;
                photoPendingShare = null;
                activeConvId = targetConv.conversationId;
                rememberedConvId = activeConvId;
                switchApp(App.MESSAGES);
                sendCapturedPhoto(mod, targetConv, snap);
            });
            y += 28;
        }
        for (Contact c : mod.getContactManager().listContacts()) {
            if (y + 26 > innerY + SCREEN_H - 24) break;
            BlazeUiDraw.fillRoundedRect(g, innerX + 10, y, SCREEN_W - 20, 24, 6, 0xFF131C2E);
            g.text(font, BlazeUiDraw.ellipsize(font, "💬 " + c.bestTitle(), SCREEN_W - 34), innerX + 16, y + 8, 0xFFCBD5E1, false);
            Contact targetC = c;
            registerButton(innerX + 10, y, SCREEN_W - 20, 24, () -> {
                CameraCaptureManager.CapturedPhoto snap = photoPendingShare;
                photoPendingShare = null;
                String peerKey = !targetC.friendCode.isBlank() ? targetC.friendCode : targetC.ign;
                Conversation dm = mod.getChatStorage().getOrCreateDm(
                        mod.getIdentityManager().getFriendCode(),
                        peerKey,
                        targetC.bestTitle()
                );
                activeConvId = dm.conversationId;
                rememberedConvId = activeConvId;
                switchApp(App.MESSAGES);
                sendCapturedPhoto(mod, dm, snap);
            });
            y += 28;
        }
    }

    // ============================================================================================
    // Input Handling (26.2 MouseButtonEvent / KeyEvent)
    // ============================================================================================

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubled) {
        double mx = event.x();
        double my = event.y();

        if (inputBox != null && inputBox.visible
                && BlazeUiDraw.inside(mx, my, inputBox.getX() - 4, inputBox.getY() - 3, inputBox.getWidth() + 8, 18)) {
            setFocused(inputBox);
            inputBox.setFocused(true);
            return super.mouseClicked(event, doubled);
        }

        // Dispatch registered buttons from top-most to bottom-most
        for (int i = frameButtons.size() - 1; i >= 0; i--) {
            HitAction b = frameButtons.get(i);
            if (BlazeUiDraw.inside(mx, my, b.x(), b.y(), b.w(), b.h())) {
                b.action().run();
                return true;
            }
        }

        // Drag phone by top status bar / bezel
        if (BlazeUiDraw.inside(mx, my, phoneX, phoneY, PHONE_W, 26)) {
            draggingPhone = true;
            dragOffsetX = (int) mx - phoneX;
            dragOffsetY = (int) my - phoneY;
            return true;
        }

        return super.mouseClicked(event, doubled);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
        int mx = (int) event.x();
        int my = (int) event.y();

        if (draggingPhone) {
            phoneX = Math.clamp(mx - dragOffsetX, 4, Math.max(4, width - PHONE_W - 4));
            phoneY = Math.clamp(my - dragOffsetY, 4, Math.max(4, height - PHONE_H - 4));
            innerX = phoneX + BEZEL;
            innerY = phoneY + BEZEL;
            syncInputBoxPlacement();
            return true;
        }

        if (activeSliderId != null) {
            ClientPhoneMod mod = ClientPhoneMod.getInstance();
            PhoneConfig cfg = mod.getConfigManager().get();
            int trackX = innerX + 16;
            int trackW = SCREEN_W - 32;
            float norm = Math.clamp((float) (mx - trackX) / Math.max(1, trackW), 0.0f, 1.0f);
            if ("ring_vol".equals(activeSliderId)) {
                cfg.ringtoneVolume = norm;
            } else if ("mic_gain".equals(activeSliderId)) {
                cfg.micGain = norm * 2.0f;
            } else if (activeSliderId.startsWith("caller_vol:")) {
                String code = activeSliderId.substring("caller_vol:".length());
                mod.getCallController().setPeerVolume(code, norm * 2.0f);
            }
            return true;
        }

        return super.mouseDragged(event, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (draggingPhone) {
            draggingPhone = false;
            PhoneConfig cfg = ClientPhoneMod.getInstance().getConfigManager().get();
            cfg.phonePanelX = phoneX;
            cfg.phonePanelY = phoneY;
            ClientPhoneMod.getInstance().getConfigManager().save();
            return true;
        }
        if (activeSliderId != null) {
            activeSliderId = null;
            ClientPhoneMod.getInstance().getConfigManager().save();
            return true;
        }
        return super.mouseReleased(event);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        int step = (int) Math.round(verticalAmount * 18);
        if (activeApp == App.MESSAGES && activeConvId != null) {
            messagesScroll = Math.max(0, messagesScroll + step);
            return true;
        }
        if (activeApp == App.CONTACTS) {
            contactsScroll = Math.max(0, contactsScroll - step);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (event.isEscape()) {
            if (enlargedPhotoId != null) {
                enlargedPhotoId = null;
                return true;
            }
            if (photoPendingShare != null) {
                photoPendingShare = null;
                return true;
            }
            if (addingPersonModal) {
                addingPersonModal = false;
                syncInputBoxPlacement();
                return true;
            }
            onClose();
            return true;
        }

        if (event.key() == GLFW.GLFW_KEY_ENTER || event.key() == GLFW.GLFW_KEY_KP_ENTER) {
            ClientPhoneMod mod = ClientPhoneMod.getInstance();
            if (activeApp == App.MESSAGES && activeConvId != null && !creatingGroup) {
                Conversation conv = mod.getChatStorage().getConversation(activeConvId);
                if (conv != null) {
                    sendCurrentChatInput(mod, conv);
                    return true;
                }
            } else if (activeApp == App.CONTACTS && !showingBlockedTab) {
                addContactFromQuery(mod, inputBox.getValue());
                return true;
            }
        }

        // Allow P key to close phone when not typing in an active EditBox
        if ((inputBox == null || !inputBox.visible) && ClientPhoneMod.getInstance().isOpenPhoneKey(event)) {
            onClose();
            return true;
        }

        return super.keyPressed(event);
    }

    @Override
    public void onClose() {
        Minecraft.getInstance().gui.setScreen(null);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    // ============================================================================================
    // Helpers
    // ============================================================================================

    private void registerButton(int x, int y, int w, int h, Runnable action) {
        frameButtons.add(new HitAction(x, y, w, h, action));
    }

    private void showFeedback(String text) {
        this.feedbackToastText = text == null ? "" : text;
        this.feedbackToastUntilMs = System.currentTimeMillis() + 2_600L;
    }

    private String computeClockString() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level != null) {
            long ticks = mc.level.getDayTime() % 24_000L;
            if (ticks < 0) ticks += 24_000L;
            int hours = (int) ((ticks / 1000L + 6) % 24);
            int minutes = (int) ((ticks % 1000L) * 60 / 1000L);
            return String.format(Locale.ROOT, "%02d:%02d", hours, minutes);
        }
        return LocalTime.now().format(REAL_CLOCK_FMT);
    }

    private List<String> wrapText(String text, int maxWidth) {
        List<String> out = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            out.add("");
            return out;
        }
        String[] words = text.split(" ");
        StringBuilder cur = new StringBuilder();
        for (String w : words) {
            String candidate = cur.isEmpty() ? w : (cur + " " + w);
            if (font.width(candidate) <= maxWidth) {
                cur.setLength(0);
                cur.append(candidate);
            } else {
                if (!cur.isEmpty()) {
                    out.add(cur.toString());
                    cur.setLength(0);
                }
                while (font.width(w) > maxWidth && w.length() > 1) {
                    int cut = 1;
                    while (cut < w.length() && font.width(w.substring(0, cut + 1)) <= maxWidth) {
                        cut++;
                    }
                    out.add(w.substring(0, cut));
                    w = w.substring(cut);
                }
                cur.append(w);
            }
        }
        if (!cur.isEmpty()) {
            out.add(cur.toString());
        }
        return out;
    }

    private static String cycleArray(String[] items, String current) {
        for (int i = 0; i < items.length; i++) {
            if (items[i].equalsIgnoreCase(current)) {
                return items[(i + 1) % items.length];
            }
        }
        return items[0];
    }
}
