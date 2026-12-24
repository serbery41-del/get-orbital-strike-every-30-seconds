package com.prestige.modules;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;

import com.prestige.core.Category;
import com.prestige.core.ConfigManager;
import com.prestige.core.Ctx;
import com.prestige.core.Evidence;
import com.prestige.core.Module;
import com.prestige.core.PacketHub;
import com.prestige.core.PrestigeCore;
import com.prestige.core.Setting;
import com.prestige.core.TestData;
import com.prestige.core.TestFramework;
import com.prestige.core.Theme;

/**
 * BOB CLIENT Grim compatibility & testing suite (for authorized private test
 * servers only): 49 client-side analyzers that measure combat, movement,
 * packet, inventory and detection-proxy signals and feed the automated
 * {@link TestFramework}. Nothing here sends forged packets, evades anti-cheat
 * checks, or fabricates server results; the latency/loss simulators only
 * delay or drop the client's own outbound movement packets, transparently
 * and only while explicitly enabled for a test run.
 */
public final class GrimTestModules {
	private GrimTestModules() {
	}

	// --- shared helpers ---------------------------------------------------------

	static String itemPath(ItemStack s) {
		if (s == null || s.isEmpty()) {
			return "";
		}
		try {
			Object key = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(s.getItem());
			if (key != null) {
				String v = key.toString();
				int i = v.indexOf(':');
				return i >= 0 ? v.substring(i + 1) : v;
			}
		} catch (Throwable ignored) {
		}
		return s.getItem().getClass().getSimpleName().toLowerCase(Locale.ROOT);
	}

	static Map<String, Double> metricsOf(Object... pairs) {
		Map<String, Double> m = new LinkedHashMap<>();
		for (int i = 0; i + 1 < pairs.length; i += 2) {
			String k = String.valueOf(pairs[i]);
			Object v = pairs[i + 1];
			m.put(k, v instanceof Number n ? n.doubleValue() : 0.0);
		}
		return m;
	}

	static String f2(double v) {
		if (Double.isNaN(v) || Double.isInfinite(v)) {
			return "-";
		}
		if (v == Math.rint(v)) {
			return String.valueOf((long) v);
		}
		return String.format(Locale.ROOT, "%.2f", v);
	}

	static double stddev(List<Double> values) {
		if (values.size() < 2) {
			return 0.0;
		}
		double mean = 0;
		for (double v : values) {
			mean += v;
		}
		mean /= values.size();
		double var = 0;
		for (double v : values) {
			var += (v - mean) * (v - mean);
		}
		return Math.sqrt(var / values.size());
	}

	static double mean(List<Double> values) {
		if (values.isEmpty()) {
			return 0.0;
		}
		double s = 0;
		for (double v : values) {
			s += v;
		}
		return s / values.size();
	}

	static void drawHud(GuiGraphicsExtractor g, String title, List<String> lines) {
		if (g == null || lines.isEmpty()) {
			return;
		}
		int w = Ctx.textWidth(title) + 16;
		for (String l : lines) {
			w = Math.max(w, Ctx.textWidth(l) + 12);
		}
		int h = lines.size() * 10 + 16;
		int y = TestData.hudY(h);
		Ctx.fill(g, 4, y, 4 + w, y + h, 0xB0081424);
		Ctx.outline(g, 4, y, w, h, Theme.accent());
		Ctx.drawText(g, title, 8, y + 3, Theme.accent());
		int ly = y + 14;
		for (String l : lines) {
			Ctx.drawText(g, l, 8, ly, 0xFFD6E6F2);
			ly += 10;
		}
	}

	static Entity crosshairEntity(Minecraft mc) {
		try {
			if (mc != null && mc.hitResult instanceof EntityHitResult ehr) {
				return ehr.getEntity();
			}
		} catch (Throwable ignored) {
		}
		return null;
	}

	static int selectedSlot(Minecraft mc) {
		try {
			Object inv = mc.player.getInventory();
			Field f = Ctx.findField(inv.getClass(), "selected");
			if (f != null) {
				f.setAccessible(true);
				return f.getInt(inv);
			}
		} catch (Throwable ignored) {
		}
		return -1;
	}

	static List<String> inventorySnapshot(Minecraft mc) {
		List<String> out = new ArrayList<>();
		try {
			var inv = mc.player.getInventory();
			int n = inv.getContainerSize();
			for (int i = 0; i < n; i++) {
				ItemStack st = inv.getItem(i);
				out.add(st == null || st.isEmpty() ? "-" : itemPath(st) + "x" + st.getCount());
			}
		} catch (Throwable ignored) {
		}
		return out;
	}

	static String serverAddress(Minecraft mc) {
		try {
			if (mc != null && mc.getConnection() != null && mc.getConnection().getConnection() != null) {
				return String.valueOf(mc.getConnection().getConnection().getRemoteAddress());
			}
		} catch (Throwable ignored) {
		}
		return "singleplayer";
	}

	// =========================================================================
	// Combat Testing (1-10)
	// =========================================================================

	public static final class AttackTimingAnalyzer extends Module {
		private final Setting.IntSetting warnMs = int_("Warn Interval Ms", 120, 0, 2000);
		private final Setting.BoolSetting showLog = bool("Show Recent Intervals", true);
		private final Deque<Long> times = new ArrayDeque<>();
		private boolean prevAttack;
		private double stddevMs;
		private double avgMs;
		private long swings;

		public AttackTimingAnalyzer() {
			super("Attack Timing Analyzer", "Measures swing intervals and cadence stability.", Category.COMBAT_TESTING);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			boolean atk = mc.options.keyAttack.isDown();
			if (atk && !prevAttack) {
				times.addLast(System.currentTimeMillis());
				swings++;
				while (times.size() > 40) {
					times.removeFirst();
				}
			}
			prevAttack = atk;
			List<Double> gaps = new ArrayList<>();
			Long prev = null;
			for (Long t : times) {
				if (prev != null) {
					gaps.add((double) (t - prev));
				}
				prev = t;
			}
			avgMs = mean(gaps);
			stddevMs = stddev(gaps);
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled) {
				return;
			}
			List<String> lines = new ArrayList<>();
			lines.add("Swings: " + swings);
			lines.add("Avg interval: " + f2(avgMs) + "ms" + (stddevMs > warnMs.get() ? " (unstable)" : ""));
			lines.add("Stddev: " + f2(stddevMs) + "ms");
			drawHud(g, "Attack Timing", lines);
		}

		@Override
		public Map<String, Double> metrics() {
			return metricsOf("swings", (double) swings, "intervalStddevMs", stddevMs, "avgIntervalMs", avgMs);
		}
	}

	public static final class CriticalHitValidation extends Module {
		private final Setting.BoolSetting fallingOnly = bool("Falling Required", true);
		private final Setting.BoolSetting showFailed = bool("Show Failed Crits", true);
		private boolean prevAttack;
		private long attempts;
		private long valid;
		private long invalid;
		private String last = "-";

		public CriticalHitValidation() {
			super("Critical Hit Validation", "Checks whether attacks satisfy vanilla critical-hit conditions.", Category.COMBAT_TESTING);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			boolean atk = mc.options.keyAttack.isDown();
			if (atk && !prevAttack) {
				var p = mc.player;
				boolean crit = p.fallDistance > 0 && !p.onGround() && !p.isInWater()
						&& !p.onClimbable() && !p.isFallFlying();
				if (fallingOnly.get() && !crit) {
					invalid++;
					last = "no crit (fall=" + f2(p.fallDistance) + ")";
					if (showFailed.get()) {
						TestData.record("INFO", "Combat", "Non-crit swing while falling=" + crit);
					}
				} else if (crit) {
					valid++;
					last = "crit OK";
				}
				attempts++;
			}
			prevAttack = atk;
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled) {
				return;
			}
			drawHud(g, "Crit Validation", List.of(
					"Attempts: " + attempts + "  Valid: " + valid,
					"Invalid: " + invalid,
					"Last: " + last));
		}

		@Override
		public Map<String, Double> metrics() {
			return metricsOf("attempts", (double) attempts, "valid", (double) valid, "invalid", (double) invalid);
		}
	}

	public static final class MaceInteractionTester extends Module {
		private final Setting.DoubleSetting minFall = dbl("Min Fall Distance", 1.5, 0.0, 10.0, 0.5);
		private final Setting.BoolSetting trackSmash = bool("Track Smash Attacks", true);
		private boolean prevAttack;
		private long smashes;
		private long swingsWithMace;
		private double lastDensity;

		public MaceInteractionTester() {
			super("Mace Interaction Tester", "Detects mace smash attacks and measures fall-density conditions.", Category.COMBAT_TESTING);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			boolean atk = mc.options.keyAttack.isDown();
			if (atk && !prevAttack) {
				String main = itemPath(mc.player.getMainHandItem());
				if (main.contains("mace")) {
					swingsWithMace++;
					if (trackSmash.get() && mc.player.fallDistance >= minFall.get()) {
						smashes++;
						lastDensity = mc.player.getDeltaMovement().length();
						TestData.record("INFO", "Combat",
								"Mace smash at fall " + f2(mc.player.fallDistance)
										+ " speed " + f2(lastDensity));
					}
				}
			}
			prevAttack = atk;
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled) {
				return;
			}
			drawHud(g, "Mace Tester", List.of(
					"Holding mace: " + itemPath(mcSafe()).contains("mace"),
					"Swings: " + swingsWithMace + "  Smashes: " + smashes,
					"Last speed: " + f2(lastDensity)));
		}

		private ItemStack mcSafe() {
			try {
				return Minecraft.getInstance().player.getMainHandItem();
			} catch (Throwable t) {
				return ItemStack.EMPTY;
			}
		}

		@Override
		public Map<String, Double> metrics() {
			return metricsOf("smashes", (double) smashes, "swingsWithMace", (double) swingsWithMace);
		}
	}

	public static final class ShieldInteractionTester extends Module {
		private final Setting.BoolSetting trackBlocks = bool("Track Blocks", true);
		private final Setting.BoolSetting warnHits = bool("Warn Hits While Blocking", true);
		private boolean wasBlocking;
		private boolean wasHurt;
		private boolean hadShield;
		private long blocks;
		private long hitsWhileBlocking;
		private long broken;

		public ShieldInteractionTester() {
			super("Shield Interaction Tester", "Tracks shield raises, hits taken while blocking, and breaks.", Category.COMBAT_TESTING);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			var p = mc.player;
			boolean blocking = p.isBlocking();
			if (blocking && !wasBlocking && trackBlocks.get()) {
				blocks++;
			}
			boolean hurt = p.hurtTime > 0;
			if (hurt && !wasHurt && blocking) {
				hitsWhileBlocking++;
				if (warnHits.get()) {
					TestData.record("WARN", "Combat", "Damage taken while blocking");
				}
			}
			wasBlocking = blocking;
			wasHurt = hurt;
			boolean shieldNow = itemPath(p.getOffhandItem()).contains("shield")
					|| itemPath(p.getMainHandItem()).contains("shield");
			if (hadShield && !shieldNow) {
				broken++;
				TestData.record("ALERT", "Combat", "Shield disappeared (broken or swapped away)");
			}
			hadShield = shieldNow;
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled) {
				return;
			}
			drawHud(g, "Shield Tester", List.of(
					"Blocks: " + blocks + "  Broken: " + broken,
					"Hits while blocking: " + hitsWhileBlocking));
		}

		@Override
		public Map<String, Double> metrics() {
			return metricsOf("blocks", (double) blocks, "hitsWhileBlocking", (double) hitsWhileBlocking,
					"broken", (double) broken);
		}
	}

	public static final class KnockbackConsistencyTester extends Module {
		private final Setting.DoubleSetting warnStddev = dbl("Warn Stddev", 0.15, 0.0, 1.0, 0.05);
		private final Setting.BoolSetting recordAll = bool("Record All Hits", true);
		private final List<Double> samples = new ArrayList<>();
		private boolean wasHurt;

		public KnockbackConsistencyTester() {
			super("Knockback Consistency Tester", "Samples knockback velocity on damage and measures variance.", Category.COMBAT_TESTING);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			var p = mc.player;
			boolean hurt = p.hurtTime > 0;
			if (hurt && !wasHurt) {
				Vec3 v = p.getDeltaMovement();
				double horiz = Math.sqrt(v.x * v.x + v.z * v.z);
				samples.add(horiz);
				while (samples.size() > 60) {
					samples.remove(0);
				}
				if (!recordAll.get() && stddev(samples) > warnStddev.get()) {
					TestData.record("WARN", "Combat", "Knockback velocity variance high");
				}
			}
			wasHurt = hurt;
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled) {
				return;
			}
			drawHud(g, "Knockback Tester", List.of(
					"Samples: " + samples.size(),
					"Avg velocity: " + f2(mean(samples)),
					"Stddev: " + f2(stddev(samples)) + (stddev(samples) > warnStddev.get() ? " (high)" : "")));
		}

		@Override
		public Map<String, Double> metrics() {
			return metricsOf("samples", (double) samples.size(), "avgVelocity", mean(samples), "stddev", stddev(samples));
		}
	}

	public static final class CombatCooldownAnalyzer extends Module {
		private final Setting.IntSetting sampleEvery = int_("Sample Interval Ticks", 2, 1, 20);
		private final Setting.BoolSetting showFull = bool("Show Full-Charge %", true);
		private long samples;
		private long fullSamples;
		private double minScale = 1.0;
		private double maxScale;
		private double sumScale;

		public CombatCooldownAnalyzer() {
			super("Combat Cooldown Analyzer", "Samples attack-strength recharge while in combat.", Category.COMBAT_TESTING);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc) || !every(Math.max(1, sampleEvery.get()), 0)) {
				return;
			}
			double s = mc.player.getAttackStrengthScale(0.5f);
			samples++;
			sumScale += s;
			minScale = Math.min(minScale, s);
			maxScale = Math.max(maxScale, s);
			if (s >= 1.0) {
				fullSamples++;
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled) {
				return;
			}
			double avg = samples == 0 ? 0 : sumScale / samples;
			double fullPct = samples == 0 ? 0 : fullSamples * 100.0 / samples;
			List<String> lines = new ArrayList<>();
			lines.add("Samples: " + samples + "  Avg: " + f2(avg));
			lines.add("Range: " + f2(minScale) + " - " + f2(maxScale));
			if (showFull.get()) {
				lines.add("Full charge: " + f2(fullPct) + "%");
			}
			drawHud(g, "Cooldown Analyzer", lines);
		}

		@Override
		public Map<String, Double> metrics() {
			return metricsOf("samples", (double) samples, "avgScale", samples == 0 ? 0 : sumScale / samples);
		}
	}

	public static final class EntityInteractionLogger extends Module {
		private final Setting.BoolSetting logPlayers = bool("Log Players", true);
		private final Setting.IntSetting maxDist = int_("Max Distance", 32, 4, 128);
		private Entity lastTarget;
		private long changes;
		private String lastInfo = "nothing targeted";

		public EntityInteractionLogger() {
			super("Entity Interaction Logger", "Logs crosshair target changes with type and distance.", Category.COMBAT_TESTING);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			Entity e = crosshairEntity(mc);
			if (e != lastTarget) {
				lastTarget = e;
				if (e != null) {
					double dist = e.distanceTo(mc.player);
					if (dist <= maxDist.get()) {
						changes++;
						String kind = e.getClass().getSimpleName();
						lastInfo = kind + " @ " + f2(dist) + "m";
						TestData.record("INFO", "Combat", "Target: " + kind + " (" + f2(dist) + "m)");
					}
				} else {
					lastInfo = "nothing targeted";
				}
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled) {
				return;
			}
			drawHud(g, "Entity Logger", List.of(
					"Target: " + lastInfo,
					"Changes: " + changes));
		}

		@Override
		public Map<String, Double> metrics() {
			return metricsOf("changes", (double) changes);
		}
	}

	public static final class TargetSynchronizationTester extends Module {
		private final Setting.DoubleSetting tolerance = dbl("Distance Tolerance", 1.0, 0.0, 10.0, 0.5);
		private final Setting.IntSetting interval = int_("Sample Interval Ticks", 5, 1, 40);
		private long samples;
		private long mismatches;
		private double lastDelta;

		public TargetSynchronizationTester() {
			super("Target Synchronization Tester", "Compares crosshair target with the nearest entity.", Category.COMBAT_TESTING);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc) || !every(Math.max(1, interval.get()), 1)) {
				return;
			}
			Entity cross = crosshairEntity(mc);
			Entity nearest = null;
			double best = Double.MAX_VALUE;
			try {
				for (Entity e : mc.level.entitiesForRendering()) {
					if (e == mc.player || !e.isAlive()) {
						continue;
					}
					double d = e.distanceTo(mc.player);
					if (d < best) {
						best = d;
						nearest = e;
					}
				}
			} catch (Throwable ignored) {
			}
			samples++;
			if (cross != null && nearest != null && cross != nearest) {
				double delta = Math.abs(cross.distanceTo(mc.player) - best);
				lastDelta = delta;
				if (delta > tolerance.get()) {
					mismatches++;
				}
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled) {
				return;
			}
			drawHud(g, "Target Sync", List.of(
					"Samples: " + samples + "  Mismatches: " + mismatches,
					"Last delta: " + f2(lastDelta)));
		}

		@Override
		public Map<String, Double> metrics() {
			return metricsOf("samples", (double) samples, "mismatches", (double) mismatches);
		}
	}

	public static final class HitRegistrationAnalyzer extends Module {
		private final Setting.IntSetting windowMs = int_("Confirm Window Ms", 250, 50, 1000);
		private final Setting.DoubleSetting range = dbl("Max Range", 3.2, 1.0, 6.0, 0.1);
		private boolean prevAttack;
		private Entity pending;
		private long pendingAt;
		private long swings;
		private long registered;
		private long missed;

		public HitRegistrationAnalyzer() {
			super("Hit Registration Analyzer", "Verifies swings against a targeted entity actually register.", Category.COMBAT_TESTING);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			boolean atk = mc.options.keyAttack.isDown();
			if (atk && !prevAttack) {
				Entity e = crosshairEntity(mc);
				if (e != null && e.distanceTo(mc.player) <= range.get()) {
					pending = e;
					pendingAt = System.currentTimeMillis();
					swings++;
				}
			}
			prevAttack = atk;
			if (pending != null) {
				if (pending instanceof net.minecraft.world.entity.LivingEntity le && le.hurtTime > 0) {
					registered++;
					pending = null;
				} else if (System.currentTimeMillis() - pendingAt > windowMs.get()) {
					missed++;
					pending = null;
				}
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled) {
				return;
			}
			drawHud(g, "Hit Registration", List.of(
					"Swings@target: " + swings,
					"Registered: " + registered + "  Missed: " + missed));
		}

		@Override
		public Map<String, Double> metrics() {
			return metricsOf("swings", (double) swings, "registered", (double) registered, "missed", (double) missed);
		}
	}

	public static final class CombatDesyncDetector extends Module {
		private final Setting.IntSetting pingSpike = int_("Ping Spike Ms", 150, 30, 1000);
		private final Setting.DoubleSetting velThreshold = dbl("Velocity Snap Threshold", 0.6, 0.05, 3.0, 0.05);
		private Vec3 prevVel;
		private long flags;

		public CombatDesyncDetector() {
			super("Combat Desynchronization Detector", "Flags ping spikes and velocity snaps during combat.", Category.COMBAT_TESTING);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			var p = mc.player;
			Vec3 v = p.getDeltaMovement();
			Entity target = crosshairEntity(mc);
			int ping = TestData.latencyMs(mc);
			if (target != null && ping > pingSpike.get()) {
				flags++;
				TestData.desyncFlags++;
				TestData.record("WARN", "Combat", "Ping spike " + ping + "ms while targeting");
			}
			if (prevVel != null && target != null) {
				double dv = v.distanceTo(prevVel);
				if (dv > velThreshold.get() && p.hurtTime == 0) {
					flags++;
					TestData.desyncFlags++;
					TestData.record("WARN", "Combat", "Velocity snap " + f2(dv) + " during combat");
				}
			}
			prevVel = v;
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled) {
				return;
			}
			drawHud(g, "Combat Desync", List.of(
					"Flags: " + flags,
					"Ping: " + TestData.latencyMs(safeMc()) + "ms"));
		}

		private Minecraft safeMc() {
			try {
				return Minecraft.getInstance();
			} catch (Throwable t) {
				return null;
			}
		}

		@Override
		public Map<String, Double> metrics() {
			return metricsOf("flags", (double) flags);
		}
	}

	// =========================================================================
	// Movement Testing (11-20)
	// =========================================================================

	public static final class MovementPredictionAnalyzer extends Module {
		private final Setting.DoubleSetting accelThreshold = dbl("Accel Threshold", 0.35, 0.05, 2.0, 0.05);
		private final Setting.BoolSetting showAnomalies = bool("Show Anomalies", true);
		private Vec3 prevVel;
		private long anomalies;
		private double lastAnomaly;

		public MovementPredictionAnalyzer() {
			super("Movement Prediction Analyzer", "Flags unexplained single-tick velocity changes.", Category.MOVEMENT_TESTING);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			var p = mc.player;
			Vec3 v = p.getDeltaMovement();
			if (prevVel != null && p.onGround() && p.hurtTime == 0) {
				double dv = Math.sqrt((v.x - prevVel.x) * (v.x - prevVel.x)
						+ (v.z - prevVel.z) * (v.z - prevVel.z));
				if (dv > accelThreshold.get()) {
					anomalies++;
					lastAnomaly = dv;
					if (showAnomalies.get()) {
						TestData.record("WARN", "Movement", "Velocity jump " + f2(dv) + " without input cause");
					}
				}
			}
			prevVel = v;
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled) {
				return;
			}
			drawHud(g, "Movement Prediction", List.of(
					"Anomalies: " + anomalies,
					"Last: " + f2(lastAnomaly)));
		}

		@Override
		public Map<String, Double> metrics() {
			return metricsOf("anomalies", (double) anomalies);
		}
	}

	public static final class SprintStateValidator extends Module {
		private final Setting.BoolSetting checkHunger = bool("Check Hunger", true);
		private final Setting.IntSetting interval = int_("Sample Interval Ticks", 5, 1, 40);
		private long samples;
		private long mismatches;

		public SprintStateValidator() {
			super("Sprint State Validator", "Cross-checks sprint state against movement input.", Category.MOVEMENT_TESTING);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc) || !every(Math.max(1, interval.get()), 2)) {
				return;
			}
			var p = mc.player;
			boolean forward = mc.options.keyUp.isDown();
			boolean expected = forward && !p.isCrouching();
			if (checkHunger.get() && p.getFoodData().getFoodLevel() <= 6) {
				expected = false;
			}
			samples++;
			if (expected != p.isSprinting()) {
				mismatches++;
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled) {
				return;
			}
			drawHud(g, "Sprint Validator", List.of(
					"Samples: " + samples + "  Mismatches: " + mismatches));
		}

		@Override
		public Map<String, Double> metrics() {
			return metricsOf("samples", (double) samples, "mismatches", (double) mismatches);
		}
	}

	public static final class JumpPhysicsTester extends Module {
		private final Setting.BoolSetting trackApex = bool("Track Apex", true);
		private final Setting.BoolSetting showEach = bool("Log Each Jump", false);
		private boolean wasGround = true;
		private double jumpStartY;
		private double apexY;
		private long jumpStartMs;
		private final List<Double> apexes = new ArrayList<>();
		private final List<Double> airTimes = new ArrayList<>();
		private long jumps;

		public JumpPhysicsTester() {
			super("Jump Physics Tester", "Measures jump apex height and air time for consistency.", Category.MOVEMENT_TESTING);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			var p = mc.player;
			boolean ground = p.onGround();
			if (!wasGround && ground) {
				// Landed: finalize the current jump.
				if (jumps > 0 || apexY > jumpStartY) {
					double apex = apexY - jumpStartY;
					if (trackApex.get()) {
						apexes.add(apex);
						while (apexes.size() > 40) {
							apexes.remove(0);
						}
					}
					airTimes.add((double) (System.currentTimeMillis() - jumpStartMs));
					while (airTimes.size() > 40) {
						airTimes.remove(0);
					}
					if (showEach.get()) {
						TestData.record("INFO", "Movement", "Jump apex " + f2(apex) + " air "
								+ (System.currentTimeMillis() - jumpStartMs) + "ms");
					}
				}
			}
			if (wasGround && !ground && p.getDeltaMovement().y > 0.25) {
				jumps++;
				jumpStartY = p.position().y;
				apexY = p.position().y;
				jumpStartMs = System.currentTimeMillis();
			}
			if (!ground) {
				apexY = Math.max(apexY, p.position().y);
			}
			wasGround = ground;
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled) {
				return;
			}
			drawHud(g, "Jump Physics", List.of(
					"Jumps: " + jumps,
					"Avg apex: " + f2(mean(apexes)) + "  Stddev: " + f2(stddev(apexes)),
					"Avg air: " + f2(mean(airTimes)) + "ms"));
		}

		@Override
		public Map<String, Double> metrics() {
			return metricsOf("jumps", (double) jumps, "apexStddev", stddev(apexes), "avgApex", mean(apexes));
		}
	}

	public static final class VelocityConsistencyAnalyzer extends Module {
		private final Setting.BoolSetting sprintOnly = bool("Sprint Only", true);
		private final Setting.DoubleSetting warnStddev = dbl("Warn Stddev", 0.03, 0.0, 0.5, 0.01);
		private final List<Double> speeds = new ArrayList<>();
		private long samples;

		public VelocityConsistencyAnalyzer() {
			super("Velocity Consistency Analyzer", "Measures sprint speed variance on the ground.", Category.MOVEMENT_TESTING);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc) || !every(2, 0)) {
				return;
			}
			var p = mc.player;
			if (!p.onGround()) {
				return;
			}
			if (sprintOnly.get() && !p.isSprinting()) {
				return;
			}
			Vec3 v = p.getDeltaMovement();
			speeds.add(Math.sqrt(v.x * v.x + v.z * v.z));
			while (speeds.size() > 100) {
				speeds.remove(0);
			}
			samples++;
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled) {
				return;
			}
			double sd = stddev(speeds);
			drawHud(g, "Velocity Consistency", List.of(
					"Samples: " + samples,
					"Avg speed: " + f2(mean(speeds)) + "  Stddev: " + f2(sd) + (sd > warnStddev.get() ? " (high)" : "")));
		}

		@Override
		public Map<String, Double> metrics() {
			return metricsOf("samples", (double) samples, "stddev", stddev(speeds), "avgSpeed", mean(speeds));
		}
	}

	public static final class ElytraPhysicsTester extends Module {
		private final Setting.BoolSetting trackSpeed = bool("Track Speed", true);
		private final Setting.BoolSetting checkPitch = bool("Check Pitch Correlation", true);
		private long samples;
		private double sumSpeed;
		private long pitchMatch;
		private long pitchSamples;

		public ElytraPhysicsTester() {
			super("Elytra Physics Tester", "Samples fall-flying speed and pitch/velocity correlation.", Category.MOVEMENT_TESTING);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			var p = mc.player;
			if (!p.isFallFlying()) {
				return;
			}
			samples++;
			Vec3 v = p.getDeltaMovement();
			double speed = v.length();
			sumSpeed += speed;
			if (checkPitch.get()) {
				float pitch = p.getXRot();
				pitchSamples++;
				boolean divingUp = pitch < -10 && v.y > 0;
				boolean divingDown = pitch > 10 && v.y < 0;
				if (divingUp || divingDown) {
					pitchMatch++;
				}
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled) {
				return;
			}
			double avg = samples == 0 ? 0 : sumSpeed / samples;
			double corr = pitchSamples == 0 ? 0 : pitchMatch * 100.0 / pitchSamples;
			drawHud(g, "Elytra Physics", List.of(
					"Fall-flying: " + samples + " ticks",
					"Avg speed: " + f2(avg),
					"Pitch correlation: " + f2(corr) + "%"));
		}

		@Override
		public Map<String, Double> metrics() {
			return metricsOf("samples", (double) samples, "avgSpeed", samples == 0 ? 0 : sumSpeed / samples);
		}
	}

	public static final class StepValidationTester extends Module {
		private final Setting.DoubleSetting minStep = dbl("Min Step Height", 0.5, 0.1, 1.5, 0.1);
		private final Setting.DoubleSetting maxStep = dbl("Max Step Height", 1.1, 0.2, 2.0, 0.1);
		private double prevY = Double.NaN;
		private long steps;
		private double maxObserved;

		public StepValidationTester() {
			super("Step Validation Tester", "Detects one-tick step-ups and validates their heights.", Category.MOVEMENT_TESTING);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			var p = mc.player;
			double y = p.position().y;
			if (!Double.isNaN(prevY) && p.onGround()) {
				double dy = y - prevY;
				if (dy >= minStep.get() && dy <= maxStep.get()) {
					steps++;
					maxObserved = Math.max(maxObserved, dy);
				} else if (dy > maxStep.get()) {
					TestData.record("WARN", "Movement", "Step-up of " + f2(dy) + " in one tick");
				}
			}
			prevY = y;
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled) {
				return;
			}
			drawHud(g, "Step Validation", List.of(
					"Steps: " + steps,
					"Max step-up: " + f2(maxObserved)));
		}

		@Override
		public Map<String, Double> metrics() {
			return metricsOf("steps", (double) steps, "maxStep", maxObserved);
		}
	}

	public static final class CollisionDetectionAnalyzer extends Module {
		private final Setting.IntSetting minDuration = int_("Min Duration Ticks", 10, 1, 200);
		private final Setting.BoolSetting showCurrent = bool("Show Current Collision", true);
		private long ticksColliding;
		private long collisions;
		private long inCollision;

		public CollisionDetectionAnalyzer() {
			super("Collision Detection Analyzer", "Tracks horizontal collisions and their durations.", Category.MOVEMENT_TESTING);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			if (mc.player.horizontalCollision) {
				inCollision++;
				ticksColliding++;
			} else {
				if (inCollision >= minDuration.get()) {
					collisions++;
					TestData.record("INFO", "Movement", "Wall collision lasted " + inCollision + " ticks");
				}
				inCollision = 0;
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled) {
				return;
			}
			List<String> lines = new ArrayList<>();
			lines.add("Collisions: " + collisions + "  Ticks: " + ticksColliding);
			if (showCurrent.get()) {
				lines.add("Now colliding: " + (inCollision > 0));
			}
			drawHud(g, "Collision Analyzer", lines);
		}

		@Override
		public Map<String, Double> metrics() {
			return metricsOf("collisions", (double) collisions, "ticks", (double) ticksColliding);
		}
	}

	public static final class GroundStateValidator extends Module {
		private final Setting.IntSetting interval = int_("Sample Interval Ticks", 5, 1, 40);
		private final Setting.BoolSetting logMismatches = bool("Log Mismatches", true);
		private long samples;
		private long mismatches;

		public GroundStateValidator() {
			super("Ground State Validator", "Cross-checks onGround against the block below the player.", Category.MOVEMENT_TESTING);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc) || !every(Math.max(1, interval.get()), 3)) {
				return;
			}
			var p = mc.player;
			samples++;
			try {
				var pos = p.position();
				BlockPos below = BlockPos.containing(pos.x, pos.y - 0.5, pos.z);
				boolean solidBelow = !mc.level.getBlockState(below).getCollisionShape(mc.level, below).isEmpty();
				if (p.onGround() != solidBelow && p.getDeltaMovement().y <= 0.05) {
					mismatches++;
					if (logMismatches.get()) {
						TestData.record("WARN", "Movement",
								"onGround=" + p.onGround() + " but solidBelow=" + solidBelow);
					}
				}
			} catch (Throwable ignored) {
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled) {
				return;
			}
			drawHud(g, "Ground Validator", List.of(
					"Samples: " + samples + "  Mismatches: " + mismatches));
		}

		@Override
		public Map<String, Double> metrics() {
			return metricsOf("samples", (double) samples, "mismatches", (double) mismatches);
		}
	}

	public static final class FallDistanceAnalyzer extends Module {
		private final Setting.BoolSetting trackLanding = bool("Track Landings", true);
		private final Setting.DoubleSetting warnFall = dbl("Warn Fall Distance", 8.0, 1.0, 60.0, 0.5);
		private double currentMax;
		private double lastFall;
		private double maxFall;
		private long landings;
		private boolean wasGround = true;

		public FallDistanceAnalyzer() {
			super("Fall Distance Analyzer", "Tracks fall distance accumulation and landing events.", Category.MOVEMENT_TESTING);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			var p = mc.player;
			currentMax = Math.max(currentMax, p.fallDistance);
			if (!wasGround && p.onGround()) {
				landings++;
				lastFall = currentMax;
				maxFall = Math.max(maxFall, currentMax);
				if (trackLanding.get() && currentMax > warnFall.get()) {
					TestData.record("WARN", "Movement", "Landed after fall of " + f2(currentMax));
				}
				currentMax = 0;
			}
			wasGround = p.onGround();
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled) {
				return;
			}
			drawHud(g, "Fall Distance", List.of(
					"Landings: " + landings + "  Last: " + f2(lastFall),
					"Max fall: " + f2(maxFall) + "  Current: " + f2(currentMax)));
		}

		@Override
		public Map<String, Double> metrics() {
			return metricsOf("landings", (double) landings, "maxFall", (double) maxFall, "lastFall", (double) lastFall);
		}
	}

	public static final class MovementDesyncDetector extends Module {
		private final Setting.DoubleSetting snapThreshold = dbl("Snap Threshold (blocks)", 4.0, 1.0, 20.0, 0.5);
		private final Setting.BoolSetting useServerSnaps = bool("Include Server Corrections", true);
		private Vec3 prevPos;
		private long snaps;

		public MovementDesyncDetector() {
			super("Movement Desynchronization Detector", "Watches for position snaps and server teleport corrections.", Category.MOVEMENT_TESTING);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			var p = mc.player;
			Vec3 pos = p.position();
			if (prevPos != null) {
				double d = pos.distanceTo(prevPos);
				if (d > snapThreshold.get() && p.hurtTime == 0) {
					snaps++;
					TestData.desyncFlags++;
					TestData.record("ALERT", "Movement", "Position snapped " + f2(d) + " blocks in one tick");
				}
			}
			prevPos = pos;
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled) {
				return;
			}
			long server = useServerSnaps.get() ? TestData.teleportCorrections : 0;
			drawHud(g, "Movement Desync", List.of(
					"Local snaps: " + snaps,
					"Server corrections: " + server));
		}

		@Override
		public Map<String, Double> metrics() {
			return metricsOf("snaps", (double) snaps, "serverCorrections", (double) TestData.teleportCorrections);
		}
	}

	// =========================================================================
	// Packet Diagnostics (21-30)
	// =========================================================================

	public static final class PacketSequenceLogger extends Module {
		private final Setting.IntSetting maxLines = int_("Max Lines", 6, 1, 20);
		private final Setting.BoolSetting showDir = bool("Show Direction", true);
		private final Setting.BoolSetting showServerProblems = bool("Show Problem Packets", true);

		public PacketSequenceLogger() {
			super("Packet Sequence Logger", "Shows the most recent packet sequence with sequence numbers.", Category.PACKET_DIAGNOSTICS);
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled) {
				return;
			}
			List<PacketHub.PacketEvent> recent = PacketHub.recent(Math.max(1, maxLines.get()));
			List<String> lines = new ArrayList<>();
			for (PacketHub.PacketEvent e : recent) {
				String s = "#" + e.seq() + " " + e.type();
				lines.add(showDir.get() ? e.dir() + " " + s : s);
			}
			if (lines.isEmpty()) {
				lines.add("No packets observed yet");
			}
			drawHud(g, "Packet Sequence", lines);
		}

		@Override
		public Map<String, Double> metrics() {
			return metricsOf("sent", (double) PacketHub.sent(), "received", (double) PacketHub.received());
		}
	}

	public static final class PacketTimingAnalyzer extends Module {
		private final Setting.IntSetting windowSec = int_("Window Seconds", 5, 1, 30);
		private final Setting.BoolSetting moveOnly = bool("Movement Packets Only", true);

		public PacketTimingAnalyzer() {
			super("Packet Timing Analyzer", "Measures inter-arrival timing of movement packets.", Category.PACKET_DIAGNOSTICS);
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled) {
				return;
			}
			List<PacketHub.PacketEvent> events = PacketHub.recentOfType("SEND",
					moveOnly.get() ? "ServerboundMovePlayerPacket" : "Serverbound", 60);
			List<Double> gaps = new ArrayList<>();
			for (int i = 1; i < events.size(); i++) {
				gaps.add((double) (events.get(i).atMs() - events.get(i - 1).atMs()));
			}
			drawHud(g, "Packet Timing", List.of(
					"Samples: " + gaps.size(),
					"Avg gap: " + f2(mean(gaps)) + "ms",
					"Stddev: " + f2(stddev(gaps)) + "ms"));
		}

		@Override
		public Map<String, Double> metrics() {
			List<PacketHub.PacketEvent> events = PacketHub.recentOfType("SEND", "ServerboundMovePlayerPacket", 60);
			List<Double> gaps = new ArrayList<>();
			for (int i = 1; i < events.size(); i++) {
				gaps.add((double) (events.get(i).atMs() - events.get(i - 1).atMs()));
			}
			return metricsOf("avgGapMs", mean(gaps), "gapStddevMs", stddev(gaps), "samples", (double) gaps.size());
		}
	}

	public static final class PacketFrequencyMonitor extends Module {
		private final Setting.IntSetting topN = int_("Top Types", 5, 1, 15);
		private final Setting.BoolSetting showPps = bool("Show Packets Per Second", true);

		public PacketFrequencyMonitor() {
			super("Packet Frequency Monitor", "Ranks packet types by volume and shows overall rate.", Category.PACKET_DIAGNOSTICS);
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled) {
				return;
			}
			List<String> lines = new ArrayList<>();
			if (showPps.get()) {
				lines.add("Rate: " + f2(PacketHub.packetsPerSecond()) + " pkt/s");
			}
			for (Map.Entry<String, Long> e : PacketHub.topTypes("SEND", Math.max(1, topN.get()))) {
				lines.add("SEND " + e.getKey() + ": " + e.getValue());
			}
			drawHud(g, "Packet Frequency", lines);
		}

		@Override
		public Map<String, Double> metrics() {
			return metricsOf("pps", PacketHub.packetsPerSecond(), "sent", (double) PacketHub.sent(),
					"received", (double) PacketHub.received());
		}
	}

	public static final class PacketOrderValidator extends Module {
		private final Setting.IntSetting maxKeepaliveGap = int_("Max Keepalive Gap Sec", 25, 10, 60);
		private final Setting.BoolSetting flagPongMismatch = bool("Flag Pong Mismatches", true);
		private long lastAnomalies;
		private long flagged;

		public PacketOrderValidator() {
			super("Packet Order Validator", "Flags sequence anomalies: late keepalives and pong mismatches.", Category.PACKET_DIAGNOSTICS);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			long an = PacketHub.anomalies();
			if (an > lastAnomalies) {
				flagged += an - lastAnomalies;
				TestData.record("WARN", "Packets", "Packet order anomaly detected (" + (an - lastAnomalies) + " new)");
			}
			lastAnomalies = an;
			if (flagPongMismatch.get() && PacketHub.pongIdMismatches() > 0) {
				// counted in hub anomalies already; surface once per change via flagged
			}
			if (PacketHub.millisSinceKeepalive() > maxKeepaliveGap.get() * 1000L && PacketHub.keepaliveCount() > 0) {
				if (every(200, 0)) {
					TestData.record("WARN", "Packets", "No keepalive for over " + maxKeepaliveGap.get() + "s");
				}
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled) {
				return;
			}
			drawHud(g, "Packet Order", List.of(
					"Anomalies: " + PacketHub.anomalies(),
					"Pong mismatches: " + PacketHub.pongIdMismatches(),
					"Since keepalive: " + (PacketHub.millisSinceKeepalive() / 1000) + "s"));
		}

		@Override
		public Map<String, Double> metrics() {
			return metricsOf("anomalies", (double) PacketHub.anomalies(), "flagged", (double) flagged);
		}
	}

	public static final class KeepaliveMonitor extends Module {
		private final Setting.IntSetting warnGapSec = int_("Warn Gap Sec", 25, 10, 60);
		private final Setting.BoolSetting showStats = bool("Show Interval Stats", true);

		public KeepaliveMonitor() {
			super("Keepalive Monitor", "Tracks server keepalive cadence and gaps.", Category.PACKET_DIAGNOSTICS);
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled) {
				return;
			}
			List<String> lines = new ArrayList<>();
			lines.add("Keepalives: " + PacketHub.keepaliveCount());
			lines.add("Last gap: " + f2(PacketHub.lastKeepaliveGapMs() / 1000.0) + "s");
			if (showStats.get()) {
				lines.add("Avg gap: " + f2(PacketHub.keepaliveAvgMs() / 1000.0) + "s ("
						+ f2(PacketHub.keepaliveMinMs() / 1000.0) + "-" + f2(PacketHub.keepaliveMaxMs() / 1000.0) + ")");
			}
			if (PacketHub.millisSinceKeepalive() > warnGapSec.get() * 1000L) {
				lines.add("WARNING: keepalive overdue");
			}
			drawHud(g, "Keepalive Monitor", lines);
		}

		@Override
		public Map<String, Double> metrics() {
			return metricsOf("count", (double) PacketHub.keepaliveCount(), "avgGapMs", PacketHub.keepaliveAvgMs());
		}
	}

	public static final class TransactionSyncTester extends Module {
		private final Setting.IntSetting maxRttMs = int_("Warn RTT Ms", 250, 20, 2000);
		private final Setting.BoolSetting showMismatches = bool("Show ID Mismatches", true);

		public TransactionSyncTester() {
			super("Transaction Synchronization Tester", "Measures ping/pong round-trip health and ID matching.", Category.PACKET_DIAGNOSTICS);
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled) {
				return;
			}
			List<String> lines = new ArrayList<>();
			lines.add("Pongs: " + PacketHub.pongCount());
			lines.add("RTT avg: " + f2(PacketHub.pongAvgMs()) + "ms"
					+ (PacketHub.pongAvgMs() > maxRttMs.get() ? " (high)" : ""));
			if (showMismatches.get()) {
				lines.add("Min/Max: " + f2(PacketHub.pongMinMs()) + "/" + f2(PacketHub.pongMaxMs()) + "ms");
				lines.add("ID mismatches: " + PacketHub.pongIdMismatches());
			}
			drawHud(g, "Transaction Sync", lines);
		}

		@Override
		public Map<String, Double> metrics() {
			return metricsOf("pongCount", (double) PacketHub.pongCount(), "avgRttMs", PacketHub.pongAvgMs(),
					"mismatches", (double) PacketHub.pongIdMismatches());
		}
	}

	public static final class PositionUpdateLogger extends Module {
		private final Setting.IntSetting intervalTicks = int_("Log Interval Ticks", 20, 1, 200);
		private final Setting.BoolSetting showCoords = bool("Show Coordinates", true);
		private long updates;

		public PositionUpdateLogger() {
			super("Position Update Logger", "Samples outgoing position updates and rate.", Category.PACKET_DIAGNOSTICS);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc) || !every(Math.max(1, intervalTicks.get()), 4)) {
				return;
			}
			updates = PacketHub.typeCount("SEND", "ServerboundMovePlayerPacket.Pos")
					+ PacketHub.typeCount("SEND", "ServerboundMovePlayerPacket.Rot")
					+ PacketHub.typeCount("SEND", "ServerboundMovePlayerPacket.StatusOnly")
					+ PacketHub.typeCount("SEND", "ServerboundMovePlayerPacket");
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled) {
				return;
			}
			List<String> lines = new ArrayList<>();
			lines.add("Move packets: " + updates);
			if (showCoords.get() && PacketHub.hasOutgoingMove()) {
				lines.add("Last: " + f2(PacketHub.lastOutX()) + ", " + f2(PacketHub.lastOutY())
						+ ", " + f2(PacketHub.lastOutZ()));
			}
			drawHud(g, "Position Updates", lines);
		}

		@Override
		public Map<String, Double> metrics() {
			return metricsOf("updates", (double) updates);
		}
	}

	public static final class RotationUpdateLogger extends Module {
		private final Setting.DoubleSetting minAngle = dbl("Min Angle Change (deg)", 0.5, 0.0, 45.0, 0.1);
		private final Setting.BoolSetting showRate = bool("Show Change Rate", true);
		private float prevYaw;
		private float prevPitch;
		private long changes;
		private long sampled;

		public RotationUpdateLogger() {
			super("Rotation Update Logger", "Tracks outgoing rotation updates and angular change rate.", Category.PACKET_DIAGNOSTICS);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			float yaw = PacketHub.lastOutYaw();
			float pitch = PacketHub.lastOutPitch();
			if (PacketHub.hasOutgoingMove()) {
				sampled++;
				float dy = Math.abs(normAngle(yaw - prevYaw));
				float dp = Math.abs(pitch - prevPitch);
				if (dy + dp >= minAngle.get()) {
					changes++;
				}
			}
			prevYaw = yaw;
			prevPitch = pitch;
		}

		private static float normAngle(float a) {
			a %= 360.0f;
			if (a > 180.0f) {
				a -= 360.0f;
			}
			if (a < -180.0f) {
				a += 360.0f;
			}
			return a;
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled) {
				return;
			}
			List<String> lines = new ArrayList<>();
			lines.add("Rot updates: " + PacketHub.typeCount("SEND", "ServerboundMovePlayerPacket.Rot")
					+ PacketHub.typeCount("SEND", "ServerboundMovePlayerPacket.PosRot"));
			lines.add("Significant changes: " + changes + " / " + sampled);
			if (showRate.get()) {
				lines.add("Yaw: " + f2(prevYaw) + "  Pitch: " + f2(prevPitch));
			}
			drawHud(g, "Rotation Updates", lines);
		}

		@Override
		public Map<String, Double> metrics() {
			return metricsOf("changes", (double) changes, "sampled", (double) sampled);
		}
	}

	public static final class PacketLossSimulator extends Module {
		private final Setting.IntSetting lossPercent = int_("Loss Percent", 0, 0, 50);
		private final Setting.BoolSetting movementOnly = bool("Movement Packets Only", true);

		public PacketLossSimulator() {
			super("Packet Loss Simulator",
					"TEST HARNESS: drops a % of your own outbound movement packets (authorized servers only).",
					Category.PACKET_DIAGNOSTICS);
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled) {
				return;
			}
			drawHud(g, "Loss Simulator", List.of(
					"Configured loss: " + lossPercent.get() + "%",
					"Dropped: " + PacketHub.droppedBySim(),
					"Scope: " + (movementOnly.get() ? "movement only" : "movement+combat")));
		}

		@Override
		public Map<String, Double> metrics() {
			return metricsOf("dropped", (double) PacketHub.droppedBySim(), "percent", (double) lossPercent.get());
		}
	}

	public static final class NetworkLatencySimulator extends Module {
		private final Setting.IntSetting delayMs = int_("Delay Ms", 0, 0, 500);
		private final Setting.IntSetting jitterMs = int_("Jitter Ms", 0, 0, 200);
		private final Setting.BoolSetting movementOnly = bool("Movement Packets Only", true);

		public NetworkLatencySimulator() {
			super("Network Latency Simulator",
					"TEST HARNESS: delays your own outbound movement packets by a configured amount (authorized servers only).",
					Category.PACKET_DIAGNOSTICS);
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled) {
				return;
			}
			drawHud(g, "Latency Simulator", List.of(
					"Delay: " + delayMs.get() + "ms jitter: " + jitterMs.get() + "ms",
					"Delayed: " + PacketHub.delayedBySim() + " queued: " + PacketHub.queuedDelayed()));
		}

		@Override
		public Map<String, Double> metrics() {
			return metricsOf("delayed", (double) PacketHub.delayedBySim(), "delayMs", (double) delayMs.get());
		}
	}

	// =========================================================================
	// Inventory Testing (31-38)
	// =========================================================================

	public static final class InventorySyncTester extends Module {
		private final Setting.BoolSetting trackExternal = bool("Track External Changes", true);
		private final Setting.IntSetting interval = int_("Sample Interval Ticks", 2, 1, 20);
		private List<String> prev = List.of();
		private long changedSlots;
		private long externalChanges;

		public InventorySyncTester() {
			super("Inventory Synchronization Tester", "Diffs inventory snapshots; flags changes with no screen open.", Category.INVENTORY_TESTING);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc) || !every(Math.max(1, interval.get()), 0)) {
				return;
			}
			List<String> snap = inventorySnapshot(mc);
			if (prev.size() == snap.size() && !snap.isEmpty()) {
				int diff = 0;
				for (int i = 0; i < snap.size(); i++) {
					if (!snap.get(i).equals(prev.get(i))) {
						diff++;
					}
				}
				if (diff > 0) {
					changedSlots += diff;
					boolean screenOpen = false;
					try {
						screenOpen = mc.gui.screen() != null;
					} catch (Throwable ignored) {
					}
					if (trackExternal.get() && !screenOpen) {
						externalChanges++;
						TestData.record("INFO", "Inventory", diff + " slot(s) changed with no screen open");
					}
				}
			}
			prev = snap;
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled) {
				return;
			}
			drawHud(g, "Inventory Sync", List.of(
					"Changed slots (total): " + changedSlots,
					"External changes: " + externalChanges));
		}

		@Override
		public Map<String, Double> metrics() {
			return metricsOf("changedSlots", (double) changedSlots, "externalChanges", (double) externalChanges);
		}
	}

	public static final class SlotValidationAnalyzer extends Module {
		private final Setting.IntSetting maxStack = int_("Max Stack Size", 64, 1, 256);
		private final Setting.BoolSetting logInvalid = bool("Log Invalid Slots", true);
		private long samples;
		private long invalid;

		public SlotValidationAnalyzer() {
			super("Slot Validation Analyzer", "Validates stack counts stay within sane bounds.", Category.INVENTORY_TESTING);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			samples++;
			try {
				var inv = mc.player.getInventory();
				for (int i = 0; i < inv.getContainerSize(); i++) {
					ItemStack st = inv.getItem(i);
					if (st != null && !st.isEmpty() && (st.getCount() > maxStack.get() || st.getCount() < 0)) {
						invalid++;
						if (logInvalid.get()) {
							TestData.record("WARN", "Inventory",
									"Slot " + i + " count " + st.getCount() + " of " + itemPath(st));
						}
					}
				}
			} catch (Throwable ignored) {
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled) {
				return;
			}
			drawHud(g, "Slot Validation", List.of(
					"Samples: " + samples + "  Invalid: " + invalid));
		}

		@Override
		public Map<String, Double> metrics() {
			return metricsOf("samples", (double) samples, "invalid", (double) invalid);
		}
	}

	public static final class ItemSwapConsistencyTester extends Module {
		private final Setting.BoolSetting trackHotbar = bool("Track Hotbar Selection", true);
		private final Setting.BoolSetting trackMainhand = bool("Track Main-Hand Item", true);
		private int prevSelected = -1;
		private String prevMain = "";
		private long swaps;
		private long mainhandChanges;

		public ItemSwapConsistencyTester() {
			super("Item Swap Consistency Tester", "Tracks hotbar selection and main-hand item swaps.", Category.INVENTORY_TESTING);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			if (trackHotbar.get()) {
				int sel = selectedSlot(mc);
				if (prevSelected >= 0 && sel >= 0 && sel != prevSelected) {
					swaps++;
				}
				if (sel >= 0) {
					prevSelected = sel;
				}
			}
			if (trackMainhand.get()) {
				String main = itemPath(mc.player.getMainHandItem());
				if (!main.equals(prevMain) && !prevMain.isEmpty()) {
					mainhandChanges++;
				}
				prevMain = main;
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled) {
				return;
			}
			drawHud(g, "Swap Consistency", List.of(
					"Hotbar swaps: " + swaps,
					"Main-hand changes: " + mainhandChanges));
		}

		@Override
		public Map<String, Double> metrics() {
			return metricsOf("swaps", (double) swaps, "mainhandChanges", (double) mainhandChanges);
		}
	}

	public static final class OffhandSyncTester extends Module {
		private final Setting.BoolSetting logChanges = bool("Log Offhand Changes", true);
		private final Setting.BoolSetting checkEmpty = bool("Check Empty Transitions", true);
		private String prevOff = "";
		private long changes;
		private long emptyTransitions;

		public OffhandSyncTester() {
			super("Offhand Synchronization Tester", "Tracks offhand item changes and empty transitions.", Category.INVENTORY_TESTING);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			String cur = itemPath(mc.player.getOffhandItem());
			if (!cur.equals(prevOff)) {
				if (!prevOff.isEmpty()) {
					changes++;
					if (logChanges.get()) {
						TestData.record("INFO", "Inventory", "Offhand: " + prevOff + " -> " + (cur.isEmpty() ? "(empty)" : cur));
					}
					if (checkEmpty.get() && (cur.isEmpty() || prevOff.isEmpty())) {
						emptyTransitions++;
					}
				}
				prevOff = cur;
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled) {
				return;
			}
			drawHud(g, "Offhand Sync", List.of(
					"Offhand: " + (prevOff.isEmpty() ? "(empty)" : prevOff),
					"Changes: " + changes + "  Empty swaps: " + emptyTransitions));
		}

		@Override
		public Map<String, Double> metrics() {
			return metricsOf("changes", (double) changes, "emptyTransitions", (double) emptyTransitions);
		}
	}

	public static final class ArmorUpdateAnalyzer extends Module {
		private final Setting.BoolSetting trackArmor = bool("Track Armor Slots", true);
		private final Setting.BoolSetting logChanges = bool("Log Armor Changes", true);
		private final String[] prevArmor = {"", "", "", ""};
		private long changes;

		public ArmorUpdateAnalyzer() {
			super("Armor Update Analyzer", "Detects armor equip/unequip changes per slot.", Category.INVENTORY_TESTING);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc) || !trackArmor.get()) {
				return;
			}
			try {
				var inv = mc.player.getInventory();
				for (int i = 0; i < 4; i++) {
					String cur = itemPath(inv.getItem(36 + i));
					if (!cur.equals(prevArmor[i])) {
						if (!prevArmor[i].isEmpty() || cur.isEmpty()) {
							changes++;
							if (logChanges.get()) {
								TestData.record("INFO", "Inventory",
										"Armor slot " + i + ": " + prevArmor[i] + " -> " + cur);
							}
						} else {
							changes++;
						}
						prevArmor[i] = cur;
					}
				}
			} catch (Throwable ignored) {
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled) {
				return;
			}
			drawHud(g, "Armor Analyzer", List.of(
					"Armor changes: " + changes,
					"Equipped: " + String.join(" | ", prevArmor)));
		}

		@Override
		public Map<String, Double> metrics() {
			return metricsOf("changes", (double) changes);
		}
	}

	public static final class ContainerInteractionLogger extends Module {
		private final Setting.BoolSetting logOpens = bool("Log Container Opens", true);
		private final Setting.BoolSetting logSlots = bool("Show Slot Count", true);
		private String prevMenu = "";
		private long opens;

		public ContainerInteractionLogger() {
			super("Container Interaction Logger", "Logs container menu opens and their types.", Category.INVENTORY_TESTING);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			String menu = "";
			try {
				if (mc.player.containerMenu != null) {
					menu = mc.player.containerMenu.getClass().getSimpleName();
				}
			} catch (Throwable ignored) {
			}
			if (!menu.equals(prevMenu)) {
				if (!menu.isEmpty()) {
					opens++;
					if (logOpens.get()) {
						String extra = "";
						if (logSlots.get()) {
							try {
								extra = " (" + mc.player.containerMenu.slots.size() + " slots)";
							} catch (Throwable ignored) {
							}
						}
						TestData.record("INFO", "Inventory", "Opened " + menu + extra);
					}
				}
				prevMenu = menu;
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled) {
				return;
			}
			drawHud(g, "Container Logger", List.of(
					"Current: " + (prevMenu.isEmpty() ? "(none)" : prevMenu),
					"Opens: " + opens));
		}

		@Override
		public Map<String, Double> metrics() {
			return metricsOf("opens", (double) opens);
		}
	}

	public static final class ItemUseTimingTester extends Module {
		private final Setting.BoolSetting trackDuration = bool("Track Use Duration", true);
		private final Setting.DoubleSetting warnDurationMs = dbl("Warn Duration Ms", 2000.0, 100.0, 10000.0, 100.0);
		private boolean wasUsing;
		private long useStart;
		private final List<Double> durations = new ArrayList<>();
		private long uses;

		public ItemUseTimingTester() {
			super("Item Use Timing Tester", "Times item-use sessions (eating, drinking, blocking).", Category.INVENTORY_TESTING);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			boolean using = mc.player.isUsingItem();
			long now = System.currentTimeMillis();
			if (using && !wasUsing) {
				useStart = now;
				uses++;
			} else if (!using && wasUsing && trackDuration.get()) {
				double dur = now - useStart;
				durations.add(dur);
				while (durations.size() > 40) {
					durations.remove(0);
				}
				if (dur > warnDurationMs.get()) {
					TestData.record("WARN", "Inventory", "Item use lasted " + (long) dur + "ms");
				}
			}
			wasUsing = using;
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled) {
				return;
			}
			drawHud(g, "Item Use Timing", List.of(
					"Uses: " + uses,
					"Avg duration: " + f2(mean(durations)) + "ms"));
		}

		@Override
		public Map<String, Double> metrics() {
			return metricsOf("uses", (double) uses, "avgDurationMs", mean(durations));
		}
	}

	public static final class InventoryDesyncDetector extends Module {
		private final Setting.IntSetting threshold = int_("Burst Threshold", 5, 1, 40);
		private final Setting.BoolSetting flagBursts = bool("Flag Bursts", true);
		private long baselineExternal;
		private long flags;

		public InventoryDesyncDetector() {
			super("Inventory Desynchronization Detector", "Flags sudden bursts of external inventory changes.", Category.INVENTORY_TESTING);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			Module sync = PrestigeCore.manager() == null ? null : PrestigeCore.manager().get("Inventory Synchronization Tester");
			long ext = 0;
			if (sync != null) {
				try {
					Map<String, Double> mm = sync.metrics();
					ext = mm.getOrDefault("externalChanges", 0.0).longValue();
				} catch (Throwable ignored) {
				}
			}
			long delta = ext - baselineExternal;
			if (delta >= threshold.get()) {
				flags++;
				TestData.desyncFlags++;
				if (flagBursts.get()) {
					TestData.record("ALERT", "Inventory", "Inventory changed externally " + delta + " times (burst)");
				}
				baselineExternal = ext;
			} else if (delta < 0) {
				baselineExternal = ext;
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled) {
				return;
			}
			drawHud(g, "Inventory Desync", List.of(
					"Burst flags: " + flags,
					"Threshold: " + threshold.get() + " changes"));
		}

		@Override
		public Map<String, Double> metrics() {
			return metricsOf("flags", (double) flags);
		}
	}

	// =========================================================================
	// Grim Analysis (39-48 + dashboard)
	// =========================================================================

	public static final class DetectionEventLogger extends Module {
		private final Setting.ChoiceSetting minSeverity = choice("Min Severity", "INFO",
				"INFO", "WARN", "ALERT", "CRITICAL");
		private final Setting.IntSetting maxLines = int_("Max Lines", 8, 1, 20);
		private final Setting.BoolSetting showSource = bool("Show Source", true);

		public DetectionEventLogger() {
			super("Detection Event Logger", "Timeline of client-observable detection proxy events.", Category.GRIM_ANALYSIS);
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled) {
				return;
			}
			int need = TestData.severityRank(minSeverity.get());
			List<TestData.Event> filtered = new ArrayList<>();
			for (TestData.Event e : TestData.events()) {
				if (TestData.severityRank(e.severity()) >= need) {
					filtered.add(e);
				}
			}
			int from = Math.max(0, filtered.size() - Math.max(1, maxLines.get()));
			List<String> lines = new ArrayList<>();
			for (int i = from; i < filtered.size(); i++) {
				TestData.Event e = filtered.get(i);
				lines.add("[" + e.severity() + "] " + (showSource.get() ? e.source() + ": " : "") + e.message());
			}
			if (lines.isEmpty()) {
				lines.add("No events recorded yet");
			}
			drawHud(g, "Detection Events", lines);
		}

		@Override
		public Map<String, Double> metrics() {
			return metricsOf("events", (double) TestData.events().size(),
					"warnPlus", (double) TestData.countSeverity("WARN"));
		}
	}

	public static final class FalsePositiveTracker extends Module {
		private final Setting.BoolSetting showLast = bool("Show Last False Positive", true);
		private final Setting.ChoiceSetting resetMode = choice("Reset Mode", "On Enable", "On Enable", "Manual Only");
		private long baseline;

		public FalsePositiveTracker() {
			super("False Positive Tracker", "Counts warnings fired during expected-clean scenarios.", Category.GRIM_ANALYSIS);
		}

		@Override
		public void onEnable() {
			if ("On Enable".equals(resetMode.get())) {
				baseline = TestData.falsePositives;
			}
			super.onEnable();
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled) {
				return;
			}
			List<String> lines = new ArrayList<>();
			lines.add("False positives (session): " + (TestData.falsePositives - baseline));
			if (showLast.get()) {
				TestData.Event last = TestData.lastEvent();
				lines.add("Last event: " + (last == null ? "-" : last.message()));
			}
			drawHud(g, "False Positives", lines);
		}

		@Override
		public Map<String, Double> metrics() {
			return metricsOf("falsePositives", (double) (TestData.falsePositives - baseline));
		}
	}

	public static final class ViolationLevelMonitor extends Module {
		private final Setting.IntSetting scale = int_("Gauge Scale", 100, 10, 1000);
		private final Setting.BoolSetting showGauge = bool("Show Gauge", true);

		public ViolationLevelMonitor() {
			super("Violation Level Monitor", "Client-estimated proxy violation gauge (not server VL).", Category.GRIM_ANALYSIS);
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled) {
				return;
			}
			int vil = TestData.proxyVil();
			List<String> lines = new ArrayList<>();
			lines.add("Proxy VL: " + vil + " (client estimate)");
			if (showGauge.get()) {
				int filled = (int) Math.round(20.0 * Math.min(1.0, vil / (double) Math.max(1, scale.get())));
				lines.add("[" + "#".repeat(filled) + "-".repeat(20 - filled) + "]");
			}
			lines.add("Teleports: " + TestData.teleportCorrections + "  Disconnects: " + TestData.disconnects);
			drawHud(g, "Proxy VL Monitor", lines);
		}

		@Override
		public Map<String, Double> metrics() {
			return metricsOf("proxyVil", (double) TestData.proxyVil());
		}
	}

	public static final class DetectionTimeline extends Module {
		private final Setting.IntSetting windowMinutes = int_("Window Minutes", 5, 1, 60);
		private final Setting.IntSetting barHeight = int_("Bar Height Px", 14, 6, 40);
		private final Setting.BoolSetting showLegend = bool("Show Legend", true);

		public DetectionTimeline() {
			super("Detection Timeline", "Visual timeline of detection-proxy events over time.", Category.GRIM_ANALYSIS);
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled) {
				return;
			}
			int gw = g.guiWidth();
			int gh = g.guiHeight();
			int barW = Math.min(340, gw - 24);
			int x = Math.max(4, (gw - barW) / 2);
			int y = gh - barHeight.get() - 22;
			Ctx.fill(g, x - 4, y - 6, x + barW + 4, y + barHeight.get() + 8, 0xB0081424);
			Ctx.outline(g, x - 4, y - 6, barW + 8, barHeight.get() + 14, Theme.accent());
			Ctx.drawText(g, "Detection Timeline", x, y - 4, Theme.accent());
			Ctx.fill(g, x, y + 8, x + barW, y + 8 + barHeight.get(), 0xFF12233A);
			long now = System.currentTimeMillis();
			long window = windowMinutes.get() * 60_000L;
			for (TestData.Event e : TestData.events()) {
				long age = now - e.atMs();
				if (age > window) {
					continue;
				}
				int ex = x + (int) (barW * (1.0 - age / (double) window));
				int color = switch (e.severity()) {
					case "WARN" -> 0xFFFFD23E;
					case "ALERT" -> 0xFFFF8A2E;
					case "CRITICAL" -> 0xFFFF3355;
					default -> 0xFF5E7A94;
				};
				Ctx.fill(g, ex, y + 8, ex + 2, y + 8 + barHeight.get(), color);
			}
			if (showLegend.get()) {
				Ctx.drawText(g, "gray=info yellow=warn orange=alert red=critical", x, y + barHeight.get() + 11, 0xFF8FA6B5);
			}
		}

		@Override
		public Map<String, Double> metrics() {
			return metricsOf("eventsInWindow", (double) TestData.recentEvents(windowMinutes.get() * 60_000L).size());
		}
	}

	public static final class TestScenarioManager extends Module {
		private final Setting.IntSetting durationSec = int_("Default Duration Sec", 20, 5, 120);
		private final Setting.BoolSetting autoExport = bool("Auto-Export Reports", true);
		private final Setting.BoolSetting promptHud = bool("Prompt HUD", true);

		public TestScenarioManager() {
			super("Test Scenario Manager", "Defines run settings for the automated scenario framework.", Category.GRIM_ANALYSIS);
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled) {
				return;
			}
			List<String> lines = new ArrayList<>();
			if (TestFramework.isActive()) {
				lines.add("Active: " + TestFramework.active().name());
				lines.add("Progress: " + (int) (TestFramework.progress() * 100) + "%");
			} else {
				lines.add("No active test");
				lines.add("Completed runs: " + TestFramework.history().size());
				if (TestFramework.lastReport() != null) {
					lines.add("Last: " + TestFramework.lastReport().scenarioName()
							+ " -> " + TestFramework.lastReport().overall());
				}
			}
			drawHud(g, "Test Scenarios", lines);
		}

		@Override
		public Map<String, Double> metrics() {
			return metricsOf("active", TestFramework.isActive() ? 1.0 : 0.0,
					"progress", TestFramework.progress(),
					"completed", (double) TestFramework.history().size());
		}
	}

	public static final class EvidenceRecorder extends Module {
		private final Setting.BoolSetting autoCapture = bool("Auto-Capture", false);
		private final Setting.ChoiceSetting severity = choice("Capture Severity", "ALERT",
				"INFO", "WARN", "ALERT", "CRITICAL");
		private long captures;
		private long lastEventCount;
		private long lastCaptureAt;

		public EvidenceRecorder() {
			super("Evidence Recorder", "Captures JSON evidence bundles (events, packets, metrics).", Category.GRIM_ANALYSIS);
		}

		@Override
		public void onEnable() {
			super.onEnable();
			Path p = Evidence.capture("module-toggle");
			if (p != null) {
				captures++;
			}
			lastEventCount = TestData.events().size();
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc) || !autoCapture.get()) {
				return;
			}
			List<TestData.Event> events = TestData.events();
			if (events.size() > lastEventCount) {
				TestData.Event newest = events.get(events.size() - 1);
				if (TestData.severityRank(newest.severity()) >= TestData.severityRank(severity.get())
						&& System.currentTimeMillis() - lastCaptureAt > 10_000L) {
					Path p = Evidence.capture("auto-detection");
					if (p != null) {
						captures++;
						lastCaptureAt = System.currentTimeMillis();
					}
				}
				lastEventCount = events.size();
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled) {
				return;
			}
			drawHud(g, "Evidence Recorder", List.of(
					"Bundles captured: " + captures,
					"Auto-capture: " + (autoCapture.get() ? "on (" + severity.get() + "+)" : "off")));
		}

		@Override
		public Map<String, Double> metrics() {
			return metricsOf("captures", (double) captures);
		}
	}

	public static final class SessionReplay extends Module {
		private final Setting.DoubleSetting speed = dbl("Replay Speed", 1.0, 0.1, 8.0, 0.1);
		private final Setting.BoolSetting loop = bool("Loop Replay", false);
		private long replayMs;
		private long lastTickAt;
		private long totalMs;

		public SessionReplay() {
			super("Session Replay", "Replays the recorded session event timeline.", Category.GRIM_ANALYSIS);
		}

		@Override
		public void onEnable() {
			super.onEnable();
			replayMs = 0;
			lastTickAt = System.currentTimeMillis();
			List<TestData.Event> events = TestData.events();
			totalMs = events.isEmpty() ? 0 : events.get(events.size() - 1).sessionMs();
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			long now = System.currentTimeMillis();
			long delta = now - lastTickAt;
			lastTickAt = now;
			replayMs += (long) (delta * speed.get());
			List<TestData.Event> events = TestData.events();
			totalMs = Math.max(totalMs, events.isEmpty() ? 0 : events.get(events.size() - 1).sessionMs());
			if (totalMs > 0 && replayMs >= totalMs) {
				if (loop.get()) {
					replayMs = 0;
				} else {
					setEnabled(false);
				}
			}
		}

		String currentEventText() {
			TestData.Event current = null;
			for (TestData.Event e : TestData.events()) {
				if (e.sessionMs() <= replayMs) {
					current = e;
				} else {
					break;
				}
			}
			return current == null ? "(no events yet)" : "[" + current.severity() + "] " + current.message();
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled) {
				return;
			}
			drawHud(g, "Session Replay", List.of(
					"Position: " + f2(replayMs / 1000.0) + "s / " + f2(totalMs / 1000.0) + "s",
					currentEventText()));
		}

		@Override
		public Map<String, Double> metrics() {
			return metricsOf("replayMs", (double) replayMs, "totalMs", (double) totalMs);
		}
	}

	public static final class DetectionComparison extends Module {
		private final Setting.BoolSetting loadOnEnable = bool("Load On Enable", true);
		private final Setting.BoolSetting showDeltas = bool("Show Deltas", true);
		private com.google.gson.JsonObject previousCounters;
		private String status = "not loaded";

		public DetectionComparison() {
			super("Detection Comparison", "Compares this session against the newest evidence bundle.", Category.GRIM_ANALYSIS);
		}

		@Override
		public void onEnable() {
			super.onEnable();
			if (loadOnEnable.get()) {
				Path latest = Evidence.latest();
				previousCounters = Evidence.loadCounters(latest);
				status = previousCounters == null ? "no previous evidence found" : "loaded " + latest.getFileName();
			} else {
				status = "load disabled in settings";
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled) {
				return;
			}
			List<String> lines = new ArrayList<>();
			lines.add(status);
			if (showDeltas.get() && previousCounters != null) {
				lines.add("Teleports: now " + TestData.teleportCorrections + " (was "
						+ Evidence.counterValue(previousCounters, "teleportCorrections") + ")");
				lines.add("Disconnects: now " + TestData.disconnects + " (was "
						+ Evidence.counterValue(previousCounters, "disconnects") + ")");
				lines.add("Desync flags: now " + TestData.desyncFlags + " (was "
						+ Evidence.counterValue(previousCounters, "desyncFlags") + ")");
			}
			drawHud(g, "Detection Comparison", lines);
		}

		@Override
		public Map<String, Double> metrics() {
			double tpDelta = previousCounters == null ? 0
					: TestData.teleportCorrections - Evidence.counterValue(previousCounters, "teleportCorrections");
			return metricsOf("teleportDelta", tpDelta,
					"hasPrevious", previousCounters == null ? 0.0 : 1.0);
		}
	}

	public static final class TestResultExporter extends Module {
		private final Setting.ChoiceSetting format = choice("Export Format", "JSON", "JSON", "TEXT");
		private final Setting.BoolSetting autoExport = bool("Auto-Export New Reports", true);
		private final Setting.BoolSetting includeMetrics = bool("Include Metrics", true);
		private long exports;
		private long lastExportedStart = -1;

		public TestResultExporter() {
			super("Test Result Exporter", "Exports scenario reports to config/prestige/reports.", Category.GRIM_ANALYSIS);
		}

		private Path exportLatest() {
			TestFramework.Report report = TestFramework.lastReport();
			if (report == null) {
				return null;
			}
			if ("TEXT".equals(format.get())) {
				try {
					Path dir = ConfigManager.configDir().resolve("reports");
					Files.createDirectories(dir);
					StringBuilder sb = new StringBuilder();
					sb.append("BOB CLIENT test report\n");
					sb.append("Scenario: ").append(report.scenarioName()).append('\n');
					sb.append("Overall: ").append(report.overall()).append('\n');
					sb.append("Duration ms: ").append(report.durationMs()).append('\n');
					for (TestFramework.CheckResult c : report.checks()) {
						sb.append("- ").append(c.label()).append(": expected ").append(c.expected())
								.append(", actual ").append(c.actual()).append(" -> ").append(c.verdict()).append('\n');
					}
					if (includeMetrics.get() && report.metrics() != null) {
						sb.append("\nMetrics:\n");
						for (Map.Entry<String, Double> e : report.metrics().entrySet()) {
							sb.append(e.getKey()).append('=').append(e.getValue()).append('\n');
						}
					}
					Path file = dir.resolve("export-" + report.startedAtMs() + ".txt");
					Files.writeString(file, sb.toString(), StandardCharsets.UTF_8);
					return file;
				} catch (Throwable t) {
					return null;
				}
			}
			return TestFramework.exportReport(report);
		}

		@Override
		public void onEnable() {
			super.onEnable();
			Path p = exportLatest();
			if (p != null) {
				exports++;
				lastExportedStart = TestFramework.lastReport().startedAtMs();
			}
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc) || !autoExport.get()) {
				return;
			}
			TestFramework.Report report = TestFramework.lastReport();
			if (report != null && report.startedAtMs() != lastExportedStart) {
				Path p = exportLatest();
				if (p != null) {
					exports++;
					lastExportedStart = report.startedAtMs();
				}
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled) {
				return;
			}
			drawHud(g, "Result Exporter", List.of(
					"Format: " + format.get(),
					"Exports: " + exports));
		}

		@Override
		public Map<String, Double> metrics() {
			return metricsOf("exports", (double) exports);
		}
	}

	public static final class ServerCompatibilityAnalyzer extends Module {
		private final Setting.IntSetting intervalSec = int_("Sample Interval Sec", 5, 1, 60);
		private final Setting.BoolSetting showVerdict = bool("Show Verdicts", true);
		private final Deque<Integer> pingSamples = new ArrayDeque<>();
		private long lastSampleAt;

		public ServerCompatibilityAnalyzer() {
			super("Server Compatibility Analyzer", "Scores connection stability signals for Grim testing.", Category.GRIM_ANALYSIS);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			long now = System.currentTimeMillis();
			if (now - lastSampleAt >= intervalSec.get() * 1000L) {
				lastSampleAt = now;
				int ping = TestData.latencyMs(mc);
				if (ping >= 0) {
					pingSamples.addLast(ping);
					while (pingSamples.size() > 30) {
						pingSamples.removeFirst();
					}
				}
			}
		}

		private double avgPing() {
			if (pingSamples.isEmpty()) {
				return -1;
			}
			double s = 0;
			for (int p : pingSamples) {
				s += p;
			}
			return s / pingSamples.size();
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled) {
				return;
			}
			Minecraft mc = null;
			try {
				mc = Minecraft.getInstance();
			} catch (Throwable ignored) {
			}
			double ping = avgPing();
			double kaGap = PacketHub.keepaliveAvgMs() / 1000.0;
			List<String> lines = new ArrayList<>();
			lines.add("Server: " + serverAddress(mc));
			lines.add("Ping avg: " + (ping < 0 ? "-" : f2(ping) + "ms"));
			lines.add("Keepalive avg: " + f2(kaGap) + "s" + (kaGap > 25 ? " (unstable)" : ""));
			lines.add("Pong RTT avg: " + f2(PacketHub.pongAvgMs()) + "ms");
			lines.add("Teleports: " + TestData.teleportCorrections + "  Disconnects: " + TestData.disconnects);
			if (showVerdict.get()) {
				boolean ok = ping < 150 && TestData.disconnects == 0;
				lines.add("Verdict: " + (ok ? "compatible for testing" : "marginal - check signals"));
			}
			drawHud(g, "Server Compatibility", lines);
		}

		@Override
		public Map<String, Double> metrics() {
			return metricsOf("pingAvg", Math.max(0, avgPing()), "keepaliveAvgMs", PacketHub.keepaliveAvgMs(),
					"pongAvgMs", PacketHub.pongAvgMs());
		}
	}

	public static final class TestDashboard extends Module {
		private final Setting.IntSetting panelWidth = int_("Panel Width", 205, 150, 320);
		private final Setting.BoolSetting showHistory = bool("Show History", true);
		private final Setting.BoolSetting showServerResponse = bool("Show Server Response", true);

		public TestDashboard() {
			super("Test Dashboard", "GRIM TEST DASHBOARD: active test, VL proxy, packets, latency, history.", Category.GRIM_ANALYSIS);
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled) {
				return;
			}
			Minecraft mc = null;
			try {
				mc = Minecraft.getInstance();
			} catch (Throwable ignored) {
			}
			int w = panelWidth.get();
			int x = Math.max(4, g.guiWidth() - w - 6);
			int y = 6;
			List<String> lines = new ArrayList<>();
			lines.add("Active test: " + (TestFramework.isActive()
					? TestFramework.active().name() + " " + (int) (TestFramework.progress() * 100) + "%"
					: "none"));
			lines.add("Completion: " + (TestFramework.isActive() ? (int) (TestFramework.progress() * 100) + "%" : "-"));
			lines.add("Detection events: " + TestData.countSeverity("WARN") + " warn+");
			lines.add("Proxy VL: " + TestData.proxyVil() + " (client estimate)");
			lines.add("Packets: " + f2(PacketHub.packetsPerSecond()) + " pkt/s");
			lines.add("Latency: " + TestData.latencyMs(mc) + "ms");
			lines.add("False positives: " + TestData.falsePositives);
			if (showServerResponse.get()) {
				TestData.Event last = TestData.lastEvent();
				lines.add("Server resp: " + (last == null ? "-" : truncateText(last.message(), 26)));
			}
			if (showHistory.get()) {
				TestFramework.Report last = TestFramework.lastReport();
				lines.add("History: " + TestFramework.history().size() + " runs, last: "
						+ (last == null ? "-" : last.scenarioName() + " " + last.overall()));
			}
			int h = lines.size() * 10 + 18;
			Ctx.fill(g, x, y, x + w, y + h, 0xCC081424);
			Ctx.outline(g, x, y, w, h, Theme.accent());
			Ctx.drawText(g, "GRIM TEST DASHBOARD", x + 6, y + 3, Theme.accent());
			int ly = y + 15;
			for (String line : lines) {
				Ctx.drawText(g, truncateText(line, w - 14), x + 6, ly, 0xFFD6E6F2);
				ly += 10;
			}
		}

		private static String truncateText(String s, int maxW) {
			if (s == null) {
				return "";
			}
			if (Ctx.textWidth(s) <= maxW) {
				return s;
			}
			String suffix = "...";
			int end = s.length();
			while (end > 0 && Ctx.textWidth(s.substring(0, end)) + Ctx.textWidth(suffix) > maxW) {
				end--;
			}
			return s.substring(0, end) + suffix;
		}

		@Override
		public Map<String, Double> metrics() {
			return metricsOf("completionPercent", TestFramework.progress() * 100.0,
					"proxyVil", (double) TestData.proxyVil(),
					"falsePositives", (double) TestData.falsePositives);
		}
	}
}
