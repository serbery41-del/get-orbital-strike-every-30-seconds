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
		private final Setting.BoolSetting showShare = bool("Show Share Percent", true);
		private final Setting.BoolSetting showGraph = bool("Show Rate Graph", false);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private final java.util.Deque<Integer> ppsHistory = new java.util.ArrayDeque<>();
		private final Map<String, Long> prevSnapshot = new LinkedHashMap<>();
		private int peakPps;
		private int samples;
		private long lastResetTotal;

		public PacketDiagnostics() {
			super("Packet Diagnostics", "Per-type outbound packet counts/rates (fed by the Connection mixin) with top-talkers list, share percentages and rate graph.", Category.ADVANCED);
		}

		@Override
		public void onDisable() {
			ppsHistory.clear();
			prevSnapshot.clear();
			peakPps = 0;
			samples = 0;
		}

		private List<Map.Entry<String, Long>> topEntries() {
			List<Map.Entry<String, Long>> entries = new ArrayList<>(PlayerData.sentPacketCounts.entrySet());
			entries.sort((a, b) -> Long.compare(b.getValue(), a.getValue()));
			return entries;
		}

		private String shareText(long value) {
			long total = PlayerData.sentPacketsTotal();
			if (!showShare.get() || total <= 0) {
				return "";
			}
			double pct = value * 100.0 / total;
			return "  " + String.format("%.1f%%", pct);
		}

		private long deltaFor(String type) {
			Long prev = prevSnapshot.get(type);
			Long now = PlayerData.sentPacketCounts.get(type);
			if (prev == null || now == null) {
				return 0;
			}
			return Math.max(0, now - prev);
		}

		private String topDeltaText(List<Map.Entry<String, Long>> entries) {
			if (entries.isEmpty() || samples < 2) {
				return "-";
			}
			String type = entries.get(0).getKey();
			long delta = deltaFor(type);
			// Snapshots are taken every 10 ticks (0.5s), so per-second = delta * 2.
			return type + " +" + (delta * 2) + "/s";
		}

		private String ratioText(List<Map.Entry<String, Long>> entries) {
			if (entries.size() < 2) {
				return "-";
			}
			long top = entries.get(0).getValue();
			long second = entries.get(1).getValue();
			if (second <= 0) {
				return entries.get(0).getKey() + " only";
			}
			return entries.get(0).getKey() + " x" + String.format("%.1f", (double) top / second) + " vs #2";
		}

		private void sampleRates() {
			int pps = PlayerData.sentPacketsPerSecond();
			ppsHistory.addLast(pps);
			while (ppsHistory.size() > 48) {
				ppsHistory.pollFirst();
			}
			peakPps = Math.max(peakPps, pps);
			prevSnapshot.clear();
			prevSnapshot.putAll(PlayerData.sentPacketCounts);
			samples++;
		}

		private void drawGraph(GuiGraphicsExtractor graphics, int gx, int gy) {
			int gw = 190;
			int gh = 16;
			Ctx.fill(graphics, gx, gy, gx + gw, gy + gh, 0xB0101016);
			int peak = Math.max(1, peakPps);
			int i = 0;
			for (int v : ppsHistory) {
				int bh = Math.max(1, Math.min(gh, (int) ((double) v / peak * gh)));
				Ctx.fill(graphics, gx + i * 4, gy + gh - bh, gx + i * 4 + 3, gy + gh, Theme.accent());
				i++;
				if (i >= 46) {
					break;
				}
			}
		}

		private double avgPps() {
			if (ppsHistory.isEmpty()) {
				return 0;
			}
			long sum = 0;
			for (int v : ppsHistory) {
				sum += v;
			}
			return (double) sum / ppsHistory.size();
		}

		private String sparkText() {
			StringBuilder sb = new StringBuilder();
			int peak = Math.max(1, peakPps);
			String blocks = " \u2581\u2582\u2583\u2584\u2585\u2586\u2587\u2588";
			int skipped = Math.max(0, ppsHistory.size() - 24);
			int i = 0;
			for (int v : ppsHistory) {
				if (i++ < skipped) {
					continue;
				}
				int lvl = (int) Math.round((double) v / peak * 8);
				lvl = Math.max(0, Math.min(8, lvl));
				sb.append(blocks.charAt(lvl));
			}
			return sb.length() == 0 ? "-" : sb.toString();
		}

		private String spanText() {
			int secs = samples / 2;
			return (secs / 60) + ":" + String.format("%02d", secs % 60);
		}

		private boolean showRatioLine(List<Map.Entry<String, Long>> entries) {
			return debugHud.get() && entries.size() > 1;
		}

		@Override
		public void onTick(Minecraft mc) {
			if (reset.get()) {
				reset.set(false);
				PlayerData.resetPacketStats();
				lastResetTotal = PlayerData.sentPacketsTotal();
				peakPps = 0;
				samples = 0;
				ppsHistory.clear();
				prevSnapshot.clear();
				Notifications.push("Packet counters reset");
			}
			if (every(10, 0)) {
				sampleRates();
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || graphics == null) {
				return;
			}
			List<Map.Entry<String, Long>> entries = topEntries();
			List<String> lines = new ArrayList<>();
			for (int i = 0; i < Math.min(topCount.get(), entries.size()); i++) {
				lines.add(entries.get(i).getKey() + "  " + entries.get(i).getValue() + shareText(entries.get(i).getValue()));
			}
			int x = graphics.guiWidth() - 216;
			int y = 90;
			int extra = (showGraph.get() ? 18 : 0) + (debugHud.get() ? 42 : 0);
			if (showShare.get()) {
				extra += 11;
			}
			if (showRatioLine(entries)) {
				extra += 11;
			}
			int h = 14 + lines.size() * 10 + (showTotal.get() ? 10 : 0) + extra;
			Ctx.fill(graphics, x, y, x + 208, y + h, 0xB0101016);
			Ctx.outline(graphics, x, y, 208, h, Theme.accent());
			Ctx.drawText(graphics, "Packets out/s: " + PlayerData.sentPacketsPerSecond(), x + 4, y + 3, Theme.accent());
			int line = y + 15;
			if (showShare.get()) {
				Ctx.drawText(graphics, "Share of all sent  ·  " + entries.size() + " types", x + 4, line, 0xFF666666);
				line += 11;
			}
			for (String text : lines) {
				Ctx.drawText(graphics, text, x + 4, line, 0xFFCCCCCC);
				line += 10;
			}
			if (showTotal.get()) {
				Ctx.drawText(graphics, "Total sent: " + PlayerData.sentPacketsTotal(), x + 4, line, 0xFF999999);
				line += 10;
			}
			if (showGraph.get()) {
				drawGraph(graphics, x + 4, line + 1);
				line += 18;
			}
			if (debugHud.get()) {
				Ctx.drawText(graphics, "Types: " + entries.size() + "  Peak: " + peakPps + " pkt/s", x + 4, line, 0xFF666666);
				line += 10;
				Ctx.drawText(graphics, "Samples: " + samples + " (" + spanText() + ")  SinceReset: " + (PlayerData.sentPacketsTotal() - lastResetTotal), x + 4, line, 0xFF555555);
				line += 10;
				Ctx.drawText(graphics, "Top delta: " + topDeltaText(entries), x + 4, line, 0xFF444444);
				line += 10;
				Ctx.drawText(graphics, "Avg: " + String.format("%.1f", avgPps()) + " pkt/s  " + sparkText(), x + 4, line, 0xFF333333);
				if (showRatioLine(entries)) {
					line += 11;
					Ctx.drawText(graphics, ratioText(entries), x + 4, line, 0xFF333333);
				}
			}
		}
	}


	// =============================================================================
	public static final class NetworkMonitor extends Module {
		private final Setting.BoolSetting showPps = bool("Show Packets Per Second", true);
		private final Setting.BoolSetting showQuality = bool("Show Quality Rating", true);
		private final Setting.BoolSetting showTotals = bool("Show Totals", true);
		private final Setting.BoolSetting showJitter = bool("Show Jitter", true);
		private final Setting.BoolSetting showGraph = bool("Show Ping Graph", false);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private final java.util.Deque<Integer> pingHistory = new java.util.ArrayDeque<>();
		private final Map<String, Integer> bandCounts = new HashMap<>();
		private int prevPing = Integer.MIN_VALUE;
		private int samples;
		private int peakPing = -1;
		private int minPing = -1;

		public NetworkMonitor() {
			super("Network Monitor", "Connection health at a glance: packet rate, ping-derived quality rating with time-in-band, jitter, trend and totals.", Category.ADVANCED);
		}

		@Override
		public void onDisable() {
			pingHistory.clear();
			bandCounts.clear();
			prevPing = Integer.MIN_VALUE;
			samples = 0;
			peakPing = -1;
			minPing = -1;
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

		static int qualityColor(String band) {
			return switch (band) {
				case "Excellent" -> 0xFF44DD66;
				case "Good" -> 0xFF88DD44;
				case "Fair" -> 0xFFFFAA22;
				case "Poor" -> 0xFFFF7733;
				case "Critical" -> 0xFFFF4444;
				default -> 0xFFAAAAAA;
			};
		}

		private String trendText() {
			int now = PlayerData.currentPing;
			if (prevPing == Integer.MIN_VALUE || now < 0 || prevPing < 0) {
				return "—";
			}
			int diff = now - prevPing;
			if (diff <= -5) {
				return "▼ improving";
			}
			if (diff >= 5) {
				return "▲ worsening";
			}
			return "→ steady";
		}

		private String dominantBand() {
			String best = "-";
			int bestCount = -1;
			for (Map.Entry<String, Integer> e : bandCounts.entrySet()) {
				if (e.getValue() > bestCount) {
					bestCount = e.getValue();
					best = e.getKey();
				}
			}
			return best;
		}

		private int bandShare(String band) {
			int total = 0;
			for (int v : bandCounts.values()) {
				total += v;
			}
			if (total <= 0) {
				return 0;
			}
			return (int) Math.round(bandCounts.getOrDefault(band, 0) * 100.0 / total);
		}

		private String spanText() {
			int secs = samples / 2;
			return (secs / 60) + ":" + String.format("%02d", secs % 60);
		}

		private String bandSeqText() {
			StringBuilder sb = new StringBuilder();
			int skipped = Math.max(0, pingHistory.size() - 12);
			int i = 0;
			for (int v : pingHistory) {
				if (i++ < skipped) {
					continue;
				}
				String band = quality(v);
				sb.append(band.charAt(0) == 'E' ? 'E' : band.charAt(0));
			}
			return sb.length() == 0 ? "-" : sb.toString();
		}

		private void sampleNet() {
			int ping = PlayerData.currentPing;
			if (ping >= 0) {
				pingHistory.addLast(ping);
				while (pingHistory.size() > 64) {
					pingHistory.pollFirst();
				}
				bandCounts.merge(quality(ping), 1, Integer::sum);
				peakPing = Math.max(peakPing, ping);
				minPing = minPing < 0 ? ping : Math.min(minPing, ping);
			}
			prevPing = ping;
			samples++;
			if (samples > 0 && samples % 120 == 0 && ping >= 0) {
				PlayerData.logEvent("network trend " + trendText() + " ping " + ping + "ms band " + quality(ping));
			}
		}

		private void drawGraph(GuiGraphicsExtractor graphics, int gx, int gy) {
			int gw = 134;
			int gh = 16;
			Ctx.fill(graphics, gx, gy, gx + gw, gy + gh, 0xB0101016);
			int peak = Math.max(50, peakPing);
			int i = 0;
			for (int v : pingHistory) {
				int bh = Math.max(1, Math.min(gh, v * gh / peak));
				Ctx.fill(graphics, gx + i * 2, gy + gh - bh, gx + i * 2 + 1, gy + gh, qualityColor(quality(v)));
				i++;
				if (i >= 64) {
					break;
				}
			}
		}

		@Override
		public void onTick(Minecraft mc) {
			if (every(10, 0)) {
				sampleNet();
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || graphics == null) {
				return;
			}
			List<String> lines = new ArrayList<>();
			List<Integer> colors = new ArrayList<>();
			if (showPps.get()) {
				lines.add("Out: " + PlayerData.sentPacketsPerSecond() + " pkt/s");
				colors.add(0xFFCCCCCC);
			}
			if (showQuality.get()) {
				String band = quality(PlayerData.currentPing);
				lines.add("Quality: " + band + " " + trendText());
				colors.add(qualityColor(band));
			}
			if (showJitter.get()) {
				lines.add("Jitter: ±" + PlayerData.latencyJitter() + "ms");
				colors.add(0xFFCCCCCC);
			}
			if (showTotals.get()) {
				lines.add("Sent total: " + PlayerData.sentPacketsTotal());
				colors.add(0xFF999999);
				lines.add("Ping: " + (PlayerData.currentPing < 0 ? "--" : PlayerData.currentPing + "ms"));
				colors.add(0xFF999999);
			}
			if (lines.isEmpty()) {
				return;
			}
			int x = graphics.guiWidth() - 150;
			int y = 170;
			int extra = (showGraph.get() ? 18 : 0) + (debugHud.get() ? 42 : 0);
			int h = lines.size() * 10 + 6 + extra;
			Ctx.fill(graphics, x, y, x + 142, y + h, 0xB0101016);
			Ctx.outline(graphics, x, y, 142, h, Theme.accent());
			int line = y + 3;
			for (int i = 0; i < lines.size(); i++) {
				Ctx.drawText(graphics, lines.get(i), x + 4, line, colors.get(i));
				line += 10;
			}
			if (showGraph.get()) {
				drawGraph(graphics, x + 4, line + 1);
				line += 18;
			}
			if (debugHud.get()) {
				Ctx.drawText(graphics, "Samples: " + samples + "  Span " + spanText() + "  Peak: " + (peakPing < 0 ? "-" : peakPing + "ms"), x + 4, line, 0xFF666666);
				line += 10;
				Ctx.drawText(graphics, "Min: " + (minPing < 0 ? "-" : minPing + "ms") + "  Exc x" + bandCounts.getOrDefault("Excellent", 0)
						+ "  Good x" + bandCounts.getOrDefault("Good", 0) + "  Fair x" + bandCounts.getOrDefault("Fair", 0), x + 4, line, 0xFF555555);
				line += 10;
				String dominant = dominantBand();
				Ctx.drawText(graphics, "Dominant: " + dominant + " (" + bandShare(dominant) + "%)  Poor+ x"
						+ (bandCounts.getOrDefault("Poor", 0) + bandCounts.getOrDefault("Critical", 0)), x + 4, line, 0xFF444444);
				line += 10;
				Ctx.drawText(graphics, "Band seq: " + bandSeqText() + "  (E/G/F/P/C)", x + 4, line, 0xFF333333);
			}
		}
	}


	// =============================================================================
	public static final class LatencyMonitor extends Module {
		private final Setting.BoolSetting graph = bool("Show Graph", true);
		private final Setting.BoolSetting stats = bool("Show Min/Avg/Max", true);
		private final Setting.IntSetting graphWidth = int_("Graph Width", 140, 40, 320);
		private final Setting.IntSetting warnMs = int_("Warn Above Ms", 180, 40, 1000);
		private final Setting.IntSetting graphHeight = int_("Graph Height", 16, 8, 48);
		private final Setting.BoolSetting showBand = bool("Show Quality Band", true);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private int lastSpikes;
		private int lastMissing;
		private int lastMin;
		private int lastMax;
		private int lastAvg;
		private int lastP95;
		private int lastStd;

		public LatencyMonitor() {
			super("Latency Monitor", "Latency history graph with min/average/max/p95/jitter statistics, spike counting and quality band from live ping samples.", Category.ADVANCED);
		}

		@Override
		public void onDisable() {
			lastSpikes = 0;
			lastMissing = 0;
			lastMin = 0;
			lastMax = 0;
			lastAvg = 0;
			lastP95 = 0;
			lastStd = 0;
		}

		private void analyze(java.util.List<Integer> history) {
			lastSpikes = 0;
			lastMissing = 0;
			if (history.isEmpty()) {
				lastMin = 0;
				lastMax = 0;
				lastAvg = 0;
				lastP95 = 0;
				lastStd = 0;
				return;
			}
			lastMin = Integer.MAX_VALUE;
			lastMax = 0;
			long sum = 0;
			int valid = 0;
			for (int v : history) {
				if (v < 0) {
					lastMissing++;
					continue;
				}
				valid++;
				if (v > warnMs.get()) {
					lastSpikes++;
				}
				lastMin = Math.min(lastMin, v);
				lastMax = Math.max(lastMax, v);
				sum += v;
			}
			if (valid == 0) {
				lastMin = 0;
				lastMax = 0;
				lastAvg = 0;
				lastP95 = 0;
				lastStd = 0;
				return;
			}
			lastAvg = (int) (sum / valid);
			java.util.List<Integer> sorted = new ArrayList<>();
			for (int v : history) {
				if (v >= 0) {
					sorted.add(v);
				}
			}
			java.util.Collections.sort(sorted);
			int p95idx = Math.min(sorted.size() - 1, (int) Math.ceil(sorted.size() * 0.95) - 1);
			lastP95 = sorted.get(Math.max(0, p95idx));
			double varSum = 0;
			for (int v : sorted) {
				double d = v - lastAvg;
				varSum += d * d;
			}
			lastStd = (int) Math.round(Math.sqrt(varSum / sorted.size()));
		}

		private String bandText() {
			return NetworkMonitor.quality(PlayerData.currentPing);
		}

		private int spikeShare(java.util.List<Integer> history) {
			if (history.isEmpty()) {
				return 0;
			}
			return (int) Math.round(lastSpikes * 100.0 / history.size());
		}

		private int medianOf(java.util.List<Integer> history) {
			java.util.List<Integer> sorted = new ArrayList<>();
			for (int v : history) {
				if (v >= 0) {
					sorted.add(v);
				}
			}
			if (sorted.isEmpty()) {
				return 0;
			}
			java.util.Collections.sort(sorted);
			return sorted.get(sorted.size() / 2);
		}

		private String recentTrendText(java.util.List<Integer> history) {
			java.util.List<Integer> valid = new ArrayList<>();
			for (int v : history) {
				if (v >= 0) {
					valid.add(v);
				}
			}
			if (valid.size() < 4) {
				return "n/a";
			}
			int half = valid.size() / 2;
			long a = 0;
			long b = 0;
			for (int i = 0; i < half; i++) {
				a += valid.get(i);
			}
			for (int i = half; i < valid.size(); i++) {
				b += valid.get(i);
			}
			double avgA = (double) a / half;
			double avgB = (double) b / (valid.size() - half);
			if (avgB > avgA + 10) {
				return "rising";
			}
			if (avgB < avgA - 10) {
				return "falling";
			}
			return "stable";
		}

		private int worstRecent(java.util.List<Integer> history) {
			int worst = 0;
			int from = Math.max(0, history.size() - 10);
			for (int i = from; i < history.size(); i++) {
				worst = Math.max(worst, history.get(i));
			}
			return worst;
		}

		private String lastSamplesText(java.util.List<Integer> history) {
			StringBuilder sb = new StringBuilder("Last: ");
			int from = Math.max(0, history.size() - 8);
			for (int i = from; i < history.size(); i++) {
				if (i > from) {
					sb.append(", ");
				}
				int v = history.get(i);
				sb.append(v < 0 ? "--" : v);
			}
			return sb.toString();
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || graphics == null) {
				return;
			}
			var history = PlayerData.latencyHistory();
			analyze(history);
			int x = 8;
			int y = graphics.guiHeight() - 80 - (debugHud.get() ? 31 : 0);
			int w = graphWidth.get();
			int gh = graphHeight.get();
			int panelH = (showBand.get() ? 11 : 0) + (debugHud.get() ? 42 : 0) + (gh - 16) + 67;
			Ctx.fill(graphics, x, y, x + w + 8, y + panelH, 0xB0101016);
			Ctx.outline(graphics, x, y, w + 8, panelH, Theme.accent());
			Ctx.drawText(graphics, "Latency", x + 4, y + 2, Theme.accent());
			if (graph.get() && !history.isEmpty()) {
				int gy = y + 14;
				int i = 0;
				int maxSample = Math.max(50, history.stream().mapToInt(Integer::intValue).max().orElse(50));
				// Warn threshold reference line.
				int warnY = gy + gh - Math.max(1, Math.min(gh, warnMs.get() * gh / maxSample));
				Ctx.fill(graphics, x + 4, warnY, x + 4 + w, warnY, 0xFFAA3333);
				for (int sample : history) {
					int px = x + 4 + i;
					if (px >= x + 4 + w) {
						break;
					}
					int hgt = Math.max(1, Math.min(gh, sample * gh / maxSample));
					int color = sample > warnMs.get() ? 0xFFFF4444 : sample < 0 ? 0xFF555555 : 0xFF55EEFF;
					Ctx.fill(graphics, px, gy + gh - hgt, px + 1, gy + gh, color);
					i++;
				}
			}
			if (stats.get() && !history.isEmpty()) {
				String text = "min " + lastMin + "  avg " + lastAvg + "  max " + lastMax + "ms";
				Ctx.drawText(graphics, text, x + w + 4 - textWidth(text), y + 2, 0xFFAAAAAA);
			}
			int line = y + 24 + (gh - 16);
			if (showBand.get()) {
				String band = bandText();
				Ctx.drawText(graphics, "Band: " + band, x + 4, line, NetworkMonitor.qualityColor(band));
				Ctx.drawText(graphics, "p95 " + lastP95 + "ms  std ±" + lastStd, x + w + 4 - textWidth("p95 " + lastP95 + "ms  std ±" + lastStd), line, 0xFF999999);
				line += 11;
			}
			Ctx.drawText(graphics, "Warn >" + warnMs.get() + "ms  Spikes: " + lastSpikes + " (" + spikeShare(history) + "%)", x + 4, line, lastSpikes > 0 ? 0xFFFFAA22 : 0xFF888888);
			line += 11;
			Ctx.drawText(graphics, "Now: " + (PlayerData.currentPing < 0 ? "--" : PlayerData.currentPing + "ms") + "  " + lastSamplesText(history), x + 4, line, 0xFFAAAAAA);
			line += 11;
			Ctx.drawText(graphics, "Median " + medianOf(history) + "ms  Worst10 " + worstRecent(history) + "ms  Trend: " + recentTrendText(history), x + 4, line, 0xFF999999);
			line += 11;
			if (debugHud.get()) {
				Ctx.drawText(graphics, "Samples: " + history.size() + "  Spikes(>" + warnMs.get() + "): " + lastSpikes
						+ "  Missing: " + lastMissing + "  Jitter ±" + PlayerData.latencyJitter(), x + 4, line, 0xFF666666);
				line += 10;
				Ctx.drawText(graphics, "Graph " + w + "x" + gh + "  Min " + lastMin + "  Max " + lastMax + "  Avg " + lastAvg, x + 4, line, 0xFF555555);
				line += 10;
				Ctx.drawText(graphics, "p95 " + lastP95 + "ms  std " + lastStd + "ms  spikeShare " + spikeShare(history) + "%", x + 4, line, 0xFF444444);
				line += 10;
				Ctx.drawText(graphics, "Median " + medianOf(history) + "ms  Range " + (lastMax - lastMin) + "ms  Trend " + recentTrendText(history), x + 4, line, 0xFF333333);
			}
		}
	}


	// =============================================================================
	public static final class PerformanceMonitor extends Module {
		private final Setting.BoolSetting showTickMs = bool("Show Tick Time", true);
		private final Setting.BoolSetting showEntities = bool("Show Entity Count", true);
		private final Setting.BoolSetting showFps = bool("Show FPS", true);
		private final Setting.BoolSetting warnSlow = bool("Warn When Tick Slow", true);
		private final Setting.DoubleSetting warnThresholdMs = dbl("Warn Above Tick Ms", 16.0, 8.0, 50.0, 1.0);
		private final Setting.BoolSetting showGraph = bool("Show Tick Graph", false);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private int entityCount;
		private int itemCount;
		private boolean warnedSlow;
		private final java.util.Deque<Integer> entHistory = new java.util.ArrayDeque<>();
		private final java.util.Deque<Double> tickHistory = new java.util.ArrayDeque<>();
		private int peakEntities;
		private double peakTickMs;
		private int slowWarnings;
		private int fpsMin = -1;
		private int fpsMax;
		private int samples;
		private double tickSum;
		private int tickSamples;

		public PerformanceMonitor() {
			super("Performance Monitor", "Client performance readout: tick duration, FPS and rendered entity count with slow-tick warnings and history graph.", Category.ADVANCED);
		}

		@Override
		public void onDisable() {
			entHistory.clear();
			tickHistory.clear();
			peakEntities = 0;
			peakTickMs = 0;
			slowWarnings = 0;
			fpsMin = -1;
			fpsMax = 0;
			samples = 0;
			tickSum = 0;
			tickSamples = 0;
			warnedSlow = false;
		}

		private void samplePerf(Minecraft mc) {
			if (mc != null && mc.level != null) {
				int count = 0;
				int items = 0;
				for (var e : entities()) {
					count++;
					String path = entityTypePath(e);
					if (path != null && path.contains("item")) {
						items++;
					}
				}
				entityCount = count;
				itemCount = items;
			}
			entHistory.addLast(entityCount);
			while (entHistory.size() > 48) {
				entHistory.pollFirst();
			}
			tickHistory.addLast(PlayerData.avgTickMs);
			while (tickHistory.size() > 48) {
				tickHistory.pollFirst();
			}
			peakEntities = Math.max(peakEntities, entityCount);
			peakTickMs = Math.max(peakTickMs, PlayerData.avgTickMs);
			tickSum += PlayerData.avgTickMs;
			tickSamples++;
			int fps = PlayerData.currentFps;
			if (fps > 0) {
				fpsMin = fpsMin < 0 ? fps : Math.min(fpsMin, fps);
				fpsMax = Math.max(fpsMax, fps);
			}
			samples++;
			boolean slow = PlayerData.avgTickMs > warnThresholdMs.get();
			if (warnSlow.get() && slow && !warnedSlow) {
				slowWarnings++;
				Notifications.push("Slow client tick: " + Math.round(PlayerData.avgTickMs * 10) / 10.0 + "ms");
			}
			warnedSlow = slow;
		}

		private String kindText() {
			int others = Math.max(0, entityCount - itemCount);
			return "Items " + itemCount + " · Other " + others;
		}

		private String fpsRangeText() {
			if (fpsMin < 0) {
				return "FPS -";
			}
			return "FPS " + fpsMin + "-" + fpsMax;
		}

		private String sessionAvgText() {
			if (tickSamples <= 0) {
				return "-";
			}
			return String.format("%.2fms", tickSum / tickSamples);
		}

		private String entSparkText() {
			StringBuilder sb = new StringBuilder();
			int peak = Math.max(1, peakEntities);
			String blocks = " \u2581\u2582\u2583\u2584\u2585\u2586\u2587\u2588";
			int skipped = Math.max(0, entHistory.size() - 16);
			int i = 0;
			for (int v : entHistory) {
				if (i++ < skipped) {
					continue;
				}
				int lvl = (int) Math.round((double) v / peak * 8);
				lvl = Math.max(0, Math.min(8, lvl));
				sb.append(blocks.charAt(lvl));
			}
			return sb.length() == 0 ? "-" : sb.toString();
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!every(10, 0)) {
				return;
			}
			samplePerf(mc);
		}

		private String tickAboveShareText() {
			if (tickHistory.isEmpty()) {
				return "SlowShare -";
			}
			int slow = 0;
			for (double v : tickHistory) {
				if (v > warnThresholdMs.get()) {
					slow++;
				}
			}
			int pct = (int) Math.round(slow * 100.0 / tickHistory.size());
			return "SlowShare " + pct + "%";
		}

		private String avgEntitiesText() {
			if (entHistory.isEmpty()) {
				return "AvgEnt -";
			}
			long sum = 0;
			for (int v : entHistory) {
				sum += v;
			}
			return "AvgEnt " + (sum / entHistory.size());
		}

		private void drawGraph(GuiGraphicsExtractor graphics, int gx, int gy) {
			int gw = 114;
			int gh = 16;
			Ctx.fill(graphics, gx, gy, gx + gw, gy + gh, 0xB0101016);
			double peak = Math.max(1.0, peakTickMs);
			int warnY = (int) (gy + gh - Math.min(gh, warnThresholdMs.get() / peak * gh));
			Ctx.fill(graphics, gx, warnY, gx + gw, warnY, 0xFFAA3333);
			int i = 0;
			for (double v : tickHistory) {
				int bh = Math.max(1, Math.min(gh, (int) (v / peak * gh)));
				Ctx.fill(graphics, gx + i * 2, gy + gh - bh, gx + i * 2 + 1, gy + gh, Theme.accent());
				i++;
				if (i >= 56) {
					break;
				}
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || graphics == null) {
				return;
			}
			boolean slowNow = PlayerData.avgTickMs > warnThresholdMs.get();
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
			int x = graphics.guiWidth() - 134;
			int y = 210;
			int extra = (showGraph.get() ? 18 : 0) + (debugHud.get() ? 55 : 0);
			int h = lines.size() * 10 + 6 + extra;
			Ctx.fill(graphics, x, y, x + 126, y + h, 0xB0101016);
			Ctx.outline(graphics, x, y, 126, h, slowNow ? 0xFFFFAA22 : Theme.accent());
			int line = y + 3;
			for (String text : lines) {
				Ctx.drawText(graphics, text, x + 4, line, slowNow ? 0xFFFFAA22 : 0xFFCCCCCC);
				line += 10;
			}
			if (showGraph.get()) {
				drawGraph(graphics, x + 4, line + 1);
				line += 18;
			}
			if (debugHud.get()) {
				Ctx.drawText(graphics, "PeakEnt: " + peakEntities + "  " + kindText(), x + 4, line, 0xFF666666);
				line += 10;
				Ctx.drawText(graphics, "PeakTick: " + Math.round(peakTickMs * 10) / 10.0 + "ms  Avg: " + sessionAvgText(), x + 4, line, 0xFF555555);
				line += 10;
				Ctx.drawText(graphics, "Warns: " + slowWarnings + "  " + fpsRangeText() + "  Smp: " + samples, x + 4, line, 0xFF444444);
				line += 10;
				Ctx.drawText(graphics, entSparkText(), x + 4, line, 0xFF333333);
				line += 10;
				Ctx.drawText(graphics, tickAboveShareText() + "  " + avgEntitiesText() + "  Now " + entityCount, x + 4, line, 0xFF222222);
			}
		}
	}


	// =============================================================================
	public static final class MemoryMonitor extends Module {
		private final Setting.BoolSetting bars = bool("Show Usage Bars", true);
		private final Setting.BoolSetting numbers = bool("Show MB Numbers", true);
		private final Setting.BoolSetting runGcButton = bool("Run GC Now", false);
		private final Setting.IntSetting autoGcPct = int_("Auto GC Above Heap % (0=off)", 0, 0, 100);
		private final Setting.BoolSetting showGraph = bool("Show Usage Graph", false);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private final java.util.Deque<Double> usedHistory = new java.util.ArrayDeque<>();
		private long peakUsedMb;
		private int gcCount;
		private long lastGcFreedMb;
		private long totalFreedMb;
		private int samples;
		private int lastGcTick = -1;

		public MemoryMonitor() {
			super("Memory Monitor", "JVM heap usage (used/total/max) with live bars, usage history graph, manual/auto GC and freed-memory tracking.", Category.ADVANCED);
		}

		@Override
		public void onDisable() {
			usedHistory.clear();
			peakUsedMb = 0;
			gcCount = 0;
			lastGcFreedMb = 0;
			totalFreedMb = 0;
			samples = 0;
			lastGcTick = -1;
		}

		private long usedBytes() {
			Runtime runtime = Runtime.getRuntime();
			return runtime.totalMemory() - runtime.freeMemory();
		}

		private double heapFrac() {
			Runtime runtime = Runtime.getRuntime();
			long max = runtime.maxMemory();
			long used = usedBytes();
			return max == Long.MAX_VALUE ? 0 : (double) used / max;
		}

		private void runGc(String reason) {
			long before = usedBytes();
			System.gc();
			long after = usedBytes();
			long freed = Math.max(0, (before - after) / (1024 * 1024));
			gcCount++;
			lastGcFreedMb = freed;
			totalFreedMb += freed;
			lastGcTick = tickCount;
			PlayerData.logEvent("GC (" + reason + ") freed ~" + freed + "MB");
		}

		private String gcAgoText() {
			if (lastGcTick < 0) {
				return "never";
			}
			int secs = Math.max(0, (tickCount - lastGcTick) / 20);
			return secs < 2 ? "just now" : secs + "s ago";
		}

		private String gcSummaryText() {
			return "GCs " + gcCount + " · last ~" + lastGcFreedMb + "MB (" + gcAgoText() + ") · total ~" + totalFreedMb + "MB";
		}

		private String committedText() {
			Runtime runtime = Runtime.getRuntime();
			long totalMb = runtime.totalMemory() / (1024 * 1024);
			long freeMb = runtime.freeMemory() / (1024 * 1024);
			return "Committed " + totalMb + "MB · Free in heap " + freeMb + "MB";
		}

		private String peakShareText() {
			Runtime runtime = Runtime.getRuntime();
			long max = runtime.maxMemory();
			if (max == Long.MAX_VALUE) {
				return "Peak " + peakUsedMb + "MB of unbounded heap";
			}
			int pct = (int) Math.round(peakUsedMb * 100.0 / (max / (1024 * 1024)));
			return "Peak " + peakUsedMb + "MB (" + pct + "% of max)";
		}

		private String histAvgText() {
			if (usedHistory.isEmpty()) {
				return "AvgHeap -";
			}
			double sum = 0;
			for (double v : usedHistory) {
				sum += v;
			}
			return "AvgHeap " + Math.round(sum / usedHistory.size() * 100) + "%";
		}

		private String freeText() {
			Runtime runtime = Runtime.getRuntime();
			long freeMb = runtime.freeMemory() / (1024 * 1024);
			long totalMb = runtime.totalMemory() / (1024 * 1024);
			return "Free " + freeMb + "/" + totalMb + "MB";
		}

		private String autoGcStateText() {
			int pct = autoGcPct.get();
			if (pct <= 0) {
				return "AutoGC off";
			}
			int now = (int) Math.round(heapFrac() * 100);
			if (now >= pct) {
				return "AutoGC ARMED " + now + "%>=" + pct + "%";
			}
			return "AutoGC at " + pct + "% (now " + now + "%)";
		}

		private void sampleMemory() {
			double frac = heapFrac();
			usedHistory.addLast(frac);
			while (usedHistory.size() > 56) {
				usedHistory.pollFirst();
			}
			long usedMb = usedBytes() / (1024 * 1024);
			peakUsedMb = Math.max(peakUsedMb, usedMb);
			samples++;
			int threshold = autoGcPct.get();
			if (threshold > 0 && frac * 100.0 >= threshold) {
				runGc("auto @" + Math.round(frac * 100) + "%");
			}
		}

		@Override
		public void onTick(Minecraft mc) {
			if (runGcButton.get()) {
				runGcButton.set(false);
				runGc("manual");
			}
			if (every(20, 0)) {
				sampleMemory();
			}
		}

		private void drawGraph(GuiGraphicsExtractor graphics, int gx, int gy) {
			int gw = 172;
			int gh = 16;
			Ctx.fill(graphics, gx, gy, gx + gw, gy + gh, 0xB0101016);
			int i = 0;
			for (double v : usedHistory) {
				int bh = Math.max(1, Math.min(gh, (int) (v * gh)));
				Ctx.fill(graphics, gx + i * 3, gy + gh - bh, gx + i * 3 + 2, gy + gh, Theme.accent());
				i++;
				if (i >= 56) {
					break;
				}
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
			int w = 190;
			int extra = (showGraph.get() ? 18 : 0) + (debugHud.get() ? 66 : 0);
			Ctx.fill(graphics, x, y, x + w + 8, y + 44 + extra, 0xB0101016);
			Ctx.outline(graphics, x, y, w + 8, 44 + extra, Theme.accent());
			Ctx.drawText(graphics, "Memory", x + 4, y + 2, Theme.accent());
			int line = y + 13;
			if (numbers.get()) {
				Ctx.drawText(graphics, "used " + used / mb + "MB / max " + (max == Long.MAX_VALUE ? "inf" : max / mb + "MB"),
						x + 4, line, 0xFFCCCCCC);
			}
			line += 11;
			if (bars.get()) {
				float fracUsed = max == Long.MAX_VALUE ? (float) used / total : (float) used / max;
				float fracTotal = max == Long.MAX_VALUE ? 1.0f : (float) total / max;
				Ctx.fill(graphics, x + 4, line + 11, x + w + 4, line + 16, 0xFF333340);
				Ctx.fill(graphics, x + 4, line + 11, x + 4 + (int) (w * fracTotal), line + 16, 0xFF666677);
				Ctx.fill(graphics, x + 4, line + 11, x + 4 + (int) (w * fracUsed), line + 16, Theme.accent());
				Ctx.drawText(graphics, Math.round(fracUsed * 100) + "% heap  ·  " + peakShareText(), x + 4, line + 19, 0xFFAAAAAA);
				line += 30;
			}
			if (showGraph.get()) {
				drawGraph(graphics, x + 4, line + 1);
				line += 18;
			}
			if (debugHud.get()) {
				Ctx.drawText(graphics, gcSummaryText(), x + 4, line, 0xFF666666);
				line += 10;
				Ctx.drawText(graphics, "Samples: " + samples + "  AutoGC: " + (autoGcPct.get() <= 0 ? "off" : autoGcPct.get() + "%") + "  Peak: " + peakUsedMb + "MB", x + 4, line, 0xFF555555);
				line += 10;
				Ctx.drawText(graphics, committedText() + "  Heap: " + Math.round(heapFrac() * 100) + "%", x + 4, line, 0xFF444444);
				line += 10;
				Ctx.drawText(graphics, "Hist: " + usedHistory.size() + " samples · last GC " + gcAgoText(), x + 4, line, 0xFF333333);
				line += 10;
				Ctx.drawText(graphics, histAvgText() + "  " + freeText() + "  Peak " + peakUsedMb + "MB", x + 4, line, 0xFF222222);
				line += 10;
				Ctx.drawText(graphics, autoGcStateText() + "  Hist " + usedHistory.size(), x + 4, line, 0xFF111111);
			}
		}
	}


	// =============================================================================
	public static final class ConfigurationManager extends Module {
		private final Setting.BoolSetting saveNow = bool("Save Config Now", false);
		private final Setting.BoolSetting loadNow = bool("Load Config Now", false);
		private final Setting.BoolSetting resetDefaults = bool("Reset All Defaults", false);
		private final Setting.BoolSetting autoSave = bool("Auto-Save Periodically", true);
		private final Setting.BoolSetting showPanel = bool("Show Status Panel", true);
		private final Setting.IntSetting autoSaveMinutes = int_("Auto-Save Interval Minutes", 3, 1, 15);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private int saves;
		private int loads;
		private int resets;
		private String lastAction = "-";
		private int lastActionTick = -1;
		private final java.util.Deque<String> actionHistory = new java.util.ArrayDeque<>();

		public ConfigurationManager() {
			super("Configuration Manager", "Save/load/reset the full Prestige configuration (module states, keybinds, settings, friends, waypoints) with a live status panel.", Category.ADVANCED);
		}

		@Override
		public void onDisable() {
			actionHistory.clear();
		}

		private void note(String action) {
			lastAction = action;
			lastActionTick = tickCount;
			actionHistory.addLast(action);
			while (actionHistory.size() > 4) {
				actionHistory.pollFirst();
			}
		}

		private boolean doSave(ModuleManager manager) {
			boolean ok = ConfigManager.save(manager);
			saves++;
			note(ok ? "saved" : "SAVE FAILED");
			return ok;
		}

		private boolean doLoad(ModuleManager manager) {
			boolean ok = ConfigManager.load(manager);
			loads++;
			note(ok ? "loaded" : "no config file");
			return ok;
		}

		private void doReset(ModuleManager manager) {
			ConfigManager.resetDefaults(manager);
			resets++;
			note("defaults restored");
		}

		private int autoSaveIntervalTicks() {
			return Math.max(1200, autoSaveMinutes.get() * 1200);
		}

		private String countdownText() {
			if (!autoSave.get()) {
				return "auto-save off";
			}
			int interval = autoSaveIntervalTicks();
			long ticks = PlayerData.ticks;
			if (ticks <= 0) {
				return "auto-save armed";
			}
			int remain = interval - (int) (ticks % interval);
			if (remain <= 0) {
				remain = interval;
			}
			int secs = remain / 20;
			return "next auto-save in " + (secs / 60) + ":" + String.format("%02d", secs % 60);
		}

		private String agoText() {
			if (lastActionTick < 0) {
				return "never";
			}
			int secs = Math.max(0, (tickCount - lastActionTick) / 20);
			return secs < 2 ? "just now" : secs + "s ago";
		}

		private java.util.List<java.nio.file.Path> configFiles() {
			try {
				var dir = ConfigManager.configDir();
				if (dir == null || !Files.isDirectory(dir)) {
					return new ArrayList<>();
				}
				try (var stream = Files.list(dir)) {
					return stream.toList();
				}
			} catch (Exception e) {
				return new ArrayList<>();
			}
		}

		private String configSizeText() {
			java.util.List<java.nio.file.Path> files = configFiles();
			if (files.isEmpty()) {
				return "-";
			}
			long total = 0;
			for (var path : files) {
				try {
					total += Files.size(path);
				} catch (Exception ignored) {
				}
			}
			return (total / 1024) + "KB · " + files.size() + " files";
		}

		private String fileListText() {
			java.util.List<java.nio.file.Path> files = configFiles();
			StringBuilder sb = new StringBuilder();
			for (var path : files) {
				if (sb.length() > 0) {
					sb.append(", ");
				}
				sb.append(path.getFileName());
				if (sb.length() > 52) {
					sb.append("...");
					break;
				}
			}
			return sb.length() == 0 ? "-" : sb.toString();
		}

		private String historyText() {
			StringBuilder sb = new StringBuilder();
			for (String action : actionHistory) {
				if (sb.length() > 0) {
					sb.append(" · ");
				}
				sb.append(action);
			}
			return sb.length() == 0 ? "-" : sb.toString();
		}

		private String intervalText() {
			if (!autoSave.get()) {
				return "manual only";
			}
			return "every " + autoSaveMinutes.get() + " min";
		}

		private int totalActions() {
			return saves + loads + resets;
		}

		@Override
		public void onTick(Minecraft mc) {
			ModuleManager manager = PrestigeCore.manager();
			if (manager == null) {
				return;
			}
			if (saveNow.get()) {
				saveNow.set(false);
				CommandManager.say(doSave(manager) ? "Prestige config saved." : "Config save FAILED.");
			}
			if (loadNow.get()) {
				loadNow.set(false);
				CommandManager.say(doLoad(manager) ? "Prestige config loaded." : "No config file found.");
			}
			if (resetDefaults.get()) {
				resetDefaults.set(false);
				doReset(manager);
				CommandManager.say("Prestige defaults restored.");
			}
			if (autoSave.get() && PlayerData.ticks > 0 && PlayerData.ticks % autoSaveIntervalTicks() == 0) {
				doSave(manager);
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || graphics == null || !showPanel.get()) {
				return;
			}
			int x = 8;
			int y = graphics.guiHeight() - 118;
			int w = 216;
			int h = 88 + (debugHud.get() ? 22 : 0);
			Ctx.fill(graphics, x, y, x + w, y + h, 0xB0101016);
			Ctx.outline(graphics, x, y, w, h, Theme.accent());
			Ctx.drawText(graphics, "Config", x + 4, y + 3, Theme.accent());
			int line = y + 15;
			Ctx.drawText(graphics, "Saves " + saves + " · Loads " + loads + " · Resets " + resets, x + 4, line, 0xFFCCCCCC);
			line += 11;
			Ctx.drawText(graphics, "Last: " + lastAction + " (" + agoText() + ")", x + 4, line, 0xFFAAAAAA);
			line += 11;
			Ctx.drawText(graphics, countdownText(), x + 4, line, 0xFF888888);
			line += 11;
			Ctx.drawText(graphics, configSizeText() + "  ·  " + (autoSave.get() ? "auto on" : "auto off"), x + 4, line, 0xFF666666);
			line += 11;
			Ctx.drawText(graphics, "Actions: " + totalActions() + "  ·  Interval: " + autoSaveMinutes.get() + " min", x + 4, line, 0xFF555555);
			line += 11;
			Ctx.drawText(graphics, historyText(), x + 4, line, 0xFF444444);
			if (debugHud.get()) {
				line += 11;
				Ctx.drawText(graphics, fileListText(), x + 4, line, 0xFF333333);
				line += 10;
				Ctx.drawText(graphics, "History: " + actionHistory.size() + " · actions " + totalActions() + " · " + intervalText(), x + 4, line, 0xFF222222);
			}
		}
	}


	// =============================================================================
	public static final class ProfileManager extends Module {
		private final Setting.IntSetting slot = int_("Profile Slot", 1, 1, 5);
		private final Setting.BoolSetting saveProfile = bool("Save Profile Now", false);
		private final Setting.BoolSetting loadProfile = bool("Load Profile Now", false);
		private final Setting.BoolSetting showSlots = bool("Show Slots HUD", true);
		private final Setting.BoolSetting showModified = bool("Show Modified Times", false);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private final long[] cachedSizes = new long[6];
		private final long[] cachedModified = new long[6];
		private String lastAction = "-";
		private int lastActionTick = -1;
		private int refreshCount;
		private int saves;
		private int loads;

		public ProfileManager() {
			super("Profile Manager", "Five named configuration profiles (prestige/profile-N.json) saved/loaded independently from the main config, with slot sizes and modified times.", Category.ADVANCED);
		}

		@Override
		public void onDisable() {
			refreshCount = 0;
		}

		private void note(String action) {
			lastAction = action;
			lastActionTick = tickCount;
		}

		private void refreshCache() {
			refreshCount++;
			for (int sIdx = 1; sIdx <= 5; sIdx++) {
				cachedSizes[sIdx] = -1;
				cachedModified[sIdx] = -1;
				try {
					var file = ConfigManager.profileFile(sIdx);
					if (Files.exists(file)) {
						cachedSizes[sIdx] = Files.size(file) / 1024;
						cachedModified[sIdx] = Files.getLastModifiedTime(file).toMillis();
					}
				} catch (Exception ignored) {
				}
			}
		}

		private int filledSlots() {
			int n = 0;
			for (int sIdx = 1; sIdx <= 5; sIdx++) {
				if (cachedSizes[sIdx] >= 0) {
					n++;
				}
			}
			return n;
		}

		private long totalKb() {
			long total = 0;
			for (int sIdx = 1; sIdx <= 5; sIdx++) {
				total += Math.max(0, cachedSizes[sIdx]);
			}
			return total;
		}

		private String agoText() {
			if (lastActionTick < 0) {
				return "never";
			}
			int secs = Math.max(0, (tickCount - lastActionTick) / 20);
			return secs < 2 ? "just now" : secs + "s ago";
		}

		private String slotLine(int s) {
			boolean exists = cachedSizes[s] >= 0;
			long sizeKb = Math.max(0, cachedSizes[s]);
			StringBuilder sb = new StringBuilder();
			sb.append("Slot ").append(s).append(": ").append(exists ? sizeKb + "KB" : "empty");
			if (s == slot.get()) {
				sb.append(" <-");
			}
			if (showModified.get() && cachedModified[s] >= 0) {
				long mins = Math.max(0, (System.currentTimeMillis() - cachedModified[s]) / 60000);
				sb.append("  ").append(mins < 1 ? "now" : mins + "m ago");
			}
			return sb.toString();
		}

		private String biggestText() {
			int bestSlot = -1;
			long bestSize = -1;
			for (int sIdx = 1; sIdx <= 5; sIdx++) {
				long size = Math.max(0, cachedSizes[sIdx]);
				if (cachedSizes[sIdx] >= 0 && size > bestSize) {
					bestSize = size;
					bestSlot = sIdx;
				}
			}
			return bestSlot < 0 ? "-" : "slot " + bestSlot + " (" + bestSize + "KB)";
		}

		private String oldestText() {
			int bestSlot = -1;
			long bestTime = Long.MAX_VALUE;
			for (int sIdx = 1; sIdx <= 5; sIdx++) {
				if (cachedModified[sIdx] >= 0 && cachedModified[sIdx] < bestTime) {
					bestTime = cachedModified[sIdx];
					bestSlot = sIdx;
				}
			}
			if (bestSlot < 0) {
				return "-";
			}
			long mins = Math.max(0, (System.currentTimeMillis() - bestTime) / 60000);
			return "slot " + bestSlot + " (" + (mins < 1 ? "now" : mins + "m ago") + ")";
		}

		private String newestText() {
			int bestSlot = -1;
			long bestTime = -1;
			for (int sIdx = 1; sIdx <= 5; sIdx++) {
				if (cachedModified[sIdx] > bestTime) {
					bestTime = cachedModified[sIdx];
					bestSlot = sIdx;
				}
			}
			if (bestSlot < 0) {
				return "-";
			}
			long mins = Math.max(0, (System.currentTimeMillis() - bestTime) / 60000);
			return "slot " + bestSlot + " (" + (mins < 1 ? "now" : mins + "m ago") + ")";
		}

		private String selectedAgeText() {
			int sel = slot.get();
			if (sel < 1 || sel > 5 || cachedModified[sel] < 0) {
				return "slot " + sel + " empty";
			}
			long mins = Math.max(0, (System.currentTimeMillis() - cachedModified[sel]) / 60000);
			return "slot " + sel + " " + (mins < 1 ? "just saved" : mins + "m old");
		}

		private String emptyListText() {
			StringBuilder sb = new StringBuilder();
			for (int sIdx = 1; sIdx <= 5; sIdx++) {
				if (cachedSizes[sIdx] < 0) {
					if (sb.length() > 0) {
						sb.append(", ");
					}
					sb.append(sIdx);
				}
			}
			return sb.length() == 0 ? "none" : sb.toString();
		}

		@Override
		public void onTick(Minecraft mc) {
			ModuleManager manager = PrestigeCore.manager();
			if (manager == null) {
				return;
			}
			if (every(20, 0)) {
				refreshCache();
			}
			if (saveProfile.get()) {
				saveProfile.set(false);
				boolean ok = ConfigManager.saveProfile(manager, slot.get());
				saves++;
				note(ok ? "saved slot " + slot.get() : "SAVE FAILED");
				CommandManager.say(ok ? "Profile " + slot.get() + " saved." : "Profile save FAILED.");
				refreshCache();
			}
			if (loadProfile.get()) {
				loadProfile.set(false);
				boolean ok = ConfigManager.loadProfile(manager, slot.get());
				loads++;
				note(ok ? "loaded slot " + slot.get() : "slot " + slot.get() + " empty");
				CommandManager.say(ok ? "Profile " + slot.get() + " loaded." : "Profile " + slot.get() + " is empty.");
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
			int extra = debugHud.get() ? 44 : 0;
			Ctx.fill(graphics, x, y, x + 178, y + 62 + extra, 0xB0101016);
			Ctx.outline(graphics, x, y, 178, 62 + extra, Theme.accent());
			Ctx.drawText(graphics, "Profiles (" + filledSlots() + "/5)", x + 4, y + 3, Theme.accent());
			int line = y + 14;
			for (int s = 1; s <= 5; s++) {
				Ctx.drawText(graphics, slotLine(s), x + 4, line, s == slot.get() ? 0xFFFFFFFF : 0xFFAAAAAA);
				line += 10;
			}
			if (debugHud.get()) {
				Ctx.drawText(graphics, "Total " + totalKb() + "KB · Last " + lastAction + " (" + agoText() + ")", x + 4, line, 0xFF666666);
				line += 10;
				Ctx.drawText(graphics, "Saves " + saves + " · Loads " + loads + " · Refreshes " + refreshCount, x + 4, line, 0xFF555555);
				line += 10;
				Ctx.drawText(graphics, "Biggest " + biggestText() + " · Empty: " + emptyListText(), x + 4, line, 0xFF444444);
				line += 10;
				Ctx.drawText(graphics, "Newest " + newestText() + " · " + selectedAgeText(), x + 4, line, 0xFF333333);
			}
		}
	}


	// =============================================================================
	public static final class ThemeManager extends Module {
		private final Setting.ChoiceSetting accent = choice("Accent", "Azure", "Prestige", "Crimson", "Azure", "Emerald", "Amber", "Ice", "Rose");
		private final Setting.BoolSetting translucent = bool("Translucent Panels", true);
		private final Setting.IntSetting panelAlpha = int_("Panel Alpha Percent", 70, 20, 100);
		private final Setting.BoolSetting showSwatches = bool("Show Accent Swatches", true);
		private final Setting.BoolSetting showAlphaBar = bool("Show Alpha Bar", true);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private static final String[] SWATCH_NAMES = {"Prestige", "Crimson", "Azure", "Emerald", "Amber", "Ice", "Rose"};

		private String lastAccent = "Azure";
		private int accentChanges;

		public ThemeManager() {
			super("Theme Manager", "Controls the Prestige accent colour and panel translucency used across the HUD and ClickGUI, with live swatch/alpha previews.", Category.ADVANCED);
		}

		@Override
		public void onDisable() {
			accentChanges = 0;
		}

		private int swatchColor(String name) {
			return switch (name) {
				case "Prestige" -> 0xFF7A5CFF;
				case "Crimson" -> 0xFFFF3355;
				case "Emerald" -> 0xFF33DD77;
				case "Amber" -> 0xFFFFAA22;
				case "Ice" -> 0xFF66DDFF;
				case "Rose" -> 0xFFFF77AA;
				default -> 0xFF4488FF;
			};
		}

		private String hexText(int argb) {
			return String.format("#%06X", argb & 0xFFFFFF);
		}

		private String rgbText(int argb) {
			int r = (argb >> 16) & 0xFF;
			int g = (argb >> 8) & 0xFF;
			int b = argb & 0xFF;
			return "RGB " + r + "," + g + "," + b;
		}

		private String summaryText() {
			return accent.get() + " " + hexText(Theme.accent()) + " · alpha " + panelAlpha.get() + "%";
		}

		private String luminanceText(int argb) {
			int r = (argb >> 16) & 0xFF;
			int g = (argb >> 8) & 0xFF;
			int b = argb & 0xFF;
			double lum = (0.299 * r + 0.587 * g + 0.114 * b) / 255.0;
			int pct = (int) Math.round(lum * 100);
			return "Lum " + pct + "% · " + (lum > 0.6 ? "bright" : lum < 0.3 ? "dark" : "mid");
		}

		private String accentListText() {
			StringBuilder sb = new StringBuilder();
			for (String name : SWATCH_NAMES) {
				if (sb.length() > 0) {
					sb.append(" ");
				}
				if (accent.get().equals(name)) {
					sb.append("[").append(name).append("]");
				} else {
					sb.append(name);
				}
			}
			return sb.toString();
		}

		private String accentIndexText() {
			for (int i = 0; i < SWATCH_NAMES.length; i++) {
				if (accent.get().equals(SWATCH_NAMES[i])) {
					return "Accent " + (i + 1) + "/" + SWATCH_NAMES.length;
				}
			}
			return "Accent custom";
		}

		private int swatchIndex(String name) {
			for (int i = 0; i < SWATCH_NAMES.length; i++) {
				if (SWATCH_NAMES[i].equals(name)) {
					return i;
				}
			}
			return -1;
		}

		private String panelHexText() {
			return "Panel " + hexText(Theme.panelColorWithAlpha());
		}

		private String translucencyText() {
			if (!translucent.get()) {
				return "Panels opaque";
			}
			int alpha = panelAlpha.get();
			return alpha < 50 ? "Panels ghostly " + alpha + "%" : alpha < 85 ? "Panels soft " + alpha + "%" : "Panels solid " + alpha + "%";
		}

		private String contrastText() {
			int argb = Theme.accent();
			int r = (argb >> 16) & 0xFF;
			int g = (argb >> 8) & 0xFF;
			int b = argb & 0xFF;
			double lum = (0.299 * r + 0.587 * g + 0.114 * b) / 255.0;
			return lum > 0.55 ? "Light accent: dark text pads" : "Dark accent: light text pads";
		}

		private String alphaBandText() {
			int alpha = panelAlpha.get();
			if (!translucent.get()) {
				return "opaque";
			}
			return alpha < 40 ? "ghost" : alpha < 75 ? "soft" : "solid";
		}

		private void drawSwatches(GuiGraphicsExtractor graphics, int x, int y) {
			int i = 0;
			for (String name : SWATCH_NAMES) {
				int color = swatchColor(name);
				boolean active = accent.get().equals(name);
				Ctx.fill(graphics, x + i * 16, y, x + i * 16 + 13, y + 8, color);
				if (active) {
					Ctx.outline(graphics, x + i * 16 - 1, y - 1, 15, 10, 0xFFFFFFFF);
				}
				i++;
				if (i >= 7) {
					break;
				}
			}
		}

		private void drawAlphaBar(GuiGraphicsExtractor graphics, int x, int y, int w) {
			int pct = panelAlpha.get();
			Ctx.fill(graphics, x, y, x + w, y + 4, 0xFF333340);
			int filled = Math.max(0, Math.min(w, w * pct / 100));
			if (filled > 0) {
				Ctx.fill(graphics, x, y, x + filled, y + 4, Theme.accent());
			}
		}

		private void drawPreviewBars(GuiGraphicsExtractor graphics, int x, int y, int w) {
			Ctx.fill(graphics, x, y, x + w, y + 3, Theme.accent());
			int panelColor = Theme.panelColorWithAlpha();
			Ctx.fill(graphics, x, y + 5, x + w, y + 8, panelColor);
			Ctx.outline(graphics, x, y + 5, w, 3, Theme.accent());
		}

		@Override
		public void onTick(Minecraft mc) {
			String current = accent.get();
			if (!current.equals(lastAccent)) {
				accentChanges++;
				lastAccent = current;
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || graphics == null) {
				return;
			}
			int cx = graphics.guiWidth() / 2;
			int y = 8;
			int w = 190;
			int h = 15 + (showSwatches.get() ? 11 : 0) + (showAlphaBar.get() ? 8 : 0) + 10 + (debugHud.get() ? 66 : 0) + 11;
			Ctx.fill(graphics, cx - w / 2, y, cx + w / 2, y + h, Theme.panelColorWithAlpha());
			Ctx.outline(graphics, cx - w / 2, y, w, h, Theme.accent());
			String label = "Theme: " + accent.get() + "  " + hexText(Theme.accent()) + "  [" + Math.max(0, swatchIndex(accent.get())) + "]";
			Ctx.drawCenteredText(graphics, label, cx, y + 3, 0xFFFFFFFF);
			int line = y + 14;
			if (showSwatches.get()) {
				drawSwatches(graphics, cx - 56, line);
				line += 11;
			}
			if (showAlphaBar.get()) {
				drawAlphaBar(graphics, cx - 56, line + 2, 112);
				line += 8;
			}
			drawPreviewBars(graphics, cx - 56, line + 1, 112);
			line += 10;
			Ctx.drawCenteredText(graphics, summaryText() + " · " + contrastText(), cx, line, 0xFF777777);
			line += 11;
			if (debugHud.get()) {
				String dbg = "Panels: " + (translucent.get() ? "translucent " + panelAlpha.get() + "%" : "opaque");
				Ctx.drawCenteredText(graphics, dbg, cx, line, 0xFF888888);
				line += 11;
				Ctx.drawCenteredText(graphics, rgbText(Theme.accent()) + " · A=" + ((Theme.accent() >> 24) & 0xFF), cx, line, 0xFF666666);
				line += 11;
				Ctx.drawCenteredText(graphics, "Changes: " + accentChanges + "  " + summaryText(), cx, line, 0xFF555555);
				line += 11;
				Ctx.drawCenteredText(graphics, luminanceText(Theme.accent()) + "  " + accentIndexText(), cx, line, 0xFF444444);
				line += 11;
				Ctx.drawCenteredText(graphics, accentListText(), cx, line, 0xFF333333);
				line += 11;
				Ctx.drawCenteredText(graphics, panelHexText() + "  " + translucencyText() + " (" + alphaBandText() + ")", cx, line, 0xFF222222);
				line += 11;
				Ctx.drawCenteredText(graphics, contrastText() + "  " + accentIndexText(), cx, line, 0xFF111111);
			}
		}
	}


	// =============================================================================
	public static final class NotificationManager extends Module {
		private final Setting.IntSetting duration = int_("Duration Seconds", 4, 1, 15);
		private final Setting.IntSetting maxShown = int_("Max Shown", 5, 1, 10);
		private final Setting.BoolSetting testToast = bool("Send Test Toast", false);
		private final Setting.BoolSetting clearToasts = bool("Clear All Toasts", false);
		private final Setting.BoolSetting showCounter = bool("Show Counter HUD", true);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private int prevSize;
		private long seenApprox;
		private long clearedCount;
		private int lastClearTick = -1;
		private final java.util.Deque<Integer> pushTicks = new java.util.ArrayDeque<>();
		private int testCount;
		private long droppedApprox;
		private final java.util.Deque<String> clearHistory = new java.util.ArrayDeque<>();
		private final Setting.BoolSetting showRate = bool("Show Rate", true);

		public NotificationManager() {
			super("Notification Manager", "Toast notifications for module toggles, warnings and events (duration/cap configurable) with clear-all and activity counter.", Category.ADVANCED);
		}

		@Override
		public void onDisable() {
			prevSize = 0;
			pushTicks.clear();
		}

		private void sampleNotes() {
			java.util.Deque<?> notesView = Notifications.notes();
			int size = notesView.size();
			if (size > prevSize) {
				int gained = size - prevSize;
				seenApprox += gained;
				for (int i = 0; i < Math.min(gained, 5); i++) {
					pushTicks.addLast(tickCount);
				}
			}
			prevSize = size;
			int cutoff = tickCount - 1200;
			while (!pushTicks.isEmpty() && pushTicks.peekFirst() < cutoff) {
				pushTicks.pollFirst();
			}
		}

		private String queueText() {
			int size = Notifications.notes().size();
			int headroom = Math.max(0, maxShown.get() - size);
			return "Queue " + size + "/" + maxShown.get() + " · headroom " + headroom;
		}

		private String droppedText() {
			return droppedApprox <= 0 ? "none capped" : "~" + droppedApprox + " capped";
		}

		private String windowText() {
			if (pushTicks.isEmpty()) {
				return "window -";
			}
			int spanSecs = Math.max(0, pushTicks.peekLast() - pushTicks.peekFirst()) / 20;
			return "window " + spanSecs + "s · " + pushTicks.size() + " pushes";
		}

		private String clearHistoryText() {
			StringBuilder sb = new StringBuilder();
			for (String entry : clearHistory) {
				if (sb.length() > 0) {
					sb.append(" · ");
				}
				sb.append(entry);
			}
			return sb.length() == 0 ? "-" : sb.toString();
		}

		private String summaryText() {
			if (!showRate.get()) {
				return queueText();
			}
			return rateText() + " · " + recentText() + " · " + windowText();
		}

		private String seenText() {
			return "~" + seenApprox + " seen · " + clearedCount + " cleared";
		}

		private String oldestPushText() {
			if (pushTicks.isEmpty()) {
				return "window empty";
			}
			int secs = Math.max(0, (tickCount - pushTicks.peekFirst()) / 20);
			return "oldest push " + secs + "s ago";
		}

		private String capStateText() {
			int size = Notifications.notes().size();
			if (size >= maxShown.get()) {
				return "at cap";
			}
			return "below cap";
		}

		private void doClear() {
			int n = Notifications.notes().size();
			Notifications.clear();
			clearedCount += n;
			lastClearTick = tickCount;
			clearHistory.addLast("cleared " + n);
			while (clearHistory.size() > 4) {
				clearHistory.pollFirst();
			}
			prevSize = 0;
			Notifications.push("Cleared " + n + " notification(s)");
			sampleNotes();
		}

		private int pushesSince(int ticksAgo) {
			int n = 0;
			int cutoff = tickCount - ticksAgo;
			for (int t : pushTicks) {
				if (t >= cutoff) {
					n++;
				}
			}
			return n;
		}

		private String rateText() {
			return pushesSince(1200) + "/min";
		}

		private String recentText() {
			return pushesSince(200) + " in last 10s";
		}

		private String clearAgoText() {
			if (lastClearTick < 0) {
				return "never";
			}
			int secs = Math.max(0, (tickCount - lastClearTick) / 20);
			return secs < 2 ? "just now" : secs + "s ago";
		}

		private String lastNoteText() {
			Object last = Notifications.notes().peekLast();
			if (last == null) {
				return "-";
			}
			String text = String.valueOf(last);
			if (text.length() > 42) {
				text = text.substring(0, 42) + "...";
			}
			return text;
		}

		private String capText() {
			int size = Notifications.notes().size();
			return size + "/" + maxShown.get();
		}

		@Override
		public void onTick(Minecraft mc) {
			while (Notifications.notes().size() > Math.max(1, maxShown.get())) {
				Notifications.notes().pollFirst();
				droppedApprox++;
			}
			if (every(1200, 5)) {
				PlayerData.logEvent("notes " + capText() + " " + rateText() + " seen~" + seenApprox);
			}
			sampleNotes();
			if (testToast.get()) {
				testToast.set(false);
				testCount++;
				Notifications.push("Prestige test notification");
				sampleNotes();
			}
			if (clearToasts.get()) {
				clearToasts.set(false);
				doClear();
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || graphics == null || !showCounter.get()) {
				return;
			}
			int size = Notifications.notes().size();
			String text = "Notes: " + size + " shown · ~" + seenApprox + " seen";
			int x = graphics.guiWidth() - textWidth(text) - 14;
			int y = 52;
			int h = 14 + (debugHud.get() ? 66 : 0);
			Ctx.fill(graphics, x - 4, y - 2, x + textWidth(text) + 8, y + h, 0xB0101016);
			Ctx.outline(graphics, x - 4, y - 2, textWidth(text) + 12, h + 2, Theme.accent());
			Ctx.drawText(graphics, text, x, y, size > 0 ? Theme.accent() : 0xFF888888);
			if (debugHud.get()) {
				Ctx.drawText(graphics, "Cleared: " + clearedCount + " (" + clearAgoText() + ")  Cap " + capText(), x, y + 12, 0xFF666666);
				Ctx.drawText(graphics, "Rate " + rateText() + " · " + recentText() + "  Dur " + duration.get() + "s", x, y + 23, 0xFF555555);
				Ctx.drawText(graphics, "Last: " + lastNoteText(), x, y + 34, 0xFF444444);
				Ctx.drawText(graphics, queueText() + " · " + droppedText() + " · " + capStateText(), x, y + 45, 0xFF333333);
				Ctx.drawText(graphics, summaryText() + " · clears: " + clearHistoryText(), x, y + 56, 0xFF222222);
				Ctx.drawText(graphics, seenText() + " · " + oldestPushText() + " · tests " + testCount, x, y + 67, 0xFF111111);
			}
		}
	}


	// =============================================================================
	public static final class KeybindManager extends Module {
		private final Setting.BoolSetting showHud = bool("Show Binds HUD", true);
		private final Setting.BoolSetting highlightConflicts = bool("Highlight Conflicts", true);
		private final Setting.IntSetting maxShown = int_("Max Shown", 12, 4, 40);
		private final Setting.BoolSetting onlyConflicts = bool("Show Conflicts Only", false);
		private final Setting.BoolSetting sortByKey = bool("Sort By Key", false);
		private final Setting.BoolSetting showEnabledState = bool("Show Enabled State", true);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private final List<Module> cachedBound = new ArrayList<>();
		private final Map<Integer, Integer> cachedCounts = new HashMap<>();
		private int conflictKeyCount;
		private int conflictModuleCount;
		private int refreshes;
		private int boundEnabled;
		private int boundDisabled;

		public KeybindManager() {
			super("Keybind Manager", "Live list of every module keybind with duplicate-conflict highlighting and filters (rebind in the ClickGUI).", Category.ADVANCED);
		}

		@Override
		public void onDisable() {
			conflictKeyCount = 0;
			conflictModuleCount = 0;
			refreshes = 0;
			boundEnabled = 0;
			boundDisabled = 0;
		}

		private boolean isConflict(Module m) {
			return cachedCounts.getOrDefault(m.keybind, 0) > 1;
		}

		private void refreshCache(ModuleManager manager) {
			refreshes++;
			cachedBound.clear();
			cachedCounts.clear();
			boundEnabled = 0;
			boundDisabled = 0;
			for (Module m : manager.modules()) {
				if (m.keybind >= 0) {
					cachedBound.add(m);
					cachedCounts.merge(m.keybind, 1, Integer::sum);
					if (m.enabled) {
						boundEnabled++;
					} else {
						boundDisabled++;
					}
				}
			}
			if (sortByKey.get()) {
				cachedBound.sort((a, b) -> Integer.compare(a.keybind, b.keybind));
			}
			conflictKeyCount = 0;
			conflictModuleCount = 0;
			for (int count : cachedCounts.values()) {
				if (count > 1) {
					conflictKeyCount++;
					conflictModuleCount += count;
				}
			}
		}

		private List<Module> visibleModules() {
			List<Module> out = new ArrayList<>();
			for (Module m : cachedBound) {
				if (onlyConflicts.get() && !isConflict(m)) {
					continue;
				}
				out.add(m);
			}
			return out;
		}

		private String dupKeysText() {
			StringBuilder sb = new StringBuilder();
			for (Map.Entry<Integer, Integer> e : cachedCounts.entrySet()) {
				if (e.getValue() > 1) {
					if (sb.length() > 0) {
						sb.append(", ");
					}
					sb.append(com.prestige.core.Input.keyName(e.getKey()));
				}
			}
			return sb.length() == 0 ? "none" : sb.toString();
		}

		private String stateCountsText() {
			return "Bound on " + boundEnabled + " · off " + boundDisabled;
		}

		private String topCategoryText() {
			Map<String, Integer> byCategory = new HashMap<>();
			for (Module m : cachedBound) {
				byCategory.merge(m.category.label, 1, Integer::sum);
			}
			String best = "-";
			int bestCount = -1;
			for (Map.Entry<String, Integer> e : byCategory.entrySet()) {
				if (e.getValue() > bestCount) {
					bestCount = e.getValue();
					best = e.getKey();
				}
			}
			return best + " x" + Math.max(0, bestCount);
		}

		private String enabledShareText() {
			int total = boundEnabled + boundDisabled;
			if (total <= 0) {
				return "-";
			}
			return Math.round(boundEnabled * 100.0 / total) + "% on";
		}

		private String conflictListText() {
			StringBuilder sb = new StringBuilder();
			for (Module m : cachedBound) {
				if (isConflict(m)) {
					if (sb.length() > 0) {
						sb.append(", ");
					}
					sb.append(m.name);
					if (sb.length() > 46) {
						sb.append("...");
						break;
					}
				}
			}
			return sb.length() == 0 ? "none" : sb.toString();
		}

		private String boundShareText() {
			ModuleManager manager = PrestigeCore.manager();
			int total = manager == null ? 0 : manager.modules().size();
			if (total <= 0) {
				return "-";
			}
			int bound = boundEnabled + boundDisabled;
			return bound + "/" + total + " modules bound";
		}

		private String firstConflictText() {
			for (Module m : cachedBound) {
				if (isConflict(m)) {
					return m.name + " @ " + com.prestige.core.Input.keyName(m.keybind);
				}
			}
			return "no conflicts";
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
			refreshCache(manager);
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || graphics == null || !showHud.get()) {
				return;
			}
			List<Module> bound = visibleModules();
			Map<Integer, Integer> counts = cachedCounts;
			if (bound.isEmpty()) {
				return;
			}
			int shown = Math.min(maxShown.get(), bound.size());
			int x = graphics.guiWidth() - 224;
			int y = 240;
			int extra = debugHud.get() ? 66 : 0;
			Ctx.fill(graphics, x, y, x + 216, y + 14 + shown * 10 + extra, 0xB0101016);
			Ctx.outline(graphics, x, y, 216, 14 + shown * 10 + extra, Theme.accent());
			Ctx.drawText(graphics, "Keybinds (" + bound.size() + ")", x + 4, y + 3, Theme.accent());
			int line = y + 15;
			for (int i = 0; i < shown; i++) {
				Module m = bound.get(i);
				boolean conflict = highlightConflicts.get() && counts.getOrDefault(m.keybind, 0) > 1;
				String state = showEnabledState.get() ? (m.enabled ? "[ON] " : "[off] ") : "";
				String text = state + com.prestige.core.Input.keyName(m.keybind) + "  " + m.name;
				Ctx.drawText(graphics, text, x + 4, line, conflict ? 0xFFFF4444 : 0xFFCCCCCC);
				line += 10;
			}
			if (debugHud.get()) {
				Ctx.drawText(graphics, "Conflicts: " + conflictKeyCount + " keys / " + conflictModuleCount + " mods", x + 4, line, 0xFF888888);
				line += 11;
				Ctx.drawText(graphics, "Dup keys: " + dupKeysText(), x + 4, line, 0xFF666666);
				line += 11;
				Ctx.drawText(graphics, stateCountsText() + " · " + enabledShareText(), x + 4, line, 0xFF555555);
				line += 11;
				Ctx.drawText(graphics, "Top cat: " + topCategoryText() + " · refreshes " + refreshes, x + 4, line, 0xFF444444);
				line += 11;
				Ctx.drawText(graphics, boundShareText() + " · first: " + firstConflictText(), x + 4, line, 0xFF333333);
				line += 11;
				Ctx.drawText(graphics, "Conflicting: " + conflictListText(), x + 4, line, 0xFF222222);
			}
		}
	}


	// =============================================================================
	public static final class CommandManagerModule extends Module {
		private final Setting.TextSetting prefix = text("Prefix", ".");
		private final Setting.BoolSetting helpOnEnable = bool("Show Help On Enable", true);
		private final Setting.BoolSetting confirmDangerous = bool("Confirm Dangerous Commands", false);
		private final Setting.BoolSetting showCatalog = bool("Show Command Catalog", true);
		private final Setting.BoolSetting showDescriptions = bool("Show Descriptions", true);
		private final Setting.BoolSetting showDangerTag = bool("Show Danger Tags", true);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private static final String[] COMMANDS = {"help", "toggle", "bind", "friend", "enemy", "waypoint", "preset", "config", "search"};

		private int enablesSeen;

		public CommandManagerModule() {
			super("Command Manager", "Prestige chat commands (.toggle/.bind/.friend/.waypoint/.preset/.config...) handled locally, never sent to the server.", Category.ADVANCED);
		}

		@Override
		public void onEnable() {
			enablesSeen++;
			if (helpOnEnable.get()) {
				CommandManager.say("Prestige commands active. Type " + currentPrefix() + "help for the list.");
			}
		}

		public String currentPrefix() {
			String p = prefix.get().trim();
			return p.isEmpty() ? "." : p;
		}

		private boolean isDangerous(String command) {
			return command.equals("preset") || command.equals("config") || command.equals("toggle");
		}

		private int dangerLevel(String command) {
			if (command.equals("preset")) {
				return 2;
			}
			if (command.equals("config") || command.equals("toggle")) {
				return 1;
			}
			return 0;
		}

		private String descriptionFor(String command) {
			return switch (command) {
				case "help" -> "list all commands";
				case "toggle" -> "toggle a module on/off";
				case "bind" -> "bind a key to a module";
				case "friend" -> "add/remove a friend";
				case "enemy" -> "add/remove an enemy";
				case "waypoint" -> "manage waypoints";
				case "preset" -> "apply a module preset";
				case "config" -> "save/load/reset config";
				case "search" -> "search modules";
				default -> "";
			};
		}

		private String catalogLine(String command) {
			String line = currentPrefix() + command;
			if (isDangerous(command)) {
				line += "  (confirm)";
				if (showDangerTag.get()) {
					line += " [" + tagFor(command) + "]";
				}
			}
			if (showDescriptions.get()) {
				String desc = descriptionFor(command);
				if (!desc.isEmpty()) {
					line += "  ·  " + desc;
				}
			}
			return line;
		}

		private boolean visibleInCatalog(String command) {
			return !debugHud.get() || isDangerous(command);
		}

		private int visibleCatalogCount() {
			int n = 0;
			for (String c : COMMANDS) {
				if (visibleInCatalog(c)) {
					n++;
				}
			}
			return Math.max(1, n);
		}

		private int dangerousCount() {
			int n = 0;
			for (String c : COMMANDS) {
				if (isDangerous(c)) {
					n++;
				}
			}
			return n;
		}

		private String prefixStateText() {
			String raw = prefix.get();
			if (raw.trim().isEmpty()) {
				return "Prefix empty -> '.'";
			}
			if (!raw.equals(raw.trim())) {
				return "Prefix trimmed to '" + currentPrefix() + "'";
			}
			return "Prefix '" + currentPrefix() + "'";
		}

		private String longestCommandText() {
			String best = "-";
			for (String c : COMMANDS) {
				if (c.length() > best.length()) {
					best = c;
				}
			}
			return currentPrefix() + best;
		}

		private String helpSnippetText() {
			return currentPrefix() + "help  ·  try " + currentPrefix() + "toggle";
		}

		private String tagFor(String command) {
			return switch (command) {
				case "preset" -> "HIGH";
				case "config" -> "MED";
				case "toggle" -> "LOW";
				default -> "-";
			};
		}

		private String catalogSummaryText() {
			int high = 0;
			int med = 0;
			int low = 0;
			for (String c : COMMANDS) {
				if (dangerLevel(c) == 2) {
					high++;
				} else if (dangerLevel(c) == 1) {
					med++;
				} else if (isDangerous(c)) {
					low++;
				}
			}
			return "HIGH " + high + " · MED " + med + " · LOW " + low;
		}

		private String allCommandsText() {
			StringBuilder sb = new StringBuilder();
			for (String c : COMMANDS) {
				if (sb.length() > 0) {
					sb.append(" ");
				}
				sb.append(currentPrefix()).append(c);
			}
			return sb.toString();
		}

		private String firstCommandText() {
			return COMMANDS.length == 0 ? "-" : currentPrefix() + COMMANDS[0];
		}

		private String shorthandText() {
			StringBuilder sb = new StringBuilder();
			for (String c : COMMANDS) {
				if (sb.length() > 0) {
					sb.append("·");
				}
				sb.append(c.charAt(0));
			}
			return sb.toString();
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || graphics == null) {
				return;
			}
			String text = currentPrefix() + "help  ·  commands active";
			Ctx.drawText(graphics, text, 8, graphics.guiHeight() - 30, withAlpha(Theme.accent(), 160));
			if (showCatalog.get()) {
				int rows = visibleCatalogCount() + (debugHud.get() ? 3 : 0);
				int x = 8;
				int y = graphics.guiHeight() - 30 - rows * 10 - 16;
				Ctx.fill(graphics, x, y, x + 240, y + rows * 10 + 14, 0xB0101016);
				Ctx.outline(graphics, x, y, 240, rows * 10 + 14, Theme.accent());
				Ctx.drawText(graphics, "Commands", x + 4, y + 3, Theme.accent());
				int line = y + 15;
				for (String c : COMMANDS) {
					if (!visibleInCatalog(c)) {
						continue;
					}
					int lvl = dangerLevel(c);
					int color = lvl == 2 ? 0xFFFF4444 : lvl == 1 && confirmDangerous.get() ? 0xFFFFAA22 : 0xFFCCCCCC;
					Ctx.drawText(graphics, catalogLine(c), x + 4, line, color);
					line += 10;
				}
				if (debugHud.get()) {
					Ctx.drawText(graphics, prefixStateText() + "  ·  enables " + enablesSeen, x + 4, line, 0xFF666666);
					line += 10;
					Ctx.drawText(graphics, "Dangerous " + dangerousCount() + "/" + COMMANDS.length + "  ·  longest " + longestCommandText(), x + 4, line, 0xFF555555);
					line += 10;
					Ctx.drawText(graphics, catalogSummaryText() + "  ·  " + shorthandText() + "  ·  first " + firstCommandText(), x + 4, line, 0xFF444444);
				}
			} else if (debugHud.get()) {
				Ctx.drawText(graphics, helpSnippetText() + "  ·  catalog hidden", 8, graphics.guiHeight() - 42, 0xFF666666);
			}
		}
	}


	// =============================================================================
	public static final class EventLogger extends Module {
		private final Setting.BoolSetting showHud = bool("Show HUD Log", true);
		private final Setting.BoolSetting packetSnapshots = bool("Log Packet Snapshots", false);
		private final Setting.BoolSetting flushToFile = bool("Flush To File", true);
		private final Setting.IntSetting maxLines = int_("HUD Lines", 8, 1, 20);
		private final Setting.BoolSetting pauseFlush = bool("Pause File Flushing", false);
		private final Setting.BoolSetting showHeader = bool("Show Header/Counter", true);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private String lastFlushedLine;
		private long flushedTotal;
		private int flushCount;
		private long droppedApprox;
		private int lastFlushTick = -1;

		public EventLogger() {
			super("Event Logger", "Rolling event log (toggles, damage, pops, packets) shown in the HUD and flushed to prestige/events.log.", Category.ADVANCED);
		}

		@Override
		public void onDisable() {
			flushCount = 0;
		}

		private int flushCursor(java.util.List<String> lines) {
			if (lastFlushedLine == null) {
				return 0;
			}
			for (int i = lines.size() - 1; i >= 0; i--) {
				if (lines.get(i) == lastFlushedLine) {
					return i + 1;
				}
			}
			// Cursor fell off the trimmed log: only the tail can still be flushed.
			int start = Math.max(0, lines.size() - 50);
			droppedApprox += Math.max(0, start);
			return start;
		}

		private void flushNow(java.util.List<String> lines) {
			int start = flushCursor(lines);
			if (start >= lines.size()) {
				return;
			}
			for (int i = start; i < lines.size(); i++) {
				PlayerData.appendToLogFile("events.log", lines.get(i));
				lastFlushedLine = lines.get(i);
				flushedTotal++;
			}
			flushCount++;
			lastFlushTick = tickCount;
		}

		private String keywordCounts(java.util.List<String> lines) {
			int damage = 0;
			int pops = 0;
			int toggles = 0;
			int packets = 0;
			int from = Math.max(0, lines.size() - 50);
			for (int i = from; i < lines.size(); i++) {
				String line = lines.get(i).toLowerCase(java.util.Locale.ROOT);
				if (line.contains("damage") || line.contains("dmg") || line.contains("hit")) {
					damage++;
				}
				if (line.contains("pop")) {
					pops++;
				}
				if (line.contains("toggle") || line.contains("enabled") || line.contains("disabled")) {
					toggles++;
				}
				if (line.contains("packet")) {
					packets++;
				}
			}
			return "dmg " + damage + " · pops " + pops + " · tog " + toggles + " · pkt " + packets;
		}

		private String newestText(java.util.List<String> lines) {
			if (lines.isEmpty()) {
				return "-";
			}
			String newest = lines.get(lines.size() - 1);
			if (newest.length() > 56) {
				newest = newest.substring(0, 56) + "...";
			}
			return newest;
		}

		private String oldestVisibleText(java.util.List<String> lines) {
			if (lines.isEmpty()) {
				return "-";
			}
			String oldest = lines.get(0);
			if (oldest.length() > 40) {
				oldest = oldest.substring(0, 40) + "...";
			}
			return oldest;
		}

		private String flushAgoText() {
			if (lastFlushTick < 0) {
				return "never";
			}
			int secs = Math.max(0, (tickCount - lastFlushTick) / 20);
			return secs < 2 ? "just now" : secs + "s ago";
		}

		private String droppedText() {
			return droppedApprox <= 0 ? "none dropped" : "~" + droppedApprox + " dropped by trim";
		}

		private String visibleRangeText(java.util.List<String> lines, int shown) {
			int from = Math.max(0, lines.size() - shown);
			return "Showing " + from + "-" + lines.size() + " of " + lines.size();
		}

		private String cursorStateText() {
			if (lastFlushedLine == null) {
				return "cursor start";
			}
			var lines = PlayerData.eventLog();
			for (String line : lines) {
				if (line == lastFlushedLine) {
					return "cursor ok";
				}
			}
			return "cursor lost (trim)";
		}

		private String headerDetailText() {
			return "flushes " + flushCount + " · " + cursorStateText();
		}

		private String flushRateText() {
			if (flushCount <= 0) {
				return "0 flushed";
			}
			return String.format("%.1f/flush", (double) flushedTotal / flushCount);
		}

		private String tailText(java.util.List<String> lines) {
			StringBuilder sb = new StringBuilder();
			int from = Math.max(0, lines.size() - 3);
			for (int i = from; i < lines.size(); i++) {
				if (sb.length() > 0) {
					sb.append(" | ");
				}
				String entry = lines.get(i);
				sb.append(entry.length() > 18 ? entry.substring(0, 18) : entry);
			}
			return sb.length() == 0 ? "-" : sb.toString();
		}

		private String shownShareText(java.util.List<String> lines, int shown) {
			if (lines.isEmpty()) {
				return "0%";
			}
			return Math.round(shown * 100.0 / lines.size()) + "% shown";
		}

		@Override
		public void onTick(Minecraft mc) {
			if (packetSnapshots.get() && every(100, 0)) {
				PlayerData.logEvent("packets/s=" + PlayerData.sentPacketsPerSecond()
						+ " total=" + PlayerData.sentPacketsTotal() + " ping=" + PlayerData.currentPing);
			}
			if (flushToFile.get() && !pauseFlush.get() && every(60, 0)) {
				flushNow(PlayerData.eventLog());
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
			int headerH = showHeader.get() ? 11 : 0;
			int debugH = debugHud.get() ? 55 : 0;
			int x = 8;
			int y = 330;
			int h = headerH + shown * 10 + debugH + 6;
			Ctx.fill(graphics, x, y, x + 344, y + h, 0xB0101016);
			Ctx.outline(graphics, x, y, 344, h, Theme.accent());
			int line = y + 3;
			if (showHeader.get()) {
				Ctx.drawText(graphics, "Events · flushed " + flushedTotal + (pauseFlush.get() ? " (paused)" : " (" + flushAgoText() + ")") + " · " + headerDetailText(), x + 4, line, Theme.accent());
				line += 11;
			}
			for (int i = lines.size() - shown; i < lines.size(); i++) {
				Ctx.drawText(graphics, lines.get(i), x + 4, line, 0xFFAAAAAA);
				line += 10;
			}
			if (debugHud.get()) {
				Ctx.drawText(graphics, keywordCounts(lines) + "  ·  flushes " + flushCount, x + 4, line, 0xFF666666);
				line += 11;
				Ctx.drawText(graphics, "Total: " + lines.size() + "  Flushed: " + flushedTotal + "  " + droppedText(), x + 4, line, 0xFF555555);
				line += 11;
				Ctx.drawText(graphics, "Newest: " + newestText(lines), x + 4, line, 0xFF444444);
				line += 11;
				Ctx.drawText(graphics, visibleRangeText(lines, shown) + " · " + flushRateText() + " · oldest: " + oldestVisibleText(lines), x + 4, line, 0xFF333333);
				line += 11;
				Ctx.drawText(graphics, shownShareText(lines, shown) + " · tail: " + tailText(lines), x + 4, line, 0xFF222222);
			}
		}
	}


	// =============================================================================
	public static final class CrashDiagnostics extends Module {
		private final Setting.BoolSetting writeOnEnable = bool("Write Report On Enable", true);
		private final Setting.BoolSetting showHud = bool("Show Last Crash", true);
		private final Setting.BoolSetting notifyNew = bool("Notify On New Crash", true);
		private final Setting.BoolSetting showHistory = bool("Show Crash History", true);
		private final Setting.BoolSetting includeEnabled = bool("Include Enabled List In Report", true);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private String seenCrash = "";
		private final java.util.Deque<String> history = new java.util.ArrayDeque<>();
		private int reportCount;
		private int lastReportTick = -1;
		private int lastReportChars;

		public CrashDiagnostics() {
			super("Crash Diagnostics", "Captures module/core exceptions into prestige/crash-diagnostics.txt with a live last-crash readout and history.", Category.ADVANCED);
		}

		@Override
		public void onDisable() {
			history.clear();
		}

		private void pushHistory(String crash) {
			if (crash == null || crash.isEmpty()) {
				return;
			}
			history.addLast(crash);
			while (history.size() > 5) {
				history.pollFirst();
			}
		}

		private String historyText() {
			StringBuilder sb = new StringBuilder();
			for (String crash : history) {
				if (sb.length() > 0) {
					sb.append("  ·  ");
				}
				String trimmed = crash.length() > 28 ? crash.substring(0, 28) + "..." : crash;
				sb.append(trimmed);
				if (sb.length() > 110) {
					break;
				}
			}
			return sb.length() == 0 ? "-" : sb.toString();
		}

		private String historyIndexText() {
			StringBuilder sb = new StringBuilder();
			int i = 1;
			for (String crash : history) {
				if (sb.length() > 0) {
					sb.append(" ");
				}
				sb.append(i++).append(".");
				if (sb.length() > 90) {
					break;
				}
			}
			return sb.length() == 0 ? "-" : sb.toString();
		}

		private int enabledModuleCount() {
			ModuleManager manager = PrestigeCore.manager();
			if (manager == null) {
				return 0;
			}
			int n = 0;
			for (Module m : manager.modules()) {
				if (m.enabled) {
					n++;
				}
			}
			return n;
		}

		private String writeReport() {
			ModuleManager manager = PrestigeCore.manager();
			StringBuilder sb = new StringBuilder();
			sb.append("Prestige crash diagnostics report\n");
			sb.append("Java: ").append(System.getProperty("java.version")).append('\n');
			sb.append("OS: ").append(System.getProperty("os.name")).append(' ').append(System.getProperty("os.version")).append('\n');
			sb.append("Max heap MB: ").append(Runtime.getRuntime().maxMemory() / (1024 * 1024)).append('\n');
			sb.append("Crashes this session: ").append(PlayerData.crashCount).append('\n');
			sb.append("Last crash: ").append(PlayerData.lastCrash).append('\n');
			if (includeEnabled.get() && manager != null) {
				sb.append("Enabled modules:\n");
				for (Module m : manager.modules()) {
					if (m.enabled) {
						sb.append("  ").append(m.name).append('\n');
					}
				}
			}
			String report = sb.toString();
			PlayerData.appendToLogFile("crash-status.txt", report.replace('\n', ';'));
			lastReportChars = report.length();
			reportCount++;
			lastReportTick = tickCount;
			return report;
		}

		private String reportAgoText() {
			if (lastReportTick < 0) {
				return "never";
			}
			int secs = Math.max(0, (tickCount - lastReportTick) / 20);
			return secs < 2 ? "just now" : secs + "s ago";
		}

		private String uptimeText() {
			long secs = PlayerData.sessionSeconds();
			return (secs / 3600) + "h " + ((secs % 3600) / 60) + "m";
		}

		private String sessionText() {
			return "Session " + uptimeText() + " · crashes " + PlayerData.crashCount;
		}

		private String oldestHistoryText() {
			if (history.isEmpty()) {
				return "-";
			}
			String oldest = history.peekFirst();
			return oldest.length() > 30 ? oldest.substring(0, 30) + "..." : oldest;
		}

		private String reportCharsText() {
			return lastReportChars <= 0 ? "no report yet" : "last report " + lastReportChars + " chars";
		}

		private String firstEnabledText() {
			ModuleManager manager = PrestigeCore.manager();
			if (manager == null) {
				return "-";
			}
			for (Module m : manager.modules()) {
				if (m.enabled) {
					return m.name;
				}
			}
			return "none on";
		}

		private String includeStateText() {
			return includeEnabled.get() ? "report includes enabled list" : "report without module list";
		}

		private String seenStateText() {
			return seenCrash.isEmpty() ? "no crash seen" : "tracking latest";
		}

		private String histSizeText() {
			return "hist " + history.size() + "/5";
		}

		@Override
		public void onEnable() {
			seenCrash = PlayerData.lastCrash;
			pushHistory(seenCrash);
			if (writeOnEnable.get()) {
				writeReport();
			}
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!PlayerData.lastCrash.equals(seenCrash)) {
				seenCrash = PlayerData.lastCrash;
				pushHistory(seenCrash);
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
			if (showHistory.get()) {
				String hist = "History: " + historyText();
				int hx = graphics.guiWidth() / 2 - textWidth(hist) / 2;
				Ctx.drawText(graphics, hist, hx, y - 12, 0xFFCC8899);
			}
			if (debugHud.get()) {
				String dbg = "Session crashes: " + PlayerData.crashCount + "  History: " + history.size() + "  " + historyIndexText();
				Ctx.drawText(graphics, dbg, x, y - 23, 0xFFAA6677);
				Ctx.drawText(graphics, "Enabled now: " + enabledModuleCount() + "  Reports: " + reportCount + " (" + reportAgoText() + ")", x, y - 34, 0xFF995566);
				Ctx.drawText(graphics, sessionText() + "  " + histSizeText() + "  Include list: " + includeEnabled.get(), x, y - 45, 0xFF884455);
				Ctx.drawText(graphics, reportCharsText() + "  ·  oldest: " + oldestHistoryText(), x, y - 56, 0xFF773344);
				Ctx.drawText(graphics, includeStateText() + "  ·  first on: " + firstEnabledText() + "  ·  " + seenStateText(), x, y - 67, 0xFF662233);
			}
		}
	}


	// =============================================================================
	public static final class ModuleSearch extends Module {
		private final Setting.TextSetting query = text("Query", "");
		private final Setting.BoolSetting showDescription = bool("Show Description", true);
		private final Setting.IntSetting maxResults = int_("Max Results", 10, 1, 30);
		private final Setting.BoolSetting enabledOnly = bool("Enabled Only", false);
		private final Setting.IntSetting categoryIndex = int_("Category Filter (0=all)", 0, 0, 7);
		private final Setting.BoolSetting showBinds = bool("Show Keybinds", true);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private String lastQuery = "";
		private int queryChanges;
		private int lastResultCount;
		private String lastTopName = "-";

		public ModuleSearch() {
			super("Module Search", "Instant search across all 100 modules by name/description/category (edit Query here or with .search).", Category.ADVANCED);
		}

		@Override
		public void onDisable() {
			queryChanges = 0;
			lastResultCount = 0;
			lastTopName = "-";
		}

		private Category categoryAt(int idx) {
			if (idx <= 0 || idx > Category.values().length) {
				return null;
			}
			return Category.values()[idx - 1];
		}

		private boolean passesFilters(Module m) {
			if (enabledOnly.get() && !m.enabled) {
				return false;
			}
			Category wanted = categoryAt(categoryIndex.get());
			return wanted == null || m.category == wanted;
		}

		private List<Module> filteredResults() {
			ModuleManager manager = PrestigeCore.manager();
			if (manager == null) {
				return new ArrayList<>();
			}
			String q = query.get().trim();
			List<Module> raw = manager.search(q);
			List<Module> out = new ArrayList<>();
			for (Module m : raw) {
				if (passesFilters(m)) {
					out.add(m);
				}
			}
			return out;
		}

		private int countEnabled(List<Module> modules) {
			int n = 0;
			for (Module m : modules) {
				if (m.enabled) {
					n++;
				}
			}
			return n;
		}

		private int countBound(List<Module> modules) {
			int n = 0;
			for (Module m : modules) {
				if (m.keybind >= 0) {
					n++;
				}
			}
			return n;
		}

		private String filterText() {
			Category wanted = categoryAt(categoryIndex.get());
			String cat = wanted == null ? "all" : wanted.label;
			return "cat " + cat + (enabledOnly.get() ? " · on-only" : "");
		}

		private String totalText() {
			ModuleManager manager = PrestigeCore.manager();
			int total = manager == null ? 0 : manager.modules().size();
			return "Total modules: " + total + "  ·  matches: " + lastResultCount;
		}

		private String topMatchText(List<Module> results) {
			if (results.isEmpty()) {
				return "-";
			}
			Module top = results.get(0);
			return top.name + " (" + top.category.label + ")";
		}

		private String echoText(String q) {
			return q.isEmpty() ? "(empty query = all)" : "'" + q + "'";
		}

		private String categoryCountsText(List<Module> results) {
			Map<String, Integer> counts = new HashMap<>();
			for (Module m : results) {
				counts.merge(m.category.label, 1, Integer::sum);
			}
			StringBuilder sb = new StringBuilder();
			for (Map.Entry<String, Integer> e : counts.entrySet()) {
				if (sb.length() > 0) {
					sb.append(" · ");
				}
				sb.append(e.getKey()).append(" ").append(e.getValue());
				if (sb.length() > 64) {
					break;
				}
			}
			return sb.length() == 0 ? "-" : sb.toString();
		}

		private String boundListText(List<Module> results) {
			StringBuilder sb = new StringBuilder();
			for (Module m : results) {
				if (m.keybind >= 0) {
					if (sb.length() > 0) {
						sb.append(", ");
					}
					sb.append(m.name);
					if (sb.length() > 52) {
						sb.append("...");
						break;
					}
				}
			}
			return sb.length() == 0 ? "none bound" : sb.toString();
		}

		private String onShareText(List<Module> results) {
			if (results.isEmpty()) {
				return "-";
			}
			int pct = (int) Math.round(countEnabled(results) * 100.0 / results.size());
			return pct + "% on";
		}

		private String firstEnabledText(List<Module> results) {
			for (Module m : results) {
				if (m.enabled) {
					return m.name;
				}
			}
			return "none on";
		}

		private void trackQuery(String q, int resultCount, List<Module> results) {
			if (!q.equals(lastQuery)) {
				queryChanges++;
				lastQuery = q;
			}
			lastResultCount = resultCount;
			lastTopName = topMatchText(results);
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
			var results = filteredResults();
			trackQuery(q, results.size(), results);
			int shown = Math.min(maxResults.get(), results.size());
			int x = 8;
			int y = 368;
			int extra = debugHud.get() ? 55 : 0;
			int h = 14 + shown * 10 + (showDescription.get() ? 10 : 0) + extra;
			Ctx.fill(graphics, x, y, x + 336, y + h, 0xB0101016);
			Ctx.outline(graphics, x, y, 336, h, Theme.accent());
			Ctx.drawText(graphics, "Search " + echoText(q) + " (" + results.size() + " · on " + countEnabled(results) + ")", x + 4, y + 3, Theme.accent());
			int line = y + 15;
			for (int i = 0; i < shown; i++) {
				Module m = results.get(i);
				String bind = showBinds.get() && m.keybind >= 0 ? "  ·  " + com.prestige.core.Input.keyName(m.keybind) : "";
				String text = (m.enabled ? "[ON] " : "[off] ") + m.name + "  ·  " + m.category.label + bind;
				Ctx.drawText(graphics, text, x + 4, line, m.enabled ? 0xFFFFFFFF : 0xFFAAAAAA);
				line += 10;
			}
			if (showDescription.get() && shown > 0) {
				String desc = results.get(0).description;
				if (desc.length() > 64) {
					desc = desc.substring(0, 64) + "...";
				}
				Ctx.drawText(graphics, desc, x + 4, line, 0xFF888899);
				line += 10;
			}
			if (debugHud.get()) {
				Ctx.drawText(graphics, filterText() + "  ·  showing " + shown + "/" + results.size() + "  ·  bound " + countBound(results), x + 4, line, 0xFF666666);
				line += 11;
				Ctx.drawText(graphics, totalText() + "  ·  top: " + lastTopName, x + 4, line, 0xFF555555);
				line += 11;
				Ctx.drawText(graphics, "Query edits: " + queryChanges + "  ·  last query " + echoText(lastQuery), x + 4, line, 0xFF444444);
				line += 11;
				Ctx.drawText(graphics, "Cats: " + categoryCountsText(results) + "  ·  " + onShareText(results), x + 4, line, 0xFF333333);
				line += 11;
				Ctx.drawText(graphics, "Bound: " + boundListText(results) + "  ·  first on: " + firstEnabledText(results), x + 4, line, 0xFF222222);
			}
		}
	}


	// =============================================================================
	public static final class FeaturePresets extends Module {
		private final Setting.ChoiceSetting preset = choice("Preset", "PvP", "PvP", "Legit", "Builder", "Miner", "Survival", "All Off");
		private final Setting.BoolSetting apply = bool("Apply Preset", false);
		private final Setting.BoolSetting keepSelf = bool("Keep Presets Module Enabled", true);
		private final Setting.BoolSetting saveAfterApply = bool("Save Config After Apply", true);
		private final Setting.BoolSetting showHistory = bool("Show Apply History HUD", true);
		private final Setting.BoolSetting logApplies = bool("Log Applies To Event Log", true);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private final java.util.Deque<String> applyHistory = new java.util.ArrayDeque<>();
		private String lastApplied = "-";
		private int lastAppliedCount;
		private int lastAppliedTick = -1;
		private int applyCount;
		private String lastMissing = "-";

		public FeaturePresets() {
			super("Feature Presets", "One-click curated module sets: PvP, Legit, Builder, Miner, Survival — or everything off.", Category.ADVANCED);
		}

		@Override
		public void onDisable() {
			lastApplied = "-";
			lastAppliedCount = 0;
			lastAppliedTick = -1;
		}

		private List<String> modulesFor(String name) {
			return switch (name) {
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
		}

		private int countOn(Map<String, Boolean> states) {
			int n = 0;
			for (Boolean v : states.values()) {
				if (Boolean.TRUE.equals(v)) {
					n++;
				}
			}
			return n;
		}

		private void pushHistory(String entry) {
			applyHistory.addLast(entry);
			while (applyHistory.size() > 4) {
				applyHistory.pollFirst();
			}
		}

		private String historyText() {
			StringBuilder sb = new StringBuilder();
			for (String entry : applyHistory) {
				if (sb.length() > 0) {
					sb.append("  ·  ");
				}
				sb.append(entry);
			}
			return sb.length() == 0 ? "-" : sb.toString();
		}

		private String agoText() {
			if (lastAppliedTick < 0) {
				return "never";
			}
			int secs = Math.max(0, (tickCount - lastAppliedTick) / 20);
			return secs < 2 ? "just now" : secs + "s ago";
		}

		private String presetSizeText(String name) {
			return name + ": " + modulesFor(name).size();
		}

		private String allSizesText() {
			StringBuilder sb = new StringBuilder();
			for (String name : new String[]{"PvP", "Legit", "Builder", "Miner", "Survival", "All Off"}) {
				if (sb.length() > 0) {
					sb.append(" · ");
				}
				sb.append(presetSizeText(name));
			}
			return sb.toString();
		}

		private String missingText(ModuleManager manager, String name) {
			if (manager == null) {
				return "-";
			}
			StringBuilder sb = new StringBuilder();
			for (String moduleName : modulesFor(name)) {
				if (manager.get(moduleName) == null) {
					if (sb.length() > 0) {
						sb.append(", ");
					}
					sb.append(moduleName);
				}
			}
			return sb.length() == 0 ? "none missing" : sb.toString();
		}

		private String enabledNowText() {
			ModuleManager manager = PrestigeCore.manager();
			return manager == null ? "-" : manager.enabledCount() + " on now";
		}

		private String missingOfLastText() {
			return "Last missing: " + lastMissing;
		}

		private String keepStateText() {
			if (!keepSelf.get()) {
				return "self will turn off";
			}
			return "self stays on";
		}

		private String saveStateText() {
			return saveAfterApply.get() ? "saves after apply" : "no auto-save";
		}

		private String applyShareText() {
			return "applies " + applyCount + " (" + lastAppliedCount + " on last)";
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
			List<String> enable = modulesFor(name);
			for (String moduleName : enable) {
				states.put(moduleName, true);
			}
			String missing = missingText(manager, name);
			lastMissing = missing;
			manager.applyStates(states);
			// Keep the preset applier itself on so the user can switch again without re-enabling.
			if (keepSelf.get()) {
				setEnabled(true, false);
			}
			applyCount++;
			lastApplied = name;
			lastAppliedCount = countOn(states);
			lastAppliedTick = tickCount;
			pushHistory(name + " (" + lastAppliedCount + ")");
			Notifications.push("Preset applied: " + name);
			if (logApplies.get()) {
				PlayerData.logEvent("Preset applied: " + name + " (" + enable.size() + " modules, missing: " + missing + ")");
			}
			ModuleManager m = PrestigeCore.manager();
			if (saveAfterApply.get() && m != null) {
				ConfigManager.save(m);
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || graphics == null || !showHistory.get()) {
				return;
			}
			int x = 8;
			int y = 430;
			int extra = debugHud.get() ? 55 : 0;
			Ctx.fill(graphics, x, y, x + 226, y + 34 + extra, 0xB0101016);
			Ctx.outline(graphics, x, y, 226, 34 + extra, Theme.accent());
			Ctx.drawText(graphics, "Preset: " + preset.get(), x + 4, y + 3, Theme.accent());
			int line = y + 14;
			Ctx.drawText(graphics, "Last: " + lastApplied + " (" + lastAppliedCount + " on, " + agoText() + ")", x + 4, line, 0xFFAAAAAA);
			line += 10;
			Ctx.drawText(graphics, historyText(), x + 4, line, 0xFF666666);
			if (debugHud.get()) {
				line += 10;
				Ctx.drawText(graphics, "Applies: " + applyCount + "  Save: " + saveAfterApply.get() + "  Hist: " + applyHistory.size(), x + 4, line, 0xFF555555);
				line += 10;
				Ctx.drawText(graphics, "In preset: " + modulesFor(preset.get()).size() + "  Missing: " + missingText(PrestigeCore.manager(), preset.get()), x + 4, line, 0xFF444444);
				line += 10;
				Ctx.drawText(graphics, allSizesText() + "  ·  " + enabledNowText(), x + 4, line, 0xFF333333);
				line += 10;
				Ctx.drawText(graphics, missingOfLastText() + "  ·  " + keepStateText() + "  ·  " + saveStateText(), x + 4, line, 0xFF222222);
				line += 10;
				Ctx.drawText(graphics, applyShareText() + "  ·  hist " + applyHistory.size(), x + 4, line, 0xFF111111);
			}
		}
	}
}
