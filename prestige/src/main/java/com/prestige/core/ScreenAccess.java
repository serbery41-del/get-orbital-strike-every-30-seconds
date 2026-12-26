package com.prestige.core;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

/**
 * Bridge to the 26.2 screen holder ({@code Minecraft#getInstance().gui}).
 * Prefers the direct accessors documented for 26.2 ({@code gui.screen()} /
 * {@code gui.setScreen(screen)}), with reflective fallbacks retained so the
 * bridge keeps working if the accessor shape differs.
 */
public final class ScreenAccess {
	private ScreenAccess() {
	}

	public static Object guiObject(Minecraft mc) {
		if (mc == null) {
			return null;
		}
		Field f = Ctx.findField(mc.getClass(), "gui");
		if (f == null) {
			return null;
		}
		try {
			f.setAccessible(true);
			return f.get(mc);
		} catch (Throwable t) {
			return null;
		}
	}

	public static Screen current(Minecraft mc) {
		if (mc == null) {
			return null;
		}
		// Direct 26.2 accessor first.
		try {
			Object v = mc.gui.screen();
			return v instanceof Screen s ? s : null;
		} catch (Throwable ignored) {
		}
		Object gui = guiObject(mc);
		if (gui == null) {
			return null;
		}
		// Reflection fallbacks: public accessor, then backing field.
		try {
			Method m = gui.getClass().getMethod("screen");
			Object v = m.invoke(gui);
			return v instanceof Screen s ? s : null;
		} catch (Throwable ignored) {
		}
		Field f = Ctx.findField(gui.getClass(), "screen");
		if (f != null) {
			try {
				f.setAccessible(true);
				Object v = f.get(gui);
				return v instanceof Screen s ? s : null;
			} catch (Throwable ignored) {
			}
		}
		return null;
	}

	public static boolean hasScreenOpen(Minecraft mc) {
		return current(mc) != null;
	}

	public static void set(Minecraft mc, Screen screen) {
		if (mc == null) {
			return;
		}
		// Direct 26.2 accessor first (properly initializes the screen).
		try {
			mc.gui.setScreen(screen);
			return;
		} catch (Throwable ignored) {
		}
		Object gui = guiObject(mc);
		if (gui != null) {
			try {
				Method m = gui.getClass().getMethod("setScreen", Screen.class);
				m.invoke(gui, screen);
				return;
			} catch (Throwable ignored) {
			}
		}
		// Last resort: set the backing field directly (init hooks not called).
		try {
			if (gui != null) {
				Field f = Ctx.findField(gui.getClass(), "screen");
				if (f != null) {
					f.setAccessible(true);
					f.set(gui, screen);
				}
			}
		} catch (Throwable ignored) {
		}
	}
}
