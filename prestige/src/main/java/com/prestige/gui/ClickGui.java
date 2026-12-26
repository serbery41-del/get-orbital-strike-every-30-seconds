package com.prestige.gui;

import net.minecraft.client.Minecraft;

import com.prestige.core.ScreenAccess;

/** Facade for opening/closing the ClickGUI screen and querying its state. */
public final class ClickGui {
	private ClickGui() {
	}

	public static boolean isOpen() {
		return PrestigeScreen.isOpen();
	}

	public static void toggle(Minecraft mc) {
		if (mc == null) {
			return;
		}
		if (ScreenAccess.current(mc) instanceof PrestigeScreen) {
			ScreenAccess.set(mc, null);
		} else if (!ScreenAccess.hasScreenOpen(mc)) {
			PrestigeScreen.open(mc);
		}
	}
}
