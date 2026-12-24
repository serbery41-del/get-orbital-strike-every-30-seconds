package com.prestige.core;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import net.minecraft.client.Minecraft;

/**
 * BOB CLIENT automated test-scenario framework.
 *
 * <p>A run: snapshots the initial state, prompts the user through the test,
 * collects client-observable metrics from the analyzer modules, then compares
 * expected vs actual and stores a {@link Report}. Reports contain only values
 * actually recorded during the run; server-side Grim internals are observed
 * only through their client-visible effects (teleport corrections, disconnects,
 * keepalive behaviour) and are labelled as such.
 */
public final class TestFramework {
	private TestFramework() {
	}

	public record CheckResult(String label, String expected, String actual, String verdict) {
	}

	public record Report(String scenarioId, String scenarioName, long startedAtMs, long durationMs,
			String overall, List<CheckResult> checks, Map<String, Double> metrics) {
	}

	public record ScenarioDef(String id, String name, String description, boolean expectedClean,
			String instructions) {
	}

	private static final List<ScenarioDef> SCENARIOS = List.of(
			new ScenarioDef("idle-baseline", "Idle Baseline",
					"Stand still and observe. A healthy connection produces no corrections,",
					true, "Stand perfectly still. Do not move, jump or swing."),
			new ScenarioDef("sprint-consistency", "Sprint Consistency",
					"Hold sprint forward on flat ground and watch for prediction anomalies.",
					true, "Sprint forward continuously on flat ground."),
			new ScenarioDef("jump-cadence", "Jump Cadence",
					"Jump repeatedly in place and measure apex/air-time consistency.",
					true, "Jump repeatedly without moving sideways."),
			new ScenarioDef("attack-cadence", "Attack Cadence",
					"Swing at a steady cadence and measure timing stability.",
					false, "Attack (swing) at a steady rhythm, at least 8 swings."),
			new ScenarioDef("shield-timing", "Shield Timing",
					"Raise your shield and take hits (or simulate) to test block tracking.",
					false, "Hold right-click with a shield to block for a few seconds."),
			new ScenarioDef("latency-sweep", "Latency Sweep",
					"Enable the Network Latency Simulator first, then walk around.",
					false, "Enable 'Network Latency Simulator', then walk forwards."),
			new ScenarioDef("loss-probe", "Packet Loss Probe",
					"Enable the Packet Loss Simulator first, then move around.",
					false, "Enable 'Packet Loss Simulator', then move around."),
			new ScenarioDef("inventory-shuffle", "Inventory Shuffle",
					"Swap hotbar slots and items; external-sync errors should stay at zero.",
					true, "Press 1-9 and Q a few times to shuffle your hotbar."));

	private static ScenarioDef active;
	private static long startMs;
	private static Map<String, Double> baseline;
	private static Report lastReport;
	private static final List<Report> HISTORY = new ArrayList<>();
	private static String prompt = "";

	public static List<ScenarioDef> scenarios() {
		return SCENARIOS;
	}

	public static ScenarioDef definition(String id) {
		for (ScenarioDef d : SCENARIOS) {
			if (d.id().equals(id)) {
				return d;
			}
		}
		return null;
	}

	public static boolean isActive() {
		return active != null;
	}

	public static ScenarioDef active() {
		return active;
	}

	public static boolean activeExpectClean() {
		return active != null && active.expectedClean();
	}

	public static String prompt() {
		return prompt;
	}

	public static Report lastReport() {
		return lastReport;
	}

	public static List<Report> history() {
		return new ArrayList<>(HISTORY);
	}

	public static int durationSeconds() {
		ModuleManager m = PrestigeCore.manager();
		if (m != null) {
			Module sm = m.get("Test Scenario Manager");
			if (sm != null) {
				try {
					Setting<Integer> s = sm.setting("Default Duration Sec");
					if (s != null && s.get() != null) {
						return Math.max(3, s.get());
					}
				} catch (Throwable ignored) {
				}
			}
		}
		return 20;
	}

	public static double progress() {
		if (active == null) {
			return 0.0;
		}
		double total = Math.max(1L, durationSeconds() * 1000L);
		return Math.min(1.0, (System.currentTimeMillis() - startMs) / total);
	}

	public static long remainingMs() {
		if (active == null) {
			return 0L;
		}
		return Math.max(0L, durationSeconds() * 1000L - (System.currentTimeMillis() - startMs));
	}

	public static void start(String id) {
		ScenarioDef def = definition(id);
		if (def == null) {
			return;
		}
		active = def;
		startMs = System.currentTimeMillis();
		baseline = snapshot();
		prompt = def.instructions();
		TestData.record("INFO", "Scenario", "Started '" + def.name() + "' (" + durationSeconds() + "s)");
	}

	public static void abort(String reason) {
		if (active == null) {
			return;
		}
		TestData.record("WARN", "Scenario", "Aborted '" + active.name() + "': " + reason);
		active = null;
		baseline = null;
		prompt = "";
	}

	public static void tick(Minecraft mc) {
		if (active == null) {
			return;
		}
		if (progress() >= 1.0) {
			finish();
		} else {
			prompt = active.instructions() + "  (" + (remainingMs() / 1000) + "s left)";
		}
	}

	/** Test hook: finish the active run immediately (head-less smoke tests). */
	public static void finishForTest() {
		if (active != null) {
			finish();
		}
	}

	private static void finish() {
		ScenarioDef def = active;
		Map<String, Double> end = snapshot();
		Map<String, Double> base = baseline == null ? Map.of() : baseline;
		List<CheckResult> checks = checksFor(def.id(), base, end);
		String overall = "PASS";
		for (CheckResult c : checks) {
			if ("FAIL".equals(c.verdict())) {
				overall = "FAIL";
				break;
			}
			if ("WARN".equals(c.verdict())) {
				overall = "WARN";
			}
		}
		Report report = new Report(def.id(), def.name(), startMs, System.currentTimeMillis() - startMs,
				overall, checks, end);
		lastReport = report;
		HISTORY.add(0, report);
		while (HISTORY.size() > 50) {
			HISTORY.remove(HISTORY.size() - 1);
		}
		TestData.record("FAIL".equals(overall) ? "ALERT" : "INFO", "Scenario",
				"Finished '" + def.name() + "' -> " + overall);
		active = null;
		baseline = null;
		prompt = "";
		if (autoExportEnabled()) {
			try {
				exportReport(report);
			} catch (Throwable ignored) {
			}
		}
	}

	private static boolean autoExportEnabled() {
		ModuleManager m = PrestigeCore.manager();
		if (m != null) {
			Module sm = m.get("Test Scenario Manager");
			if (sm != null) {
				try {
					Setting<Boolean> s = sm.setting("Auto-Export Reports");
					return s != null && Boolean.TRUE.equals(s.get());
				} catch (Throwable ignored) {
				}
			}
		}
		return false;
	}

	public static Map<String, Double> snapshot() {
		Map<String, Double> out = new LinkedHashMap<>();
		out.put("testdata.teleportCorrections", (double) TestData.teleportCorrections);
		out.put("testdata.disconnects", (double) TestData.disconnects);
		out.put("testdata.desyncFlags", (double) TestData.desyncFlags);
		out.put("testdata.falsePositives", (double) TestData.falsePositives);
		out.put("testdata.proxyVil", (double) TestData.proxyVil());
		for (Map.Entry<String, Double> e : PacketHub.summaryMetrics().entrySet()) {
			out.put("packets." + e.getKey(), e.getValue());
		}
		ModuleManager m = PrestigeCore.manager();
		if (m != null) {
			for (Module module : m.modules()) {
				try {
					Map<String, Double> metrics = module.metrics();
					if (metrics != null) {
						for (Map.Entry<String, Double> e : metrics.entrySet()) {
							out.put(module.name + "." + e.getKey(), e.getValue() == null ? 0.0 : e.getValue());
						}
					}
				} catch (Throwable ignored) {
				}
			}
		}
		return out;
	}

	private static double delta(Map<String, Double> end, Map<String, Double> base, String key) {
		return end.getOrDefault(key, 0.0) - base.getOrDefault(key, 0.0);
	}

	private static double val(Map<String, Double> map, String key) {
		return map.getOrDefault(key, 0.0);
	}

	private static String fmt(double v) {
		if (v == Math.rint(v)) {
			return String.valueOf((long) v);
		}
		return String.format(Locale.ROOT, "%.2f", v);
	}

	private static CheckResult check(String label, String expected, String actual, boolean pass, boolean warn) {
		String verdict = pass ? "PASS" : (warn ? "WARN" : "FAIL");
		return new CheckResult(label, expected, actual, verdict);
	}

	/** Static expected-vs-actual checks per scenario (also used for GUI descriptions). */
	public static List<CheckResult> checksFor(String id, Map<String, Double> base, Map<String, Double> end) {
		List<CheckResult> out = new ArrayList<>();
		switch (id) {
			case "idle-baseline" -> {
				double tp = delta(end, base, "testdata.teleportCorrections");
				out.add(check("Teleport corrections", "0", fmt(tp), tp == 0, tp <= 1));
				double dc = delta(end, base, "testdata.disconnects");
				out.add(check("Disconnects", "0", fmt(dc), dc == 0, false));
				double df = delta(end, base, "testdata.desyncFlags");
				out.add(check("Desync flags", "0", fmt(df), df == 0, df <= 2));
			}
			case "sprint-consistency" -> {
				double mm = delta(end, base, "Sprint State Validator.mismatches");
				out.add(check("Sprint mismatches", "0", fmt(mm), mm == 0, mm <= 3));
				double an = delta(end, base, "Movement Prediction Analyzer.anomalies");
				out.add(check("Velocity anomalies", "0", fmt(an), an == 0, an <= 3));
			}
			case "jump-cadence" -> {
				double jumps = delta(end, base, "Jump Physics Tester.jumps");
				out.add(check("Jumps performed", ">= 3", fmt(jumps), jumps >= 3, jumps >= 1));
				double var = val(end, "Jump Physics Tester.apexStddev");
				out.add(check("Apex height stddev", "< 0.25", fmt(var), var < 0.25, var < 0.6));
			}
			case "attack-cadence" -> {
				double swings = delta(end, base, "Attack Timing Analyzer.swings");
				out.add(check("Attack swings", ">= 5", fmt(swings), swings >= 5, swings >= 2));
				double sd = val(end, "Attack Timing Analyzer.intervalStddevMs");
				out.add(check("Interval stddev (ms)", "< 120", fmt(sd), sd < 120, sd < 250));
			}
			case "shield-timing" -> {
				double blocks = delta(end, base, "Shield Interaction Tester.blocks");
				out.add(check("Shield raises", ">= 1", fmt(blocks), blocks >= 1, false));
				double hits = delta(end, base, "Shield Interaction Tester.hitsWhileBlocking");
				out.add(new CheckResult("Hits taken while blocking", "info only", fmt(hits), "INFO"));
			}
			case "latency-sweep" -> {
				double delayed = delta(end, base, "packets.delayedBySim");
				out.add(check("Packets delayed by simulator", "> 0", fmt(delayed), delayed > 0, false));
				double tp = delta(end, base, "testdata.teleportCorrections");
				out.add(check("Teleport corrections", "0", fmt(tp), tp == 0, tp <= 2));
			}
			case "loss-probe" -> {
				double dropped = delta(end, base, "packets.droppedBySim");
				out.add(check("Packets dropped by simulator", "> 0", fmt(dropped), dropped > 0, false));
				double an = delta(end, base, "packets.anomalies");
				out.add(check("Packet anomalies", "low", fmt(an), an <= 5, an <= 20));
			}
			case "inventory-shuffle" -> {
				double swaps = delta(end, base, "Item Swap Consistency Tester.swaps");
				out.add(check("Hotbar swaps observed", ">= 1", fmt(swaps), swaps >= 1, false));
				double ext = delta(end, base, "Inventory Synchronization Tester.externalChanges");
				out.add(check("External inventory changes", "0", fmt(ext), ext == 0, ext <= 2));
			}
			default -> out.add(new CheckResult("Scenario", "defined", "unknown id", "WARN"));
		}
		return out;
	}

	public static List<String> checkDescriptions(String id) {
		List<String> out = new ArrayList<>();
		for (CheckResult c : checksFor(id, Map.of(), Map.of())) {
			out.add(c.label() + ": " + c.expected());
		}
		return out;
	}

	public static Path exportReport(Report report) {
		return exportReport(report, ConfigManager.configDir().resolve("reports"));
	}

	public static Path exportReport(Report report, Path dir) {
		try {
			Files.createDirectories(dir);
			String ts = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
			JsonObject root = new JsonObject();
			root.addProperty("client", "BOB CLIENT (Prestige)");
			root.addProperty("scenarioId", report.scenarioId());
			root.addProperty("scenarioName", report.scenarioName());
			root.addProperty("startedAtMs", report.startedAtMs());
			root.addProperty("durationMs", report.durationMs());
			root.addProperty("overall", report.overall());
			JsonArray arr = new JsonArray();
			for (CheckResult c : report.checks()) {
				JsonObject o = new JsonObject();
				o.addProperty("check", c.label());
				o.addProperty("expected", c.expected());
				o.addProperty("actual", c.actual());
				o.addProperty("verdict", c.verdict());
				arr.add(o);
			}
			root.add("checks", arr);
			JsonObject metrics = new JsonObject();
			if (report.metrics() != null) {
				for (Map.Entry<String, Double> e : report.metrics().entrySet()) {
					metrics.addProperty(e.getKey(), e.getValue());
				}
			}
			root.add("metrics", metrics);
			root.addProperty("note", "Client-recorded observations only. Server-side Grim violation levels are not visible to the client and are never fabricated; teleport corrections / disconnects are client-observable proxies.");
			Gson gson = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
			Path file = dir.resolve("report-" + ts + ".json");
			Files.writeString(file, gson.toJson(root), StandardCharsets.UTF_8);
			return file;
		} catch (Throwable t) {
			return null;
		}
	}

	public static void clearHistory() {
		HISTORY.clear();
		lastReport = null;
	}
}
