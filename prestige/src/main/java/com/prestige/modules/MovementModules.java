package com.prestige.modules;

import static com.prestige.core.Ctx.*;

import net.minecraft.client.Minecraft;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

import com.prestige.core.Category;
import com.prestige.core.Module;
import com.prestige.core.Notifications;
import com.prestige.core.PlayerData;
import com.prestige.core.Theme;
import com.prestige.core.Setting;

/**
 * Movement modules 31–40. Flying/speed effects are produced by directly
 * shaping the local player's velocity each tick (no packet spoofing, no
 * anti-cheat evasion); servers may rubber-band or reject movement that
 * exceeds their rules — use only where authorized.
 */
public final class MovementModules {
	private MovementModules() {
	}

	/** Horizontal movement direction from the player's yaw and the movement keys. */
	static Vec3 inputDirection(Minecraft mc, boolean includeVertical) {
		double yaw = Math.toRadians(mc.player.getYRot());
		double sin = Math.sin(yaw);
		double cos = Math.cos(yaw);
		// Forward (south when yaw=0): (-sin, 0, cos). Right: (cos, 0, sin) rotated -90 like vanilla strafe.
		double forward = 0;
		double strafe = 0;
		if (isKeyDown(mc.options.keyUp)) {
			forward += 1;
		}
		if (isKeyDown(mc.options.keyDown)) {
			forward -= 1;
		}
		if (isKeyDown(mc.options.keyRight)) {
			strafe += 1;
		}
		if (isKeyDown(mc.options.keyLeft)) {
			strafe -= 1;
		}
		double x = -sin * forward + cos * strafe;
		double z = cos * forward + sin * strafe;
		double len = Math.hypot(x, z);
		if (len < 1.0E-4) {
			return new Vec3(0, 0, 0);
		}
		x /= len;
		z /= len;
		double y = 0;
		if (includeVertical) {
			if (isKeyDown(mc.options.keyJump)) {
				y += 1;
			}
			if (isKeyDown(mc.options.keyShift)) {
				y -= 1;
			}
		}
		return new Vec3(x, y, z);
	}

	static boolean inLiquid(Minecraft mc, String liquidPathPart) {
		Vec3 pos = mc.player.position();
		BlockPos feet = BlockPos.containing(pos.x, pos.y + 0.1, pos.z);
		if (blockPathAt(feet).contains(liquidPathPart)) {
			return true;
		}
		BlockPos probe = BlockPos.containing(pos.x, pos.y + 0.4, pos.z);
		return blockPathAt(probe).contains(liquidPathPart);
	}

	// =============================================================================
	// 31. Elytra Fly
	// =============================================================================
	public static final class ElytraFly extends Module {
		private final Setting.ChoiceSetting mode = choice("Mode", "While Jump Held", "While Jump Held", "Always");
		private final Setting.DoubleSetting horizontalSpeed = dbl("Horizontal Speed", 0.9, 0.1, 3.0, 0.1);
		private final Setting.DoubleSetting climbSpeed = dbl("Climb Speed", 0.45, 0.05, 1.5, 0.05);
		private final Setting.DoubleSetting descentSpeed = dbl("Descent Speed", 0.35, 0.0, 1.5, 0.05);
		private final Setting.DoubleSetting glidePitchFactor = dbl("Glide Pitch Factor", 0.4, 0.0, 2.0, 0.05);
		private final Setting.BoolSetting autoEquip = bool("Auto Equip Elytra", true);
		private final Setting.DoubleSetting smoothBlend = dbl("Velocity Blend", 0.35, 0.05, 1.0, 0.05);
		private final Setting.DoubleSetting boostMultiplier = dbl("Boost Multiplier", 1.6, 1.0, 3.0, 0.1);
		private final Setting.IntSetting boostTicks = int_("Boost Ticks", 12, 0, 60);
		private final Setting.BoolSetting groundGuard = bool("Ground Guard", true);
		private final Setting.BoolSetting waterGuard = bool("Water Guard", true);
		private final Setting.BoolSetting lookFlight = bool("Look-Direction Flight", false);
		private final Setting.BoolSetting landingAssist = bool("Landing Assist", true);
		private final Setting.DoubleSetting landingSlowRadius = dbl("Landing Slow Radius", 2.0, 0.5, 6.0, 0.25);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private boolean warned;
		private long airtimeTicks;
		private double distanceFlown;
		private int boostRemaining;
		private boolean prevJumpDown;
		private double lastVy;
		private double lastGroundDist = -1;
		private final double[] speedHistory = new double[40];
		private int historyIdx;
		private double maxSpeedSeen;

		public ElytraFly() {
			super("Elytra Fly", "Powered elytra flight: climb with Jump, descend with Sneak, glide forward with your view direction.", Category.MOVEMENT);
		}

		@Override
		public void onDisable() {
			Minecraft mc = mc();
			if (mc != null && mc.player != null) {
				setOnGroundField(mc.player, false);
			}
			boostRemaining = 0;
			prevJumpDown = false;
		}

		private boolean wearingElytra() {
			return itemPath(menuStack(6)).contains("elytra");
		}

		private boolean tryAutoEquip() {
			if (!autoEquip.get() || tickCount % 10 != 0 || menu() != playerMenu()) {
				return false;
			}
			int slot = findMenuSlot(st -> itemPath(st).contains("elytra"));
			if (slot >= 0 && slot != 6) {
				swapMenuSlots(slot, 6);
				return true;
			}
			return false;
		}

		/** Edge-triggered "just pressed Jump" for the boost burst. */
		private boolean jumpJustPressed(Minecraft mc) {
			boolean down = isKeyDown(mc.options.keyJump);
			boolean edge = down && !prevJumpDown;
			prevJumpDown = down;
			return edge;
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			boolean jumpEdge = jumpJustPressed(mc);
			boolean active = mode.get().equals("Always") || isKeyDown(mc.options.keyJump);
			if (!wearingElytra()) {
				tryAutoEquip();
				if (!wearingElytra()) {
					if (!warned) {
						warned = true;
						PlayerData.logEvent("Elytra Fly: no elytra equipped");
					}
					return;
				}
			}
			warned = false;
			if (!active) {
				return;
			}
			if (waterGuard.get() && (mc.player.isInWater() || mc.player.isInLava())) {
				return; // let vanilla swimming take over in liquids
			}
			if (jumpEdge && boostTicks.get() > 0) {
				boostRemaining = boostTicks.get();
			}
			if (boostRemaining > 0) {
				boostRemaining--;
			}
			boolean boosting = boostRemaining > 0;

			Vec3 look = lookVector(mc.player);
			double horizontalLen = Math.hypot(look.x, look.z);
			double hx = horizontalLen < 1.0E-4 ? 0 : look.x / horizontalLen;
			double hz = horizontalLen < 1.0E-4 ? 0 : look.z / horizontalLen;
			double vy;
			if (lookFlight.get()) {
				// Steer the whole velocity vector along the view direction;
				// pitch alone decides climb/descent, Jump/Sneak trim it.
				double along = horizontalSpeed.get();
				if (isKeyDown(mc.options.keyJump)) {
					along *= 1.0 + climbSpeed.get();
				} else if (isKeyDown(mc.options.keyShift)) {
					along *= Math.max(0.15, 1.0 - descentSpeed.get());
				}
				vy = look.y * along;
				hx = look.x;
				hz = look.z;
			} else if (isKeyDown(mc.options.keyJump)) {
				vy = climbSpeed.get();
			} else if (isKeyDown(mc.options.keyShift)) {
				vy = -descentSpeed.get();
			} else {
				vy = -0.06 + look.y * glidePitchFactor.get();
			}
			double speedMul = boosting ? boostMultiplier.get() : 1.0;
			double tx = hx * horizontalSpeed.get() * speedMul;
			double tz = hz * horizontalSpeed.get() * speedMul;
			double ty = boosting ? vy * 1.25 : vy;

			double groundDist = groundDistanceBelow(mc.player, 6.0);
			lastGroundDist = groundDist;
			if (groundGuard.get() && groundDist >= 0 && groundDist < 0.6 && ty < 0) {
				ty = 0; // don't shove into the ground while descending
			}
			if (landingAssist.get() && groundDist >= 0 && groundDist < landingSlowRadius.get() && ty < 0) {
				// Ease the descent as the ground approaches so touchdown is
				// gentle instead of a full-speed face-plant.
				double frac = Math.max(0.0, groundDist / landingSlowRadius.get());
				ty *= 0.15 + 0.85 * frac;
			}

			Vec3 vel = mc.player.getDeltaMovement();
			double b = smoothBlend.get();
			double nx = vel.x + (tx - vel.x) * b;
			double ny = vel.y + (ty - vel.y) * b;
			double nz = vel.z + (tz - vel.z) * b;
			mc.player.setDeltaMovement(nx, ny, nz);
			setOnGroundField(mc.player, true); // suppress fall damage while fly-glide is engaged
			trackedFallDistance = 0;
			mc.player.fallDistance = 0;

			airtimeTicks++;
			distanceFlown += Math.hypot(nx, nz);
			lastVy = ny;
			double spd = Math.sqrt(nx * nx + ny * ny + nz * nz);
			speedHistory[historyIdx % speedHistory.length] = spd;
			historyIdx++;
			if (spd > maxSpeedSeen) {
				maxSpeedSeen = spd;
			}
		}

		private double averageSpeed() {
			int n = Math.min(historyIdx, speedHistory.length);
			if (n <= 0) {
				return 0;
			}
			double sum = 0;
			for (int i = 0; i < n; i++) {
				sum += speedHistory[i];
			}
			return sum / n;
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			if (graphics == null || !enabled || !debugHud.get()) {
				return;
			}
			int w = 200;
			int h = 145;
			fill(graphics, 4, 8, 4 + w, 8 + h, 0xB0081424);
			outline(graphics, 4, 8, w, h, Theme.accent());
			drawText(graphics, "Elytra Fly [debug]", 8, 11, Theme.accent());
			int line = 24;
			drawText(graphics, "Mode: " + mode.get() + "  Boost: " + (boostRemaining > 0 ? boostRemaining + "t" : "-"), 8, line, 0xFFDDDDDD);
			line += 11;
			drawText(graphics, "Vy: " + String.format("%.3f", lastVy) + "  Ground: " + (lastGroundDist < 0 ? "?" : String.format("%.1f", lastGroundDist)), 8, line, 0xFFAAAAAA);
			line += 11;
			drawText(graphics, "Airtime: " + (airtimeTicks / 20) + "s (" + airtimeTicks + "t)", 8, line, 0xFFAAAAAA);
			line += 11;
			drawText(graphics, "Distance: " + String.format("%.0f", distanceFlown) + "m", 8, line, 0xFFAAAAAA);
			line += 11;
			drawText(graphics, "Wearing Elytra: " + wearingElytra() + "  AutoEquip: " + autoEquip.get(), 8, line, 0xFFAAAAAA);
			line += 11;
			drawText(graphics, "H-Speed: " + horizontalSpeed.get() + "  Climb: " + climbSpeed.get(), 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "Descent: " + descentSpeed.get() + "  PitchF: " + glidePitchFactor.get(), 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "Blend: " + smoothBlend.get() + "  Guards: g" + groundGuard.get() + " w" + waterGuard.get(), 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "LookFlight: " + lookFlight.get() + "  LandAssist: " + landingAssist.get(), 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "Avg speed: " + String.format("%.2f", averageSpeed()) + "  Max: " + String.format("%.2f", maxSpeedSeen), 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "BoostLeft: " + boostRemaining + "t  PitchF: " + glidePitchFactor.get() + "  LandR: " + landingSlowRadius.get(), 8, line, 0xFF666666);
		}
	}

	// =============================================================================
	public static final class Speed extends Module {
		private final Setting.DoubleSetting speed = dbl("Speed", 0.38, 0.1, 1.2, 0.02);
		private final Setting.ChoiceSetting mode = choice("Mode", "Ground Only", "Ground Only", "Always");
		private final Setting.BoolSetting airControl = bool("Air Control", true);
		private final Setting.DoubleSetting blend = dbl("Velocity Blend", 1.0, 0.05, 1.0, 0.05);
		private final Setting.BoolSetting inLiquid = bool("Apply In Liquid", false);
		private final Setting.BoolSetting sprintOnly = bool("Sprint Only", false);
		private final Setting.IntSetting minHunger = int_("Min Hunger", 6, 0, 20);
		private final Setting.BoolSetting pauseSneak = bool("Pause While Sneaking", true);
		private final Setting.BoolSetting pauseUse = bool("Pause While Using Item", true);
		private final Setting.DoubleSetting jumpBoost = dbl("Jump Boost", 0.0, 0.0, 0.5, 0.02);
		private final Setting.BoolSetting forceSprintKey = bool("Force Sprint Key", false);
		private final Setting.DoubleSetting uphillAssist = dbl("Uphill Assist", 0.0, 0.0, 0.4, 0.02);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private long activeTicks;
		private long currentRun;
		private long longestRun;
		private double distanceRun;
		private double lastHorizontalSpeed;
		private boolean wasOnGround;
		private String lastBlocker = "-";
		private final double[] speedHistory = new double[60];
		private int historyIdx;
		private double maxSpeedSeen;
		private long uphillBoosts;
		private int sprintKeyForcedTicks;

		public Speed() {
			super("Speed", "Scales horizontal velocity toward the configured speed while moving.", Category.MOVEMENT);
		}

		@Override
		public void onDisable() {
			lastHorizontalSpeed = 0;
			lastBlocker = "-";
			wasOnGround = false;
			historyIdx = 0;
			maxSpeedSeen = 0;
			if (sprintKeyForcedTicks > 0) {
				Minecraft mc = mc();
				if (mc != null && mc.options != null) {
					setKeyDown(mc.options.keySprint, false);
				}
				sprintKeyForcedTicks = 0;
			}
		}

		private String suppressionReason(Minecraft mc) {
			if (!inLiquid.get() && (mc.player.isInWater() || mc.player.isInLava())) {
				return "in liquid";
			}
			if (pauseSneak.get() && isKeyDown(mc.options.keyShift)) {
				return "sneaking";
			}
			if (pauseUse.get() && mc.player.isUsingItem()) {
				return "using item";
			}
			if (sprintOnly.get() && !mc.player.isSprinting()) {
				return "not sprinting";
			}
			// Hunger hysteresis: once running we tolerate minHunger-2 so
			// the boost doesn't flicker around the threshold while eating.
			int effectiveMin = activeTicks > 0 ? Math.max(0, minHunger.get() - 2) : minHunger.get();
			if (hunger() < effectiveMin) {
				return "low hunger";
			}
			return null;
		}

		private void recordSpeed(double value) {
			speedHistory[historyIdx % speedHistory.length] = value;
			historyIdx++;
			if (value > maxSpeedSeen) {
				maxSpeedSeen = value;
			}
		}

		private double averageSpeed() {
			int n = Math.min(historyIdx, speedHistory.length);
			if (n <= 0) {
				return 0;
			}
			double sum = 0;
			for (int i = 0; i < n; i++) {
				sum += speedHistory[i];
			}
			return sum / n;
		}

		private double minSpeed() {
			int n = Math.min(historyIdx, speedHistory.length);
			if (n <= 0) {
				return 0;
			}
			double min = Double.MAX_VALUE;
			for (int i = 0; i < n; i++) {
				min = Math.min(min, speedHistory[i]);
			}
			return min == Double.MAX_VALUE ? 0 : min;
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			boolean onGround = onGroundField(mc.player);
			String blocker = suppressionReason(mc);
			lastBlocker = blocker == null ? "-" : blocker;
			if (blocker != null) {
				wasOnGround = onGround;
				return;
			}
			boolean groundOnly = mode.get().equals("Ground Only");
			if (groundOnly && !onGround && !airControl.get()) {
				lastBlocker = "airborne (no air control)";
				wasOnGround = onGround;
				return;
			}
			Vec3 input = inputDirection(mc, false);
			if (input.lengthSqr() < 1.0E-4) {
				wasOnGround = onGround;
				return;
			}
			if (forceSprintKey.get() && !mc.player.isSprinting() && onGround) {
				setKeyDown(mc.options.keySprint, true);
				sprintKeyForcedTicks++;
			} else if (sprintKeyForcedTicks > 0) {
				setKeyDown(mc.options.keySprint, false);
				sprintKeyForcedTicks = 0;
			}
			Vec3 vel = mc.player.getDeltaMovement();
			double target = speed.get();
			if (groundOnly && !onGround) {
				target *= 0.55; // Air Control: influence at reduced strength
			}
			double b = blend.get();
			double nx = vel.x + (input.x * target - vel.x) * b;
			double nz = vel.z + (input.z * target - vel.z) * b;
			double ny = vel.y;
			if (jumpBoost.get() > 0 && !onGround && wasOnGround && vel.y > 0.05) {
				ny = vel.y + jumpBoost.get();
			}
			if (uphillAssist.get() > 0 && onGround && wallInFront(mc.player, 0.5) && vel.y <= 0.05) {
				// Pressing into a slope: a small pop keeps momentum uphill.
				ny = Math.max(ny, uphillAssist.get());
				uphillBoosts++;
			}
			mc.player.setDeltaMovement(nx, ny, nz);
			lastHorizontalSpeed = Math.hypot(nx, nz);
			activeTicks++;
			currentRun++;
			if (currentRun > longestRun) {
				longestRun = currentRun;
			}
			distanceRun += lastHorizontalSpeed;
			recordSpeed(lastHorizontalSpeed);
			wasOnGround = onGround;
		}

		private void drawSparkline(GuiGraphicsExtractor g, int x, int y, int w, int h) {
			int n = Math.min(historyIdx, speedHistory.length);
			if (n <= 1) {
				return;
			}
			double max = Math.max(maxSpeedSeen, speed.get());
			if (max < 1.0E-4) {
				return;
			}
			for (int i = 0; i < n; i++) {
				double v = speedHistory[(historyIdx - n + i + speedHistory.length * 2) % speedHistory.length];
				int bw = Math.max(1, w / n);
				int bh = (int) Math.round(v / max * (h - 2));
				int bx = x + i * bw;
				fill(g, bx, y + h - bh, bx + bw - 1, y + h, Theme.accent());
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			if (graphics == null || !enabled || !debugHud.get()) {
				return;
			}
			int w = 200;
			int h = 146;
			fill(graphics, 4, 8, 4 + w, 8 + h, 0xB0081424);
			outline(graphics, 4, 8, w, h, Theme.accent());
			drawText(graphics, "Speed [debug]", 8, 11, Theme.accent());
			int line = 24;
			drawText(graphics, "Mode: " + mode.get() + "  Blocked: " + lastBlocker, 8, line, 0xFFDDDDDD);
			line += 11;
			drawText(graphics, "Speed: " + String.format("%.3f", lastHorizontalSpeed) + " / " + speed.get()
					+ " (" + String.format("%.1f", lastHorizontalSpeed * 20.0) + " b/s)", 8, line, 0xFFAAAAAA);
			line += 11;
			drawText(graphics, "Avg: " + String.format("%.3f", averageSpeed()) + "  Min: " + String.format("%.3f", minSpeed())
					+ "  Max: " + String.format("%.3f", maxSpeedSeen), 8, line, 0xFFAAAAAA);
			line += 11;
			drawText(graphics, "Active: " + activeTicks + "t  Distance: " + String.format("%.0f", distanceRun) + "m", 8, line, 0xFFAAAAAA);
			line += 11;
			drawText(graphics, "Hunger: " + hunger() + " (min " + minHunger.get() + ")  Sat: " + String.format("%.1f", saturation()), 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "Blend: " + blend.get() + "  AirCtrl: " + airControl.get() + "  Uphill: " + uphillBoosts, 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "SprintOnly: " + sprintOnly.get() + "  ForceKey: " + forceSprintKey.get() + "  JumpBoost: " + jumpBoost.get(), 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "UphillBoosts: " + uphillBoosts + "  ForceKeyTicks: " + sprintKeyForcedTicks, 8, line, 0xFF666666);
			line += 11;
			drawText(graphics, "LongestRun: " + longestRun + "t  CurrentRun: " + currentRun + "t", 8, line, 0xFF666666);
			drawSparkline(graphics, 8, 126, w - 16, 16);
		}
	}

	// =============================================================================
	public static final class Flight extends Module {
		private final Setting.ChoiceSetting flightMode = choice("Flight Mode", "Velocity", "Velocity", "Jetpack");
		private final Setting.DoubleSetting horizontalSpeed = dbl("Horizontal Speed", 0.5, 0.05, 2.0, 0.05);
		private final Setting.DoubleSetting verticalSpeed = dbl("Vertical Speed", 0.45, 0.05, 1.5, 0.05);
		private final Setting.BoolSetting sneakDescend = bool("Sneak To Descend", true);
		private final Setting.BoolSetting noFall = bool("Reset Fall Distance", true);
		private final Setting.DoubleSetting acceleration = dbl("Acceleration", 0.5, 0.05, 1.0, 0.05);
		private final Setting.BoolSetting pitchFly = bool("Pitch Fly (look to rise/fall)", false);
		private final Setting.DoubleSetting pitchFactor = dbl("Pitch Factor", 0.6, 0.0, 2.0, 0.1);
		private final Setting.BoolSetting hoverBrake = bool("Hover Brake (stop when idle)", true);
		private final Setting.BoolSetting groundClamp = bool("Ground Clamp", true);
		private final Setting.BoolSetting ceilingGuard = bool("Ceiling Guard", true);
		private final Setting.BoolSetting waterGuard = bool("Water Guard", true);
		private final Setting.BoolSetting idleDampen = bool("Dampen Momentum When Idle", false);
		private final Setting.DoubleSetting idleDampenFactor = dbl("Idle Dampen Factor", 0.9, 0.5, 1.0, 0.02);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private long airtimeTicks;
		private double distanceFlown;
		private String lastBlocker = "-";
		private final double[] speedHistory = new double[60];
		private int historyIdx;
		private double maxSpeedSeen;
		private double minSpeedSeen = Double.MAX_VALUE;
		private long ceilingBlocks;
		private double lastVy;

		public Flight() {
			super("Flight", "Creative-style flight from raw velocity shaping: Jump up, Sneak down, WASD horizontal.", Category.MOVEMENT);
		}

		@Override
		public void onDisable() {
			Minecraft mc = mc();
			if (mc != null && mc.player != null) {
				setOnGroundField(mc.player, false);
				trackedFallDistance = 0;
				mc.player.fallDistance = 0;
			}
		}

		private void recordSpeed(double value) {
			speedHistory[historyIdx % speedHistory.length] = value;
			historyIdx++;
			if (value > maxSpeedSeen) {
				maxSpeedSeen = value;
			}
			if (value < minSpeedSeen) {
				minSpeedSeen = value;
			}
		}

		private double averageSpeed() {
			int n = Math.min(historyIdx, speedHistory.length);
			if (n <= 0) {
				return 0;
			}
			double sum = 0;
			for (int i = 0; i < n; i++) {
				sum += speedHistory[i];
			}
			return sum / n;
		}

		private boolean ceilingBlocked(Minecraft mc) {
			try {
				Vec3 pos = mc.player.position();
				BlockPos above = BlockPos.containing(pos.x, pos.y + 1.9, pos.z);
				return isSolidBlock(above);
			} catch (Throwable t) {
				return false;
			}
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			if (waterGuard.get() && (mc.player.isInWater() || mc.player.isInLava())) {
				lastBlocker = "in liquid";
				return;
			}
			lastBlocker = "-";
			boolean jetpack = flightMode.get().equals("Jetpack");
			Vec3 input = inputDirection(mc, false);
			boolean noInput = input.lengthSqr() < 1.0E-4
					&& !isKeyDown(mc.options.keyJump)
					&& !(sneakDescend.get() && isKeyDown(mc.options.keyShift));
			if (noInput && idleDampen.get() && !hoverBrake.get()) {
				// Bleed momentum gradually instead of an instant stop.
				Vec3 velIdle = mc.player.getDeltaMovement();
				mc.player.setDeltaMovement(velIdle.x * idleDampenFactor.get(), velIdle.y * idleDampenFactor.get(), velIdle.z * idleDampenFactor.get());
				airtimeTicks++;
				return;
			}
			if (noInput && hoverBrake.get() && !jetpack) {
				mc.player.setDeltaMovement(0, 0, 0);
				if (noFall.get()) {
					setOnGroundField(mc.player, true);
					trackedFallDistance = 0;
					mc.player.fallDistance = 0;
				}
				return;
			}
			double vy = 0;
			if (jetpack) {
				// Gravity applies; Jump provides thrust, Sneak brakes.
				Vec3 velNow = mc.player.getDeltaMovement();
				vy = Math.max(velNow.y - 0.08, -0.6);
				if (isKeyDown(mc.options.keyJump)) {
					vy = Math.min(vy + verticalSpeed.get() * 0.35, verticalSpeed.get());
				}
				if (sneakDescend.get() && isKeyDown(mc.options.keyShift)) {
					vy = Math.max(vy - 0.1, -verticalSpeed.get());
				}
			} else if (isKeyDown(mc.options.keyJump)) {
				vy = verticalSpeed.get();
			} else if (sneakDescend.get() && isKeyDown(mc.options.keyShift)) {
				vy = -verticalSpeed.get();
			} else if (pitchFly.get()) {
				vy = lookVector(mc.player).y * verticalSpeed.get() * pitchFactor.get();
			}
			if (vy > 0 && ceilingGuard.get() && ceilingBlocked(mc)) {
				vy = 0;
				ceilingBlocks++;
				lastBlocker = "ceiling";
			}
			if (groundClamp.get() && vy < 0) {
				double groundDist = groundDistanceBelow(mc.player, 2.0);
				if (groundDist >= 0 && groundDist < 0.5) {
					vy = 0; // park just above the ground instead of clipping in
				}
			}
			double tx = input.x * horizontalSpeed.get();
			double tz = input.z * horizontalSpeed.get();
			Vec3 vel = mc.player.getDeltaMovement();
			double a = acceleration.get();
			double nx = vel.x + (tx - vel.x) * a;
			double ny = vel.y + (vy - vel.y) * a;
			double nz = vel.z + (tz - vel.z) * a;
			mc.player.setDeltaMovement(nx, ny, nz);
			if (noFall.get()) {
				setOnGroundField(mc.player, true);
				trackedFallDistance = 0;
				mc.player.fallDistance = 0;
			}
			airtimeTicks++;
			distanceFlown += Math.hypot(nx, nz);
			lastVy = ny;
			recordSpeed(Math.sqrt(nx * nx + ny * ny + nz * nz));
		}

		private void drawSparkline(GuiGraphicsExtractor g, int x, int y, int w, int h) {
			int n = Math.min(historyIdx, speedHistory.length);
			if (n <= 1) {
				return;
			}
			double max = Math.max(maxSpeedSeen, 0.01);
			for (int i = 0; i < n; i++) {
				double v = speedHistory[(historyIdx - n + i + speedHistory.length * 2) % speedHistory.length];
				int bw = Math.max(1, w / n);
				int bh = (int) Math.round(v / max * (h - 2));
				int bx = x + i * bw;
				fill(g, bx, y + h - bh, bx + bw - 1, y + h, Theme.accent());
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			if (graphics == null || !enabled || !debugHud.get()) {
				return;
			}
			int w = 200;
			int h = 168;
			fill(graphics, 4, 8, 4 + w, 8 + h, 0xB0081424);
			outline(graphics, 4, 8, w, h, Theme.accent());
			drawText(graphics, "Flight [debug]", 8, 11, Theme.accent());
			int line = 24;
			drawText(graphics, "Mode: " + flightMode.get() + "  Blocked: " + lastBlocker, 8, line, 0xFFDDDDDD);
			line += 11;
			drawText(graphics, "Vy: " + String.format("%.3f", lastVy) + "  Accel: " + acceleration.get(), 8, line, 0xFFAAAAAA);
			line += 11;
			drawText(graphics, "Airtime: " + (airtimeTicks / 20) + "s  Distance: " + String.format("%.0f", distanceFlown) + "m", 8, line, 0xFFAAAAAA);
			line += 11;
			drawText(graphics, "Avg speed: " + String.format("%.2f", averageSpeed()) + "  Max: " + String.format("%.2f", maxSpeedSeen), 8, line, 0xFFAAAAAA);
			line += 11;
			drawText(graphics, "H/V: " + horizontalSpeed.get() + " / " + verticalSpeed.get() + "  PitchFly x" + pitchFactor.get(), 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "Guards: ceil " + ceilingGuard.get() + " ground " + groundClamp.get() + " water " + waterGuard.get(), 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "HoverBrake: " + hoverBrake.get() + "  NoFall: " + noFall.get(), 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "IdleDampen: " + idleDampen.get() + " (x" + idleDampenFactor.get() + ")  SneakDesc: " + sneakDescend.get(), 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "MinSpeed: " + (minSpeedSeen == Double.MAX_VALUE ? "-" : String.format("%.2f", minSpeedSeen)) + "  CeilingBlocks: " + ceilingBlocks, 8, line, 0xFF666666);
			line += 11;
			drawText(graphics, "Mode: " + flightMode.get() + "  PitchFly: " + pitchFly.get() + "  GroundClamp: " + groundClamp.get(), 8, line, 0xFF555555);
			line += 11;
			drawText(graphics, "Descends: " + sneakDescend.get() + "  WaterGuard: " + waterGuard.get() + "  PitchF: " + pitchFactor.get(), 8, line, 0xFF555555);
			drawSparkline(graphics, 8, 104, w - 16, 16);
		}
	}

	// =============================================================================
	public static final class Step extends Module {
		private final Setting.DoubleSetting height = dbl("Step Height", 1.0, 0.5, 3.0, 0.25);
		private final Setting.ChoiceSetting mode = choice("Mode", "Teleport", "Teleport", "Velocity", "Jump");
		private final Setting.BoolSetting onlyMoving = bool("Only While Moving Forward", true);
		private final Setting.IntSetting cooldownTicks = int_("Cooldown Ticks", 6, 0, 40);
		private final Setting.BoolSetting allowSlabs = bool("Allow Slabs And Snow", true);
		private final Setting.BoolSetting checkHeadroom = bool("Check Headroom", true);
		private final Setting.BoolSetting requireMovingSpeed = bool("Require Moving Speed", true);
		private final Setting.BoolSetting scanHeights = bool("Scan Heights (find lowest step)", true);
		private final Setting.BoolSetting skipFences = bool("Skip Fences Below 1.5 Height", true);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private int stepCooldown;
		private long stepsTaken;
		private String lastAction = "-";
		private double lastStepVy;
		private double lastStepHeight;
		private long blockedNoWall;
		private long blockedHeadroom;
		private long blockedSlow;
		private long blockedRising;
		private long blockedNothing;
		private long blockedFence;
		private long stepAttempts;
		private int lastAttemptTick = -10000;

		public Step() {
			super("Step", "Instantly steps up single blocks without jumping (teleport or velocity boost).", Category.MOVEMENT);
		}

		@Override
		public void onDisable() {
			stepCooldown = 0;
			lastAction = "-";
			lastStepVy = 0;
			lastStepHeight = 0;
		}

		/** Is the block at {@code pos} something we may step onto? */
		private boolean steppableBlock(BlockPos pos) {
			String path = blockPathAt(pos);
			if (path.contains("fence") || path.contains("wall")) {
				// Fences/walls are 1.5 tall visually; only step them when
				// the configured height can actually clear them.
				if (skipFences.get() && height.get() < 1.5) {
					blockedFence++;
					return false;
				}
				return isSolidBlock(pos);
			}
			if (path.contains("slab") || path.contains("snow") || path.contains("carpet")) {
				return allowSlabs.get();
			}
			return isSolidBlock(pos);
		}

		private boolean probeBlocked(BlockPos feet) {
			return steppableBlock(feet) || steppableBlock(feet.above());
		}

		/**
		 * Probe candidate step heights from low to high and return the
		 * lowest one with a steppable block ahead and clear headroom.
		 * Returns -1 when nothing qualifies.
		 */
		private double scanStepHeight(Minecraft mc) {
			double yaw = Math.toRadians(mc.player.getYRot());
			double fx = -Math.sin(yaw);
			double fz = Math.cos(yaw);
			double maxH = height.get();
			double[] candidates = {0.5, 0.75, 1.0, 1.25, 1.5, 2.0, 2.5, 3.0};
			for (double cand : candidates) {
				if (cand > maxH + 1.0E-4) {
					continue;
				}
				BlockPos raisedFeet = BlockPos.containing(mc.player.getX(), mc.player.getY() + cand, mc.player.getZ());
				if (checkHeadroom.get() && (!isAir(raisedFeet) || !isAir(raisedFeet.above()))) {
					continue;
				}
				BlockPos ahead = BlockPos.containing(mc.player.getX() + fx * 0.7, mc.player.getY() + cand - 0.5, mc.player.getZ() + fz * 0.7);
				if (steppableBlock(ahead) || steppableBlock(ahead.above())) {
					return cand;
				}
			}
			return -1;
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc) || !onGroundField(mc.player)) {
				return;
			}
			stepAttempts++;
			try {
				lastAttemptTick = mc.player.tickCount;
			} catch (Throwable ignored) {
			}
			if (stepCooldown > 0) {
				stepCooldown--;
				return;
			}
			if (onlyMoving.get() && !isKeyDown(mc.options.keyUp)) {
				lastAction = "not moving forward";
				return;
			}
			if (isKeyDown(mc.options.keyShift)) {
				lastAction = "sneaking";
				return;
			}
			Vec3 vel = mc.player.getDeltaMovement();
			if (vel.y > 0.08) {
				lastAction = "already rising";
				blockedRising++;
				return;
			}
			double horiz = Math.hypot(vel.x, vel.z);
			if (requireMovingSpeed.get() && horiz < 0.02 && onlyMoving.get()) {
				lastAction = "too slow";
				blockedSlow++;
				return;
			}
			if (!wallInFront(mc.player, 0.7)) {
				lastAction = "no wall";
				blockedNoWall++;
				return;
			}
			double step = height.get();
			if (scanHeights.get()) {
				double scanned = scanStepHeight(mc);
				if (scanned < 0) {
					lastAction = "no height qualifies";
					blockedNothing++;
					return;
				}
				step = scanned;
			} else {
				double yaw = Math.toRadians(mc.player.getYRot());
				double fx = -Math.sin(yaw);
				double fz = Math.cos(yaw);
				BlockPos raisedFeet = BlockPos.containing(mc.player.getX(), mc.player.getY() + step, mc.player.getZ());
				if (checkHeadroom.get() && (!isAir(raisedFeet) || !isAir(raisedFeet.above()))) {
					lastAction = "no headroom";
					blockedHeadroom++;
					return;
				}
				BlockPos aheadFeet = BlockPos.containing(mc.player.getX() + fx * 0.7, mc.player.getY(), mc.player.getZ() + fz * 0.7);
				if (!probeBlocked(aheadFeet)) {
					lastAction = "nothing to step on";
					blockedNothing++;
					return;
				}
			}
			stepCooldown = cooldownTicks.get();
			stepsTaken++;
			lastStepHeight = step;
			if (mode.get().equals("Teleport")) {
				double yaw = Math.toRadians(mc.player.getYRot());
				double fx = -Math.sin(yaw);
				double fz = Math.cos(yaw);
				double nx = mc.player.getX() + fx * 0.3;
				double nz = mc.player.getZ() + fz * 0.3;
				BlockPos dest = BlockPos.containing(nx, mc.player.getY() + step, nz);
				if (isAir(dest) && isAir(dest.above())) {
					mc.player.setPos(nx, mc.player.getY() + step, nz);
				} else {
					mc.player.setPos(mc.player.getX(), mc.player.getY() + step, mc.player.getZ());
				}
				lastAction = "teleport +" + step;
				lastStepVy = 0;
			} else if (mode.get().equals("Jump")) {
				jump();
				lastAction = "jump";
				lastStepVy = mc.player.getDeltaMovement().y;
			} else {
				double vy = Math.max(0.42, step * 0.45);
				mc.player.setDeltaMovement(vel.x, vy, vel.z);
				lastAction = "velocity +" + vy;
				lastStepVy = vy;
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			if (graphics == null || !enabled || !debugHud.get()) {
				return;
			}
			int w = 200;
			int h = 146;
			fill(graphics, 4, 8, 4 + w, 8 + h, 0xB0081424);
			outline(graphics, 4, 8, w, h, Theme.accent());
			drawText(graphics, "Step [debug]", 8, 11, Theme.accent());
			int line = 24;
			drawText(graphics, "Mode: " + mode.get() + "  Height: " + height.get(), 8, line, 0xFFDDDDDD);
			line += 11;
			drawText(graphics, "Last: " + lastAction + " (h " + lastStepHeight + ")", 8, line, 0xFFAAAAAA);
			line += 11;
			drawText(graphics, "Steps: " + stepsTaken + "  Vy: " + String.format("%.3f", lastStepVy) + "  CD: " + stepCooldown, 8, line, 0xFFAAAAAA);
			line += 11;
			drawText(graphics, "Blocked: wall " + blockedNoWall + " head " + blockedHeadroom + " slow " + blockedSlow, 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "rise " + blockedRising + " none " + blockedNothing + " fence " + blockedFence, 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "Scan: " + scanHeights.get() + "  Slabs: " + allowSlabs.get() + "  Fences: " + skipFences.get(), 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "Headroom: " + checkHeadroom.get() + "  MovingSpeed: " + requireMovingSpeed.get(), 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "OnlyMoving: " + onlyMoving.get() + "  CDMax: " + cooldownTicks.get() + "t", 8, line, 0xFF666666);
			line += 11;
			drawText(graphics, "Attempts: " + stepAttempts + "  LastAttemptTick: " + lastAttemptTick, 8, line, 0xFF666666);
		}
	}

	// =============================================================================
	public static final class Spider extends Module {
		private final Setting.ChoiceSetting climbMode = choice("Climb Mode", "Wall", "Wall", "Ceiling", "Both");
		private final Setting.DoubleSetting climbSpeed = dbl("Climb Speed", 0.25, 0.05, 1.0, 0.05);
		private final Setting.BoolSetting requireWall = bool("Require Wall Contact", true);
		private final Setting.BoolSetting dampenHorizontal = bool("Dampen Horizontal", true);
		private final Setting.BoolSetting requireForward = bool("Require Forward Input", true);
		private final Setting.DoubleSetting rampFactor = dbl("Speed Ramp Factor", 1.0, 0.5, 3.0, 0.25);
		private final Setting.IntSetting rampTicks = int_("Ramp Ticks", 20, 0, 100);
		private final Setting.BoolSetting stopAtTop = bool("Stop At Wall Top", true);
		private final Setting.BoolSetting wallJumpAtTop = bool("Wall Jump At Top", false);
		private final Setting.DoubleSetting ceilingSpeed = dbl("Ceiling Speed", 0.15, 0.0, 0.6, 0.02);
		private final Setting.BoolSetting holdJumpToClimb = bool("Hold Jump To Climb", false);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private long climbTicks;
		private int currentRamp;
		private double heightClimbed;
		private String lastBlocker = "-";
		private long wallClimbs;
		private long ceilingTicks;
		private long wallJumps;
		private long blockedNoWall;
		private long blockedTop;
		private double peakClimbSpeed;
		private long climbAttempts;

		public Spider() {
			super("Spider", "Climbs vertically when pressed against a wall (auto web-climb).", Category.MOVEMENT);
		}

		@Override
		public void onDisable() {
			climbTicks = 0;
			currentRamp = 0;
			heightClimbed = 0;
			lastBlocker = "-";
		}

		private double currentRampMul() {
			if (rampTicks.get() <= 0) {
				return 1.0;
			}
			double frac = Math.min(1.0, currentRamp / (double) rampTicks.get());
			return 1.0 + (rampFactor.get() - 1.0) * frac;
		}

		/** Direction the player is pressing toward, from velocity or facing. */
		private double[] pressDirection(Minecraft mc, Vec3 vel, double horiz) {
			if (horiz > 0.01) {
				return new double[]{vel.x / horiz, vel.z / horiz};
			}
			double yaw = Math.toRadians(mc.player.getYRot());
			return new double[]{-Math.sin(yaw), Math.cos(yaw)};
		}

		private boolean ceilingNear(Minecraft mc) {
			Vec3 pos = mc.player.position();
			BlockPos above = BlockPos.containing(pos.x, pos.y + 1.6, pos.z);
			BlockPos above2 = BlockPos.containing(pos.x, pos.y + 2.1, pos.z);
			return isSolidBlock(above) || isSolidBlock(above2);
		}

		private boolean tryWallJump(Minecraft mc, double[] dir) {
			// At the lip: pop up and forward so momentum carries over the edge.
			Vec3 vel = mc.player.getDeltaMovement();
			double pop = Math.max(0.45, climbSpeed.get() * 1.6);
			mc.player.setDeltaMovement(dir[0] * 0.28, pop, dir[1] * 0.28);
			wallJumps++;
			return true;
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			String modeNow = climbMode.get();
			boolean useWall = modeNow.equals("Wall") || modeNow.equals("Both");
			boolean useCeiling = modeNow.equals("Ceiling") || modeNow.equals("Both");
			if (requireForward.get() && !isKeyDown(mc.options.keyUp)) {
				lastBlocker = "not moving forward";
				currentRamp = 0;
				return;
			}
			climbAttempts++;
			if (holdJumpToClimb.get() && !isKeyDown(mc.options.keyJump)) {
				lastBlocker = "not holding jump";
				currentRamp = 0;
				return;
			}
			Vec3 vel = mc.player.getDeltaMovement();
			double horiz = Math.hypot(vel.x, vel.z);
			double[] dir = pressDirection(mc, vel, horiz);

			boolean climbedWall = false;
			if (useWall) {
				boolean againstWall;
				if (requireWall.get()) {
					BlockPos probe = BlockPos.containing(mc.player.getX() + dir[0] * 0.75, mc.player.getY() + 0.6, mc.player.getZ() + dir[1] * 0.75);
					againstWall = isSolidBlock(probe) || isSolidBlock(probe.above());
				} else {
					againstWall = true;
				}
				if (!againstWall) {
					blockedNoWall++;
					lastBlocker = "no wall";
				} else {
					boolean atTop = false;
					if (stopAtTop.get()) {
						BlockPos aboveProbe = BlockPos.containing(mc.player.getX() + dir[0] * 0.75, mc.player.getY() + 1.9, mc.player.getZ() + dir[1] * 0.75);
						atTop = !isSolidBlock(aboveProbe) && !isSolidBlock(aboveProbe.above());
					}
					if (atTop) {
						blockedTop++;
						lastBlocker = "wall top";
						if (wallJumpAtTop.get()) {
							tryWallJump(mc, dir);
						}
						currentRamp = 0;
					} else {
						climbedWall = true;
					}
				}
			}

			boolean stuckCeiling = false;
			if (useCeiling && !climbedWall) {
				// Hold Jump against a ceiling to pin yourself to it and
				// crawl: vertical velocity is damped to a gentle press.
				if (isKeyDown(mc.options.keyJump) && ceilingNear(mc)) {
					stuckCeiling = true;
				} else {
					lastBlocker = "no ceiling / not holding Jump";
				}
			}

			if (!climbedWall && !stuckCeiling) {
				currentRamp = 0;
				return;
			}
			lastBlocker = "-";
			if (rampTicks.get() > 0 && currentRamp < rampTicks.get()) {
				currentRamp++;
			}
			double nx = dampenHorizontal.get() ? vel.x * 0.25 : vel.x;
			double nz = dampenHorizontal.get() ? vel.z * 0.25 : vel.z;
			if (climbedWall) {
				double vy = climbSpeed.get() * currentRampMul();
				if (vy > peakClimbSpeed) {
					peakClimbSpeed = vy;
				}
				mc.player.setDeltaMovement(nx, vy, nz);
				wallClimbs++;
				heightClimbed += Math.max(0.0, vy);
			} else {
				// Ceiling crawl: cancel gravity and press upward gently;
				// horizontal movement is whatever the player inputs.
				mc.player.setDeltaMovement(nx, ceilingSpeed.get(), nz);
				ceilingTicks++;
			}
			climbTicks++;
		}

		private String describeBlocker() {
			return switch (lastBlocker) {
				case "no wall" -> "press against a wall";
				case "wall top" -> "near the top of the wall";
				case "not moving forward" -> "hold forward";
				case "not holding jump" -> "hold jump";
				default -> lastBlocker;
			};
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			if (graphics == null || !enabled || !debugHud.get()) {
				return;
			}
			int w = 200;
			int h = 168;
			fill(graphics, 4, 8, 4 + w, 8 + h, 0xB0081424);
			outline(graphics, 4, 8, w, h, Theme.accent());
			drawText(graphics, "Spider [debug]", 8, 11, Theme.accent());
			int line = 24;
			drawText(graphics, "Mode: " + climbMode.get() + "  Blocked: " + lastBlocker, 8, line, 0xFFDDDDDD);
			line += 11;
			drawText(graphics, "Climb: " + climbTicks + "t  Wall: " + wallClimbs + "  Ceiling: " + ceilingTicks + "t", 8, line, 0xFFAAAAAA);
			line += 11;
			drawText(graphics, "Speed now: " + String.format("%.3f", climbSpeed.get() * currentRampMul()) + "  Ramp: " + currentRamp + "/" + rampTicks.get(), 8, line, 0xFFAAAAAA);
			line += 11;
			drawText(graphics, "Height: " + String.format("%.1f", heightClimbed) + "m  Jumps: " + wallJumps, 8, line, 0xFFAAAAAA);
			line += 11;
			drawText(graphics, "NoWall: " + blockedNoWall + "  Top: " + blockedTop, 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "RampF: " + rampFactor.get() + "  CeilSpeed: " + ceilingSpeed.get() + "  WallJump: " + wallJumpAtTop.get(), 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "ReqWall: " + requireWall.get() + "  Dampen: " + dampenHorizontal.get() + "  TopStop: " + stopAtTop.get(), 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "HoldJump: " + holdJumpToClimb.get() + "  ReqForward: " + requireForward.get(), 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "Attempts: " + climbAttempts + "  " + describeBlocker() + "  PeakVy: " + String.format("%.3f", peakClimbSpeed), 8, line, 0xFF666666);
			line += 11;
			drawText(graphics, "CeilingSpeed: " + ceilingSpeed.get() + "  RampNow: x" + String.format("%.2f", currentRampMul()), 8, line, 0xFF555555);
			line += 11;
			drawText(graphics, "WallJump: " + wallJumpAtTop.get() + "  ClimbMode: " + climbMode.get(), 8, line, 0xFF555555);
		}
	}

	// =============================================================================
	public static final class Jesus extends Module {
		private final Setting.ChoiceSetting liquids = choice("Liquids", "Water", "Water", "Lava", "Both");
		private final Setting.DoubleSetting liquidSpeed = dbl("Liquid Speed", 0.3, 0.05, 1.0, 0.05);
		private final Setting.BoolSetting sinkWithSneak = bool("Sneak To Sink", true);
		private final Setting.DoubleSetting surfaceSink = dbl("Surface Sink Max", 0.015, 0.0, 0.1, 0.005);
		private final Setting.DoubleSetting waistSink = dbl("Waist Sink Max", 0.03, 0.0, 0.15, 0.005);
		private final Setting.DoubleSetting deepSink = dbl("Deep Sink Max", 0.05, 0.0, 0.2, 0.01);
		private final Setting.BoolSetting keepMomentum = bool("Keep Momentum When Idle", false);
		private final Setting.BoolSetting jumpOut = bool("Jump To Exit Liquid", true);
		private final Setting.BoolSetting shoreSlowdown = bool("Slow Near Shore", true);
		private final Setting.DoubleSetting shoreSpeedFactor = dbl("Shore Speed Factor", 0.5, 0.1, 1.0, 0.05);
		private final Setting.BoolSetting gentleBobbing = bool("Gentle Bobbing At Surface", false);
		private final Setting.DoubleSetting bobAmplitude = dbl("Bob Amplitude", 0.004, 0.0, 0.03, 0.001);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private long surfaceTicks;
		private double distanceOnLiquid;
		private boolean atSurfaceNow;
		private String lastLiquid = "-";
		private String depthTier = "-";
		private double lastSinkCap;
		private boolean nearShore;
		private long shoreApproaches;
		private boolean wasNearShore;
		private final double[] sinkHistory = new double[60];
		private int sinkIdx;

		public Jesus() {
			super("Jesus", "Walk (and stand) on liquids: buoyancy clamps sinking while you move across the surface.", Category.MOVEMENT);
		}

		@Override
		public void onDisable() {
			surfaceTicks = 0;
			distanceOnLiquid = 0;
			atSurfaceNow = false;
			lastLiquid = "-";
			depthTier = "-";
			lastSinkCap = 0;
			nearShore = false;
			sinkIdx = 0;
		}

		/**
		 * How deep the liquid sits on the body, judged by which probes
		 * (ankle/waist/chest) are submerged. Returns a tier name; the
		 * matching sink cap is applied by the caller.
		 */
		private String depthTierAt(Minecraft mc, boolean water, boolean lava) {
			Vec3 pos = mc.player.position();
			String chest = blockPathAt(BlockPos.containing(pos.x, pos.y + 1.0, pos.z));
			String waist = blockPathAt(BlockPos.containing(pos.x, pos.y + 0.5, pos.z));
			String ankle = blockPathAt(BlockPos.containing(pos.x, pos.y + 0.15, pos.z));
			boolean chestWet = (water && chest.contains("water")) || (lava && chest.contains("lava"));
			boolean waistWet = (water && waist.contains("water")) || (lava && waist.contains("lava"));
			boolean ankleWet = (water && ankle.contains("water")) || (lava && ankle.contains("lava"));
			if (chestWet) {
				return "deep";
			}
			if (waistWet) {
				return "waist";
			}
			if (ankleWet) {
				return "surface";
			}
			return "surface";
		}

		private double sinkCapFor(String tier) {
			return switch (tier) {
				case "deep" -> deepSink.get();
				case "waist" -> waistSink.get();
				default -> surfaceSink.get();
			};
		}

		private boolean shoreAhead(Minecraft mc) {
			try {
				Vec3 input = inputDirection(mc, false);
				if (input.lengthSqr() < 1.0E-4) {
					return false;
				}
				Vec3 pos = mc.player.position();
				BlockPos ahead = BlockPos.containing(pos.x + input.x * 1.2, pos.y + 0.3, pos.z + input.z * 1.2);
				String path = blockPathAt(ahead);
				// Dry solid ground one step ahead = shoreline.
				return isSolidBlock(ahead) && !path.contains("water") && !path.contains("lava");
			} catch (Throwable t) {
				return false;
			}
		}

		private void recordSink(double vy) {
			sinkHistory[sinkIdx % sinkHistory.length] = Math.abs(vy);
			sinkIdx++;
		}

		private double averageSink() {
			int n = Math.min(sinkIdx, sinkHistory.length);
			if (n <= 0) {
				return 0;
			}
			double sum = 0;
			for (int i = 0; i < n; i++) {
				sum += sinkHistory[i];
			}
			return sum / n;
		}

		private double maxSinkSeen() {
			int n = Math.min(sinkIdx, sinkHistory.length);
			double max = 0;
			for (int i = 0; i < n; i++) {
				max = Math.max(max, sinkHistory[i]);
			}
			return max;
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			boolean water = liquids.get().equals("Water") || liquids.get().equals("Both");
			boolean lava = liquids.get().equals("Lava") || liquids.get().equals("Both");
			boolean inWater = water && inLiquid(mc, "water");
			boolean inLava = lava && inLiquid(mc, "lava");
			if (!inWater && !inLava) {
				lastLiquid = "-";
				atSurfaceNow = false;
				nearShore = false;
				depthTier = "-";
				return;
			}
			lastLiquid = inLava ? "lava" : "water";
			if (sinkWithSneak.get() && isKeyDown(mc.options.keyShift)) {
				return; // let vanilla sinking happen
			}
			if (jumpOut.get() && isKeyDown(mc.options.keyJump) && !onGroundField(mc.player)) {
				return; // Jump pops you out of the buoyancy hold
			}
			Vec3 vel = mc.player.getDeltaMovement();
			Vec3 input = inputDirection(mc, false);
			depthTier = depthTierAt(mc, water, lava);
			atSurfaceNow = depthTier.equals("surface");
			double sinkCap = sinkCapFor(depthTier);
			double vy = Math.max(vel.y, -sinkCap);
			lastSinkCap = sinkCap;
			if (gentleBobbing.get() && atSurfaceNow) {
				// A slow sine nudge keeps the surface ride from feeling glued.
				vy += Math.sin(mc.player.tickCount * 0.12) * bobAmplitude.get();
			}
			nearShore = shoreSlowdown.get() && atSurfaceNow && shoreAhead(mc);
			if (nearShore && !wasNearShore) {
				shoreApproaches++;
			}
			wasNearShore = nearShore;
			double speedNow = liquidSpeed.get() * (nearShore ? shoreSpeedFactor.get() : 1.0);
			double hx = vel.x;
			double hz = vel.z;
			if (input.lengthSqr() > 1.0E-4) {
				hx = input.x * speedNow;
				hz = input.z * speedNow;
			} else if (!keepMomentum.get()) {
				hx = 0;
				hz = 0;
			}
			mc.player.setDeltaMovement(hx, vy, hz);
			setOnGroundField(mc.player, true);
			surfaceTicks++;
			distanceOnLiquid += Math.hypot(hx, hz);
			recordSink(vy);
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			if (graphics == null || !enabled || !debugHud.get()) {
				return;
			}
			int w = 200;
			int h = 157;
			fill(graphics, 4, 8, 4 + w, 8 + h, 0xB0081424);
			outline(graphics, 4, 8, w, h, Theme.accent());
			drawText(graphics, "Jesus [debug]", 8, 11, Theme.accent());
			int line = 24;
			drawText(graphics, "Liquid: " + lastLiquid + "  Tier: " + depthTier, 8, line, 0xFFDDDDDD);
			line += 11;
			drawText(graphics, "Ticks: " + surfaceTicks + "  Distance: " + String.format("%.0f", distanceOnLiquid) + "m", 8, line, 0xFFAAAAAA);
			line += 11;
			drawText(graphics, "Sink cap: " + String.format("%.3f", lastSinkCap) + "  Max seen: " + String.format("%.3f", maxSinkSeen()), 8, line, 0xFFAAAAAA);
			line += 11;
			drawText(graphics, "Surface: " + atSurfaceNow + "  Shore: " + nearShore + " (x" + shoreSpeedFactor.get() + ")", 8, line, 0xFFAAAAAA);
			line += 11;
			drawText(graphics, "Speed: " + liquidSpeed.get() + "  Liquids: " + liquids.get(), 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "Sinks s/w/d: " + surfaceSink.get() + "/" + waistSink.get() + "/" + deepSink.get(), 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "SneakSink: " + sinkWithSneak.get() + "  JumpOut: " + jumpOut.get() + "  Momentum: " + keepMomentum.get(), 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "Bobbing: " + gentleBobbing.get() + " (amp " + bobAmplitude.get() + ")  ShoreSlow: " + shoreSlowdown.get(), 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "AvgSink: " + String.format("%.3f", averageSink()) + "  ShoreApproaches: " + shoreApproaches, 8, line, 0xFF666666);
			line += 11;
			drawText(graphics, "Tier: " + depthTier + "  Cap: " + String.format("%.3f", lastSinkCap), 8, line, 0xFF555555);
		}
	}

	// =============================================================================
	public static final class NoFall extends Module {
		private final Setting.ChoiceSetting mode = choice("Mode", "Spoof On Ground", "Spoof On Ground", "Clamp Velocity", "Reset Distance");
		private final Setting.DoubleSetting spoofDistance = dbl("Ground Distance", 3.0, 0.5, 8.0, 0.5);
		private final Setting.IntSetting minimumFall = int_("Minimum Fall Distance", 3, 1, 20);
		private final Setting.DoubleSetting clampSpeed = dbl("Clamp Speed", 0.35, 0.05, 1.0, 0.05);
		private final Setting.BoolSetting warnLethal = bool("Warn Lethal Fall", false);
		private final Setting.BoolSetting simulateLanding = bool("Simulate Landing (accurate forecast)", true);
		private final Setting.DoubleSetting forecastProbe = dbl("Forecast Probe Distance", 12.0, 4.0, 32.0, 1.0);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private double ownFall;
		private long saves;
		private long spoofSaves;
		private long clampSaves;
		private long resetSaves;
		private long lethalWarnings;
		private long lastWarnAt;
		private double lastGroundDist = -1;
		private double predictedFall;
		private double predictedImpactVy;
		private double largestFallSurvived;
		private int forecastTicks;
		private long forecastsRun;
		private double lastForecastFall;

		public NoFall() {
			super("No Fall", "Prevents fall damage: spoofs the on-ground state in position packets near the ground, or clamps descent speed.", Category.MOVEMENT);
		}

		@Override
		public void onDisable() {
			Minecraft mc = mc();
			if (mc != null && mc.player != null) {
				setOnGroundField(mc.player, false);
			}
			ownFall = 0;
		}

		private double estimatedFallDamage(double fallBlocks) {
			// Vanilla: 1 damage per block beyond the first 3.
			return Math.max(0, fallBlocks - 3.0);
		}

		/**
		 * Integrate vanilla gravity (v = (v - 0.08) * 0.98 per tick) from
		 * the current downward velocity until the accumulated descent
		 * reaches the ground. Returns {totalFall, ticks, impactVy}.
		 */
		private double[] simulateLanding(double startVy, double groundDist) {
			double fall = Math.max(0, ownFall);
			double vy = Math.min(0, startVy);
			double descended = 0;
			int ticks = 0;
			for (int i = 0; i < 200; i++) {
				vy = (vy - 0.08) * 0.98;
				descended += -vy;
				ticks++;
				if (descended >= groundDist) {
					break;
				}
			}
			double total = fall + Math.max(0, groundDist);
			return new double[]{total, ticks, vy};
		}

		private void maybeWarnLethal(Minecraft mc) {
			if (!warnLethal.get()) {
				return;
			}
			long nowMs = System.currentTimeMillis();
			if (nowMs - lastWarnAt < 8000L) {
				return;
			}
			double damage = estimatedFallDamage(predictedFall);
			float healthPool = mc.player.getHealth() + mc.player.getAbsorptionAmount();
			if (damage >= healthPool && predictedFall > 3.0) {
				lastWarnAt = nowMs;
				lethalWarnings++;
				Notifications.push("No Fall: lethal fall ahead (~" + String.format("%.0f", damage) + " dmg, impact " + String.format("%.2f", predictedImpactVy) + "/t)");
			}
		}

		private void noteLanded(double fallBeforeReset) {
			if (fallBeforeReset > largestFallSurvived) {
				largestFallSurvived = fallBeforeReset;
			}
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			Vec3 vel = mc.player.getDeltaMovement();
			if (onGroundField(mc.player)) {
				noteLanded(ownFall);
				ownFall = 0;
				trackedFallDistance = 0;
				lastGroundDist = 0;
				predictedFall = 0;
				predictedImpactVy = 0;
				forecastTicks = 0;
				return;
			}
			if (vel.y < 0) {
				ownFall -= vel.y;
			} else if (vel.y > 0.05) {
				ownFall = Math.max(0, ownFall - vel.y);
			}
			double groundDist = groundDistanceBelow(mc.player, spoofDistance.get());
			if (groundDist < 0) {
				// Nothing within spoof range: the wider forecast probe still
				// gives an early lethal-fall warning.
				double wide = groundDistanceBelow(mc.player, forecastProbe.get());
				if (wide >= 0 && simulateLanding.get()) {
					double[] simWide = simulateLanding(vel.y, wide);
					predictedFall = simWide[0];
					forecastTicks = (int) simWide[1];
					predictedImpactVy = simWide[2];
					forecastsRun++;
					lastGroundDist = wide;
					maybeWarnLethal(mc);
				}
			}
			lastGroundDist = groundDist;
			if (groundDist >= 0) {
				forecastsRun++;
				if (simulateLanding.get()) {
					double[] sim = simulateLanding(vel.y, groundDist);
					predictedFall = sim[0];
					forecastTicks = (int) sim[1];
					predictedImpactVy = sim[2];
				} else {
					predictedFall = ownFall + Math.max(0, groundDist);
					predictedImpactVy = vel.y;
					forecastTicks = -1;
				}
			} else {
				predictedFall = ownFall + Math.max(0, trackedFallDistance);
				predictedImpactVy = vel.y;
				forecastTicks = -1;
			}
			maybeWarnLethal(mc);
			if (vel.y >= -0.05 || ownFall < minimumFall.get()) {
				return;
			}
			if (mode.get().equals("Spoof On Ground")) {
				if (groundDist >= 0 && groundDist <= spoofDistance.get()) {
					setOnGroundField(mc.player, true);
					trackedFallDistance = 0;
					mc.player.fallDistance = 0;
					noteLanded(ownFall);
					ownFall = 0;
					saves++;
					spoofSaves++;
				}
			} else if (mode.get().equals("Reset Distance")) {
				if (groundDist >= 0 && groundDist <= spoofDistance.get()) {
					trackedFallDistance = 0;
					mc.player.fallDistance = 0;
					noteLanded(ownFall);
					ownFall = 0;
					saves++;
					resetSaves++;
				}
			} else {
				if (groundDist >= 0 && groundDist < 1.2 && vel.y < -clampSpeed.get()) {
					mc.player.setDeltaMovement(vel.x, -clampSpeed.get(), vel.z);
					saves++;
					clampSaves++;
				}
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			if (graphics == null || !enabled || !debugHud.get()) {
				return;
			}
			int w = 200;
			int h = 158;
			fill(graphics, 4, 8, 4 + w, 8 + h, 0xB0081424);
			outline(graphics, 4, 8, w, h, Theme.accent());
			drawText(graphics, "No Fall [debug]", 8, 11, Theme.accent());
			int line = 24;
			drawText(graphics, "Mode: " + mode.get(), 8, line, 0xFFDDDDDD);
			line += 11;
			drawText(graphics, "Fall so far: " + String.format("%.1f", ownFall) + "m", 8, line, 0xFFAAAAAA);
			line += 11;
			drawText(graphics, "Forecast: " + String.format("%.1f", predictedFall) + "m (~" + String.format("%.0f", estimatedFallDamage(predictedFall)) + " dmg)", 8, line, 0xFFAAAAAA);
			line += 11;
			drawText(graphics, "Impact vy: " + String.format("%.2f", predictedImpactVy) + "/t  in " + (forecastTicks < 0 ? "?" : forecastTicks + "t"), 8, line, 0xFFAAAAAA);
			line += 11;
			drawText(graphics, "Ground below: " + (lastGroundDist < 0 ? "none" : String.format("%.1f", lastGroundDist) + "m"), 8, line, 0xFFAAAAAA);
			line += 11;
			drawText(graphics, "Saves: " + saves + " (s " + spoofSaves + " c " + clampSaves + " r " + resetSaves + ")", 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "Largest survived: " + String.format("%.1f", largestFallSurvived) + "m  Warns: " + lethalWarnings, 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "SpoofDist: " + spoofDistance.get() + "  MinFall: " + minimumFall.get() + "  Clamp: " + clampSpeed.get(), 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "Simulate: " + simulateLanding.get() + "  WarnLethal: " + warnLethal.get(), 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "Probe: " + forecastProbe.get() + "m  Forecasts: " + forecastsRun, 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "LastForecast: " + String.format("%.1f", lastForecastFall) + "m  LargestSurvived: " + String.format("%.1f", largestFallSurvived), 8, line, 0xFF666666);
		}
	}

	// =============================================================================
	public static final class Freecam extends Module {
		private final Setting.DoubleSetting speed = dbl("Speed", 0.8, 0.1, 3.0, 0.1);
		private final Setting.DoubleSetting verticalSpeed = dbl("Vertical Speed", 0.8, 0.1, 3.0, 0.1);
		private final Setting.BoolSetting freezeBody = bool("Freeze Body", true);
		private final Setting.BoolSetting cameraMode = bool("Camera Entity Mode (fallback: position)", true);
		private final Setting.DoubleSetting distanceLimit = dbl("Distance Limit", 0.0, 0.0, 200.0, 5.0);
		private final Setting.DoubleSetting sprintMultiplier = dbl("Sprint Key Multiplier", 2.0, 1.0, 5.0, 0.25);
		private final Setting.BoolSetting showPosition = bool("Show Camera Position", true);
		private final Setting.BoolSetting returnToBody = bool("Return To Body On Disable", true);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private Entity cameraStand;
		private boolean cameraActive;
		private Vec3 savedPos;
		private float savedYaw;
		private float savedPitch;
		private Vec3 lastCamPos;
		private double distanceTravelled;
		private double maxDistanceFromBody;
		private long sessions;

		public Freecam() {
			super("Freecam", "Free camera exploration: detaches the camera (body frozen), WASD + Jump/Sneak to fly the camera; restores on disable.", Category.MOVEMENT);
		}

		private double distanceFromBody(Vec3 camPos) {
			if (savedPos == null || camPos == null) {
				return 0;
			}
			return camPos.distanceToSqr(savedPos) > 0 ? Math.sqrt(camPos.distanceToSqr(savedPos)) : 0;
		}

		private Vec3 clampToLimit(Vec3 target) {
			double limit = distanceLimit.get();
			if (limit <= 0 || savedPos == null) {
				return target;
			}
			double dist = distanceFromBody(target);
			if (dist <= limit || dist < 1.0E-4) {
				return target;
			}
			Vec3 dir = target.subtract(savedPos).scale(1.0 / dist);
			return savedPos.add(dir.scale(limit));
		}

		@Override
		public void onEnable() {
			sessions++;
			Minecraft mc = mc();
			cameraStand = null;
			cameraActive = false;
			savedPos = null;
			lastCamPos = null;
			distanceTravelled = 0;
			maxDistanceFromBody = 0;
			if (mc == null || mc.player == null || mc.level == null) {
				return;
			}
			savedPos = mc.player.position();
			savedYaw = mc.player.getYRot();
			savedPitch = mc.player.getXRot();
			lastCamPos = savedPos;
			if (cameraMode.get()) {
				try {
					Object type = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE
							.get(net.minecraft.resources.Identifier.fromNamespaceAndPath("minecraft", "armor_stand"));
					Object standObj = type.getClass().getMethod("create", net.minecraft.world.level.Level.class)
							.invoke(type, mc.level);
					if (standObj instanceof Entity stand) {
						stand.setPos(savedPos.x, savedPos.y + 1.0, savedPos.z);
						stand.setYRot(savedYaw);
						stand.setXRot(savedPitch);
						var setMethod = Minecraft.class.getMethod("setCameraEntity", Entity.class);
						setMethod.invoke(mc, stand);
						cameraStand = stand;
						cameraActive = true;
					}
				} catch (Throwable t) {
					cameraActive = false;
					cameraStand = null;
				}
			}
		}

		@Override
		public void onDisable() {
			Minecraft mc = mc();
			if (mc == null || mc.player == null) {
				cameraStand = null;
				cameraActive = false;
				savedPos = null;
				lastCamPos = null;
				return;
			}
			if (cameraActive && cameraStand != null) {
				try {
					Minecraft.class.getMethod("setCameraEntity", Entity.class).invoke(mc, mc.player);
				} catch (Throwable ignored) {
				}
				try {
					cameraStand.discard();
				} catch (Throwable ignored) {
				}
				mc.player.setDeltaMovement(0, 0, 0);
				setOnGroundField(mc.player, false);
			} else if (savedPos != null && returnToBody.get()) {
				// Positional fallback: return the body to where freecam started.
				mc.player.setPos(savedPos.x, savedPos.y, savedPos.z);
				mc.player.setDeltaMovement(0, 0, 0);
				mc.player.setYRot(savedYaw);
				mc.player.setXRot(savedPitch);
				mc.player.fallDistance = 0;
				trackedFallDistance = 0;
			} else if (savedPos != null) {
				// Return disabled: leave the body where the fallback left it.
				mc.player.setDeltaMovement(0, 0, 0);
			}
			cameraStand = null;
			cameraActive = false;
			savedPos = null;
			lastCamPos = null;
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			Vec3 input = inputDirection(mc, true);
			double vy = 0;
			if (isKeyDown(mc.options.keyJump)) {
				vy = verticalSpeed.get();
			} else if (isKeyDown(mc.options.keyShift)) {
				vy = -verticalSpeed.get();
			}
			double mul = isKeyDown(mc.options.keySprint) ? sprintMultiplier.get() : 1.0;
			double stepSpeed = speed.get() * mul;
			double stepVy = vy * mul;
			if (cameraActive && cameraStand != null) {
				Vec3 next = cameraStand.position().add(input.x * stepSpeed, stepVy, input.z * stepSpeed);
				next = clampToLimit(next);
				cameraStand.setPos(next.x, next.y, next.z);
				cameraStand.setYRot(mc.player.getYRot());
				cameraStand.setXRot(mc.player.getXRot());
				if (freezeBody.get()) {
					mc.player.setDeltaMovement(0, 0, 0);
					setOnGroundField(mc.player, true);
				}
				trackCamera(next);
			} else {
				Vec3 start = mc.player.position();
				Vec3 next = start.add(input.x * stepSpeed, stepVy, input.z * stepSpeed);
				next = clampToLimit(next);
				mc.player.setDeltaMovement(input.x * stepSpeed, stepVy, input.z * stepSpeed);
				mc.player.setPos(next.x, next.y, next.z);
				setOnGroundField(mc.player, true);
				trackedFallDistance = 0;
				// In fallback mode savedPos is the anchor; clamping to it
				// keeps the body from wandering off while disabled later.
				trackCamera(mc.player.position());
			}
		}

		private void trackCamera(Vec3 pos) {
			if (lastCamPos != null) {
				distanceTravelled += Math.sqrt(pos.distanceToSqr(lastCamPos));
			}
			lastCamPos = pos;
			double fromBody = distanceFromBody(pos);
			if (fromBody > maxDistanceFromBody) {
				maxDistanceFromBody = fromBody;
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			if (graphics == null || !enabled || !debugHud.get()) {
				return;
			}
			int w = 200;
			int h = 134;
			fill(graphics, 4, 8, 4 + w, 8 + h, 0xB0081424);
			outline(graphics, 4, 8, w, h, Theme.accent());
			drawText(graphics, "Freecam [debug]", 8, 11, Theme.accent());
			int line = 24;
			drawText(graphics, "Mode: " + (cameraActive ? "camera entity" : "position"), 8, line, 0xFFDDDDDD);
			line += 11;
			if (showPosition.get() && lastCamPos != null) {
				drawText(graphics, "Cam: " + String.format("%.1f, %.1f, %.1f", lastCamPos.x, lastCamPos.y, lastCamPos.z), 8, line, 0xFFAAAAAA);
				line += 11;
			}
			drawText(graphics, "From body: " + String.format("%.1fm", distanceFromBody(lastCamPos)) + " (max " + String.format("%.1f", maxDistanceFromBody) + ")", 8, line, 0xFFAAAAAA);
			line += 11;
			drawText(graphics, "Travelled: " + String.format("%.0f", distanceTravelled) + "m", 8, line, 0xFFAAAAAA);
			line += 11;
			drawText(graphics, "Speed: " + speed.get() + "  VS-d: " + verticalSpeed.get() + "  Sprint x" + sprintMultiplier.get(), 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "Limit: " + (distanceLimit.get() <= 0 ? "unlimited" : distanceLimit.get() + "m"), 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "FreezeBody: " + freezeBody.get() + "  CamMode: " + cameraMode.get(), 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "ReturnBody: " + returnToBody.get() + "  ShowPos: " + showPosition.get(), 8, line, 0xFF666666);
			line += 11;
			drawText(graphics, "Sessions: " + sessions + "  ActiveCam: " + cameraActive, 8, line, 0xFF666666);
		}
	}

	// =============================================================================
	public static final class AntiKnockback extends Module {
		private final Setting.IntSetting reduction = int_("Strength Reduction Percent", 50, 0, 100);
		private final Setting.ChoiceSetting residualMode = choice("Residual Mode", "Scale Once", "Scale Once", "Continuous", "Off");
		private final Setting.IntSetting dampenWindow = int_("Dampen Window Ticks", 5, 1, 20);
		private final Setting.BoolSetting onlyWhileBlocking = bool("Residual Only While Blocking", false);
		private final Setting.BoolSetting dampenVertical = bool("Dampen Vertical Too", false);
		private final Setting.IntSetting hitCooldownTicks = int_("Hit Cooldown Ticks", 0, 0, 40);
		private final Setting.DoubleSetting minKnockback = dbl("Min Estimated Knockback", 0.05, 0.0, 1.0, 0.01);
		private final Setting.BoolSetting logDampens = bool("Log Dampens", false);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private float lastHealth = -1;
		private int lastHurtTime;
		private int dampenTicks;
		private boolean dampenedThisHit;
		private long hitsDetected;
		private long dampensApplied;
		private long dampensSkippedBlocking;
		private long dampensSkippedSmall;
		private int lastHitTick = -10000;
		private float lastDamageTaken;
		private double prevHorizontal;
		private double lastKnockbackEstimate;
		private double largestKnockback;
		private long firstHitAtMs;
		private final double[] kbHistory = new double[40];
		private int kbIdx;

		public AntiKnockback() {
			super("Anti Knockback", "Scales incoming knockback strength (via the knockback mixin); optional residual-velocity dampening after hits.", Category.MOVEMENT);
		}

		@Override
		public void onDisable() {
			lastHealth = -1;
			lastHurtTime = 0;
			dampenTicks = 0;
			dampenedThisHit = false;
			lastHitTick = -10000;
		}

		private boolean blockingNow(Minecraft mc) {
			try {
				return mc.player.isBlocking();
			} catch (Throwable t) {
				return false;
			}
		}

		private double horizontalSpeed(Minecraft mc) {
			Vec3 vel = mc.player.getDeltaMovement();
			return Math.hypot(vel.x, vel.z);
		}

		private void recordKnockback(double estimate) {
			kbHistory[kbIdx % kbHistory.length] = estimate;
			kbIdx++;
		}

		private double hitsPerMinute() {
			if (firstHitAtMs <= 0 || hitsDetected <= 0) {
				return 0;
			}
			double minutes = Math.max(0.05, (System.currentTimeMillis() - firstHitAtMs) / 60000.0);
			return hitsDetected / minutes;
		}

		private double averageKnockback() {
			int n = Math.min(kbIdx, kbHistory.length);
			if (n <= 0) {
				return 0;
			}
			double sum = 0;
			for (int i = 0; i < n; i++) {
				sum += kbHistory[i];
			}
			return sum / n;
		}

		private boolean residualEnabled() {
			return !residualMode.get().equals("Off");
		}

		private boolean residualContinuous() {
			return residualMode.get().equals("Continuous");
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			double horizNow = horizontalSpeed(mc);
			float health = mc.player.getHealth();
			boolean healthDrop = lastHealth >= 0 && health < lastHealth - 0.01f;
			boolean hurtEdge = mc.player.hurtTime > 0 && lastHurtTime == 0;
			if (healthDrop) {
				lastDamageTaken = lastHealth - health;
			}
			boolean hit = healthDrop || hurtEdge;
			boolean cooldownOk = mc.player.tickCount - lastHitTick >= hitCooldownTicks.get();
			if (hit && cooldownOk) {
				dampenTicks = dampenWindow.get();
				dampenedThisHit = false;
				hitsDetected++;
				lastHitTick = mc.player.tickCount;
				// Estimate the knockback kick as the horizontal speed gain
				// since the previous tick (input-driven speed is slower).
				lastKnockbackEstimate = Math.max(0, horizNow - prevHorizontal);
				if (lastKnockbackEstimate > largestKnockback) {
					largestKnockback = lastKnockbackEstimate;
				}
				if (firstHitAtMs == 0) {
					firstHitAtMs = System.currentTimeMillis();
				}
				recordKnockback(lastKnockbackEstimate);
			}
			lastHurtTime = mc.player.hurtTime;
			lastHealth = health;
			prevHorizontal = horizNow;
			if (residualEnabled() && dampenTicks > 0) {
				dampenTicks--;
				boolean shouldApply = residualContinuous.get() || !dampenedThisHit;
				if (shouldApply) {
					if (onlyWhileBlocking.get() && !blockingNow(mc)) {
						dampensSkippedBlocking++;
						dampenedThisHit = true;
						return;
					}
					if (lastKnockbackEstimate > 0 && lastKnockbackEstimate < minKnockback.get()) {
						dampensSkippedSmall++;
						dampenedThisHit = true;
						return;
					}
					// Scale Once compounds less than Continuous; both keep
					// vertical velocity unless Dampen Vertical is on.
					dampenedThisHit = true;
					dampensApplied++;
					Vec3 vel = mc.player.getDeltaMovement();
					double keep = 1.0 - reduction.get() / 100.0;
					double vy = dampenVertical.get() ? vel.y * keep : vel.y;
					mc.player.setDeltaMovement(vel.x * keep, vy, vel.z * keep);
					if (logDampens.get()) {
						PlayerData.logEvent("AntiKnockback: dampened " + residualMode.get()
							+ " x" + keep + " (est kb " + String.format("%.3f", lastKnockbackEstimate)
								+ ", dmg " + String.format("%.1f", lastDamageTaken) + ")");
					}
				}
			}
		}

		private void drawSparkline(GuiGraphicsExtractor g, int x, int y, int w, int h) {
			int n = Math.min(kbIdx, kbHistory.length);
			if (n <= 1) {
				return;
			}
			double max = 0.01;
			for (int i = 0; i < n; i++) {
				max = Math.max(max, kbHistory[i]);
			}
			for (int i = 0; i < n; i++) {
				double v = kbHistory[(kbIdx - n + i + kbHistory.length * 2) % kbHistory.length];
				int bw = Math.max(1, w / n);
				int bh = (int) Math.round(v / max * (h - 2));
				int bx = x + i * bw;
				fill(g, bx, y + h - bh, bx + bw - 1, y + h, Theme.accent());
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			if (graphics == null || !enabled || !debugHud.get()) {
				return;
			}
			int w = 200;
			int h = 176;
			fill(graphics, 4, 8, 4 + w, 8 + h, 0xB0081424);
			outline(graphics, 4, 8, w, h, Theme.accent());
			drawText(graphics, "Anti Knockback [debug]", 8, 11, Theme.accent());
			int line = 24;
			drawText(graphics, "Reduction: " + reduction.get() + "%  (mixin applies)", 8, line, 0xFFDDDDDD);
			line += 11;
			drawText(graphics, "Hits: " + hitsDetected + "  Dampens: " + dampensApplied, 8, line, 0xFFAAAAAA);
			line += 11;
			drawText(graphics, "Last kb est: " + String.format("%.3f", lastKnockbackEstimate) + "  Avg: " + String.format("%.3f", averageKnockback()), 8, line, 0xFFAAAAAA);
			line += 11;
			drawText(graphics, "Residual: " + residualMode.get() + "  Window: " + dampenWindow.get() + "t", 8, line, 0xFFAAAAAA);
			line += 11;
			drawText(graphics, "Skip block " + dampensSkippedBlocking + "  small " + dampensSkippedSmall, 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "MinKb: " + minKnockback.get() + "  BlockingOnly: " + onlyWhileBlocking.get(), 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "Vertical: " + dampenVertical.get() + "  Cooldown: " + hitCooldownTicks.get() + "t", 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "LargestKb: " + String.format("%.3f", largestKnockback) + "  Hits/min: " + String.format("%.1f", hitsPerMinute()), 8, line, 0xFF666666);
			line += 11;
			drawText(graphics, "Mode: " + residualMode.get() + "  DampenLeft: " + dampenTicks + "t", 8, line, 0xFF555555);
			line += 11;
			drawText(graphics, "AvgKb: " + String.format("%.3f", averageKnockback()) + "  Window: " + dampenWindow.get() + "t", 8, line, 0xFF555555);
			line += 11;
			drawText(graphics, "Log: " + logDampens.get() + "  LastHitAge: "
					+ (lastHitTick < 0 ? "-" : (mc() != null && mc().player != null ? (mc().player.tickCount - lastHitTick) + "t" : "-")), 8, line, 0xFF888888);
			drawSparkline(graphics, 8, 134, w - 16, 16);
		}
	}

	// =============================================================================
	public static final class Velocity extends Module {
		private final Setting.IntSetting horizontalPercent = int_("Horizontal Percent", 100, 0, 100);
		private final Setting.IntSetting verticalPercent = int_("Vertical Percent", 100, 0, 100);
		private final Setting.BoolSetting jumpReset = bool("Jump Reset On Hit", false);
		private final Setting.BoolSetting sprintReset = bool("Sprint Reset On Hit", false);
		private final Setting.IntSetting verticalWindowTicks = int_("Vertical Window Ticks", 6, 1, 20);
		private final Setting.BoolSetting verticalPositiveOnly = bool("Vertical Positive Only", true);
		private final Setting.IntSetting jumpResetCooldown = int_("Jump Reset Cooldown Ticks", 10, 0, 100);
		private final Setting.IntSetting sprintResetDuration = int_("Sprint Reset Duration Ticks", 1, 1, 20);
		private final Setting.DoubleSetting minSpikeToScale = dbl("Min Velocity Spike", 0.0, 0.0, 1.0, 0.01);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private float lastHealth = -1;
		private int verticalWindow;
		private boolean verticalApplied;
		private boolean restoreSprint;
		private int sprintResetLeft;
		private int lastJumpResetTick = -10000;
		private long hitsSeen;
		private long verticalScales;
		private long jumpResets;
		private long sprintResets;
		private double lastVerticalBefore;
		private double lastVerticalAfter;
		private double lastHSpike;
		private double prevH;
		private double prevVy;
		private double lastVySpike;
		private double largestHSpike;
		private double spikeSum;
		private long firstResetAtMs;
		private int lastJumpResetAgeSrc = -1;
		private final double[] vyHistory = new double[40];
		private int vyIdx;

		public Velocity() {
			super("Velocity", "Fine-grained velocity control: horizontal knockback scaling plus vertical scaling and jump/sprint resets on hit.", Category.MOVEMENT);
		}

		@Override
		public void onDisable() {
			Minecraft mc = mc();
			if (mc != null && mc.player != null && restoreSprint) {
				setKeyDown(mc.options.keySprint, true);
			}
			lastHealth = -1;
			verticalWindow = 0;
			verticalApplied = false;
			restoreSprint = false;
			sprintResetLeft = 0;
		}

		private double horizontalSpeedOf(Vec3 vel) {
			return Math.hypot(vel.x, vel.z);
		}

		private void recordVy(double value) {
			vyHistory[vyIdx % vyHistory.length] = value;
			vyIdx++;
		}

		private double resetsPerMinute() {
			long total = jumpResets + sprintResets;
			if (firstResetAtMs <= 0 || total <= 0) {
				return 0;
			}
			double minutes = Math.max(0.05, (System.currentTimeMillis() - firstResetAtMs) / 60000.0);
			return total / minutes;
		}

		private int jumpResetAge(Minecraft mc) {
			if (mc == null || mc.player == null || lastJumpResetTick < 0) {
				return -1;
			}
			return mc.player.tickCount - lastJumpResetTick;
		}

		private double averageSpike() {
			return hitsSeen <= 0 ? 0 : spikeSum / hitsSeen;
		}

		private double averageAbsVy() {
			int n = Math.min(vyIdx, vyHistory.length);
			if (n <= 0) {
				return 0;
			}
			double sum = 0;
			for (int i = 0; i < n; i++) {
				sum += Math.abs(vyHistory[i]);
			}
			return sum / n;
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			Vec3 velNow = mc.player.getDeltaMovement();
			double hNow = horizontalSpeedOf(velNow);
			if (restoreSprint) {
				// Sprint Reset interrupts sprint for a few ticks, then the
				// key state is restored instead of staying stuck off.
				if (--sprintResetLeft <= 0) {
					setKeyDown(mc.options.keySprint, true);
					restoreSprint = false;
				}
			}
			float health = mc.player.getHealth();
			boolean damaged = lastHealth >= 0 && health < lastHealth - 0.01f;
			if (damaged) {
				hitsSeen++;
				lastVySpike = Math.abs(velNow.y - prevVy);
				verticalWindow = verticalWindowTicks.get();
				verticalApplied = false;
				lastHSpike = Math.max(0, hNow - prevH);
				if (lastHSpike > largestHSpike) {
					largestHSpike = lastHSpike;
				}
				spikeSum += lastHSpike;
				if (firstResetAtMs == 0) {
					firstResetAtMs = System.currentTimeMillis();
				}
				if (jumpReset.get() && onGroundField(mc.player)
						&& mc.player.tickCount - lastJumpResetTick >= jumpResetCooldown.get()) {
					jump();
					jumpResets++;
					lastJumpResetTick = mc.player.tickCount;
				}
				if (sprintReset.get() && mc.player.isSprinting()) {
					setKeyDown(mc.options.keySprint, false);
					restoreSprint = true;
					sprintResetLeft = sprintResetDuration.get();
					sprintResets++;
				}
			}
			lastHealth = health;
			prevH = hNow;
			prevVy = velNow.y;
			if (verticalWindow > 0) {
				verticalWindow--;
				if (!verticalApplied) {
					Vec3 vel = mc.player.getDeltaMovement();
					double ratio = verticalPercent.get() / 100.0;
					boolean spikeOk = lastHSpike >= minSpikeToScale.get();
					if (spikeOk && (vel.y > 0 || !verticalPositiveOnly.get())) {
						lastVerticalBefore = vel.y;
						double after = vel.y * ratio;
						mc.player.setDeltaMovement(vel.x, after, vel.z);
						lastVerticalAfter = after;
						recordVy(vel.y);
						verticalApplied = true;
						verticalScales++;
					}
				}
			}
		}

		private void drawSparkline(GuiGraphicsExtractor g, int x, int y, int w, int h) {
			int n = Math.min(vyIdx, vyHistory.length);
			if (n <= 1) {
				return;
			}
			double max = 0.01;
			for (int i = 0; i < n; i++) {
				max = Math.max(max, Math.abs(vyHistory[i]));
			}
			for (int i = 0; i < n; i++) {
				double v = Math.abs(vyHistory[(vyIdx - n + i + vyHistory.length * 2) % vyHistory.length]);
				int bw = Math.max(1, w / n);
				int bh = (int) Math.round(v / max * (h - 2));
				int bx = x + i * bw;
				fill(g, bx, y + h - bh, bx + bw - 1, y + h, Theme.accent());
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			if (graphics == null || !enabled || !debugHud.get()) {
				return;
			}
			int w = 200;
			int h = 165;
			fill(graphics, 4, 8, 4 + w, 8 + h, 0xB0081424);
			outline(graphics, 4, 8, w, h, Theme.accent());
			drawText(graphics, "Velocity [debug]", 8, 11, Theme.accent());
			int line = 24;
			drawText(graphics, "Horizontal: " + horizontalPercent.get() + "%  Vertical: " + verticalPercent.get() + "%", 8, line, 0xFFDDDDDD);
			line += 11;
			drawText(graphics, "Hits: " + hitsSeen + "  Scales: " + verticalScales + "  Spike: " + String.format("%.3f", lastHSpike), 8, line, 0xFFAAAAAA);
			line += 11;
			drawText(graphics, "JumpResets: " + jumpResets + "  SprintResets: " + sprintResets, 8, line, 0xFFAAAAAA);
			line += 11;
			drawText(graphics, "Last Vy: " + String.format("%.3f", lastVerticalBefore) + " -> " + String.format("%.3f", lastVerticalAfter)
					+ "  Avg|vy|: " + String.format("%.3f", averageAbsVy()), 8, line, 0xFFAAAAAA);
			line += 11;
			drawText(graphics, "Window: " + verticalWindowTicks.get() + "t  PositiveOnly: " + verticalPositiveOnly.get(), 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "JumpCD: " + jumpResetCooldown.get() + "t  SprintDur: " + sprintResetDuration.get() + "t", 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "MinSpike: " + minSpikeToScale.get() + " (horizontal % is mixin-side)", 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "VySpike: " + String.format("%.3f", lastVySpike) + "  PrevVy: " + String.format("%.3f", prevVy), 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "LargestSpike: " + String.format("%.3f", largestHSpike) + "  AvgSpike: " + String.format("%.3f", averageSpike()), 8, line, 0xFF666666);
			line += 11;
			drawText(graphics, "Resets/min: " + String.format("%.1f", resetsPerMinute()) + "  JumpAge: " + jumpResetAge(mc()) + "t", 8, line, 0xFF666666);
			drawSparkline(graphics, 8, 134, w - 16, 16);
		}
	}
}
