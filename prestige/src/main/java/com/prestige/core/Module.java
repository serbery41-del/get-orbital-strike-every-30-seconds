package com.prestige.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Map;
import java.util.List;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * Base class for every Prestige module. A module owns its settings, an
 * optional keybind and three hooks: {@link #onEnable()}, {@link #onTick} and
 * {@link #onHud}. Modules must tolerate being ticked with no client present
 * (head-less smoke tests exercise every module individually in that state).
 */
public abstract class Module {
	public final String name;
	public final String description;
	public final Category category;

	public boolean enabled;
	/** GLFW key code, or -1 for unbound. Bound/toggled by keybind polling. */
	public int keybind = -1;

	public final List<Setting<?>> settings = new ArrayList<>();

	/** Incremented by the manager before every tick while enabled. */
	public int tickCount;
	/** Consecutive tick errors; the manager disables a module after repeated failures. */
	public int errorCount;

	protected Module(String name, String description, Category category) {
		this.name = name;
		this.description = description;
		this.category = category;
	}

	// --- Setting registration (compact helpers for module constructors) ----

	protected final Setting.BoolSetting bool(String name, boolean defaultValue) {
		Setting.BoolSetting s = new Setting.BoolSetting(name, defaultValue);
		settings.add(s);
		return s;
	}

	protected final Setting.IntSetting int_(String name, int defaultValue, int min, int max) {
		Setting.IntSetting s = new Setting.IntSetting(name, defaultValue, min, max);
		settings.add(s);
		return s;
	}

	protected final Setting.DoubleSetting dbl(String name, double defaultValue, double min, double max) {
		return dbl(name, defaultValue, min, max, 0.1);
	}

	protected final Setting.DoubleSetting dbl(String name, double defaultValue, double min, double max, double step) {
		Setting.DoubleSetting s = new Setting.DoubleSetting(name, defaultValue, min, max, step);
		settings.add(s);
		return s;
	}

	protected final Setting.ChoiceSetting choice(String name, String defaultValue, String... options) {
		Setting.ChoiceSetting s = new Setting.ChoiceSetting(name, defaultValue, options);
		settings.add(s);
		return s;
	}

	protected final Setting.TextSetting text(String name, String defaultValue) {
		Setting.TextSetting s = new Setting.TextSetting(name, defaultValue);
		settings.add(s);
		return s;
	}

	@SuppressWarnings("unchecked")
	public final <T> Setting<T> setting(String settingName) {
		for (Setting<?> s : settings) {
			if (s.name.equalsIgnoreCase(settingName)) {
				return (Setting<T>) s;
			}
		}
		return null;
	}

	// --- Lifecycle ----------------------------------------------------------

	public final void setEnabled(boolean value) {
		setEnabled(value, true);
	}

	public final void setEnabled(boolean value, boolean announce) {
		if (enabled == value) {
			return;
		}
		enabled = value;
		errorCount = 0;
		try {
			if (value) {
				onEnable();
			} else {
				onDisable();
			}
		} catch (Throwable t) {
			PlayerData.recordCrash(name, t);
			enabled = false;
		}
		if (announce) {
			Notifications.push(name + (value ? " enabled" : " disabled"));
			PlayerData.logEvent(name + (value ? " enabled" : " disabled"));
		}
	}

	public final void toggle() {
		setEnabled(!enabled);
	}

	/** Called once when the module is switched on. */
	/** Live numeric metrics published for the BOB testing framework. Empty by default. */
	public Map<String, Double> metrics() {
		return Collections.emptyMap();
	}

	public void onEnable() {
	}

	/** Called once when the module is switched off. Modules must undo any input/velocity changes here. */
	public void onDisable() {
	}

	/** Per-tick logic. Guard with {@link #ready(Minecraft)} before touching the world. */
	public void onTick(Minecraft mc) {
	}

	/** Per-frame HUD rendering (2D, through-wall markers included). */
	public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
	}

	/** True when a client, local player and level are all available. */
	protected static boolean ready(Minecraft mc) {
		return mc != null && mc.player != null && mc.level != null;
	}

	/** True on the first tick after enabling (edge trigger for one-shot actions). */
	protected final boolean firstTick() {
		return tickCount <= 1;
	}

	/** True every {@code interval} ticks, offset by {@code offset}. */
	protected final boolean every(int interval, int offset) {
		return interval > 0 && (tickCount + offset) % interval == 0;
	}

	@Override
	public String toString() {
		return name;
	}
}
