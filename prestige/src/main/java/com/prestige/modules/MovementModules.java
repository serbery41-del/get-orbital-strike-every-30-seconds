package com.prestige.modules;

import static com.prestige.core.Ctx.*;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

import com.prestige.core.Category;
import com.prestige.core.Module;
import com.prestige.core.PlayerData;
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
		private final Setting.BoolSetting autoEquip = bool("Auto Equip Elytra", true);
		private boolean warned;

		public ElytraFly() {
			super("Elytra Fly", "Powered elytra flight: climb with Jump, descend with Sneak, glide forward with your view direction.", Category.MOVEMENT);
		}

		@Override
		public void onDisable() {
			Minecraft mc = mc();
			if (mc != null) {
				setOnGroundField(mc.player, false);
			}
		}

		private boolean wearingElytra() {
			return itemPath(menuStack(6)).contains("elytra");
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			boolean active = mode.get().equals("Always") || isKeyDown(mc.options.keyJump);
			if (!wearingElytra()) {
				if (autoEquip.get() && tickCount % 10 == 0 && menu() == playerMenu()) {
					int slot = findMenuSlot(s -> itemPath(s).contains("elytra"));
					if (slot >= 0 && slot != 6) {
						swapMenuSlots(slot, 6);
					}
				}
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
			Vec3 look = lookVector(mc.player);
			double horizontalLen = Math.hypot(look.x, look.z);
			double hx = horizontalLen < 1.0E-4 ? 0 : look.x / horizontalLen;
			double hz = horizontalLen < 1.0E-4 ? 0 : look.z / horizontalLen;
			double vy;
			if (isKeyDown(mc.options.keyJump)) {
				vy = climbSpeed.get();
			} else if (isKeyDown(mc.options.keyShift)) {
				vy = -climbSpeed.get();
			} else {
				vy = -0.06 + look.y * 0.4;
			}
			mc.player.setDeltaMovement(hx * horizontalSpeed.get(), vy, hz * horizontalSpeed.get());
			setOnGroundField(mc.player, true); // suppress fall damage while fly-glide is engaged
			trackedFallDistance = 0;
			mc.player.fallDistance = 0;
		}
	}

	// =============================================================================
	// 32. Speed
	// =============================================================================
	public static final class Speed extends Module {
		private final Setting.DoubleSetting speed = dbl("Speed", 0.38, 0.1, 1.2, 0.02);
		private final Setting.ChoiceSetting mode = choice("Mode", "Ground Only", "Ground Only", "Always");
		private final Setting.BoolSetting airControl = bool("Air Control", true);
		private final Setting.DoubleSetting blend = dbl("Velocity Blend", 1.0, 0.05, 1.0, 0.05);
		private final Setting.BoolSetting inLiquid = bool("Apply In Liquid", false);

		public Speed() {
			super("Speed", "Scales horizontal velocity toward the configured speed while moving.", Category.MOVEMENT);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			if (!inLiquid.get() && (mc.player.isInWater() || mc.player.isInLava())) {
				return;
			}
			boolean onGround = onGroundField(mc.player);
			boolean groundOnly = mode.get().equals("Ground Only");
			if (groundOnly && !onGround && !airControl.get()) {
				return;
			}
			Vec3 input = inputDirection(mc, false);
			if (input.lengthSqr() < 1.0E-4) {
				return;
			}
			Vec3 vel = mc.player.getDeltaMovement();
			double target = speed.get();
			if (groundOnly && !onGround) {
				// Air Control keeps influence in the air at reduced strength
				// instead of snapping velocity like the Ground Only mode.
				target *= 0.55;
			}
			double b = blend.get();
			double nx = vel.x + (input.x * target - vel.x) * b;
			double nz = vel.z + (input.z * target - vel.z) * b;
			mc.player.setDeltaMovement(nx, vel.y, nz);
		}
	}

	// =============================================================================
	// 33. Flight
	// =============================================================================
	public static final class Flight extends Module {
		private final Setting.DoubleSetting horizontalSpeed = dbl("Horizontal Speed", 0.5, 0.05, 2.0, 0.05);
		private final Setting.DoubleSetting verticalSpeed = dbl("Vertical Speed", 0.45, 0.05, 1.5, 0.05);
		private final Setting.BoolSetting sneakDescend = bool("Sneak To Descend", true);
		private final Setting.BoolSetting noFall = bool("Reset Fall Distance", true);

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

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			Vec3 input = inputDirection(mc, false);
			double vy = 0;
			if (isKeyDown(mc.options.keyJump)) {
				vy = verticalSpeed.get();
			} else if (sneakDescend.get() && isKeyDown(mc.options.keyShift)) {
				vy = -verticalSpeed.get();
			}
			mc.player.setDeltaMovement(input.x * horizontalSpeed.get(), vy, input.z * horizontalSpeed.get());
			if (noFall.get()) {
				setOnGroundField(mc.player, true);
				trackedFallDistance = 0;
				mc.player.fallDistance = 0;
			}
		}
	}

	// =============================================================================
	// 34. Step
	// =============================================================================
	public static final class Step extends Module {
		private final Setting.DoubleSetting height = dbl("Step Height", 1.0, 0.5, 3.0, 0.25);
		private final Setting.ChoiceSetting mode = choice("Mode", "Teleport", "Teleport", "Velocity");
		private final Setting.BoolSetting onlyMoving = bool("Only While Moving Forward", true);
		private int stepCooldown;

		public Step() {
			super("Step", "Instantly steps up single blocks without jumping (teleport or velocity boost).", Category.MOVEMENT);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc) || !onGroundField(mc.player)) {
				return;
			}
			if (stepCooldown > 0) {
				stepCooldown--;
				return;
			}
			if (onlyMoving.get() && !isKeyDown(mc.options.keyUp)) {
				return;
			}
			if (isKeyDown(mc.options.keyShift)) {
				return; // sneaking: never step
			}
			Vec3 vel = mc.player.getDeltaMovement();
			if (vel.y > 0.08) {
				return; // already jumping/rising: let the jump finish
			}
			double horiz = Math.hypot(vel.x, vel.z);
			if (horiz < 0.02 && onlyMoving.get()) {
				return;
			}
			if (!wallInFront(mc.player, 0.7)) {
				return;
			}
			double step = height.get();
			// Ensure headroom at the raised position.
			BlockPos raisedFeet = BlockPos.containing(mc.player.getX(), mc.player.getY() + step, mc.player.getZ());
			if (!isAir(raisedFeet) || !isAir(raisedFeet.above())) {
				return;
			}
			stepCooldown = 6;
			if (mode.get().equals("Teleport")) {
				// Nudge forward onto the ledge so the raised position is over
				// the step block, not still beside it.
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
			} else {
				double vy = Math.max(0.42, step * 0.45);
				mc.player.setDeltaMovement(vel.x, vy, vel.z);
			}
		}
	}

	// =============================================================================
	// 35. Spider
	// =============================================================================
	public static final class Spider extends Module {
		private final Setting.DoubleSetting climbSpeed = dbl("Climb Speed", 0.25, 0.05, 1.0, 0.05);
		private final Setting.BoolSetting requireWall = bool("Require Wall Contact", true);
		private final Setting.BoolSetting dampenHorizontal = bool("Dampen Horizontal", true);
		private final Setting.BoolSetting requireForward = bool("Require Forward Input", true);

		public Spider() {
			super("Spider", "Climbs vertically when pressed against a wall (auto web-climb).", Category.MOVEMENT);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			if (requireForward.get() && !isKeyDown(mc.options.keyUp)) {
				return;
			}
			Vec3 vel = mc.player.getDeltaMovement();
			double horiz = Math.hypot(vel.x, vel.z);
			if (requireWall.get()) {
				double dx;
				double dz;
				boolean againstWall;
				if (horiz > 0.01) {
					dx = vel.x / horiz;
					dz = vel.z / horiz;
					BlockPos probe = BlockPos.containing(mc.player.getX() + dx * 0.75, mc.player.getY() + 0.6, mc.player.getZ() + dz * 0.75);
					againstWall = isSolidBlock(probe) || isSolidBlock(probe.above());
				} else {
					double yaw = Math.toRadians(mc.player.getYRot());
					dx = -Math.sin(yaw);
					dz = Math.cos(yaw);
					againstWall = wallInFront(mc.player, 0.75);
				}
				if (!againstWall) {
					return;
				}
				// Near the top of the wall: stop climbing so the player can
				// mantle over instead of grinding against the lip forever.
				BlockPos aboveProbe = BlockPos.containing(mc.player.getX() + dx * 0.75, mc.player.getY() + 1.9, mc.player.getZ() + dz * 0.75);
				if (!isSolidBlock(aboveProbe) && !isSolidBlock(aboveProbe.above())) {
					return;
				}
			}
			double nx = dampenHorizontal.get() ? vel.x * 0.25 : vel.x;
			double nz = dampenHorizontal.get() ? vel.z * 0.25 : vel.z;
			mc.player.setDeltaMovement(nx, climbSpeed.get(), nz);
		}
	}

	// =============================================================================
	// 36. Jesus
	// =============================================================================
	public static final class Jesus extends Module {
		private final Setting.ChoiceSetting liquids = choice("Liquids", "Water", "Water", "Lava", "Both");
		private final Setting.DoubleSetting liquidSpeed = dbl("Liquid Speed", 0.3, 0.05, 1.0, 0.05);
		private final Setting.BoolSetting sinkWithSneak = bool("Sneak To Sink", true);

		public Jesus() {
			super("Jesus", "Walk (and stand) on liquids: buoyancy clamps sinking while you move across the surface.", Category.MOVEMENT);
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
				return;
			}
			if (sinkWithSneak.get() && isKeyDown(mc.options.keyShift)) {
				return; // let vanilla sinking happen
			}
			Vec3 vel = mc.player.getDeltaMovement();
			Vec3 input = inputDirection(mc, false);
			// Near the surface (waist-deep probe is air) barely sink at all,
			// so riding the surface does not bob under.
			Vec3 pos = mc.player.position();
			boolean atSurface = !blockPathAt(BlockPos.containing(pos.x, pos.y + 1.0, pos.z)).contains("water")
					&& !blockPathAt(BlockPos.containing(pos.x, pos.y + 1.0, pos.z)).contains("lava");
			double vy = Math.max(vel.y, atSurface ? -0.015 : -0.04);
			double hx = vel.x;
			double hz = vel.z;
			if (input.lengthSqr() > 1.0E-4) {
				hx = input.x * liquidSpeed.get();
				hz = input.z * liquidSpeed.get();
			}
			mc.player.setDeltaMovement(hx, vy, hz);
			setOnGroundField(mc.player, true);
		}
	}

	// =============================================================================
	// 37. No Fall
	// =============================================================================
	public static final class NoFall extends Module {
		private final Setting.ChoiceSetting mode = choice("Mode", "Spoof On Ground", "Spoof On Ground", "Clamp Velocity");
		private final Setting.DoubleSetting spoofDistance = dbl("Ground Distance", 3.0, 0.5, 8.0, 0.5);
		private final Setting.IntSetting minimumFall = int_("Minimum Fall Distance", 3, 1, 20);
		private double ownFall;

		public NoFall() {
			super("No Fall", "Prevents fall damage: spoofs the on-ground state in position packets near the ground, or clamps descent speed.", Category.MOVEMENT);
		}

		@Override
		public void onDisable() {
			Minecraft mc = mc();
			if (mc != null && mc.player != null) {
				setOnGroundField(mc.player, false);
			}
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			Vec3 vel = mc.player.getDeltaMovement();
			if (onGroundField(mc.player)) {
				ownFall = 0;
				return;
			}
			if (vel.y < 0) {
				ownFall -= vel.y;
			}
			if (vel.y >= -0.05 || ownFall < minimumFall.get()) {
				return;
			}
			double groundDist = groundDistanceBelow(mc.player, spoofDistance.get());
			if (mode.get().equals("Spoof On Ground")) {
				if (groundDist <= spoofDistance.get()) {
					setOnGroundField(mc.player, true);
					trackedFallDistance = 0;
					mc.player.fallDistance = 0;
					ownFall = 0;
				}
			} else {
				if (groundDist < 1.2 && vel.y < -0.35) {
					mc.player.setDeltaMovement(vel.x, -0.35, vel.z);
				}
			}
		}
	}

	// =============================================================================
	// 38. Freecam
	// =============================================================================
	public static final class Freecam extends Module {
		private final Setting.DoubleSetting speed = dbl("Speed", 0.8, 0.1, 3.0, 0.1);
		private final Setting.DoubleSetting verticalSpeed = dbl("Vertical Speed", 0.8, 0.1, 3.0, 0.1);
		private final Setting.BoolSetting freezeBody = bool("Freeze Body", true);
		private final Setting.BoolSetting cameraMode = bool("Camera Entity Mode (fallback: position)", true);

		private Entity cameraStand;
		private boolean cameraActive;
		private Vec3 savedPos;
		private float savedYaw;
		private float savedPitch;

		public Freecam() {
			super("Freecam", "Free camera exploration: detaches the camera (body frozen), WASD + Jump/Sneak to fly the camera; restores on disable.", Category.MOVEMENT);
		}

		@Override
		public void onEnable() {
			Minecraft mc = mc();
			cameraStand = null;
			cameraActive = false;
			savedPos = null;
			if (mc == null || mc.player == null || mc.level == null) {
				return;
			}
			savedPos = mc.player.position();
			savedYaw = mc.player.getYRot();
			savedPitch = mc.player.getXRot();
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
			} else if (savedPos != null) {
				// Positional fallback: return the body to where freecam started.
				mc.player.setPos(savedPos.x, savedPos.y, savedPos.z);
				mc.player.setDeltaMovement(0, 0, 0);
				mc.player.setYRot(savedYaw);
				mc.player.setXRot(savedPitch);
				mc.player.fallDistance = 0;
				trackedFallDistance = 0;
			}
			cameraStand = null;
			cameraActive = false;
			savedPos = null;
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
			if (cameraActive && cameraStand != null) {
				Vec3 next = cameraStand.position().add(input.x * speed.get(), vy, input.z * speed.get());
				cameraStand.setPos(next.x, next.y, next.z);
				cameraStand.setYRot(mc.player.getYRot());
				cameraStand.setXRot(mc.player.getXRot());
				if (freezeBody.get()) {
					mc.player.setDeltaMovement(0, 0, 0);
					setOnGroundField(mc.player, true);
				}
			} else {
				mc.player.setDeltaMovement(input.x * speed.get(), vy, input.z * speed.get());
				setOnGroundField(mc.player, true);
				trackedFallDistance = 0;
			}
		}
	}

	// =============================================================================
	// 39. Anti Knockback
	// =============================================================================
	public static final class AntiKnockback extends Module {
		private final Setting.IntSetting reduction = int_("Strength Reduction Percent", 50, 0, 100);
		private final Setting.BoolSetting residualDampen = bool("Residual Velocity Dampen", false);
		private final Setting.IntSetting dampenWindow = int_("Dampen Window Ticks", 5, 1, 20);

		private float lastHealth = -1;
		private int lastHurtTime;
		private int dampenTicks;
		private boolean dampenedThisHit;

		public AntiKnockback() {
			super("Anti Knockback", "Scales incoming knockback strength (via the knockback mixin); optional residual-velocity dampening after hits.", Category.MOVEMENT);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			float health = mc.player.getHealth();
			boolean hit = (lastHealth >= 0 && health < lastHealth - 0.01f)
					|| (mc.player.hurtTime > 0 && lastHurtTime == 0);
			if (hit) {
				dampenTicks = dampenWindow.get();
				dampenedThisHit = false;
			}
			lastHurtTime = mc.player.hurtTime;
			lastHealth = health;
			if (residualDampen.get() && dampenTicks > 0) {
				dampenTicks--;
				if (!dampenedThisHit) {
					// Apply the reduction once per hit instead of compounding
					// it every tick for the whole window.
					dampenedThisHit = true;
					Vec3 vel = mc.player.getDeltaMovement();
					double keep = 1.0 - reduction.get() / 100.0;
					mc.player.setDeltaMovement(vel.x * keep, vel.y, vel.z * keep);
				}
			}
		}
	}

	// =============================================================================
	// 40. Velocity
	// =============================================================================
	public static final class Velocity extends Module {
		private final Setting.IntSetting horizontalPercent = int_("Horizontal Percent", 100, 0, 100);
		private final Setting.IntSetting verticalPercent = int_("Vertical Percent", 100, 0, 100);
		private final Setting.BoolSetting jumpReset = bool("Jump Reset On Hit", false);
		private final Setting.BoolSetting sprintReset = bool("Sprint Reset On Hit", false);

		private float lastHealth = -1;
		private int verticalWindow;
		private boolean verticalApplied;
		private boolean restoreSprint;

		public Velocity() {
			super("Velocity", "Fine-grained velocity control: horizontal knockback scaling plus vertical scaling and jump/sprint resets on hit.", Category.MOVEMENT);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			if (restoreSprint) {
				// Sprint Reset only interrupts sprint for one tick, then the
				// key state is restored instead of staying stuck off.
				setKeyDown(mc.options.keySprint, true);
				restoreSprint = false;
			}
			float health = mc.player.getHealth();
			boolean damaged = lastHealth >= 0 && health < lastHealth - 0.01f;
			if (damaged) {
				verticalWindow = 6;
				verticalApplied = false;
				if (jumpReset.get() && onGroundField(mc.player)) {
					jump();
				}
				if (sprintReset.get() && mc.player.isSprinting()) {
					setKeyDown(mc.options.keySprint, false);
					restoreSprint = true;
				}
			}
			lastHealth = health;
			if (verticalWindow > 0) {
				verticalWindow--;
				if (!verticalApplied) {
					Vec3 vel = mc.player.getDeltaMovement();
					double ratio = verticalPercent.get() / 100.0;
					if (vel.y > 0) {
						mc.player.setDeltaMovement(vel.x, vel.y * ratio, vel.z);
						verticalApplied = true;
					}
				}
			}
		}
	}
}
