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
		private final Setting.ChoiceSetting swapTiming = choice("Swap Timing", "On Strike",
				"On Strike", "Pre-Equip");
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
			super("Auto Mace", "State-machine mace combat: configurable 360-degree targeting with strike-time mace swap and aim (no constant lock-on), fall/cooldown gated smash attacks, verified equip, hit confirmation and recovery.", Category.COMBAT);
		}

		@Override
		public void onDisable() {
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
					if (autoSwap.get() && !maceReady && "Pre-Equip".equals(swapTiming.get()) && (target != null || airborne)) {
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
					boolean window = strikeWindow(mc);
					// Swap timing: "On Strike" only equips inside the strike window, so the
					// mace is in hand for the hit itself instead of being held permanently.
					if (autoSwap.get() && !maceReady) {
						if ("Pre-Equip".equals(swapTiming.get()) || window) {
							equipMace(mc);
						}
					}
					aimingActive = shouldAim(mc, window);
					if (aimingActive) {
						angleDiff = aimAt(mc, target);
						if (airControl.get() && wasAirborne) {
							steer(mc, target);
						}
					} else {
						// Not aiming: no lock-on, no steering fighting the player's movement.
						angleDiff = 999.0;
						releaseKeys(mc);
					}
					if (window && canStrike(mc)) {
						doStrike(mc);
						state = State.STRIKE;
					}
				}
				case STRIKE -> {
					if (target != null && (aimingActive || "Always".equals(aimBehavior.get()))) {
						angleDiff = aimAt(mc, target);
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

		private void updateSensors(Minecraft mc) {
			var player = mc.player;
			fallNow = player.fallDistance;
			velY = player.getDeltaMovement().y;
			strengthNow = attackStrength(0.5f);
			heightAboveGround = heightAboveGround(mc);
			maceReady = isMace(mainHand());
			maceLoc = locateMace(mc);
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

		// --- Aim (visible camera rotation; never spoofed packets) ----------------------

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

		private double aimAt(Minecraft mc, Entity e) {
			var player = mc.player;
			Vec3 eye = player.getEyePosition();
			Vec3 aim = aimPoint(mc, e);
			float wantYaw = yawTo(eye, aim);
			float wantPitch = Math.max(-90.0f, Math.min(90.0f, pitchTo(eye, aim)));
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
				float desired = yawTo(mc.player.position(), target.position());
				float rel = wrapDegrees(desired - mc.player.getYRot());
				setKeyDown(mc.options.keyLeft, rel < -45.0f);
				setKeyDown(mc.options.keyRight, rel > 45.0f);
			} catch (Throwable ignored) {
			}
		}

		private void releaseKeys(Minecraft mc) {
			try {
				if (mc != null && mc.options != null) {
					setKeyDown(mc.options.keyUp, false);
					setKeyDown(mc.options.keyLeft, false);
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
			if (strengthNow < minStrength.get()) {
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
			if (target == null || !maceReady || !isMace(mainHand())) {
				return false;
			}
			if (targetDist > maxRange.get()) {
				return false;
			}
			if (angleDiff > aimTolerance.get()) {
				return false;
			}
			if (!fallingGate(mc)) {
				return false;
			}
			boolean fallGateActive = requireFalling.get() || smashOnly.get();
			if (fallGateActive && !mc.player.onGround() && heightAboveGround < abortGroundHeight.get()) {
				return false;
			}
			if (strengthNow < minStrength.get()) {
				return false;
			}
			if (System.currentTimeMillis() - lastAttackAt < minIntervalMs.get()) {
				return false;
			}
			return true;
		}

		private void doStrike(Minecraft mc) {
			try {
				healthBefore = target instanceof LivingEntity le ? le.getHealth() : -1.0f;
			} catch (Throwable ignored) {
				healthBefore = -1.0f;
			}
			attack(target);
			lastAttackAt = System.currentTimeMillis();
			strikeAt = lastAttackAt;
			swings++;
			debug(mc, "strike at " + targetLabel + " dist=" + fmt(targetDist)
					+ " fall=" + fmt(fallNow) + " str=" + fmt(strengthNow));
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
			int h = 106;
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
					"Swap: " + swapTiming.get() + "  Back: " + swapBackAfterHit.get()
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
		private boolean notified;

		public AutoTotem() {
			super("Auto Totem", "Keeps a totem of undying in the offhand once health drops below the threshold.", Category.COMBAT);
		}

		@Override
		public void onEnable() {
			notified = false;
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			if (isTotem(offHand())) {
				notified = false;
				return;
			}
			float pct = mc.player.getHealth() / Math.max(1.0f, mc.player.getMaxHealth()) * 100.0f;
			if (pct > healthPercent.get()) {
				if (!combatRange.get() || nearestTarget(12, true, false, true) == null) {
					return;
				}
			}
			if (!every(Math.max(1, retryTicks.get()), 0)) {
				return;
			}
			if (findMenuSlot(CombatModules::isTotem) < 0) {
				if (notifyMissing.get() && !notified) {
					notified = true;
					Notifications.push("Auto Totem: no totem in inventory");
				}
				return;
			}
			ensureInOffHand(CombatModules::isTotem);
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
		private int previousSlot = -1;
		private boolean equippedByUs;

		public AutoSword() {
			super("Auto Sword", "Equips the best sword in the inventory while an enemy player is nearby.", Category.COMBAT);
		}

		@Override
		public void onDisable() {
			restoreSlot();
		}

		private void restoreSlot() {
			if (keepOutOfCombat.get() && equippedByUs && previousSlot >= 0) {
				selectHotbar(previousSlot);
			}
			previousSlot = -1;
			equippedByUs = false;
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc) || !every(Math.max(2, checkInterval.get()), 0)) {
				return;
			}
			Entity enemy = nearestTarget(range.get(), true, false, true);
			if (enemy != null) {
				if (!isSword(mainHand())) {
					if (!equippedByUs) {
						previousSlot = selectedHotbarIndex();
						equippedByUs = true;
					}
					equipBest(CombatModules::isSword);
				}
			} else if (keepOutOfCombat.get() && equippedByUs) {
				restoreSlot();
			}
		}
	}

	// =============================================================================
	// 5. Auto Axe
	// =============================================================================
	public static final class AutoAxe extends Module {
		private final Setting.DoubleSetting range = dbl("Enemy Range", 6.0, 1.0, 16.0, 0.5);
		private final Setting.ChoiceSetting mode = choice("Mode", "When Shielded", "When Shielded", "Always In Range");
		private final Setting.IntSetting checkInterval = int_("Check Interval", 5, 1, 40);

		public AutoAxe() {
			super("Auto Axe", "Equips the best axe — always in range, or only when the target is shield-blocking.", Category.COMBAT);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc) || !every(Math.max(1, checkInterval.get()), 0)) {
				return;
			}
			Entity enemy = nearestTarget(range.get(), true, false, true);
			if (enemy == null) {
				return;
			}
			boolean want = mode.get().equals("Always In Range") || isBlockingWithShield(enemy);
			if (want && !isAxe(mainHand())) {
				equipBest(CombatModules::isAxe);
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

		private boolean holding;

		public AutoShield() {
			super("Auto Shield", "Raises a shield in the offhand when an enemy player is looking at you and ready to strike.", Category.COMBAT);
		}

		@Override
		public void onDisable() {
			release(mc());
			holding = false;
		}

		private void release(Minecraft mc) {
			if (mc != null && mc.options != null) {
				setKeyDown(mc.options.keyUse, false);
			}
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				release(mc);
				holding = false;
				return;
			}
			boolean threat = false;
			for (Player enemy : playersInRange(range.get())) {
				if (PlayerData.isFriend(displayName(enemy))) {
					continue;
				}
				if (!entityLookingAtPlayer(enemy, lookAngle.get())) {
					continue;
				}
				if (onlyVsAttackers.get()) {
					ItemStack held = enemy.getMainHandItem();
					if (!(isSword(held) || isAxe(held) || isMace(held))) {
						continue;
					}
				}
				threat = true;
				break;
			}
			if (!threat && vsArrows.get()) {
				for (Entity e : entities()) {
					String cn = e.getClass().getSimpleName();
					if (!cn.contains("Arrow") && !cn.contains("Trident")) {
						continue;
					}
					if (distance(mc.player, e) > 10) {
						continue;
					}
					Vec3 toPlayer = mc.player.position().subtract(e.position());
					if (toPlayer.lengthSqr() > 1.0E-4
							&& toPlayer.normalize().dot(e.getDeltaMovement()) > 0) {
						threat = true;
						break;
					}
				}
			}
			if (threat) {
				if (isTotem(offHand()) && !overrideTotem.get()) {
					release(mc);
					holding = false;
					return;
				}
				if (!isShield(offHand())) {
					ensureInOffHand(CombatModules::isShield);
				}
				if (isShield(offHand())) {
					setKeyDown(mc.options.keyUse, true);
					holding = true;
				}
			} else if (holding) {
				release(mc);
				holding = false;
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

		private int nextSlot;

		public AutoArmor() {
			super("Auto Armor", "Combat-speed armour fitting: equips better armour pieces from the inventory, prioritised at low health.", Category.COMBAT);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc) || !every(Math.max(2, interval.get()), 0)) {
				return;
			}
			float pct = mc.player.getHealth() / Math.max(1.0f, mc.player.getMaxHealth()) * 100.0f;
			if (!always.get() && pct > healthPercent.get()) {
				return;
			}
			// One armour slot per check keeps click sequences server-paced.
			int[] armourMenuSlots = {5, 6, 7, 8}; // head, chest, legs, boots
			String[] suffixes = {"_helmet", "_chestplate", "_leggings", "_boots"};
			int menuSlot = armourMenuSlots[nextSlot % 4];
			String suffix = suffixes[nextSlot % 4];
			nextSlot++;
			ItemStack current = menuStack(menuSlot);
			int currentScore = current.isEmpty() ? -1 : tierScore(itemPath(current));
			float currentDur = current.isEmpty() || current.getMaxDamage() <= 0 ? 1.0f
					: 1.0f - (float) current.getDamageValue() / current.getMaxDamage();
			int best = -1;
			int bestScore = currentScore;
			for (int i = 9; i <= 44; i++) {
				ItemStack s = menuStack(i);
				if (s.isEmpty() || !itemPath(s).endsWith(suffix)) {
					continue;
				}
				int score = tierScore(itemPath(s));
				float dur = s.getMaxDamage() <= 0 ? 1.0f
						: 1.0f - (float) s.getDamageValue() / s.getMaxDamage();
				boolean betterTier = score > bestScore;
				boolean sameTierFresher = score == currentScore && !current.isEmpty()
						&& dur > currentDur + 0.05f;
				if (betterTier || sameTierFresher) {
					bestScore = Math.max(bestScore, score);
					best = i;
				}
			}
			if (best >= 0) {
				swapMenuSlots(menuSlot, best);
			}
		}
	}

	// =============================================================================
	// 8. Auto Potion
	// =============================================================================
	public static final class AutoPotion extends Module {
		private final Setting.IntSetting healthPercent = int_("Health Percent", 45, 1, 100);
		private final Setting.ChoiceSetting buff = choice("Buff", "None", "None", "Strength", "Speed", "Resistance");
		private final Setting.BoolSetting splash = bool("Throw Splash Potions", true);
		private final Setting.IntSetting drinkTicks = int_("Drink Duration", 32, 8, 80);

		private int drinking;

		public AutoPotion() {
			super("Auto Potion", "Drinks healing potions at low health and tops up Strength/Speed/Resistance buffs before they expire.", Category.COMBAT);
		}

		@Override
		public void onDisable() {
			drinking = 0;
			release(mc());
		}

		private void release(Minecraft mc) {
			if (mc != null && mc.options != null) {
				setKeyDown(mc.options.keyUse, false);
			}
		}

		private boolean hasEffect(String namePart) {
			for (var effect : activeEffects()) {
				if (effectName(effect).contains(namePart)) {
					return effect.getDuration() > 200;
				}
			}
			return false;
		}

		private boolean tryUseNamed(String namePart, boolean throwIt) {
			if (equipBest(s -> itemPath(s).contains("potion")
					&& s.getHoverName().getString().toLowerCase().contains(namePart.toLowerCase()))) {
				setKeyDown(mc().options.keyUse, true);
				drinking = throwIt ? 2 : drinkTicks.get();
				return true;
			}
			return false;
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			if (drinking > 0) {
				drinking--;
				if (drinking == 0) {
					release(mc);
				}
				return;
			}
			float pct = mc.player.getHealth() / Math.max(1.0f, mc.player.getMaxHealth()) * 100.0f;
			if (pct <= healthPercent.get()) {
				// Prefer splash healing thrown up when enabled, otherwise drink.
				if (splash.get()) {
					// Pitch up BEFORE the throw so the arc goes overhead.
					float prevPitch = mc.player.getXRot();
					mc.player.setXRot(-75.0f);
					if (tryUseNamed("healing", true)) {
						return;
					}
					mc.player.setXRot(prevPitch);
				}
				if (tryUseNamed("healing", false)) {
					return;
				}
			}
			String wanted = buff.get();
			if (!wanted.equals("None") && !hasEffect(wanted.toLowerCase())) {
				tryUseNamed(wanted.toLowerCase(), false);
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

		private int timer;

		public AutoPearl() {
			super("Auto Pearl", "Throws an ender pearl to escape at low health or reposition onto a nearby enemy.", Category.COMBAT);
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
			if (!equipPreferred("ender_pearl")) {
				return;
			}
			if (throwAtEnemy.get() && enemy != null) {
				Vec3 aim = enemy.position().add(enemy.getDeltaMovement().scale(12));
				rotateToward(aim, 1.0, true);
				mc.player.setXRot(mc.player.getXRot() - 18.0f);
			} else if (enemy != null) {
				// Aim away from the threat, slightly upward.
				Vec3 away = mc.player.position().subtract(enemy.position());
				if (away.lengthSqr() < 1.0E-4) {
					Vec3 look = lookVector(mc.player);
					away = new Vec3(-look.x, 0, -look.z);
					if (away.lengthSqr() < 1.0E-4) {
						away = new Vec3(0, 0, -1);
					}
				}
				Vec3 aim = mc.player.getEyePosition().add(away.normalize().scale(10)).add(new Vec3(0, 4, 0));
				rotateToward(aim, 1.0, true);
				mc.player.setXRot(mc.player.getXRot() - 12.0f);
			} else {
				mc.player.setXRot(-35.0f);
			}
			if (useMainHand()) {
				timer = cooldown.get();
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

		private int timer;
		private int previousSlot = -1;

		public AutoWeb() {
			super("Auto Web", "Places a cobweb at a nearby target's feet to slow them down (restores your previous hotbar slot afterwards).", Category.COMBAT);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			if (timer > 0) {
				timer--;
				if (timer == 0 && restoreSlot.get() && previousSlot >= 0) {
					selectHotbar(previousSlot);
					previousSlot = -1;
				}
				return;
			}
			Entity target = nearestTarget(range.get(), true, true, true);
			if (target == null) {
				return;
			}
			previousSlot = selectedHotbarIndex();
			if (!equipPreferred("cobweb")) {
				previousSlot = -1;
				return;
			}
			BlockPos feet = BlockPos.containing(target.getX(), target.getY() + 0.1, target.getZ());
			BlockHitResult face = findPlacementFace(feet);
			boolean placed = false;
			if (face != null && isAir(feet)) {
				rotateToward(Vec3.atCenterOf(feet), 0.9, true);
				placed = useOnBlock(face.getBlockPos(), face.getDirection());
			} else if (isSolidBlock(feet.below())) {
				placed = useOnBlock(feet.below(), net.minecraft.core.Direction.UP);
			}
			if (placed) {
				if (delay.get() <= 0 && restoreSlot.get() && previousSlot >= 0) {
					selectHotbar(previousSlot);
					previousSlot = -1;
				}
				timer = delay.get();
			} else {
				previousSlot = -1;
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
		private final Setting.BoolSetting trapAbove = bool("Also Trap Above", false);

		private int timer;
		private int index;

		public AutoTrap() {
			super("Auto Trap", "Encloses a nearby target's feet (and optionally head) in blocks.", Category.COMBAT);

		}

		private Predicate<ItemStack> blockPredicate() {
			return switch (block.get()) {
				case "Crying Obsidian" -> s -> itemPath(s).equals("crying_obsidian");
				case "Cobblestone" -> s -> itemPath(s).equals("cobblestone");
				case "Netherrack" -> s -> itemPath(s).equals("netherrack");
				default -> s -> itemPath(s).equals("obsidian");
			};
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
			if (target == null) {
				return;
			}
			BlockPos feet = BlockPos.containing(target.getX(), target.getY() + 0.1, target.getZ());
			List<BlockPos> cells = new ArrayList<>();
			int[][] sides = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
			for (int[] side : sides) {
				cells.add(feet.offset(side[0], 0, side[1]));
			}
			if (trapAbove.get()) {
				for (int[] side : sides) {
					cells.add(feet.offset(side[0], 1, side[1]));
				}
				cells.add(feet.above());
			}
			cells.sort(java.util.Comparator.comparingDouble(
					c -> Vec3.atCenterOf(c).distanceToSqr(mc.player.position())));
			if (cells.isEmpty()) {
				return;
			}
			BlockPos cell = cells.get(index % cells.size());
			index++;
			if (!isAir(cell)) {
				return;
			}
			if (!equipBest(blockPredicate())) {
				return;
			}
			BlockHitResult face = findPlacementFace(cell);
			if (face != null && distance(mc.player, target) <= range.get() + 2) {
				rotateToward(Vec3.atCenterOf(cell), 0.9, true);
				if (useOnBlock(face.getBlockPos(), face.getDirection())) {
					timer = delay.get();
				}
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

		private int state;
		private int timer;
		private int charged;
		private BlockPos anchorPos;
		private Entity target;

		public AutoAnchor() {
			super("Auto Anchor", "Respawn-anchor trap cycle: places an anchor by the target, charges it with glowstone, then detonates it outside the Nether.", Category.COMBAT);
		}

		@Override
		public void onDisable() {
			state = 0;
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

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			if (timer > 0) {
				timer--;
				return;
			}
			switch (state) {
				case 0 -> {
					if (inNether(mc)) {
						return; // anchors are safe (useless) in the Nether
					}
					target = nearestTarget(range.get(), true, false, skipFriends.get());
					if (target == null) {
						return;
					}
					BlockPos feet = BlockPos.containing(target.getX(), target.getY() + 0.1, target.getZ());
					int[][] sides = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
					boolean placed = false;
					for (int[] side : sides) {
						BlockPos cell = feet.offset(side[0], 0, side[1]);
						if (!isAir(cell)) {
							continue;
						}
						if (!equipPreferred("respawn_anchor")) {
							return;
						}
						BlockHitResult face = findPlacementFace(cell);
						if (face != null) {
							rotateToward(Vec3.atCenterOf(cell), 1.0, true);
							if (useOnBlock(face.getBlockPos(), face.getDirection())) {
								anchorPos = cell;
								placed = true;
								break;
							}
						}
					}
					if (placed) {
						state = 1;
						charged = 0;
						timer = delay.get();
					}
				}
				case 1 -> {
					if (anchorPos == null || !blockPathAt(anchorPos).contains("respawn_anchor")) {
						state = 0;
						return;
					}
					if (charged < charges.get()) {
						if (!equipPreferred("glowstone")) {
							state = 0;
							return;
						}
						rotateToward(Vec3.atCenterOf(anchorPos), 1.0, true);
						if (useOnBlock(anchorPos, net.minecraft.core.Direction.UP)) {
							charged++;
						}
						timer = delay.get();
					} else {
						state = 2;
						timer = delay.get();
					}
				}
				case 2 -> {
					// Detonate anywhere except the Nether (where anchors are safe).
					if (anchorPos != null && !inNether(mc)) {
						rotateToward(Vec3.atCenterOf(anchorPos), 1.0, true);
						useOnBlock(anchorPos, net.minecraft.core.Direction.UP);
					}
					state = 0;
					anchorPos = null;
					charged = 0;
					timer = delay.get();
				}
				default -> state = 0;
			}
		}
	}

	// =============================================================================
	// 13. Auto Gap
	// =============================================================================
	public static final class AutoGap extends Module {
		private final Setting.IntSetting healthPercent = int_("Health Percent", 50, 1, 100);
		private final Setting.ChoiceSetting mode = choice("Mode", "Low Health", "Low Health", "Missing Absorption");
		private final Setting.BoolSetting enchantedFirst = bool("Enchanted Apple First", true);

		private int eating;

		public AutoGap() {
			super("Auto Gap", "Eats a golden apple (enchanted when preferred) at low health or when absorption is missing.", Category.COMBAT);
		}

		@Override
		public void onDisable() {
			eating = 0;
			release(mc());
		}

		private void release(Minecraft mc) {
			if (mc != null && mc.options != null) {
				setKeyDown(mc.options.keyUse, false);
			}
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			if (eating > 0) {
				eating--;
				if (eating == 0) {
					release(mc);
				}
				return;
			}
			boolean want;
			if (mode.get().equals("Missing Absorption")) {
				want = mc.player.getAbsorptionAmount() <= 0.0f;
			} else {
				float pct = mc.player.getHealth() / Math.max(1.0f, mc.player.getMaxHealth()) * 100.0f;
				want = pct <= healthPercent.get();
			}
			if (!want) {
				return;
			}
			boolean equipped = enchantedFirst.get()
					? equipPreferred("enchanted_golden_apple", "golden_apple")
					: equipPreferred("golden_apple", "enchanted_golden_apple");
			if (equipped) {
				setKeyDown(mc.options.keyUse, true);
				eating = 34;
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

		private int eating;

		public AutoEat() {
			super("Auto Eat", "Automatically eats the best food in your inventory when hunger (or saturation) runs low.", Category.COMBAT);
		}

		@Override
		public void onDisable() {
			eating = 0;
			release(mc());
		}

		private void release(Minecraft mc) {
			if (mc != null && mc.options != null) {
				setKeyDown(mc.options.keyUse, false);
			}
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			if (eating > 0) {
				eating--;
				if (hunger() >= 20 || eating <= 0) {
					release(mc);
					eating = 0;
				}
				return;
			}
			boolean want = hunger() <= hungerThreshold.get()
					|| (saturationTrigger.get() && saturation() < 2.0f && hunger() < 20);
			if (!want) {
				return;
			}
			// Pick the most nourishing food available.
			int best = -1;
			int bestValue = 0;
			for (int i = 5; i <= 45; i++) {
				ItemStack s = menuStack(i);
				if (isFood(s)) {
					int v = foodValue(s);
					if (v > bestValue) {
						bestValue = v;
						best = i;
					}
				}
			}
			if (best < 0) {
				return;
			}
			if (!equipSlot(best)) {
				// Best food is in the main inventory: start eating with
				// whatever is in hand; the next scans will try again.
				setKeyDown(mc.options.keyUse, true);
				eating = maxEatTicks.get();
				return;
			}
			setKeyDown(mc.options.keyUse, true);
			eating = maxEatTicks.get();
		}
	}

	// =============================================================================
	// 15. Auto Refill
	// =============================================================================
	public static final class AutoRefill extends Module {
		private final Setting.IntSetting interval = int_("Check Interval", 20, 5, 200);
		private final Setting.IntSetting minimum = int_("Minimum Count", 8, 1, 64);
		private final Setting.BoolSetting includeOffhand = bool("Include Offhand Stack", false);

		private int cursor;

		public AutoRefill() {
			super("Auto Refill", "Tops up hotbar stacks from matching items in the main inventory (one transfer per interval).", Category.COMBAT);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc) || !every(Math.max(2, interval.get()), 0)) {
				return;
			}
			int slots = includeOffhand.get() ? 10 : 9;
			for (int attempt = 0; attempt < slots; attempt++) {
				int hotbar = cursor % slots;
				cursor++;
				int menuSlot = hotbar == 9 ? 45 : 36 + hotbar;
				ItemStack stack = menuStack(menuSlot);
				if (stack.isEmpty() || stack.getCount() >= stack.getMaxStackSize() || stack.getCount() >= minimum.get()) {
					continue;
				}
				for (int i = 9; i <= 35; i++) {
					ItemStack candidate = menuStack(i);
					if (!candidate.isEmpty() && candidate.getItem() == stack.getItem()) {
						clickSlot(i, 0, ContainerInput.QUICK_MOVE);
						return;
					}
				}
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

		public AutoSwap() {
			super("Auto Swap", "Swaps in a fresh weapon when the held weapon's durability runs critically low (break-swap).", Category.COMBAT);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc) || !every(Math.max(1, interval.get()), 0)) {
				return;
			}
			ItemStack held = mainHand();
			boolean needsSwap;
			if (held.isEmpty()) {
				needsSwap = true;
			} else if (held.getMaxDamage() > 10) {
				float remaining = 1.0f - (float) held.getDamageValue() / held.getMaxDamage();
				boolean isWeapon = isSword(held) || isAxe(held) || isMace(held)
						|| itemPath(held).contains("pickaxe") || itemPath(held).contains("shovel")
						|| itemPath(held).contains("hoe");
				needsSwap = isWeapon && remaining * 100.0f <= durabilityPercent.get();
			} else {
				needsSwap = false;
			}
			if (!needsSwap) {
				return;
			}
			if (useOffhandWeapon.get()) {
				ItemStack off = offHand();
				if (isSword(off) || isAxe(off) || isMace(off)) {
					swapMenuSlots(45, 36 + selectedHotbarIndex());
					return;
				}
			}
			equipBest(s -> isSword(s) || isAxe(s) || isMace(s));
		}
	}

	// =============================================================================
	// 17. Auto Sprint
	// =============================================================================
	public static final class AutoSprint extends Module {
		private final Setting.IntSetting hungerMinimum = int_("Hunger Minimum", 6, 0, 20);
		private final Setting.BoolSetting onlyForward = bool("Only While Moving Forward", true);
		private boolean sprinting;

		public AutoSprint() {
			super("Auto Sprint", "Holds sprint while you move (and while hunger allows).", Category.COMBAT);
		}

		@Override
		public void onDisable() {
			setSprint(mc(), false);
			sprinting = false;
		}

		private void setSprint(Minecraft mc, boolean down) {
			if (mc != null && mc.options != null) {
				setKeyDown(mc.options.keySprint, down);
			}
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				setSprint(mc, false);
				sprinting = false;
				return;
			}
			boolean moving = !onlyForward.get() || isKeyDown(mc.options.keyUp);
			boolean want = moving && hunger() > hungerMinimum.get();
			if (want != sprinting) {
				setSprint(mc, want);
				sprinting = want;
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

		private int phase;
		private int timer;
		private boolean wasMoving;

		public AutoWTap() {
			super("Auto W-Tap", "Briefly releases W/sprint each time you land a hit so sprint knockback resets, then re-engages.", Category.COMBAT);
		}

		@Override
		public void onDisable() {
			phase = 0;
			timer = 0;
			Minecraft mc = mc();
			if (mc != null && mc.options != null) {
				setKeyDown(mc.options.keySprint, false);
			}
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			switch (phase) {
				case 0 -> {
					boolean attacking = isKeyDown(mc.options.keyAttack);
					Entity target = nearestTarget(range.get(), true, true, true);
					boolean inFront = target != null && angleTo(target) < 40;
					if (attacking && inFront && attackStrength(0.5f) >= 0.9f) {
						wasMoving = isKeyDown(mc.options.keyUp);
						setKeyDown(mc.options.keySprint, false);
						setKeyDown(mc.options.keyUp, false);
						phase = 1;
						timer = releaseTicks.get();
					}
				}
				case 1 -> {
					if (--timer <= 0) {
						if (isKeyDown(mc.options.keyUp) || wasMoving) {
							setKeyDown(mc.options.keyUp, true);
						}
						setKeyDown(mc.options.keySprint, isKeyDown(mc.options.keySprint) || wasMoving);
						phase = 2;
						timer = cooldown.get();
					}
				}
				case 2 -> {
					if (--timer <= 0) {
						phase = 0;
					}
				}
				default -> phase = 0;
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

		public AutoCrit() {
			super("Auto Crit", "Times attacks for the falling crit window (and hops to open it when grounded).", Category.COMBAT);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			Entity target = crosshairEntity();
			if (target == null || distance(mc.player, target) > range.get()) {
				target = nearestTarget(range.get(), true, true, true);
				if (target == null || angleTo(target) > 35) {
					return;
				}
			}
			if (requireAttackKey.get() && !isKeyDown(mc.options.keyAttack)) {
				return;
			}
			if (!(target instanceof LivingEntity)) {
				return;
			}
			boolean falling = !onGroundField(mc.player) && mc.player.getDeltaMovement().y < 0;
			if (falling && attackStrength(0.5f) * 100.0f >= cooldownPercent.get()) {
				rotateToward(target.getEyePosition(), 0.7, true);
				attack(target);
			} else if (autoJump.get() && onGroundField(mc.player)) {
				jump();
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

		private int revertTimer;
		private int previousSlot = -1;

		public AutoShieldBreak() {
			super("Auto Shield Break", "Swaps to the best axe and disables a blocking target's shield, then restores your previous weapon.", Category.COMBAT);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			if (revertTimer > 0) {
				revertTimer--;
				if (revertTimer == 0 && revert.get() && previousSlot >= 0) {
					selectHotbar(previousSlot);
					previousSlot = -1;
				}
				return;
			}
			Entity target = nearestTarget(range.get(), true, false, true);
			if (target == null || !isBlockingWithShield(target)) {
				return;
			}
			if (!isAxe(mainHand())) {
				previousSlot = selectedHotbarIndex();
				if (!equipBest(CombatModules::isAxe)) {
					previousSlot = -1;
					return;
				}
			}
			rotateToward(target.getEyePosition(), 0.9, true);
			if (attackStrength(0.5f) >= 0.8f) {
				attack(target);
				revertTimer = revertTicks.get();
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

		public TriggerBot() {
			super("Trigger Bot", "Attacks automatically when the crosshair is over a valid target and the swing is charged.", Category.COMBAT);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			if (requireAttackKey.get() && !isKeyDown(mc.options.keyAttack)) {
				return;
			}
			Entity target = crosshairEntity();
			if (target == null || target == mc.player || !target.isAlive()) {
				return;
			}
			if (playersOnly.get() && !(target instanceof Player)) {
				return;
			}
			if (target instanceof Player && PlayerData.isFriend(displayName(target))) {
				return;
			}
			if (distance(mc.player, target) > range.get()) {
				return;
			}
			if (requireLos.get() && !hasLineOfSight(target)) {
				return;
			}
			if (attackStrength(0.5f) * 100.0f >= strengthPercent.get()) {
				attack(target);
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

		public AimAssist() {
			super("Aim Assist", "Gently pulls your aim toward the nearest target inside your FOV while you attack.", Category.COMBAT);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			if (onlyAttacking.get() && !isKeyDown(mc.options.keyAttack) && !isKeyDown(mc.options.keyUse)) {
				return;
			}
			Entity target = null;
			double bestAngle = fov.get();
			for (Entity e : entitiesInRange(range.get())) {
				if (!(e instanceof LivingEntity)) {
					continue;
				}
				if (!includeMobs.get() && !(e instanceof Player)) {
					continue;
				}
				if (e instanceof Player && PlayerData.isFriend(displayName(e))) {
					continue;
				}
				double a = angleTo(e);
				if (a < bestAngle) {
					bestAngle = a;
					target = e;
				}
			}
			if (target == null) {
				return;
			}
			rotateToward(target.getEyePosition(), smoothness.get(), true);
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

		private String cachedName = "";
		private float cachedHealth;
		private float cachedMaxHealth = 1.0f;
		private double cachedDistance;
		private boolean hasCached;

		public TargetHUD() {
			super("Target HUD", "Shows the current target's name, health bar and distance.", Category.COMBAT);
		}

		@Override
		public void onTick(Minecraft mc) {
			hasCached = false;
			if (!ready(mc)) {
				return;
			}
			Entity target = currentTarget(mc);
			if (target == null || !(target instanceof LivingEntity living)) {
				return;
			}
			cachedName = displayName(target);
			cachedHealth = living.getHealth();
			cachedMaxHealth = living.getMaxHealth();
			cachedDistance = distance(mc.player, target);
			hasCached = true;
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

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null) {
				return;
			}
			if (!hasCached) {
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
			int h = 30;
			Ctx.fill(graphics, x - 4, y - 4, x + w + 4, y + h + 4, 0xB0101016);
			Ctx.outline(graphics, x - 4, y - 4, w + 8, h + 8, ThemeAccent());
			int line = y;
			if (showName.get()) {
				Ctx.drawText(graphics, cachedName, x, line, 0xFFFFFFFF);
				line += 10;
			}
			if (showHealth.get()) {
				float frac = Math.max(0, Math.min(1, cachedHealth / Math.max(1.0f, cachedMaxHealth)));
				int bh = 6;
				Ctx.fill(graphics, x, line, x + w, line + bh, 0xFF333340);
				int color = frac > 0.5f ? 0xFF44DD66 : frac > 0.25f ? 0xFFFFAA22 : 0xFFFF3344;
				Ctx.fill(graphics, x, line, x + (int) (w * frac), line + bh, color);
				String hp = Math.round(cachedHealth * 10) / 10.0 + " / " + Math.round(cachedMaxHealth);
				Ctx.drawCenteredText(graphics, hp, x + w / 2, line - 1, 0xFFFFFFFF);
				line += bh + 3;
			}
			if (showDistance.get()) {
				Ctx.drawText(graphics, formatDistance(cachedDistance) + "m", x, line, 0xFFAAAAAA);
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

		private int switchTimer;
		private int switchIndex;

		public KillAura() {
			super("Kill Aura", "Attacks the best target in range/FOV with rotation assist (multi-target optional). Authorized testing only.", Category.COMBAT);
		}

		@Override
		public void onDisable() {
			lastTarget = null;
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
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
			if (candidates.isEmpty()) {
				lastTarget = null;
				return;
			}
			Entity target;
			if (multi.get()) {
				target = candidates.get(0);
				lastTarget = target;
				for (Entity e : candidates) {
					rotateFor(mc, e);
				}
				if (attackStrength(0.5f) * 100.0f >= strengthPercent.get()) {
					for (Entity e : candidates) {
						attack(e);
					}
				}
				return;
			}
			if (switchTimer > 0) {
				switchTimer--;
			}
			if (lastTarget == null || !candidates.contains(lastTarget)
					|| (lastTarget instanceof LivingEntity living && living.getHealth() <= 0)) {
				switchIndex = (switchIndex + 1) % candidates.size();
				target = candidates.get(switchIndex);
				switchTimer = 40;
			} else if (switchTimer <= 0) {
				// Sticky timeout: pick the nearest other candidate.
				Entity nearest = candidates.get(0);
				double nd = Double.MAX_VALUE;
				for (Entity e : candidates) {
					if (e == lastTarget) {
						continue;
					}
					double d = distance(mc.player, e);
					if (d < nd) {
						nd = d;
						nearest = e;
					}
				}
				target = nearest;
				switchTimer = 40;
			} else {
				target = lastTarget;
			}
			lastTarget = target;
			rotateFor(mc, target);
			if (attackStrength(0.5f) * 100.0f >= strengthPercent.get()) {
				attack(target);
			}
		}

		private void rotateFor(Minecraft mc, Entity target) {
			switch (rotation.get()) {
				case "Snap" -> rotateToward(target.getEyePosition(), 1.0, true);
				case "None" -> {
				}
				default -> rotateToward(target.getEyePosition(), smoothness.get(), true);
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

		private int timer;
		private int index;

		public Surround() {
			super("Surround", "Automatically places blast-resistant blocks around your feet (optional second layer).", Category.COMBAT);
		}

		private Predicate<ItemStack> blockPredicate() {
			return switch (block.get()) {
				case "Crying Obsidian" -> s -> itemPath(s).equals("crying_obsidian");
				case "Bedrock" -> s -> itemPath(s).equals("bedrock");
				case "Cobblestone" -> s -> itemPath(s).equals("cobblestone");
				default -> s -> itemPath(s).equals("obsidian");
			};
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
			BlockPos feet = BlockPos.containing(mc.player.getX(), mc.player.getY(), mc.player.getZ());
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
			BlockPos cell = null;
			for (int attempt = 0; attempt < cells.size(); attempt++) {
				BlockPos next = cells.get((index + attempt) % cells.size());
				if (isAir(next)) {
					cell = next;
					index++;
					break;
				}
			}
			if (cell == null) {
				return;
			}
			if (!equipBest(blockPredicate())) {
				return;
			}
			BlockHitResult face = findPlacementFace(cell);
			if (face == null) {
				return;
			}
			if (rotate.get()) {
				rotateToward(Vec3.atCenterOf(cell), 1.0, true);
			}
			if (useOnBlock(face.getBlockPos(), face.getDirection())) {
				timer = delay.get();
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

		private int timer;

		public HoleSnap() {
			super("Hole Snap", "Snaps you into the nearest safe hole (solid floor and walls) within the search radius.", Category.COMBAT);
		}

		private boolean isHole(BlockPos feet) {
			if (!isAir(feet) || !isAir(feet.above()) || !isSolidBlock(feet.below())) {
				return false;
			}
			if (requireBlast.get() && !isBlastResistant(feet.below())) {
				return false;
			}
			int[][] sides = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
			for (int[] side : sides) {
				BlockPos wall = feet.offset(side[0], 0, side[1]);
				BlockPos wallTop = wall.above();
				if (!isSolidBlock(wall) || !isSolidBlock(wallTop)) {
					return false;
				}
				if (requireBlast.get() && !isBlastResistant(wall)) {
					return false;
				}
			}
			return true;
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
			BlockPos origin = BlockPos.containing(mc.player.getX(), mc.player.getY(), mc.player.getZ());
			BlockPos best = null;
			double bestDist = Double.MAX_VALUE;
			int r = radius.get();
			for (int y = -1; y <= 1; y++) {
				for (int z = -r; z <= r; z++) {
					for (int x = -r; x <= r; x++) {
						BlockPos candidate = new BlockPos(origin.getX() + x, origin.getY() + y, origin.getZ() + z);
						if (isHole(candidate)) {
							double d = Vec3.atCenterOf(candidate).distanceTo(mc.player.position());
							if (d < bestDist) {
								bestDist = d;
								best = candidate;
							}
						}
					}
				}
			}
			if (best != null && bestDist > 0.01 && mc.player.getDeltaMovement().y > -0.5) {
				mc.player.setPos(best.getX() + 0.5, best.getY(), best.getZ() + 0.5);
				mc.player.setDeltaMovement(0, 0, 0);
				timer = cooldown.get();
				PlayerData.logEvent("Hole snap to " + best.getX() + "," + best.getY() + "," + best.getZ());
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

		private final Map<java.util.UUID, Boolean> hadTotem = new HashMap<>();

		public TotemCounter() {
			super("Totem Counter", "Counts totem pops per player (totem leaves the offhand while they survive) with a HUD leaderboard.", Category.COMBAT);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			if (!every(3, 0)) {
				return;
			}
			for (Player other : playersInRange(range.get())) {
				boolean has = isTotem(other.getOffhandItem());
				Boolean before = hadTotem.put(other.getUUID(), has);
				if (Boolean.TRUE.equals(before) && !has && other.isAlive() && other.getHealth() > 0) {
					int pops = PlayerData.recordTotemPop(displayName(other));
					if (notify.get()) {
						Notifications.push(displayName(other) + " popped totem (x" + pops + ")");
					}
				}
			}
			if (every(200, 0)) {
				Set<java.util.UUID> alive = new HashSet<>();
				for (Player other : playersInRange(range.get())) {
					alive.add(other.getUUID());
				}
				hadTotem.keySet().retainAll(alive);
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null || !hud.get()) {
				return;
			}
			List<Map.Entry<String, Integer>> entries = new ArrayList<>(PlayerData.totemPops.entrySet());
			entries.removeIf(e -> !showOwn.get() && e.getKey().equalsIgnoreCase("you"));
			entries.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
			if (entries.isEmpty()) {
				return;
			}
			int x = 8;
			int y = 120;
			int w = 130;
			int h = Math.min(6, entries.size()) * 11 + 8;
			Ctx.fill(graphics, x, y, x + w, y + h, 0xB0101016);
			Ctx.drawText(graphics, "Totem Counter", x + 4, y + 2, Theme.accent());
			int line = y + 13;
			for (int i = 0; i < Math.min(6, entries.size()); i++) {
				var e = entries.get(i);
				Ctx.drawText(graphics, e.getKey() + "  x" + e.getValue(), x + 4, line, 0xFFCCCCCC);
				line += 11;
			}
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

		private double bestTargetDamage;
		private double bestSelfDamage;
		private Vec3 bestCrystalPos;

		public CrystalPrediction() {
			super("Crystal Prediction", "Predicts end-crystal damage to the nearest enemy and to yourself before you commit.", Category.COMBAT);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			bestCrystalPos = null;
			bestTargetDamage = 0;
			bestSelfDamage = 0;
			Entity target = nearestTarget(range.get(), true, false, true);
			if (target == null) {
				return;
			}
			for (Entity e : entitiesInRange(range.get())) {
				if (!isCrystal(e)) {
					continue;
				}
				double dmg = crystalDamage(e.position(), target, 6.0);
				if (dmg > bestTargetDamage) {
					bestTargetDamage = dmg;
					bestCrystalPos = e.position();
					bestSelfDamage = crystalDamage(e.position(), mc.player, 6.0);
				}
			}
			if (bestSpot.get() && bestCrystalPos == null) {
				BlockPos feet = BlockPos.containing(target.getX(), target.getY(), target.getZ());
				for (int dx = -2; dx <= 2; dx++) {
					for (int dz = -2; dz <= 2; dz++) {
						BlockPos base = new BlockPos(feet.getX() + dx, feet.getY(), feet.getZ() + dz);
						if (isBlastResistant(base) && isAir(base.above())) {
							Vec3 pos = Vec3.atCenterOf(base.above());
							double dmg = crystalDamage(pos, target, 6.0);
							if (dmg > bestTargetDamage) {
								bestTargetDamage = dmg;
								bestCrystalPos = pos;
								bestSelfDamage = crystalDamage(pos, mc.player, 6.0);
							}
						}
					}
				}
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null || bestCrystalPos == null) {
				return;
			}
			if (marker.get()) {
				var proj = project(mc, graphics, bestCrystalPos);
				if (proj.visible()) {
					int color = bestTargetDamage >= 10 ? 0xFF44FF66 : bestTargetDamage >= 5 ? 0xFFFFAA22 : 0xFFFF4444;
					drawMarker(graphics, proj.x(), proj.y(), 4, color);
					String label = String.valueOf(Math.round(bestTargetDamage * 10) / 10.0)
							+ (showSelf.get() ? " (self " + Math.round(bestSelfDamage * 10) / 10.0 + ")" : "");
					drawText(graphics, label, (int) proj.x() + 6, (int) proj.y() - 4, 0xFFFFFFFF);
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

		private Entity targetBelow;
		private double predictedFall;
		private double currentSmash;
		private double landingDamage;
		private double ownFall;
		private double prevY = Double.NaN;

		public MacePrediction() {
			super("Mace Prediction", "Estimates mace smash damage now and at the predicted landing fall distance onto the target below.", Category.COMBAT);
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

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			double dy = Double.isNaN(prevY) ? 0.0 : Math.max(0.0, prevY - mc.player.getY());
			if (onGroundField(mc.player)) {
				ownFall = 0;
			} else {
				ownFall += dy;
			}
			prevY = mc.player.getY();
			currentSmash = maceDamage(ownFall);
			targetBelow = null;
			landingDamage = 0;
			predictedFall = ownFall;
			for (Entity e : entitiesInRange(range.get())) {
				if (!(e instanceof LivingEntity) || e.getY() >= mc.player.getY()) {
					continue;
				}
				double horizontal = Math.hypot(e.getX() - mc.player.getX(), e.getZ() - mc.player.getZ());
				if (horizontal > 2.5) {
					continue;
				}
				// Simulate the fall to the target's height with vanilla gravity/drag.
				double y = mc.player.getY();
				double vy = mc.player.getDeltaMovement().y;
				double fall = ownFall;
				for (int t = 0; t < 200 && y > e.getY(); t++) {
					vy = (vy - 0.08) * 0.98;
					y += vy;
					if (vy < 0) {
						fall -= vy;
					}
				}
				if (targetBelow == null || fall > predictedFall) {
					targetBelow = e;
					predictedFall = fall;
					landingDamage = maceDamage(fall);
				}
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null) {
				return;
			}
			int x = graphics.guiWidth() / 2 + 12;
			int y = graphics.guiHeight() / 2 - 40;
			Ctx.fill(graphics, x - 4, y - 4, x + 170, y + 30, 0xB0101016);
			int line = y;
			if (showCurrent.get()) {
				Ctx.drawText(graphics, "Mace now: ~" + Math.round(currentSmash * 10) / 10.0, x, line, 0xFFFFFFFF);
				line += 11;
			}
			if (showLanding.get() && targetBelow != null) {
				Ctx.drawText(graphics, "Landing on " + displayName(targetBelow) + ": ~"
						+ Math.round(landingDamage * 10) / 10.0 + " (fall " + Math.round(predictedFall * 10) / 10.0 + "m)",
						x, line, 0xFFFFCC55);
				var proj = project(mc, graphics, targetBelow);
				if (proj.visible()) {
					drawMarker(graphics, proj.x(), proj.y(), 5, 0xFFFFCC55);
				}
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

		private final List<Vec3> trajectory = new ArrayList<>();
		private double closestApproach = -1;
		private int flightTicks;

		public ProjectilePrediction() {
			super("Projectile Prediction", "Solves the intercept point and simulates the drop/drag arc for pearls, arrows, snowballs and fireballs.", Category.COMBAT);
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

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			trajectory.clear();
			closestApproach = -1;
			Entity target = nearestTarget(range.get(), true, true, true);
			if (target == null) {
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
				for (int t = 0; t < 120; t++) {
					Vec3 predicted = targetPos.add(targetVel.scale(t));
					double d = pos.distanceTo(predicted);
					if (d < bestClosest) {
						bestClosest = d;
						bestTicks = t;
					}
					points.add(new Vec3(pos.x, pos.y, pos.z));
					vel = new Vec3(vel.x * b.drag(), (vel.y - b.gravity()) * b.drag(), vel.z * b.drag());
					pos = pos.add(vel);
					if (isSolidBlock(BlockPos.containing(pos.x, pos.y, pos.z))) {
						break;
					}
				}
				tof = bestTicks;
			}
			trajectory.addAll(points);
			closestApproach = bestClosest;
			flightTicks = bestTicks;
			if (aim.get()) {
				rotateToward(aimPoint, 1.0, true);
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
						drawMarker(graphics, proj.x(), proj.y(), 1, 0xFF55EEFF);
					}
				}
			}
			if (closestApproach >= 0) {
				String text = "Intercept ~" + flightTicks + "t  miss " + formatDistance(closestApproach) + "m";
				int x = graphics.guiWidth() / 2 + 12;
				int y = graphics.guiHeight() / 2 + 14;
				Ctx.fill(graphics, x - 4, y - 4, x + textWidth(text) + 6, y + 13, 0xB0101016);
				drawText(graphics, text, x, y, 0xFF55EEFF);
			}
		}
	}
}
