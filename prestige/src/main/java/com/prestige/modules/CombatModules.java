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
		private int enemySeenTicks;
		private long lastNotifyAt;
		private int lastEquipTick = -1000;

		public AutoSword() {
			super("Auto Sword", "Equips the best sword (or axe/mace fallback) while an enemy player is nearby, with linger hysteresis, tier floor, and no interrupting eating or mining.", Category.COMBAT);
		}

		@Override
		public void onDisable() {
			restoreSlot();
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
					"Enemy: " + (lastEnemy != null ? displayName(lastEnemy) : "-"),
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
			return s -> isAxe(s) && tierScore(itemPath(s)) >= minTierScore.get();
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
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private static final int[] ARMOUR_MENU_SLOTS = {5, 6, 7, 8}; // head, chest, legs, boots
		private static final String[] SUFFIXES = {"_helmet", "_chestplate", "_leggings", "_boots"};

		private int nextSlot;
		private int lastSwapTick = -1000;
		private long swaps;
		private String lastAction = "-";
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
				return;
			}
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
