package com.prestige.modules;

import static com.prestige.core.Ctx.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import net.minecraft.client.Minecraft;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import com.prestige.core.Category;
import com.prestige.core.Ctx;
import com.prestige.core.Module;
import com.prestige.core.Notifications;
import com.prestige.core.PlayerData;
import com.prestige.core.PrestigeCore;
import com.prestige.core.Setting;
import com.prestige.core.Theme;

/**
 * Combat modules 1–30. Anti-cheat evasion/bypass functionality is deliberately
 * absent: every automation here issues ordinary, rule-visible client actions
 * (container clicks, attacks, item use) and is meant for authorized testing
 * environments only.
 */
public final class CombatModules {
	private CombatModules() {
	}

	// --- Shared combat helpers ------------------------------------------------

	static boolean isSword(ItemStack s) {
		return s != null && !s.isEmpty() && itemPath(s).endsWith("_sword");
	}

	static boolean isAxe(ItemStack s) {
		return s != null && !s.isEmpty() && itemPath(s).endsWith("_axe") && !itemPath(s).contains("pickaxe");
	}

	static boolean isMace(ItemStack s) {
		return s != null && !s.isEmpty() && itemPath(s).equals("mace");
	}

	static boolean isTotem(ItemStack s) {
		return s != null && !s.isEmpty() && itemPath(s).contains("totem_of_undying");
	}

	static boolean isShield(ItemStack s) {
		return s != null && !s.isEmpty() && itemPath(s).contains("shield");
	}

	/** Menu slot (5..45) of the highest-tier item matching a predicate, or -1. */
	static int bestSlot(Predicate<ItemStack> predicate) {
		int best = -1;
		int bestScore = -1;
		for (int i = 5; i <= 45; i++) {
			ItemStack s = menuStack(i);
			if (s.isEmpty() || !predicate.test(s)) {
				continue;
			}
			int score = tierScore(itemPath(s)) * 10 - (s.getDamageValue());
			if (score > bestScore) {
				bestScore = score;
				best = i;
			}
		}
		return best;
	}

	/** Equips a menu slot into the main hand (selects if hotbar, else swaps with the selected slot). */
	static boolean equipSlot(int menuSlot) {
		if (menuSlot < 0) {
			return false;
		}
		if (menuSlot >= 36 && menuSlot <= 44) {
			selectHotbar(menuSlot - 36);
			return true;
		}
		if (menuSlot == 45) {
			swapMenuSlots(45, 36 + selectedHotbarIndex());
			return true;
		}
		swapMenuSlots(menuSlot, 36 + selectedHotbarIndex());
		return true;
	}

	static boolean equipBest(Predicate<ItemStack> predicate) {
		if (predicate.test(mainHand())) {
			return true;
		}
		return equipSlot(bestSlot(predicate));
	}

	static boolean pathIn(ItemStack s, String... paths) {
		String p = itemPath(s);
		for (String want : paths) {
			if (p.equals(want)) {
				return true;
			}
		}
		return false;
	}

	/** First menu slot whose item path is in the preference list (earlier = preferred). */
	static int preferredSlot(String... paths) {
		for (String want : paths) {
			for (int i = 5; i <= 45; i++) {
				if (itemPath(menuStack(i)).equals(want)) {
					return i;
				}
			}
		}
		return -1;
	}

	static boolean equipPreferred(String... paths) {
		for (String want : paths) {
			if (itemPath(mainHand()).equals(want)) {
				return true;
			}
		}
		int slot = preferredSlot(paths);
		return slot >= 0 && equipSlot(slot);
	}

	/**
	 * Vanilla-style explosion damage estimate (raw, before armour/enchantments):
	 * impact falloff with power 6 scaled by a sampled line-of-sight exposure
	 * fraction around the victim's bounding box.
	 */
	public static double crystalDamage(Vec3 explosion, Entity victim, double power) {
		if (explosion == null || victim == null) {
			return 0;
		}
		net.minecraft.world.phys.AABB box = victim.getBoundingBox();
		Vec3 centre = box.getCenter();
		double dist = Math.sqrt(boxDistanceSq(explosion, box));
		double impact = 1.0 - dist / (power * 2.0);
		if (impact <= 0) {
			return 0;
		}
		double exposure = explosionExposure(explosion, victim);
		double f = (impact * impact + impact) / 2.0;
		return (f * 7.0 * power * 2.0 + 1.0) * exposure;
	}

	private static double boxDistanceSq(Vec3 p, net.minecraft.world.phys.AABB box) {
		double dx = Math.max(box.minX - p.x, Math.max(0, p.x - box.maxX));
		double dy = Math.max(box.minY - p.y, Math.max(0, p.y - box.maxY));
		double dz = Math.max(box.minZ - p.z, Math.max(0, p.z - box.maxZ));
		return dx * dx + dy * dy + dz * dz;
	}

	static double explosionExposure(Vec3 explosion, Entity victim) {
		net.minecraft.world.phys.AABB box = victim.getBoundingBox();
		Vec3 centre = box.getCenter();
		double totalSteps = 0;
		double clear = 0;
		double[] offsets = {0.0, 0.5, -0.5};
		// Sample a 3x3x3 grid of points spread across the bounding box.
		double sx = Math.max(0.01, (box.maxX - box.minX) / 2.0);
		double sy = Math.max(0.01, (box.maxY - box.minY) / 2.0);
		double sz = Math.max(0.01, (box.maxZ - box.minZ) / 2.0);
		for (double ox : offsets) {
			for (double oy : offsets) {
				for (double oz : offsets) {
					Vec3 point = new Vec3(centre.x + ox * sx, centre.y + oy * sy, centre.z + oz * sz);
					totalSteps++;
					if (hasClearPath(explosion, point)) {
						clear++;
					}
				}
			}
		}
		return totalSteps == 0 ? 1.0 : clear / totalSteps;
	}

	private static boolean hasClearPath(Vec3 from, Vec3 to) {
		var level = level();
		var player = player();
		if (level == null || from == null || to == null) {
			return true;
		}
		Vec3 dir = to.subtract(from);
		double len = dir.length();
		if (len < 1.0E-4) {
			return true;
		}
		dir = dir.normalize();
		try {
			var hit = level.clip(new net.minecraft.world.level.ClipContext(
					from, from.add(dir.scale(len)),
					net.minecraft.world.level.ClipContext.Block.COLLIDER,
					net.minecraft.world.level.ClipContext.Fluid.NONE, player));
			return hit.getType() == net.minecraft.world.phys.HitResult.Type.MISS;
		} catch (Throwable t) {
			return true;
		}
	}

	// =============================================================================
	// 1. Auto Mace
	// =============================================================================
	public static final class AutoMace extends Module {
		// --- Target selection ---
		private final Setting.ChoiceSetting targetMode = choice("Target Mode", "Nearest",
				"Nearest", "Lowest Health", "Crosshair Priority", "Closest Angle");
		private final Setting.DoubleSetting maxRange = dbl("Max Range", 4.5, 2.0, 8.0, 0.25);
		private final Setting.DoubleSetting acquireRange = dbl("Acquire Range", 9.0, 2.0, 16.0, 0.5);
		private final Setting.IntSetting fovDegrees = int_("FOV Degrees", 360, 10, 360);
		private final Setting.ChoiceSetting targetType = choice("Target Type", "All Living",
				"All Living", "Players Only", "Mobs Only");
		private final Setting.BoolSetting requireLos = bool("Require Line Of Sight", true);
		private final Setting.BoolSetting stickyTarget = bool("Sticky Target", true);
		private final Setting.BoolSetting ignoreInvisible = bool("Ignore Invisible", false);
		private final Setting.BoolSetting skipFriends = bool("Skip Friends", true);
		// --- Aim ---
		private final Setting.ChoiceSetting aimMode = choice("Aim Mode", "Snap", "Snap", "Smooth");
		private final Setting.DoubleSetting turnSpeed = dbl("Turn Speed (deg/tick)", 45.0, 1.0, 180.0, 1.0);
		private final Setting.DoubleSetting aimTolerance = dbl("Aim Tolerance (deg)", 10.0, 0.0, 45.0, 0.5);
		private final Setting.DoubleSetting aimHeight = dbl("Aim Height (0-1)", 0.75, 0.0, 1.0, 0.05);
		private final Setting.BoolSetting predictMovement = bool("Predict Movement", true);
		private final Setting.DoubleSetting predictionFactor = dbl("Prediction Factor", 1.0, 0.0, 3.0, 0.1);
		// --- Attack ---
		private final Setting.BoolSetting requireFalling = bool("Require Falling", true);
		private final Setting.BoolSetting smashOnly = bool("Smash Attacks Only", false);
		private final Setting.DoubleSetting minFall = dbl("Min Fall Distance", 1.0, 0.0, 10.0, 0.5);
		private final Setting.DoubleSetting minStrength = dbl("Min Attack Strength", 0.85, 0.1, 1.0, 0.05);
		private final Setting.IntSetting minIntervalMs = int_("Min Attack Interval Ms", 250, 0, 1000);
		private final Setting.DoubleSetting abortGroundHeight = dbl("Abort If Ground Within", 0.4, 0.0, 3.0, 0.1);
		private final Setting.BoolSetting autoSwap = bool("Auto Swap To Mace", true);
		private final Setting.BoolSetting swapBack = bool("Swap Back After Fight", false);
		private final Setting.ChoiceSetting aimBehavior = choice("Aim Behavior", "Strike Only",
				"Strike Only", "While Attacking", "Always");
		private final Setting.BoolSetting silentAim = bool("Silent Aim (No Camera Move)", true);
		private final Setting.BoolSetting silentPackets = bool("Packet Silent Aim (Server Sees Rotation)", true);
		private final Setting.BoolSetting lungeSwap = bool("Wind Charge Lunge Swap", false);
		private final Setting.BoolSetting lungeThrow = bool("Throw Charge Before Lunge Swap", true);
		private final Setting.BoolSetting autoStunSlam = bool("Auto Stun Slam", false);
		private final Setting.DoubleSetting stunSlamRange = dbl("Stun Slam Horizontal Range", 3.0, 1.0, 6.0, 0.25);
		private final Setting.DoubleSetting stunSlamMinStrength = dbl("Stun Slam Min Strength", 0.5, 0.1, 1.0, 0.05);
		private final Setting.ChoiceSetting swapTiming = choice("Swap Timing", "On Strike",
				"On Strike", "Pre-Equip");
		private final Setting.BoolSetting swapOnlyOnHit = bool("Swap To Mace Only On Hit", true);
		private final Setting.BoolSetting swapBackAfterHit = bool("Swap Back After Hit", true);
		private final Setting.BoolSetting requireAttackKey = bool("Require Attack Key", false);
		private final Setting.BoolSetting airControl = bool("Air Control", true);
		// --- Debug ---
		private final Setting.BoolSetting debugLog = bool("Debug Logging", false);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private enum State { IDLE, ACQUIRE, TRACK, STRIKE }

		private State state = State.IDLE;
		private Entity target;
		private String targetLabel = "-";
		private boolean maceReady;
		private boolean hasMaceAnywhere;
		private boolean prevAttackDown;
		private boolean steerUpHeld;
		private boolean steerLeftHeld;
		private boolean steerRightHeld;
		private boolean stunSlamEngaged;
		private String maceLoc = "none";
		private int equipAttempts;
		private int equipCooldown;
		private int prevSelected = -1;
		private boolean swappedByUs;
		private boolean aimingActive;
		private double fallNow;
		private double velY;
		private double heightAboveGround = 99.0;
		private double angleDiff = 999.0;
		private double strengthNow;
		private double targetDist = -1.0;
		private long lastAttackAt;
		private long strikeAt;
		private float healthBefore = -1.0f;
		private long swings;
		private long hits;
		private long misses;
		private long lastDebugAt;
		private int internalErrors;
		private Minecraft mcRef;

		public AutoMace() {
			super("Auto Mace", "State-machine mace combat: configurable 360-degree targeting with strike-time mace swap and aim (no constant lock-on), fall/cooldown gated smash attacks (packet silent aim by default: server sees the rotation, your POV never moves; optional auto stun slam dive), verified equip, hit confirmation and recovery.", Category.COMBAT);
		}

		@Override
		public void onDisable() {
			Ctx.clearSilentRotation();
			try {
				Minecraft mc = mcRef != null ? mcRef : Minecraft.getInstance();
				if (mc != null) {
					releaseKeys(mc);
					if (swappedByUs && swapBack.get() && prevSelected >= 0) {
						try {
							selectHotbar(prevSelected);
						} catch (Throwable ignored) {
						}
					}
				}
			} catch (Throwable ignored) {
			}
			target = null;
			swappedByUs = false;
			prevSelected = -1;
			aimingActive = false;
			state = State.IDLE;
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			mcRef = mc;
			try {
				tickInternal(mc);
				internalErrors = 0;
			} catch (Throwable t) {
				internalErrors++;
				debug(mc, "error recovered: " + t);
				PlayerData.logEvent("[AutoMace] recovered from error: " + t);
				target = null;
				state = State.ACQUIRE;
				releaseKeys(mc);
				if (internalErrors > 30) {
					internalErrors = 0;
					debug(mc, "too many errors, resetting state");
				}
			}
		}

		private void tickInternal(Minecraft mc) {
			var player = mc.player;
			if (player == null || !player.isAlive() || player.getHealth() <= 0) {
				target = null;
				state = State.IDLE;
				releaseKeys(mc);
				return;
			}
			updateSensors(mc);
			handleLunge(mc);
			boolean wasAirborne = !player.onGround();

			switch (state) {
				case IDLE -> {
					releaseKeys(mc);
					state = State.ACQUIRE;
				}
				case ACQUIRE -> {
					if (target == null || !isValidTarget(mc, target, false)) {
						target = acquireTarget(mc);
						if (target != null) {
							targetLabel = labelOf(target);
							debug(mc, "acquired " + targetLabel + " dist=" + fmt(targetDist));
						}
					}
					boolean airborne = !player.onGround();
					if (!swapOnlyOnHit.get() && player.onGround() && autoSwap.get() && !maceReady && "Pre-Equip".equals(swapTiming.get()) && (target != null || airborne)) {
						equipMace(mc);
					}
					if (target != null) {
						state = State.TRACK;
					}
				}
				case TRACK -> {
					if (!isValidTarget(mc, target, false)) {
						debug(mc, "lost target " + targetLabel);
						target = null;
						aimingActive = false;
						releaseKeys(mc);
						if (swappedByUs && (swapBackAfterHit.get() || (swapBack.get() && player.onGround()))) {
							restoreSlot(mc);
						}
						state = State.ACQUIRE;
						return;
					}
					boolean slamWindow = stunSlamWindow(mc);
					stunSlamEngaged = slamWindow;
					boolean window = strikeWindow(mc) || slamWindow;
					// Swap timing: "On Strike" only equips inside the strike window, so the
					// mace is in hand for the hit itself instead of being held permanently.
					if (autoSwap.get() && !maceReady) {
						if (!swapOnlyOnHit.get() && player.onGround() && ("Pre-Equip".equals(swapTiming.get()) || window)) {
							equipMace(mc);
						}
					}
					aimingActive = shouldAim(mc, window);
					if (aimingActive) {
						angleDiff = silentAim.get() ? silentAngleDiff(mc, target) : aimAt(mc, target);
						updateSilentRotation(mc);
						if (airControl.get() && wasAirborne) {
							steer(mc, target);
						}
					} else {
						// Not aiming: no lock-on, no steering fighting the player's movement.
						angleDiff = 999.0;
						releaseKeys(mc);
					}
					if (window && canStrike(mc) && doStrike(mc)) {
						state = State.STRIKE;
					}
				}
				case STRIKE -> {
					if (target != null && (aimingActive || "Always".equals(aimBehavior.get()))) {
						angleDiff = silentAim.get() ? silentAngleDiff(mc, target) : aimAt(mc, target);
						updateSilentRotation(mc);
						if (airControl.get() && wasAirborne) {
							steer(mc, target);
						}
					} else {
						releaseKeys(mc);
					}
					verifyStrike(mc);
				}
			}
		}

		// --- Sensors ---------------------------------------------------------------

		private boolean isWindCharge(ItemStack s) {
			return s != null && !s.isEmpty() && itemPath(s).contains("wind_charge");
		}

		/**
		 * Lunge swap: with a wind charge in hand, a left-click press throws the
		 * charge (optional launch tech) and immediately swaps to the mace so the
		 * follow-up fall smash is ready. Bind Auto Mace itself as the lunge key.
		 */
		private void handleLunge(Minecraft mc) {
			boolean down = false;
			try {
				down = isKeyDown(mc.options.keyAttack);
			} catch (Throwable ignored) {
			}
			boolean edge = down && !prevAttackDown;
			prevAttackDown = down;
			if (!edge || !lungeSwap.get()) {
				return;
			}
			try {
				if (!isWindCharge(mainHand())) {
					return;
				}
				if (lungeThrow.get()) {
					useMainHand();
				}
				if (autoSwap.get()) {
					equipCooldown = 0;
					equipMace(mc);
					debug(mc, "lunge swap to mace");
				}
			} catch (Throwable ignored) {
			}
		}

		private void updateSensors(Minecraft mc) {
			var player = mc.player;
			fallNow = player.fallDistance;
			velY = player.getDeltaMovement().y;
			strengthNow = attackStrength(0.5f);
			heightAboveGround = heightAboveGround(mc);
			maceReady = isMace(mainHand());
			maceLoc = locateMace(mc);
			hasMaceAnywhere = !"none".equals(maceLoc);
			if (maceReady) {
				equipAttempts = 0;
			}
			if (target != null) {
				targetDist = target.distanceTo(player);
			}
		}

		private double heightAboveGround(Minecraft mc) {
			try {
				var p = mc.player;
				double x = p.getX();
				double y = p.getY();
				double z = p.getZ();
				for (int i = 1; i <= 24; i++) {
					BlockPos bp = BlockPos.containing(x, y - i, z);
					var st = mc.level.getBlockState(bp);
					if (!st.isAir() && !st.getCollisionShape(mc.level, bp).isEmpty()) {
						return Math.max(0.0, y - (bp.getY() + 1));
					}
				}
			} catch (Throwable ignored) {
			}
			return 99.0;
		}

		private String locateMace(Minecraft mc) {
			try {
				if (isMace(mainHand())) {
					return "mainhand";
				}
				var menu = mc.player.containerMenu;
				if (menu != null) {
					for (int i = 36; i <= 44 && i < menu.slots.size(); i++) {
						if (isMace(menu.getSlot(i).getItem())) {
							return "hotbar " + (i - 36);
						}
					}
					for (int i = 9; i <= 35 && i < menu.slots.size(); i++) {
						if (isMace(menu.getSlot(i).getItem())) {
							return "inventory";
						}
					}
				}
				if (isMace(offHand())) {
					return "offhand";
				}
			} catch (Throwable ignored) {
			}
			return "none";
		}

		// --- Equipment ---------------------------------------------------------------

		private boolean equipMace(Minecraft mc) {
			if (isMace(mainHand())) {
				maceReady = true;
				equipAttempts = 0;
				return true;
			}
			if (!autoSwap.get()) {
				return false;
			}
			if ("none".equals(maceLoc)) {
				return false;
			}
			if (equipCooldown > 0) {
				equipCooldown--;
				return false;
			}
			if (prevSelected < 0) {
				try {
					prevSelected = selectedHotbarIndex();
				} catch (Throwable ignored) {
				}
			}
			boolean ok = false;
			try {
				ok = ensureInMainHand(CombatModules::isMace);
			} catch (Throwable t) {
				debug(mc, "equip threw: " + t);
			}
			equipAttempts++;
			if (ok && isMace(mainHand())) {
				maceReady = true;
				swappedByUs = true;
				equipAttempts = 0;
				debug(mc, "mace equipped (" + maceLoc + ")");
				return true;
			}
			equipCooldown = 3;
			if (equipAttempts >= 6) {
				debug(mc, "no usable mace found after retries (loc=" + maceLoc + ")");
				equipAttempts = 0;
			}
			return false;
		}

		private void restoreSlot(Minecraft mc) {
			if (prevSelected >= 0) {
				try {
					selectHotbar(prevSelected);
					debug(mc, "restored hotbar slot " + prevSelected);
				} catch (Throwable ignored) {
				}
				swappedByUs = false;
				prevSelected = -1;
			}
		}

		// --- Targeting ---------------------------------------------------------------

		private String labelOf(Entity e) {
			try {
				return e.getClass().getSimpleName() + " \"" + displayName(e) + "\"";
			} catch (Throwable t) {
				return e.getClass().getSimpleName();
			}
		}

		private boolean isValidTarget(Minecraft mc, Entity e, boolean acquisition) {
			if (e == null || mc == null || mc.player == null) {
				return false;
			}
			if (e == mc.player || !e.isAlive()) {
				return false;
			}
			if (!(e instanceof LivingEntity le) || le.getHealth() <= 0) {
				return false;
			}
			String type = targetType.get();
			boolean isPlayer = e instanceof Player;
			if ("Players Only".equals(type) && !isPlayer) {
				return false;
			}
			if ("Mobs Only".equals(type) && isPlayer) {
				return false;
			}
			if (ignoreInvisible.get() && e.isInvisible()) {
				return false;
			}
			if (skipFriends.get() && isPlayer && PlayerData.isFriend(displayName(e))) {
				return false;
			}
			double dist = e.distanceTo(mc.player);
			if (dist > acquireRange.get()) {
				return false;
			}
			if (acquisition && fovDegrees.get() < 360) {
				double ang = angleTo(e);
				if (ang > fovDegrees.get() / 2.0) {
					return false;
				}
			}
			if (requireLos.get() && !hasLos(mc, e)) {
				return false;
			}
			return true;
		}

		private boolean hasLos(Minecraft mc, Entity e) {
			try {
				Vec3 eye = mc.player.getEyePosition();
				Vec3 to = e.getEyePosition();
				var ctx = new ClipContext(eye, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, mc.player);
				var hit = mc.level.clip(ctx);
				if (hit.getType() == HitResult.Type.MISS) {
					return true;
				}
				return hit.getLocation().distanceTo(eye) >= eye.distanceTo(to) - 0.5;
			} catch (Throwable t) {
				return true;
			}
		}

		private Entity acquireTarget(Minecraft mc) {
			Entity best = null;
			double bestScore1 = Double.MAX_VALUE;
			double bestScore2 = Double.MAX_VALUE;
			String mode = targetMode.get();
			Entity cross = null;
			try {
				if (mc.hitResult instanceof EntityHitResult ehr) {
					cross = ehr.getEntity();
				}
			} catch (Throwable ignored) {
			}
			try {
				for (Entity e : mc.level.entitiesForRendering()) {
					if (!isValidTarget(mc, e, true)) {
						continue;
					}
					double dist = e.distanceTo(mc.player);
					double s1;
					double s2 = dist;
					switch (mode) {
						case "Lowest Health" -> {
							s1 = ((LivingEntity) e).getHealth();
						}
						case "Crosshair Priority" -> {
							s1 = (e == cross) ? 0.0 : 1.0;
						}
						case "Closest Angle" -> {
							s1 = fovDegrees.get() >= 360 ? dist : angleTo(e);
						}
						default -> {
							s1 = dist;
						}
					}
					if (s1 < bestScore1 - 1e-9 || (Math.abs(s1 - bestScore1) < 1e-9 && s2 < bestScore2)) {
						best = e;
						bestScore1 = s1;
						bestScore2 = s2;
					}
				}
			} catch (Throwable ignored) {
			}
			if (best != null) {
				targetDist = best.distanceTo(mc.player);
			}
			return best;
		}

		// --- Aim (visible camera rotation, or silent strike-time rotation when Silent Aim is on) ---

		private Vec3 aimPoint(Minecraft mc, Entity e) {
			Vec3 pos = e.position();
			if (predictMovement.get()) {
				double dist = e.distanceTo(mc.player);
				double lead = Math.min(8.0, dist) * predictionFactor.get();
				pos = pos.add(e.getDeltaMovement().scale(lead));
			}
			double aimY = pos.y + e.getBbHeight() * aimHeight.get();
			return new Vec3(pos.x, aimY, pos.z);
		}

		private float[] desiredRotation(Minecraft mc, Entity e) {
			var player = mc.player;
			Vec3 eye = player.getEyePosition();
			Vec3 aim = aimPoint(mc, e);
			float wantYaw = yawTo(eye, aim);
			float wantPitch = Math.max(-90.0f, Math.min(90.0f, pitchTo(eye, aim)));
			return new float[]{wantYaw, wantPitch};
		}

		private void updateSilentRotation(Minecraft mc) {
			if (!silentAim.get() || !silentPackets.get() || target == null) {
				return;
			}
			float[] want = desiredRotation(mc, target);
			Ctx.setSilentRotation(want[0], want[1]);
		}

		/** Auto Stun Slam window: airborne, falling, target below and close horizontally -> dive-strike it. */
		private boolean stunSlamWindow(Minecraft mc) {
			if (!autoStunSlam.get() || target == null) {
				return false;
			}
			var player = mc.player;
			if (player.onGround() || velY > -0.1) {
				return false;
			}
			if (fallNow < minFall.get() * 0.5) {
				return false;
			}
			if (target.getY() >= player.getY()) {
				return false;
			}
			double dx = target.getX() - player.getX();
			double dz = target.getZ() - player.getZ();
			double horiz = Math.sqrt(dx * dx + dz * dz);
			return horiz <= stunSlamRange.get();
		}

		/** Silent-aim angle: how far the real camera is from the target WITHOUT rotating it. */
		private double silentAngleDiff(Minecraft mc, Entity e) {
			var player = mc.player;
			float[] want = desiredRotation(mc, e);
			float dy = Math.abs(wrapDegrees(want[0] - player.getYRot()));
			float dp = Math.abs(want[1] - player.getXRot());
			return Math.max(dy, dp);
		}

		private double aimAt(Minecraft mc, Entity e) {
			var player = mc.player;
			float[] want = desiredRotation(mc, e);
			float wantYaw = want[0];
			float wantPitch = want[1];
			float curYaw = player.getYRot();
			float curPitch = player.getXRot();
			if ("Snap".equals(aimMode.get())) {
				player.setYRot(wantYaw);
				player.setXRot(wantPitch);
				return Math.max(Math.abs(wrapDegrees(wantYaw - player.getYRot())),
						Math.abs(wantPitch - player.getXRot()));
			}
			double step = turnSpeed.get();
			float dy = wrapDegrees(wantYaw - curYaw);
			float dp = wantPitch - curPitch;
			float moveYaw = (float) Math.max(-step, Math.min(step, dy));
			float movePitch = (float) Math.max(-step, Math.min(step, dp));
			player.setYRot(curYaw + moveYaw);
			player.setXRot(Math.max(-90.0f, Math.min(90.0f, curPitch + movePitch)));
			float remainYaw = Math.abs(wrapDegrees(wantYaw - player.getYRot()));
			float remainPitch = Math.abs(wantPitch - player.getXRot());
			return Math.max(remainYaw, remainPitch);
		}

		private void steer(Minecraft mc, Entity target) {
			try {
				setKeyDown(mc.options.keyUp, true);
				steerUpHeld = true;
				float desired = yawTo(mc.player.position(), target.position());
				float rel = wrapDegrees(desired - mc.player.getYRot());
				boolean left = rel < -45.0f;
				boolean right = rel > 45.0f;
				setKeyDown(mc.options.keyLeft, left);
				steerLeftHeld = left;
				setKeyDown(mc.options.keyRight, right);
				steerRightHeld = right;
			} catch (Throwable ignored) {
			}
		}

		private void releaseKeys(Minecraft mc) {
			// Only ever release keys this module pressed itself (steer ownership).
			// Releasing unconditionally every tick was killing the player's own
			// W/A/D input, which felt like moving slower / drifting in the air.
			try {
				if (mc == null || mc.options == null) {
					return;
				}
				if (steerUpHeld) {
					steerUpHeld = false;
					setKeyDown(mc.options.keyUp, false);
				}
				if (steerLeftHeld) {
					steerLeftHeld = false;
					setKeyDown(mc.options.keyLeft, false);
				}
				if (steerRightHeld) {
					steerRightHeld = false;
					setKeyDown(mc.options.keyRight, false);
				}
			} catch (Throwable ignored) {
			}
		}

		// --- Strike --------------------------------------------------------------------

		private boolean fallingGate(Minecraft mc) {
			boolean falling = !mc.player.onGround() && velY < -0.05;
			if (smashOnly.get()) {
				return falling && fallNow >= minFall.get();
			}
			if (requireFalling.get()) {
				return falling && fallNow >= minFall.get();
			}
			return true;
		}

		/**
		 * True when everything for a hit is satisfied EXCEPT aim alignment and
		 * mace-in-hand: range, fall gate, ground-abort, attack strength,
		 * interval and the optional manual attack-key requirement. This is
		 * the moment the mace swap and the aim engage.
		 */
		private boolean strikeWindow(Minecraft mc) {
			if (target == null) {
				return false;
			}
			if (targetDist < 0 || targetDist > maxRange.get()) {
				return false;
			}
			if (!fallingGate(mc)) {
				return false;
			}
			boolean fallGateActive = requireFalling.get() || smashOnly.get();
			if (fallGateActive && !mc.player.onGround() && heightAboveGround < abortGroundHeight.get()) {
				return false;
			}
			if (strengthNow < (stunSlamEngaged ? Math.min(minStrength.get(), stunSlamMinStrength.get()) : minStrength.get())) {
				return false;
			}
			if (System.currentTimeMillis() - lastAttackAt < minIntervalMs.get()) {
				return false;
			}
			if (requireAttackKey.get()) {
				try {
					if (!isKeyDown(mc.options.keyAttack)) {
						return false;
					}
				} catch (Throwable ignored) {
					return false;
				}
			}
			return true;
		}

		/** Aim Behavior setting: Strike Only aims inside the strike window; While Attacking aims only while the user holds attack/use; Always is the old permanent lock-on. */
		private boolean shouldAim(Minecraft mc, boolean window) {
			String behaviour = aimBehavior.get();
			if ("Always".equals(behaviour)) {
				return true;
			}
			if ("While Attacking".equals(behaviour)) {
				try {
					return isKeyDown(mc.options.keyAttack) || isKeyDown(mc.options.keyUse);
				} catch (Throwable ignored) {
					return false;
				}
			}
			return window;
		}

		private boolean canStrike(Minecraft mc) {
			if (target == null) {
				return false;
			}
			if (swapOnlyOnHit.get()) {
				// The mace is swapped in at the hit itself (doStrike), so striking
				// only requires a mace existing somewhere (or already being held).
				if (!maceReady && !isMace(mainHand()) && (!autoSwap.get() || !hasMaceAnywhere)) {
					return false;
				}
			} else if (!maceReady || !isMace(mainHand())) {
				return false;
			}
			if (targetDist > maxRange.get()) {
				return false;
			}
			if (!silentAim.get() && angleDiff > aimTolerance.get()) {
				return false;
			}
			if (!fallingGate(mc)) {
				return false;
			}
			boolean fallGateActive = requireFalling.get() || smashOnly.get();
			if (fallGateActive && !mc.player.onGround() && heightAboveGround < abortGroundHeight.get()) {
				return false;
			}
			if (strengthNow < (stunSlamEngaged ? Math.min(minStrength.get(), stunSlamMinStrength.get()) : minStrength.get())) {
				return false;
			}
			if (System.currentTimeMillis() - lastAttackAt < minIntervalMs.get()) {
				return false;
			}
			return true;
		}

		private boolean doStrike(Minecraft mc) {
			if (swapOnlyOnHit.get() && autoSwap.get() && !isMace(mainHand())) {
				// Only now — at the hit itself — do we swap to the mace. Nothing
				// swaps while airborne during tracking.
				equipCooldown = 0;
				equipMace(mc);
				if (!isMace(mainHand())) {
					debug(mc, "strike aborted: mace equip failed");
					return false;
				}
			}
			try {
				healthBefore = target instanceof LivingEntity le ? le.getHealth() : -1.0f;
			} catch (Throwable ignored) {
				healthBefore = -1.0f;
			}
			if (silentAim.get()) {
				// Silent strike: borrow the target rotation for the hit only, then put
				// the real camera rotation straight back so the view never moves.
				var player = mc.player;
				float saveYaw = player.getYRot();
				float savePitch = player.getXRot();
				float[] want = desiredRotation(mc, target);
				player.setYRot(want[0]);
				player.setXRot(want[1]);
				try {
					attack(target);
				} finally {
					player.setYRot(saveYaw);
					player.setXRot(savePitch);
				}
			} else {
				attack(target);
			}
			lastAttackAt = System.currentTimeMillis();
			strikeAt = lastAttackAt;
			swings++;
			debug(mc, "strike at " + targetLabel + " dist=" + fmt(targetDist)
					+ " fall=" + fmt(fallNow) + " str=" + fmt(strengthNow));
			return true;
		}

		private void verifyStrike(Minecraft mc) {
			if (target == null) {
				state = State.ACQUIRE;
				return;
			}
			boolean confirmed = false;
			try {
				if (target instanceof LivingEntity le) {
					if (le.hurtTime > 0 || (healthBefore >= 0 && le.getHealth() < healthBefore - 0.01f)) {
						confirmed = true;
					}
				}
			} catch (Throwable ignored) {
			}
			long age = System.currentTimeMillis() - strikeAt;
			if (confirmed) {
				hits++;
				debug(mc, "hit confirmed on " + targetLabel);
				finishStrike(mc, true);
			} else if (age > 300) {
				misses++;
				debug(mc, "strike missed " + targetLabel + " (dist=" + fmt(targetDist) + ")");
				finishStrike(mc, false);
			}
		}

		private void finishStrike(Minecraft mc, boolean hit) {
			aimingActive = false;
			if (swapBackAfterHit.get() && swappedByUs) {
				// The mace was only borrowed for the hit; hand the slot back now.
				restoreSlot(mc);
			}
			if (target == null || !isValidTarget(mc, target, false)) {
				target = null;
				releaseKeys(mc);
				state = State.ACQUIRE;
			} else {
				state = State.TRACK;
			}
		}

		// --- Debug ---------------------------------------------------------------------

		private void debug(Minecraft mc, String msg) {
			if (!debugLog.get()) {
				return;
			}
			long now = System.currentTimeMillis();
			if (now - lastDebugAt < 400L) {
				return;
			}
			lastDebugAt = now;
			PlayerData.logEvent("[AutoMace] " + msg);
			try {
				if (mc != null && mc.player != null) {
					mc.player.sendSystemMessage(Component.literal("[AutoMace] " + msg));
				}
			} catch (Throwable ignored) {
			}
		}

		private static String fmt(double v) {
			if (Double.isNaN(v) || Double.isInfinite(v)) {
				return "-";
			}
			return String.format(java.util.Locale.ROOT, "%.2f", v);
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled || !debugHud.get()) {
				return;
			}
			int w = 190;
			int h = 116;
			int y = 8;
			Ctx.fill(g, 4, y, 4 + w, y + h, 0xB0081424);
			Ctx.outline(g, 4, y, w, h, Theme.accent());
			Ctx.drawText(g, "Auto Mace [debug]", 8, y + 3, Theme.accent());
			String[] lines = {
					"State: " + state + "  Mace: " + maceLoc,
					"Target: " + targetLabel + " @" + fmt(targetDist),
					"Angle: " + fmt(angleDiff) + "deg  Str: " + fmt(strengthNow),
					"Fall: " + fmt(fallNow) + "  velY: " + fmt(velY),
					"Ground: " + fmt(heightAboveGround) + "  Swings: " + swings,
					"Hits: " + hits + "  Misses: " + misses + "  Err: " + internalErrors,
					"FOV: " + fovDegrees.get() + "  Mode: " + targetMode.get(),
					"Aim: " + aimBehavior.get() + (aimingActive ? " [ENGAGED]" : ""),
					"Swap: " + swapTiming.get() + "  Back: " + swapBackAfterHit.get(),
					"SwapHit: " + swapOnlyOnHit.get() + "  Lunge: " + lungeSwap.get() + "  Slam: " + (autoStunSlam.get() ? (stunSlamEngaged ? "ENGAGED" : "on") : "off")
			};
			int ly = y + 14;
			for (String line : lines) {
				Ctx.drawText(g, line, 8, ly, 0xFFD6E6F2);
				ly += 10;
			}
		}
	}

	// =============================================================================
	// 2. Auto Totem
	// =============================================================================
	public static final class AutoTotem extends Module {
		private final Setting.IntSetting healthPercent = int_("Health Percent", 50, 1, 100);
		private final Setting.IntSetting retryTicks = int_("Retry Interval", 4, 1, 40);
		private final Setting.BoolSetting notifyMissing = bool("Notify When Missing", true);
		private final Setting.BoolSetting combatRange = bool("Also Equip Near Enemies", true);
		private final Setting.DoubleSetting enemyRange = dbl("Enemy Range", 12.0, 4.0, 32.0, 0.5);
		private final Setting.ChoiceSetting swapMode = choice("Swap Mode", "Offhand", "Offhand", "Mainhand", "Offhand Then Mainhand");
		private final Setting.BoolSetting restoreWhenHealed = bool("Restore Slot When Healed", true);
		private final Setting.IntSetting warnPercent = int_("Warn Percent", 35, 0, 100);
		private final Setting.BoolSetting popReflex = bool("Pop Reflex", true);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private boolean notified;
		private boolean wasTotemOffhand;
		private boolean swappedMainByUs;
		private int prevSlot = -1;
		private long equips;
		private long notices;
		private long lastWarnAt;
		private Entity threat;

		public AutoTotem() {
			super("Auto Totem", "Keeps a totem of undying ready (offhand or mainhand) once health drops below the threshold or an enemy closes in; reflex re-equips after a pop and warns when none is left.", Category.COMBAT);
		}

		@Override
		public void onEnable() {
			notified = false;
			wasTotemOffhand = false;
		}

		@Override
		public void onDisable() {
			restoreMainSlot();
			threat = null;
		}

		private void restoreMainSlot() {
			if (swappedMainByUs && prevSlot >= 0) {
				try {
					selectHotbar(prevSlot);
				} catch (Throwable ignored) {
				}
			}
			swappedMainByUs = false;
			prevSlot = -1;
		}

		private String totemLocation() {
			try {
				if (isTotem(offHand())) {
					return "offhand";
				}
				if (isTotem(mainHand())) {
					return "mainhand";
				}
				if (countItem(CombatModules::isTotem) > 0) {
					return "inventory";
				}
			} catch (Throwable ignored) {
			}
			return "none";
		}

		private boolean equipTotem(Minecraft mc) {
			String mode = swapMode.get();
			boolean ok = false;
			try {
				switch (mode) {
					case "Mainhand" -> ok = equipMainhandTotem();
					case "Offhand Then Mainhand" -> {
						ok = ensureInOffHand(CombatModules::isTotem);
						if (!ok || !isTotem(offHand())) {
							ok = equipMainhandTotem();
						}
					}
					default -> ok = ensureInOffHand(CombatModules::isTotem);
				}
			} catch (Throwable t) {
				ok = false;
			}
			if (ok) {
				equips++;
				notified = false;
			}
			return ok;
		}

		private boolean equipMainhandTotem() {
			try {
				if (isTotem(mainHand())) {
					return true;
				}
				if (!swappedMainByUs) {
					prevSlot = selectedHotbarIndex();
					swappedMainByUs = true;
				}
				return equipBest(CombatModules::isTotem);
			} catch (Throwable t) {
				return false;
			}
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			float pct = mc.player.getHealth() / Math.max(1.0f, mc.player.getMaxHealth()) * 100.0f;
			threat = combatRange.get() ? nearestTarget(enemyRange.get(), true, false, true) : null;

			// Pop detection: the offhand totem vanished while we are hurt. The
			// reflex path bypasses the retry interval so the next totem lands
			// immediately instead of one interval later.
			boolean hasOffhand = isTotem(offHand());
			boolean popped = popReflex.get() && wasTotemOffhand && !hasOffhand && pct <= healthPercent.get() + 15.0f;
			wasTotemOffhand = hasOffhand;
			if (hasOffhand) {
				notified = false;
			}

			// Restore the pre-totem mainhand once comfortably healed.
			if (restoreWhenHealed.get() && swappedMainByUs && pct > healthPercent.get() + 15.0f) {
				restoreMainSlot();
			}

			boolean want = pct <= healthPercent.get() || threat != null;
			if (!want && !popped) {
				maybeWarn(mc, pct);
				return;
			}
			if (isTotem(offHand()) || isTotem(mainHand())) {
				notified = false;
				maybeWarn(mc, pct);
				return;
			}
			if (!popped && !every(Math.max(1, retryTicks.get()), 0)) {
				return;
			}
			if (countItem(CombatModules::isTotem) <= 0 && !popped) {
				if (notifyMissing.get() && !notified) {
					notified = true;
					notices++;
					Notifications.push("Auto Totem: no totem in inventory");
				}
				maybeWarn(mc, pct);
				return;
			}
			equipTotem(mc);
			maybeWarn(mc, pct);
		}

		private void maybeWarn(Minecraft mc, float pct) {
			int warn = warnPercent.get();
			if (warn <= 0 || pct > warn) {
				return;
			}
			try {
				if (isTotem(offHand()) || isTotem(mainHand())) {
					return;
				}
				if (countItem(CombatModules::isTotem) > 0) {
					return;
				}
			} catch (Throwable ignored) {
				return;
			}
			long now = System.currentTimeMillis();
			if (now - lastWarnAt < 10000L) {
				return;
			}
			lastWarnAt = now;
			notices++;
			Notifications.push("Auto Totem: LOW HEALTH and no totems left!");
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled || !debugHud.get()) {
				return;
			}
			Minecraft mc = mc();
			if (mc == null || mc.player == null) {
				return;
			}
			float pct = mc.player.getHealth() / Math.max(1.0f, mc.player.getMaxHealth()) * 100.0f;
			String state;
			if (isTotem(offHand()) || isTotem(mainHand())) {
				state = "READY";
			} else if (pct <= healthPercent.get()) {
				state = "LOW HP";
			} else if (threat != null) {
				state = "ENEMY NEAR";
			} else {
				state = "OK";
			}
			int w = 190;
			int h = 78;
			Ctx.fill(g, 4, 8, 4 + w, 8 + h, 0xB0081424);
			Ctx.outline(g, 4, 8, w, h, Theme.accent());
			Ctx.drawText(g, "Auto Totem [debug]", 8, 11, Theme.accent());
			String[] lines = {
					"State: " + state + "  Loc: " + totemLocation(),
					"Health: " + Math.round(pct) + "% (gate " + healthPercent.get() + "%)",
					"Threat: " + (threat != null ? displayName(threat) : "-"),
					"Equips: " + equips + "  Notices: " + notices,
					"Mode: " + swapMode.get() + "  Reflex: " + popReflex.get()
			};
			int ly = 22;
			for (String line : lines) {
				Ctx.drawText(g, line, 8, ly, 0xFFD6E6F2);
				ly += 10;
			}
		}
	}

	// =============================================================================
	// 3. Auto Crystal
	// =============================================================================
	public static final class AutoCrystal extends Module {
		// --- Targeting ---
		private final Setting.DoubleSetting targetRange = dbl("Target Range", 8.0, 2.0, 16.0, 0.5);
		private final Setting.DoubleSetting placeRange = dbl("Place Range", 5.5, 2.0, 8.0, 0.25);
		private final Setting.BoolSetting stickyTarget = bool("Sticky Target", true);
		private final Setting.BoolSetting skipFriends = bool("Skip Friends", true);
		// --- Damage gates ---
		private final Setting.IntSetting minDamage = int_("Minimum Damage", 4, 0, 40);
		private final Setting.IntSetting maxSelf = int_("Maximum Self Damage", 6, 0, 40);
		private final Setting.BoolSetting facePlace = bool("Face Place", false);
		private final Setting.BoolSetting requireLethal = bool("Require Lethal Break", false);
		private final Setting.BoolSetting armorAdjusted = bool("Armor-Adjusted Prediction", true);
		private final Setting.DoubleSetting damageRadius = dbl("Damage Radius", 6.0, 3.0, 10.0, 0.5);
		// --- Cycle ---
		private final Setting.BoolSetting breakExisting = bool("Break Existing Crystals", true);
		private final Setting.BoolSetting sequential = bool("Sequential Cycles", true);
		private final Setting.IntSetting cycleCooldown = int_("Cycle Cooldown", 14, 0, 100);
		private final Setting.IntSetting placeDelay = int_("Place Delay", 2, 0, 20);
		private final Setting.IntSetting breakDelay = int_("Break Delay", 1, 0, 20);
		private final Setting.BoolSetting swapBack = bool("Swap Back After Cycle", true);
		private final Setting.BoolSetting antiSuicide = bool("Anti Suicide", true);
		// --- Aim / prediction ---
		private final Setting.ChoiceSetting rotateMode = choice("Rotate Mode", "Snap", "Snap", "Smooth", "None");
		private final Setting.DoubleSetting rotateSmoothness = dbl("Rotate Smoothness", 0.6, 0.05, 1.0, 0.05);
		private final Setting.BoolSetting predictMovement = bool("Predict Movement", true);
		private final Setting.DoubleSetting predictionFactor = dbl("Prediction Factor", 1.0, 0.0, 3.0, 0.1);
		// --- Debug ---
		private final Setting.BoolSetting debugLog = bool("Debug Logging", false);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private enum Phase { SCAN, PLACE, BREAK, COOLDOWN }

		private Phase phase = Phase.SCAN;
		private Entity target;
		private String targetLabel = "-";
		private BlockPos placedBase;
		private int timer;
		private int phaseTicks;
		private int prevSlot = -1;
		private boolean swappedByUs;
		private double lastTargetDmg;
		private double lastSelfDmg;
		private String spotLabel = "-";
		private long cycles;
		private long breaks;
		private long passes;
		private long lastDebugAt;
		private Minecraft mcRef;

		public AutoCrystal() {
			super("Auto Crystal", "Crystal PvP cycle: scores every blast-resistant placement by predicted (armor-adjusted) damage to the target vs yourself, places at the best spot, then breaks only while the numbers still favour you. Face-place, lethal-gating, movement prediction and anti-suicide included.", Category.COMBAT);
		}

		@Override
		public void onDisable() {
			restoreCrystalSlot(mcRef);
			phase = Phase.SCAN;
			target = null;
			placedBase = null;
			timer = 0;
			phaseTicks = 0;
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			mcRef = mc;
			try {
				tickInternal(mc);
			} catch (Throwable t) {
				debug(mc, "error recovered: " + t);
				phase = Phase.SCAN;
				placedBase = null;
				restoreCrystalSlot(mc);
			}
		}

		private void tickInternal(Minecraft mc) {
			phaseTicks++;
			switch (phase) {
				case SCAN -> scanPhase(mc);
				case PLACE -> placePhase(mc);
				case BREAK -> breakPhase(mc);
				case COOLDOWN -> {
					if (timer > 0) {
						timer--;
					} else {
						toPhase(Phase.SCAN);
					}
				}
			}
		}

		private void toPhase(Phase next) {
			phase = next;
			phaseTicks = 0;
		}

		// --- Target handling --------------------------------------------------------

		private boolean validTarget(Minecraft mc, Entity e) {
			if (e == null || e == mc.player || !e.isAlive()) {
				return false;
			}
			if (!(e instanceof LivingEntity le) || le.getHealth() <= 0) {
				return false;
			}
			if (skipFriends.get() && e instanceof Player && PlayerData.isFriend(displayName(e))) {
				return false;
			}
			return distance(mc.player, e) <= targetRange.get() + 2.0;
		}

		private Entity acquireTarget(Minecraft mc) {
			if (stickyTarget.get() && validTarget(mc, target)) {
				return target;
			}
			Entity found = nearestTarget(targetRange.get(), true, false, skipFriends.get());
			if (found != null) {
				target = found;
				targetLabel = displayName(found);
				debug(mc, "acquired " + targetLabel);
			}
			return found;
		}

		private Vec3 predictedPos(Entity e) {
			Vec3 pos = e.position();
			if (!predictMovement.get() || e == null) {
				return pos;
			}
			try {
				Minecraft mc = mcRef;
				double dist = mc != null && mc.player != null ? distance(mc.player, e) : 4.0;
				double ticks = Math.min(12.0, Math.max(1.0, dist)) * 0.5 * predictionFactor.get();
				return pos.add(e.getDeltaMovement().scale(ticks));
			} catch (Throwable ignored) {
				return pos;
			}
		}

		// --- Damage model -----------------------------------------------------------

		/** Armor-adjusted explosion estimate; facePlace ignores line-of-sight exposure for the victim. */
		private double adjustedDamage(Vec3 explosionPos, Entity victim, Vec3 victimPosOverride, boolean ignoreExposure) {
			if (explosionPos == null || victim == null) {
				return 0.0;
			}
			try {
				net.minecraft.world.phys.AABB box = victim.getBoundingBox();
				if (victimPosOverride != null) {
					Vec3 delta = victimPosOverride.subtract(victim.position());
					box = box.move(delta.x, delta.y, delta.z);
				}
				double power = damageRadius.get();
				double dist = Math.sqrt(boxDistanceSq(explosionPos, box));
				double impact = 1.0 - dist / (power * 2.0);
				if (impact <= 0) {
					return 0.0;
				}
				double f = (impact * impact + impact) / 2.0;
				double raw = f * 7.0 * power * 2.0 + 1.0;
				if (!ignoreExposure) {
					// Exposure is sampled against the victim's real box; with a
					// predicted position this is approximate but conservative.
					raw *= explosionExposure(explosionPos, victim);
				}
				if (armorAdjusted.get() && victim instanceof LivingEntity le) {
					try {
						int armor = le.getArmorValue();
						raw *= Math.max(0.15, 1.0 - armor * 0.04);
					} catch (Throwable ignored) {
					}
				}
				return raw;
			} catch (Throwable t) {
				return 0.0;
			}
		}

		private double targetDamageAt(Vec3 explosionPos) {
			if (target == null) {
				return 0.0;
			}
			return adjustedDamage(explosionPos, target, predictedPos(target), facePlace.get());
		}

		private double selfDamageAt(Vec3 explosionPos) {
			Minecraft mc = mcRef;
			if (mc == null || mc.player == null) {
				return 0.0;
			}
			return adjustedDamage(explosionPos, mc.player, null, false);
		}

		private double effectiveHealth(Entity e) {
			if (e instanceof LivingEntity le) {
				return le.getHealth() + Math.max(0.0f, le.getAbsorptionAmount());
			}
			return 20.0;
		}

		private boolean clearShot(Vec3 from, Vec3 to) {
			try {
				return hasClearPath(from, to);
			} catch (Throwable t) {
				return true;
			}
		}

		/** Full favourability test for breaking a crystal at {@code pos} right now. */
		private boolean favourable(Vec3 pos, boolean checkLethal) {
			double vsTarget = targetDamageAt(pos);
			double vsSelf = selfDamageAt(pos);
			lastTargetDmg = vsTarget;
			lastSelfDmg = vsSelf;
			if (vsTarget < minDamage.get()) {
				return false;
			}
			if (vsSelf > maxSelf.get()) {
				return false;
			}
			if (antiSuicide.get()) {
				Minecraft mc = mcRef;
				if (mc != null && mc.player != null && vsSelf >= effectiveHealth(mc.player)) {
					return false;
				}
			}
			if (checkLethal && requireLethal.get() && target != null && vsTarget < effectiveHealth(target)) {
				return false;
			}
			return true;
		}

		// --- Rotation -----------------------------------------------------------------

		private void rotateFor(Vec3 look) {
			switch (rotateMode.get()) {
				case "None" -> {
				}
				case "Smooth" -> rotateToward(look, rotateSmoothness.get(), true);
				default -> rotateToward(look, 1.0, true);
			}
		}

		// --- Slot handling ------------------------------------------------------------

		private boolean equipCrystal(Minecraft mc) {
			try {
				if (itemPath(mainHand()).equals("end_crystal")) {
					return true;
				}
				if (prevSlot < 0) {
					prevSlot = selectedHotbarIndex();
				}
				boolean ok = equipPreferred("end_crystal");
				if (ok) {
					swappedByUs = true;
				}
				return ok;
			} catch (Throwable t) {
				return false;
			}
		}

		private void restoreCrystalSlot(Minecraft mc) {
			try {
				if (swapBack.get() && swappedByUs && prevSlot >= 0 && mc != null && mc.player != null) {
					selectHotbar(prevSlot);
				}
			} catch (Throwable ignored) {
			}
			swappedByUs = false;
			prevSlot = -1;
		}

		// --- Phases -------------------------------------------------------------------

		private void scanPhase(Minecraft mc) {
			Entity t = acquireTarget(mc);
			if (t == null) {
				return;
			}
			// 1) Break a pre-existing crystal if the numbers favour us right now.
			if (breakExisting.get()) {
				Entity bestCrystal = null;
				double bestDmg = -1.0;
				for (Entity e : entitiesInRange(targetRange.get() + 4.0)) {
					if (!isCrystal(e)) {
						continue;
					}
					Vec3 cPos = e.position().add(0, 0.4, 0);
					if (distance(mc.player, e) > placeRange.get() + 3.0) {
						continue;
					}
					if (!clearShot(mc.player.getEyePosition(), cPos)) {
						continue;
					}
					if (!favourable(cPos, true)) {
						continue;
					}
					if (lastTargetDmg > bestDmg) {
						bestDmg = lastTargetDmg;
						bestCrystal = e;
					}
				}
				if (bestCrystal != null) {
					rotateFor(bestCrystal.position());
					attack(bestCrystal);
					breaks++;
					debug(mc, "broke existing crystal near " + targetLabel + " (~" + fmt(lastTargetDmg) + " dmg)");
					finishCycle(mc);
					return;
				}
			}
			// 2) Otherwise find the best placement spot and move to PLACE.
			BlockPos best = findBestSpot(mc, t);
			if (best == null) {
				return;
			}
			placedBase = best;
			toPhase(Phase.PLACE);
		}

		private void placePhase(Minecraft mc) {
			if (placedBase == null || !validTarget(mc, target)) {
				placedBase = null;
				toPhase(Phase.SCAN);
				return;
			}
			if (phaseTicks > 60) {
				debug(mc, "placement timed out");
				placedBase = null;
				restoreCrystalSlot(mc);
				toPhase(Phase.SCAN);
				return;
			}
			if (!isBlastResistant(placedBase) || !isAir(placedBase.above())) {
				// World changed under us (someone mined/filled the spot): rescan.
				placedBase = null;
				toPhase(Phase.SCAN);
				return;
			}
			BlockHitResult face = findPlacementFace(placedBase);
			if (face == null) {
				placedBase = null;
				toPhase(Phase.SCAN);
				return;
			}
			if (!equipCrystal(mc)) {
				if (phaseTicks > 20) {
					debug(mc, "no end crystals available");
					placedBase = null;
					toPhase(Phase.SCAN);
				}
				return;
			}
			Vec3 placePos = Vec3.atCenterOf(placedBase.above());
			lastTargetDmg = targetDamageAt(placePos);
			lastSelfDmg = selfDamageAt(placePos);
			spotLabel = placedBase.toShortString();
			rotateFor(Vec3.atCenterOf(placedBase));
			if (useOnBlock(face.getBlockPos(), face.getDirection())) {
				cycles++;
				debug(mc, "placed crystal at " + spotLabel + " (pred tgt " + fmt(lastTargetDmg) + ", self " + fmt(lastSelfDmg) + ")");
				timer = placeDelay.get();
				toPhase(Phase.BREAK);
			}
		}

		private void breakPhase(Minecraft mc) {
			if (timer > 0) {
				timer--;
				return;
			}
			if (placedBase == null || !validTarget(mc, target)) {
				placedBase = null;
				restoreCrystalSlot(mc);
				toPhase(Phase.SCAN);
				return;
			}
			if (phaseTicks > 80) {
				// Crystal never appeared or was taken: give up cleanly.
				debug(mc, "break timed out at " + placedBase.toShortString());
				placedBase = null;
				restoreCrystalSlot(mc);
				toPhase(Phase.SCAN);
				return;
			}
			Entity crystal = findPlacedCrystal(mc);
			if (crystal == null) {
				return;
			}
			Vec3 cPos = crystal.position().add(0, 0.4, 0);
			// Re-validate with live positions: the target may have moved out,
			// and our own health may have changed since placement.
			if (!favourable(cPos, true)) {
				if (antiSuicide.get() && lastSelfDmg >= effectiveHealth(mc.player)) {
					passes++;
					debug(mc, "anti-suicide abort: self ~" + fmt(lastSelfDmg) + " >= health");
					placedBase = null;
					restoreCrystalSlot(mc);
					toPhase(Phase.SCAN);
				} else {
					debugThrottled(mc, "holding break: tgt ~" + fmt(lastTargetDmg) + ", self ~" + fmt(lastSelfDmg));
				}
				return;
			}
			if (!clearShot(mc.player.getEyePosition(), cPos)) {
				debugThrottled(mc, "no line of sight to crystal");
				return;
			}
			rotateFor(crystal.position());
			attack(crystal);
			breaks++;
			debug(mc, "broke crystal (~" + fmt(lastTargetDmg) + " dmg to " + targetLabel + ", ~" + fmt(lastSelfDmg) + " self)");
			placedBase = null;
			finishCycle(mc);
		}

		private void finishCycle(Minecraft mc) {
			restoreCrystalSlot(mc);
			if (sequential.get()) {
				timer = breakDelay.get();
			} else {
				timer = cycleCooldown.get();
			}
			toPhase(Phase.COOLDOWN);
		}

		// --- Placement search -----------------------------------------------------------

		private BlockPos findBestSpot(Minecraft mc, Entity t) {
			Vec3 pred = predictedPos(t);
			BlockPos feet = BlockPos.containing(pred.x, pred.y, pred.z);
			BlockPos best = null;
			double bestScore = -Double.MAX_VALUE;
			for (int dx = -2; dx <= 2; dx++) {
				for (int dz = -2; dz <= 2; dz++) {
					BlockPos base = new BlockPos(feet.getX() + dx, feet.getY(), feet.getZ() + dz);
					if (!isBlastResistant(base) || !isAir(base.above())) {
						continue;
					}
					Vec3 cPos = Vec3.atCenterOf(base.above());
					if (cPos.distanceTo(mc.player.position()) > placeRange.get()) {
						continue;
					}
					if (!clearShot(mc.player.getEyePosition(), Vec3.atCenterOf(base))) {
						continue;
					}
					if (findPlacementFace(base) == null) {
						continue;
					}
					double vsTarget = targetDamageAt(cPos);
					double vsSelf = selfDamageAt(cPos);
					if (vsTarget < minDamage.get() || vsSelf > maxSelf.get()) {
						continue;
					}
					if (antiSuicide.get() && vsSelf >= effectiveHealth(mc.player)) {
						continue;
					}
					double score = vsTarget - vsSelf;
					if (score > bestScore) {
						bestScore = score;
						best = base;
						lastTargetDmg = vsTarget;
						lastSelfDmg = vsSelf;
					}
				}
			}
			if (best != null) {
				spotLabel = best.toShortString();
				debug(mc, "best spot " + spotLabel + " score " + fmt(bestScore)
						+ " (tgt " + fmt(lastTargetDmg) + ", self " + fmt(lastSelfDmg) + ")");
			}
			return best;
		}

		private Entity findPlacedCrystal(Minecraft mc) {
			if (placedBase == null) {
				return null;
			}
			Entity best = null;
			double bestDist = Double.MAX_VALUE;
			for (Entity e : entitiesInRange(placeRange.get() + 3.0)) {
				if (!isCrystal(e)) {
					continue;
				}
				BlockPos below = BlockPos.containing(e.getX(), e.getY() - 1, e.getZ());
				if (!below.equals(placedBase)) {
					continue;
				}
				double d = e.distanceTo(mc.player);
				if (d < bestDist) {
					bestDist = d;
					best = e;
				}
			}
			return best;
		}

		// --- Debug ------------------------------------------------------------------------

		private void debug(Minecraft mc, String msg) {
			if (!debugLog.get()) {
				return;
			}
			long now = System.currentTimeMillis();
			if (now - lastDebugAt < 250L) {
				return;
			}
			lastDebugAt = now;
			PlayerData.logEvent("[AutoCrystal] " + msg);
		}

		private void debugThrottled(Minecraft mc, String msg) {
			debug(mc, msg);
		}

		private static String fmt(double v) {
			if (Double.isNaN(v) || Double.isInfinite(v)) {
				return "-";
			}
			return String.format(java.util.Locale.ROOT, "%.1f", v);
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled || !debugHud.get()) {
				return;
			}
			int w = 210;
			int h = 112;
			Ctx.fill(g, 4, 8, 4 + w, 8 + h, 0xB0081424);
			Ctx.outline(g, 4, 8, w, h, Theme.accent());
			Ctx.drawText(g, "Auto Crystal [debug]", 8, 11, Theme.accent());
			String[] lines = {
					"Phase: " + phase + "  ticks: " + phaseTicks,
					"Target: " + targetLabel,
					"Spot: " + spotLabel,
					"Pred tgt: " + fmt(lastTargetDmg) + "  self: " + fmt(lastSelfDmg),
					"Target HP: " + (target instanceof LivingEntity le ? fmt(le.getHealth()) : "-"),
					"Cycles: " + cycles + "  Breaks: " + breaks + "  Passes: " + passes,
					"Min: " + minDamage.get() + "  MaxSelf: " + maxSelf.get(),
					"Faceplace: " + facePlace.get() + "  Lethal: " + requireLethal.get()
			};
			int ly = 22;
			for (String line : lines) {
				Ctx.drawText(g, line, 8, ly, 0xFFD6E6F2);
				ly += 10;
			}
		}
	}

	// =============================================================================
	// 4. Auto Sword
	// =============================================================================
	public static final class AutoSword extends Module {
		private final Setting.DoubleSetting range = dbl("Enemy Range", 8.0, 1.0, 32.0, 1.0);
		private final Setting.IntSetting checkInterval = int_("Check Interval", 10, 2, 100);
		private final Setting.BoolSetting keepOutOfCombat = bool("Unequip Out Of Combat", false);
		private final Setting.ChoiceSetting weaponPriority = choice("Weapon Priority", "Sword Only", "Sword Only", "Sword Or Axe", "Best Melee");
		private final Setting.IntSetting minTierScore = int_("Minimum Tier Score", 0, 0, 60);
		private final Setting.IntSetting lingerTicks = int_("Linger Ticks", 40, 0, 200);
		private final Setting.BoolSetting onlyWhenLooking = bool("Only When Enemy Looking", false);
		private final Setting.BoolSetting dontInterruptEating = bool("Don't Interrupt Eating", true);
		private final Setting.BoolSetting dontInterruptMining = bool("Don't Interrupt Mining", false);
		private final Setting.IntSetting equipDelayTicks = int_("Equip Delay Ticks", 0, 0, 60);
		private final Setting.DoubleSetting minEnemyDistance = dbl("Minimum Enemy Distance", 0.0, 0.0, 8.0, 0.5);
		private final Setting.BoolSetting notifyOnEnemy = bool("Notify On Enemy", false);
		private final Setting.BoolSetting approachOnly = bool("Only When Approaching", false);
		private final Setting.IntSetting swapCooldownTicks = int_("Swap Cooldown Ticks", 8, 0, 100);
		private final Setting.IntSetting hungerMinimum = int_("Hunger Minimum", 0, 0, 20);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private int previousSlot = -1;
		private boolean equippedByUs;
		private int lingerLeft;
		private long equips;
		private long restores;
		private Entity lastEnemy;
		private boolean wantNow;
		private double enemyDist = -1.0;
		private int enemySeenTicks;
		private long lastNotifyAt;
		private int lastEquipTick = -1000;

		public AutoSword() {
			super("Auto Sword", "Equips the best sword (or axe/mace fallback) while an enemy player is nearby, with linger hysteresis, tier floor, and no interrupting eating or mining.", Category.COMBAT);
		}

		@Override
		public void onDisable() {
			restoreSlot();
			enemySeenTicks = 0;
			lastEquipTick = -1000;
			lastEnemy = null;
			lingerLeft = 0;
			wantNow = false;
		}

		private void restoreSlot() {
			if (keepOutOfCombat.get() && equippedByUs && previousSlot >= 0) {
				try {
					selectHotbar(previousSlot);
					restores++;
				} catch (Throwable ignored) {
				}
			}
			previousSlot = -1;
			equippedByUs = false;
		}

		private Predicate<ItemStack> weaponPredicate() {
			return switch (weaponPriority.get()) {
				case "Sword Or Axe" -> s -> (isSword(s) || isAxe(s)) && tierScore(itemPath(s)) >= minTierScore.get();
				case "Best Melee" -> s -> (isSword(s) || isAxe(s) || isMace(s)) && tierScore(itemPath(s)) >= minTierScore.get();
				default -> s -> isSword(s) && tierScore(itemPath(s)) >= minTierScore.get();
			};
	}

		private boolean holdingWeapon() {
			try {
				return weaponPredicate().test(mainHand());
			} catch (Throwable t) {
				return false;
			}
		}

		private boolean isEatingOrDrinking() {
			try {
				ItemStack held = mainHand();
				if (isFood(held)) {
					return true;
				}
				String path = itemPath(held);
				return path.contains("potion") && !path.contains("splash") && !path.contains("lingering");
			} catch (Throwable t) {
				return false;
			}
		}

		private boolean isMining() {
			try {
				return crosshairBlock(4.5) != null;
			} catch (Throwable t) {
				return false;
			}
		}

		/** True when the enemy's velocity carries them toward us (closing distance). */
		private boolean enemyApproaching(Minecraft mc, Entity e) {
			try {
				var vel = e.getDeltaMovement();
				if (vel.lengthSqr() < 1.0E-4) {
					return false;
				}
				Vec3 toUs = mc.player.position().subtract(e.position());
				if (toUs.lengthSqr() < 1.0E-4) {
					return false;
				}
				return toUs.normalize().dot(vel) > 0.02;
			} catch (Throwable t) {
				return false;
			}
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc) || !every(Math.max(2, checkInterval.get()), 0)) {
				return;
			}
			Entity enemy = nearestTarget(range.get(), true, false, true);
			if (enemy != null && onlyWhenLooking.get() && !entityLookingAtPlayer(enemy, 60)) {
				enemy = null;
			}
			if (enemy != null && minEnemyDistance.get() > 0 && distance(mc.player, enemy) < minEnemyDistance.get()) {
				enemy = null;
			}
			if (enemy != null && approachOnly.get() && !entityLookingAtPlayer(enemy, 75) && !enemyApproaching(mc, enemy)) {
				enemy = null;
			}
			lastEnemy = enemy;
			enemyDist = enemy != null ? distance(mc.player, enemy) : -1.0;
			if (enemy != null) {
				enemySeenTicks += Math.max(2, checkInterval.get());
				if (notifyOnEnemy.get()) {
					long now = System.currentTimeMillis();
					if (now - lastNotifyAt > 30000L) {
						lastNotifyAt = now;
						Notifications.push("Auto Sword: " + displayName(enemy) + " nearby");
					}
				}
			} else {
				enemySeenTicks = 0;
			}
			wantNow = enemy != null && enemySeenTicks >= equipDelayTicks.get();
			if (wantNow) {
				lingerLeft = lingerTicks.get();
				if (!holdingWeapon()) {
					// At critically low hunger a weapon swap is pointless unless the enemy is on top of us.
					if (hungerMinimum.get() > 0 && hunger() <= hungerMinimum.get()
							&& distance(mc.player, enemy) > 2.0) {
						return;
					}
					if (dontInterruptEating.get() && isEatingOrDrinking()) {
						return;
					}
					if (dontInterruptMining.get() && isMining()) {
						return;
					}
					if (mc.player.tickCount - lastEquipTick < swapCooldownTicks.get()) {
						return;
					}
					lastEquipTick = mc.player.tickCount;
					if (!equippedByUs) {
						previousSlot = selectedHotbarIndex();
						equippedByUs = true;
					}
					if (equipBest(weaponPredicate())) {
						equips++;
					}
				}
				return;
			}
			// No enemy: count down the linger before handing the slot back.
			if (lingerLeft > 0) {
				lingerLeft -= Math.max(2, checkInterval.get());
				return;
			}
			if (keepOutOfCombat.get() && equippedByUs) {
				restoreSlot();
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled || !debugHud.get()) {
				return;
			}
			int w = 190;
			int h = 88;
			Ctx.fill(g, 4, 8, 4 + w, 8 + h, 0xB0081424);
			Ctx.outline(g, 4, 8, w, h, Theme.accent());
			Ctx.drawText(g, "Auto Sword [debug]", 8, 11, Theme.accent());
			String[] lines = {
					"Want: " + wantNow + "  Linger: " + Math.max(0, lingerLeft),
					"Enemy: " + (lastEnemy != null ? displayName(lastEnemy) : "-") + " @ " + Math.round(enemyDist * 10) / 10.0 + "m",
					"Held weapon: " + holdingWeapon() + "  Tier: " + tierScore(itemPath(mainHand())),
					"Equips: " + equips + "  Restores: " + restores,
					"Priority: " + weaponPriority.get() + "  Floor: " + minTierScore.get(),
					"Seen: " + enemySeenTicks + "t  Delay: " + equipDelayTicks.get(),
					"Swap CD: " + swapCooldownTicks.get() + "  Last: " + lastEquipTick
			};
			int ly = 22;
			for (String line : lines) {
				Ctx.drawText(g, line, 8, ly, 0xFFD6E6F2);
				ly += 10;
			}
		}
	}

	// =============================================================================
	// 5. Auto Axe
	// =============================================================================
	public static final class AutoAxe extends Module {
		private final Setting.DoubleSetting range = dbl("Range", 6.0, 1.0, 16.0, 0.5);
		private final Setting.ChoiceSetting mode = choice("Mode", "When Shielded", "When Shielded", "Always In Range", "Shield Or Totem");
		private final Setting.IntSetting checkInterval = int_("Check Interval", 5, 1, 40);
		private final Setting.IntSetting minTierScore = int_("Minimum Tier Score", 0, 0, 60);
		private final Setting.IntSetting minDurabilityPercent = int_("Min Durability Percent", 10, 0, 90);
		private final Setting.IntSetting lingerTicks = int_("Linger Ticks", 30, 0, 200);
		private final Setting.BoolSetting restoreAfter = bool("Restore After Shield Down", true);
		private final Setting.BoolSetting onlyWhenLooking = bool("Only When Enemy Looking", false);
		private final Setting.BoolSetting dontInterruptEating = bool("Don't Interrupt Eating", true);
		private final Setting.DoubleSetting minRange = dbl("Minimum Range", 0.0, 0.0, 10.0, 0.5);
		private final Setting.IntSetting swapCooldownTicks = int_("Swap Cooldown Ticks", 8, 0, 100);
		private final Setting.BoolSetting strikeShielded = bool("Strike Shielded Target", false);
		private final Setting.IntSetting strikeCooldownTicks = int_("Strike Cooldown Ticks", 14, 1, 100);
		private final Setting.BoolSetting notifyOnShield = bool("Notify On Shield", false);
		private final Setting.IntSetting hungerMinimum = int_("Hunger Minimum", 0, 0, 20);
		private final Setting.BoolSetting requireLos = bool("Require Line Of Sight", true);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private int previousSlot = -1;
		private boolean equippedByUs;
		private int lingerLeft;
		private int lastEquipTick = -1000;
		private int lastStrikeTick = -1000;
		private long equips;
		private long restores;
		private Entity trackedEnemy;
		private boolean enemyShielded;
		private boolean enemyTotem;
		private double enemyDist = -1.0;
		private long lastShieldNotifyAt;
		private long strikes;
		private boolean wantNow;

		public AutoAxe() {
			super("Auto Axe", "Equips the best axe when the target is shield-blocking (or totem-holding, or always in range), with linger hysteresis and slot restore once the shield drops.", Category.COMBAT);
		}

		@Override
		public void onDisable() {
			restoreSlot();
			trackedEnemy = null;
			lingerLeft = 0;
			wantNow = false;
		}

		private Predicate<ItemStack> axePredicate() {
			return s -> isAxe(s) && tierScore(itemPath(s)) >= minTierScore.get() && axeDurableEnough(s);
		}

		/** Don't bother equipping a nearly-broken axe. */
		private boolean axeDurableEnough(ItemStack stack) {
			try {
				if (stack.getMaxDamage() <= 0) {
					return true;
				}
				float remaining = 1.0f - (float) stack.getDamageValue() / stack.getMaxDamage();
				return remaining * 100.0f > minDurabilityPercent.get();
			} catch (Throwable t) {
				return true;
			}
		}

		private boolean holdingAxe() {
			try {
				return axePredicate().test(mainHand());
			} catch (Throwable t) {
				return false;
			}
		}

		private void restoreSlot() {
			if (restoreAfter.get() && equippedByUs && previousSlot >= 0) {
				try {
					selectHotbar(previousSlot);
					restores++;
				} catch (Throwable ignored) {
				}
			}
			previousSlot = -1;
			equippedByUs = false;
		}

		private boolean isEatingOrDrinking() {
			try {
				ItemStack held = mainHand();
				if (isFood(held)) {
					return true;
				}
				String path = itemPath(held);
				return path.contains("potion") && !path.contains("splash") && !path.contains("lingering");
			} catch (Throwable t) {
				return false;
			}
		}

		private boolean enemyHasTotem(Entity e) {
			try {
				return e instanceof Player player && isTotem(player.getOffhandItem());
			} catch (Throwable t) {
				return false;
			}
		}

		private boolean computeWant(Minecraft mc, Entity enemy) {
			if (enemy == null) {
				return false;
			}
			double dist = distance(mc.player, enemy);
			if (dist < minRange.get() || dist > range.get()) {
				return false;
			}
			if (onlyWhenLooking.get() && !entityLookingAtPlayer(enemy, 60)) {
				return false;
			}
			if (requireLos.get()) {
				try {
					if (!hasLineOfSight(enemy)) {
						return false;
					}
				} catch (Throwable ignored) {
				}
			}
			return switch (mode.get()) {
				case "Always In Range" -> true;
				case "Shield Or Totem" -> enemyShielded || enemyTotem;
				default -> enemyShielded;
			};
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc) || !every(Math.max(1, checkInterval.get()), 0)) {
				return;
			}
			Entity enemy = nearestTarget(range.get(), true, false, true);
			trackedEnemy = enemy;
			enemyDist = enemy != null ? distance(mc.player, enemy) : -1.0;
			enemyShielded = enemy != null && isBlockingWithShield(enemy);
			if (enemyShielded && notifyOnShield.get()) {
				long now = System.currentTimeMillis();
				if (now - lastShieldNotifyAt > 20000L) {
					lastShieldNotifyAt = now;
					Notifications.push("Auto Axe: " + displayName(enemy) + " is shield-blocking");
				}
			}
			enemyTotem = enemy != null && enemyHasTotem(enemy);
			wantNow = computeWant(mc, enemy);
			if (wantNow) {
				lingerLeft = lingerTicks.get();
				if (!holdingAxe()) {
					if (hungerMinimum.get() > 0 && hunger() <= hungerMinimum.get() && enemyDist > 2.0) {
						return;
					}
					if (dontInterruptEating.get() && isEatingOrDrinking()) {
						return;
					}
					if (mc.player.tickCount - lastEquipTick < swapCooldownTicks.get()) {
						return;
					}
					lastEquipTick = mc.player.tickCount;
					if (!equippedByUs) {
						previousSlot = selectedHotbarIndex();
						equippedByUs = true;
					}
					if (equipBest(axePredicate())) {
						equips++;
					}
				}
				// Optional: while holding the axe against a shielded enemy, land the disable hit directly.
				if (strikeShielded.get() && enemyShielded && holdingAxe() && enemy != null
						&& mc.player.tickCount - lastStrikeTick >= strikeCooldownTicks.get()
						&& attackStrength(0.5f) >= 0.8f) {
					lastStrikeTick = mc.player.tickCount;
					strikes++;
					attack(enemy);
				}
				return;
			}
			if (lingerLeft > 0) {
				lingerLeft -= Math.max(1, checkInterval.get());
				if (lingerLeft > 0) {
					return;
				}
			}
			if (restoreAfter.get() && equippedByUs) {
				restoreSlot();
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled || !debugHud.get()) {
				return;
			}
			int w = 190;
			int h = 88;
			Ctx.fill(g, 4, 8, 4 + w, 8 + h, 0xB0081424);
			Ctx.outline(g, 4, 8, w, h, Theme.accent());
			Ctx.drawText(g, "Auto Axe [debug]", 8, 11, Theme.accent());
			String[] lines = {
					"Want: " + wantNow + "  Linger: " + Math.max(0, lingerLeft),
					"Enemy: " + (trackedEnemy != null ? displayName(trackedEnemy) : "-"),
					"Shielded: " + enemyShielded + "  Totem: " + enemyTotem + "  @ " + enemyDist,
					"Holding axe: " + holdingAxe() + "  Ours: " + equippedByUs,
					"Equips: " + equips + "  Restores: " + restores,
					"Mode: " + mode.get() + "  Strike: " + strikeShielded.get(),
					"Strikes: " + strikes + "  LOS req: " + requireLos.get()
			};
			int ly = 22;
			for (String line : lines) {
				Ctx.drawText(g, line, 8, ly, 0xFFD6E6F2);
				ly += 10;
			}
		}
	}

	// =============================================================================
	// 6. Auto Shield
	// =============================================================================
	public static final class AutoShield extends Module {
		private final Setting.DoubleSetting range = dbl("Range", 7.0, 1.0, 16.0, 0.5);
		private final Setting.IntSetting lookAngle = int_("Look Angle", 30, 5, 120);
		private final Setting.BoolSetting overrideTotem = bool("Override Totem Offhand", false);
		private final Setting.BoolSetting onlyVsAttackers = bool("Only Vs Sword/Axe Users", true);
		private final Setting.BoolSetting vsArrows = bool("Also Block Incoming Arrows", false);
		private final Setting.DoubleSetting arrowRange = dbl("Arrow Range", 10.0, 4.0, 24.0, 0.5);
		private final Setting.DoubleSetting arrowMissRadius = dbl("Arrow Miss Radius", 1.5, 0.5, 4.0, 0.1);
		private final Setting.IntSetting maxHoldTicks = int_("Max Hold Ticks", 0, 0, 400);
		private final Setting.IntSetting releaseLingerTicks = int_("Release Linger Ticks", 6, 0, 40);
		private final Setting.BoolSetting restoreOffhand = bool("Restore Previous Offhand", true);
		private final Setting.BoolSetting enemyAttackReady = bool("Enemy Attack Ready Only", false);
		private final Setting.IntSetting readyPercent = int_("Ready Percent", 80, 10, 100);
		private final Setting.IntSetting equipCooldownTicks = int_("Equip Cooldown Ticks", 4, 0, 40);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private boolean holding;
		private int holdTicks;
		private int lingerLeft;
		private int raiseBlockedUntil;
		private int lastEquipTick = -1000;
		private String threatKind = "NONE";
		private String threatName = "-";
		private String prevOffhandPath = "";
		private boolean swappedShieldByUs;
		private long raises;

		public AutoShield() {
			super("Auto Shield", "Raises a shield in the offhand when an enemy is looking at you and ready to strike, optionally predicting incoming arrow trajectories; releases cleanly and restores your previous offhand item.", Category.COMBAT);
		}

		@Override
		public void onDisable() {
			releaseShield(mc(), true);
		}

		private void releaseKey(Minecraft mc) {
			if (mc != null && mc.options != null) {
				setKeyDown(mc.options.keyUse, false);
			}
		}

		/** Drops the block and, optionally, puts back whatever was in the offhand before we borrowed it. */
		private void releaseShield(Minecraft mc, boolean restore) {
			releaseKey(mc);
			holding = false;
			holdTicks = 0;
			lingerLeft = 0;
			threatKind = "NONE";
			threatName = "-";
			if (!restore || !restoreOffhand.get() || !swappedShieldByUs || mc == null || mc.player == null) {
				swappedShieldByUs = false;
				prevOffhandPath = "";
				return;
			}
			try {
				if (isShield(offHand())) {
					if (prevOffhandPath != null && !prevOffhandPath.isEmpty()) {
						for (int i = 9; i <= 44; i++) {
							ItemStack stack = menuStack(i);
							if (!stack.isEmpty() && itemPath(stack).equals(prevOffhandPath)) {
								swapMenuSlots(45, i);
								break;
							}
						}
					} else {
						// Offhand was empty before: park the shield in the first empty slot.
						for (int i = 9; i <= 44; i++) {
							if (menuStack(i).isEmpty()) {
								swapMenuSlots(45, i);
								break;
							}
						}
					}
				}
			} catch (Throwable ignored) {
			}
			swappedShieldByUs = false;
			prevOffhandPath = "";
		}

		private boolean enemySwingReady(Player enemy) {
			if (!enemyAttackReady.get()) {
				return true;
			}
			try {
				return enemy.getAttackStrengthScale(0.5f) * 100.0f >= readyPercent.get();
			} catch (Throwable t) {
				return true;
			}
		}

		private boolean meleeThreatens(Minecraft mc, Player enemy) {
			try {
				if (!entityLookingAtPlayer(enemy, lookAngle.get())) {
					return false;
				}
				if (!hasLineOfSight(enemy)) {
					return false;
				}
				if (onlyVsAttackers.get()) {
					ItemStack held = enemy.getMainHandItem();
					if (!(isSword(held) || isAxe(held) || isMace(held))) {
						return false;
					}
				}
				return enemySwingReady(enemy);
			} catch (Throwable t) {
				return false;
			}
		}

		/** True when a projectile's straight-line path passes within the miss radius of us. */
		private boolean arrowThreatens(Minecraft mc, Entity arrow) {
			try {
				Vec3 vel = arrow.getDeltaMovement();
				double vv = vel.lengthSqr();
				if (vv < 1.0E-6) {
					return false;
				}
				Vec3 from = arrow.position();
				if (from.distanceTo(mc.player.position()) > arrowRange.get()) {
					return false;
				}
				Vec3 target = mc.player.position().add(0, 0.9, 0);
				double t = target.subtract(from).dot(vel) / vv;
				if (t < 0) {
					return false; // already past us
				}
				Vec3 closest = from.add(vel.scale(t));
				return closest.distanceTo(target) <= arrowMissRadius.get();
			} catch (Throwable t) {
				return false;
			}
		}

		private void scanThreats(Minecraft mc) {
			threatKind = "NONE";
			threatName = "-";
			for (Player enemy : playersInRange(range.get())) {
				if (PlayerData.isFriend(displayName(enemy))) {
					continue;
				}
				if (meleeThreatens(mc, enemy)) {
					threatKind = "MELEE";
					threatName = displayName(enemy);
					return;
				}
			}
			if (vsArrows.get()) {
				for (Entity e : entities()) {
					String cn = e.getClass().getSimpleName();
					if (!cn.contains("Arrow") && !cn.contains("Trident")) {
						continue;
					}
					if (arrowThreatens(mc, e)) {
						threatKind = "ARROW";
						threatName = cn;
						return;
					}
				}
			}
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				releaseShield(mc, false);
				return;
			}
			int tick = mc.player.tickCount;
			scanThreats(mc);
			boolean threat = !"NONE".equals(threatKind);

			if (threat) {
				lingerLeft = releaseLingerTicks.get();
				if (isTotem(offHand()) && !overrideTotem.get()) {
					// Totem stays; never wrestle the offhand away from it.
					releaseShield(mc, false);
					return;
				}
				if (tick < raiseBlockedUntil) {
					return; // resting after a forced max-hold release
				}
				if (!isShield(offHand())) {
					if (tick - lastEquipTick >= equipCooldownTicks.get()) {
						lastEquipTick = tick;
						if (!swappedShieldByUs) {
							prevOffhandPath = offHand().isEmpty() ? "" : itemPath(offHand());
						}
						if (ensureInOffHand(CombatModules::isShield)) {
							swappedShieldByUs = true;
						}
					}
				}
				if (isShield(offHand())) {
					if (!holding) {
						raises++;
					}
					setKeyDown(mc.options.keyUse, true);
					holding = true;
					holdTicks++;
					if (maxHoldTicks.get() > 0 && holdTicks >= maxHoldTicks.get()) {
						// Long blocks telegraph you and drain nothing but nerve: rest briefly.
						releaseShield(mc, false);
						raiseBlockedUntil = tick + 12;
					}
				}
				return;
			}

			// No threat: linger a few ticks so brief look-aways do not flap the shield.
			holdTicks = 0;
			if (holding) {
				if (lingerLeft > 0) {
					lingerLeft--;
					return;
				}
				releaseShield(mc, true);
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled || !debugHud.get()) {
				return;
			}
			int w = 200;
			int h = 98;
			Ctx.fill(g, 4, 8, 4 + w, 8 + h, 0xB0081424);
			Ctx.outline(g, 4, 8, w, h, Theme.accent());
			Ctx.drawText(g, "Auto Shield [debug]", 8, 11, Theme.accent());
			String[] lines = {
					"Threat: " + threatKind + " (" + threatName + ")",
					"Holding: " + holding + "  Hold ticks: " + holdTicks,
					"Raises: " + raises,
					"Prev offhand: " + (prevOffhandPath.isEmpty() ? "<empty/none>" : prevOffhandPath),
					"Arrows: " + vsArrows.get() + "  Ready gate: " + enemyAttackReady.get(),
					"Max hold: " + maxHoldTicks.get() + "  Linger: " + releaseLingerTicks.get()
			};
			int ly = 22;
			for (String line : lines) {
				Ctx.drawText(g, line, 8, ly, 0xFFD6E6F2);
				ly += 10;
			}
		}
	}

	// =============================================================================
	// 7. Auto Armor
	// =============================================================================
	public static final class AutoArmor extends Module {
		private final Setting.IntSetting healthPercent = int_("Health Percent", 60, 1, 100);
		private final Setting.BoolSetting always = bool("Equip Regardless Of Health", false);
		private final Setting.IntSetting interval = int_("Check Interval", 6, 2, 60);
		private final Setting.ChoiceSetting priority = choice("Slot Priority", "Weakest First", "Weakest First", "Missing First", "Rotate Slots");
		private final Setting.BoolSetting equipNearEnemies = bool("Equip Near Enemies", true);
		private final Setting.DoubleSetting enemyRange = dbl("Enemy Range", 12.0, 4.0, 32.0, 0.5);
		private final Setting.IntSetting skipBelowDurability = int_("Skip Below Durability %", 5, 0, 90);
		private final Setting.BoolSetting swapElytra = bool("Swap Elytra For Chestplate", false);
		private final Setting.IntSetting swapCooldownTicks = int_("Swap Cooldown Ticks", 2, 0, 40);
		private final Setting.BoolSetting notifyKitComplete = bool("Notify When Kit Complete", false);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private static final int[] ARMOUR_MENU_SLOTS = {5, 6, 7, 8}; // head, chest, legs, boots
		private static final String[] SUFFIXES = {"_helmet", "_chestplate", "_leggings", "_boots"};

		private int nextSlot;
		private int lastSwapTick = -1000;
		private long swaps;
		private String lastAction = "-";
		private boolean kitCompleteNotified;
		private long lastKitNotifyAt;
		private final int[] slotTier = new int[4];
		private final int[] slotBestTier = new int[4];

		public AutoArmor() {
			super("Auto Armor", "Combat-speed armour fitting: plans the single most valuable upgrade (weakest/missing slot) and equips better armour pieces from the inventory, prioritised at low health or near enemies.", Category.COMBAT);
		}

		@Override
		public void onDisable() {
			lastAction = "-";
		}

		private float durabilityFrac(ItemStack stack) {
			if (stack.isEmpty() || stack.getMaxDamage() <= 0) {
				return 1.0f;
			}
			return 1.0f - (float) stack.getDamageValue() / stack.getMaxDamage();
		}

		private boolean candidateOk(ItemStack stack, int armourIndex, ItemStack current) {
			if (durabilityFrac(stack) * 100.0f < skipBelowDurability.get()) {
				return false;
			}
			// Never quietly replace an elytra chestplate unless asked to.
			if (armourIndex == 1 && !swapElytra.get() && !current.isEmpty() && itemPath(current).equals("elytra")) {
				return false;
			}
			return true;
		}

		/**
		 * Finds the best inventory slot for one armour piece.
		 * Returns {inventorySlot, tier} or {-1, -1}. Equal-tier fresher pieces
		 * (durability better by >5%) count as upgrades over a worn current piece.
		 */
		private int[] bestCandidate(int armourIndex, ItemStack current) {
			String suffix = SUFFIXES[armourIndex];
			int currentScore = current.isEmpty() ? -1 : tierScore(itemPath(current));
			float currentDur = durabilityFrac(current);
			int best = -1;
			int bestTier = currentScore;
			for (int i = 9; i <= 44; i++) {
				ItemStack stack = menuStack(i);
				if (stack.isEmpty() || !itemPath(stack).endsWith(suffix)) {
					continue;
				}
				if (!candidateOk(stack, armourIndex, current)) {
					continue;
				}
				int score = tierScore(itemPath(stack));
				float dur = durabilityFrac(stack);
				boolean betterTier = score > bestTier;
				boolean sameTierFresher = score == currentScore && !current.isEmpty() && dur > currentDur + 0.05f;
				if (betterTier || sameTierFresher) {
					bestTier = Math.max(bestTier, score);
					best = i;
				}
			}
			return new int[]{best, bestTier};
		}

		private void refreshHudCache() {
			for (int idx = 0; idx < 4; idx++) {
				ItemStack current = menuStack(ARMOUR_MENU_SLOTS[idx]);
				slotTier[idx] = current.isEmpty() ? -1 : tierScore(itemPath(current));
				slotBestTier[idx] = bestCandidate(idx, current)[1];
			}
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc) || !every(Math.max(2, interval.get()), 0)) {
				return;
			}
			try {
				if (menu() != playerMenu()) {
					return; // container open: clicks would desync (Ctx also guards)
				}
			} catch (Throwable ignored) {
			}
			float pct = mc.player.getHealth() / Math.max(1.0f, mc.player.getMaxHealth()) * 100.0f;
			boolean enemyNear = equipNearEnemies.get() && nearestTarget(enemyRange.get(), true, false, true) != null;
			if (!always.get() && pct > healthPercent.get() && !enemyNear) {
				return;
			}
			refreshHudCache();

			int chosen = -1;
			int chosenInv = -1;
			int chosenTier = -1;
			switch (priority.get()) {
				case "Rotate Slots" -> {
					int idx = nextSlot % 4;
					nextSlot++;
					ItemStack current = menuStack(ARMOUR_MENU_SLOTS[idx]);
					int[] cand = bestCandidate(idx, current);
					if (cand[0] >= 0) {
						chosen = idx;
						chosenInv = cand[0];
						chosenTier = cand[1];
					}
				}
				case "Missing First" -> {
					int bestGain = Integer.MIN_VALUE;
					for (int idx = 0; idx < 4; idx++) {
						ItemStack current = menuStack(ARMOUR_MENU_SLOTS[idx]);
						int[] cand = bestCandidate(idx, current);
						if (cand[0] < 0) {
							continue;
						}
						int gain = cand[1] - (current.isEmpty() ? -100 : slotTier[idx]);
						if (gain > bestGain) {
							bestGain = gain;
							chosen = idx;
							chosenInv = cand[0];
							chosenTier = cand[1];
						}
					}
				}
				default -> { // Weakest First: lowest current tier that has an upgrade
					int weakest = Integer.MAX_VALUE;
					for (int idx = 0; idx < 4; idx++) {
						ItemStack current = menuStack(ARMOUR_MENU_SLOTS[idx]);
						int[] cand = bestCandidate(idx, current);
						if (cand[0] < 0) {
							continue;
						}
						int curTier = current.isEmpty() ? -1 : slotTier[idx];
						if (curTier < weakest) {
							weakest = curTier;
							chosen = idx;
							chosenInv = cand[0];
							chosenTier = cand[1];
						}
					}
				}
			}
			if (chosen < 0) {
				lastAction = "kit complete";
				if (notifyKitComplete.get() && !kitCompleteNotified) {
					long now = System.currentTimeMillis();
					if (now - lastKitNotifyAt > 15000L) {
						lastKitNotifyAt = now;
						Notifications.push("Auto Armor: kit complete");
					}
					kitCompleteNotified = true;
				}
				return;
			}
			kitCompleteNotified = false;
			if (mc.player.tickCount - lastSwapTick < swapCooldownTicks.get()) {
				return; // pace the clicks: one swap per cooldown keeps the server happy
			}
			lastSwapTick = mc.player.tickCount;
			String piece = SUFFIXES[chosen].substring(1);
			swapMenuSlots(ARMOUR_MENU_SLOTS[chosen], chosenInv);
			swaps++;
			lastAction = piece + " -> tier " + chosenTier;
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled || !debugHud.get()) {
				return;
			}
			int w = 200;
			int h = 98;
			Ctx.fill(g, 4, 8, 4 + w, 8 + h, 0xB0081424);
			Ctx.outline(g, 4, 8, w, h, Theme.accent());
			Ctx.drawText(g, "Auto Armor [debug]", 8, 11, Theme.accent());
			String[] names = {"Head", "Chest", "Legs", "Boots"};
			String[] lines = new String[6];
			for (int i = 0; i < 4; i++) {
				lines[i] = names[i] + ": tier " + slotTier[i] + " (best " + slotBestTier[i] + ")";
			}
			lines[4] = "Last: " + lastAction + "  Swaps: " + swaps;
			lines[5] = "Priority: " + priority.get() + "  CD: " + swapCooldownTicks.get();
			int ly = 22;
			for (String line : lines) {
				Ctx.drawText(g, line, 8, ly, 0xFFD6E6F2);
				ly += 10;
			}
		}
	}

	// =============================================================================
	// 8. Auto Potion
	// =============================================================================
	public static final class AutoPotion extends Module {
		private final Setting.IntSetting healthPercent = int_("Health Percent", 45, 1, 100);
		private final Setting.ChoiceSetting buff = choice("Buff", "None", "None", "Strength", "Speed", "Resistance", "Regeneration", "Fire Resistance");
		private final Setting.BoolSetting splash = bool("Throw Splash Potions", true);
		private final Setting.IntSetting drinkTicks = int_("Drink Duration", 32, 8, 80);
		private final Setting.IntSetting buffMinDuration = int_("Buff Min Duration", 200, 0, 1200);
		private final Setting.IntSetting splashReserve = int_("Splash Reserve", 0, 0, 16);
		private final Setting.BoolSetting emergencySlowFall = bool("Emergency Slow Falling", false);
		private final Setting.DoubleSetting slowFallThreshold = dbl("Slow Fall Threshold", 8.0, 2.0, 30.0, 0.5);
		private final Setting.BoolSetting restoreSlot = bool("Restore Slot After Use", true);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private int drinking;
		private Float savedPitch;
		private int prevSlot = -1;
		private boolean swappedByUs;
		private double ownFall;
		private double prevY = Double.NaN;
		private long drinks;
		private long throwsCount;
		private String lastAction = "-";

		public AutoPotion() {
			super("Auto Potion", "Drinks healing potions at low health, tops up Strength/Speed/Resistance/Regeneration/Fire-Resistance buffs before they expire, throws splash heals overhead, and can chug slow-falling mid-drop.", Category.COMBAT);
		}

		@Override
		public void onDisable() {
			drinking = 0;
			release(mc());
			restorePrevSlot();
		}

		private void release(Minecraft mc) {
			if (mc != null && mc.options != null) {
				setKeyDown(mc.options.keyUse, false);
			}
		}

		private void restorePrevSlot() {
			if (restoreSlot.get() && swappedByUs && prevSlot >= 0) {
				try {
					selectHotbar(prevSlot);
				} catch (Throwable ignored) {
				}
			}
			swappedByUs = false;
			prevSlot = -1;
		}

		private boolean hasEffect(String namePart) {
			for (var effect : activeEffects()) {
				if (effectName(effect).contains(namePart)) {
					return effect.getDuration() > buffMinDuration.get();
				}
			}
			return false;
		}

		private int effectRemaining(String namePart) {
			for (var effect : activeEffects()) {
				if (effectName(effect).contains(namePart)) {
					return effect.getDuration();
				}
			}
			return 0;
		}

		private int countMatching(String namePart, boolean splashWanted) {
			int count = 0;
			for (int i = 5; i <= 45; i++) {
				ItemStack stack = menuStack(i);
				if (stack.isEmpty()) {
					continue;
				}
				String path = itemPath(stack);
				if (!path.contains("potion")) {
					continue;
				}
				boolean isSplash = path.contains("splash");
				if (isSplash != splashWanted) {
					continue;
				}
				if (stack.getHoverName().getString().toLowerCase().contains(namePart.toLowerCase())) {
					count += Math.max(1, stack.getCount());
				}
			}
			return count;
		}

		private boolean equipNamedPotion(String namePart, boolean splashWanted) {
			try {
				Predicate<ItemStack> predicate = stack -> {
					String path = itemPath(stack);
					return path.contains("potion")
							&& path.contains("splash") == splashWanted
							&& stack.getHoverName().getString().toLowerCase().contains(namePart.toLowerCase());
				};
				if (predicate.test(mainHand())) {
					return true;
				}
				if (!swappedByUs) {
					prevSlot = selectedHotbarIndex();
				}
				boolean ok = equipBest(predicate);
				if (ok) {
					swappedByUs = true;
				}
				return ok;
			} catch (Throwable t) {
				return false;
			}
		}

		private boolean tryUseNamed(Minecraft mc, String namePart, boolean throwIt) {
			if (equipNamedPotion(namePart, throwIt)) {
				if (throwIt) {
					// Pitch up BEFORE the throw registers and keep it there until
					// the throw has gone off (restored when the countdown ends).
					savedPitch = mc.player.getXRot();
					mc.player.setXRot(-75.0f);
					drinking = 2;
					throwsCount++;
					lastAction = "splash " + namePart;
				} else {
					setKeyDown(mc.options.keyUse, true);
					drinking = drinkTicks.get();
					drinks++;
					lastAction = "drink " + namePart;
				}
				return true;
			}
			return false;
		}

		private void updateFallSensor(Minecraft mc) {
			double dy = Double.isNaN(prevY) ? 0.0 : Math.max(0.0, prevY - mc.player.getY());
			if (onGroundField(mc.player)) {
				ownFall = 0;
			} else {
				ownFall += dy;
			}
			prevY = mc.player.getY();
		}

		private boolean isEatingGapple() {
			try {
				return isFood(mainHand()) && itemPath(mainHand()).contains("apple");
			} catch (Throwable t) {
				return false;
			}
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			updateFallSensor(mc);
			if (drinking > 0) {
				drinking--;
				if (drinking == 0) {
					release(mc);
					if (savedPitch != null) {
						try {
							mc.player.setXRot(savedPitch);
						} catch (Throwable ignored) {
						}
						savedPitch = null;
					}
					restorePrevSlot();
				}
				return;
			}
			float pct = mc.player.getHealth() / Math.max(1.0f, mc.player.getMaxHealth()) * 100.0f;
			if (pct <= healthPercent.get()) {
				boolean canSplash = splash.get() && countMatching("healing", true) > splashReserve.get();
				if (canSplash && tryUseNamed(mc, "healing", true)) {
					return;
				}
				// Do not wrestle the use key away from an apple already being eaten.
				if (!isEatingGapple() && tryUseNamed(mc, "healing", false)) {
					return;
				}
			}
			if (emergencySlowFall.get() && ownFall >= slowFallThreshold.get()
					&& !hasEffect("slow falling") && !onGroundField(mc.player)) {
				if (tryUseNamed(mc, "slow falling", false) || tryUseNamed(mc, "slow falling", true)) {
					lastAction = "slow fall (fall " + Math.round(ownFall) + "m)";
					return;
				}
			}
			String wanted = buff.get();
			if (!wanted.equals("None") && !hasEffect(wanted.toLowerCase())) {
				if (tryUseNamed(mc, wanted.toLowerCase(), false)) {
					return;
				}
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled || !debugHud.get()) {
				return;
			}
			Minecraft mc = mc();
			float pct = mc != null && mc.player != null
					? mc.player.getHealth() / Math.max(1.0f, mc.player.getMaxHealth()) * 100.0f : 0.0f;
			String wanted = buff.get();
			int w = 200;
			int h = 98;
			Ctx.fill(g, 4, 8, 4 + w, 8 + h, 0xB0081424);
			Ctx.outline(g, 4, 8, w, h, Theme.accent());
			Ctx.drawText(g, "Auto Potion [debug]", 8, 11, Theme.accent());
			String[] lines = {
					"Health: " + Math.round(pct) + "%  Busy: " + drinking,
					"Last: " + lastAction,
					"Heal drink: " + countMatching("healing", false) + "  splash: " + countMatching("healing", true),
					"Buff: " + wanted + (wanted.equals("None") ? "" : " (" + effectRemaining(wanted.toLowerCase()) + "t)"),
					"Drinks: " + drinks + "  Throws: " + throwsCount,
					"Fall: " + Math.round(ownFall * 10) / 10.0 + "m"
			};
			int ly = 22;
			for (String line : lines) {
				Ctx.drawText(g, line, 8, ly, 0xFFD6E6F2);
				ly += 10;
			}
		}
	}

	// =============================================================================
	// 9. Auto Pearl
	// =============================================================================
	public static final class AutoPearl extends Module {
		private final Setting.ChoiceSetting trigger = choice("Trigger", "Low Health", "Low Health", "Enemy Close", "Either");
		private final Setting.IntSetting healthPercent = int_("Health Percent", 35, 1, 100);
		private final Setting.DoubleSetting enemyRange = dbl("Enemy Range", 5.0, 1.0, 16.0, 0.5);
		private final Setting.BoolSetting throwAtEnemy = bool("Throw At Enemy", false);
		private final Setting.IntSetting cooldown = int_("Cooldown Ticks", 40, 5, 200);
		private final Setting.ChoiceSetting escapeDirection = choice("Escape Direction", "Away From Enemy", "Away From Enemy", "Upward", "Forward");
		private final Setting.BoolSetting verifyLanding = bool("Verify Landing", true);
		private final Setting.DoubleSetting leadFactor = dbl("Lead Factor", 1.0, 0.0, 3.0, 0.1);
		private final Setting.BoolSetting restoreSlot = bool("Restore Slot After Throw", true);
		private final Setting.BoolSetting notifyMissing = bool("Notify When Missing", true);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private int timer;
		private int prevSlot = -1;
		private boolean swappedByUs;
		private long throwsCount;
		private long blockedRetries;
		private long lastNotifyAt;
		private String lastReason = "-";
		private String landingInfo = "-";
		private boolean restorePending;

		public AutoPearl() {
			super("Auto Pearl", "Throws an ender pearl to escape at low health or reposition onto a nearby enemy; simulates the arc first so you don't pearl straight into a wall.", Category.COMBAT);
		}

		@Override
		public void onDisable() {
			restorePrevSlot();
			timer = 0;
			restorePending = false;
		}

		private void restorePrevSlot() {
			if (restoreSlot.get() && swappedByUs && prevSlot >= 0) {
				try {
					selectHotbar(prevSlot);
				} catch (Throwable ignored) {
				}
			}
			swappedByUs = false;
			prevSlot = -1;
		}

		private boolean equipPearl() {
			try {
				if (itemPath(mainHand()).equals("ender_pearl")) {
					return true;
				}
				if (!swappedByUs) {
					prevSlot = selectedHotbarIndex();
				}
				boolean ok = equipPreferred("ender_pearl");
				if (ok) {
					swappedByUs = true;
				}
				return ok;
			} catch (Throwable t) {
				return false;
			}
		}

		private int pearlCount() {
			try {
				int count = 0;
				for (int i = 5; i <= 45; i++) {
					ItemStack stack = menuStack(i);
					if (!stack.isEmpty() && itemPath(stack).equals("ender_pearl")) {
						count += stack.getCount();
					}
				}
				return count;
			} catch (Throwable t) {
				return 0;
			}
		}

		/** Simulates a pearl arc (gravity 0.03, drag 0.99, speed 1.5); returns the landing point, or null if it flies past the horizon. */
		private Vec3 simulateLanding(Vec3 origin, Vec3 velocity) {
			Vec3 pos = origin;
			Vec3 vel = velocity;
			for (int t = 0; t < 80; t++) {
				vel = new Vec3(vel.x * 0.99, (vel.y - 0.03) * 0.99, vel.z * 0.99);
				pos = pos.add(vel);
				if (isSolidBlock(BlockPos.containing(pos.x, pos.y, pos.z))) {
					return pos;
				}
			}
			return null;
		}

		private Vec3 fleeAim(Minecraft mc, Entity enemy) {
			Vec3 away = mc.player.position().subtract(enemy.position());
			if (away.lengthSqr() < 1.0E-4) {
				Vec3 look = lookVector(mc.player);
				away = new Vec3(-look.x, 0, -look.z);
				if (away.lengthSqr() < 1.0E-4) {
					away = new Vec3(0, 0, -1);
				}
			}
			return mc.player.getEyePosition().add(away.normalize().scale(10)).add(new Vec3(0, 4, 0));
		}

		private void aimForThrow(Minecraft mc, Entity enemy) {
			if (throwAtEnemy.get() && enemy != null) {
				Vec3 aim = enemy.position().add(enemy.getDeltaMovement().scale(12.0 * leadFactor.get()));
				rotateToward(aim, 1.0, true);
				mc.player.setXRot(mc.player.getXRot() - 18.0f);
				lastReason = "at enemy";
				return;
			}
			switch (escapeDirection.get()) {
				case "Upward" -> {
					mc.player.setXRot(-80.0f);
					lastReason = "upward";
				}
				case "Forward" -> {
					mc.player.setXRot(-35.0f);
					lastReason = "forward";
				}
				default -> {
					if (enemy != null) {
						rotateToward(fleeAim(mc, enemy), 1.0, true);
						mc.player.setXRot(mc.player.getXRot() - 12.0f);
						lastReason = "flee";
					} else {
						mc.player.setXRot(-35.0f);
						lastReason = "forward (no enemy)";
					}
				}
			}
		}

		/** After aiming, check the pearl would not immediately bury into a wall; nudge pitch up once if so. */
		private boolean adjustForWall(Minecraft mc) {
			if (!verifyLanding.get()) {
				landingInfo = "skipped";
				return true;
			}
			try {
				Vec3 origin = mc.player.getEyePosition();
				Vec3 vel = lookVector(mc.player).scale(1.5);
				Vec3 landing = simulateLanding(origin, vel);
				if (landing == null) {
					landingInfo = "long arc";
					return true;
				}
				double travelled = origin.distanceTo(landing);
				landingInfo = "lands " + Math.round(travelled * 10) / 10.0 + "m";
				if (travelled < 3.0) {
					blockedRetries++;
					mc.player.setXRot(Math.max(-88.0f, mc.player.getXRot() - 25.0f));
					landingInfo += " -> pitched up";
				}
				return true;
			} catch (Throwable t) {
				landingInfo = "sim failed";
				return true;
			}
		}

		private void notifyMissing() {
			if (!notifyMissing.get()) {
				return;
			}
			long now = System.currentTimeMillis();
			if (now - lastNotifyAt < 15000L) {
				return;
			}
			lastNotifyAt = now;
			Notifications.push("Auto Pearl: no ender pearls in inventory");
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			if (restorePending) {
				// Slot restore lands the tick after the throw so the pearl was
				// genuinely in hand when the use item fired.
				restorePrevSlot();
				restorePending = false;
			}
			if (timer > 0) {
				timer--;
				return;
			}
			float pct = mc.player.getHealth() / Math.max(1.0f, mc.player.getMaxHealth()) * 100.0f;
			Entity enemy = nearestTarget(enemyRange.get(), true, false, true);
			boolean lowHealth = pct <= healthPercent.get();
			boolean flee = enemy != null;
			boolean want = switch (trigger.get()) {
				case "Low Health" -> lowHealth;
				case "Enemy Close" -> flee;
				default -> lowHealth || flee;
			};
			if (!want) {
				return;
			}
			if (pearlCount() <= 0) {
				notifyMissing();
				return;
			}
			if (!equipPearl()) {
				return;
			}
			aimForThrow(mc, enemy);
			adjustForWall(mc);
			if (useMainHand()) {
				throwsCount++;
				timer = cooldown.get();
				restorePending = restoreSlot.get();
				PlayerData.logEvent("[AutoPearl] threw (" + lastReason + ", " + landingInfo + ")");
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled || !debugHud.get()) {
				return;
			}
			int w = 200;
			int h = 98;
			Ctx.fill(g, 4, 8, 4 + w, 8 + h, 0xB0081424);
			Ctx.outline(g, 4, 8, w, h, Theme.accent());
			Ctx.drawText(g, "Auto Pearl [debug]", 8, 11, Theme.accent());
			String[] lines = {
					"Cooldown: " + timer + "  Pearls: " + pearlCount(),
					"Last throw: " + lastReason,
					"Landing: " + landingInfo,
					"Throws: " + throwsCount + "  Wall retries: " + blockedRetries,
					"Trigger: " + trigger.get() + "  Escape: " + escapeDirection.get()
			};
			int ly = 22;
			for (String line : lines) {
				Ctx.drawText(g, line, 8, ly, 0xFFD6E6F2);
				ly += 10;
			}
		}
	}

	// =============================================================================
	// 10. Auto Web
	// =============================================================================
	public static final class AutoWeb extends Module {
		private final Setting.DoubleSetting range = dbl("Range", 5.0, 1.0, 10.0, 0.5);
		private final Setting.IntSetting delay = int_("Delay Ticks", 4, 0, 40);
		private final Setting.BoolSetting restoreSlot = bool("Restore Previous Slot", true);
		private final Setting.BoolSetting predictMovement = bool("Predict Movement", true);
		private final Setting.DoubleSetting predictionFactor = dbl("Prediction Factor", 1.0, 0.0, 3.0, 0.1);
		private final Setting.BoolSetting includeSides = bool("Also Web Sides", false);
		private final Setting.BoolSetting requireLos = bool("Require Line Of Sight", true);
		private final Setting.BoolSetting rotate = bool("Rotate To Cell", true);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private int timer;
		private int previousSlot = -1;
		private boolean swappedByUs;
		private long websPlaced;
		private String lastCell = "-";
		private Entity lastTarget;

		public AutoWeb() {
			super("Auto Web", "Places a cobweb at a nearby target's (predicted) feet to slow them down, with reach/line-of-sight checks and optional side webs; restores your previous hotbar slot afterwards.", Category.COMBAT);
		}

		@Override
		public void onDisable() {
			restorePrevSlot();
			timer = 0;
		}

		private void restorePrevSlot() {
			if (restoreSlot.get() && swappedByUs && previousSlot >= 0) {
				try {
					selectHotbar(previousSlot);
				} catch (Throwable ignored) {
				}
			}
			swappedByUs = false;
			previousSlot = -1;
		}

		private boolean equipWebs() {
			try {
				if (itemPath(mainHand()).equals("cobweb")) {
					return true;
				}
				if (!swappedByUs) {
					previousSlot = selectedHotbarIndex();
				}
				boolean ok = equipPreferred("cobweb");
				if (ok) {
					swappedByUs = true;
				}
				return ok;
			} catch (Throwable t) {
				return false;
			}
		}

		private Vec3 predictedFeet(Entity target) {
			Vec3 pos = target.position();
			if (predictMovement.get()) {
				try {
					double ticks = Math.min(10.0, Math.max(1.0, distance(player(), target))) * 0.4 * predictionFactor.get();
					pos = pos.add(target.getDeltaMovement().scale(ticks));
				} catch (Throwable ignored) {
				}
			}
			return pos;
		}

		private boolean cellUsable(Minecraft mc, BlockPos cell, boolean allowOccupiedByWeb) {
			try {
				if (cell == null) {
					return false;
				}
				String path = blockPathAt(cell);
				boolean isWeb = path.contains("cobweb");
				if (!isAir(cell) && !(allowOccupiedByWeb && isWeb)) {
					return false;
				}
				if (isWeb) {
					return false; // already webbed: don't waste another
				}
				Vec3 centre = Vec3.atCenterOf(cell);
				if (centre.distanceTo(mc.player.getEyePosition()) > 5.2) {
					return false;
				}
				if (requireLos.get() && !hasClearPath(mc.player.getEyePosition(), centre)) {
					return false;
				}
				return true;
			} catch (Throwable t) {
				return false;
			}
		}

		private List<BlockPos> candidateCells(Entity target) {
			List<BlockPos> cells = new ArrayList<>();
			Vec3 pred = predictedFeet(target);
			BlockPos predFeet = BlockPos.containing(pred.x, target.getY() + 0.1, pred.z);
			BlockPos feet = BlockPos.containing(target.getX(), target.getY() + 0.1, target.getZ());
			cells.add(predFeet);
			if (!predFeet.equals(feet)) {
				cells.add(feet);
			}
			if (includeSides.get()) {
				int[][] sides = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
				for (int[] side : sides) {
					cells.add(feet.offset(side[0], 0, side[1]));
				}
			}
			cells.add(feet.above());
			return cells;
		}

		private boolean tryPlaceAt(Minecraft mc, BlockPos cell) {
			BlockHitResult face = findPlacementFace(cell);
			boolean placed = false;
			if (face != null) {
				if (rotate.get()) {
					rotateToward(Vec3.atCenterOf(cell), 0.9, true);
				}
				placed = useOnBlock(face.getBlockPos(), face.getDirection());
			} else if (isSolidBlock(cell.below())) {
				placed = useOnBlock(cell.below(), net.minecraft.core.Direction.UP);
			}
			if (placed) {
				websPlaced++;
				lastCell = cell.toShortString();
			}
			return placed;
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			if (timer > 0) {
				timer--;
				if (timer == 0 && restoreSlot.get()) {
					restorePrevSlot();
				}
				return;
			}
			Entity target = nearestTarget(range.get(), true, true, true);
			lastTarget = target;
			if (target == null) {
				return;
			}
			// Already standing in a web? Hold fire.
			try {
				BlockPos feetNow = BlockPos.containing(target.getX(), target.getY() + 0.1, target.getZ());
				if (blockPathAt(feetNow).contains("cobweb")) {
					lastCell = "target already webbed";
					return;
				}
			} catch (Throwable ignored) {
			}
			if (!equipWebs()) {
				previousSlot = -1;
				swappedByUs = false;
				return;
			}
			boolean placed = false;
			for (BlockPos cell : candidateCells(target)) {
				if (!cellUsable(mc, cell, false)) {
					continue;
				}
				if (tryPlaceAt(mc, cell)) {
					placed = true;
					break;
				}
			}
			if (placed) {
				if (delay.get() <= 0) {
					restorePrevSlot();
				}
				timer = delay.get();
			} else {
				restorePrevSlot();
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled || !debugHud.get()) {
				return;
			}
			int w = 200;
			int h = 88;
			Ctx.fill(g, 4, 8, 4 + w, 8 + h, 0xB0081424);
			Ctx.outline(g, 4, 8, w, h, Theme.accent());
			Ctx.drawText(g, "Auto Web [debug]", 8, 11, Theme.accent());
			String[] lines = {
					"Target: " + (lastTarget != null ? displayName(lastTarget) : "-"),
					"Last cell: " + lastCell,
					"Webs: " + websPlaced + "  Cooldown: " + timer,
					"Sides: " + includeSides.get() + "  Predict: " + predictMovement.get()
			};
			int ly = 22;
			for (String line : lines) {
				Ctx.drawText(g, line, 8, ly, 0xFFD6E6F2);
				ly += 10;
			}
		}
	}

	// =============================================================================
	// 11. Auto Trap
	// =============================================================================
	public static final class AutoTrap extends Module {
		private final Setting.DoubleSetting range = dbl("Range", 5.0, 1.0, 10.0, 0.5);
		private final Setting.ChoiceSetting block = choice("Block", "Obsidian", "Obsidian", "Crying Obsidian", "Cobblestone", "Netherrack");
		private final Setting.IntSetting delay = int_("Delay Ticks", 3, 0, 20);
		private final Setting.ChoiceSetting shellMode = choice("Shell", "Sides Only", "Sides Only", "Sides + Top", "Full Box");
		private final Setting.BoolSetting predictMovement = bool("Predict Movement", true);
		private final Setting.DoubleSetting predictionFactor = dbl("Prediction Factor", 1.0, 0.0, 3.0, 0.1);
		private final Setting.IntSetting cageCooldown = int_("Cage Cooldown Ticks", 40, 0, 400);
		private final Setting.BoolSetting restoreSlot = bool("Restore Slot When Done", true);
		private final Setting.BoolSetting rotate = bool("Rotate To Cell", true);
		private final Setting.BoolSetting notifyMissing = bool("Notify When Missing", true);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private int timer;
		private int index;
		private int prevSlot = -1;
		private boolean swappedByUs;
		private long blocksPlaced;
		private long cagesCompleted;
		private long lastNotifyAt;
		private java.util.UUID cagedUuid;
		private int cagedAtTick = -10000;
		private int shellFilled;
		private int shellTotal;
		private Entity lastTarget;

		public AutoTrap() {
			super("Auto Trap", "Encloses a nearby target (optionally predicted position, sides/top/full box shells) in blocks, nearest cell first, with cage-completion cooldown so it doesn't rebuild forever.", Category.COMBAT);
		}

		@Override
		public void onDisable() {
			restorePrevSlot();
			timer = 0;
			index = 0;
		}

		private Predicate<ItemStack> blockPredicate() {
			return switch (block.get()) {
				case "Crying Obsidian" -> stack -> itemPath(stack).equals("crying_obsidian");
				case "Cobblestone" -> stack -> itemPath(stack).equals("cobblestone");
				case "Netherrack" -> stack -> itemPath(stack).equals("netherrack");
				default -> stack -> itemPath(stack).equals("obsidian");
			};
		}

		private void restorePrevSlot() {
			if (restoreSlot.get() && swappedByUs && prevSlot >= 0) {
				try {
					selectHotbar(prevSlot);
				} catch (Throwable ignored) {
				}
			}
			swappedByUs = false;
			prevSlot = -1;
		}

		private boolean equipBlocks() {
			try {
				if (blockPredicate().test(mainHand())) {
					return true;
				}
				if (!swappedByUs) {
					prevSlot = selectedHotbarIndex();
				}
				boolean ok = equipBest(blockPredicate());
				if (ok) {
					swappedByUs = true;
				}
				return ok;
			} catch (Throwable t) {
				return false;
			}
		}

		private Vec3 predictedPos(Entity target) {
			Vec3 pos = target.position();
			if (predictMovement.get()) {
				try {
					double ticks = Math.min(10.0, Math.max(1.0, distance(player(), target))) * 0.4 * predictionFactor.get();
					pos = pos.add(target.getDeltaMovement().scale(ticks));
				} catch (Throwable ignored) {
				}
			}
			return pos;
		}

		private List<BlockPos> shellCells(Entity target) {
			Vec3 pred = predictedPos(target);
			BlockPos feet = BlockPos.containing(pred.x, target.getY() + 0.1, pred.z);
			List<BlockPos> cells = new ArrayList<>();
			int[][] sides = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
			for (int[] side : sides) {
				cells.add(feet.offset(side[0], 0, side[1]));
			}
			String mode = shellMode.get();
			if (!mode.equals("Sides Only")) {
				for (int[] side : sides) {
					cells.add(feet.offset(side[0], 1, side[1]));
				}
				cells.add(feet.above());
			}
			if (mode.equals("Full Box")) {
				int[][] corners = {{1, 1}, {1, -1}, {-1, 1}, {-1, -1}};
				for (int[] corner : corners) {
					cells.add(feet.offset(corner[0], 0, corner[1]));
				}
			}
			return cells;
		}

		private boolean cellReachable(Minecraft mc, BlockPos cell) {
			try {
				Vec3 centre = Vec3.atCenterOf(cell);
				if (centre.distanceTo(mc.player.getEyePosition()) > 5.2) {
					return false;
				}
				return hasClearPath(mc.player.getEyePosition(), centre);
			} catch (Throwable t) {
				return false;
			}
		}

		private void notifyMissingBlocks() {
			if (!notifyMissing.get()) {
				return;
			}
			long now = System.currentTimeMillis();
			if (now - lastNotifyAt < 15000L) {
				return;
			}
			lastNotifyAt = now;
			Notifications.push("Auto Trap: no " + block.get().toLowerCase() + " in inventory");
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			if (timer > 0) {
				timer--;
				return;
			}
			Entity target = nearestTarget(range.get(), true, true, true);
			lastTarget = target;
			if (target == null) {
				restorePrevSlot();
				return;
			}
			// Cage cooldown: don't instantly re-cage the same victim.
			try {
				if (target.getUUID().equals(cagedUuid)
						&& mc.player.tickCount - cagedAtTick < cageCooldown.get()) {
					return;
				}
			} catch (Throwable ignored) {
			}
			List<BlockPos> cells = shellCells(target);
			cells.sort(java.util.Comparator.comparingDouble(
					c -> Vec3.atCenterOf(c).distanceToSqr(mc.player.position())));
			shellTotal = cells.size();
			shellFilled = 0;
			for (BlockPos c : cells) {
				if (!isAir(c)) {
					shellFilled++;
				}
			}
			if (shellFilled >= shellTotal) {
				cagesCompleted++;
				try {
					cagedUuid = target.getUUID();
					cagedAtTick = mc.player.tickCount;
				} catch (Throwable ignored) {
				}
				restorePrevSlot();
				return;
			}
			if (countItem(blockPredicate()) <= 0) {
				notifyMissingBlocks();
				restorePrevSlot();
				return;
			}
			BlockPos cell = cells.get(index % cells.size());
			index++;
			if (!isAir(cell) || !cellReachable(mc, cell)) {
				return;
			}
			if (!equipBlocks()) {
				return;
			}
			BlockHitResult face = findPlacementFace(cell);
			if (face != null) {
				if (rotate.get()) {
					rotateToward(Vec3.atCenterOf(cell), 0.9, true);
				}
				if (useOnBlock(face.getBlockPos(), face.getDirection())) {
					blocksPlaced++;
					timer = delay.get();
				}
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled || !debugHud.get()) {
				return;
			}
			int w = 200;
			int h = 98;
			Ctx.fill(g, 4, 8, 4 + w, 8 + h, 0xB0081424);
			Ctx.outline(g, 4, 8, w, h, Theme.accent());
			Ctx.drawText(g, "Auto Trap [debug]", 8, 11, Theme.accent());
			String[] lines = {
					"Target: " + (lastTarget != null ? displayName(lastTarget) : "-"),
					"Shell: " + shellFilled + "/" + shellTotal + " (" + shellMode.get() + ")",
					"Blocks placed: " + blocksPlaced,
					"Cages done: " + cagesCompleted,
					"Block: " + block.get() + "  held: " + countItem(blockPredicate())
			};
			int ly = 22;
			for (String line : lines) {
				Ctx.drawText(g, line, 8, ly, 0xFFD6E6F2);
				ly += 10;
			}
		}
	}

	// =============================================================================
	// 12. Auto Anchor
	// =============================================================================
	public static final class AutoAnchor extends Module {
		private final Setting.DoubleSetting range = dbl("Range", 5.0, 1.0, 10.0, 0.5);
		private final Setting.IntSetting charges = int_("Glowstone Charges", 4, 1, 4);
		private final Setting.IntSetting delay = int_("Step Delay", 5, 1, 40);
		private final Setting.BoolSetting skipFriends = bool("Skip Friends", true);
		private final Setting.IntSetting maxSelf = int_("Maximum Self Damage", 12, 0, 40);
		private final Setting.DoubleSetting detonateRange = dbl("Detonate Range", 7.0, 2.0, 16.0, 0.5);
		private final Setting.BoolSetting requireTargetNear = bool("Require Target Near To Detonate", true);
		private final Setting.BoolSetting predictMovement = bool("Predict Movement", true);
		private final Setting.DoubleSetting predictionFactor = dbl("Prediction Factor", 1.0, 0.0, 3.0, 0.1);
		private final Setting.BoolSetting skipInNether = bool("Skip In Nether", true);
		private final Setting.BoolSetting restoreSlot = bool("Restore Slot After Cycle", true);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private enum Phase { PLACE, CHARGE, DETONATE, COOLDOWN }

		private Phase phase = Phase.PLACE;
		private int timer;
		private int charged;
		private BlockPos anchorPos;
		private Entity target;
		private int prevSlot = -1;
		private boolean swappedByUs;
		private long cycles;
		private long detonations;
		private long aborts;
		private double lastSelfDmg;
		private double lastTargetDmg;
		private Minecraft mcRef;

		public AutoAnchor() {
			super("Auto Anchor", "Respawn-anchor trap cycle: picks the best-scoring side cell by predicted damage, places and charges the anchor with glowstone, then detonates only while you stay safe and the target is still in range. Never starts in the Nether.", Category.COMBAT);
		}

		@Override
		public void onDisable() {
			restorePrevSlot();
			phase = Phase.PLACE;
			timer = 0;
			charged = 0;
			anchorPos = null;
			target = null;
		}

		private boolean inNether(Minecraft mc) {
			try {
				return mc.level.dimension().identifier().getPath().contains("nether");
			} catch (Throwable t) {
				return false;
			}
		}

		private void restorePrevSlot() {
			if (restoreSlot.get() && swappedByUs && prevSlot >= 0) {
				try {
					selectHotbar(prevSlot);
				} catch (Throwable ignored) {
				}
			}
			swappedByUs = false;
			prevSlot = -1;
		}

		private boolean equipItem(String path) {
			try {
				if (itemPath(mainHand()).equals(path)) {
					return true;
				}
				if (!swappedByUs) {
					prevSlot = selectedHotbarIndex();
				}
				boolean ok = equipPreferred(path);
				if (ok) {
					swappedByUs = true;
				}
				return ok;
			} catch (Throwable t) {
				return false;
			}
		}

		/** Hold an empty slot for the detonation click so glowstone can't swallow it. */
		private void equipEmptySlot() {
			try {
				if (!swappedByUs) {
					prevSlot = selectedHotbarIndex();
					swappedByUs = true;
				}
				for (int i = 0; i < 9; i++) {
					if (menuStack(36 + i).isEmpty()) {
						selectHotbar(i);
						return;
					}
				}
			} catch (Throwable ignored) {
			}
		}

		private Vec3 predictedPos(Entity e) {
			Vec3 pos = e.position();
			if (predictMovement.get()) {
				try {
					Minecraft mc = mcRef;
					double ticks = Math.min(10.0, Math.max(1.0, mc != null && mc.player != null ? distance(mc.player, e) : 4.0))
							* 0.4 * predictionFactor.get();
					pos = pos.add(e.getDeltaMovement().scale(ticks));
				} catch (Throwable ignored) {
				}
			}
			return pos;
		}

		private Vec3 explosionCentre(BlockPos anchor) {
			return Vec3.atCenterOf(anchor).add(0, 0.5, 0);
		}

		private void resetCycle() {
			anchorPos = null;
			charged = 0;
			timer = delay.get();
			phase = Phase.COOLDOWN;
		}

		private void abort(String why) {
			aborts++;
			PlayerData.logEvent("[AutoAnchor] aborted: " + why);
			restorePrevSlot();
			resetCycle();
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			mcRef = mc;
			if (skipInNether.get() && inNether(mc)) {
				return; // anchors are safe (and pointless) in the Nether
			}
			try {
				tickInternal(mc);
			} catch (Throwable t) {
				PlayerData.logEvent("[AutoAnchor] recovered from error: " + t);
				restorePrevSlot();
				resetCycle();
			}
		}

		private void tickInternal(Minecraft mc) {
			if (timer > 0) {
				timer--;
				if (timer == 0 && phase == Phase.COOLDOWN) {
					phase = Phase.PLACE;
				}
				return;
			}
			switch (phase) {
				case PLACE -> placePhase(mc);
				case CHARGE -> chargePhase(mc);
				case DETONATE -> detonatePhase(mc);
				case COOLDOWN -> phase = Phase.PLACE;
			}
		}

		private void placePhase(Minecraft mc) {
			target = nearestTarget(range.get(), true, false, skipFriends.get());
			if (target == null) {
				return;
			}
			Vec3 pred = predictedPos(target);
			BlockPos feet = BlockPos.containing(pred.x, target.getY() + 0.1, pred.z);
			int[][] sides = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
			BlockPos best = null;
			double bestScore = -Double.MAX_VALUE;
			for (int[] side : sides) {
				BlockPos cell = feet.offset(side[0], 0, side[1]);
				if (!isAir(cell)) {
					continue;
				}
				if (Vec3.atCenterOf(cell).distanceTo(mc.player.getEyePosition()) > 5.2) {
					continue;
				}
				if (findPlacementFace(cell) == null) {
					continue;
				}
				Vec3 centre = explosionCentre(cell);
				double selfDmg = crystalDamage(centre, mc.player, 5.0);
				double tgtDmg = crystalDamage(centre, target, 5.0);
				if (selfDmg > maxSelf.get() || tgtDmg <= 0) {
					continue;
				}
				double score = tgtDmg - selfDmg;
				if (score > bestScore) {
					bestScore = score;
					best = cell;
					lastSelfDmg = selfDmg;
					lastTargetDmg = tgtDmg;
				}
			}
			if (best == null) {
				return;
			}
			if (!equipItem("respawn_anchor")) {
				return;
			}
			BlockHitResult face = findPlacementFace(best);
			if (face == null) {
				return;
			}
			rotateToward(Vec3.atCenterOf(best), 1.0, true);
			if (useOnBlock(face.getBlockPos(), face.getDirection())) {
				anchorPos = best;
				charged = 0;
				cycles++;
				phase = Phase.CHARGE;
				timer = delay.get();
			}
		}

		private boolean anchorIntact() {
			return anchorPos != null && blockPathAt(anchorPos).contains("respawn_anchor");
		}

		private void chargePhase(Minecraft mc) {
			if (!anchorIntact()) {
				abort("anchor gone during charging");
				return;
			}
			if (charged >= charges.get()) {
				phase = Phase.DETONATE;
				timer = delay.get();
				return;
			}
			if (!equipItem("glowstone")) {
				abort("out of glowstone at charge " + charged);
				return;
			}
			rotateToward(Vec3.atCenterOf(anchorPos), 1.0, true);
			if (useOnBlock(anchorPos, net.minecraft.core.Direction.UP)) {
				charged++;
			}
			timer = delay.get();
		}

		private void detonatePhase(Minecraft mc) {
			if (!anchorIntact()) {
				abort("anchor gone before detonation");
				return;
			}
			Vec3 centre = explosionCentre(anchorPos);
			lastSelfDmg = crystalDamage(centre, mc.player, 5.0);
			if (target != null) {
				lastTargetDmg = crystalDamage(centre, target, 5.0);
			}
			if (lastSelfDmg > maxSelf.get()) {
				abort("self damage ~" + Math.round(lastSelfDmg) + " > cap " + maxSelf.get());
				return;
			}
			if (requireTargetNear.get() && target != null && target.isAlive()
					&& distance(mc.player, target) > detonateRange.get()) {
				abort("target escaped (" + Math.round(distance(mc.player, target)) + "m)");
				return;
			}
			equipEmptySlot();
			rotateToward(Vec3.atCenterOf(anchorPos), 1.0, true);
			useOnBlock(anchorPos, net.minecraft.core.Direction.UP);
			detonations++;
			PlayerData.logEvent("[AutoAnchor] detonated (tgt ~" + Math.round(lastTargetDmg)
					+ ", self ~" + Math.round(lastSelfDmg) + ")");
			restorePrevSlot();
			resetCycle();
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled || !debugHud.get()) {
				return;
			}
			int w = 210;
			int h = 98;
			Ctx.fill(g, 4, 8, 4 + w, 8 + h, 0xB0081424);
			Ctx.outline(g, 4, 8, w, h, Theme.accent());
			Ctx.drawText(g, "Auto Anchor [debug]", 8, 11, Theme.accent());
			String[] lines = {
					"Phase: " + phase + "  Charge: " + charged + "/" + charges.get(),
					"Target: " + (target != null ? displayName(target) : "-"),
					"Anchor: " + (anchorPos != null ? anchorPos.toShortString() : "-"),
					"Pred tgt: " + Math.round(lastTargetDmg) + "  self: " + Math.round(lastSelfDmg),
					"Cycles: " + cycles + "  Booms: " + detonations + "  Aborts: " + aborts
			};
			int ly = 22;
			for (String line : lines) {
				Ctx.drawText(g, line, 8, ly, 0xFFD6E6F2);
				ly += 10;
			}
		}
	}

	// =============================================================================
	// 13. Auto Gap
	// =============================================================================
	public static final class AutoGap extends Module {
		private final Setting.IntSetting healthPercent = int_("Health Percent", 50, 1, 100);
		private final Setting.ChoiceSetting mode = choice("Mode", "Low Health", "Low Health", "Missing Absorption", "Either");
		private final Setting.BoolSetting enchantedFirst = bool("Enchanted Apple First", true);
		private final Setting.IntSetting maxEatTicks = int_("Max Eat Ticks", 45, 10, 80);
		private final Setting.BoolSetting restoreSlot = bool("Restore Slot After Eating", true);
		private final Setting.BoolSetting onlyInCombat = bool("Only In Combat", false);
		private final Setting.DoubleSetting enemyRange = dbl("Enemy Range", 10.0, 3.0, 24.0, 0.5);
		private final Setting.BoolSetting chorusEscape = bool("Chorus Fruit When Falling", false);
		private final Setting.DoubleSetting chorusFallThreshold = dbl("Chorus Fall Threshold", 10.0, 3.0, 30.0, 0.5);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private int eating;
		private int prevSlot = -1;
		private boolean swappedByUs;
		private float healthAtStart = -1.0f;
		private float absorptionAtStart = -1.0f;
		private double ownFall;
		private double prevY = Double.NaN;
		private long applesEaten;
		private long chorusEaten;
		private String lastAction = "-";

		public AutoGap() {
			super("Auto Gap", "Eats a golden apple (enchanted when preferred) at low health or when absorption is missing; stops as soon as the effect lands, restores your slot, and can chorus-fruit out of a long fall.", Category.COMBAT);
		}

		@Override
		public void onDisable() {
			eating = 0;
			release(mc());
			restorePrevSlot();
		}

		private void release(Minecraft mc) {
			if (mc != null && mc.options != null) {
				setKeyDown(mc.options.keyUse, false);
			}
		}

		private void restorePrevSlot() {
			if (restoreSlot.get() && swappedByUs && prevSlot >= 0) {
				try {
					selectHotbar(prevSlot);
				} catch (Throwable ignored) {
				}
			}
			swappedByUs = false;
			prevSlot = -1;
		}

		private boolean isGapple(ItemStack stack) {
			try {
				String path = itemPath(stack);
				return path.equals("golden_apple") || path.equals("enchanted_golden_apple");
			} catch (Throwable t) {
				return false;
			}
		}

		private boolean equipApple() {
			try {
				if (isGapple(mainHand())) {
					return true;
				}
				if (!swappedByUs) {
					prevSlot = selectedHotbarIndex();
				}
				boolean ok = enchantedFirst.get()
						? equipPreferred("enchanted_golden_apple", "golden_apple")
						: equipPreferred("golden_apple", "enchanted_golden_apple");
				if (ok) {
					swappedByUs = true;
				}
				return ok;
			} catch (Throwable t) {
				return false;
			}
		}

		private boolean equipChorus() {
			try {
				if (itemPath(mainHand()).equals("chorus_fruit")) {
					return true;
				}
				if (!swappedByUs) {
					prevSlot = selectedHotbarIndex();
				}
				boolean ok = equipPreferred("chorus_fruit");
				if (ok) {
					swappedByUs = true;
				}
				return ok;
			} catch (Throwable t) {
				return false;
			}
		}

		private void updateFallSensor(Minecraft mc) {
			double dy = Double.isNaN(prevY) ? 0.0 : Math.max(0.0, prevY - mc.player.getY());
			if (onGroundField(mc.player)) {
				ownFall = 0;
			} else {
				ownFall += dy;
			}
			prevY = mc.player.getY();
		}

		private void startEating(Minecraft mc) {
			setKeyDown(mc.options.keyUse, true);
			eating = maxEatTicks.get();
			healthAtStart = mc.player.getHealth();
			absorptionAtStart = mc.player.getAbsorptionAmount();
		}

		private boolean eatFinished(Minecraft mc) {
			// Absorption modes finish the moment absorption appears.
			if (!mode.get().equals("Low Health") && absorptionAtStart >= 0.0f
					&& mc.player.getAbsorptionAmount() > absorptionAtStart + 0.01f) {
				return true;
			}
			// Low-health mode finishes once we've actually gained health back,
			// or the apple is simply gone from the hand (consumed).
			if (healthAtStart >= 0.0f && mc.player.getHealth() > healthAtStart + 0.5f) {
				return true;
			}
			return !isGapple(mainHand()) && !itemPath(mainHand()).equals("chorus_fruit");
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			updateFallSensor(mc);
			if (eating > 0) {
				eating--;
				if (eating <= 0 || eatFinished(mc)) {
					release(mc);
					eating = 0;
					restorePrevSlot();
				}
				return;
			}
			// Chorus escape takes priority: a long fall ends the fight anyway.
			if (chorusEscape.get() && ownFall >= chorusFallThreshold.get() && !onGroundField(mc.player)) {
				if (equipChorus()) {
					startEating(mc);
					chorusEaten++;
					lastAction = "chorus (fall " + Math.round(ownFall) + "m)";
					return;
				}
			}
			float pct = mc.player.getHealth() / Math.max(1.0f, mc.player.getMaxHealth()) * 100.0f;
			boolean lowHealth = pct <= healthPercent.get();
			boolean missingAbsorption = mc.player.getAbsorptionAmount() <= 0.0f;
			boolean want = switch (mode.get()) {
				case "Missing Absorption" -> missingAbsorption;
				case "Either" -> lowHealth || missingAbsorption;
				default -> lowHealth;
			};
			if (!want) {
				return;
			}
			if (onlyInCombat.get() && nearestTarget(enemyRange.get(), true, false, true) == null) {
				return;
			}
			if (equipApple()) {
				startEating(mc);
				applesEaten++;
				lastAction = "golden apple";
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled || !debugHud.get()) {
				return;
			}
			Minecraft mc = mc();
			float pct = mc != null && mc.player != null
					? mc.player.getHealth() / Math.max(1.0f, mc.player.getMaxHealth()) * 100.0f : 0.0f;
			float abs = mc != null && mc.player != null ? mc.player.getAbsorptionAmount() : 0.0f;
			int w = 200;
			int h = 98;
			Ctx.fill(g, 4, 8, 4 + w, 8 + h, 0xB0081424);
			Ctx.outline(g, 4, 8, w, h, Theme.accent());
			Ctx.drawText(g, "Auto Gap [debug]", 8, 11, Theme.accent());
			String[] lines = {
					"Health: " + Math.round(pct) + "%  Abs: " + Math.round(abs * 10) / 10.0,
					"Eating: " + eating + "  Last: " + lastAction,
					"Apples: " + applesEaten + "  Chorus: " + chorusEaten,
					"Mode: " + mode.get() + "  Fall: " + Math.round(ownFall * 10) / 10.0 + "m",
					"Gapples held: " + countItem(AutoGap::isGapplePath)
			};
			int ly = 22;
			for (String line : lines) {
				Ctx.drawText(g, line, 8, ly, 0xFFD6E6F2);
				ly += 10;
			}
		}

		private static boolean isGapplePath(ItemStack stack) {
			try {
				String path = itemPath(stack);
				return path.equals("golden_apple") || path.equals("enchanted_golden_apple");
			} catch (Throwable t) {
				return false;
			}
		}
	}

	// =============================================================================
	// 14. Auto Eat
	// =============================================================================
	public static final class AutoEat extends Module {
		private final Setting.IntSetting hungerThreshold = int_("Hunger Threshold", 14, 0, 20);
		private final Setting.BoolSetting saturationTrigger = bool("Also When Saturation Low", false);
		private final Setting.IntSetting maxEatTicks = int_("Max Eat Ticks", 45, 10, 100);
		private final Setting.ChoiceSetting foodMode = choice("Food Choice", "Most Nourishing", "Most Nourishing", "Prefer Cooked", "First Found");
		private final Setting.BoolSetting skipGoldenApples = bool("Skip Golden Apples", true);
		private final Setting.BoolSetting skipMilk = bool("Skip Milk Buckets", true);
		private final Setting.BoolSetting dontEatInCombat = bool("Don't Eat In Combat", false);
		private final Setting.DoubleSetting combatRange = dbl("Combat Range", 6.0, 2.0, 16.0, 0.5);
		private final Setting.BoolSetting restoreSlot = bool("Restore Slot After Eating", true);
		private final Setting.IntSetting stopAtHunger = int_("Stop At Hunger", 20, 10, 20);
		private final Setting.IntSetting eatCooldownTicks = int_("Eat Cooldown Ticks", 20, 0, 200);
		private final Setting.BoolSetting stopWhenHealthFull = bool("Stop When Health Full", false);
		private final Setting.BoolSetting preferHotbarFood = bool("Prefer Hotbar Food", false);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private int eating;
		private int lastMealTick = -10000;
		private int prevSlot = -1;
		private boolean swappedByUs;
		private long mealsEaten;
		private String lastFood = "-";
		private int lastBestValue;

		public AutoEat() {
			super("Auto Eat", "Automatically eats the best food in your inventory when hunger (or saturation) runs low, with cooked-food preference, golden-apple/milk protection and an in-combat pause.", Category.COMBAT);
		}

		@Override
		public void onDisable() {
			eating = 0;
			release(mc());
			restorePrevSlot();
		}

		private void release(Minecraft mc) {
			if (mc != null && mc.options != null) {
				setKeyDown(mc.options.keyUse, false);
			}
		}

		private void restorePrevSlot() {
			if (restoreSlot.get() && swappedByUs && prevSlot >= 0) {
				try {
					selectHotbar(prevSlot);
				} catch (Throwable ignored) {
				}
			}
			swappedByUs = false;
			prevSlot = -1;
		}

		private boolean isCooked(String path) {
			return path.startsWith("cooked_") || path.equals("baked_potato")
					|| path.equals("bread") || path.contains("cooked");
		}

		private boolean foodAllowed(ItemStack stack) {
			if (stack.isEmpty() || !isFood(stack)) {
				return false;
			}
			String path = itemPath(stack);
			if (skipGoldenApples.get() && path.contains("golden_apple")) {
				return false;
			}
			if (skipMilk.get() && path.equals("milk_bucket")) {
				return false;
			}
			return true;
		}

		/** Picks the menu slot to eat from according to the Food Choice mode, or -1. */
		private int pickFoodSlot() {
			int best = -1;
			int bestValue = -1;
			boolean bestCooked = false;
			int[] order = new int[41];
			int oi = 0;
			if (preferHotbarFood.get()) {
				for (int i = 36; i <= 44; i++) {
					order[oi++] = i;
				}
			}
			for (int i = 5; i <= 35; i++) {
				order[oi++] = i;
			}
			if (!preferHotbarFood.get()) {
				for (int i = 36; i <= 44; i++) {
					order[oi++] = i;
				}
			}
			for (int idx = 0; idx < oi; idx++) {
				int i = order[idx];
				ItemStack stack = menuStack(i);
				if (!foodAllowed(stack)) {
					continue;
				}
				int value = foodValue(stack);
				boolean cooked = isCooked(itemPath(stack));
				switch (foodMode.get()) {
					case "First Found" -> {
						lastBestValue = value;
						return i;
					}
					case "Prefer Cooked" -> {
						if (best < 0 || (cooked && !bestCooked) || (cooked == bestCooked && value > bestValue)) {
							best = i;
							bestValue = value;
							bestCooked = cooked;
						}
					}
					default -> {
						if (value > bestValue) {
							best = i;
							bestValue = value;
							bestCooked = cooked;
						}
					}
				}
			}
			lastBestValue = bestValue;
			return best;
		}

		private boolean handIsFood() {
			try {
				return foodAllowed(mainHand());
			} catch (Throwable t) {
				return false;
			}
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			if (eating > 0) {
				eating--;
				// Stop when full, when the food is gone (consumed), or on timeout.
				boolean fullHealth = stopWhenHealthFull.get()
						&& mc.player.getHealth() >= mc.player.getMaxHealth() - 0.01f;
				if (fullHealth || hunger() >= stopAtHunger.get() || eating <= 0 || !handIsFood()) {
					lastMealTick = mc.player.tickCount;
					release(mc);
					eating = 0;
					restorePrevSlot();
				}
				return;
			}
			boolean want = hunger() <= hungerThreshold.get()
					|| (saturationTrigger.get() && saturation() < 2.0f && hunger() < 20);
			if (!want) {
				return;
			}
			if (dontEatInCombat.get() && nearestTarget(combatRange.get(), true, false, true) != null) {
				return; // eat after the fight, not during it
			}
			if (mc.player.tickCount - lastMealTick < eatCooldownTicks.get()) {
				return; // let the last meal settle before starting another
			}
			int best = pickFoodSlot();
			if (best < 0) {
				return;
			}
			try {
				lastFood = itemPath(menuStack(best));
			} catch (Throwable ignored) {
				lastFood = "?";
			}
			if (!swappedByUs && best >= 36 && best <= 44) {
				prevSlot = selectedHotbarIndex();
			}
			boolean equipped = equipSlot(best);
			if (equipped && best >= 36 && best <= 44) {
				swappedByUs = true;
			}
			// If the best food is in the main inventory, equipSlot swaps it into
			// the selected slot; start eating with whatever ends up in hand.
			setKeyDown(mc.options.keyUse, true);
			eating = maxEatTicks.get();
			mealsEaten++;
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled || !debugHud.get()) {
				return;
			}
			int w = 200;
			int h = 98;
			Ctx.fill(g, 4, 8, 4 + w, 8 + h, 0xB0081424);
			Ctx.outline(g, 4, 8, w, h, Theme.accent());
			Ctx.drawText(g, "Auto Eat [debug]", 8, 11, Theme.accent());
			String[] lines = {
					"Hunger: " + hunger() + "  Sat: " + Math.round(saturation() * 10) / 10.0,
					"Eating: " + eating + "  Meals: " + mealsEaten,
					"Last food: " + lastFood + " (v" + lastBestValue + ")",
					"Mode: " + foodMode.get(),
					"Skip gapples: " + skipGoldenApples.get() + "  Combat pause: " + dontEatInCombat.get()
			};
			int ly = 22;
			for (String line : lines) {
				Ctx.drawText(g, line, 8, ly, 0xFFD6E6F2);
				ly += 10;
			}
		}
	}

	// =============================================================================
	// 15. Auto Refill
	// =============================================================================
	public static final class AutoRefill extends Module {
		private final Setting.IntSetting interval = int_("Check Interval", 20, 5, 200);
		private final Setting.IntSetting minimum = int_("Minimum Count", 8, 1, 64);
		private final Setting.BoolSetting includeOffhand = bool("Include Offhand Stack", false);
		private final Setting.ChoiceSetting fillMode = choice("Fill Mode", "Top Up All", "Top Up All", "Selected Only", "Empty Slots Only");
		private final Setting.IntSetting refillTarget = int_("Refill Target", 64, 1, 64);
		private final Setting.BoolSetting includeHotbarDuplicates = bool("Include Hotbar Duplicates", false);
		private final Setting.BoolSetting skipConsumablesInUse = bool("Skip Held Consumable", true);
		private final Setting.BoolSetting priorityRefill = bool("Priority Refill", true);
		private final Setting.BoolSetting notifyOnRefill = bool("Notify On Refill", false);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private int cursor;
		private int prioritySlot = -1;
		private final int[] lastCounts = new int[10];
		private long refills;
		private long lastNotifyAt;
		private String lastRefill = "-";
		private int lastCursorSlot = -1;

		public AutoRefill() {
			super("Auto Refill", "Tops up hotbar stacks from matching items in the main inventory (one transfer per interval); can focus the selected slot or only fill empty slots.", Category.COMBAT);
		}

		@Override
		public void onEnable() {
			java.util.Arrays.fill(lastCounts, -1);
			prioritySlot = -1;
		}

		@Override
		public void onDisable() {
			cursor = 0;
			prioritySlot = -1;
			java.util.Arrays.fill(lastCounts, -1);
		}

		/** Watches hotbar counts: a slot whose count just DROPPED below the minimum becomes the next refill priority. */
		private void updatePriority() {
			int slots = includeOffhand.get() ? 10 : 9;
			for (int i = 0; i < slots; i++) {
				int menuSlot = i == 9 ? 45 : 36 + i;
				ItemStack stack = menuStack(menuSlot);
				int count = stack.isEmpty() ? 0 : stack.getCount();
				if (prioritySlot < 0 && lastCounts[i] >= 0 && count < lastCounts[i]
						&& !stack.isEmpty() && count < minimum.get()) {
					prioritySlot = i;
				}
				lastCounts[i] = count;
			}
		}

		private boolean isConsumableInUse(Minecraft mc, int hotbarIndex) {
			try {
				if (hotbarIndex != selectedHotbarIndex()) {
					return false;
				}
				ItemStack held = mainHand();
				if (held.isEmpty()) {
					return false;
				}
				String path = itemPath(held);
				return isFood(held) || path.contains("potion");
			} catch (Throwable t) {
				return false;
			}
		}

		private boolean needsRefill(ItemStack stack) {
			if (stack.isEmpty()) {
				return fillMode.get().equals("Empty Slots Only");
			}
			int cap = Math.min(stack.getMaxStackSize(), refillTarget.get());
			return stack.getCount() < minimum.get() || stack.getCount() < cap && stack.getCount() < minimum.get();
		}

		/** Finds a source slot (main inventory first; optionally hotbar duplicates). Empty hotbar slots take any stack. */
		private int findSource(int hotbarIndex, ItemStack targetStack) {
			boolean emptyTarget = targetStack.isEmpty();
			for (int i = 9; i <= 35; i++) {
				ItemStack candidate = menuStack(i);
				if (candidate.isEmpty()) {
					continue;
				}
				if (emptyTarget || candidate.getItem() == targetStack.getItem()) {
					return i;
				}
			}
			if (includeHotbarDuplicates.get()) {
				for (int i = 36; i <= 44; i++) {
					if (i - 36 == hotbarIndex) {
						continue;
					}
					ItemStack candidate = menuStack(i);
					if (candidate.isEmpty()) {
						continue;
					}
					if (emptyTarget || candidate.getItem() == targetStack.getItem()) {
						return i;
					}
				}
			}
			return -1;
		}

		private boolean tryRefillSlot(Minecraft mc, int hotbarIndex) {
			int menuSlot = hotbarIndex == 9 ? 45 : 36 + hotbarIndex;
			ItemStack stack = menuStack(menuSlot);
			if (!needsRefill(stack)) {
				return false;
			}
			if (!stack.isEmpty() && stack.getCount() >= stack.getMaxStackSize()) {
				return false;
			}
			if (skipConsumablesInUse.get() && isConsumableInUse(mc, hotbarIndex)) {
				return false;
			}
			int source = findSource(hotbarIndex, stack);
			if (source < 0) {
				return false;
			}
			clickSlot(source, 0, ContainerInput.QUICK_MOVE);
			refills++;
			if (notifyOnRefill.get()) {
				long now = System.currentTimeMillis();
				if (now - lastNotifyAt > 10000L) {
					lastNotifyAt = now;
					try {
						Notifications.push("Auto Refill: restocked slot " + hotbarIndex);
					} catch (Throwable ignored) {
					}
				}
			}
			lastCursorSlot = hotbarIndex;
			try {
				lastRefill = stack.isEmpty() ? itemPath(menuStack(source)) : itemPath(stack);
			} catch (Throwable ignored) {
				lastRefill = "?";
			}
			return true;
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc) || !every(Math.max(2, interval.get()), 0)) {
				return;
			}
			if (priorityRefill.get()) {
				updatePriority();
			}
			switch (fillMode.get()) {
				case "Selected Only" -> {
					tryRefillSlot(mc, selectedHotbarIndex());
				}
				case "Empty Slots Only" -> {
					int slots = includeOffhand.get() ? 10 : 9;
					for (int attempt = 0; attempt < slots; attempt++) {
						int hotbar = cursor % slots;
						cursor++;
						if (tryRefillSlot(mc, hotbar)) {
							return;
						}
					}
				}
				default -> { // Top Up All: priority slot first, else rotate one slot per check
					if (priorityRefill.get() && prioritySlot >= 0) {
						int prio = prioritySlot;
						prioritySlot = -1;
						if (tryRefillSlot(mc, prio)) {
							return;
						}
					}
					int slots = includeOffhand.get() ? 10 : 9;
					for (int attempt = 0; attempt < slots; attempt++) {
						int hotbar = cursor % slots;
						cursor++;
						if (tryRefillSlot(mc, hotbar)) {
							return;
						}
					}
				}
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled || !debugHud.get()) {
				return;
			}
			int w = 200;
			int h = 88;
			Ctx.fill(g, 4, 8, 4 + w, 8 + h, 0xB0081424);
			Ctx.outline(g, 4, 8, w, h, Theme.accent());
			Ctx.drawText(g, "Auto Refill [debug]", 8, 11, Theme.accent());
			String[] lines = {
					"Mode: " + fillMode.get() + "  Cursor: " + lastCursorSlot,
					"Refills: " + refills + "  Last: " + lastRefill,
					"Min: " + minimum.get() + "  Target: " + refillTarget.get(),
					"Priority slot: " + prioritySlot
			};
			int ly = 22;
			for (String line : lines) {
				Ctx.drawText(g, line, 8, ly, 0xFFD6E6F2);
				ly += 10;
			}
		}
	}

	// =============================================================================
	// 16. Auto Swap
	// =============================================================================
	public static final class AutoSwap extends Module {
		private final Setting.IntSetting durabilityPercent = int_("Durability Percent", 15, 1, 90);
		private final Setting.BoolSetting useOffhandWeapon = bool("Prefer Offhand Weapon", true);
		private final Setting.IntSetting interval = int_("Check Interval", 5, 1, 40);
		private final Setting.ChoiceSetting triggerMode = choice("Trigger Mode", "Durability", "Durability", "Best Weapon", "Both");
		private final Setting.BoolSetting includeTools = bool("Include Tools", true);
		private final Setting.BoolSetting offhandMustBeBetter = bool("Offhand Must Be Best", true);
		private final Setting.IntSetting swapCooldownTicks = int_("Swap Cooldown Ticks", 10, 0, 100);
		private final Setting.BoolSetting dontInterruptEating = bool("Don't Interrupt Eating", true);
		private final Setting.BoolSetting emergencyBreakSwap = bool("Emergency Break Swap", true);
		private final Setting.BoolSetting notifyOnSwap = bool("Notify On Swap", false);
		private final Setting.BoolSetting keepMaceEquipped = bool("Keep Mace When Auto Mace On", true);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private int lastSwapTick = -1000;
		private boolean prevWasWeapon;
		private long lastNotifyAt;
		private long swaps;
		private String lastReason = "-";
		private float lastDurabilityPct = -1.0f;
		private long durabilitySwaps;
		private long bestSwaps;
		private long breakSwaps;

		public AutoSwap() {
			super("Auto Swap", "Swaps in a fresh weapon when the held weapon's durability runs critically low, and/or automatically upgrades to the best weapon in your inventory.", Category.COMBAT);
		}

		@Override
		public void onDisable() {
			lastReason = "-";
		}

		private boolean isWeaponKind(ItemStack stack) {
			if (stack.isEmpty()) {
				return false;
			}
			if (isSword(stack) || isAxe(stack) || isMace(stack)) {
				return true;
			}
			if (!includeTools.get()) {
				return false;
			}
			String path = itemPath(stack);
			return path.contains("pickaxe") || path.contains("shovel") || path.contains("hoe");
		}

		private Predicate<ItemStack> combatWeaponPredicate() {
			return stack -> isSword(stack) || isAxe(stack) || isMace(stack);
		}

		private boolean isEatingOrDrinking() {
			try {
				ItemStack held = mainHand();
				if (isFood(held)) {
					return true;
				}
				String path = itemPath(held);
				return path.contains("potion") && !path.contains("splash") && !path.contains("lingering");
			} catch (Throwable t) {
				return false;
			}
		}

		private boolean durabilityTrigger(ItemStack held) {
			if (held.isEmpty()) {
				return true;
			}
			if (held.getMaxDamage() <= 10 || !isWeaponKind(held)) {
				lastDurabilityPct = -1.0f;
				return false;
			}
			float remaining = 1.0f - (float) held.getDamageValue() / held.getMaxDamage();
			lastDurabilityPct = remaining * 100.0f;
			return remaining * 100.0f <= durabilityPercent.get();
		}

		private boolean bestWeaponTrigger(ItemStack held) {
			try {
				int best = bestSlot(combatWeaponPredicate());
				if (best < 0) {
					return false;
				}
				int bestTier = tierScore(itemPath(menuStack(best)));
				int heldTier = held.isEmpty() ? -1 : tierScore(itemPath(held));
				return bestTier > heldTier;
			} catch (Throwable t) {
				return false;
			}
		}

		private boolean tryOffhandSwap() {
			try {
				ItemStack off = offHand();
				if (!combatWeaponPredicate().test(off)) {
					return false;
				}
				if (offhandMustBeBetter.get()) {
					int best = bestSlot(combatWeaponPredicate());
					if (best >= 0 && tierScore(itemPath(off)) < tierScore(itemPath(menuStack(best)))) {
						return false; // a better weapon is carried; use that instead
					}
				}
				swapMenuSlots(45, 36 + selectedHotbarIndex());
				return true;
			} catch (Throwable t) {
				return false;
			}
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			// Break detection runs every tick: weapon in hand last tick, empty hand now = it broke.
			boolean broke = false;
			try {
				boolean nowWeapon = isWeaponKind(mainHand());
				broke = emergencyBreakSwap.get() && prevWasWeapon && mainHand().isEmpty();
				prevWasWeapon = nowWeapon;
			} catch (Throwable ignored) {
			}
			if (!broke && !every(Math.max(1, interval.get()), 0)) {
				return;
			}
			if (!broke && mc.player.tickCount - lastSwapTick < swapCooldownTicks.get()) {
				return;
			}
			ItemStack held = mainHand();
			boolean durTrigger = durabilityTrigger(held);
			boolean bestTrigger = bestWeaponTrigger(held);
			boolean want = broke || switch (triggerMode.get()) {
				case "Best Weapon" -> bestTrigger;
				case "Both" -> durTrigger || bestTrigger;
				default -> durTrigger;
			};
			if (!want) {
				return;
			}
			// Never wrestle the mace away while Auto Mace is armed and holding it.
			if (keepMaceEquipped.get() && isMace(held)) {
				try {
					Module mace = PrestigeCore.manager() == null ? null : PrestigeCore.manager().get("Auto Mace");
					if (mace != null && mace.enabled) {
						return;
					}
				} catch (Throwable ignored) {
				}
			}
			if (dontInterruptEating.get() && isEatingOrDrinking()) {
				return;
			}
			lastSwapTick = mc.player.tickCount;
			if (useOffhandWeapon.get() && tryOffhandSwap()) {
				swaps++;
				if (broke) {
					breakSwaps++;
				} else if (durTrigger) {
					durabilitySwaps++;
				} else {
					bestSwaps++;
				}
				lastReason = broke ? "break swap (offhand)" : "offhand (" + (durTrigger ? "durability" : "best") + ")";
				notifySwap();
				return;
			}
			if (equipBest(combatWeaponPredicate())) {
				swaps++;
				if (broke) {
					breakSwaps++;
				} else if (durTrigger) {
					durabilitySwaps++;
				} else {
					bestSwaps++;
				}
				lastReason = broke ? "break swap" : (durTrigger ? "durability swap" : "best weapon swap");
				notifySwap();
			}
		}

		private void notifySwap() {
			if (!notifyOnSwap.get()) {
				return;
			}
			long now = System.currentTimeMillis();
			if (now - lastNotifyAt < 8000L) {
				return;
			}
			lastNotifyAt = now;
			Notifications.push("Auto Swap: " + lastReason);
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled || !debugHud.get()) {
				return;
			}
			int w = 200;
			int h = 88;
			Ctx.fill(g, 4, 8, 4 + w, 8 + h, 0xB0081424);
			Ctx.outline(g, 4, 8, w, h, Theme.accent());
			Ctx.drawText(g, "Auto Swap [debug]", 8, 11, Theme.accent());
			String[] lines = {
					"Mode: " + triggerMode.get(),
					"Durability: " + (lastDurabilityPct < 0 ? "-" : Math.round(lastDurabilityPct) + "%"),
					"Swaps: " + swaps + "  Last: " + lastReason,
					"Held tier: " + tierScore(itemPath(mainHand())),
					"By reason: dur " + durabilitySwaps + " / best " + bestSwaps + " / break " + breakSwaps
			};
			int ly = 22;
			for (String line : lines) {
				Ctx.drawText(g, line, 8, ly, 0xFFD6E6F2);
				ly += 10;
			}
		}
	}

	// =============================================================================
	// 17. Auto Sprint
	// =============================================================================
	public static final class AutoSprint extends Module {
		private final Setting.IntSetting hungerMinimum = int_("Hunger Minimum", 6, 0, 20);
		private final Setting.BoolSetting onlyForward = bool("Only While Moving Forward", true);
		private final Setting.ChoiceSetting sprintMode = choice("Sprint Mode", "Hold Key", "Hold Key", "Force Sprint");
		private final Setting.BoolSetting anyDirection = bool("Any Direction", false);
		private final Setting.BoolSetting noSwimming = bool("Don't Sprint Swimming", true);
		private final Setting.BoolSetting noSneaking = bool("Don't Sprint Sneaking", true);
		private final Setting.BoolSetting noWhileBlocking = bool("Don't Sprint While Blocking", false);
		private final Setting.BoolSetting noWhileUsing = bool("Don't Sprint While Using Item", false);
		private final Setting.BoolSetting mustBeOnGround = bool("Must Be On Ground", false);
		private final Setting.BoolSetting resetOnHurt = bool("Reset Sprint On Hurt", false);
		private final Setting.IntSetting startDelayTicks = int_("Start Delay Ticks", 0, 0, 40);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private boolean sprinting;
		private int prevHurtTime;
		private int resetTicksLeft;
		private long sprintTicks;
		private int forwardTicks;
		private String lastBlocker = "-";

		public AutoSprint() {
			super("Auto Sprint", "Holds sprint while you move (and while hunger allows), with direction control, swim/sneak/block/use_item gates, and an optional force-sprint mode.", Category.COMBAT);
		}

		@Override
		public void onDisable() {
			setSprint(mc(), false);
			sprinting = false;
			lastBlocker = "-";
		}

		private void setSprint(Minecraft mc, boolean down) {
			try {
				if (mc == null || mc.options == null) {
					return;
				}
				if (sprintMode.get().equals("Force Sprint") && mc.player != null) {
					mc.player.setSprinting(down);
				} else {
					setKeyDown(mc.options.keySprint, down);
				}
			} catch (Throwable ignored) {
			}
		}

		private boolean movingForward(Minecraft mc) {
			try {
				return isKeyDown(mc.options.keyUp);
			} catch (Throwable t) {
				return false;
			}
		}

		private boolean movingAny(Minecraft mc) {
			try {
				return isKeyDown(mc.options.keyUp) || isKeyDown(mc.options.keyDown)
						|| isKeyDown(mc.options.keyLeft) || isKeyDown(mc.options.keyRight);
			} catch (Throwable t) {
				return false;
			}
		}

		private boolean sneakingNow(Minecraft mc) {
			try {
				return isKeyDown(mc.options.keyShift);
			} catch (Throwable t) {
				return false;
			}
		}

		private boolean swimmingNow(Minecraft mc) {
			try {
				return mc.player.isInWater() || mc.player.isInLava();
			} catch (Throwable t) {
				return false;
			}
		}

		private boolean usingItemNow() {
			try {
				ItemStack held = mainHand();
				if (isFood(held)) {
					return true;
				}
				String path = itemPath(held);
				return path.contains("potion") && !path.contains("splash") && !path.contains("lingering");
			} catch (Throwable t) {
				return false;
			}
		}

		/** Returns a short reason sprint is being suppressed, or null when sprint is allowed. */
		private String suppressionReason(Minecraft mc) {
			if (anyDirection.get()) {
				if (!movingAny(mc)) {
					return "not moving";
				}
			} else if (onlyForward.get() && !movingForward(mc)) {
				return "not moving forward";
			}
			if (sneakingNow(mc) && noSneaking.get()) {
				return "sneaking";
			}
			if (swimmingNow(mc) && noSwimming.get()) {
				return "swimming";
			}
			if (noWhileBlocking.get()) {
				try {
					if (isBlockingWithShield(mc.player)) {
						return "blocking";
					}
				} catch (Throwable ignored) {
				}
			}
			if (noWhileUsing.get() && usingItemNow()) {
				return "using item";
			}
			// Hunger hysteresis: once sprinting, keep going until hunger drops
			// fully to the minimum (avoids sprint flicker at the threshold).
			int min = hungerMinimum.get();
			if (hunger() <= min && !(sprinting && hunger() <= min + 2)) {
				return "hungry";
			}
			if (mustBeOnGround.get()) {
				try {
					if (!onGroundField(mc.player)) {
						return "airborne";
					}
				} catch (Throwable ignored) {
				}
			}
			return null;
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				setSprint(mc, false);
				sprinting = false;
				lastBlocker = "not ready";
				return;
			}
			// Fresh-hit detection: a hurtTime spike while sprinting briefly
			// releases sprint so the knockback reset window opens.
			if (resetOnHurt.get()) {
				try {
					int ht = mc.player.hurtTime;
					if (ht > prevHurtTime && ht >= 8 && sprinting) {
						resetTicksLeft = 2;
					}
					prevHurtTime = ht;
				} catch (Throwable ignored) {
				}
			}
			if (resetTicksLeft > 0) {
				resetTicksLeft--;
				setSprint(mc, false);
				sprinting = false;
				lastBlocker = "hurt reset";
				return;
			}
			String blocker = suppressionReason(mc);
			lastBlocker = blocker == null ? "-" : blocker;
			boolean want = blocker == null;
			if (want && startDelayTicks.get() > 0) {
				// Require continuous forward intent before engaging, so tapping
				// W briefly doesn't flicker the sprint key.
				forwardTicks++;
				if (forwardTicks < startDelayTicks.get()) {
					want = false;
					lastBlocker = "start delay (" + forwardTicks + "/" + startDelayTicks.get() + ")";
				}
			} else {
				forwardTicks = 0;
			}
			if (want) {
				sprintTicks++;
			}
			if (want != sprinting) {
				setSprint(mc, want);
				sprinting = want;
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled || !debugHud.get()) {
				return;
			}
			int w = 200;
			int h = 88;
			Ctx.fill(g, 4, 8, 4 + w, 8 + h, 0xB0081424);
			Ctx.outline(g, 4, 8, w, h, Theme.accent());
			Ctx.drawText(g, "Auto Sprint [debug]", 8, 11, Theme.accent());
			String[] lines = {
					"Sprinting: " + sprinting + "  Ticks: " + sprintTicks,
					"Blocked by: " + lastBlocker,
					"Hunger: " + hunger() + " (min " + hungerMinimum.get() + ")",
					"Mode: " + sprintMode.get() + "  StartDelay: " + startDelayTicks.get()
			};
			int ly = 22;
			for (String line : lines) {
				Ctx.drawText(g, line, 8, ly, 0xFFD6E6F2);
				ly += 10;
			}
		}
	}

	// =============================================================================
	// 18. Auto W-Tap
	// =============================================================================
	public static final class AutoWTap extends Module {
		private final Setting.DoubleSetting range = dbl("Range", 4.0, 1.0, 8.0, 0.5);
		private final Setting.IntSetting releaseTicks = int_("Release Ticks", 3, 1, 10);
		private final Setting.IntSetting cooldown = int_("Cooldown Ticks", 10, 1, 40);
		private final Setting.ChoiceSetting triggerMode = choice("Trigger Mode", "On Attack Key", "On Attack Key", "On Hit Confirmed", "Both");
		private final Setting.ChoiceSetting releaseMode = choice("Release Mode", "W And Sprint", "W And Sprint", "Sprint Only");
		private final Setting.IntSetting strengthPercent = int_("Strength Percent", 90, 10, 100);
		private final Setting.IntSetting maxAngle = int_("Max Angle Degrees", 40, 5, 120);
		private final Setting.BoolSetting requireForward = bool("Require Forward Held", true);
		private final Setting.IntSetting reengageDelayTicks = int_("Reengage Delay Ticks", 1, 0, 10);
		private final Setting.ChoiceSetting restoreSprintMode = choice("Restore Sprint Mode", "If Was Moving", "If Was Moving", "Only If Still Held");
		private final Setting.BoolSetting doubleTap = bool("Double Tap", false);
		private final Setting.BoolSetting requireSprinting = bool("Require Sprinting", false);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private int phase;
		private int timer;
		private boolean wasMoving;
		private boolean sprintWasHeld;
		private int prevHurtTime;
		private long taps;
		private int lastTapTick = -10000;
		private Entity tracked;
		private float trackedHealth = -1.0f;

		public AutoWTap() {
			super("Auto W-Tap", "Briefly releases W/sprint each time you land a hit (or attack) so sprint knockback resets, then re-engages; never forces keys you aren't holding.", Category.COMBAT);
		}

		@Override
		public void onDisable() {
			phase = 0;
			timer = 0;
			tracked = null;
			Minecraft mc = mc();
			if (mc != null && mc.options != null) {
				setKeyDown(mc.options.keySprint, false);
			}
		}

		private boolean attackKeyDown(Minecraft mc) {
			try {
				return isKeyDown(mc.options.keyAttack);
			} catch (Throwable t) {
				return false;
			}
		}

		private boolean forwardDown(Minecraft mc) {
			try {
				return isKeyDown(mc.options.keyUp);
			} catch (Throwable t) {
				return false;
			}
		}

		/** Detects a fresh hit on the tracked target by health drop or fresh hurtTime. */
		private boolean hitJustLanded(Entity target) {
			try {
				if (!(target instanceof LivingEntity living)) {
					return false;
				}
				float hp = living.getHealth();
				boolean dropped = trackedHealth >= 0.0f && hp < trackedHealth - 0.01f;
				// Fresh hurt: hurtTime jumped up this tick (a hit lands at 10 and counts down).
				boolean freshHurt = living.hurtTime > prevHurtTime && living.hurtTime >= 8;
				prevHurtTime = living.hurtTime;
				trackedHealth = hp;
				return dropped || freshHurt;
			} catch (Throwable t) {
				return false;
			}
		}

		private void releaseKeys(Minecraft mc) {
			try {
				setKeyDown(mc.options.keySprint, false);
				if (releaseMode.get().equals("W And Sprint")) {
					setKeyDown(mc.options.keyUp, false);
				}
			} catch (Throwable ignored) {
			}
		}

		private void reengageKeys(Minecraft mc) {
			try {
				if (releaseMode.get().equals("W And Sprint") && (forwardDown(mc) || wasMoving)) {
					setKeyDown(mc.options.keyUp, true);
				}
				boolean restoreSprint = restoreSprintMode.get().equals("Only If Still Held")
						? sprintWasHeld : (forwardDown(mc) || wasMoving);
				setKeyDown(mc.options.keySprint, restoreSprint);
			} catch (Throwable ignored) {
			}
		}

		private void beginTap(Minecraft mc) {
			wasMoving = forwardDown(mc);
			try {
				sprintWasHeld = isKeyDown(mc.options.keySprint);
			} catch (Throwable ignored) {
				sprintWasHeld = false;
			}
			releaseKeys(mc);
			taps++;
			try {
				lastTapTick = mc.player.tickCount;
			} catch (Throwable ignored) {
			}
			phase = 1;
			timer = releaseTicks.get();
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			switch (phase) {
				case 0 -> {
					Entity target = nearestTarget(range.get(), true, true, true);
					if (target == null || angleTo(target) > maxAngle.get()) {
						tracked = null;
						trackedHealth = -1.0f;
						return;
					}
					if (requireForward.get() && !forwardDown(mc)) {
						return;
					}
					if (tracked != target) {
						tracked = target;
						trackedHealth = target instanceof LivingEntity le ? le.getHealth() : -1.0f;
						try {
							prevHurtTime = target instanceof LivingEntity le2 ? le2.hurtTime : 0;
						} catch (Throwable ignored) {
							prevHurtTime = 0;
						}
					}
					boolean byKey = attackKeyDown(mc)
							&& attackStrength(0.5f) * 100.0f >= strengthPercent.get();
					boolean byHit = hitJustLanded(target);
					boolean go = switch (triggerMode.get()) {
						case "On Hit Confirmed" -> byHit;
						case "Both" -> byKey || byHit;
						default -> byKey;
					};
					if (requireSprinting.get()) {
						try {
							if (!mc.player.isSprinting()) {
								go = false;
							}
						} catch (Throwable ignored) {
						}
					}
					if (go) {
						beginTap(mc);
					}
				}
				case 1 -> {
					if (--timer <= 0) {
						phase = 3;
						timer = Math.max(0, reengageDelayTicks.get());
					}
				}
				case 3 -> {
					if (--timer <= 0) {
						reengageKeys(mc);
						phase = 2;
						timer = cooldown.get();
					}
				}
				case 2 -> {
					if (doubleTap.get() && attackKeyDown(mc)
							&& attackStrength(0.5f) * 100.0f >= strengthPercent.get()) {
						phase = 0; // chain straight into the next tap window
					} else if (--timer <= 0) {
						phase = 0;
					}
				}
				default -> phase = 0;
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled || !debugHud.get()) {
				return;
			}
			int w = 200;
			int h = 98;
			Ctx.fill(g, 4, 8, 4 + w, 8 + h, 0xB0081424);
			Ctx.outline(g, 4, 8, w, h, Theme.accent());
			Ctx.drawText(g, "Auto W-Tap [debug]", 8, 11, Theme.accent());
			String[] lines = {
					"Phase: " + phase + "  Timer: " + timer,
					"Target: " + (tracked != null ? displayName(tracked) : "-"),
					"Taps: " + taps + "  WasMoving: " + wasMoving,
					"Trigger: " + triggerMode.get() + "  Release: " + releaseMode.get(),
					"Restore sprint: " + restoreSprintMode.get(),
					"Last tap tick: " + lastTapTick
			};
			int ly = 22;
			for (String line : lines) {
				Ctx.drawText(g, line, 8, ly, 0xFFD6E6F2);
				ly += 10;
			}
		}
	}

	// =============================================================================
	// 19. Auto Crit
	// =============================================================================
	public static final class AutoCrit extends Module {
		private final Setting.DoubleSetting range = dbl("Range", 4.5, 1.0, 8.0, 0.25);
		private final Setting.BoolSetting autoJump = bool("Auto Jump To Crit Window", true);
		private final Setting.BoolSetting requireAttackKey = bool("Require Attack Key Held", true);
		private final Setting.IntSetting cooldownPercent = int_("Strength Percent", 90, 10, 100);
		private final Setting.DoubleSetting minFallSpeed = dbl("Min Fall Speed", 0.08, 0.0, 0.5, 0.01);
		private final Setting.ChoiceSetting targetMode = choice("Target Mode", "Crosshair First", "Crosshair First", "Nearest", "Best Angle");
		private final Setting.BoolSetting rotateToTarget = bool("Rotate To Target", true);
		private final Setting.DoubleSetting rotateSmoothness = dbl("Rotate Smoothness", 0.7, 0.05, 1.0, 0.05);
		private final Setting.IntSetting jumpStrengthPercent = int_("Jump Strength Percent", 60, 0, 100);
		private final Setting.IntSetting jumpCooldownTicks = int_("Jump Cooldown Ticks", 5, 0, 40);
		private final Setting.BoolSetting noJumpInWater = bool("Don't Jump In Water", true);
		private final Setting.BoolSetting requireHeadroom = bool("Require Headroom", true);
		private final Setting.BoolSetting playersOnly = bool("Players Only", false);
		private final Setting.DoubleSetting maxHeightDiff = dbl("Max Target Height Diff", 1.0, 0.0, 6.0, 0.25);
		private final Setting.BoolSetting requireLos = bool("Require Line Of Sight", false);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private int lastJumpTick = -1000;
		private long crits;
		private long jumps;
		private Entity currentTarget;
		private boolean fallingNow;
		private double velYNow;
		private float strengthPctNow;

		public AutoCrit() {
			super("Auto Crit", "Times attacks for the falling crit window (and hops to open it when grounded), with fall-speed gating, headroom/water/elytra safety and selectable target modes.", Category.COMBAT);
		}

		@Override
		public void onDisable() {
			currentTarget = null;
			fallingNow = false;
		}

		private boolean attackKeyDown(Minecraft mc) {
			try {
				return isKeyDown(mc.options.keyAttack);
			} catch (Throwable t) {
				return false;
			}
		}

		private boolean hasHeadroom(Minecraft mc) {
			try {
				BlockPos feet = BlockPos.containing(mc.player.getX(), mc.player.getY(), mc.player.getZ());
				return !isSolidBlock(feet.above()) || !isSolidBlock(feet.above().above());
			} catch (Throwable t) {
				return true;
			}
		}

		private boolean inWaterNow(Minecraft mc) {
			try {
				return mc.player.isInWater();
			} catch (Throwable t) {
				return false;
			}
		}

		private boolean cannotCritFlight(Minecraft mc) {
			try {
				if (mc.player.isFallFlying()) {
					return true;
				}
				for (var effect : activeEffects()) {
					if (effectName(effect).contains("levitation")) {
						return true;
					}
				}
				return false;
			} catch (Throwable t) {
				return false;
			}
		}

		private Entity pickTarget(Minecraft mc) {
			Entity cross = crosshairEntity();
			if (cross != null && cross != mc.player && cross.isAlive()
					&& distance(mc.player, cross) <= range.get()
					&& !targetMode.get().equals("Nearest")) {
				if (targetMode.get().equals("Crosshair First")) {
					return cross;
				}
			}
			if (targetMode.get().equals("Best Angle")) {
				Entity best = null;
				double bestAngle = Double.MAX_VALUE;
				for (Entity e : entitiesInRange(range.get())) {
					if (!(e instanceof LivingEntity) || e == mc.player || !e.isAlive()) {
						continue;
					}
					if (playersOnly.get() && !(e instanceof Player)) {
						continue;
					}
					if (e instanceof Player && PlayerData.isFriend(displayName(e))) {
						continue;
					}
					double ang = angleTo(e);
					if (ang < bestAngle) {
						bestAngle = ang;
						best = e;
					}
				}
				return best != null && bestAngle <= 60 ? best : null;
			}
			Entity near = nearestTarget(range.get(), true, !playersOnly.get(), true);
			if (near == null || angleTo(near) > 35) {
				return null;
			}
			return near;
		}

		private boolean canAutoJump(Minecraft mc) {
			if (!autoJump.get()) {
				return false;
			}
			if (!onGroundField(mc.player)) {
				return false;
			}
			if (mc.player.tickCount - lastJumpTick < jumpCooldownTicks.get()) {
				return false;
			}
			if (noJumpInWater.get() && inWaterNow(mc)) {
				return false;
			}
			if (requireHeadroom.get() && !hasHeadroom(mc)) {
				return false;
			}
			return attackStrength(0.5f) * 100.0f >= jumpStrengthPercent.get();
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			if (cannotCritFlight(mc)) {
				currentTarget = null;
				return;
			}
			Entity target = pickTarget(mc);
			currentTarget = target;
			if (target == null || !(target instanceof LivingEntity)) {
				return;
			}
			// Crits need downward motion onto the target: don't swing at targets above us.
			if (target.getY() > mc.player.getY() + maxHeightDiff.get()) {
				currentTarget = target;
				return;
			}
			if (requireAttackKey.get() && !attackKeyDown(mc)) {
				return;
			}
			if (requireLos.get()) {
				try {
					if (!hasLineOfSight(target)) {
						return;
					}
				} catch (Throwable ignored) {
				}
			}
			strengthPctNow = attackStrength(0.5f) * 100.0f;
			velYNow = mc.player.getDeltaMovement().y;
			fallingNow = !onGroundField(mc.player) && velYNow <= -minFallSpeed.get();
			if (fallingNow && attackStrength(0.5f) * 100.0f >= cooldownPercent.get()) {
				if (rotateToTarget.get()) {
					rotateToward(target.getEyePosition(), rotateSmoothness.get(), true);
				}
				attack(target);
				crits++;
			} else if (canAutoJump(mc)) {
				jump();
				lastJumpTick = mc.player.tickCount;
				jumps++;
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled || !debugHud.get()) {
				return;
			}
			Minecraft mc = mc();
			int w = 200;
			int h = 98;
			Ctx.fill(g, 4, 8, 4 + w, 8 + h, 0xB0081424);
			Ctx.outline(g, 4, 8, w, h, Theme.accent());
			Ctx.drawText(g, "Auto Crit [debug]", 8, 11, Theme.accent());
			String[] lines = {
					"Target: " + (currentTarget != null ? displayName(currentTarget) : "-"),
					"Falling: " + fallingNow + "  velY: " + Math.round(velYNow * 100.0) / 100.0,
					"Strength: " + Math.round(strengthPctNow) + "% (need " + cooldownPercent.get() + "%)",
					"Crits: " + crits + "  Jumps: " + jumps,
					"Mode: " + targetMode.get()
			};
			int ly = 22;
			for (String line : lines) {
				Ctx.drawText(g, line, 8, ly, 0xFFD6E6F2);
				ly += 10;
			}
		}
	}

	// =============================================================================
	// 20. Auto Shield Break
	// =============================================================================
	public static final class AutoShieldBreak extends Module {
		private final Setting.DoubleSetting range = dbl("Range", 4.0, 1.0, 8.0, 0.25);
		private final Setting.IntSetting revertTicks = int_("Revert After Ticks", 30, 5, 200);
		private final Setting.BoolSetting revert = bool("Restore Previous Weapon", true);
		private final Setting.IntSetting minTierScore = int_("Minimum Tier Score", 0, 0, 60);
		private final Setting.IntSetting strikeCooldownTicks = int_("Strike Cooldown Ticks", 12, 1, 100);
		private final Setting.IntSetting strengthPercent = int_("Strength Percent", 80, 10, 100);
		private final Setting.BoolSetting includeShieldMobs = bool("Include Shield Mobs", false);
		private final Setting.BoolSetting chaseTarget = bool("Chase Target", false);
		private final Setting.BoolSetting keepAxeAfterBreak = bool("Keep Axe After Break", false);
		private final Setting.IntSetting reengageCooldownTicks = int_("Reengage Cooldown Ticks", 20, 0, 200);
		private final Setting.BoolSetting notifyOnBreak = bool("Notify On Break", false);
		private final Setting.BoolSetting requireTargetMoving = bool("Require Target Moving", false);
		private final Setting.BoolSetting rotateToTarget = bool("Rotate To Target", true);
		private final Setting.BoolSetting dontInterruptEating = bool("Don't Interrupt Eating", true);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private int previousSlot = -1;
		private boolean engaged;
		private int engageTick = -10000;
		private int lastStrikeTick = -10000;
		private int lastBreakTick = -100000;
		private long strikes;
		private long breaks;
		private long engagements;
		private Entity currentTarget;
		private boolean targetShielded;

		public AutoShieldBreak() {
			super("Auto Shield Break", "Swaps to the best axe and keeps hitting a shield-blocking target until the shield actually drops, then restores your previous weapon.", Category.COMBAT);
		}

		@Override
		public void onDisable() {
			restorePrevious();
			engaged = false;
			currentTarget = null;
		}

		private Predicate<ItemStack> axePredicate() {
			return stack -> isAxe(stack) && tierScore(itemPath(stack)) >= minTierScore.get();
		}

		private boolean holdingAxe() {
			try {
				return axePredicate().test(mainHand());
			} catch (Throwable t) {
				return false;
			}
		}

		private void restorePrevious() {
			if (keepAxeAfterBreak.get()) {
				previousSlot = -1;
				engaged = false;
				return;
			}
			if (revert.get() && previousSlot >= 0) {
				try {
					selectHotbar(previousSlot);
				} catch (Throwable ignored) {
				}
			}
			previousSlot = -1;
			engaged = false;
		}

		private boolean isEatingOrDrinking() {
			try {
				ItemStack held = mainHand();
				if (isFood(held)) {
					return true;
				}
				String path = itemPath(held);
				return path.contains("potion") && !path.contains("splash") && !path.contains("lingering");
			} catch (Throwable t) {
				return false;
			}
		}

		private Entity findShieldedTarget(Minecraft mc) {
			Entity target = nearestTarget(range.get(), true, includeShieldMobs.get(), true);
			if (requireTargetMoving.get() && target != null) {
				try {
					Vec3 vel = target.getDeltaMovement();
					if (Math.hypot(vel.x, vel.z) < 0.01) {
						return null; // stationary shield-bearer: not worth the swap
					}
				} catch (Throwable ignored) {
				}
			}
			if (target != null && isBlockingWithShield(target)) {
				return target;
			}
			return null;
		}

		private boolean engageExpired(Minecraft mc) {
			return engaged && mc.player.tickCount - engageTick > revertTicks.get();
		}

		/** While engaged, walk at the target so the axe connects even if they backpedal. */
		private void steerChase(Minecraft mc, Entity target) {
			try {
				if (distance(mc.player, target) <= 2.2) {
					setKeyDown(mc.options.keyUp, false);
					setKeyDown(mc.options.keyLeft, false);
					setKeyDown(mc.options.keyRight, false);
					return;
				}
				setKeyDown(mc.options.keyUp, true);
				float desired = yawTo(mc.player.position(), target.position());
				float rel = wrapDegrees(desired - mc.player.getYRot());
				setKeyDown(mc.options.keyLeft, rel < -30.0f);
				setKeyDown(mc.options.keyRight, rel > 30.0f);
			} catch (Throwable ignored) {
			}
		}

		private void strike(Minecraft mc, Entity target) {
			if (rotateToTarget.get()) {
				rotateToward(target.getEyePosition(), 0.9, true);
			}
			attack(target);
			strikes++;
			lastStrikeTick = mc.player.tickCount;
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			Entity target = findShieldedTarget(mc);
			currentTarget = target;
			targetShielded = target != null;

			// Shield dropped (or target died/left) while engaged: success, revert now.
			if (engaged && target == null) {
				breaks++;
				if (notifyOnBreak.get()) {
					Notifications.push("Auto Shield Break: shield down");
				}
				lastBreakTick = mc.player.tickCount;
				restorePrevious();
				return;
			}
			if (!engaged && mc.player.tickCount - lastBreakTick < reengageCooldownTicks.get()) {
				return; // rest briefly after a break instead of instantly re-engaging the same shield
			}
			if (engageExpired(mc)) {
				restorePrevious();
				return;
			}
			if (target == null) {
				return;
			}
			if (!holdingAxe()) {
				if (dontInterruptEating.get() && isEatingOrDrinking()) {
					return;
				}
				if (!engaged) {
					previousSlot = selectedHotbarIndex();
					engageTick = mc.player.tickCount;
					engaged = true;
					engagements++;
				}
				if (!equipBest(axePredicate())) {
					previousSlot = -1;
					engaged = false;
					return;
				}
			}
			if (chaseTarget.get() && engaged) {
				steerChase(mc, target);
			}
			if (mc.player.tickCount - lastStrikeTick < strikeCooldownTicks.get()) {
				return;
			}
			if (attackStrength(0.5f) * 100.0f >= strengthPercent.get()) {
				strike(mc, target);
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled || !debugHud.get()) {
				return;
			}
			int w = 200;
			int h = 98;
			Ctx.fill(g, 4, 8, 4 + w, 8 + h, 0xB0081424);
			Ctx.outline(g, 4, 8, w, h, Theme.accent());
			Ctx.drawText(g, "Auto Shield Break [debug]", 8, 11, Theme.accent());
			String[] lines = {
					"Target: " + (currentTarget != null ? displayName(currentTarget) : "-"),
					"Shielded: " + targetShielded + "  Engaged: " + engaged,
					"Holding axe: " + holdingAxe(),
					"Strikes: " + strikes + "  Breaks: " + breaks + "  Engagements: " + engagements,
					"Chase: " + chaseTarget.get() + "  Engaged: " + engaged
						+ "  Age: " + (engaged && mc() != null && mc().player != null ? mc().player.tickCount - engageTick : 0)
			};
			int ly = 22;
			for (String line : lines) {
				Ctx.drawText(g, line, 8, ly, 0xFFD6E6F2);
				ly += 10;
			}
		}
	}

	// =============================================================================
	// 21. Trigger Bot
	// =============================================================================
	public static final class TriggerBot extends Module {
		private final Setting.DoubleSetting range = dbl("Range", 4.0, 1.0, 8.0, 0.25);
		private final Setting.IntSetting strengthPercent = int_("Strength Percent", 95, 10, 100);
		private final Setting.BoolSetting playersOnly = bool("Players Only", false);
		private final Setting.BoolSetting requireAttackKey = bool("Require Attack Key", false);
		private final Setting.BoolSetting requireLos = bool("Require Line Of Sight", false);
		private final Setting.ChoiceSetting targetMode = choice("Target Mode", "Crosshair Only", "Crosshair Only", "Crosshair Priority");
		private final Setting.IntSetting fovDegrees = int_("FOV Degrees", 30, 1, 120);
		private final Setting.ChoiceSetting weaponFilter = choice("Weapon Filter", "Any", "Any", "Weapons Only", "No Tools");
		private final Setting.BoolSetting ignorePassiveMobs = bool("Ignore Passive Mobs", false);
		private final Setting.IntSetting minIntervalMs = int_("Min Interval Ms", 50, 0, 500);
		private final Setting.BoolSetting snapToTarget = bool("Snap To Target", false);
		private final Setting.BoolSetting hitMarker = bool("Hit Marker", true);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private long swings;
		private long hits;
		private Entity lastSwingTarget;
		private float healthBeforeSwing = -1.0f;
		private long lastAttackAt;
		private Entity currentTarget;
		private String lastBlockReason = "-";
		private int hitMarkerTicks;

		public TriggerBot() {
			super("Trigger Bot", "Attacks automatically when the crosshair (or nearest in-FOV target) is valid and the swing is charged; weapon/passive filters and hit confirmation included.", Category.COMBAT);
		}

		@Override
		public void onDisable() {
			currentTarget = null;
			lastSwingTarget = null;
		}

		private boolean weaponAllowed() {
			try {
				ItemStack held = mainHand();
				return switch (weaponFilter.get()) {
					case "Weapons Only" -> isSword(held) || isAxe(held) || isMace(held);
					case "No Tools" -> {
						String path = itemPath(held);
						yield !(path.contains("pickaxe") || path.contains("shovel") || path.contains("hoe"));
					}
					default -> true;
				};
			} catch (Throwable t) {
				return true;
			}
		}

		private boolean targetAllowed(Minecraft mc, Entity target) {
			if (target == null || target == mc.player || !target.isAlive()) {
				lastBlockReason = "no target";
				return false;
			}
			if (playersOnly.get() && !(target instanceof Player)) {
				lastBlockReason = "not a player";
				return false;
			}
			if (target instanceof Player && PlayerData.isFriend(displayName(target))) {
				lastBlockReason = "friend";
				return false;
			}
			if (ignorePassiveMobs.get() && target instanceof LivingEntity && !isHostile(target) && !(target instanceof Player)) {
				lastBlockReason = "passive mob";
				return false;
			}
			if (distance(mc.player, target) > range.get()) {
				lastBlockReason = "out of range";
				return false;
			}
			if (requireLos.get()) {
				try {
					if (!hasLineOfSight(target)) {
						lastBlockReason = "no line of sight";
						return false;
					}
				} catch (Throwable ignored) {
				}
			}
			lastBlockReason = "-";
			return true;
		}

		private Entity pickTarget(Minecraft mc) {
			Entity cross = crosshairEntity();
			if (targetAllowed(mc, cross)) {
				return cross;
			}
			if (!targetMode.get().equals("Crosshair Priority")) {
				return null;
			}
			Entity best = null;
			double bestAngle = fovDegrees.get();
			for (Entity e : entitiesInRange(range.get())) {
				if (!(e instanceof LivingEntity)) {
					continue;
				}
				double ang = angleTo(e);
				if (ang < bestAngle && targetAllowed(mc, e)) {
					bestAngle = ang;
					best = e;
				}
			}
			return best;
		}

		private void verifySwing() {
			if (lastSwingTarget == null) {
				return;
			}
			try {
				if (lastSwingTarget instanceof LivingEntity living
						&& (living.hurtTime > 0 || (healthBeforeSwing >= 0 && living.getHealth() < healthBeforeSwing - 0.01f))) {
					hits++;
				}
			} catch (Throwable ignored) {
			}
			lastSwingTarget = null;
			healthBeforeSwing = -1.0f;
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			verifySwing();
			if (hitMarkerTicks > 0) {
				hitMarkerTicks--;
			}
			if (requireAttackKey.get()) {
				try {
					if (!isKeyDown(mc.options.keyAttack)) {
						lastBlockReason = "attack key not held";
						currentTarget = null;
						return;
					}
				} catch (Throwable ignored) {
				}
			}
			if (!weaponAllowed()) {
				lastBlockReason = "weapon filter";
				currentTarget = null;
				return;
			}
			Entity target = pickTarget(mc);
			currentTarget = target;
			if (target == null) {
				return;
			}
			long now = System.currentTimeMillis();
			if (now - lastAttackAt < minIntervalMs.get()) {
				lastBlockReason = "interval gate";
				return;
			}
			if (attackStrength(0.5f) * 100.0f < strengthPercent.get()) {
				lastBlockReason = "charging (" + Math.round(attackStrength(0.5f) * 100.0f) + "%)";
				return;
			}
			if (snapToTarget.get()) {
				rotateToward(target.getEyePosition(), 1.0, true);
			}
			try {
				healthBeforeSwing = target instanceof LivingEntity le ? le.getHealth() : -1.0f;
			} catch (Throwable ignored) {
				healthBeforeSwing = -1.0f;
			}
			lastSwingTarget = target;
			lastAttackAt = now;
			swings++;
			if (hitMarker.get()) {
				hitMarkerTicks = 5;
			}
			attack(target);
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled) {
				return;
			}
			if (hitMarker.get() && hitMarkerTicks > 0) {
				int cx = g.guiWidth() / 2;
				int cy = g.guiHeight() / 2;
				int c = 0xFFFF5555;
				Ctx.fill(g, cx - 6, cy - 1, cx - 3, cy, c);
				Ctx.fill(g, cx + 3, cy - 1, cx + 6, cy, c);
				Ctx.fill(g, cx - 1, cy - 6, cx, cy - 3, c);
				Ctx.fill(g, cx - 1, cy + 3, cx, cy + 6, c);
			}
			if (!debugHud.get()) {
				return;
			}
			int w = 200;
			int h = 98;
			Ctx.fill(g, 4, 8, 4 + w, 8 + h, 0xB0081424);
			Ctx.outline(g, 4, 8, w, h, Theme.accent());
			Ctx.drawText(g, "Trigger Bot [debug]", 8, 11, Theme.accent());
			String[] lines = {
					"Target: " + (currentTarget != null ? displayName(currentTarget) : "-"),
					"Blocked: " + lastBlockReason,
					"Swings: " + swings + "  Hits: " + hits,
					"Mode: " + targetMode.get() + "  Filter: " + weaponFilter.get()
			};
			int ly = 22;
			for (String line : lines) {
				Ctx.drawText(g, line, 8, ly, 0xFFD6E6F2);
				ly += 10;
			}
		}
	}

	// =============================================================================
	// 22. Aim Assist
	// =============================================================================
	public static final class AimAssist extends Module {
		private final Setting.DoubleSetting range = dbl("Range", 6.0, 1.0, 16.0, 0.5);
		private final Setting.IntSetting fov = int_("FOV Degrees", 35, 5, 120);
		private final Setting.DoubleSetting smoothness = dbl("Smoothness", 0.35, 0.05, 1.0, 0.05);
		private final Setting.BoolSetting onlyAttacking = bool("Only While Attacking", true);
		private final Setting.BoolSetting includeMobs = bool("Include Mobs", false);
		private final Setting.DoubleSetting aimHeight = dbl("Aim Height (0-1)", 0.75, 0.0, 1.0, 0.05);
		private final Setting.BoolSetting predictMovement = bool("Predict Movement", true);
		private final Setting.DoubleSetting predictionFactor = dbl("Prediction Factor", 1.0, 0.0, 3.0, 0.1);
		private final Setting.BoolSetting stickyTarget = bool("Sticky Target", true);
		private final Setting.BoolSetting distanceFalloff = bool("Distance Falloff", false);
		private final Setting.DoubleSetting maxTurnPerTick = dbl("Max Turn Per Tick", 180.0, 1.0, 180.0, 1.0);
		private final Setting.BoolSetting ignoreInvisible = bool("Ignore Invisible", false);
		private final Setting.BoolSetting verticalAssist = bool("Vertical Assist", true);
		private final Setting.BoolSetting requireLos = bool("Require Line Of Sight", false);
		private final Setting.IntSetting snapAngle = int_("Snap Angle", 5, 0, 45);
		private final Setting.ChoiceSetting smoothCurve = choice("Smoothness Curve", "Linear", "Linear", "Quadratic");
		private final Setting.BoolSetting weaponsOnly = bool("Weapons Only Targets", false);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private Entity locked;
		private long assistTicks;
		private long targetSwitches;
		private double lastAngle = -1.0;
		private double lastEffectiveSmoothness;

		public AimAssist() {
			super("Aim Assist", "Gently pulls your aim toward the best-angle target inside your FOV while you attack; sticky locking, movement prediction and a hard per-tick turn cap keep it feeling human.", Category.COMBAT);
		}

		@Override
		public void onDisable() {
			locked = null;
			lastAngle = -1.0;
		}

		private boolean targetOk(Entity e) {
			if (!(e instanceof LivingEntity) || !e.isAlive()) {
				return false;
			}
			if (!includeMobs.get() && !(e instanceof Player)) {
				return false;
			}
			if (e instanceof Player && PlayerData.isFriend(displayName(e))) {
				return false;
			}
			if (ignoreInvisible.get() && e.isInvisible()) {
				return false;
			}
			if (weaponsOnly.get() && e instanceof Player player) {
				try {
					ItemStack held = player.getMainHandItem();
					if (!(isSword(held) || isAxe(held) || isMace(held))) {
						return false;
					}
				} catch (Throwable ignored) {
				}
			}
			return true;
		}

		private Entity pickTarget(Minecraft mc) {
			// Sticky: keep assisting the locked target while it stays valid and in FOV.
			if (stickyTarget.get() && locked != null && targetOk(locked) && locked.isAlive()) {
				try {
					if (distance(mc.player, locked) <= range.get() && angleTo(locked) <= fov.get()) {
						return locked;
					}
				} catch (Throwable ignored) {
				}
				locked = null;
			}
			Entity best = null;
			double bestAngle = fov.get();
			for (Entity e : entitiesInRange(range.get())) {
				if (!targetOk(e)) {
					continue;
				}
				if (requireLos.get()) {
					try {
						if (!hasLineOfSight(e)) {
							continue;
						}
					} catch (Throwable ignored) {
					}
				}
				double ang = angleTo(e);
				if (ang < bestAngle) {
					bestAngle = ang;
					best = e;
				}
			}
			if (best != null && best != locked) {
				targetSwitches++;
			}
			locked = best;
			return best;
		}

		private Vec3 aimPoint(Minecraft mc, Entity e) {
			Vec3 pos = e.position();
			if (predictMovement.get()) {
				try {
					double dist = distance(mc.player, e);
					double lead = Math.min(8.0, dist) * 0.35 * predictionFactor.get();
					pos = pos.add(e.getDeltaMovement().scale(lead));
				} catch (Throwable ignored) {
				}
			}
			double aimY = pos.y + e.getBbHeight() * aimHeight.get();
			return new Vec3(pos.x, aimY, pos.z);
		}

		private double effectiveSmoothness(Minecraft mc, Entity e) {
			double base = smoothness.get();
			if (smoothCurve.get().equals("Quadratic")) {
				base = base * base; // gentler far from the target, firmer up close
			}
			if (distanceFalloff.get()) {
				try {
					double frac = Math.min(1.0, distance(mc.player, e) / Math.max(0.1, range.get()));
					base *= (1.0 - frac * 0.6);
				} catch (Throwable ignored) {
				}
			}
			lastEffectiveSmoothness = base;
			return base;
		}

		/** Smooth step toward {@code aim} capped at Max Turn Per Tick degrees; returns remaining angle. */
		private double stepToward(Minecraft mc, Vec3 aim, double smoothing) {
			var player = mc.player;
			Vec3 eye = player.getEyePosition();
			float wantYaw = yawTo(eye, aim);
			float wantPitch = Math.max(-90.0f, Math.min(90.0f, pitchTo(eye, aim)));
			float dy = wrapDegrees(wantYaw - player.getYRot());
			float dp = verticalAssist.get() ? wantPitch - player.getXRot() : 0.0f;
			double cap = Math.max(0.1, maxTurnPerTick.get());
			float moveYaw = (float) Math.max(-cap, Math.min(cap, dy * smoothing));
			float movePitch = (float) Math.max(-cap, Math.min(cap, dp * smoothing));
			player.setYRot(player.getYRot() + moveYaw);
			player.setXRot(Math.max(-90.0f, Math.min(90.0f, player.getXRot() + movePitch)));
			return Math.max(Math.abs(wrapDegrees(wantYaw - player.getYRot())),
					Math.abs(wantPitch - player.getXRot()));
		}

		private boolean attackingNow(Minecraft mc) {
			try {
				return isKeyDown(mc.options.keyAttack) || isKeyDown(mc.options.keyUse);
			} catch (Throwable t) {
				return false;
			}
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			if (onlyAttacking.get() && !attackingNow(mc)) {
				lastAngle = -1.0;
				return;
			}
			Entity target = pickTarget(mc);
			if (target == null) {
				lastAngle = -1.0;
				return;
			}
			try {
				lastAngle = angleTo(target);
			} catch (Throwable ignored) {
				lastAngle = -1.0;
			}
			double effSmooth = effectiveSmoothness(mc, target);
			if (snapAngle.get() > 0 && lastAngle >= 0 && lastAngle <= snapAngle.get()) {
				effSmooth = 1.0; // already nearly on target: snap the last degrees shut
			}
			lastAngle = stepToward(mc, aimPoint(mc, target), effSmooth);
			assistTicks++;
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled || !debugHud.get()) {
				return;
			}
			int w = 200;
			int h = 98;
			Ctx.fill(g, 4, 8, 4 + w, 8 + h, 0xB0081424);
			Ctx.outline(g, 4, 8, w, h, Theme.accent());
			Ctx.drawText(g, "Aim Assist [debug]", 8, 11, Theme.accent());
			String[] lines = {
					"Locked: " + (locked != null ? displayName(locked) : "-"),
					"Remaining angle: " + Math.round(lastAngle * 10) / 10.0 + "deg",
					"Effective smooth: " + Math.round(lastEffectiveSmoothness * 100.0) / 100.0,
					"Assist ticks: " + assistTicks,
					"Cap: " + maxTurnPerTick.get() + "deg/t  Sticky: " + stickyTarget.get(),
					"Weapons only: " + weaponsOnly.get() + "  LOS: " + requireLos.get(),
					"Switches: " + targetSwitches
			};
			int ly = 22;
			for (String line : lines) {
				Ctx.drawText(g, line, 8, ly, 0xFFD6E6F2);
				ly += 10;
			}
		}
	}

	// =============================================================================
	// 23. Target HUD
	// =============================================================================
	public static final class TargetHUD extends Module {
		private final Setting.BoolSetting showHealth = bool("Show Health", true);
		private final Setting.BoolSetting showDistance = bool("Show Distance", true);
		private final Setting.IntSetting barWidth = int_("Bar Width", 90, 40, 220);
		private final Setting.ChoiceSetting position = choice("Position", "Top Right", "Top Right", "Below Crosshair", "Top Left");
		private final Setting.BoolSetting showName = bool("Show Name", true);
		private final Setting.BoolSetting showAbsorption = bool("Show Absorption", true);
		private final Setting.BoolSetting showHeldItem = bool("Show Held Item", false);
		private final Setting.BoolSetting showAngle = bool("Show Angle", false);
		private final Setting.BoolSetting fadeOut = bool("Fade Out", true);
		private final Setting.IntSetting fadeDelayTicks = int_("Fade Delay Ticks", 20, 0, 100);
		private final Setting.IntSetting barHeight = int_("Bar Height", 6, 2, 14);
		private final Setting.BoolSetting showBorder = bool("Show Border", true);
		private final Setting.BoolSetting decimalHealth = bool("Decimal Health", false);
		private final Setting.BoolSetting showArmor = bool("Show Armor Value", false);

		private String cachedName = "";
		private String cachedHeldItem = "";
		private float cachedHealth;
		private float cachedMaxHealth = 1.0f;
		private float cachedAbsorption;
		private int cachedArmor;
		private double cachedDistance;
		private double cachedAngle;
		private boolean hasCached;
		private int alpha = 255;
		private int sinceTargetTicks;
		private int hurtFlashTicks;

		public TargetHUD() {
			super("Target HUD", "Shows the current target's name, health and absorption bars, held item, distance and angle; fades away smoothly and flashes on hit.", Category.COMBAT);
		}

		private Entity currentTarget(Minecraft mc) {
			Entity cross = crosshairEntity();
			if (cross != null && cross != mc.player && cross.isAlive() && distance(mc.player, cross) <= 16) {
				return cross;
			}
			Entity aura = KillAura.lastTarget;
			if (aura != null && aura.isAlive() && aura != mc.player) {
				return aura;
			}
			Entity near = nearestTarget(10, true, true, false);
			return near != null && angleTo(near) < 50 ? near : null;
		}

		private static String prettyItem(String path) {
			if (path == null || path.isEmpty()) {
				return "-";
			}
			return path.replace('_', ' ');
		}

		@Override
		public void onTick(Minecraft mc) {
			hasCached = false;
			if (!ready(mc)) {
				fadeStep(false);
				return;
			}
			Entity target = currentTarget(mc);
			if (target == null || !(target instanceof LivingEntity living)) {
				fadeStep(false);
				return;
			}
			cachedName = displayName(target);
			cachedHealth = living.getHealth();
			cachedMaxHealth = living.getMaxHealth();
			cachedAbsorption = living.getAbsorptionAmount();
			try {
				cachedArmor = living.getArmorValue();
			} catch (Throwable ignored) {
				cachedArmor = 0;
			}
			cachedDistance = distance(mc.player, target);
			try {
				cachedAngle = angleTo(target);
			} catch (Throwable ignored) {
				cachedAngle = -1.0;
			}
			try {
				cachedHeldItem = target instanceof Player player ? prettyItem(itemPath(player.getMainHandItem())) : "-";
			} catch (Throwable ignored) {
				cachedHeldItem = "-";
			}
			if (living.hurtTime > 0) {
				hurtFlashTicks = 6;
			} else if (hurtFlashTicks > 0) {
				hurtFlashTicks--;
			}
			hasCached = true;
			fadeStep(true);
		}

		private void fadeStep(boolean hasTargetNow) {
			if (hasTargetNow) {
				sinceTargetTicks = 0;
				alpha = Math.min(255, alpha + 30);
				return;
			}
			sinceTargetTicks++;
			if (!fadeOut.get()) {
				alpha = 0;
				return;
			}
			if (sinceTargetTicks > fadeDelayTicks.get()) {
				alpha = Math.max(0, alpha - 12);
			}
		}

		private int fadeColor(int argb) {
			return Ctx.withAlpha(argb, alpha);
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null) {
				return;
			}
			if (!hasCached || alpha <= 8) {
				return;
			}
			int w = barWidth.get();
			int x;
			int y;
			switch (position.get()) {
				case "Below Crosshair" -> {
					x = graphics.guiWidth() / 2 - w / 2;
					y = graphics.guiHeight() / 2 + 24;
				}
				case "Top Left" -> {
					x = 8;
					y = 30;
				}
				default -> {
					x = graphics.guiWidth() - w - 16;
					y = 30;
				}
			}
			int lines = 1;
			if (showHealth.get()) {
				lines++;
			}
			if (showAbsorption.get() && cachedAbsorption > 0.0f) {
				lines++;
			}
			if (showArmor.get() && cachedArmor > 0) {
				lines++;
			}
			if (showHeldItem.get()) {
				lines++;
			}
			if (showDistance.get() || showAngle.get()) {
				lines++;
			}
			int h = lines * 10 + 6;
			int border = hurtFlashTicks > 0 ? 0xFFFF4444 : ThemeAccent();
			Ctx.fill(graphics, x - 4, y - 4, x + w + 4, y + h + 4, fadeColor(0xB0101016));
			if (showBorder.get()) {
				Ctx.outline(graphics, x - 4, y - 4, w + 8, h + 8, fadeColor(border));
			}
			int line = y;
			if (showName.get()) {
				Ctx.drawText(graphics, cachedName, x, line, fadeColor(0xFFFFFFFF));
				line += 10;
			}
			if (showHealth.get()) {
				float frac = Math.max(0, Math.min(1, cachedHealth / Math.max(1.0f, cachedMaxHealth)));
				int bh = Math.max(2, barHeight.get());
				Ctx.fill(graphics, x, line, x + w, line + bh, fadeColor(0xFF333340));
				int color = frac > 0.5f ? 0xFF44DD66 : frac > 0.25f ? 0xFFFFAA22 : 0xFFFF3344;
				Ctx.fill(graphics, x, line, x + (int) (w * frac), line + bh, fadeColor(color));
				String hp = decimalHealth.get()
						? (Math.round(cachedHealth * 10) / 10.0) + " / " + (Math.round(cachedMaxHealth * 10) / 10.0)
						: Math.round(cachedHealth) + " / " + Math.round(cachedMaxHealth);
				Ctx.drawCenteredText(graphics, hp, x + w / 2, line - 1, fadeColor(0xFFFFFFFF));
				line += bh + 3;
			}
			if (showAbsorption.get() && cachedAbsorption > 0.0f) {
				float afrac = Math.max(0, Math.min(1, cachedAbsorption / 20.0f));
				int bh = 4;
				Ctx.fill(graphics, x, line, x + w, line + bh, fadeColor(0xFF333340));
				Ctx.fill(graphics, x, line, x + (int) (w * afrac), line + bh, fadeColor(0xFFFFCC44));
				line += bh + 3;
			}
			if (showArmor.get() && cachedArmor > 0) {
				Ctx.drawText(graphics, "Armor: " + cachedArmor, x, line, fadeColor(0xFFAAAAAA));
				line += 10;
			}
			if (showHeldItem.get()) {
				Ctx.drawText(graphics, cachedHeldItem, x, line, fadeColor(0xFFAAAAAA));
				line += 10;
			}
			StringBuilder tail = new StringBuilder();
			if (showDistance.get()) {
				tail.append(formatDistance(cachedDistance)).append("m");
			}
			if (showAngle.get()) {
				if (tail.length() > 0) {
					tail.append("  ");
				}
				tail.append(Math.round(cachedAngle)).append("\u00B0");
			}
			if (tail.length() > 0) {
				Ctx.drawText(graphics, tail.toString(), x, line, fadeColor(0xFFAAAAAA));
			}
		}

		private int ThemeAccent() {
			return com.prestige.core.Theme.accent();
		}
	}

	// =============================================================================
	// 24. Kill Aura
	// =============================================================================
	public static final class KillAura extends Module {
		public static Entity lastTarget;

		private final Setting.DoubleSetting range = dbl("Range", 3.2, 1.0, 6.0, 0.1);
		private final Setting.IntSetting fov = int_("FOV Degrees", 90, 10, 360);
		private final Setting.ChoiceSetting rotation = choice("Rotation", "Smooth", "Smooth", "Snap", "None");
		private final Setting.DoubleSetting smoothness = dbl("Smoothness", 0.5, 0.05, 1.0, 0.05);
		private final Setting.IntSetting strengthPercent = int_("Strength Percent", 95, 10, 100);
		private final Setting.BoolSetting multi = bool("Multi Aura", false);
		private final Setting.BoolSetting playersOnly = bool("Players Only", true);
		private final Setting.BoolSetting requireLos = bool("Require Line Of Sight", true);
		private final Setting.BoolSetting skipFriends = bool("Skip Friends", true);
		private final Setting.ChoiceSetting priority = choice("Target Priority", "Nearest", "Nearest", "Lowest Health", "Crosshair First");
		private final Setting.IntSetting switchDelayTicks = int_("Switch Delay Ticks", 40, 1, 200);
		private final Setting.IntSetting minIntervalMs = int_("Min Interval Ms", 250, 0, 1000);
		private final Setting.DoubleSetting aimHeight = dbl("Aim Height (0-1)", 0.75, 0.0, 1.0, 0.05);
		private final Setting.BoolSetting predictMovement = bool("Predict Movement", true);
		private final Setting.BoolSetting weaponsOnly = bool("Weapons Only", false);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private int switchTimer;
		private int switchIndex;
		private long lastAttackAt;
		private long swings;
		private long hits;
		private float healthBeforeSwing = -1.0f;
		private int candidateCount;

		public KillAura() {
			super("Kill Aura", "Attacks the best target in range/FOV with rotation assist (multi-target optional), sticky switching, priority modes and hit tracking. Authorized testing only.", Category.COMBAT);
		}

		@Override
		public void onDisable() {
			lastTarget = null;
		}

		private boolean weaponAllowed() {
			if (!weaponsOnly.get()) {
				return true;
			}
			try {
				ItemStack held = mainHand();
				return isSword(held) || isAxe(held) || isMace(held);
				} catch (Throwable t) {
				return true;
			}
	}

		private Vec3 aimPoint(Minecraft mc, Entity e) {
			Vec3 pos = e.position();
			if (predictMovement.get()) {
				try {
					double lead = Math.min(6.0, distance(mc.player, e)) * 0.3;
					pos = pos.add(e.getDeltaMovement().scale(lead));
				} catch (Throwable ignored) {
				}
			}
			double y = pos.y + e.getBbHeight() * aimHeight.get();
			return new Vec3(pos.x, y, pos.z);
		}

		private List<Entity> collectCandidates(Minecraft mc) {
			List<Entity> candidates = new ArrayList<>();
			for (Entity e : entitiesInRange(range.get())) {
				if (!(e instanceof LivingEntity)) {
					continue;
				}
				if (playersOnly.get() && !(e instanceof Player)) {
					continue;
				}
				if (skipFriends.get() && e instanceof Player && PlayerData.isFriend(displayName(e))) {
					continue;
				}
				if (fov.get() < 360 && angleTo(e) > fov.get()) {
					continue;
				}
				if (requireLos.get() && !hasLineOfSight(e)) {
					continue;
				}
				candidates.add(e);
			}
			switch (priority.get()) {
				case "Lowest Health" -> candidates.sort(java.util.Comparator.comparingDouble(
						e -> e instanceof LivingEntity le ? le.getHealth() : Double.MAX_VALUE));
				case "Crosshair First" -> candidates.sort((a, b) -> {
					Entity cross = crosshairEntity();
					if (a == cross && b != cross) {
						return -1;
					}
					if (b == cross && a != cross) {
						return 1;
					}
					return Double.compare(distance(mc.player, a), distance(mc.player, b));
				});
				default -> candidates.sort(java.util.Comparator.comparingDouble(
						e -> distance(mc.player, e)));
			}
			return candidates;
		}

		private void verifySwing() {
			if (lastTarget == null || healthBeforeSwing < 0) {
				return;
			}
			try {
				if (lastTarget instanceof LivingEntity living
						&& (living.hurtTime > 0 || living.getHealth() < healthBeforeSwing - 0.01f)) {
					hits++;
				}
			} catch (Throwable ignored) {
			}
			healthBeforeSwing = -1.0f;
		}

		private boolean intervalOk() {
			return System.currentTimeMillis() - lastAttackAt >= minIntervalMs.get();
		}

		private void swingAt(Minecraft mc, Entity target) {
			try {
				healthBeforeSwing = target instanceof LivingEntity le ? le.getHealth() : -1.0f;
			} catch (Throwable ignored) {
				healthBeforeSwing = -1.0f;
			}
			lastAttackAt = System.currentTimeMillis();
			swings++;
			attack(target);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			verifySwing();
			if (!weaponAllowed()) {
				lastTarget = null;
				candidateCount = 0;
				return;
			}
			List<Entity> candidates = collectCandidates(mc);
			candidateCount = candidates.size();
			if (candidates.isEmpty()) {
				lastTarget = null;
				return;
			}
			if (multi.get()) {
				lastTarget = candidates.get(0);
				rotateFor(mc, candidates.get(0));
				if (attackStrength(0.5f) * 100.0f >= strengthPercent.get() && intervalOk()) {
					for (Entity e : candidates) {
						swingAt(mc, e);
					}
				}
				return;
			}
			if (switchTimer > 0) {
				switchTimer--;
			}
			Entity target;
			if (lastTarget == null || !candidates.contains(lastTarget)
					|| (lastTarget instanceof LivingEntity living && living.getHealth() <= 0)) {
				switchIndex = (switchIndex + 1) % candidates.size();
				target = candidates.get(switchIndex);
				switchTimer = switchDelayTicks.get();
			} else if (switchTimer <= 0) {
				// Sticky timeout: move to the next candidate in priority order.
				int idx = candidates.indexOf(lastTarget);
				target = candidates.get((idx + 1) % candidates.size());
				switchTimer = switchDelayTicks.get();
			} else {
				target = lastTarget;
			}
			lastTarget = target;
			rotateFor(mc, target);
			if (attackStrength(0.5f) * 100.0f >= strengthPercent.get() && intervalOk()) {
				swingAt(mc, target);
			}
		}

		private void rotateFor(Minecraft mc, Entity target) {
			switch (rotation.get()) {
				case "Snap" -> rotateToward(aimPoint(mc, target), 1.0, true);
				case "None" -> {
				}
				default -> rotateToward(aimPoint(mc, target), smoothness.get(), true);
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled || !debugHud.get()) {
				return;
			}
			int w = 200;
			int h = 88;
			Ctx.fill(g, 4, 8, 4 + w, 8 + h, 0xB0081424);
			Ctx.outline(g, 4, 8, w, h, Theme.accent());
			Ctx.drawText(g, "Kill Aura [debug]", 8, 11, Theme.accent());
			String[] lines = {
					"Target: " + (lastTarget != null ? displayName(lastTarget) : "-"),
					"Candidates: " + candidateCount + "  Multi: " + multi.get(),
					"Swings: " + swings + "  Hits: " + hits,
					"Priority: " + priority.get() + "  Switch: " + switchTimer
			};
			int ly = 22;
			for (String line : lines) {
				Ctx.drawText(g, line, 8, ly, 0xFFD6E6F2);
				ly += 10;
			}
		}
	}

	// =============================================================================
	// 25. Surround
	// =============================================================================
	public static final class Surround extends Module {
		private final Setting.ChoiceSetting block = choice("Block", "Obsidian", "Obsidian", "Crying Obsidian", "Bedrock", "Cobblestone");
		private final Setting.IntSetting delay = int_("Delay Ticks", 3, 0, 20);
		private final Setting.BoolSetting secondLayer = bool("Second Layer", false);
		private final Setting.BoolSetting rotate = bool("Rotate", true);
		private final Setting.BoolSetting includeCorners = bool("Include Corners", false);
		private final Setting.BoolSetting floorFill = bool("Fill Floor Below", true);
		private final Setting.BoolSetting pauseWhileMoving = bool("Pause While Moving", false);
		private final Setting.BoolSetting notifyComplete = bool("Notify When Complete", false);
		private final Setting.BoolSetting onlyNearEnemy = bool("Only When Enemy Near", false);
		private final Setting.DoubleSetting enemyRange = dbl("Enemy Range", 10.0, 3.0, 24.0, 0.5);
		private final Setting.BoolSetting restoreSlot = bool("Restore Slot When Complete", true);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private int timer;
		private int prevSlot = -1;
		private boolean swappedByUs;
		private long blocksPlaced;
		private int shellFilled;
		private int shellTotal;
		private long lastNotifyAt;
		private String lastCell = "-";

		public Surround() {
			super("Surround", "Automatically places blast-resistant blocks around your feet (optional second layer and corners), nearest gap first, optionally only when an enemy is close.", Category.COMBAT);
		}

		@Override
		public void onDisable() {
			restorePrevSlot();
			timer = 0;
		}

		private Predicate<ItemStack> blockPredicate() {
			return switch (block.get()) {
				case "Crying Obsidian" -> stack -> itemPath(stack).equals("crying_obsidian");
				case "Bedrock" -> stack -> itemPath(stack).equals("bedrock");
				case "Cobblestone" -> stack -> itemPath(stack).equals("cobblestone");
				default -> stack -> itemPath(stack).equals("obsidian");
			};
		}

		private void restorePrevSlot() {
			if (restoreSlot.get() && swappedByUs && prevSlot >= 0) {
				try {
					selectHotbar(prevSlot);
				} catch (Throwable ignored) {
				}
			}
			swappedByUs = false;
			prevSlot = -1;
		}

		private boolean equipBlocks() {
			try {
				if (blockPredicate().test(mainHand())) {
					return true;
				}
				if (!swappedByUs) {
					prevSlot = selectedHotbarIndex();
				}
				boolean ok = equipBest(blockPredicate());
				if (ok) {
					swappedByUs = true;
				}
				return ok;
			} catch (Throwable t) {
				return false;
			}
		}

		private List<BlockPos> shellCells(BlockPos feet) {
			List<BlockPos> cells = new ArrayList<>();
			int[][] sides = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
			for (int[] side : sides) {
				cells.add(feet.offset(side[0], 0, side[1]));
			}
			if (secondLayer.get()) {
				for (int[] side : sides) {
					cells.add(feet.offset(side[0], 1, side[1]));
				}
			}
			if (includeCorners.get()) {
				int[][] corners = {{1, 1}, {1, -1}, {-1, 1}, {-1, -1}};
				for (int[] corner : corners) {
					cells.add(feet.offset(corner[0], 0, corner[1]));
				}
			}
			// Never place into our own feet/head cells, whatever the mode.
			cells.remove(feet);
			cells.remove(feet.above());
			return cells;
		}

		private boolean cellPlaceable(Minecraft mc, BlockPos cell) {
			try {
				if (!isAir(cell)) {
					return false;
				}
				if (Vec3.atCenterOf(cell).distanceTo(mc.player.getEyePosition()) > 5.2) {
					return false;
				}
				return findPlacementFace(cell) != null;
			} catch (Throwable t) {
				return false;
			}
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			if (timer > 0) {
				timer--;
				return;
			}
			if (onlyNearEnemy.get() && nearestTarget(enemyRange.get(), true, false, true) == null) {
				return;
			}
			if (pauseWhileMoving.get()) {
				try {
					Vec3 vel = mc.player.getDeltaMovement();
					if (Math.hypot(vel.x, vel.z) > 0.08) {
						return; // finishing a sprint with blocks around your feet is a face-plant
					}
				} catch (Throwable ignored) {
				}
			}
			BlockPos feet = BlockPos.containing(mc.player.getX(), mc.player.getY(), mc.player.getZ());
			List<BlockPos> cells = shellCells(feet);
			shellTotal = cells.size();
			shellFilled = 0;
			BlockPos target = null;
			double targetDist = Double.MAX_VALUE;
			for (BlockPos cell : cells) {
				if (!isAir(cell)) {
					shellFilled++;
					continue;
				}
				double d = Vec3.atCenterOf(cell).distanceToSqr(mc.player.position());
				if (d < targetDist && cellPlaceable(mc, cell)) {
					targetDist = d;
					target = cell;
				}
			}
			// Standing over a gap? Fill the block under our feet first.
			if (target == null && floorFill.get() && !isSolidBlock(feet.below()) && isAir(feet.below())) {
				BlockPos belowCell = feet.below();
				if (cellPlaceable(mc, belowCell)) {
					target = belowCell;
				}
			}
			if (target == null) {
				if (shellFilled >= shellTotal && shellTotal > 0) {
					if (notifyComplete.get()) {
						long nowMs = System.currentTimeMillis();
						if (nowMs - lastNotifyAt > 15000L) {
							lastNotifyAt = nowMs;
							Notifications.push("Surround: shell complete (" + shellTotal + " blocks)");
						}
					}
					restorePrevSlot();
				}
				return;
			}
			if (!equipBlocks()) {
				return;
			}
			BlockHitResult face = findPlacementFace(target);
			if (face == null) {
				return;
			}
			if (rotate.get()) {
				rotateToward(Vec3.atCenterOf(target), 1.0, true);
			}
			if (useOnBlock(face.getBlockPos(), face.getDirection())) {
				blocksPlaced++;
				lastCell = target.toShortString();
				timer = delay.get();
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled || !debugHud.get()) {
				return;
			}
			int w = 200;
			int h = 98;
			Ctx.fill(g, 4, 8, 4 + w, 8 + h, 0xB0081424);
			Ctx.outline(g, 4, 8, w, h, Theme.accent());
			Ctx.drawText(g, "Surround [debug]", 8, 11, Theme.accent());
			String[] lines = {
					"Shell: " + shellFilled + "/" + shellTotal,
					"Blocks placed: " + blocksPlaced,
					"Last cell: " + lastCell,
					"Block: " + block.get() + "  held: " + countItem(blockPredicate())
			};
			int ly = 22;
			for (String line : lines) {
				Ctx.drawText(g, line, 8, ly, 0xFFD6E6F2);
				ly += 10;
			}
		}
	}

	// =============================================================================
	// 26. Hole Snap
	// =============================================================================
	public static final class HoleSnap extends Module {
		private final Setting.IntSetting radius = int_("Search Radius", 4, 1, 8);
		private final Setting.BoolSetting requireBlast = bool("Require Blast Resistant", true);
		private final Setting.IntSetting cooldown = int_("Cooldown Ticks", 40, 10, 400);
		private final Setting.DoubleSetting maxFallSpeed = dbl("Max Fall Speed", 0.5, 0.0, 2.0, 0.05);
		private final Setting.BoolSetting requireEnemyNear = bool("Require Enemy Near", false);
		private final Setting.DoubleSetting enemyRange = dbl("Enemy Range", 12.0, 4.0, 32.0, 1.0);
		private final Setting.BoolSetting notifySnap = bool("Notify On Snap", false);
		private final Setting.IntSetting verticalSearch = int_("Vertical Search", 1, 0, 3);
		private final Setting.DoubleSetting maxSnapDistance = dbl("Max Snap Distance", 16.0, 2.0, 32.0, 0.5);
		private final Setting.BoolSetting holeEsp = bool("Show Hole Marker", false);
		private final Setting.BoolSetting onlyWhenHurt = bool("Only Snap When Hurt", false);
		private final Setting.IntSetting hurtGatePercent = int_("Hurt Gate Percent", 80, 1, 100);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private int timer;
		private long snaps;
		private long searches;
		private String lastHole = "-";
		private double lastScore;
		private BlockPos bestHolePos;

		public HoleSnap() {
			super("Hole Snap", "Snaps you into the best nearby hole (scored by blast resistance and distance) within the search radius.", Category.COMBAT);
		}

		@Override
		public void onDisable() {
			timer = 0;
		}

		private boolean hazardous(BlockPos pos) {
			try {
				String path = blockPathAt(pos);
				return path.contains("lava") || path.contains("fire") || path.contains("magma");
			} catch (Throwable t) {
				return false;
			}
		}

		/** Hole quality: blast-resistant walls/floor dominate, then solidity, then closeness. -1 = not a hole. */
		private double scoreHole(BlockPos feet, double dist) {
			try {
				if (!isAir(feet) || !isAir(feet.above()) || !isSolidBlock(feet.below())) {
					return -1;
				}
				if (hazardous(feet.below()) || hazardous(feet) || hazardous(feet.above())) {
					return -1;
				}
				boolean floorBlast = isBlastResistant(feet.below());
				if (requireBlast.get() && !floorBlast) {
					return -1;
				}
				int[][] sides = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
				int solidWalls = 0;
				int blastWalls = 0;
				for (int[] side : sides) {
					BlockPos wall = feet.offset(side[0], 0, side[1]);
					BlockPos wallTop = wall.above();
					if (!isSolidBlock(wall) || !isSolidBlock(wallTop)) {
						return -1;
					}
					if (hazardous(wall)) {
						return -1;
					}
					solidWalls++;
					if (isBlastResistant(wall)) {
						blastWalls++;
					}
				}
				if (requireBlast.get() && blastWalls < 4) {
					return -1;
				}
				double score = blastWalls * 15.0 + solidWalls * 5.0 + (floorBlast ? 10.0 : 0.0) - dist * 2.0;
				return score;
			} catch (Throwable t) {
				return -1;
			}
		}

		private boolean alreadyInHole(BlockPos feet) {
			return scoreHole(feet, 0.0) >= 0;
		}

		private BlockPos findBestHole(Minecraft mc) {
			searches++;
			BlockPos origin = BlockPos.containing(mc.player.getX(), mc.player.getY(), mc.player.getZ());
			BlockPos best = null;
			double bestScore = -1.0;
			int r = radius.get();
			for (int y = -verticalSearch.get(); y <= verticalSearch.get(); y++) {
				for (int z = -r; z <= r; z++) {
					for (int x = -r; x <= r; x++) {
						BlockPos candidate = new BlockPos(origin.getX() + x, origin.getY() + y, origin.getZ() + z);
						double dist = Vec3.atCenterOf(candidate).distanceTo(mc.player.position());
						double score = scoreHole(candidate, dist);
						if (score > bestScore) {
							bestScore = score;
							best = candidate;
						}
					}
				}
			}
			lastScore = bestScore;
			bestHolePos = best;
			return best;
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			if (timer > 0) {
				timer--;
				return;
			}
			if (!every(10, 0)) {
				return;
			}
			if (requireEnemyNear.get() && nearestTarget(enemyRange.get(), true, false, true) == null) {
				return;
			}
			if (onlyWhenHurt.get()) {
				float pctNow = mc.player.getHealth() / Math.max(1.0f, mc.player.getMaxHealth()) * 100.0f;
				if (pctNow >= hurtGatePercent.get()) {
					return;
				}
			}
			BlockPos here = BlockPos.containing(mc.player.getX(), mc.player.getY(), mc.player.getZ());
			if (alreadyInHole(here)) {
				lastHole = "already in hole";
				return;
			}
			BlockPos best = findBestHole(mc);
			if (best == null) {
				lastHole = "none found";
				return;
			}
			double dist = Vec3.atCenterOf(best).distanceTo(mc.player.position());
			if (dist > maxSnapDistance.get()) {
				lastHole = "best too far (" + Math.round(dist) + "m)";
				return;
			}
			if (dist <= 0.01) {
				return;
			}
			if (mc.player.getDeltaMovement().y < -maxFallSpeed.get()) {
				lastHole = "falling too fast";
				return;
			}
			try {
				mc.player.setPos(best.getX() + 0.5, best.getY(), best.getZ() + 0.5);
				mc.player.setDeltaMovement(0, 0, 0);
				mc.player.fallDistance = 0.0;
			} catch (Throwable t) {
				return;
			}
			timer = cooldown.get();
			snaps++;
			lastHole = best.toShortString();
			PlayerData.logEvent("Hole snap to " + lastHole + " (score " + Math.round(lastScore) + ")");
			if (notifySnap.get()) {
				Notifications.push("Hole Snap: " + lastHole);
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor g, DeltaTracker d) {
			if (g == null || !enabled) {
				return;
			}
			Minecraft mc = mc();
			if (holeEsp.get() && bestHolePos != null && mc != null && mc.player != null) {
				try {
					var proj = project(mc, g, Vec3.atCenterOf(bestHolePos));
					if (proj.visible()) {
						drawMarker(g, proj.x(), proj.y(), 4, 0xFF44FF88);
						String label = "hole (" + Math.round(lastScore) + ")";
						drawText(g, label, (int) proj.x() + 6, (int) proj.y() - 4, 0xFF44FF88);
					}
				} catch (Throwable ignored) {
				}
			}
			if (!debugHud.get()) {
				return;
			}
			int w = 200;
			int h = 88;
			Ctx.fill(g, 4, 8, 4 + w, 8 + h, 0xB0081424);
			Ctx.outline(g, 4, 8, w, h, Theme.accent());
			Ctx.drawText(g, "Hole Snap [debug]", 8, 11, Theme.accent());
			String[] lines = {
					"Last: " + lastHole + "  Score: " + Math.round(lastScore),
					"Snaps: " + snaps + "  Searches: " + searches + "  Cooldown: " + timer,
					"Radius: " + radius.get() + "  Blast req: " + requireBlast.get()
			};
			int ly = 22;
			for (String line : lines) {
				Ctx.drawText(g, line, 8, ly, 0xFFD6E6F2);
				ly += 10;
			}
		}
	}

	// =============================================================================
	// 27. Totem Counter
	// =============================================================================
	public static final class TotemCounter extends Module {
		private final Setting.DoubleSetting range = dbl("Range", 64.0, 8.0, 256.0, 4.0);
		private final Setting.BoolSetting showOwn = bool("Show Own Pops", true);
		private final Setting.BoolSetting notify = bool("Notify On Pop", true);
		private final Setting.BoolSetting hud = bool("Show HUD List", true);
		private final Setting.BoolSetting countMainhand = bool("Count Mainhand Pops", false);
		private final Setting.ChoiceSetting sortMode = choice("Sort Mode", "Most Pops", "Most Pops", "Recent First");
		private final Setting.IntSetting minPopsToShow = int_("Min Pops To Show", 1, 1, 20);
		private final Setting.ChoiceSetting hudPosition = choice("HUD Position", "Top Left", "Top Left", "Bottom Left");
		private final Setting.BoolSetting resetOnEnable = bool("Reset Counts On Enable", false);
		private final Setting.BoolSetting countOwnPops = bool("Count Own Pops", true);
		private final Setting.BoolSetting logPops = bool("Log Pops To Event Log", false);

		private final Map<java.util.UUID, Boolean> hadTotem = new HashMap<>();
		private boolean ownHadTotem;
		private final Map<java.util.UUID, Boolean> hadMainhandTotem = new HashMap<>();
		private final Map<String, Long> lastPopAt = new HashMap<>();
		private long observedPops;
		private String lastPopName = "-";
		private long lastPopAtMs;
		private String streakName = "-";
		private int streakCount;
		private String lastDimension = "";

		public TotemCounter() {
			super("Totem Counter", "Counts totem pops per player (totem leaves the hand while they survive) with a sortable HUD leaderboard, recent-pop highlighting and notifications.", Category.COMBAT);
		}

		@Override
		public void onEnable() {
			if (resetOnEnable.get()) {
				try {
					PlayerData.totemPops.clear();
				} catch (Throwable ignored) {
				}
				lastPopAt.clear();
			}
		}

		@Override
		public void onDisable() {
			hadTotem.clear();
			hadMainhandTotem.clear();
		}

		private void recordPop(String name) {
			int pops = PlayerData.recordTotemPop(name);
			observedPops++;
			long nowMs = System.currentTimeMillis();
			if (name.equals(streakName) && lastPopAtMs > 0 && nowMs - lastPopAtMs < 8000L) {
				streakCount++;
			} else {
				streakName = name;
				streakCount = 1;
			}
			if (logPops.get()) {
				PlayerData.logEvent("[TotemCounter] " + name + " popped totem (x" + pops + ")");
			}
			lastPopName = name;
			lastPopAtMs = System.currentTimeMillis();
			lastPopAt.put(name, lastPopAtMs);
			if (notify.get()) {
				Notifications.push(name + " popped totem (x" + pops + ")");
			}
		}

		private void watchHand(Player other, boolean mainhand) {
			try {
				boolean has = mainhand ? isTotem(other.getMainHandItem()) : isTotem(other.getOffhandItem());
				Map<java.util.UUID, Boolean> map = mainhand ? hadMainhandTotem : hadTotem;
				Boolean before = map.put(other.getUUID(), has);
				if (Boolean.TRUE.equals(before) && !has && other.isAlive() && other.getHealth() > 0) {
					recordPop(displayName(other));
				}
			} catch (Throwable ignored) {
			}
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			if (!every(3, 0)) {
				return;
			}
			// Dimension change: UUID watches from the old world are stale.
			try {
				String dim = mc.level.dimension().identifier().toString();
				if (!dim.equals(lastDimension)) {
					if (!lastDimension.isEmpty()) {
						hadTotem.clear();
						hadMainhandTotem.clear();
					}
					lastDimension = dim;
				}
			} catch (Throwable ignored) {
			}
			if (countOwnPops.get()) {
				boolean hasOwn = false;
				try {
					hasOwn = isTotem(mc.player.getOffhandItem());
				} catch (Throwable ignored) {
				}
				if (ownHadTotem && !hasOwn && mc.player.isAlive() && mc.player.getHealth() > 0) {
					recordPop("You");
				}
				ownHadTotem = hasOwn;
			} else {
				try {
					ownHadTotem = isTotem(mc.player.getOffhandItem());
				} catch (Throwable ignored) {
				}
			}
			List<Player> players = playersInRange(range.get());
			for (Player other : players) {
				watchHand(other, false);
				if (countMainhand.get()) {
					watchHand(other, true);
				}
			}
			if (every(200, 0)) {
				Set<java.util.UUID> alive = new HashSet<>();
				for (Player other : players) {
					alive.add(other.getUUID());
				}
				hadTotem.keySet().retainAll(alive);
				hadMainhandTotem.keySet().retainAll(alive);
			}
		}

		private List<Map.Entry<String, Integer>> sortedEntries() {
			List<Map.Entry<String, Integer>> entries = new ArrayList<>(PlayerData.totemPops.entrySet());
			entries.removeIf(e -> !showOwn.get() && e.getKey().equalsIgnoreCase("you"));
			entries.removeIf(e -> e.getValue() < minPopsToShow.get());
			switch (sortMode.get()) {
				case "Recent First" -> entries.sort((a, b) -> {
					long ta = lastPopAt.getOrDefault(a.getKey(), 0L);
					long tb = lastPopAt.getOrDefault(b.getKey(), 0L);
					int byTime = Long.compare(tb, ta);
					return byTime != 0 ? byTime : Integer.compare(b.getValue(), a.getValue());
				});
				default -> {
					entries.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
					entries.sort((a, b) -> {
						int byPops = Integer.compare(b.getValue(), a.getValue());
						if (byPops != 0) {
							return byPops;
						}
						long ta = lastPopAt.getOrDefault(a.getKey(), 0L);
						long tb = lastPopAt.getOrDefault(b.getKey(), 0L);
						return Long.compare(tb, ta);
					});
				}
			}
			return entries;
		}

		private String agoLabel(long atMs) {
			if (atMs <= 0) {
				return "-";
			}
			long secs = Math.max(0, (System.currentTimeMillis() - atMs) / 1000);
			if (secs < 60) {
				return secs + "s ago";
			}
			return (secs / 60) + "m ago";
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null || !hud.get()) {
				return;
			}
			List<Map.Entry<String, Integer>> entries = sortedEntries();
			if (entries.isEmpty()) {
				return;
			}
			int shown = Math.min(6, entries.size());
			int x = 8;
			int w = 150;
			int h = shown * 12 + 34;
			int y = hudPosition.get().equals("Bottom Left") ? graphics.guiHeight() - h - 8 : 120;
			Ctx.fill(graphics, x, y, x + w, y + h, 0xB0101016);
			Ctx.drawText(graphics, "Totem Counter", x + 4, y + 2, Theme.accent());
			Ctx.drawText(graphics, "Last: " + lastPopName + " (" + agoLabel(lastPopAtMs) + ")", x + 4, y + 12, 0xFF888888);
			if (streakCount > 1) {
				Ctx.drawText(graphics, "Streak: " + streakName + " x" + streakCount, x + 4, y + 22, 0xFFFF8844);
			}
			int line = y + 34;
			long now = System.currentTimeMillis();
			for (int i = 0; i < shown; i++) {
				var e = entries.get(i);
				long at = lastPopAt.getOrDefault(e.getKey(), 0L);
				boolean recent = at > 0 && now - at < 10000L;
				int color = recent ? 0xFFFFCC55 : 0xFFCCCCCC;
				Ctx.drawText(graphics, e.getKey() + "  x" + e.getValue(), x + 4, line, color);
				line += 12;
			}
			long secs = Math.max(1, PlayerData.sessionSeconds());
			long perMin = observedPops * 60L / secs;
			Ctx.drawText(graphics, "Observed: " + observedPops + " (" + perMin + "/min)", x + 4, line, 0xFF777777);
		}
	}

	// =============================================================================
	// 28. Crystal Prediction
	// =============================================================================
	public static final class CrystalPrediction extends Module {
		private final Setting.DoubleSetting range = dbl("Range", 12.0, 3.0, 32.0, 1.0);
		private final Setting.BoolSetting marker = bool("Show Crystal Marker", true);
		private final Setting.BoolSetting showSelf = bool("Show Self Damage", true);
		private final Setting.BoolSetting bestSpot = bool("Show Best Placement", true);
		private final Setting.BoolSetting armorAdjusted = bool("Armor-Adjusted Prediction", true);
		private final Setting.BoolSetting showAllCrystals = bool("Show All Crystal Markers", false);
		private final Setting.IntSetting maxSelfSpot = int_("Max Self Damage For Spot", 8, 0, 40);
		private final Setting.BoolSetting warnSelfLethal = bool("Warn If Crystal Would Kill You", true);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private static final class Threat {
			Vec3 pos;
			double targetDmg;
			double selfDmg;
			boolean lethal;
		}

		private final List<Threat> threats = new ArrayList<>();
		private double bestTargetDamage;
		private double bestSelfDamage;
		private Vec3 bestCrystalPos;
		private Vec3 bestSpotPos;
		private double spotTargetDamage;
		private double spotSelfDamage;
		private Entity trackedTarget;
		private long lastWarnAt;

		public CrystalPrediction() {
			super("Crystal Prediction", "Predicts end-crystal damage to the nearest enemy and to yourself before you commit, highlighting lethal breaks and warning when a nearby crystal would kill you.", Category.COMBAT);
		}

		@Override
		public void onDisable() {
			threats.clear();
			bestCrystalPos = null;
			bestSpotPos = null;
		}

		private double armorFactor(Entity victim) {
			if (!armorAdjusted.get()) {
				return 1.0;
			}
			try {
				if (victim instanceof LivingEntity le) {
					return Math.max(0.15, 1.0 - le.getArmorValue() * 0.04);
				}
			} catch (Throwable ignored) {
			}
			return 1.0;
		}

		private double adjusted(Vec3 pos, Entity victim) {
			return crystalDamage(pos, victim, 6.0) * armorFactor(victim);
		}

		private double effectiveHealth(Entity e) {
			if (e instanceof LivingEntity le) {
				return le.getHealth() + Math.max(0.0f, le.getAbsorptionAmount());
			}
			return 20.0;
		}

		private void evaluateThreats(Minecraft mc) {
			threats.clear();
			Entity target = nearestTarget(range.get(), true, false, true);
			trackedTarget = target;
			if (target == null) {
				bestCrystalPos = null;
				bestTargetDamage = 0;
				bestSelfDamage = 0;
				return;
			}
			double targetHealth = effectiveHealth(target);
			for (Entity e : entitiesInRange(range.get())) {
				if (!isCrystal(e)) {
					continue;
				}
				Threat t = new Threat();
				t.pos = e.position();
				t.targetDmg = adjusted(t.pos, target);
				t.selfDmg = adjusted(t.pos, mc.player);
				t.lethal = t.targetDmg >= targetHealth;
				threats.add(t);
			}
			threats.sort((a, b) -> Double.compare(b.targetDmg - b.selfDmg, a.targetDmg - a.selfDmg));
			if (!threats.isEmpty()) {
				Threat best = threats.get(0);
				bestCrystalPos = best.pos;
				bestTargetDamage = best.targetDmg;
				bestSelfDamage = best.selfDmg;
				maybeWarnSelf(mc, best);
			} else {
				bestCrystalPos = null;
				bestTargetDamage = 0;
				bestSelfDamage = 0;
			}
		}

		private void maybeWarnSelf(Minecraft mc, Threat worst) {
			if (!warnSelfLethal.get()) {
				return;
			}
			if (worst.selfDmg >= effectiveHealth(mc.player)) {
				long now = System.currentTimeMillis();
				if (now - lastWarnAt > 8000L) {
					lastWarnAt = now;
					Notifications.push("Crystal Prediction: that crystal would KILL you");
				}
			}
		}

		private void evaluateSpot(Minecraft mc, Entity target) {
			bestSpotPos = null;
			spotTargetDamage = 0;
			spotSelfDamage = 0;
			if (target == null) {
				return;
			}
			BlockPos feet = BlockPos.containing(target.getX(), target.getY(), target.getZ());
			double bestScore = -Double.MAX_VALUE;
			for (int dx = -2; dx <= 2; dx++) {
				for (int dz = -2; dz <= 2; dz++) {
					BlockPos base = new BlockPos(feet.getX() + dx, feet.getY(), feet.getZ() + dz);
					if (!isBlastResistant(base) || !isAir(base.above())) {
						continue;
					}
					Vec3 pos = Vec3.atCenterOf(base.above());
					double dmg = adjusted(pos, target);
					double self = adjusted(pos, mc.player);
					if (self > maxSelfSpot.get()) {
						continue;
					}
					double score = dmg - self;
					if (score > bestScore) {
						bestScore = score;
						bestSpotPos = pos;
						spotTargetDamage = dmg;
						spotSelfDamage = self;
					}
				}
			}
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			// Exposure sampling is raycast-heavy: recompute on a 4-tick cadence and reuse for markers.
			if (!every(4, 0)) {
				return;
			}
			evaluateThreats(mc);
			if (bestSpot.get()) {
				evaluateSpot(mc, trackedTarget);
			}
		}

		private int markerColor(Threat t) {
			if (t.lethal) {
				return 0xFF33FF77;
			}
			Minecraft c = mc();
			if (c != null && c.player != null && t.selfDmg >= effectiveHealth(c.player)) {
				return 0xFFFF33AA;
			}
			return t.targetDmg >= 10 ? 0xFF44FF66 : t.targetDmg >= 5 ? 0xFFFFAA22 : 0xFFFF4444;
		}

		private void drawThreat(Minecraft mc, GuiGraphicsExtractor graphics, Threat t, boolean primary) {
			var proj = project(mc, graphics, t.pos);
			if (!proj.visible()) {
				return;
			}
			drawMarker(graphics, proj.x(), proj.y(), primary ? 4 : 3, markerColor(t));
			if (primary && marker.get()) {
				String label = String.valueOf(Math.round(t.targetDmg * 10) / 10.0)
						+ (showSelf.get() ? " (self " + Math.round(t.selfDmg * 10) / 10.0 + ")" : "")
						+ (t.lethal ? " LETHAL" : "");
				drawText(graphics, label, (int) proj.x() + 6, (int) proj.y() - 4, 0xFFFFFFFF);
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null) {
				return;
			}
			if (marker.get()) {
				int limit = showAllCrystals.get() ? Math.min(6, threats.size()) : Math.min(1, threats.size());
				for (int i = 0; i < limit; i++) {
					drawThreat(mc, graphics, threats.get(i), i == 0);
				}
			}
			if (bestSpot.get() && bestSpotPos != null && showAllCrystals.get()) {
				var proj = project(mc, graphics, bestSpotPos);
				if (proj.visible()) {
					drawMarker(graphics, proj.x(), proj.y(), 3, 0xFF33AAFF);
				}
			}
			if (debugHud.get()) {
				int w = 210;
				int h = 76;
				Ctx.fill(graphics, 4, graphics.guiHeight() - h - 8, 4 + w, graphics.guiHeight() - 8, 0xB0081424);
				Ctx.outline(graphics, 4, graphics.guiHeight() - h - 8, w, h, Theme.accent());
				String[] lines = {
						"Best crystal: " + Math.round(bestTargetDamage * 10) / 10.0 + " (self " + Math.round(bestSelfDamage * 10) / 10.0 + ")",
						"Best spot: " + Math.round(spotTargetDamage * 10) / 10.0 + " (self " + Math.round(spotSelfDamage * 10) / 10.0 + ")",
						"Crystals tracked: " + threats.size() + "  Target: " + (trackedTarget != null ? displayName(trackedTarget) : "-")
				};
				int ly = graphics.guiHeight() - h - 4;
				for (String line : lines) {
					Ctx.drawText(graphics, line, 8, ly, 0xFFD6E6F2);
					ly += 10;
				}
			}
		}
	}

	// =============================================================================
	// 29. Mace Prediction
	// =============================================================================
	public static final class MacePrediction extends Module {
		private final Setting.DoubleSetting range = dbl("Range", 20.0, 4.0, 64.0, 2.0);
		private final Setting.BoolSetting showCurrent = bool("Show Current Smash Damage", true);
		private final Setting.BoolSetting showLanding = bool("Show Predicted Landing Damage", true);
		private final Setting.BoolSetting onlyWithMace = bool("Only With Mace Held", false);
		private final Setting.BoolSetting showVelocity = bool("Show Velocity", false);
		private final Setting.BoolSetting showTierBar = bool("Show Tier Bar", true);
		private final Setting.DoubleSetting maxLandingHorizontal = dbl("Max Landing Horizontal", 1.2, 0.3, 4.0, 0.1);
		private final Setting.BoolSetting showFallDistance = bool("Show Fall Distance", true);
		private final Setting.BoolSetting showTierPreview = bool("Show Tier Preview", false);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private Entity targetBelow;
		private double predictedFall;
		private double currentSmash;
		private double landingDamage;
		private double ownFall;
		private double prevY = Double.NaN;
		private double landingHorizontal = -1.0;

		public MacePrediction() {
			super("Mace Prediction", "Estimates mace smash damage now and at the predicted landing fall distance onto the target below, simulating your real trajectory (gravity and horizontal drift included).", Category.COMBAT);
		}

		/** Piecewise smash-damage model matching vanilla's fall-distance tiers. */
		public static double maceDamage(double fallDistance) {
			if (fallDistance < 1.5) {
				return 6.0; // base mace damage
			}
			double bonus;
			if (fallDistance < 3.0) {
				bonus = 3.0;
			} else if (fallDistance < 8.0) {
				bonus = 6.0 + (fallDistance - 3.0) * 1.0;
			} else if (fallDistance < 25.0) {
				bonus = 11.0 + (fallDistance - 8.0) * 1.6;
			} else {
				bonus = 38.0 + (fallDistance - 25.0) * 2.3;
			}
			return 6.0 + bonus;
		}

		private void updateFallSensor(Minecraft mc) {
			double dy = Double.isNaN(prevY) ? 0.0 : Math.max(0.0, prevY - mc.player.getY());
			if (onGroundField(mc.player)) {
				ownFall = 0;
			} else {
				ownFall += dy;
			}
			prevY = mc.player.getY();
		}

		private boolean maceHeld() {
			try {
				return isMace(mainHand());
			} catch (Throwable t) {
				return false;
			}
		}

		/**
		 * Simulates our fall with vanilla gravity/drag and horizontal drift.
		 * Returns {fallDistanceAtTargetHeight, horizontalMiss} or null when we
		 * never descend to the target's height (e.g. rising after a jump).
		 */
		private double[] simulateLanding(Minecraft mc, Entity target) {
			Vec3 vel = mc.player.getDeltaMovement();
			Vec3 pos = mc.player.position();
			double fall = ownFall;
			double targetTopY = target.getY() + target.getBbHeight();
			for (int t = 0; t < 200; t++) {
				vel = new Vec3(vel.x * 0.91, (vel.y - 0.08) * 0.98, vel.z * 0.91);
				pos = pos.add(vel);
				if (vel.y < 0) {
					fall -= vel.y;
				}
				if (pos.y <= targetTopY) {
					double horiz = Math.hypot(pos.x - target.getX(), pos.z - target.getZ());
					return new double[]{fall, horiz};
				}
				if (pos.y < target.getY() - 4) {
					return null;
				}
			}
			return null;
		}

		private double effectiveHealth(Entity e) {
			if (e instanceof LivingEntity le) {
				return le.getHealth() + Math.max(0.0f, le.getAbsorptionAmount());
			}
			return 20.0;
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			updateFallSensor(mc);
			currentSmash = maceDamage(ownFall);
			targetBelow = null;
			landingDamage = 0;
			predictedFall = ownFall;
			landingHorizontal = -1.0;
			if (onlyWithMace.get() && !maceHeld()) {
				return;
			}
			for (Entity e : entitiesInRange(range.get())) {
				if (!(e instanceof LivingEntity) || e.getY() >= mc.player.getY()) {
					continue;
				}
				double[] sim = simulateLanding(mc, e);
				if (sim == null || sim[1] > maxLandingHorizontal.get()) {
					continue;
				}
				if (targetBelow == null || sim[0] > predictedFall) {
					targetBelow = e;
					predictedFall = sim[0];
					landingHorizontal = sim[1];
					landingDamage = maceDamage(sim[0]);
				}
			}
		}

		private void drawTierBar(GuiGraphicsExtractor graphics, int x, int y) {
			int w = 170;
			int bh = 6;
			Ctx.fill(graphics, x, y, x + w, y + bh, 0xFF333340);
			int fill = (int) (w * Math.min(1.0, ownFall / 30.0));
			int color = ownFall < 1.5 ? 0xFF888888 : ownFall < 3 ? 0xFFAAAA55 : ownFall < 8 ? 0xFFFFAA22 : ownFall < 25 ? 0xFFFF6622 : 0xFFFF2222;
			Ctx.fill(graphics, x, y, x + fill, y + bh, color);
			for (double t : new double[]{1.5, 3.0, 8.0, 25.0}) {
				int tx = x + (int) (w * t / 30.0);
				Ctx.fill(graphics, tx, y - 1, tx + 1, y + bh + 1, 0xFFFFFFFF);
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null) {
				return;
			}
			if (onlyWithMace.get() && !maceHeld()) {
				if (debugHud.get()) {
					Ctx.drawText(graphics, "Mace Prediction: (hold a mace)", graphics.guiWidth() / 2 + 12, graphics.guiHeight() / 2 - 40, 0xFF888888);
				}
				return;
			}
			int x = graphics.guiWidth() / 2 + 12;
			int y = graphics.guiHeight() / 2 - 52;
			int boxH = 12;
			if (showCurrent.get()) {
				boxH += 11;
			}
			if (showLanding.get() && targetBelow != null) {
				boxH += 11;
			}
			if (showVelocity.get()) {
				boxH += 11;
			}
			if (showTierPreview.get()) {
				boxH += 11;
			}
			if (showTierBar.get()) {
				boxH += 10;
			}
			Ctx.fill(graphics, x - 4, y - 4, x + 176, y + boxH, 0xB0101016);
			int line = y;
			if (showCurrent.get()) {
				String nowText = "Mace now: ~" + Math.round(currentSmash * 10) / 10.0;
				if (showFallDistance.get()) {
					nowText += " (fall " + Math.round(ownFall * 10) / 10.0 + "m)";
				}
				Ctx.drawText(graphics, nowText, x, line, 0xFFFFFFFF);
				line += 11;
			}
			if (showLanding.get() && targetBelow != null) {
				boolean kills = landingDamage >= effectiveHealth(targetBelow);
				String text = "Landing on " + displayName(targetBelow) + ": ~"
						+ Math.round(landingDamage * 10) / 10.0 + " (fall " + Math.round(predictedFall * 10) / 10.0 + "m)"
						+ (kills ? " KILLS" : "");
				Ctx.drawText(graphics, text, x, line, kills ? 0xFF55FF77 : 0xFFFFCC55);
				line += 11;
				var proj = project(mc, graphics, targetBelow);
				if (proj.visible()) {
					drawMarker(graphics, proj.x(), proj.y(), 5, kills ? 0xFF55FF77 : 0xFFFFCC55);
				}
			}
			if (showVelocity.get()) {
				Vec3 vel = mc.player.getDeltaMovement();
				Ctx.drawText(graphics, "velY " + Math.round(vel.y * 100.0) / 100.0
						+ "  horiz " + Math.round(Math.hypot(vel.x, vel.z) * 100.0) / 100.0
						+ (landingHorizontal >= 0 ? "  miss " + Math.round(landingHorizontal * 10) / 10.0 : ""), x, line, 0xFFAAAAAA);
				line += 11;
			}
			if (showTierPreview.get()) {
				String tiers = "Tiers 1.5/3/8/25m: " + Math.round(maceDamage(1.5)) + "/" + Math.round(maceDamage(3.0))
						+ "/" + Math.round(maceDamage(8.0)) + "/" + Math.round(maceDamage(25.0));
				Ctx.drawText(graphics, tiers, x, line, 0xFFAAAAAA);
				line += 11;
			}
			if (showTierBar.get()) {
				drawTierBar(graphics, x, line + 2);
			}
		}
	}

	// =============================================================================
	// 30. Projectile Prediction
	// =============================================================================
	public static final class ProjectilePrediction extends Module {
		private final Setting.ChoiceSetting projectile = choice("Projectile", "Ender Pearl", "Ender Pearl", "Arrow", "Snowball", "Fireball");
		private final Setting.DoubleSetting range = dbl("Range", 32.0, 6.0, 64.0, 2.0);
		private final Setting.BoolSetting leadTarget = bool("Lead Moving Targets", true);
		private final Setting.BoolSetting aim = bool("Aim At Solution", false);
		private final Setting.BoolSetting showTrajectory = bool("Show Trajectory", true);
		private final Setting.ChoiceSetting targetMode = choice("Target Mode", "Nearest", "Nearest", "Lowest Health", "Crosshair First");
		private final Setting.DoubleSetting aimSmoothness = dbl("Aim Smoothness", 1.0, 0.05, 1.0, 0.05);
		private final Setting.BoolSetting autoFire = bool("Auto Fire", false);
		private final Setting.IntSetting autoFireMinHitPercent = int_("Auto Fire Min Hit %", 80, 1, 100);
		private final Setting.IntSetting autoFireCooldownTicks = int_("Auto Fire Cooldown", 10, 1, 100);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private final List<Vec3> trajectory = new ArrayList<>();
		private Vec3 closestPoint;
		private double closestApproach = -1;
		private int flightTicks;
		private double hitPercent;
		private boolean blocked;
		private Entity currentTarget;
		private int lastFireTick = -10000;

		public ProjectilePrediction() {
			super("Projectile Prediction", "Solves the intercept point and simulates the drop/drag arc for pearls, arrows, snowballs and fireballs, with hit-chance, wall-block detection and optional auto-fire.", Category.COMBAT);
		}

		@Override
		public void onDisable() {
			trajectory.clear();
			closestPoint = null;
			currentTarget = null;
		}

		private record Ballistics(double speed, double gravity, double drag) {
		}

		private Ballistics ballistics() {
			return switch (projectile.get()) {
				case "Arrow" -> new Ballistics(3.0, 0.05, 0.99);
				case "Snowball" -> new Ballistics(1.5, 0.03, 0.99);
				case "Fireball" -> new Ballistics(1.0, 0.0, 1.0);
				default -> new Ballistics(1.5, 0.03, 0.99);
			};
		}

		private Entity pickTarget(Minecraft mc) {
			if (targetMode.get().equals("Crosshair First")) {
				Entity cross = crosshairEntity();
				if (cross != null && cross != mc.player && cross.isAlive() && cross instanceof LivingEntity
						&& distance(mc.player, cross) <= range.get()) {
					return cross;
				}
			}
			Entity best = null;
			double bestScore = Double.MAX_VALUE;
			for (Entity e : entitiesInRange(range.get())) {
				if (!(e instanceof LivingEntity) || e == mc.player || !e.isAlive()) {
					continue;
				}
				if (e instanceof Player && PlayerData.isFriend(displayName(e))) {
					continue;
				}
				double score = switch (targetMode.get()) {
					case "Lowest Health" -> ((LivingEntity) e).getHealth();
					default -> distance(mc.player, e);
				};
				if (score < bestScore) {
					bestScore = score;
					best = e;
				}
			}
			return best;
		}

		private boolean holdingProjectile() {
			try {
				String path = itemPath(mainHand());
				return switch (projectile.get()) {
					case "Arrow" -> path.contains("bow") || path.contains("crossbow");
					case "Snowball" -> path.equals("snowball");
					case "Fireball" -> path.contains("fire_charge");
					default -> path.equals("ender_pearl");
				};
			} catch (Throwable t) {
				return false;
			}
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			trajectory.clear();
			closestPoint = null;
			closestApproach = -1;
			hitPercent = 0;
			blocked = false;
			Entity target = pickTarget(mc);
			currentTarget = target;
			if (target == null) {
				return;
			}
			if (!every(2, 0)) {
				return;
			}
			Ballistics b = ballistics();
			Vec3 origin = mc.player.getEyePosition();
			Vec3 targetPos = target.getBoundingBox().getCenter();
			Vec3 targetVel = leadTarget.get() ? target.getDeltaMovement() : new Vec3(0, 0, 0);
			double dist = origin.distanceTo(targetPos);
			double tof = dist / Math.max(0.1, b.speed());
			Vec3 aimPoint = targetPos;
			List<Vec3> points = new ArrayList<>();
			double bestClosest = Double.MAX_VALUE;
			int bestTicks = 0;
			Vec3 bestPoint = null;
			boolean wallHit = false;
			for (int iteration = 0; iteration < 6; iteration++) {
				aimPoint = targetPos.add(targetVel.scale(tof));
				Vec3 dir = aimPoint.subtract(origin);
				if (dir.lengthSqr() < 1.0E-6) {
					break;
				}
				dir = dir.normalize().scale(b.speed());
				Vec3 pos = origin;
				Vec3 vel = dir;
				points.clear();
				bestClosest = Double.MAX_VALUE;
				bestPoint = null;
				wallHit = false;
				for (int t = 0; t < 120; t++) {
					Vec3 predicted = targetPos.add(targetVel.scale(t));
					double d = pos.distanceTo(predicted);
					if (d < bestClosest) {
						bestClosest = d;
						bestTicks = t;
						bestPoint = pos;
					}
					points.add(new Vec3(pos.x, pos.y, pos.z));
					vel = new Vec3(vel.x * b.drag(), (vel.y - b.gravity()) * b.drag(), vel.z * b.drag());
					pos = pos.add(vel);
					if (isSolidBlock(BlockPos.containing(pos.x, pos.y, pos.z))) {
						wallHit = true;
						break;
					}
				}
				tof = bestTicks;
			}
			trajectory.addAll(points);
			closestApproach = bestClosest;
			closestPoint = bestPoint;
			flightTicks = bestTicks;
			blocked = wallHit && bestTicks < tof;
			hitPercent = Math.max(0.0, Math.min(100.0, (1.0 - bestClosest / 1.2) * 100.0));
			if (aim.get()) {
				rotateToward(aimPoint, aimSmoothness.get(), true);
			}
			maybeAutoFire(mc, target);
		}

		private void maybeAutoFire(Minecraft mc, Entity target) {
			if (!autoFire.get() || projectile.get().equals("Arrow")) {
				return;
			}
			if (blocked || hitPercent < autoFireMinHitPercent.get()) {
				return;
			}
			if (mc.player.tickCount - lastFireTick < autoFireCooldownTicks.get()) {
				return;
			}
			if (!holdingProjectile()) {
				return;
			}
			if (useMainHand()) {
				lastFireTick = mc.player.tickCount;
				PlayerData.logEvent("[ProjectilePrediction] auto-fired " + projectile.get() + " (hit ~" + Math.round(hitPercent) + "%)");
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null) {
				return;
			}
			if (showTrajectory.get()) {
				int every = Math.max(1, trajectory.size() / 24);
				for (int i = 0; i < trajectory.size(); i += every) {
					var proj = project(mc, graphics, trajectory.get(i));
					if (proj.visible()) {
						drawMarker(graphics, proj.x(), proj.y(), 1, blocked ? 0xFFFF5555 : 0xFF55EEFF);
					}
				}
			}
			if (closestPoint != null) {
				var proj = project(mc, graphics, closestPoint);
				if (proj.visible()) {
					drawMarker(graphics, proj.x(), proj.y(), 3, blocked ? 0xFFFF5555 : 0xFF44FF66);
				}
			}
			if (closestApproach >= 0) {
				String text = "Intercept ~" + flightTicks + "t  miss " + formatDistance(closestApproach) + "m"
						+ "  hit ~" + Math.round(hitPercent) + "%" + (blocked ? "  BLOCKED" : "");
				int x = graphics.guiWidth() / 2 + 12;
				int y = graphics.guiHeight() / 2 + 14;
				Ctx.fill(graphics, x - 4, y - 4, x + textWidth(text) + 6, y + 13, 0xB0101016);
				drawText(graphics, text, x, y, blocked ? 0xFFFF5555 : 0xFF55EEFF);
			}
			if (debugHud.get() && currentTarget != null) {
				String text = "Target: " + displayName(currentTarget) + "  Held: " + holdingProjectile();
				int x = graphics.guiWidth() / 2 + 12;
				int y = graphics.guiHeight() / 2 + 28;
				Ctx.fill(graphics, x - 4, y - 4, x + textWidth(text) + 6, y + 13, 0xB0101016);
				drawText(graphics, text, x, y, 0xFFAAAAAA);
			}
		}
	}
}
