package com.prestige.hud;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import com.prestige.core.Ctx;
import com.prestige.core.Module;
import com.prestige.core.ModuleManager;
import com.prestige.core.Notifications;
import com.prestige.core.PrestigeCore;
import com.prestige.core.TestData;
import com.prestige.core.Theme;
import com.prestige.gui.ClickGui;

/**
 * Single HUD element (registered after all vanilla elements) that drives
 * every enabled module's HUD rendering plus the notification toasts.
 */
public final class PrestigeHud {
	private PrestigeHud() {
	}

	public static void render(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
		Minecraft mc = Ctx.mc();
		if (mc == null || mc.player == null || mc.level == null) {
			return;
		}
		if (ClickGui.isOpen()) {
			return;
		}
		ModuleManager manager = PrestigeCore.manager();
		if (manager != null) {
			TestData.beginHudFrame();
			manager.renderHud(graphics, deltaTracker);
		}
		renderNotifications(graphics);
	}

	private static void renderNotifications(GuiGraphicsExtractor graphics) {
		ModuleManager manager = PrestigeCore.manager();
		long maxAge = 4000;
		if (manager != null) {
			Module m = manager.get("Notification Manager");
			if (m != null && m.enabled) {
				com.prestige.core.Setting<Integer> s = m.setting("Duration Seconds");
				if (s != null) {
					maxAge = s.get() * 1000L;
				}
			}
		}
		Notifications.prune(maxAge);
		int y = graphics.guiHeight() - 90;
		int accent = Theme.accent();
		for (Notifications.Note note : Notifications.notes()) {
			long age = System.currentTimeMillis() - note.createdMs();
			int alpha = (int) Math.max(40, 255 - (age * 200 / Math.max(1, maxAge)));
			int x = 8;
			int w = Ctx.textWidth(note.message()) + 12;
			Ctx.fill(graphics, x, y, x + w, y + 12, Ctx.withAlpha(0x101016, Math.min(220, alpha)));
			Ctx.fill(graphics, x, y, x + 3, y + 12, Ctx.withAlpha(note.color() == 0 ? accent : note.color(), alpha));
			Ctx.drawText(graphics, note.message(), x + 7, y + 3, Ctx.withAlpha(0xFFFFFF, alpha));
			y -= 14;
		}
	}
}
