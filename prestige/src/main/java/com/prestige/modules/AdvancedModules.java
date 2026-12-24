package com.prestige.modules;

import static com.prestige.core.Ctx.*;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import com.prestige.core.Category;
import com.prestige.core.CommandManager;
import com.prestige.core.ConfigManager;
import com.prestige.core.Ctx;
import com.prestige.core.Module;
import com.prestige.core.ModuleManager;
import com.prestige.core.Notifications;
import com.prestige.core.PlayerData;
import com.prestige.core.PrestigeCore;
import com.prestige.core.Setting;
import com.prestige.core.Theme;

/** Advanced modules 86–100: diagnostics, managers and meta-systems. */
public final class AdvancedModules {
	private AdvancedModules() {
	}

	// =============================================================================
	// 86. Packet Diagnostics
	// =============================================================================
	public static final class PacketDiagnostics extends Module {
		private final Setting.IntSetting topCount = int_("Show Top Types", 8, 1, 30);
		private final Setting.BoolSetting reset = bool("Reset Counters", false);
		private final Setting.BoolSetting showTotal = bool("Show Total", true);

		public PacketDiagnostics() {
			super("Packet Diagnostics", "Per-type outbound packet counts/rates (fed by the Connection mixin) with top-talkers list.", Category.ADVANCED);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (reset.get()) {
				reset.set(false);
				PlayerData.resetPacketStats();
				Notifications.push("Packet counters reset");
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || graphics == null) {
				return;
			}
			List<Map.Entry<String, Long>> entries = new ArrayList<>(PlayerData.sentPacketCounts.entrySet());
			entries.sort((a, b) -> Long.compare(b.getValue(), a.getValue()));
			List<String> lines = new ArrayList<>();
			for (int i = 0; i < Math.min(topCount.get(), entries.size()); i++) {
				lines.add(entries.get(i).getKey() + "  " + entries.get(i).getValue());
			}
			int x = graphics.guiWidth() - 210;
			int y = 90;
			int h = 14 + lines.size() * 10 + (showTotal.get() ? 10 : 0);
			Ctx.fill(graphics, x, y, x + 202, y + h, 0xB0101016);
			Ctx.outline(graphics, x, y, 202, h, Theme.accent());
			Ctx.drawText(graphics, "Packets out/s: " + PlayerData.sentPacketsPerSecond(), x + 4, y + 3, Theme.accent());
			int line = y + 15;
			for (String text : lines) {
				Ctx.drawText(graphics, text, x + 4, line, 0xFFCCCCCC);
				line += 10;
			}
			if (showTotal.get()) {
				Ctx.drawText(graphics, "Total sent: " + PlayerData.sentPacketsTotal(), x + 4, line, 0xFF999999);
			}
		}
	}

	// =============================================================================
	// 87. Network Monitor
	// =============================================================================
	public static final class NetworkMonitor extends Module {
		private final Setting.BoolSetting showPps = bool("Show Packets Per Second", true);
		private final Setting.BoolSetting showQuality = bool("Show Quality Rating", true);
		private final Setting.BoolSetting showTotals = bool("Show Totals", true);

		public NetworkMonitor() {
			super("Network Monitor", "Connection health at a glance: packet rate, ping-derived quality rating and totals.", Category.ADVANCED);
		}

		static String quality(int ping) {
			if (ping < 0) {
				return "Unknown";
			}
			if (ping < 50) {
				return "Excellent";
			}
			if (ping < 100) {
				return "Good";
			}
			if (ping < 180) {
				return "Fair";
			}
			if (ping < 300) {
				return "Poor";
			}
			return "Critical";
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || graphics == null) {
				return;
			}
			List<String> lines = new ArrayList<>();
			if (showPps.get()) {
				lines.add("Out: " + PlayerData.sentPacketsPerSecond() + " pkt/s");
			}
			if (showQuality.get()) {
				lines.add("Quality: " + quality(PlayerData.currentPing));
			}
			if (showTotals.get()) {
				lines.add("Sent total: " + PlayerData.sentPacketsTotal());
				lines.add("Ping: " + (PlayerData.currentPing < 0 ? "--" : PlayerData.currentPing + "ms"));
			}
			if (lines.isEmpty()) {
				return;
			}
			int x = graphics.guiWidth() - 150;
			int y = 170;
			Ctx.fill(graphics, x, y, x + 142, y + lines.size() * 10 + 6, 0xB0101016);
			int line = y + 3;
			for (String text : lines) {
				Ctx.drawText(graphics, text, x + 4, line, 0xFFCCCCCC);
				line += 10;
			}
		}
	}

	// =============================================================================
	// 88. Latency Monitor
	// =============================================================================
	public static final class LatencyMonitor extends Module {
		private final Setting.BoolSetting graph = bool("Show Graph", true);
		private final Setting.BoolSetting stats = bool("Show Min/Avg/Max", true);
		private final Setting.IntSetting graphWidth = int_("Graph Width", 140, 40, 320);

		public LatencyMonitor() {
			super("Latency Monitor", "Latency history graph with min/average/max/jitter statistics from live ping samples.", Category.ADVANCED);
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || graphics == null) {
				return;
			}
			var history = PlayerData.latencyHistory();
			int x = 8;
			int y = graphics.guiHeight() - 70;
			int w = graphWidth.get();
			Ctx.fill(graphics, x, y, x + w + 8, y + 34, 0xB0101016);
			Ctx.drawText(graphics, "Latency", x + 4, y + 2, Theme.accent());
			if (graph.get() && !history.isEmpty()) {
				int gy = y + 14;
				int gh = 16;
				int i = 0;
				int maxSample = Math.max(50, history.stream().mapToInt(Integer::intValue).max().orElse(50));
				for (int sample : history) {
					int px = x + 4 + i;
					if (px >= x + 4 + w) {
						break;
					}
					int hgt = Math.max(1, Math.min(gh, sample * gh / maxSample));
					Ctx.fill(graphics, px, gy + gh - hgt, px + 1, gy + gh, 0xFF55EEFF);
					i++;
				}
			}
			if (stats.get() && !history.isEmpty()) {
				int min = history.stream().mapToInt(Integer::intValue).min().orElse(0);
				int max = history.stream().mapToInt(Integer::intValue).max().orElse(0);
				long sum = 0;
				for (int v : history) {
					sum += v;
				}
				int avg = (int) (sum / history.size());
				String text = "min " + min + "  avg " + avg + "  max " + max + "ms";
				Ctx.drawText(graphics, text, x + w + 4 - textWidth(text), y + 2, 0xFFAAAAAA);
			}
		}
	}

	// =============================================================================
	// 89. Performance Monitor
	// =============================================================================
	public static final class PerformanceMonitor extends Module {
		private final Setting.BoolSetting showTickMs = bool("Show Tick Time", true);
		private final Setting.BoolSetting showEntities = bool("Show Entity Count", true);
		private final Setting.BoolSetting showFps = bool("Show FPS", true);
		private final Setting.BoolSetting warnSlow = bool("Warn When Tick Slow", true);

		private int entityCount;
		private boolean warnedSlow;

		public PerformanceMonitor() {
			super("Performance Monitor", "Client performance readout: tick duration, FPS and rendered entity count with slow-tick warnings.", Category.ADVANCED);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!every(10, 0)) {
				return;
			}
			if (mc != null && mc.level != null) {
				int count = 0;
				for (var e : entities()) {
					count++;
				}
				entityCount = count;
			}
			boolean slow = PlayerData.avgTickMs > 16.0;
			if (warnSlow.get() && slow && !warnedSlow) {
				Notifications.push("Slow client tick: " + Math.round(PlayerData.avgTickMs * 10) / 10.0 + "ms");
			}
			warnedSlow = slow;
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || graphics == null) {
				return;
			}
			List<String> lines = new ArrayList<>();
			if (showFps.get()) {
				lines.add("FPS: " + PlayerData.currentFps);
			}
			if (showTickMs.get()) {
				lines.add("Tick: " + Math.round(PlayerData.avgTickMs * 100) / 100.0 + "ms");
			}
			if (showEntities.get()) {
				lines.add("Entities: " + entityCount);
			}
			if (lines.isEmpty()) {
				return;
			}
			int x = graphics.guiWidth() - 130;
			int y = 210;
			Ctx.fill(graphics, x, y, x + 122, y + lines.size() * 10 + 6, 0xB0101016);
			int line = y + 3;
			for (String text : lines) {
				Ctx.drawText(graphics, text, x + 4, line, PlayerData.avgTickMs > 16 ? 0xFFFFAA22 : 0xFFCCCCCC);
				line += 10;
			}
		}
	}

	// =============================================================================
	// 90. Memory Monitor
	// =============================================================================
	public static final class MemoryMonitor extends Module {
		private final Setting.BoolSetting bars = bool("Show Usage Bars", true);
		private final Setting.BoolSetting numbers = bool("Show MB Numbers", true);
		private final Setting.BoolSetting runGcButton = bool("Run GC Now", false);

		public MemoryMonitor() {
			super("Memory Monitor", "JVM heap usage (used/total/max) with live bars and an optional manual GC trigger.", Category.ADVANCED);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (runGcButton.get()) {
				runGcButton.set(false);
				System.gc();
				PlayerData.logEvent("Manual GC requested from Memory Monitor");
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || graphics == null) {
				return;
			}
			Runtime runtime = Runtime.getRuntime();
			long total = runtime.totalMemory();
			long free = runtime.freeMemory();
			long used = total - free;
			long max = runtime.maxMemory();
			long mb = 1024 * 1024;
			int x = 8;
			int y = graphics.guiHeight() - 120;
			int w = 180;
			Ctx.fill(graphics, x, y, x + w + 8, y + 44, 0xB0101016);
			Ctx.drawText(graphics, "Memory", x + 4, y + 2, Theme.accent());
			if (numbers.get()) {
				Ctx.drawText(graphics, "used " + used / mb + "MB / max " + (max == Long.MAX_VALUE ? "inf" : max / mb + "MB"),
						x + 4, y + 13, 0xFFCCCCCC);
			}
			if (bars.get()) {
				float fracUsed = max == Long.MAX_VALUE ? (float) used / total : (float) used / max;
				float fracTotal = max == Long.MAX_VALUE ? 1.0f : (float) total / max;
				Ctx.fill(graphics, x + 4, y + 24, x + w + 4, y + 29, 0xFF333340);
				Ctx.fill(graphics, x + 4, y + 24, x + 4 + (int) (w * fracTotal), y + 29, 0xFF666677);
				Ctx.fill(graphics, x + 4, y + 24, x + 4 + (int) (w * fracUsed), y + 29, Theme.accent());
				Ctx.drawText(graphics, Math.round(fracUsed * 100) + "% heap", x + 4, y + 32, 0xFFAAAAAA);
			}
		}
	}

	// =============================================================================
	// 91. Configuration Manager
	// =============================================================================
	public static final class ConfigurationManager extends Module {
		private final Setting.BoolSetting saveNow = bool("Save Config Now", false);
		private final Setting.BoolSetting loadNow = bool("Load Config Now", false);
		private final Setting.BoolSetting resetDefaults = bool("Reset All Defaults", false);
		private final Setting.BoolSetting autoSave = bool("Auto-Save Periodically", true);

		public ConfigurationManager() {
			super("Configuration Manager", "Save/load/reset the full Prestige configuration (module states, keybinds, settings, friends, waypoints).", Category.ADVANCED);
		}

		@Override
		public void onTick(Minecraft mc) {
			ModuleManager manager = PrestigeCore.manager();
			if (manager == null) {
				return;
			}
			if (saveNow.get()) {
				saveNow.set(false);
				CommandManager.say(ConfigManager.save(manager) ? "Prestige config saved." : "Config save FAILED.");
			}
			if (loadNow.get()) {
				loadNow.set(false);
				CommandManager.say(ConfigManager.load(manager) ? "Prestige config loaded." : "No config file found.");
			}
			if (resetDefaults.get()) {
				resetDefaults.set(false);
				ConfigManager.resetDefaults(manager);
				CommandManager.say("Prestige defaults restored.");
			}
			if (autoSave.get() && PlayerData.ticks > 0 && PlayerData.ticks % 3600 == 0) {
				ConfigManager.save(manager);
			}
		}
	}

	// =============================================================================
	// 92. Profile Manager
	// =============================================================================
	public static final class ProfileManager extends Module {
		private final Setting.IntSetting slot = int_("Profile Slot", 1, 1, 5);
		private final Setting.BoolSetting saveProfile = bool("Save Profile Now", false);
		private final Setting.BoolSetting loadProfile = bool("Load Profile Now", false);
		private final Setting.BoolSetting showSlots = bool("Show Slots HUD", true);

		private final long[] cachedSizes = new long[6];

		public ProfileManager() {
			super("Profile Manager", "Five named configuration profiles (prestige/profile-N.json) saved/loaded independently from the main config.", Category.ADVANCED);
		}

		@Override
		public void onTick(Minecraft mc) {
			ModuleManager manager = PrestigeCore.manager();
			if (manager == null) {
				return;
			}
			if (every(20, 0)) {
				for (int sIdx = 1; sIdx <= 5; sIdx++) {
					cachedSizes[sIdx] = -1;
					try {
						var file = ConfigManager.profileFile(sIdx);
						if (Files.exists(file)) {
							cachedSizes[sIdx] = Files.size(file) / 1024;
						}
					} catch (Exception ignored) {
					}
				}
			}
			if (saveProfile.get()) {
				saveProfile.set(false);
				CommandManager.say(ConfigManager.saveProfile(manager, slot.get())
						? "Profile " + slot.get() + " saved." : "Profile save FAILED.");
			}
			if (loadProfile.get()) {
				loadProfile.set(false);
				CommandManager.say(ConfigManager.loadProfile(manager, slot.get())
						? "Profile " + slot.get() + " loaded." : "Profile " + slot.get() + " is empty.");
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || graphics == null || !showSlots.get()) {
				return;
			}
			int x = 8;
			int y = 290;
			Ctx.fill(graphics, x, y, x + 150, y + 62, 0xB0101016);
			Ctx.drawText(graphics, "Profiles", x + 4, y + 3, Theme.accent());
			int line = y + 14;
			for (int s = 1; s <= 5; s++) {
				boolean exists = cachedSizes[s] >= 0;
				long sizeKb = Math.max(0, cachedSizes[s]);
				String text = "Slot " + s + ": " + (exists ? sizeKb + "KB" : "empty") + (s == slot.get() ? " <-" : "");
				Ctx.drawText(graphics, text, x + 4, line, s == slot.get() ? 0xFFFFFFFF : 0xFFAAAAAA);
				line += 10;
			}
		}
	}

	// =============================================================================
	// 93. Theme Manager
	// =============================================================================
	public static final class ThemeManager extends Module {
		private final Setting.ChoiceSetting accent = choice("Accent", "Azure", "Prestige", "Crimson", "Azure", "Emerald", "Amber", "Ice", "Rose");
		private final Setting.BoolSetting translucent = bool("Translucent Panels", true);
		private final Setting.IntSetting panelAlpha = int_("Panel Alpha Percent", 70, 20, 100);

		public ThemeManager() {
			super("Theme Manager", "Controls the Prestige accent colour and panel translucency used across the HUD and ClickGUI.", Category.ADVANCED);
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || graphics == null) {
				return;
			}
			int cx = graphics.guiWidth() / 2;
			int y = 8;
			String label = "Theme: " + accent.get();
			Ctx.fill(graphics, cx - 60, y, cx + 60, y + 13, Theme.panelColorWithAlpha());
			Ctx.outline(graphics, cx - 60, y, 120, 13, Theme.accent());
			Ctx.drawCenteredText(graphics, label, cx, y + 3, 0xFFFFFFFF);
		}
	}

	// =============================================================================
	// 94. Notification Manager
	// =============================================================================
	public static final class NotificationManager extends Module {
		private final Setting.IntSetting duration = int_("Duration Seconds", 4, 1, 15);
		private final Setting.IntSetting maxShown = int_("Max Shown", 5, 1, 10);
		private final Setting.BoolSetting testToast = bool("Send Test Toast", false);

		public NotificationManager() {
			super("Notification Manager", "Toast notifications for module toggles, warnings and events (duration/cap configurable).", Category.ADVANCED);
		}

		@Override
		public void onTick(Minecraft mc) {
			while (Notifications.notes().size() > Math.max(1, maxShown.get())) {
				Notifications.notes().pollFirst();
			}
			if (testToast.get()) {
				testToast.set(false);
				Notifications.push("Prestige test notification");
			}
		}
	}

	// =============================================================================
	// 95. Keybind Manager
	// =============================================================================
	public static final class KeybindManager extends Module {
		private final Setting.BoolSetting showHud = bool("Show Binds HUD", true);
		private final Setting.BoolSetting highlightConflicts = bool("Highlight Conflicts", true);
		private final Setting.IntSetting maxShown = int_("Max Shown", 12, 4, 40);

		private final List<Module> cachedBound = new ArrayList<>();
		private final Map<Integer, Integer> cachedCounts = new HashMap<>();

		public KeybindManager() {
			super("Keybind Manager", "Live list of every module keybind with duplicate-conflict highlighting (rebind in the ClickGUI).", Category.ADVANCED);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!every(20, 0)) {
				return;
			}
			ModuleManager manager = PrestigeCore.manager();
			if (manager == null) {
				return;
			}
			cachedBound.clear();
			cachedCounts.clear();
			for (Module m : manager.modules()) {
				if (m.keybind >= 0) {
					cachedBound.add(m);
					cachedCounts.merge(m.keybind, 1, Integer::sum);
				}
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || graphics == null || !showHud.get()) {
				return;
			}
			List<Module> bound = cachedBound;
			Map<Integer, Integer> counts = cachedCounts;
			if (bound.isEmpty()) {
				return;
			}
			int shown = Math.min(maxShown.get(), bound.size());
			int x = graphics.guiWidth() - 200;
			int y = 240;
			Ctx.fill(graphics, x, y, x + 192, y + 14 + shown * 10, 0xB0101016);
			Ctx.drawText(graphics, "Keybinds (" + bound.size() + ")", x + 4, y + 3, Theme.accent());
			int line = y + 15;
			for (int i = 0; i < shown; i++) {
				Module m = bound.get(i);
				boolean conflict = highlightConflicts.get() && counts.getOrDefault(m.keybind, 0) > 1;
				String text = com.prestige.core.Input.keyName(m.keybind) + "  " + m.name;
				Ctx.drawText(graphics, text, x + 4, line, conflict ? 0xFFFF4444 : 0xFFCCCCCC);
				line += 10;
			}
		}
	}

	// =============================================================================
	// 96. Command Manager
	// =============================================================================
	public static final class CommandManagerModule extends Module {
		private final Setting.TextSetting prefix = text("Prefix", ".");
		private final Setting.BoolSetting helpOnEnable = bool("Show Help On Enable", true);
		private final Setting.BoolSetting confirmDangerous = bool("Confirm Dangerous Commands", false);

		public CommandManagerModule() {
			super("Command Manager", "Prestige chat commands (.toggle/.bind/.friend/.waypoint/.preset/.config...) handled locally, never sent to the server.", Category.ADVANCED);
		}

		@Override
		public void onEnable() {
			if (helpOnEnable.get()) {
				CommandManager.say("Prestige commands active. Type " + currentPrefix() + "help for the list.");
			}
		}

		public String currentPrefix() {
			String p = prefix.get().trim();
			return p.isEmpty() ? "." : p;
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || graphics == null) {
				return;
			}
			String text = currentPrefix() + "help  ·  commands active";
			Ctx.drawText(graphics, text, 8, graphics.guiHeight() - 30, withAlpha(Theme.accent(), 160));
		}
	}

	// =============================================================================
	// 97. Event Logger
	// =============================================================================
	public static final class EventLogger extends Module {
		private final Setting.BoolSetting showHud = bool("Show HUD Log", true);
		private final Setting.BoolSetting packetSnapshots = bool("Log Packet Snapshots", false);
		private final Setting.BoolSetting flushToFile = bool("Flush To File", true);
		private final Setting.IntSetting maxLines = int_("HUD Lines", 8, 1, 20);

		private String lastFlushedLine;

		public EventLogger() {
			super("Event Logger", "Rolling event log (toggles, damage, pops, packets) shown in the HUD and flushed to prestige/events.log.", Category.ADVANCED);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (packetSnapshots.get() && every(100, 0)) {
				PlayerData.logEvent("packets/s=" + PlayerData.sentPacketsPerSecond()
						+ " total=" + PlayerData.sentPacketsTotal() + " ping=" + PlayerData.currentPing);
			}
			if (flushToFile.get() && every(60, 0)) {
				var lines = PlayerData.eventLog();
				int start = 0;
				if (lastFlushedLine != null) {
					start = -1;
					for (int i = lines.size() - 1; i >= 0; i--) {
						if (lines.get(i) == lastFlushedLine) {
							start = i + 1;
							break;
						}
					}
					if (start < 0) {
						// Cursor fell off the trimmed log: flush only the tail.
						start = Math.max(0, lines.size() - 50);
					}
				}
				for (int i = start; i < lines.size(); i++) {
					PlayerData.appendToLogFile("events.log", lines.get(i));
					lastFlushedLine = lines.get(i);
				}
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || graphics == null || !showHud.get()) {
				return;
			}
			var lines = PlayerData.eventLog();
			if (lines.isEmpty()) {
				return;
			}
			int shown = Math.min(maxLines.get(), lines.size());
			int x = 8;
			int y = 330;
			int h = shown * 10 + 6;
			Ctx.fill(graphics, x, y, x + 340, y + h, 0xB0101016);
			int line = y + 3;
			for (int i = lines.size() - shown; i < lines.size(); i++) {
				Ctx.drawText(graphics, lines.get(i), x + 4, line, 0xFFAAAAAA);
				line += 10;
			}
		}
	}

	// =============================================================================
	// 98. Crash Diagnostics
	// =============================================================================
	public static final class CrashDiagnostics extends Module {
		private final Setting.BoolSetting writeOnEnable = bool("Write Report On Enable", true);
		private final Setting.BoolSetting showHud = bool("Show Last Crash", true);
		private final Setting.BoolSetting notifyNew = bool("Notify On New Crash", true);

		private String seenCrash = "";

		public CrashDiagnostics() {
			super("Crash Diagnostics", "Captures module/core exceptions into prestige/crash-diagnostics.txt with a live last-crash readout.", Category.ADVANCED);
		}

		@Override
		public void onEnable() {
			seenCrash = PlayerData.lastCrash;
			if (writeOnEnable.get()) {
				ModuleManager manager = PrestigeCore.manager();
				StringBuilder sb = new StringBuilder();
				sb.append("Prestige crash diagnostics report\n");
				sb.append("Java: ").append(System.getProperty("java.version")).append('\n');
				sb.append("OS: ").append(System.getProperty("os.name")).append(' ').append(System.getProperty("os.version")).append('\n');
				sb.append("Max heap MB: ").append(Runtime.getRuntime().maxMemory() / (1024 * 1024)).append('\n');
				sb.append("Crashes this session: ").append(PlayerData.crashCount).append('\n');
				sb.append("Last crash: ").append(PlayerData.lastCrash).append('\n');
				if (manager != null) {
					sb.append("Enabled modules:\n");
					for (Module m : manager.modules()) {
						if (m.enabled) {
							sb.append("  ").append(m.name).append('\n');
						}
					}
				}
				PlayerData.appendToLogFile("crash-status.txt", sb.toString().replace('\n', ';'));
			}
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!PlayerData.lastCrash.equals(seenCrash)) {
				seenCrash = PlayerData.lastCrash;
				if (notifyNew.get() && !seenCrash.isEmpty()) {
					Notifications.push("Crash captured: " + seenCrash);
				}
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || graphics == null || !showHud.get() || PlayerData.lastCrash.isEmpty()) {
				return;
			}
			String text = "Last crash: " + PlayerData.lastCrash;
			if (text.length() > 90) {
				text = text.substring(0, 90) + "...";
			}
			int x = graphics.guiWidth() / 2 - textWidth(text) / 2;
			int y = graphics.guiHeight() - 24;
			Ctx.fill(graphics, x - 5, y - 3, x + textWidth(text) + 5, y + 11, 0xB0AA1122);
			Ctx.drawText(graphics, text, x, y, 0xFFFFCCCC);
		}
	}

	// =============================================================================
	// 99. Module Search
	// =============================================================================
	public static final class ModuleSearch extends Module {
		private final Setting.TextSetting query = text("Query", "");
		private final Setting.BoolSetting showDescription = bool("Show Description", true);
		private final Setting.IntSetting maxResults = int_("Max Results", 10, 1, 30);

		public ModuleSearch() {
			super("Module Search", "Instant search across all 100 modules by name/description/category (edit Query here or with .search).", Category.ADVANCED);
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || graphics == null) {
				return;
			}
			ModuleManager manager = PrestigeCore.manager();
			if (manager == null) {
				return;
			}
			String q = query.get().trim();
			var results = manager.search(q);
			int shown = Math.min(maxResults.get(), results.size());
			int x = 8;
			int y = 368;
			int h = 14 + shown * 10 + (showDescription.get() ? 10 : 0);
			Ctx.fill(graphics, x, y, x + 320, y + h, 0xB0101016);
			Ctx.outline(graphics, x, y, 320, h, Theme.accent());
			Ctx.drawText(graphics, "Search '" + q + "' (" + results.size() + ")", x + 4, y + 3, Theme.accent());
			int line = y + 15;
			for (int i = 0; i < shown; i++) {
				Module m = results.get(i);
				String text = (m.enabled ? "[ON] " : "[off] ") + m.name + "  ·  " + m.category.label
						+ (m.keybind >= 0 ? "  ·  " + com.prestige.core.Input.keyName(m.keybind) : "");
				Ctx.drawText(graphics, text, x + 4, line, m.enabled ? 0xFFFFFFFF : 0xFFAAAAAA);
				line += 10;
			}
			if (showDescription.get() && shown > 0) {
				String desc = results.get(0).description;
				if (desc.length() > 64) {
					desc = desc.substring(0, 64) + "...";
				}
				Ctx.drawText(graphics, desc, x + 4, line, 0xFF888899);
			}
		}
	}

	// =============================================================================
	// 100. Feature Presets
	// =============================================================================
	public static final class FeaturePresets extends Module {
		private final Setting.ChoiceSetting preset = choice("Preset", "PvP", "PvP", "Legit", "Builder", "Miner", "Survival", "All Off");
		private final Setting.BoolSetting apply = bool("Apply Preset", false);

		public FeaturePresets() {
			super("Feature Presets", "One-click curated module sets: PvP, Legit, Builder, Miner, Survival — or everything off.", Category.ADVANCED);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!apply.get()) {
				return;
			}
			apply.set(false);
			applyPreset(preset.get());
		}

		public void applyPreset(String name) {
			ModuleManager manager = PrestigeCore.manager();
			if (manager == null) {
				return;
			}
			Map<String, Boolean> states = new HashMap<>();
			for (Module m : manager.modules()) {
				states.put(m.name, false);
			}
			List<String> enable = switch (name) {
				case "PvP" -> List.of("Auto Totem", "Auto Sword", "Auto Shield", "Auto Gap", "Auto Eat", "Auto Refill",
						"Kill Aura", "Trigger Bot", "Aim Assist", "Target HUD", "Auto Sprint", "Auto Crit",
						"ESP", "Tracers", "Nametags", "Totem Counter", "Crystal Prediction", "Projectile Prediction",
						"Target HUD", "Coordinates HUD", "Direction HUD", "FPS Display", "Ping Display", "Armor HUD");
				case "Legit" -> List.of("Aim Assist", "Target HUD", "Coordinates HUD", "Direction HUD", "FPS Display",
						"Ping Display", "Armor HUD", "Potion HUD", "Durability Monitor", "Session Statistics");
				case "Builder" -> List.of("Scaffold", "Building Assistant", "Schematic Viewer", "Block Overlay",
						"Fast Place", "Waypoints", "World Information", "Block Interaction");
				case "Miner" -> List.of("Auto Mine", "Auto Tool", "Ore Finder", "X-Ray", "Mining Assistant",
						"Fast Break", "Durability Monitor", "Coordinates HUD", "Reach Display");
				case "Survival" -> List.of("Auto Eat", "Auto Gap", "Auto Totem", "Auto Armor", "No Fall", "ESP",
						"Nametags", "Waypoints", "Session Statistics", "World Information");
				default -> List.of();
			};
			for (String moduleName : enable) {
				states.put(moduleName, true);
			}
			manager.applyStates(states);
			// Keep the preset applier itself on so the user can switch again without re-enabling.
			setEnabled(true, false);
			Notifications.push("Preset applied: " + name);
			PlayerData.logEvent("Preset applied: " + name + " (" + enable.size() + " modules)");
			ModuleManager m = PrestigeCore.manager();
			if (m != null) {
				ConfigManager.save(m);
			}
		}
	}
}
