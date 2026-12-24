package com.prestige.core;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.client.Minecraft;

/**
 * Shared hub for the BOB CLIENT Grim testing suite: the client-observable
 * detection-event log, session counters, and HUD layout cursor.
 *
 * <p>Everything recorded here comes from the client side only (packet
 * observations, teleport corrections, disconnects, analyzer flags). Server
 * anti-cheat internals (actual Grim violation levels) are never visible to a
 * client and are therefore never fabricated; proxy values are labelled as such.
 */
public final class TestData {
	private TestData() {
	}

	/** One recorded observation. Severity: INFO, WARN, ALERT or CRITICAL. */
	public record Event(long atMs, long sessionMs, String severity, String source, String message) {
	}

	private static final List<Event> EVENTS = new ArrayList<>();
	private static final long SESSION_START = System.currentTimeMillis();

	/** Server teleport corrections observed (position snaps). */
	public static long teleportCorrections;
	/** Server disconnects observed (possible Grim kicks — check server logs). */
	public static long disconnects;
	/** Analyzer-raised desync flags. */
	public static long desyncFlags;
	/** WARN+ events that fired during expected-clean test scenarios. */
	public static long falsePositives;

	private static int hudCursorY = 4;

	public static long sessionStartMs() {
		return SESSION_START;
	}

	public static long elapsedMs() {
		return System.currentTimeMillis() - SESSION_START;
	}

	public static void record(String severity, String source, String message) {
		Event e = new Event(System.currentTimeMillis(), elapsedMs(), severity, source, message);
		synchronized (EVENTS) {
			EVENTS.add(e);
			while (EVENTS.size() > 600) {
				EVENTS.remove(0);
			}
		}
		if (TestFramework.isActive() && TestFramework.activeExpectClean() && isWarnOrWorse(severity)) {
			falsePositives++;
		}
	}

	public static boolean isWarnOrWorse(String severity) {
		return "WARN".equals(severity) || "ALERT".equals(severity) || "CRITICAL".equals(severity);
	}

	public static int severityRank(String severity) {
		return switch (severity == null ? "" : severity) {
			case "INFO" -> 0;
			case "WARN" -> 1;
			case "ALERT" -> 2;
			case "CRITICAL" -> 3;
			default -> 0;
		};
	}

	public static List<Event> events() {
		synchronized (EVENTS) {
			return new ArrayList<>(EVENTS);
		}
	}

	public static List<Event> recentEvents(long withinMs) {
		long now = System.currentTimeMillis();
		List<Event> out = new ArrayList<>();
		synchronized (EVENTS) {
			for (Event e : EVENTS) {
				if (now - e.atMs() <= withinMs) {
					out.add(e);
				}
			}
		}
		return out;
	}

	public static long countSeverity(String minSeverity) {
		int need = severityRank(minSeverity);
		long n = 0;
		synchronized (EVENTS) {
			for (Event e : EVENTS) {
				if (severityRank(e.severity()) >= need) {
					n++;
				}
			}
		}
		return n;
	}

	public static Event lastEvent() {
		synchronized (EVENTS) {
			return EVENTS.isEmpty() ? null : EVENTS.get(EVENTS.size() - 1);
		}
	}

	/**
	 * Client-estimated proxy violation score (NOT a server VL): weighted from
	 * recent events, teleport corrections and disconnects. Decays with the
	 * two-minute event window.
	 */
	public static int proxyVil() {
		int score = 0;
		for (Event e : recentEvents(120_000L)) {
			score += switch (e.severity()) {
				case "WARN" -> 1;
				case "ALERT" -> 3;
				case "CRITICAL" -> 8;
				default -> 0;
			};
		}
		score += (int) Math.min(40, teleportCorrections * 2);
		score += (int) Math.min(60, disconnects * 15);
		return score;
	}

	/** Current round-trip latency from the connection's player list entry, or -1. */
	public static int latencyMs(Minecraft mc) {
		try {
			if (mc != null && mc.player != null && mc.getConnection() != null) {
				var info = mc.getConnection().getPlayerInfo(mc.player.getUUID());
				if (info != null) {
					return info.getLatency();
				}
			}
		} catch (Throwable ignored) {
		}
		return -1;
	}

	// --- HUD cursor -----------------------------------------------------------

	public static void beginHudFrame() {
		hudCursorY = 4;
	}

	/** Returns the next free HUD y (top-left stack) and advances the cursor. */
	public static int hudY(int height) {
		int y = hudCursorY;
		hudCursorY += height + 3;
		return y;
	}

	public static void resetCounters() {
		teleportCorrections = 0;
		disconnects = 0;
		desyncFlags = 0;
		falsePositives = 0;
		synchronized (EVENTS) {
			EVENTS.clear();
		}
	}
}
