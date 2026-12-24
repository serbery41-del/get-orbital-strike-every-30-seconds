package com.prestige.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Session-scoped shared state: friends/enemies, waypoints, totem-pop counts,
 * packet statistics, CPS samples, the event log and crash diagnostics.
 * Pure Java (no Minecraft types) so it can be exercised head-less.
 */
public final class PlayerData {
	private PlayerData() {
	}

	/** A named world position rendered by the Waypoints module. */
	public record Waypoint(String name, double x, double y, double z, String dimension, int color) {
	}

	public static final Set<String> friends = new HashSet<>();
	public static final Set<String> enemies = new HashSet<>();
	public static final Map<String, Integer> totemPops = new HashMap<>();
	public static final List<Waypoint> waypoints = new ArrayList<>();

	public static String norm(String name) {
		return name == null ? "" : name.trim().toLowerCase();
	}

	public static boolean isFriend(String name) {
		return friends.contains(norm(name));
	}

	public static boolean isEnemy(String name) {
		return enemies.contains(norm(name));
	}

	public static boolean addFriend(String name) {
		String n = norm(name);
		if (n.isEmpty()) {
			return false;
		}
		enemies.remove(n);
		return friends.add(n);
	}

	public static boolean addEnemy(String name) {
		String n = norm(name);
		if (n.isEmpty()) {
			return false;
		}
		friends.remove(n);
		return enemies.add(n);
	}

	public static int recordTotemPop(String name) {
		String n = norm(name);
		int v = totemPops.getOrDefault(n, 0) + 1;
		totemPops.put(n, v);
		return v;
	}

	// --- Session statistics -------------------------------------------------

	public static long sessionStartMs = System.currentTimeMillis();
	public static long ticks;
	public static double distanceTravelled;
	public static long blocksBroken;
	public static long blocksPlaced;
	public static long attacks;
	public static long uses;
	public static long kills;
	public static long deaths;
	public static long jumps;
	public static double totalDamageDealt;
	public static double totalDamageTaken;
	public static long lastTickDurationNs;
	public static double avgTickMs;
	public static int currentFps;
	public static int currentPing = -1;

	public static void recordAttack() {
		attacks++;
		attackTimes.addLast(System.currentTimeMillis());
		pruneTimes(attackTimes);
	}

	public static void recordUse() {
		uses++;
		useTimes.addLast(System.currentTimeMillis());
		pruneTimes(useTimes);
	}

	private static final Deque<Long> attackTimes = new ArrayDeque<>();
	private static final Deque<Long> useTimes = new ArrayDeque<>();

	private static void pruneTimes(Deque<Long> times) {
		long cutoff = System.currentTimeMillis() - 2000;
		while (!times.isEmpty() && times.peekFirst() < cutoff) {
			times.pollFirst();
		}
	}

	public static int clicksPerSecond(boolean attack) {
		Deque<Long> times = attack ? attackTimes : useTimes;
		pruneTimes(times);
		long now = System.currentTimeMillis();
		int count = 0;
		for (long t : times) {
			if (t >= now - 1000) {
				count++;
			}
		}
		return count;
	}

	/** Seconds spent in the current session. */
	public static long sessionSeconds() {
		return Math.max(0, (System.currentTimeMillis() - sessionStartMs) / 1000);
	}

	// --- Packet statistics (fed by the Connection mixin) ---------------------

	public static final Map<String, Long> sentPacketCounts = new LinkedHashMap<>();
	private static final Deque<Long> sentPacketTimes = new ArrayDeque<>();
	private static final Deque<Integer> latencySamples = new ArrayDeque<>();

	public static synchronized void recordSentPacket(String typeName) {
		sentPacketCounts.merge(typeName, 1L, Long::sum);
		long now = System.currentTimeMillis();
		sentPacketTimes.addLast(now);
		long cutoff = now - 5000;
		while (!sentPacketTimes.isEmpty() && sentPacketTimes.peekFirst() < cutoff) {
			sentPacketTimes.pollFirst();
		}
	}

	public static synchronized int sentPacketsPerSecond() {
		long cutoff = System.currentTimeMillis() - 5000;
		while (!sentPacketTimes.isEmpty() && sentPacketTimes.peekFirst() < cutoff) {
			sentPacketTimes.pollFirst();
		}
		return sentPacketTimes.size() / 5;
	}

	public static long sentPacketsTotal() {
		long total = 0;
		for (long v : sentPacketCounts.values()) {
			total += v;
		}
		return total;
	}

	public static void recordLatency(int pingMs) {
		currentPing = pingMs;
		latencySamples.addLast(pingMs);
		while (latencySamples.size() > 120) {
			latencySamples.pollFirst();
		}
	}

	public static List<Integer> latencyHistory() {
		return new ArrayList<>(latencySamples);
	}

	public static int latencyJitter() {
		if (latencySamples.size() < 2) {
			return 0;
		}
		int min = Integer.MAX_VALUE;
		int max = Integer.MIN_VALUE;
		for (int v : latencySamples) {
			min = Math.min(min, v);
			max = Math.max(max, v);
		}
		return max - min;
	}

	public static synchronized void resetPacketStats() {
		sentPacketCounts.clear();
		sentPacketTimes.clear();
	}

	// --- Event log ------------------------------------------------------------

	private static final int MAX_LOG_LINES = 300;
	private static final Deque<String> eventLog = new ArrayDeque<>();
	private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");

	public static void logEvent(String message) {
		String line = LocalTime.now().format(TIME) + " " + message;
		eventLog.addLast(line);
		while (eventLog.size() > MAX_LOG_LINES) {
			eventLog.pollFirst();
		}
	}

	public static List<String> eventLog() {
		return new ArrayList<>(eventLog);
	}

	public static void clearEventLog() {
		eventLog.clear();
	}

	/** Appends timestamped lines to a file under the prestige config directory. */
	public static void appendToLogFile(String fileName, String message) {
		try {
			Path dir = ConfigManager.configDir();
			Files.createDirectories(dir);
			String line = LocalTime.now().format(TIME) + " " + message + System.lineSeparator();
			Files.writeString(dir.resolve(fileName), line, StandardCharsets.UTF_8,
					StandardOpenOption.CREATE, StandardOpenOption.APPEND);
		} catch (Exception ignored) {
			// Logging must never break the client.
		}
	}

	// --- Crash diagnostics -----------------------------------------------------

	public static String lastCrash = "";
	public static int crashCount;

	public static void recordCrash(String source, Throwable t) {
		crashCount++;
		String summary = LocalTime.now().format(TIME) + " [" + source + "] "
				+ t.getClass().getSimpleName() + ": " + String.valueOf(t.getMessage());
		lastCrash = summary;
		logEvent("CRASH " + summary);
		try {
			Path dir = ConfigManager.configDir();
			Files.createDirectories(dir);
			StringBuilder sb = new StringBuilder();
			sb.append(summary).append(System.lineSeparator());
			for (StackTraceElement el : t.getStackTrace()) {
				sb.append("    at ").append(el).append(System.lineSeparator());
				if (sb.length() > 8000) {
					break;
				}
			}
			Files.writeString(dir.resolve("crash-diagnostics.txt"), sb.toString(), StandardCharsets.UTF_8,
					StandardOpenOption.CREATE, StandardOpenOption.APPEND);
		} catch (IOException ignored) {
			// Diagnostics are best-effort.
		}
		System.err.println("[Prestige] " + summary);
		t.printStackTrace();
	}
}
