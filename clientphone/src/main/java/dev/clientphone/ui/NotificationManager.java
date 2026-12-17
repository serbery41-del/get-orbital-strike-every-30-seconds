package dev.clientphone.ui;

import dev.clientphone.config.PhoneConfigManager;

import java.util.Deque;
import java.util.concurrent.ConcurrentLinkedDeque;

/**
 * Manages top-of-screen Dynamic Island / banner toast notifications while the phone UI is closed.
 * Respects Do Not Disturb mode automatically.
 */
public final class NotificationManager {
    private static final long TOAST_DURATION_MS = 4_800L;

    public record ToastItem(String title, String body, String conversationId, long createdAtMs) {
    }

    private final PhoneConfigManager configManager;
    private final PhoneSoundManager soundManager;
    private final Deque<ToastItem> queue = new ConcurrentLinkedDeque<>();

    public NotificationManager(PhoneConfigManager configManager, PhoneSoundManager soundManager) {
        this.configManager = configManager;
        this.soundManager = soundManager;
    }

    public void pushToast(String title, String body, String conversationId) {
        if (configManager.get().doNotDisturb) {
            return;
        }
        queue.addLast(new ToastItem(title, body, conversationId, System.currentTimeMillis()));
        while (queue.size() > 4) {
            queue.pollFirst();
        }
        soundManager.playNotificationPing();
    }

    public ToastItem peekActiveToast() {
        long now = System.currentTimeMillis();
        while (true) {
            ToastItem head = queue.peekFirst();
            if (head == null) return null;
            if (now - head.createdAtMs > TOAST_DURATION_MS) {
                queue.pollFirst();
            } else {
                return head;
            }
        }
    }

    public long getToastDurationMs() {
        return TOAST_DURATION_MS;
    }
}
