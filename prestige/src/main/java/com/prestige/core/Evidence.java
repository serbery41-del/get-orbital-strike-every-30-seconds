package com.prestige.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.Map;
import java.util.stream.Stream;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import net.minecraft.client.Minecraft;

/**
 * Evidence bundles for the BOB CLIENT testing suite: a JSON snapshot of the
 * recorded event log, packet statistics, per-module metrics and player/server
 * state at capture time. Written under {@code <config>/prestige/evidence/}.
 * Everything in a bundle was actually recorded during the session.
 */
public final class Evidence {
	private Evidence() {
	}

	public static Path evidenceDir() {
		return ConfigManager.configDir().resolve("evidence");
	}

	public static Path capture(String kind) {
		try {
			Path dir = evidenceDir();
			Files.createDirectories(dir);
			String ts = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
			JsonObject root = new JsonObject();
			root.addProperty("kind", kind == null ? "manual" : kind);
			root.addProperty("capturedAt", ts);
			root.addProperty("client", "BOB CLIENT (Prestige)");
			root.addProperty("sessionMs", TestData.elapsedMs());

			JsonObject counters = new JsonObject();
			counters.addProperty("teleportCorrections", TestData.teleportCorrections);
			counters.addProperty("disconnects", TestData.disconnects);
			counters.addProperty("desyncFlags", TestData.desyncFlags);
			counters.addProperty("falsePositives", TestData.falsePositives);
			counters.addProperty("proxyVil", TestData.proxyVil());
			root.add("counters", counters);

			JsonArray events = new JsonArray();
			for (TestData.Event e : TestData.events()) {
				JsonObject o = new JsonObject();
				o.addProperty("atMs", e.atMs());
				o.addProperty("sessionMs", e.sessionMs());
				o.addProperty("severity", e.severity());
				o.addProperty("source", e.source());
				o.addProperty("message", e.message());
				events.add(o);
			}
			root.add("events", events);

			JsonObject packets = new JsonObject();
			for (Map.Entry<String, Double> e : PacketHub.summaryMetrics().entrySet()) {
				packets.addProperty(e.getKey(), e.getValue());
			}
			root.add("packets", packets);

			JsonObject metrics = new JsonObject();
			ModuleManager manager = PrestigeCore.manager();
			if (manager != null) {
				for (Module module : manager.modules()) {
					try {
						Map<String, Double> mm = module.metrics();
						if (mm != null && !mm.isEmpty()) {
							JsonObject mo = new JsonObject();
							for (Map.Entry<String, Double> e : mm.entrySet()) {
								mo.addProperty(e.getKey(), e.getValue() == null ? 0.0 : e.getValue());
							}
							metrics.add(module.name, mo);
						}
					} catch (Throwable ignored) {
					}
				}
			}
			root.add("moduleMetrics", metrics);

			JsonObject player = new JsonObject();
			try {
				Minecraft mc = Minecraft.getInstance();
				if (mc != null && mc.player != null) {
					player.addProperty("name", mc.player.getName().getString());
					player.addProperty("health", mc.player.getHealth());
					player.addProperty("x", mc.player.position().x);
					player.addProperty("y", mc.player.position().y);
					player.addProperty("z", mc.player.position().z);
					player.addProperty("onGround", mc.player.onGround());
					player.addProperty("latencyMs", TestData.latencyMs(mc));
				}
			} catch (Throwable ignored) {
			}
			root.add("player", player);

			if (TestFramework.lastReport() != null) {
				root.addProperty("lastScenario", TestFramework.lastReport().scenarioName());
				root.addProperty("lastScenarioVerdict", TestFramework.lastReport().overall());
			}

			Gson gson = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
			Path file = dir.resolve("evidence-" + ts + ".json");
			Files.writeString(file, gson.toJson(root), StandardCharsets.UTF_8);
			return file;
		} catch (Throwable t) {
			return null;
		}
	}

	public static Path latest() {
		try {
			Path dir = evidenceDir();
			if (!Files.exists(dir)) {
				return null;
			}
			try (Stream<Path> stream = Files.list(dir)) {
				return stream.filter(p -> p.getFileName().toString().endsWith(".json"))
						.max(Comparator.comparing(p -> p.getFileName().toString()))
						.orElse(null);
			}
		} catch (Throwable ignored) {
			return null;
		}
	}

	/** Reads the counters object out of an evidence file (for Detection Comparison). */
	public static JsonObject loadCounters(Path file) {
		if (file == null) {
			return null;
		}
		try {
			String text = Files.readString(file, StandardCharsets.UTF_8);
			JsonObject root = JsonParser.parseString(text).getAsJsonObject();
			return root.has("counters") ? root.getAsJsonObject("counters") : null;
		} catch (Throwable ignored) {
			return null;
		}
	}

	public static long counterValue(JsonObject counters, String key) {
		if (counters == null || !counters.has(key)) {
			return 0L;
		}
		try {
			return counters.get(key).getAsLong();
		} catch (Throwable t) {
			return 0L;
		}
	}
}
