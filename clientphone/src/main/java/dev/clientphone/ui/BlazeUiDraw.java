package dev.clientphone.ui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.PlayerSkin;

import java.util.Locale;
import java.util.UUID;

/**
 * 100% Blaze3D / {@link GuiGraphicsExtractor} UI primitives.
 * Uses zero raw OpenGL ({@code GL11}) calls so every element renders identically on both
 * Minecraft 26.2's OpenGL and Vulkan backends.
 */
public final class BlazeUiDraw {
    private BlazeUiDraw() {
    }

    /**
     * Draws a crisp scanline-rounded rectangle using purely {@link GuiGraphicsExtractor#fill}.
     */
    public static void fillRoundedRect(GuiGraphicsExtractor g, int x, int y, int w, int h, int radius, int color) {
        if (w <= 0 || h <= 0) return;
        int r = Math.max(0, Math.min(radius, Math.min(w, h) / 2));
        if (r == 0) {
            g.fill(x, y, x + w, y + h, color);
            return;
        }
        // Center body
        g.fill(x, y + r, x + w, y + h - r, color);
        // Top & bottom rounded scanlines
        for (int dy = 0; dy < r; dy++) {
            double cy = r - dy - 0.5;
            int inset = r - (int) Math.round(Math.sqrt(Math.max(0.0, r * r - cy * cy)));
            g.fill(x + inset, y + dy, x + w - inset, y + dy + 1, color);
            g.fill(x + inset, y + h - 1 - dy, x + w - inset, y + h - dy, color);
        }
    }

    public static void drawRoundedBorder(GuiGraphicsExtractor g, int x, int y, int w, int h, int radius, int thickness, int borderColor, int innerFill) {
        fillRoundedRect(g, x, y, w, h, radius, borderColor);
        fillRoundedRect(g, x + thickness, y + thickness, w - thickness * 2, h - thickness * 2, Math.max(0, radius - thickness), innerFill);
    }

    public static void drawSoftShadow(GuiGraphicsExtractor g, int x, int y, int w, int h, int radius) {
        fillRoundedRect(g, x - 3, y - 2, w + 6, h + 6, radius + 3, 0x26000000);
        fillRoundedRect(g, x - 1, y - 1, w + 2, h + 3, radius + 1, 0x44000000);
    }

    public static void drawToggle(GuiGraphicsExtractor g, int x, int y, int w, int h, boolean enabled) {
        int trackColor = enabled ? 0xFF34D399 : 0xFF334155;
        fillRoundedRect(g, x, y, w, h, h / 2, trackColor);
        int knobSize = h - 4;
        int knobX = enabled ? (x + w - knobSize - 2) : (x + 2);
        fillRoundedRect(g, knobX, y + 2, knobSize, knobSize, knobSize / 2, 0xFFFFFFFF);
    }

    public static void drawSlider(GuiGraphicsExtractor g, int x, int y, int w, float normalized) {
        float clamped = Math.clamp(normalized, 0.0f, 1.0f);
        fillRoundedRect(g, x, y + 3, w, 4, 2, 0xFF334155);
        int fillW = Math.max(4, Math.round(w * clamped));
        fillRoundedRect(g, x, y + 3, fillW, 4, 2, 0xFF38BDF8);
        int knobX = Math.clamp(x + fillW - 4, x, x + w - 8);
        fillRoundedRect(g, knobX, y + 1, 8, 8, 4, 0xFFFFFFFF);
    }

    public static void drawSignalBars(GuiGraphicsExtractor g, int x, int y, int barsConnected, boolean offline) {
        for (int i = 0; i < 4; i++) {
            int bh = 2 + i * 2;
            int bx = x + i * 3;
            int by = y + 8 - bh;
            int col = (!offline && i < barsConnected) ? 0xFFF8FAFC : 0x5594A3B8;
            g.fill(bx, by, bx + 2, y + 8, col);
        }
    }

    public static void drawBattery(GuiGraphicsExtractor g, int x, int y, int percent) {
        g.outline(x, y + 1, 13, 7, 0xCCF8FAFC);
        g.fill(x + 13, y + 3, x + 14, y + 6, 0xCCF8FAFC);
        int innerW = Math.max(1, Math.round(9 * Math.clamp(percent / 100.0f, 0.0f, 1.0f)));
        int fillCol = percent > 20 ? 0xFF34D399 : 0xFFF87171;
        g.fill(x + 2, y + 3, x + 2 + innerW, y + 6, fillCol);
    }

    /**
     * Renders a player's 2D skin head via Blaze3D {@code RenderPipelines.GUI_TEXTURED} when their
     * UUID is present on the server tab-list, or a stylized monogram badge otherwise.
     */
    public static void drawAvatar(GuiGraphicsExtractor g, Font font, int x, int y, int size, String label, UUID optionalMcUuid, boolean talkingRing) {
        if (talkingRing) {
            fillRoundedRect(g, x - 2, y - 2, size + 4, size + 4, 5, 0xFF22C55E);
        }
        Minecraft mc = Minecraft.getInstance();
        if (optionalMcUuid != null) {
            ClientPacketListener conn = mc.getConnection();
            PlayerInfo info = conn != null ? conn.getPlayerInfo(optionalMcUuid) : null;
            if (info != null) {
                PlayerSkin skin = info.getSkin();
                Identifier tex = skin.body().texturePath();
                g.pose().pushMatrix();
                g.pose().translate(x, y);
                float scale = size / 8.0f;
                g.pose().scale(scale, scale);
                g.blit(RenderPipelines.GUI_TEXTURED, tex, 0, 0, 8, 8, 8, 8, 64, 64);
                g.blit(RenderPipelines.GUI_TEXTURED, tex, 0, 0, 40, 8, 8, 8, 64, 64);
                g.pose().popMatrix();
                return;
            }
        }

        int palette = avatarColorFor(label);
        fillRoundedRect(g, x, y, size, size, Math.max(3, size / 4), palette);
        String initial = (label == null || label.isBlank())
                ? "?"
                : label.trim().substring(0, 1).toUpperCase(Locale.ROOT);
        int tx = x + (size - font.width(initial)) / 2;
        int ty = y + (size - font.lineHeight) / 2 + 1;
        g.text(font, initial, tx, ty, 0xFFFFFFFF, true);
    }

    public static void drawUnreadBadge(GuiGraphicsExtractor g, Font font, int centerX, int centerY, int count) {
        if (count <= 0) return;
        String label = count > 99 ? "99+" : Integer.toString(count);
        int w = Math.max(11, font.width(label) + 6);
        int h = 11;
        fillRoundedRect(g, centerX - w / 2, centerY - h / 2, w, h, 5, 0xFFEF4444);
        g.text(font, label, centerX - font.width(label) / 2, centerY - 4, 0xFFFFFFFF, false);
    }

    public static String ellipsize(Font font, String text, int maxWidth) {
        if (text == null) return "";
        if (font.width(text) <= maxWidth) return text;
        String dots = "...";
        int dotsW = font.width(dots);
        for (int i = text.length() - 1; i > 0; i--) {
            String sub = text.substring(0, i);
            if (font.width(sub) + dotsW <= maxWidth) {
                return sub + dots;
            }
        }
        return dots;
    }

    public static boolean inside(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    private static int avatarColorFor(String key) {
        int[] colors = {
                0xFF3B82F6, 0xFF8B5CF6, 0xFFEC4899, 0xFF10B981,
                0xFFF59E0B, 0xFF06B6D4, 0xFF6366F1, 0xFF14B8A6
        };
        int h = key == null ? 0 : Math.abs(key.toLowerCase(Locale.ROOT).hashCode());
        return colors[h % colors.length];
    }
}
