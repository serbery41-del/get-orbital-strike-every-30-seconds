package com.prestige.core;

/** Accent palette shared by the HUD and ClickGUI. Driven by the Theme Manager module. */
public final class Theme {
	private Theme() {
	}

	/** ARGB accent colour names offered by the Theme Manager module. */
	public static int colorFor(String name) {
		if (name == null) {
			return 0xFFAA55FF;
		}
		return switch (name) {
			case "Crimson" -> 0xFFFF3355;
			case "Azure" -> 0xFF3399FF;
			case "Emerald" -> 0xFF33DD77;
			case "Amber" -> 0xFFFFAA22;
			case "Ice" -> 0xFF55EEFF;
			case "Rose" -> 0xFFFF66BB;
			default -> 0xFFAA55FF;
		};
	}

	public static int accent() {
		ModuleManager manager = PrestigeCore.manager();
		if (manager != null) {
			Module m = manager.get("Theme Manager");
			if (m != null) {
				Setting<String> s = m.setting("Accent");
				if (s != null) {
					return colorFor(s.get());
				}
			}
		}
		return 0xFFAA55FF;
	}

	public static boolean translucentPanels() {
		ModuleManager manager = PrestigeCore.manager();
		if (manager != null) {
			Module m = manager.get("Theme Manager");
			if (m != null) {
				Setting<Boolean> s = m.setting("Translucent Panels");
				if (s != null) {
					return s.get();
				}
			}
		}
		return true;
	}

	public static int panelColorWithAlpha() {
		ModuleManager manager = PrestigeCore.manager();
		if (manager != null) {
			Module m = manager.get("Theme Manager");
			if (m != null) {
				Setting<Integer> alpha = m.setting("Panel Alpha Percent");
				if (alpha != null) {
					int a = Math.max(0, Math.min(100, alpha.get()));
					if (!translucentPanels()) {
						a = 100;
					}
					return ((a * 255 / 100) << 24) | 0x00101016;
				}
			}
		}
		return translucentPanels() ? 0xB0101016 : 0xFF101016;
	}
}
