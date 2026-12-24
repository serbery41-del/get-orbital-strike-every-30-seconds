package com.prestige.core;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.Packet;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Central helper layer used by every module: world access, target selection,
 * rotation control, inventory manipulation (server-synced container clicks),
 * interaction (attack/use/place), block scanning and screen projection for
 * through-wall HUD markers. Keeping all Minecraft API surface in this one
 * class makes the 26.2 (Mojang-mapped, unobfuscated) surface auditable.
 *
 * <p>All methods are null-safe: they return neutral values when no client,
 * player or level is present, which lets the head-less smoke test exercise
 * every module individually.
 */
public final class Ctx {
	private Ctx() {
	}

	// --- Client / world access ----------------------------------------------

	public static Minecraft mc() {
		try {
			return Minecraft.getInstance();
		} catch (Throwable t) {
			return null;
		}
	}

	// --- Server-side silent rotation (spoofed rotation on the wire, real POV untouched) ---
	public static float silentYaw;
	public static float silentPitch;
	public static boolean silentRotationActive;
	private static long silentExpiresAtMs;

	public static void setSilentRotation(float yaw, float pitch) {
		silentYaw = yaw;
		silentPitch = pitch;
		silentRotationActive = true;
		silentExpiresAtMs = System.currentTimeMillis() + 250L;
	}

	public static void clearSilentRotation() {
		silentRotationActive = false;
	}

	public static boolean silentRotationLive() {
		if (!silentRotationActive) {
			return false;
		}
		if (System.currentTimeMillis() > silentExpiresAtMs) {
			silentRotationActive = false;
			return false;
		}
		return true;
	}

	public static LocalPlayer player(Minecraft mc) {
		return mc == null ? null : mc.player;
	}

	public static LocalPlayer player() {
		Minecraft mc = mc();
		return mc == null ? null : mc.player;
	}

	public static ClientLevel level(Minecraft mc) {
		return mc == null ? null : mc.level;
	}

	public static ClientLevel level() {
		Minecraft mc = mc();
		return mc == null ? null : mc.level;
	}

	public static boolean ready(Minecraft mc) {
		return mc != null && mc.player != null && mc.level != null;
	}

	public static boolean ready() {
		return ready(mc());
	}

	// --- Identity helpers -----------------------------------------------------

	public static String registryId(Object registryEntry) {
		try {
			net.minecraft.resources.Identifier id = BuiltInRegistries.ITEM.getKey((net.minecraft.world.item.Item) registryEntry);
			return id == null ? "" : id.toString();
		} catch (Throwable t) {
			return "";
		}
	}

	public static String itemId(ItemStack stack) {
		if (stack == null || stack.isEmpty()) {
			return "";
		}
		try {
			net.minecraft.resources.Identifier id = BuiltInRegistries.ITEM.getKey(stack.getItem());
			return id == null ? "" : id.toString();
		} catch (Throwable t) {
			return "";
		}
	}

	public static String itemPath(ItemStack stack) {
		String id = itemId(stack);
		int colon = id.indexOf(':');
		return colon >= 0 ? id.substring(colon + 1) : id;
	}

	public static String blockId(net.minecraft.world.level.block.Block block) {
		if (block == null) {
			return "";
		}
		try {
			net.minecraft.resources.Identifier id = BuiltInRegistries.BLOCK.getKey(block);
			return id == null ? "" : id.toString();
		} catch (Throwable t) {
			return "";
		}
	}

	public static String blockPathAt(BlockPos pos) {
		ClientLevel level = level();
		if (level == null || pos == null) {
			return "";
		}
		String id = blockId(level.getBlockState(pos).getBlock());
		int colon = id.indexOf(':');
		return colon >= 0 ? id.substring(colon + 1) : id;
	}

	public static String entityTypeId(Entity entity) {
		if (entity == null) {
			return "";
		}
		try {
			net.minecraft.resources.Identifier id = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
			return id == null ? "" : id.toString();
		} catch (Throwable t) {
			return "";
		}
	}

	public static String entityTypePath(Entity entity) {
		String id = entityTypeId(entity);
		int colon = id.indexOf(':');
		return colon >= 0 ? id.substring(colon + 1) : id;
	}

	public static String displayName(Entity entity) {
		if (entity == null) {
			return "";
		}
		try {
			return entity.getName().getString();
		} catch (Throwable t) {
			return entityTypePath(entity);
		}
	}

	public static boolean isPlayer(Entity e) {
		return e instanceof Player;
	}

	public static boolean isLiving(Entity e) {
		return e instanceof LivingEntity && e.isAlive();
	}

	private static final String[] HOSTILE_HINTS = {
			"zombie", "drowned", "husk", "skeleton", "stray", "bogged", "spider", "cave_spider",
			"creeper", "enderman", "witch", "phantom", "pillager", "vindicator", "evoker", "ravager",
			"blaze", "ghast", "magma_cube", "slime", "vex", "warden", "hoglin", "zoglin", "piglin",
			"brute", "guardian", "elder_guardian", "shulker", "silverfish", "endermite", "wither", "breeze"
	};

	public static boolean isHostile(Entity e) {
		if (e == null || e instanceof Player) {
			return false;
		}
		String type = entityTypePath(e);
		for (String hint : HOSTILE_HINTS) {
			if (type.contains(hint)) {
				return true;
			}
		}
		return false;
	}

	public static float health(Entity e) {
		return e instanceof LivingEntity living ? living.getHealth() : 0.0f;
	}

	public static float maxHealth(Entity e) {
		return e instanceof LivingEntity living ? living.getMaxHealth() : 1.0f;
	}

	public static double distance(Entity a, Entity b) {
		if (a == null || b == null) {
			return Double.MAX_VALUE;
		}
		return a.distanceTo(b);
	}

	// --- Vectors / rotation ---------------------------------------------------

	/** View direction computed from yaw/pitch (Minecraft convention: yaw 0 = +Z/south). */
	public static Vec3 viewVector(float yawDeg, float pitchDeg) {
		double yaw = Math.toRadians(yawDeg);
		double pitch = Math.toRadians(pitchDeg);
		double cp = Math.cos(pitch);
		return new Vec3(-Math.sin(yaw) * cp, -Math.sin(pitch), Math.cos(yaw) * cp);
	}

	public static Vec3 lookVector(Entity entity) {
		if (entity == null) {
			return new Vec3(0, 0, 1);
		}
		return viewVector(entity.getYRot(), entity.getXRot());
	}

	public static float yawTo(Vec3 from, Vec3 to) {
		double dx = to.x - from.x;
		double dz = to.z - from.z;
		return (float) Math.toDegrees(Math.atan2(-dx, dz));
	}

	public static float pitchTo(Vec3 from, Vec3 to) {
		double dx = to.x - from.x;
		double dy = to.y - from.y;
		double dz = to.z - from.z;
		double horizontal = Math.sqrt(dx * dx + dz * dz);
		return (float) Math.toDegrees(Math.atan2(-dy, horizontal));
	}

	public static float wrapDegrees(float value) {
		float v = value % 360.0f;
		if (v > 180.0f) {
			v -= 360.0f;
		}
		if (v < -180.0f) {
			v += 360.0f;
		}
		return v;
	}

	/** Smoothly rotates the local player toward a world position. Returns the remaining angle in degrees. */
	public static float rotateToward(Vec3 target, double smoothing, boolean pitch) {
		LocalPlayer p = player();
		if (p == null || target == null) {
			return 0.0f;
		}
		Vec3 eye = p.getEyePosition();
		float wantYaw = yawTo(eye, target);
		float wantPitch = pitchTo(eye, target);
		float dy = wrapDegrees(wantYaw - p.getYRot());
		float s = (float) Math.max(0.01, Math.min(1.0, smoothing));
		p.setYRot(p.getYRot() + dy * s);
		if (pitch) {
			float dp = wantPitch - p.getXRot();
			p.setXRot(p.getXRot() + dp * s);
		}
		return Math.abs(dy);
	}

	/** Angle (degrees) between the player's view and the direction to an entity. */
	public static double angleTo(Entity entity) {
		LocalPlayer p = player();
		if (p == null || entity == null) {
			return 180.0;
		}
		Vec3 dir = entity.getEyePosition().subtract(p.getEyePosition());
		if (dir.lengthSqr() < 1.0E-6) {
			return 0.0;
		}
		dir = dir.normalize();
		double dot = dir.dot(lookVector(p));
		return Math.toDegrees(Math.acos(Math.max(-1.0, Math.min(1.0, dot))));
	}

	public static boolean lookingAt(Entity entity, double maxDegrees) {
		return angleTo(entity) <= maxDegrees;
	}

	/** Does the entity's view direction point at the local player? */
	public static boolean entityLookingAtPlayer(Entity entity, double maxDegrees) {
		LocalPlayer p = player();
		if (p == null || entity == null) {
			return false;
		}
		Vec3 dir = p.getEyePosition().subtract(entity.getEyePosition());
		if (dir.lengthSqr() < 1.0E-6) {
			return true;
		}
		dir = dir.normalize();
		double dot = dir.dot(lookVector(entity));
		double deg = Math.toDegrees(Math.acos(Math.max(-1.0, Math.min(1.0, dot))));
		return deg <= maxDegrees;
	}

	// --- Per-tick entity snapshot ----------------------------------------------
	// Target scans are the hottest shared helpers in combat modules. Snapshot the
	// entity list once per client tick instead of re-iterating
	// level.entitiesForRendering() for every module every tick.
	private static List<Entity> entityCache = List.of();
	private static int entityCacheTick = Integer.MIN_VALUE;

	/** Refreshes the per-tick entity snapshot. Called once per client tick from the entrypoint. */
	public static void beginTick(Minecraft mc) {
		try {
			LocalPlayer p = player();
			ClientLevel level = level();
			if (p == null || level == null) {
				return;
			}
			int t = p.tickCount;
			if (t == entityCacheTick) {
				return;
			}
			entityCacheTick = t;
			List<Entity> snap = new ArrayList<>();
			for (Entity e : level.entitiesForRendering()) {
				if (e != null) {
					snap.add(e);
				}
			}
			entityCache = snap;
		} catch (Throwable ignored) {
		}
	}

	/** Entities for this tick from the snapshot; falls back to a live scan when stale. */
	public static Iterable<Entity> entities() {
		LocalPlayer p = player();
		if (p != null && p.tickCount == entityCacheTick) {
			return entityCache;
		}
		ClientLevel level = level();
		return level == null ? List.of() : level.entitiesForRendering();
	}

	// --- Target selection -----------------------------------------------------

	/**
	 * Nearest living entity matching the filters. Players/mobs can be toggled,
	 * friends can be excluded, and the local player is never returned.
	 */
	public static Entity nearestTarget(double range, boolean allowPlayers, boolean allowMobs, boolean skipFriends) {
		LocalPlayer p = player();
		ClientLevel level = level();
		if (p == null || level == null) {
			return null;
		}
		Entity best = null;
		double bestDist = range;
		for (Entity e : entities()) {
			if (e == null || e == p || !e.isAlive()) {
				continue;
			}
			boolean playerTarget = e instanceof Player;
			if (playerTarget && !allowPlayers) {
				continue;
			}
			if (!playerTarget && !allowMobs) {
				continue;
			}
			if (!playerTarget && !(e instanceof LivingEntity)) {
				continue;
			}
			if (playerTarget && skipFriends && PlayerData.isFriend(displayName(e))) {
				continue;
			}
			double d = p.distanceTo(e);
			if (d < bestDist) {
				bestDist = d;
				best = e;
			}
		}
		return best;
	}

	public static List<Entity> entitiesInRange(double range) {
		List<Entity> out = new ArrayList<>();
		LocalPlayer p = player();
		ClientLevel level = level();
		if (p == null || level == null) {
			return out;
		}
		for (Entity e : entities()) {
			if (e != null && e != p && e.isAlive() && p.distanceTo(e) <= range) {
				out.add(e);
			}
		}
		out.sort((a, b) -> Double.compare(p.distanceTo(a), p.distanceTo(b)));
		return out;
	}

	public static List<Player> playersInRange(double range) {
		List<Player> out = new ArrayList<>();
		LocalPlayer p = player();
		ClientLevel level = level();
		if (p == null || level == null) {
			return out;
		}
		for (Entity e : level.entitiesForRendering()) {
			if (e instanceof Player other && e != p && e.isAlive() && p.distanceTo(e) <= range) {
				out.add(other);
			}
		}
		out.sort((a, b) -> Double.compare(p.distanceTo(a), p.distanceTo(b)));
		return out;
	}

	/** The entity under the crosshair (vanilla hit result), or null. */
	public static Entity crosshairEntity() {
		Minecraft mc = mc();
		if (mc == null) {
			return null;
		}
		try {
			HitResult hit = mc.hitResult;
			if (hit instanceof EntityHitResult entityHit) {
				return entityHit.getEntity();
			}
		} catch (Throwable ignored) {
		}
		return null;
	}

	public static BlockHitResult crosshairBlock(double range) {
		Minecraft mc = mc();
		LocalPlayer p = player();
		ClientLevel level = level();
		if (mc == null || p == null || level == null) {
			return null;
		}
		try {
			HitResult hit = mc.hitResult;
			if (hit instanceof BlockHitResult blockHit && blockHit.getType() != HitResult.Type.MISS) {
				return blockHit;
			}
		} catch (Throwable ignored) {
		}
		return raycastBlock(p.getEyePosition(), lookVector(p), range);
	}

	public static BlockHitResult raycastBlock(Vec3 from, Vec3 direction, double range) {
		ClientLevel level = level();
		LocalPlayer p = player();
		if (level == null || from == null || direction == null) {
			return null;
		}
		Vec3 end = from.add(direction.scale(range));
		try {
			return level.clip(new ClipContext(from, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, p));
		} catch (Throwable t) {
			return null;
		}
	}

	public static boolean hasLineOfSight(Entity target) {
		LocalPlayer p = player();
		ClientLevel level = level();
		if (p == null || level == null || target == null) {
			return false;
		}
		try {
			BlockHitResult hit = level.clip(new ClipContext(
					p.getEyePosition(), target.getEyePosition(),
					ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
			return hit.getType() == HitResult.Type.MISS;
		} catch (Throwable t) {
			return false;
		}
	}

	/** Vanilla 0..1 attack-strength cooldown scale. */
	public static float attackStrength(float pingCompensation) {
		LocalPlayer p = player();
		if (p == null) {
			return 0.0f;
		}
		try {
			return p.getAttackStrengthScale(pingCompensation);
		} catch (Throwable t) {
			return 1.0f;
		}
	}

	public static boolean isBlockingWithShield(Entity e) {
		if (e instanceof LivingEntity living) {
			try {
				ItemStack used = living.getUseItem();
				return used != null && !used.isEmpty() && itemPath(used).contains("shield") && living.isUsingItem();
			} catch (Throwable t) {
				return false;
			}
		}
		return false;
	}

	// --- Inventory --------------------------------------------------------------
	// Player inventory menu slot layout (stable across versions):
	//   0 crafting result, 1-4 crafting grid, 5-8 armor (head..boots),
	//   9-35 main inventory, 36-44 hotbar, 45 offhand.

	public static AbstractContainerMenu menu() {
		LocalPlayer p = player();
		if (p == null) {
			return null;
		}
		try {
			return p.containerMenu;
		} catch (Throwable t) {
			return null;
		}
	}

	/** The player's own inventory menu (slot indices above apply even with no screen open). */
	public static AbstractContainerMenu playerMenu() {
		LocalPlayer p = player();
		return p == null ? null : p.inventoryMenu;
	}

	public static ItemStack menuStack(int menuSlot) {
		AbstractContainerMenu m = playerMenu();
		if (m == null || menuSlot < 0 || menuSlot >= m.slots.size()) {
			return ItemStack.EMPTY;
		}
		ItemStack stack = m.slots.get(menuSlot).getItem();
		return stack == null ? ItemStack.EMPTY : stack;
	}

	public static ItemStack mainHand() {
		LocalPlayer p = player();
		return p == null ? ItemStack.EMPTY : p.getMainHandItem();
	}

	public static ItemStack offHand() {
		LocalPlayer p = player();
		return p == null ? ItemStack.EMPTY : p.getOffhandItem();
	}

	public static int selectedHotbarIndex() {
		LocalPlayer p = player();
		if (p == null) {
			return 0;
		}
		try {
			Object inv = p.getInventory();
			Field f = findField(inv.getClass(), "selected");
			if (f != null) {
				f.setAccessible(true);
				return f.getInt(inv);
			}
		} catch (Throwable ignored) {
		}
		ItemStack held = mainHand();
		for (int i = 0; i < 9; i++) {
			if (menuStack(36 + i) == held) {
				return i;
			}
		}
		return 0;
	}

	/** Sets the selected hotbar slot (0..8). Falls back to a click-swap where needed. */
	public static void selectHotbar(int hotbarIndex) {
		LocalPlayer p = player();
		if (p == null || hotbarIndex < 0 || hotbarIndex > 8) {
			return;
		}
		try {
			Object inv = p.getInventory();
			Field f = findField(inv.getClass(), "selected");
			if (f != null) {
				f.setAccessible(true);
				f.setInt(inv, hotbarIndex);
				return;
			}
		} catch (Throwable ignored) {
		}
	}

	public static void clickSlot(int menuSlot, int button, ContainerInput type) {
		Minecraft mc = mc();
		LocalPlayer p = player();
		AbstractContainerMenu m = playerMenu();
		if (mc == null || mc.gameMode == null || p == null || m == null) {
			return;
		}
		if (menuSlot < 0 || menuSlot >= m.slots.size()) {
			return;
		}
		if (menu() != m) {
			// A container screen is open: player-menu clicks would desync
			// against the server's currently open menu. Refuse centrally so
			// every inventory module is safe without per-module checks.
			return;
		}
		try {
			mc.gameMode.handleContainerInput(m.containerId, menuSlot, button, type, p);
		} catch (Throwable ignored) {
		}
	}

	/** Swap two player-menu slots using the carried-stack pickup sequence. */
	public static void swapMenuSlots(int a, int b) {
		AbstractContainerMenu m = playerMenu();
		if (m == null || a == b) {
			return;
		}
		try {
			if (!m.getCarried().isEmpty()) {
				return;
			}
		} catch (Throwable ignored) {
		}
		clickSlot(a, 0, ContainerInput.PICKUP);
		clickSlot(b, 0, ContainerInput.PICKUP);
		clickSlot(a, 0, ContainerInput.PICKUP);
	}

	/** Finds a player-menu slot (5..45, i.e. excluding the crafting grid) matching a predicate, or -1. */
	public static int findMenuSlot(Predicate<ItemStack> predicate) {
		for (int i = 5; i <= 45; i++) {
			ItemStack stack = menuStack(i);
			if (!stack.isEmpty() && predicate.test(stack)) {
				return i;
			}
		}
		return -1;
	}

	public static int findHotbarSlot(Predicate<ItemStack> predicate) {
		for (int i = 36; i <= 44; i++) {
			ItemStack stack = menuStack(i);
			if (!stack.isEmpty() && predicate.test(stack)) {
				return i;
			}
		}
		return -1;
	}

	public static int countItem(Predicate<ItemStack> predicate) {
		int total = 0;
		for (int i = 5; i <= 45; i++) {
			ItemStack stack = menuStack(i);
			if (!stack.isEmpty() && predicate.test(stack)) {
				total += stack.getCount();
			}
		}
		return total;
	}

	/**
	 * Puts an item matching the predicate into the selected hotbar slot:
	 * selects it directly if it is already on the hotbar, otherwise swaps it
	 * with whatever is currently selected. Returns true when held afterwards.
	 */
	public static boolean ensureInMainHand(Predicate<ItemStack> predicate) {
		if (predicate.test(mainHand())) {
			return true;
		}
		int hotbar = findHotbarSlot(predicate);
		if (hotbar >= 0) {
			selectHotbar(hotbar - 36);
			return predicate.test(mainHand());
		}
		int found = findMenuSlot(predicate);
		if (found < 0) {
			return false;
		}
		swapMenuSlots(found, 36 + selectedHotbarIndex());
		return predicate.test(mainHand());
	}

	/** Moves an item matching the predicate into the offhand slot (menu 45). */
	public static boolean ensureInOffHand(Predicate<ItemStack> predicate) {
		if (predicate.test(offHand())) {
			return true;
		}
		int found = findMenuSlot(predicate);
		if (found < 0 || found == 45) {
			return predicate.test(offHand());
		}
		swapMenuSlots(found, 45);
		return predicate.test(offHand());
	}

	public static boolean isFood(ItemStack stack) {
		if (stack == null || stack.isEmpty()) {
			return false;
		}
		String path = itemPath(stack);
		return FOOD_IDS.contains(path);
	}

	private static final java.util.Set<String> FOOD_IDS = java.util.Set.of(
			"bread", "cooked_beef", "cooked_porkchop", "cooked_chicken", "cooked_mutton",
			"cooked_rabbit", "cooked_cod", "cooked_salmon", "baked_potato", "carrot",
			"golden_carrot", "apple", "golden_apple", "enchanted_golden_apple", "melon_slice",
			"sweet_berries", "glow_berries", "pumpkin_pie", "cookie", "mushroom_stew",
			"rabbit_stew", "beetroot_soup", "suspicious_stew", "chorus_fruit", "dried_kelp",
			"honey_bottle", "beef", "porkchop", "chicken", "mutton", "rabbit", "cod", "salmon",
			"potato", "beetroot", "rotten_flesh", "spider_eye", "pufferfish", "tropical_fish",
			"nether_wart", "poisonous_potato", "sweet_berry", "kelp");

	/** Rough food value (hunger restored) used to pick the best available food. */
	public static int foodValue(ItemStack stack) {
		String path = itemPath(stack);
		return switch (path) {
			case "enchanted_golden_apple" -> 4;
			case "golden_apple" -> 4;
			case "golden_carrot" -> 6;
			case "cooked_beef", "cooked_porkchop" -> 8;
			case "cooked_mutton", "cooked_rabbit", "cooked_chicken" -> 6;
			case "cooked_cod" -> 5;
			case "cooked_salmon" -> 6;
			case "bread", "baked_potato" -> 5;
			case "pumpkin_pie", "mushroom_stew", "rabbit_stew", "beetroot_soup" -> 8;
			case "apple", "carrot", "potato", "beetroot" -> 4;
			case "melon_slice", "sweet_berries" -> 2;
			default -> 0;
		};
	}

	/** Material tier score from an item path prefix (netherite > diamond > iron > ...). */
	public static int tierScore(String path) {
		if (path == null) {
			return 0;
		}
		if (path.startsWith("netherite")) {
			return 60;
		}
		if (path.startsWith("diamond")) {
			return 50;
		}
		if (path.startsWith("iron")) {
			return 40;
		}
		if (path.startsWith("copper")) {
			return 35;
		}
		if (path.startsWith("stone")) {
			return 30;
		}
		if (path.startsWith("golden")) {
			return 20;
		}
		if (path.startsWith("wooden") || path.startsWith("oak") || path.startsWith("spruce")
				|| path.startsWith("birch") || path.startsWith("jungle") || path.startsWith("acacia")
				|| path.startsWith("dark_oak") || path.startsWith("mangrove") || path.startsWith("cherry")
				|| path.startsWith("bamboo") || path.startsWith("crimson") || path.startsWith("warped")) {
			return 10;
		}
		if (path.startsWith("chainmail")) {
			return 45;
		}
		if (path.startsWith("leather")) {
			return 15;
		}
		if (path.startsWith("turtle")) {
			return 42;
		}
		return 0;
	}

	public static int hunger() {
		LocalPlayer p = player();
		if (p == null) {
			return 20;
		}
		try {
			return p.getFoodData().getFoodLevel();
		} catch (Throwable t) {
			return 20;
		}
	}

	public static float saturation() {
		LocalPlayer p = player();
		if (p == null) {
			return 0.0f;
		}
		try {
			return p.getFoodData().getSaturationLevel();
		} catch (Throwable t) {
			return 0.0f;
		}
	}

	public static List<MobEffectInstance> activeEffects() {
		LocalPlayer p = player();
		List<MobEffectInstance> out = new ArrayList<>();
		if (p == null) {
			return out;
		}
		try {
			out.addAll(p.getActiveEffects());
		} catch (Throwable ignored) {
		}
		return out;
	}

	public static String effectName(MobEffectInstance instance) {
		try {
			var holder = instance.getEffect();
			String id = holder.unwrapKey().map(k -> k.identifier().getPath()).orElse("");
			if (id.startsWith("effect.")) {
				id = id.substring("effect.".length());
			}
			return id.isEmpty() ? "effect" : id;
		} catch (Throwable t) {
			return "effect";
		}
	}

	// --- Interaction ------------------------------------------------------------

	public static void attack(Entity target) {
		Minecraft mc = mc();
		LocalPlayer p = player();
		if (mc == null || mc.gameMode == null || p == null || target == null) {
			return;
		}
		if (com.prestige.gui.ClickGui.isOpen()) {
			return;
		}
		try {
			mc.gameMode.attack(p, target);
			p.swing(InteractionHand.MAIN_HAND);
			PlayerData.recordAttack();
		} catch (Throwable ignored) {
		}
	}

	public static void swingMainHand() {
		LocalPlayer p = player();
		if (p != null) {
			p.swing(InteractionHand.MAIN_HAND);
			PlayerData.recordAttack();
		}
	}

	public static boolean useMainHand() {
		Minecraft mc = mc();
		LocalPlayer p = player();
		if (mc == null || mc.gameMode == null || p == null) {
			return false;
		}
		try {
			mc.gameMode.useItem(p, InteractionHand.MAIN_HAND);
			PlayerData.recordUse();
			return true;
		} catch (Throwable t) {
			return false;
		}
	}

	public static boolean useOffHand() {
		Minecraft mc = mc();
		LocalPlayer p = player();
		if (mc == null || mc.gameMode == null || p == null) {
			return false;
		}
		try {
			mc.gameMode.useItem(p, InteractionHand.OFF_HAND);
			PlayerData.recordUse();
			return true;
		} catch (Throwable t) {
			return false;
		}
	}

	/** Clicks a block face as vanilla would on right-click. Returns true on a consumed result. */
	public static boolean useOnBlock(BlockPos clickedPos, Direction face) {
		Minecraft mc = mc();
		LocalPlayer p = player();
		if (mc == null || mc.gameMode == null || p == null || clickedPos == null || face == null) {
			return false;
		}
		try {
			Vec3 hitPoint = Vec3.atCenterOf(clickedPos);
			BlockHitResult hit = new BlockHitResult(hitPoint, face, clickedPos, false);
			var result = mc.gameMode.useItemOn(p, InteractionHand.MAIN_HAND, hit);
			boolean consumed = result != null && result.consumesAction();
			if (consumed) {
				PlayerData.recordUse();
			}
			return consumed;
		} catch (Throwable t) {
			return false;
		}
	}

	/** Hold-simulation: drives a vanilla key mapping down/up. */
	public static void setKeyDown(net.minecraft.client.KeyMapping mapping, boolean down) {
		if (mapping == null) {
			return;
		}
		try {
			mapping.setDown(down);
		} catch (Throwable ignored) {
		}
	}

	public static boolean isKeyDown(net.minecraft.client.KeyMapping mapping) {
		if (mapping == null) {
			return false;
		}
		try {
			return mapping.isDown();
		} catch (Throwable t) {
			return false;
		}
	}

	// --- Blocks -----------------------------------------------------------------

	public static boolean isSolidBlock(BlockPos pos) {
		ClientLevel level = level();
		if (level == null || pos == null) {
			return false;
		}
		try {
			var state = level.getBlockState(pos);
			return !state.isAir() && !state.getCollisionShape(level, pos).isEmpty();
		} catch (Throwable t) {
			return false;
		}
	}

	public static boolean isAir(BlockPos pos) {
		ClientLevel level = level();
		if (level == null || pos == null) {
			return true;
		}
		try {
			return level.getBlockState(pos).isAir();
		} catch (Throwable t) {
			return true;
		}
	}

	/**
	 * Scans a cube around a centre for blocks whose registry path matches.
	 * Budgeted so a single tick never scans unbounded volumes.
	 */
	public static List<BlockPos> scanBlocks(BlockPos centre, int radius, Predicate<String> pathMatches, int maxResults, int budget) {
		List<BlockPos> out = new ArrayList<>();
		ClientLevel level = level();
		if (level == null || centre == null) {
			return out;
		}
		int checked = 0;
		for (int y = -radius; y <= radius && checked < budget; y++) {
			for (int z = -radius; z <= radius && checked < budget; z++) {
				for (int x = -radius; x <= radius && checked < budget; x++) {
					checked++;
					BlockPos pos = new BlockPos(centre.getX() + x, centre.getY() + y, centre.getZ() + z);
					try {
						var state = level.getBlockState(pos);
						if (state.isAir()) {
							continue;
						}
						String path = "";
						try {
							path = blockPathAt(pos);
						} catch (Throwable ignored) {
						}
						if (pathMatches.test(path)) {
							out.add(new BlockPos(pos.getX(), pos.getY(), pos.getZ()));
							if (out.size() >= maxResults) {
								return out;
							}
						}
					} catch (Throwable ignored) {
					}
				}
			}
		}
		out.sort((a, b) -> Double.compare(
				centre.getX() * 0.0 + distSq(centre, a), distSq(centre, b)));
		return out;
	}

	private static double distSq(BlockPos a, BlockPos b) {
		double dx = a.getX() - b.getX();
		double dy = a.getY() - b.getY();
		double dz = a.getZ() - b.getZ();
		return dx * dx + dy * dy + dz * dz;
	}

	public static boolean isBlastResistant(BlockPos pos) {
		String path = blockPathAt(pos);
		return path.contains("bedrock") || path.contains("obsidian") || path.contains("crying_obsidian")
				|| path.contains("netherite_block") || path.contains("reinforced_deepslate")
				|| path.contains("respawn_anchor") || path.contains("ancient_debris");
	}

	/** Places a block from the main hand against the given face, rotating to look at it first. */
	public static boolean placeAgainst(BlockPos clickedPos, Direction face, boolean lookFirst) {
		LocalPlayer p = player();
		if (p == null || clickedPos == null) {
			return false;
		}
		if (lookFirst) {
			rotateToward(Vec3.atCenterOf(clickedPos), 1.0, true);
		}
		return useOnBlock(clickedPos, face);
	}

	/** Finds a solid neighbour of {@code target} (preferring a face pointing at the player) to place against. */
	public static BlockHitResult findPlacementFace(BlockPos target) {
		LocalPlayer p = player();
		if (p == null || target == null) {
			return null;
		}
		Direction[] dirs = Direction.values();
		BlockHitResult best = null;
		double bestDist = Double.MAX_VALUE;
		for (Direction dir : dirs) {
			BlockPos neighbour = target.relative(dir.getOpposite());
			if (!isSolidBlock(neighbour)) {
				continue;
			}
			double d = Vec3.atCenterOf(neighbour).distanceTo(p.getEyePosition());
			if (d < bestDist) {
				bestDist = d;
				best = new BlockHitResult(Vec3.atCenterOf(neighbour), dir, neighbour, false);
			}
		}
		return best;
	}

	// --- Movement state ------------------------------------------------------------

	/** Tracked fall distance for the local player (updated by the core tick). */
	public static volatile double trackedFallDistance;

	public static void updateFallTracker() {
		LocalPlayer p = player();
		if (p == null) {
			return;
		}
		if (onGroundField(p)) {
			trackedFallDistance = 0.0;
			return;
		}
		double vy = p.getDeltaMovement().y;
		if (vy < 0) {
			trackedFallDistance -= vy;
		}
	}

	public static boolean onGroundField(Entity entity) {
		if (entity == null) {
			return false;
		}
		try {
			Field f = findField(entity.getClass(), "onGround");
			if (f != null) {
				f.setAccessible(true);
				return f.getBoolean(entity);
			}
		} catch (Throwable ignored) {
		}
		try {
			return entity.onGround();
		} catch (Throwable t) {
			return false;
		}
	}

	public static void setOnGroundField(Entity entity, boolean value) {
		if (entity == null) {
			return;
		}
		try {
			Field f = findField(entity.getClass(), "onGround");
			if (f != null) {
				f.setAccessible(true);
				f.setBoolean(entity, value);
			}
		} catch (Throwable ignored) {
		}
	}

	public static Field findField(Class<?> cls, String name) {
		for (Class<?> c = cls; c != null; c = c.getSuperclass()) {
			try {
				return c.getDeclaredField(name);
			} catch (NoSuchFieldException ignored) {
			}
		}
		return null;
	}

	public static void setIntField(Object target, String name, int value) {
		try {
			Field f = findField(target.getClass(), name);
			if (f != null) {
				f.setAccessible(true);
				f.setInt(target, value);
			}
		} catch (Throwable ignored) {
		}
	}

	public static void jump() {
		LocalPlayer p = player();
		if (p == null) {
			return;
		}
		Vec3 v = p.getDeltaMovement();
		p.setDeltaMovement(v.x, 0.42, v.z);
		PlayerData.jumps++;
	}

	/** Is there a solid block anywhere within {@code depth} below the entity's feet? */
	public static double groundDistanceBelow(Entity entity, double maxDepth) {
		ClientLevel level = level();
		if (entity == null || level == null) {
			return maxDepth;
		}
		BlockPos below = BlockPos.containing(entity.getX(), entity.getY() - 0.5, entity.getZ());
		for (int i = 0; i < Math.ceil(maxDepth); i++) {
			BlockPos pos = below.below(i);
			if (isSolidBlock(pos)) {
				return (entity.getY() - 0.5) - pos.getY();
			}
		}
		return maxDepth;
	}

	/** Horizontal wall probe: is the block in front of the entity at feet/head height solid? */
	public static boolean wallInFront(Entity entity, double probeDistance) {
		ClientLevel level = level();
		if (entity == null || level == null) {
			return false;
		}
		Vec3 look = lookVector(entity);
		double x = entity.getX() + look.x * probeDistance;
		double z = entity.getZ() + look.z * probeDistance;
		BlockPos feet = BlockPos.containing(x, entity.getY() + 0.6, z);
		BlockPos head = feet.above();
		return isSolidBlock(feet) || isSolidBlock(head);
	}

	// --- Screen projection (through-wall markers) ----------------------------------

	public record Proj(double x, double y, boolean visible, double depth) {
	}

	public static int fovDegrees(Minecraft mc) {
		try {
			return mc.options.fov().get();
		} catch (Throwable t) {
			return 70;
		}
	}

	public static Proj project(Minecraft mc, GuiGraphicsExtractor graphics, Vec3 world) {
		LocalPlayer p = player(mc);
		if (p == null || world == null) {
			return new Proj(0, 0, false, 0);
		}
		int w = graphics.guiWidth();
		int h = graphics.guiHeight();
		Vec3 eye = p.getEyePosition();
		Vec3 forward = lookVector(p);
		Vec3 up = new Vec3(0, 1, 0);
		Vec3 right = forward.cross(up);
		if (right.lengthSqr() < 1.0E-8) {
			right = new Vec3(1, 0, 0);
		} else {
			right = right.normalize();
		}
		Vec3 up2 = right.cross(forward).normalize();
		Vec3 rel = world.subtract(eye);
		double z = rel.dot(forward);
		double focal = (h / 2.0) / Math.tan(Math.toRadians(fovDegrees(mc) / 2.0));
		double sx = (w / 2.0) + (rel.dot(right) / Math.max(z, 0.001)) * focal;
		double sy = (h / 2.0) - (rel.dot(up2) / Math.max(z, 0.001)) * focal;
		boolean visible = z > 0.1 && sx >= -200 && sx <= w + 200 && sy >= -200 && sy <= h + 200;
		return new Proj(sx, sy, visible, z);
	}

	public static Proj project(Minecraft mc, GuiGraphicsExtractor graphics, Entity entity) {
		if (entity == null) {
			return new Proj(0, 0, false, 0);
		}
		return project(mc, graphics, entity.getEyePosition());
	}

	public static void drawText(GuiGraphicsExtractor graphics, String text, int x, int y, int color) {
		Minecraft mc = mc();
		if (mc == null || graphics == null || text == null) {
			return;
		}
		try {
			graphics.text(mc.font, text, x, y, color);
		} catch (Throwable ignored) {

		}
	}

	public static void drawCenteredText(GuiGraphicsExtractor graphics, String text, int x, int y, int color) {
		Minecraft mc = mc();
		if (mc == null || graphics == null || text == null) {
			return;
		}
		try {
			graphics.centeredText(mc.font, text, x, y, color);
		} catch (Throwable ignored) {
		}
	}

	public static int textWidth(String text) {
		Minecraft mc = mc();
		if (mc == null || text == null) {
			return text == null ? 0 : text.length() * 6;
		}
		try {
			return mc.font.width(text);
		} catch (Throwable t) {
			return text.length() * 6;
		}
	}

	public static void fill(GuiGraphicsExtractor graphics, int x1, int y1, int x2, int y2, int color) {
		if (graphics == null) {
			return;
		}
		try {
			graphics.fill(x1, y1, x2, y2, color);
		} catch (Throwable ignored) {
		}
	}

	public static void outline(GuiGraphicsExtractor graphics, int x, int y, int w, int h, int color) {
		if (graphics == null) {
			return;
		}
		try {
			graphics.outline(x, y, w, h, color);
		} catch (Throwable ignored) {
		}
	}

	/** Draws a 1px dotted line between two screen points. */
	public static void drawScreenLine(GuiGraphicsExtractor graphics, double x1, double y1, double x2, double y2, int color) {
		double dist = Math.hypot(x2 - x1, y2 - y1);
		int steps = (int) Math.max(1, dist);
		for (int i = 0; i <= steps; i++) {
			double t = steps == 0 ? 0 : (double) i / steps;
			int x = (int) (x1 + (x2 - x1) * t);
			int y = (int) (y1 + (y2 - y1) * t);
			fill(graphics, x, y, x + 1, y + 1, color);
		}
	}

	/** Projected wireframe box for a world AABB (through-wall markers). */
	public static void drawProjectedBox(Minecraft mc, GuiGraphicsExtractor graphics, AABB box, int color) {
		double[][] corners = {
				{box.minX, box.minY, box.minZ}, {box.maxX, box.minY, box.minZ},
				{box.maxX, box.minY, box.maxZ}, {box.minX, box.minY, box.maxZ},
				{box.minX, box.maxY, box.minZ}, {box.maxX, box.maxY, box.minZ},
				{box.maxX, box.maxY, box.maxZ}, {box.minX, box.maxY, box.maxZ}
		};
		Proj[] pts = new Proj[8];
		for (int i = 0; i < 8; i++) {
			pts[i] = project(mc, graphics, new Vec3(corners[i][0], corners[i][1], corners[i][2]));
			if (!pts[i].visible()) {
				return;
			}
		}
		int[][] edges = {{0, 1}, {1, 2}, {2, 3}, {3, 0}, {4, 5}, {5, 6}, {6, 7}, {7, 4}, {0, 4}, {1, 5}, {2, 6}, {3, 7}};
		for (int[] edge : edges) {
			drawScreenLine(graphics, pts[edge[0]].x(), pts[edge[0]].y(), pts[edge[1]].x(), pts[edge[1]].y(), color);
		}
	}

	public static void drawProjectedBlock(Minecraft mc, GuiGraphicsExtractor graphics, BlockPos pos, int color) {
		if (pos == null) {
			return;
		}
		AABB box = new AABB(pos.getX(), pos.getY(), pos.getZ(), pos.getX() + 1, pos.getY() + 1, pos.getZ() + 1);
		drawProjectedBox(mc, graphics, box, color);
	}

	/** A small filled marker (diamond-ish square) at a projected point. */
	public static void drawMarker(GuiGraphicsExtractor graphics, double x, double y, int size, int color) {
		int ix = (int) x;
		int iy = (int) y;
		fill(graphics, ix - size, iy, ix + size, iy + 1, color);
		fill(graphics, ix, iy - size, ix, iy + size, color);
		fill(graphics, ix - 1, iy - 1, ix + 1, iy + 1, color);
	}

	public static int withAlpha(int argb, int alpha) {
		return (argb & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
	}

	public static String formatDistance(double d) {
		if (d < 10) {
			return String.format("%.1f", d);
		}
		return String.valueOf(Math.round(d));
	}

	/** Sends a packet through the client connection if present. */
	public static void sendPacket(Packet<?> packet) {
		Minecraft mc = mc();
		LocalPlayer p = player();
		if (mc == null || p == null || packet == null) {
			return;
		}
		try {
			if (mc.getConnection() != null) {
				mc.getConnection().send(packet);
			}
		} catch (Throwable ignored) {
		}
	}

	public static int pingOfSelf() {
		Minecraft mc = mc();
		LocalPlayer p = player();
		if (mc == null || p == null) {
			return -1;
		}
		try {
			var conn = mc.getConnection();
			if (conn == null) {
				return -1;
			}
			var info = conn.getPlayerInfo(p.getUUID());
			return info == null ? -1 : info.getLatency();
		} catch (Throwable t) {
			return -1;
		}
	}


	/** Day-time ticks via reflection (the accessor was renamed across versions). */
	public static long dayTimeTicks(net.minecraft.world.level.Level level) {
		if (level == null) {
			return 0L;
		}
		for (String name : new String[]{"getDayTime", "dayTime", "getDaytime"}) {
			try {
				var m = level.getClass().getMethod(name);
				Object v = m.invoke(level);
				if (v instanceof Number n) {
					return n.longValue();
				}
			} catch (Throwable ignored) {
			}
		}
		for (String name : new String[]{"dayTime"}) {
			try {
				Field f = findField(level.getClass(), name);
				if (f != null) {
					f.setAccessible(true);
					Object v = f.get(level);
					if (v instanceof Number n) {
						return n.longValue();
					}
				}
			} catch (Throwable ignored) {
			}
		}
		return 0L;
	}

	public static boolean isCrystal(Entity e) {
		return e instanceof EndCrystal;
	}
}
