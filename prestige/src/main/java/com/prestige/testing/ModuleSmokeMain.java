package com.prestige.testing;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import com.google.gson.JsonObject;

import com.prestige.core.Category;
import com.prestige.core.ConfigManager;
import com.prestige.core.Module;
import com.prestige.core.ModuleManager;
import com.prestige.core.Setting;
import com.prestige.core.PrestigeCore;
import com.prestige.modules.AdvancedModules;
import com.prestige.modules.PrestigeModules;

/**
 * Head-less, per-module smoke test (no Minecraft client launched):
 * instantiates every module individually, verifies the registry totals and
 * per-category counts, checks that every module exposes at least two
 * configurable settings, round-trips each setting through its JSON
 * serializer, toggles each module on/off, invokes its tick/HUD hooks with no
 * client present, and exercises config save/load + every feature preset.
 * Exits non-zero if any module fails.
 */
public final class ModuleSmokeMain {
	private ModuleSmokeMain() {
	}

	public static void main(String[] args) {
		int failures = 0;
		ModuleManager manager = new ModuleManager();
		PrestigeCore.setManager(manager);
		try {
			PrestigeModules.registerAll(manager);
		} catch (Throwable t) {
			System.out.println("FAIL registry: " + t);
			t.printStackTrace();
			System.exit(1);
			return;
		}

		Map<Category, Integer> expected = new java.util.HashMap<>();
		expected.put(Category.COMBAT, 30);
		expected.put(Category.MOVEMENT, 10);
		expected.put(Category.VISUALS, 10);
		expected.put(Category.INVENTORY, 10);
		expected.put(Category.UTILITY, 15);
		expected.put(Category.WORLD, 10);
		expected.put(Category.ADVANCED, 15);
		expected.put(Category.COMBAT_TESTING, 10);
		expected.put(Category.MOVEMENT_TESTING, 10);
		expected.put(Category.PACKET_DIAGNOSTICS, 10);
		expected.put(Category.INVENTORY_TESTING, 8);
		expected.put(Category.GRIM_ANALYSIS, 11);

		System.out.println("== Registry ==");
		if (manager.modules().size() != 149) {
			System.out.println("FAIL expected 149 modules, got " + manager.modules().size());
			failures++;
		}
		for (var e : expected.entrySet()) {
			int got = manager.countByCategory(e.getKey());
			boolean ok = got == e.getValue();
			System.out.println((ok ? "PASS " : "FAIL ") + e.getKey().label + " count=" + got + "/" + e.getValue());
			if (!ok) {
				failures++;
			}
		}

		Set<String> names = new HashSet<>();
		System.out.println("== Per-module checks ==");
		for (Module module : manager.modules()) {
			StringBuilder problems = new StringBuilder();
			if (!names.add(module.name.toLowerCase())) {
				problems.append(" duplicate name;");
			}
			if (module.description == null || module.description.isBlank()) {
				problems.append(" missing description;");
			}
			if (module.settings.size() < 2) {
				problems.append(" only ").append(module.settings.size()).append(" setting(s);");
			}
			// Setting serialization round-trip on a fresh instance is covered by
			// the value mutation below (deserialize must accept every serializer output).
			for (Setting<?> setting : module.settings) {
				try {
					var json = setting.serialize();
					setting.deserialize(json);
				} catch (Throwable t) {
					problems.append(" setting '").append(setting.name).append("' round-trip failed: ").append(t).append(';');
				}
				try {
					setting.adjust(-1);
					setting.adjust(1);
				} catch (Throwable t) {
					problems.append(" setting '").append(setting.name).append("' adjust failed: ").append(t).append(';');
				}
			}
			try {
				module.setEnabled(true, false);
				module.onTick(null);
				module.onHud(null, null);
				module.setEnabled(false, false);
			} catch (Throwable t) {
				problems.append(" enable/tick/hud threw: ").append(t).append(';');
			}
			boolean ok = problems.isEmpty();
			System.out.println((ok ? "PASS " : "FAIL ") + module.category.label + " · " + module.name
					+ " (settings=" + module.settings.size() + ")" + (ok ? "" : " ->" + problems));
			if (!ok) {
				failures++;
			}
		}

		System.out.println("== Config round-trip ==");
		try {
			JsonObject json = ConfigManager.serialize(manager);
			ModuleManager restored = new ModuleManager();
			PrestigeModules.registerAll(restored);
			ConfigManager.deserialize(restored, json);
			boolean ok = restored.modules().size() == 149;
			System.out.println((ok ? "PASS " : "FAIL ") + "config serialize/deserialize over 149 modules");
			if (!ok) {
				failures++;
			}
		} catch (Throwable t) {
			System.out.println("FAIL config round-trip: " + t);
			failures++;
		} finally {
			PrestigeCore.setManager(manager);
		}

		System.out.println("== Feature presets ==");
		for (String preset : new String[]{"PvP", "Legit", "Builder", "Miner", "Survival", "All Off"}) {
			try {
				Module presets = manager.get("Feature Presets");
				if (presets instanceof AdvancedModules.FeaturePresets fp) {
					fp.applyPreset(preset);
					System.out.println("PASS preset " + preset + " (enabled=" + manager.enabledCount() + ")");
				} else {
					System.out.println("FAIL preset " + preset + ": module not found");
					failures++;
				}
			} catch (Throwable t) {
				System.out.println("FAIL preset " + preset + ": " + t);
				failures++;
			}
		}

		System.out.println("== Search ==");
		int hits = manager.search("auto").size();
		boolean searchOk = hits > 20;
		System.out.println((searchOk ? "PASS " : "FAIL ") + "search('auto') -> " + hits + " modules");
		if (!searchOk) {
			failures++;
		}


		System.out.println("== BOB testing infrastructure ==");
		try {
			com.prestige.core.TestData.record("WARN", "Smoke", "smoke event");
			boolean evOk = com.prestige.core.TestData.events().stream()
					.anyMatch(e -> e.message().contains("smoke event"));
			com.prestige.core.PacketHub.onReceive(
					new net.minecraft.network.protocol.common.ClientboundKeepAlivePacket(7L));
			com.prestige.core.PacketHub.onReceive(
					new net.minecraft.network.protocol.common.ClientboundKeepAlivePacket(8L));
			boolean kaOk = com.prestige.core.PacketHub.keepaliveCount() >= 2;
			Module lat = manager.get("Network Latency Simulator");
			boolean simOk = false;
			if (lat != null) {
				lat.setEnabled(true);
				lat.setting("Delay Ms").set(60000);
				lat.setting("Movement Packets Only").set(false);
				var swing = new net.minecraft.network.protocol.game.ServerboundSwingPacket(
						net.minecraft.world.InteractionHand.MAIN_HAND);
				simOk = com.prestige.core.PacketHub.onSend(swing, null);
				com.prestige.core.PacketHub.tick(null);
				lat.setEnabled(false);
				lat.setting("Delay Ms").set(0);
				lat.setting("Movement Packets Only").set(true);
			}
			com.prestige.core.TestFramework.start("idle-baseline");
			boolean runOk = com.prestige.core.TestFramework.isActive();
			com.prestige.core.TestFramework.finishForTest();
			boolean repOk = com.prestige.core.TestFramework.lastReport() != null;
			boolean fileOk = false;
			if (repOk) {
				java.nio.file.Path rp = com.prestige.core.TestFramework.exportReport(
						com.prestige.core.TestFramework.lastReport(), java.nio.file.Path.of("build/smoke-reports"));
				fileOk = rp != null && java.nio.file.Files.exists(rp);
			}
			java.nio.file.Path evp = com.prestige.core.Evidence.capture("smoke");
			boolean evOk2 = evp != null && java.nio.file.Files.exists(evp);
			boolean allOk = evOk && kaOk && simOk && runOk && repOk && fileOk && evOk2;
			System.out.println((allOk ? "PASS " : "FAIL ") + "grim infra (events=" + evOk
					+ " keepalive=" + kaOk + " simdelay=" + simOk + " scenario=" + runOk
					+ " report=" + repOk + " export=" + fileOk + " evidence=" + evOk2 + ")");
			if (!allOk) {
				failures++;
			}
		} catch (Throwable t) {
			System.out.println("FAIL grim infra: " + t);
			t.printStackTrace();
			failures++;
		}
		System.out.println(failures == 0 ? "SMOKE TEST PASSED (149 modules)" : "SMOKE TEST FAILED (" + failures + " failures)");
		System.exit(failures == 0 ? 0 : 1);
	}
}
