package dev.clientphone.ui;

import dev.clientphone.ClientPhoneMod;
import dev.clientphone.voice.VoiceCallController;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;

import java.util.Locale;
import java.util.UUID;

/**
 * Renders HUD elements via Fabric 26.2 {@code HudElementRegistry}:
 * <ul>
 *   <li>Top-of-screen Dynamic Island toast notifications for DMs, group messages, and coords</li>
 *   <li>Persistent Incoming Call ring banner with Answer / Decline controls when phone is closed</li>
 *   <li>Compact Active Call status pill when walking/fighting with the phone closed</li>
 * </ul>
 */
public final class PhoneHudOverlay {
    // Last rendered Answer/Decline banner hitboxes so clicking while ChatScreen is open also works
    private static int answerBtnX, answerBtnY, answerBtnW, answerBtnH;
    private static int declineBtnX, declineBtnY, declineBtnW, declineBtnH;
    private static boolean incomingBannerVisible = false;

    private PhoneHudOverlay() {
    }

    public static void extract(GuiGraphicsExtractor g, DeltaTracker deltaTracker) {
        ClientPhoneMod mod = ClientPhoneMod.getInstance();
        if (mod == null) return;

        CameraCaptureManager cam = mod.getCameraManager();
        if (cam.isSuppressingPhoneOverlay()) {
            cam.onFrameRendered();
            incomingBannerVisible = false;
            return;
        }

        Minecraft mc = Minecraft.getInstance();
        if (mc.gui.screen() instanceof PhoneScreen) {
            incomingBannerVisible = false;
            return;
        }

        Font font = mc.font;
        int screenW = g.guiWidth();
        VoiceCallController calls = mod.getCallController();

        // 1. Persistent Incoming Call Banner (highest priority at top center)
        if (calls.getState() == VoiceCallController.State.INCOMING_RINGING) {
            drawIncomingCallBanner(g, font, screenW, mod, calls);
            return;
        }
        incomingBannerVisible = false;

        // 2. Top-of-screen Dynamic Island Toast Notification (suppressed in DND)
        NotificationManager.ToastItem toast = mod.getNotifications().peekActiveToast();
        if (toast != null && !mod.getConfigManager().get().doNotDisturb) {
            drawToastBanner(g, font, screenW, toast, mod.getNotifications().getToastDurationMs());
        }

        // 3. Compact Active Call Mini-Pill in top-right when phone is closed
        if (calls.getState() == VoiceCallController.State.ACTIVE
                || calls.getState() == VoiceCallController.State.OUTGOING_RINGING) {
            drawActiveCallPill(g, font, screenW, calls);
        }
    }

    private static void drawIncomingCallBanner(
            GuiGraphicsExtractor g,
            Font font,
            int screenW,
            ClientPhoneMod mod,
            VoiceCallController calls
    ) {
        incomingBannerVisible = true;
        int w = 248;
        int h = 44;
        int x = (screenW - w) / 2;
        int y = 8;

        float pulse = 0.5f + 0.5f * Mth.sin((float) (Util.getMillis() / 160.0));
        int ringBorder = pulse > 0.5f ? 0xFF34D399 : 0xFF22C55E;

        BlazeUiDraw.drawSoftShadow(g, x, y, w, h, 10);
        BlazeUiDraw.drawRoundedBorder(g, x, y, w, h, 10, 1, ringBorder, 0xEE0F172A);

        String callerIgn = calls.getIncomingCallerIgn();
        String callerCode = calls.getIncomingCallerCode();
        UUID callerUuid = mod.getContactManager().resolveMcUuid(callerCode);
        BlazeUiDraw.drawAvatar(g, font, x + 8, y + 8, 28, callerIgn, callerUuid, true);

        g.text(font, "Incoming Call", x + 42, y + 8, 0xFF34D399, false);
        String nameLine = BlazeUiDraw.ellipsize(font, callerIgn + " (" + callerCode + ")", 114);
        g.text(font, nameLine, x + 42, y + 19, 0xFFF8FAFC, true);
        g.text(font, "Press P for Phone", x + 42, y + 30, 0xFF94A3B8, false);

        answerBtnW = 42;
        answerBtnH = 16;
        answerBtnX = x + w - 92;
        answerBtnY = y + 14;
        BlazeUiDraw.fillRoundedRect(g, answerBtnX, answerBtnY, answerBtnW, answerBtnH, 6, 0xFF16A34A);
        g.text(font, "[ Ans", answerBtnX + 6, answerBtnY + 4, 0xFFFFFFFF, false);

        declineBtnW = 42;
        declineBtnH = 16;
        declineBtnX = x + w - 46;
        declineBtnY = y + 14;
        BlazeUiDraw.fillRoundedRect(g, declineBtnX, declineBtnY, declineBtnW, declineBtnH, 6, 0xFFDC2626);
        g.text(font, "] Dec", declineBtnX + 6, declineBtnY + 4, 0xFFFFFFFF, false);
    }

    private static void drawToastBanner(
            GuiGraphicsExtractor g,
            Font font,
            int screenW,
            NotificationManager.ToastItem toast,
            long durationMs
    ) {
        long age = Math.max(0L, System.currentTimeMillis() - toast.createdAtMs());
        float slide = 1.0f;
        if (age < 220L) {
            slide = age / 220.0f;
        } else if (age > durationMs - 260L) {
            slide = Math.max(0.0f, (durationMs - age) / 260.0f);
        }

        int w = 224;
        int h = 34;
        int x = (screenW - w) / 2;
        int y = Math.round(-h + (h + 8) * slide);

        BlazeUiDraw.drawSoftShadow(g, x, y, w, h, 9);
        BlazeUiDraw.drawRoundedBorder(g, x, y, w, h, 9, 1, 0xFF38BDF8, 0xEA0F172A);

        BlazeUiDraw.fillRoundedRect(g, x + 7, y + 7, 20, 20, 5, 0xFF2563EB);
        g.text(font, "💬", x + 12, y + 13, 0xFFFFFFFF, false);

        String title = BlazeUiDraw.ellipsize(font, toast.title(), w - 38);
        String body = BlazeUiDraw.ellipsize(font, toast.body(), w - 38);
        g.text(font, title, x + 33, y + 7, 0xFFF8FAFC, true);
        g.text(font, body, x + 33, y + 19, 0xFFCBD5E1, false);
    }

    private static void drawActiveCallPill(
            GuiGraphicsExtractor g,
            Font font,
            int screenW,
            VoiceCallController calls
    ) {
        String timer;
        if (calls.getState() == VoiceCallController.State.OUTGOING_RINGING) {
            timer = "Calling...";
        } else {
            long secs = calls.getCallDurationSeconds();
            timer = String.format(Locale.ROOT, "%02d:%02d", secs / 60, secs % 60);
        }
        String micTag = calls.isLocalMuted() ? "Muted" : (calls.isLocalTalking() ? "Speaking" : "Live");
        String label = "📞 " + timer + " • " + micTag;
        int w = font.width(label) + 16;
        int h = 18;
        int x = screenW - w - 8;
        int y = 8;

        int pillBg = calls.isLocalTalking() ? 0xDD15803D : 0xDD0F172A;
        BlazeUiDraw.drawRoundedBorder(g, x, y, w, h, 8, 1, 0xFF22C55E, pillBg);
        g.text(font, label, x + 8, y + 5, 0xFFFFFFFF, false);
    }

    public static boolean tryClickIncomingBanner(double mx, double my) {
        if (!incomingBannerVisible) return false;
        ClientPhoneMod mod = ClientPhoneMod.getInstance();
        if (mod == null) return false;
        if (BlazeUiDraw.inside(mx, my, answerBtnX, answerBtnY, answerBtnW, answerBtnH)) {
            mod.getCallController().answerIncomingCall();
            return true;
        }
        if (BlazeUiDraw.inside(mx, my, declineBtnX, declineBtnY, declineBtnW, declineBtnH)) {
            mod.getCallController().declineIncomingCall();
            return true;
        }
        return false;
    }
}
