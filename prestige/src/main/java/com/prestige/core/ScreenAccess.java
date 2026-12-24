package com.prestige.core;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

/**
 * Reflective bridge to the 26.2 screen holder ({@code Minecraft#getInstance().gui}).
 * The Fabric 26.2 post moved screen access from {@code Minecraft} to {@code Gui};
 * resolving it reflectively keeps this working whether the accessor is the
 * {@code gui} field, a {@code screen()} getter or a direct field.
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
		Object gui = guiObject(mc);
		if (gui == null) {
			return null;
		}
		// Try a screen() accessor first, then the backing field.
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
		Object gui = guiObject(mc);
		if (gui != null) {
			try {
				Method m = gui.getClass().getMethod("setScreen", Screen.class);
				m.invoke(gui, screen);
				return;
			} catch (Throwable ignored) {
			}
		}
		// Last resort: set fields directly (and init/removed hooks are best-effort).
		try {
			if (gui != null) {
				Field f = Ctx.findField(gui.getClass(), "screen");
				if (f != null) {
					f.setAccessible(true);
					f.set(gui, screen);
					return;
				}
			}
		} catch (Throwable ignored) {
		}
	}
}
