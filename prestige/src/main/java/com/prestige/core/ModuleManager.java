package com.prestige.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * Registry and dispatcher for all 100 Prestige modules. Ticks and renders
 * every enabled module, dispatching keybind toggles and containing per-module
 * failures so one bad module can never take down the client.
 */
public final class ModuleManager {
	private final List<Module> modules = new ArrayList<>();
	private final Map<String, Module> byName = new LinkedHashMap<>();

	public void register(Module module) {
		modules.add(module);
		byName.put(module.name.toLowerCase(), module);
	}

	public List<Module> modules() {
		return modules;
	}

	public Module get(String name) {
		if (name == null) {
			return null;
		}
		return byName.get(name.trim().toLowerCase());
	}

	public boolean isEnabled(String name) {
		Module m = get(name);
		return m != null && m.enabled;
	}

	public boolean toggle(String name) {
		Module m = get(name);
		if (m == null) {
			return false;
		}
		m.toggle();
		return m.enabled;
	}

	public List<Module> byCategory(Category category) {
		List<Module> out = new ArrayList<>();
		for (Module m : modules) {
			if (m.category == category) {
				out.add(m);
			}
		}
		return out;
	}

	public int countByCategory(Category category) {
		return byCategory(category).size();
	}

	public long enabledCount() {
		return modules.stream().filter(m -> m.enabled).count();
	}

	/** Case-insensitive substring search over name, description and category. */
	public List<Module> search(String query) {
		List<Module> out = new ArrayList<>();
		if (query == null || query.isBlank()) {
			out.addAll(modules);
			return out;
		}
		String q = query.trim().toLowerCase();
		for (Module m : modules) {
			if (m.name.toLowerCase().contains(q)
					|| m.description.toLowerCase().contains(q)
					|| m.category.label.toLowerCase().contains(q)) {
				out.add(m);
			}
		}
		return out;
	}

	/** Apply a name -> enabled-state map (used by feature presets). */
	public void applyStates(Map<String, Boolean> states) {
		for (Module m : modules) {
			Boolean want = states.get(m.name);
			if (want != null) {
				m.setEnabled(want, false);
			}
		}
	}

	public void setCategoryEnabled(Category category, boolean value) {
		for (Module m : modules) {
			if (m.category == category) {
				m.setEnabled(value, false);
			}
		}
	}

	/** Toggle any modules whose bound key was pressed this tick. */
	public void dispatchKeybinds() {
		for (Module m : modules) {
			if (m.keybind >= 0 && Input.keyPressedEdge(m.keybind)) {
				m.toggle();
			}
		}
	}

	/** Modules whose edge-triggered actions must run even while toggled off (config/profile actions). */
	private static final java.util.Set<String> ALWAYS_TICK = java.util.Set.of(
			"Configuration Manager", "Profile Manager");

	public void tick(Minecraft mc) {
		for (Module m : modules) {
			if (!m.enabled && !ALWAYS_TICK.contains(m.name)) {
				continue;
			}
			m.tickCount++;
			try {
				m.onTick(mc);
				m.errorCount = 0;
			} catch (Throwable t) {
				m.errorCount++;
				PlayerData.recordCrash(m.name, t);
				if (m.errorCount >= 3) {
					VectorHelperReset.reset(m);
					PlayerData.logEvent("Auto-disabled " + m.name + " after repeated errors");
					m.setEnabled(false, true);
				}
			}
		}
	}

	public void renderHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
		for (Module m : modules) {
			if (!m.enabled) {
				continue;
			}
			try {
				m.onHud(graphics, deltaTracker);
			} catch (Throwable t) {
				PlayerData.recordCrash(m.name + " (hud)", t);
			}
		}
	}

	/** Small helper so a failed module does not leave movement keys held. */
	static final class VectorHelperReset {
		static void reset(Module module) {
			try {
				module.onDisable();
			} catch (Throwable ignored) {
			}
		}
	}
}
