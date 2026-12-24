package com.prestige.core;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;

import net.minecraft.client.Minecraft;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;

/**
 * Central packet observation hub for the BOB CLIENT testing suite.
 *
 * <p>All packets are classified and counted (sequence, timing, frequency,
 * keepalive/transaction health). Two transparent test-harness simulators are
 * included because the controlled-testing spec requires configurable latency
 * and packet loss on an authorized test server: when the corresponding module
 * is enabled, outbound movement packets can be delayed or dropped. They are
 * default-off, never touch keepalive/pong traffic, and every simulated packet
 * is counted so results stay reproducible. No packet content is ever forged
 * or reordered beyond delay/drop of the client's own outbound packets.
 */
public final class PacketHub {
	private PacketHub() {
	}

	public record PacketEvent(long seq, long atMs, String type, String dir) {
	}

	private record Delayed(Connection conn, Packet<?> packet, long releaseAtMs) {
	}

	private static final Deque<PacketEvent> RECENT = new ArrayDeque<>();
	private static final Map<String, Long> COUNTS = new HashMap<>();
	private static final Map<String, Long> LAST_SEEN = new HashMap<>();
	private static final Deque<Long> SEND_TIMES = new ArrayDeque<>();
	private static final Deque<Long> RECV_TIMES = new ArrayDeque<>();
	private static final List<Delayed> DELAYED = new ArrayList<>();
	private static final Map<Packet<?>, Long> SEEN_PACKETS = new WeakHashMap<>();
	private static final ThreadLocal<Boolean> BYPASS = ThreadLocal.withInitial(() -> Boolean.FALSE);

	private static long seq;
	private static long sent;
	private static long received;
	private static long anomalies;
	private static long droppedBySim;
	private static long delayedBySim;
	private static long releasedBySim;

	private static long lastKeepaliveAt;
	private static long lastKeepaliveGapMs;
	private static long keepaliveCount;
	private static double kaMinMs = Double.POSITIVE_INFINITY;
	private static double kaMaxMs;
	private static double kaSumMs;

	private static final Map<Integer, Long> PING_RX = new HashMap<>();
	private static long pongCount;
	private static long pongIdMismatches;
	private static double pongMinMs = Double.POSITIVE_INFINITY;
	private static double pongMaxMs;
	private static double pongSumMs;

	private static double lastOutX = Double.NaN;
	private static double lastOutY = Double.NaN;
	private static double lastOutZ = Double.NaN;
	private static float lastOutYaw;
	private static float lastOutPitch;
	private static boolean hasOutgoingMove;

	private static String typeName(Packet<?> p) {
		String n = p.getClass().getName();
		int dot = n.lastIndexOf('.');
		if (dot >= 0) {
			n = n.substring(dot + 1);
		}
		return n.replace('$', '.');
	}

	public static boolean isBypass() {
		return Boolean.TRUE.equals(BYPASS.get());
	}

	private static void setBypass(boolean v) {
		BYPASS.set(v);
	}

	private static synchronized void record(String dir, String type) {
		seq++;
		long now = System.currentTimeMillis();
		RECENT.addLast(new PacketEvent(seq, now, type, dir));
		while (RECENT.size() > 300) {
			RECENT.removeFirst();
		}
		COUNTS.merge(dir + ":" + type, 1L, Long::sum);
		LAST_SEEN.put(type, now);
		if ("SEND".equals(dir)) {
			sent++;
			SEND_TIMES.addLast(now);
			while (!SEND_TIMES.isEmpty() && now - SEND_TIMES.peekFirst() > 5000L) {
				SEND_TIMES.pollFirst();
			}
		} else {
			received++;
			RECV_TIMES.addLast(now);
			while (!RECV_TIMES.isEmpty() && now - RECV_TIMES.peekFirst() > 5000L) {
				RECV_TIMES.pollFirst();
			}
		}
	}

	/** Packet ids / coordinates read reflectively (robust to accessor renames). */
	private static Double readDouble(Object o, String... names) {
		if (o == null) {
			return null;
		}
		for (String name : names) {
			try {
				Field f = findField(o.getClass(), name);
				if (f != null) {
					f.setAccessible(true);
					Object v = f.get(o);
					if (v instanceof Number n) {
						return n.doubleValue();
					}
				}
			} catch (Throwable ignored) {
			}
			try {
				Method m = o.getClass().getMethod(name);
				Object v = m.invoke(o);
				if (v instanceof Number n) {
					return n.doubleValue();
				}
			} catch (Throwable ignored) {
			}
		}
		return null;
	}

	private static Field findField(Class<?> cls, String name) {
		for (Class<?> c = cls; c != null; c = c.getSuperclass()) {
			try {
				return c.getDeclaredField(name);
			} catch (Throwable ignored) {
			}
		}
		return null;
	}

	private static Integer readIntId(Object o) {
		Double d = readDouble(o, "id", "getId");
		return d == null ? null : (int) Math.round(d);
	}

	private static Module module(String name) {
		ModuleManager m = PrestigeCore.manager();
		return m == null ? null : m.get(name);
	}

	@SuppressWarnings("unchecked")
	private static int intSetting(Module module, String name, int def) {
		if (module == null) {
			return def;
		}
		try {
			Setting<Integer> s = module.setting(name);
			return s != null && s.get() != null ? s.get() : def;
		} catch (Throwable t) {
			return def;
		}
	}

	@SuppressWarnings("unchecked")
	private static boolean boolSetting(Module module, String name, boolean def) {
		if (module == null) {
			return def;
		}
		try {
			Setting<Boolean> s = module.setting(name);
			return s != null && s.get() != null ? s.get() : def;
		} catch (Throwable t) {
			return def;
		}
	}

	private static boolean simulatable(String type) {
		return type.startsWith("ServerboundMovePlayerPacket")
				|| type.equals("ServerboundSwingPacket")
				|| type.equals("ServerboundPlayerActionPacket")
				|| type.equals("ServerboundUseItemPacket");
	}

	/**
	 * Observe an outbound packet. Returns true when the packet must be
	 * cancelled because a simulator consumed it (delay queue or loss drop).
	 */
	public static synchronized boolean onSend(Packet<?> packet, Connection conn) {
		if (packet == null) {
			return false;
		}
		String type = typeName(packet);
		record("SEND", type);
		observeOutgoing(packet, type);
		if (!simulatable(type)) {
			return false;
		}
		long now = System.currentTimeMillis();

		Module loss = module("Packet Loss Simulator");
		if (loss != null && loss.enabled) {
			int pct = intSetting(loss, "Loss Percent", 0);
			boolean movementOnly = boolSetting(loss, "Movement Packets Only", true);
			if (pct > 0 && (!movementOnly || type.startsWith("ServerboundMovePlayerPacket"))) {
				if (ThreadLocalRandomHolder.nextInt(100) < pct) {
					droppedBySim++;
					return true;
				}
			}
		}

		Module latency = module("Network Latency Simulator");
		if (latency != null && latency.enabled) {
			int delay = intSetting(latency, "Delay Ms", 0);
			int jitter = intSetting(latency, "Jitter Ms", 0);
			boolean movementOnly = boolSetting(latency, "Movement Packets Only", true);
			if (delay > 0 && (!movementOnly || type.startsWith("ServerboundMovePlayerPacket"))) {
				long extra = jitter > 0 ? ThreadLocalRandomHolder.nextInt(jitter + 1) : 0L;
				DELAYED.add(new Delayed(conn, packet, now + delay + extra));
				delayedBySim++;
				return true;
			}
		}
		return false;
	}

	private static void observeOutgoing(Packet<?> packet, String type) {
		if (type.startsWith("ServerboundMovePlayerPacket")) {
			Double x = readDouble(packet, "x", "getX");
			Double y = readDouble(packet, "y", "getY");
			Double z = readDouble(packet, "z", "getZ");
			Double yaw = readDouble(packet, "yRot", "getYRot", "yaw");
			Double pitch = readDouble(packet, "xRot", "getXRot", "pitch");
			if (x != null) {
				lastOutX = x;
				hasOutgoingMove = true;
			}
			if (y != null) {
				lastOutY = y;
			}
			if (z != null) {
				lastOutZ = z;
			}
			if (yaw != null) {
				lastOutYaw = yaw.floatValue();
			}
			if (pitch != null) {
				lastOutPitch = pitch.floatValue();
			}
		} else if (type.equals("ServerboundPongPacket")) {
			Integer id = readIntId(packet);
			Long rxAt = id == null ? null : PING_RX.remove(id);
			if (id != null && rxAt != null) {
				double rtt = System.currentTimeMillis() - rxAt;
				pongCount++;
				pongSumMs += rtt;
				pongMinMs = Math.min(pongMinMs, rtt);
				pongMaxMs = Math.max(pongMaxMs, rtt);
			} else {
				pongIdMismatches++;
				anomalies++;
			}
		}
	}

	/** Observe an inbound packet (deduplicated across mixin entry points). */
	public static synchronized void onReceive(Packet<?> packet) {
		if (packet == null) {
			return;
		}
		long now = System.currentTimeMillis();
		Long seenAt = SEEN_PACKETS.get(packet);
		if (seenAt != null && now - seenAt < 1500L) {
			return;
		}
		SEEN_PACKETS.put(packet, now);
		String type = typeName(packet);
		record("RECV", type);

		if (type.equals("ClientboundKeepAlivePacket")) {
			if (lastKeepaliveAt != 0L) {
				double gap = now - lastKeepaliveAt;
				lastKeepaliveGapMs = (long) gap;
				keepaliveCount++;
				kaSumMs += gap;
				kaMinMs = Math.min(kaMinMs, gap);
				kaMaxMs = Math.max(kaMaxMs, gap);
				if (gap > 30_000L) {
					anomalies++;
					TestData.record("WARN", "Packets", "Keepalive gap " + (gap / 1000) + "s (expected ~15-20s)");
				}
			} else {
				keepaliveCount++;
			}
			lastKeepaliveAt = now;
		} else if (type.equals("ClientboundPingPacket")) {
			Integer id = readIntId(packet);
			if (id != null) {
				PING_RX.put(id, now);
			}
		} else if (type.equals("ClientboundPlayerPositionPacket")
				|| type.equals("ClientboundTeleportEntityPacket")) {
			observeTeleport(packet, type);
		}
	}

	private static void observeTeleport(Packet<?> packet, String type) {
		try {
			Minecraft mc = Minecraft.getInstance();
			if (mc == null || mc.player == null) {
				return;
			}
			Double x = readDouble(packet, "x", "getX");
			Double y = readDouble(packet, "y", "getY");
			Double z = readDouble(packet, "z", "getZ");
			if (x == null || y == null || z == null) {
				return;
			}
			var pos = mc.player.position();
			double dx = x - pos.x;
			double dy = y - pos.y;
			double dz = z - pos.z;
			double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
			if (dist > 4.0) {
				TestData.teleportCorrections++;
				TestData.record("ALERT", "Server",
						"Teleport correction (" + type.replace("Clientbound", "").replace("Packet", "")
								+ ", moved " + String.format(Locale.ROOT, "%.1f", dist) + " blocks)");
			}
		} catch (Throwable ignored) {
		}
	}

	public static synchronized void onDisconnect(String reason) {
		TestData.disconnects++;
		String msg = reason == null || reason.isBlank() ? "unknown reason" : reason;
		if (msg.length() > 120) {
			msg = msg.substring(0, 120) + "...";
		}
		TestData.record("CRITICAL", "Server", "Disconnected: " + msg);
	}

	/** Release delayed packets whose time has come. Called once per client tick. */
	public static synchronized void tick(Minecraft mc) {
		if (DELAYED.isEmpty()) {
			return;
		}
		long now = System.currentTimeMillis();
		List<Delayed> due = new ArrayList<>();
		DELAYED.removeIf(d -> {
			if (now >= d.releaseAtMs()) {
				due.add(d);
				return true;
			}
			return false;
		});
		for (Delayed d : due) {
			releasedBySim++;
			if (d.conn() == null || d.packet() == null) {
				continue;
			}
			setBypass(true);
			try {
				d.conn().send(d.packet());
			} catch (Throwable ignored) {
			} finally {
				setBypass(false);
			}
		}
	}

	// --- Stats accessors --------------------------------------------------------

	public static synchronized long sent() {
		return sent;
	}

	public static synchronized long received() {
		return received;
	}

	public static synchronized long anomalies() {
		return anomalies;
	}

	public static synchronized long droppedBySim() {
		return droppedBySim;
	}

	public static synchronized long delayedBySim() {
		return delayedBySim;
	}

	public static synchronized long releasedBySim() {
		return releasedBySim;
	}

	public static synchronized int queuedDelayed() {
		return DELAYED.size();
	}

	public static synchronized double packetsPerSecond() {
		long now = System.currentTimeMillis();
		while (!SEND_TIMES.isEmpty() && now - SEND_TIMES.peekFirst() > 5000L) {
			SEND_TIMES.pollFirst();
		}
		while (!RECV_TIMES.isEmpty() && now - RECV_TIMES.peekFirst() > 5000L) {
			RECV_TIMES.pollFirst();
		}
		return (SEND_TIMES.size() + RECV_TIMES.size()) / 5.0;
	}

	public static synchronized long typeCount(String dir, String type) {
		return COUNTS.getOrDefault(dir + ":" + type, 0L);
	}

	public static synchronized List<Map.Entry<String, Long>> topTypes(String dir, int n) {
		List<Map.Entry<String, Long>> out = new ArrayList<>();
		for (Map.Entry<String, Long> e : COUNTS.entrySet()) {
			if (e.getKey().startsWith(dir + ":")) {
				out.add(Map.entry(e.getKey().substring(dir.length() + 1), e.getValue()));
			}
		}
		out.sort((a, b) -> Long.compare(b.getValue(), a.getValue()));
		return out.size() > n ? new ArrayList<>(out.subList(0, n)) : out;
	}

	public static synchronized List<PacketEvent> recent(int n) {
		List<PacketEvent> all = new ArrayList<>(RECENT);
		return all.size() > n ? new ArrayList<>(all.subList(all.size() - n, all.size())) : all;
	}

	public static synchronized List<PacketEvent> recentOfType(String dir, String contains, int n) {
		List<PacketEvent> out = new ArrayList<>();
		for (PacketEvent e : RECENT) {
			if (e.dir().equals(dir) && e.type().contains(contains)) {
				out.add(e);
			}
		}
		return out.size() > n ? new ArrayList<>(out.subList(out.size() - n, out.size())) : out;
	}

	public static synchronized long keepaliveCount() {
		return keepaliveCount;
	}

	public static synchronized long lastKeepaliveGapMs() {
		return lastKeepaliveGapMs;
	}

	public static synchronized long millisSinceKeepalive() {
		return lastKeepaliveAt == 0L ? -1L : System.currentTimeMillis() - lastKeepaliveAt;
	}

	public static synchronized double keepaliveAvgMs() {
		return keepaliveCount == 0 ? 0.0 : kaSumMs / Math.max(1, keepaliveCount - 1);
	}

	public static synchronized double keepaliveMinMs() {
		return keepaliveCount < 2 || Double.isInfinite(kaMinMs) ? 0.0 : kaMinMs;
	}

	public static synchronized double keepaliveMaxMs() {
		return keepaliveCount < 2 ? 0.0 : kaMaxMs;
	}

	public static synchronized long pongCount() {
		return pongCount;
	}

	public static synchronized long pongIdMismatches() {
		return pongIdMismatches;
	}

	public static synchronized double pongAvgMs() {
		return pongCount == 0 ? 0.0 : pongSumMs / pongCount;
	}

	public static synchronized double pongMinMs() {
		return pongCount == 0 || Double.isInfinite(pongMinMs) ? 0.0 : pongMinMs;
	}

	public static synchronized double pongMaxMs() {
		return pongCount == 0 ? 0.0 : pongMaxMs;
	}

	public static synchronized boolean hasOutgoingMove() {
		return hasOutgoingMove;
	}

	public static synchronized double lastOutX() {
		return lastOutX;
	}

	public static synchronized double lastOutY() {
		return lastOutY;
	}

	public static synchronized double lastOutZ() {
		return lastOutZ;
	}

	public static synchronized float lastOutYaw() {
		return lastOutYaw;
	}

	public static synchronized float lastOutPitch() {
		return lastOutPitch;
	}

	public static synchronized Map<String, Double> summaryMetrics() {
		Map<String, Double> m = new LinkedHashMap<>();
		m.put("sent", (double) sent);
		m.put("received", (double) received);
		m.put("pps", packetsPerSecond());
		m.put("anomalies", (double) anomalies);
		m.put("keepalives", (double) keepaliveCount);
		m.put("pongAvgMs", pongAvgMs());
		m.put("droppedBySim", (double) droppedBySim);
		m.put("delayedBySim", (double) delayedBySim);
		return m;
	}

	public static synchronized void resetStats() {
		RECENT.clear();
		COUNTS.clear();
		LAST_SEEN.clear();
		SEND_TIMES.clear();
		RECV_TIMES.clear();
		DELAYED.clear();
		seq = 0;
		sent = 0;
		received = 0;
		anomalies = 0;
		droppedBySim = 0;
		delayedBySim = 0;
		releasedBySim = 0;
		lastKeepaliveAt = 0;
		lastKeepaliveGapMs = 0;
		keepaliveCount = 0;
		kaMinMs = Double.POSITIVE_INFINITY;
		kaMaxMs = 0;
		kaSumMs = 0;
		PING_RX.clear();
		pongCount = 0;
		pongIdMismatches = 0;
		pongMinMs = Double.POSITIVE_INFINITY;
		pongMaxMs = 0;
		pongSumMs = 0;
		hasOutgoingMove = false;
	}

	/** Small indirection so tests can seed randomness deterministically if needed. */
	private static final class ThreadLocalRandomHolder {
		static int nextInt(int bound) {
			return java.util.concurrent.ThreadLocalRandom.current().nextInt(bound);
		}
	}
}
