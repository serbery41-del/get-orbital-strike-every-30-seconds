package com.prestige.modules;

import static com.prestige.core.Ctx.*;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.phys.Vec3;

import com.prestige.core.Category;
import com.prestige.core.Ctx;
import com.prestige.core.Module;
import com.prestige.core.PlayerData;
import com.prestige.core.Setting;
import com.prestige.core.Theme;

/**
 * Visual modules 41–50. ESP-style rendering is done with true world-to-screen
 * projection through the HUD layer, so markers correctly track 3D positions
 * (including through walls where the module is designed that way).
 */
public final class VisualModules {
	private VisualModules() {
	}

	private static final int COL_RED = 0xFFFF3344;
	private static final int COL_GREEN = 0xFF44DD66;
	private static final int COL_CYAN = 0xFF33DDFF;
	private static final int COL_YELLOW = 0xFFFFDD44;
	private static final int COL_ORANGE = 0xFFFF8833;
	private static final int COL_WHITE = 0xFFFFFFFF;

	static int byHealthColor(Entity e) {
		if (e instanceof LivingEntity living) {
			float frac = living.getHealth() / Math.max(1.0f, living.getMaxHealth());
			if (frac > 0.6f) {
				return COL_GREEN;
			}
			if (frac > 0.3f) {
				return COL_YELLOW;
			}
			return COL_RED;
		}
		return COL_WHITE;
	}

	// =============================================================================
	// 41. ESP
	// =============================================================================
	public static final class ESP extends Module {
		private final Setting.BoolSetting players = bool("Players", true);
		private final Setting.BoolSetting mobs = bool("Mobs", true);
		private final Setting.BoolSetting hostilesOnly = bool("Hostiles Only", false);
		private final Setting.DoubleSetting range = dbl("Range", 64.0, 8.0, 256.0, 4.0);
		private final Setting.BoolSetting showHealth = bool("Show Health", true);
		private final Setting.ChoiceSetting colorMode = choice("Color", "By Health", "By Health", "Theme", "Players Red", "White");
		private final Setting.IntSetting maxEntities = int_("Max Entities", 64, 4, 512, 4);

		private final List<Entity> snapshot = new ArrayList<>();

		public ESP() {
			super("ESP", "Projected bounding-box ESP for players and mobs with health colouring.", Category.VISUALS);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			if (!every(5, 0)) {
				return;
			}
			snapshot.clear();
			for (Entity e : entitiesInRange(range.get())) {
				if (!(e instanceof LivingEntity)) {
					continue;
				}
				boolean player = e instanceof Player;
				if (player && !players.get()) {
					continue;
				}
				if (!player && !mobs.get()) {
					continue;
				}
				if (hostilesOnly.get() && !player && !isHostile(e)) {
					continue;
				}
				snapshot.add(e);
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null) {
				return;
			}
			int drawn = 0;
			for (Entity e : snapshot) {
				if (!e.isAlive() || ++drawn > maxEntities.get()) {
					continue;
				}
				int color = switch (colorMode.get()) {
					case "Theme" -> Theme.accent();
					case "Players Red" -> e instanceof Player ? COL_RED : COL_WHITE;
					case "White" -> COL_WHITE;
					default -> byHealthColor(e);
				};
				Ctx.drawProjectedBox(mc, graphics, e.getBoundingBox().inflate(0.05), color);
				if (showHealth.get() && e instanceof LivingEntity living) {
					Vec3 top = e.getBoundingBox().getCenter().add(0, e.getBoundingBox().getYsize() / 2.0 + 0.3, 0);
					var proj = project(mc, graphics, top);
					if (proj.visible()) {
						String hp = Math.round(living.getHealth()) + "";
						drawText(graphics, hp, (int) proj.x() - textWidth(hp) / 2, (int) proj.y(), 0xFFFFFFFF);
					}
				}
			}
		}
	}

	// =============================================================================
	// 42. Tracers
	// =============================================================================
	public static final class Tracers extends Module {
		private final Setting.BoolSetting players = bool("Players", true);
		private final Setting.BoolSetting mobs = bool("Mobs", true);
		private final Setting.DoubleSetting range = dbl("Range", 64.0, 8.0, 256.0, 4.0);
		private final Setting.ChoiceSetting origin = choice("Origin", "Bottom Center", "Bottom Center", "Center", "Top Center");
		private final Setting.BoolSetting throughWalls = bool("Through Walls", true);

		private final List<Entity> snapshot = new ArrayList<>();

		public Tracers() {
			super("Tracers", "Lines from the screen edge point to every tracked entity (true 3D projection).", Category.VISUALS);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc) || !every(4, 0)) {
				return;
			}
			snapshot.clear();
			for (Entity e : entitiesInRange(range.get())) {
				boolean player = e instanceof Player;
				if (player && !players.get()) {
					continue;
				}
				if (!player && !mobs.get()) {
					continue;
				}
				if (snapshot.size() < 128) {
					snapshot.add(e);
				}
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null) {
				return;
			}
			int ox = graphics.guiWidth() / 2;
			int oy = switch (origin.get()) {
				case "Center" -> graphics.guiHeight() / 2;
				case "Top Center" -> 0;
				default -> graphics.guiHeight();
			};
			for (Entity e : snapshot) {
				if (!e.isAlive()) {
					continue;
				}
				boolean player = e instanceof Player;
				if (!throughWalls.get() && !hasLineOfSight(e)) {
					continue;
				}
				var proj = project(mc, graphics, e.getEyePosition());
				if (!proj.visible()) {
					continue;
				}
				int color = player ? COL_RED : COL_ORANGE;
				drawScreenLine(graphics, ox, oy, proj.x(), proj.y(), color);
				drawMarker(graphics, proj.x(), proj.y(), 2, color);
			}
		}
	}

	// =============================================================================
	// 43. Nametags
	// =============================================================================
	public static final class Nametags extends Module {
		private final Setting.DoubleSetting range = dbl("Range", 48.0, 4.0, 128.0, 4.0);
		private final Setting.BoolSetting players = bool("Players", true);
		private final Setting.BoolSetting mobs = bool("Mobs", true);
		private final Setting.BoolSetting showHealth = bool("Show Health", true);
		private final Setting.BoolSetting showDistance = bool("Show Distance", true);
		private final Setting.BoolSetting shadow = bool("Text Shadow", true);

		private final List<Entity> snapshot = new ArrayList<>();

		public Nametags() {
			super("Nametags", "Floating name/health/distance tags above entities (custom styling, works at any distance).", Category.VISUALS);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc) || !every(4, 0)) {
				return;
			}
			snapshot.clear();
			for (Entity e : entitiesInRange(range.get())) {
				if (!(e instanceof LivingEntity)) {
					continue;
				}
				boolean player = e instanceof Player;
				if (player && !players.get()) {
					continue;
				}
				if (!player && !mobs.get()) {
					continue;
				}
				if (snapshot.size() < 128) {
					snapshot.add(e);
				}
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null) {
				return;
			}
			for (Entity e : snapshot) {
				if (!e.isAlive()) {
					continue;
				}
				boolean player = e instanceof Player;
				Vec3 head = e.getBoundingBox().getCenter().add(0, e.getBoundingBox().getYsize() / 2.0 + 0.35, 0);
				var proj = project(mc, graphics, head);
				if (!proj.visible()) {
					continue;
				}
				StringBuilder sb = new StringBuilder(displayName(e));
				if (showHealth.get()) {
					sb.append(" ").append(Math.round(((LivingEntity) e).getHealth()));
				}
				if (showDistance.get()) {
					sb.append(" ").append(formatDistance(distance(mc.player, e))).append("m");
				}
				String text = sb.toString();
				int x = (int) proj.x() - textWidth(text) / 2;
				int y = (int) proj.y();
				int color = player && PlayerData.isFriend(displayName(e)) ? COL_GREEN
						: player && PlayerData.isEnemy(displayName(e)) ? COL_RED : COL_WHITE;
				if (shadow.get()) {
					drawText(graphics, text, x + 1, y + 1, 0xAA000000);
				}
				drawText(graphics, text, x, y, withAlpha(color, 230));
			}
		}
	}

	// =============================================================================
	// 44. Storage ESP
	// =============================================================================
	public static final class StorageESP extends Module {
		private final Setting.DoubleSetting range = dbl("Range", 32.0, 4.0, 64.0, 4.0);
		private final Setting.IntSetting scanInterval = int_("Scan Interval Ticks", 40, 10, 200);
		private final Setting.ChoiceSetting storageType = choice("Storage Type", "All", "All", "Chests Only", "Shulkers Only", "Technical");

		private final List<BlockPos> found = new ArrayList<>();

		public StorageESP() {
			super("Storage ESP", "Outlines nearby storage blocks (chests, shulkers, barrels, droppers...) through walls.", Category.VISUALS);
		}

		static boolean isStorage(String path) {
			return path.contains("chest") || path.contains("shulker_box") || path.contains("barrel")
					|| path.contains("dropper") || path.contains("dispenser") || path.contains("hopper");
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			if (!every(Math.max(5, scanInterval.get()), 0)) {
				return;
			}
			BlockPos centre = mc.player.blockPosition();
			int r = range.get().intValue();
			found.clear();
			found.addAll(scanBlocks(centre, r, path -> {
				boolean chests = path.contains("chest");
				boolean shulker = path.contains("shulker_box");
				boolean technical = path.contains("barrel") || path.contains("dropper")
						|| path.contains("dispenser") || path.contains("hopper");
				return switch (storageType.get()) {
					case "Chests Only" -> chests;
					case "Shulkers Only" -> shulker;
					case "Technical" -> technical;
					default -> chests || shulker || technical;
				};
			}, 128, 80_000));
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null) {
				return;
			}
			for (BlockPos pos : found) {
				String path = blockPathAt(pos);
				int color = path.contains("shulker") ? 0xFFFF66BB
						: path.contains("ender") ? 0xFFAA55FF
						: path.contains("barrel") ? 0xFFCC9944 : COL_YELLOW;
				Ctx.drawProjectedBlock(mc, graphics, pos, color);
				var proj = project(mc, graphics, Vec3.atCenterOf(pos));
				if (proj.visible()) {
					drawMarker(graphics, proj.x(), proj.y(), 2, color);
				}
			}
		}
	}

	// =============================================================================
	// 45. Chest Finder
	// =============================================================================
	public static final class ChestFinder extends Module {
		private final Setting.DoubleSetting range = dbl("Range", 48.0, 8.0, 96.0, 4.0);
		private final Setting.IntSetting maxList = int_("Max Listed", 6, 1, 12);
		private final Setting.IntSetting scanInterval = int_("Scan Interval Ticks", 30, 10, 200);
		private final Setting.BoolSetting showMarkers = bool("Show Markers", true);

		private final List<BlockPos> found = new ArrayList<>();

		public ChestFinder() {
			super("Chest Finder", "Lists the nearest chests (incl. trapped/ender) by distance with directional markers.", Category.VISUALS);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			if (!every(Math.max(5, scanInterval.get()), 0)) {
				return;
			}
			found.clear();
			found.addAll(scanBlocks(mc.player.blockPosition(), range.get().intValue(),
					path -> path.equals("chest") || path.equals("trapped_chest") || path.equals("ender_chest"),
					256, 160_000));
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null) {
				return;
			}
			if (showMarkers.get()) {
				for (BlockPos pos : found) {
					Ctx.drawProjectedBlock(mc, graphics, pos, COL_CYAN);
				}
			}
			int x = 8;
			int y = graphics.guiHeight() - 90;
			Ctx.fill(graphics, x, y, x + 170, y + 14 + Math.min(maxList.get(), found.size()) * 10, 0xB0101016);
			Ctx.drawText(graphics, "Nearest chests (" + found.size() + ")", x + 4, y + 3, COL_CYAN);
			int line = y + 15;
			for (int i = 0; i < Math.min(maxList.get(), found.size()); i++) {
				BlockPos pos = found.get(i);
				double d = mc.player.position().distanceTo(Vec3.atCenterOf(pos));
				String arrow = directionArrow(mc, Vec3.atCenterOf(pos));
				Ctx.drawText(graphics, arrow + " " + blockPathAt(pos) + "  " + formatDistance(d) + "m", x + 4, line, 0xFFCCCCCC);
				line += 10;
			}
		}

		static String directionArrow(Minecraft mc, Vec3 to) {
			double yaw = Math.toDegrees(Math.atan2(-(to.x - mc.player.getX()), to.z - mc.player.getZ()));
			double rel = Ctx.wrapDegrees((float) (yaw - mc.player.getYRot()));
			if (Math.abs(rel) < 22.5) {
				return "^";
			}
			if (rel > 157.5 || rel < -157.5) {
				return "v";
			}
			return rel > 0 ? ">" : "<";
		}
	}

	// =============================================================================
	// 46. X-Ray
	// =============================================================================
	public static final class XRay extends Module {
		private final Setting.DoubleSetting scanRadius = dbl("Scan Radius", 24.0, 4.0, 48.0, 2.0);
		private final Setting.ChoiceSetting category = choice("Category", "Ores", "Ores", "Ores + Storage", "Valuable Blocks");
		private final Setting.IntSetting scanInterval = int_("Scan Interval Ticks", 60, 20, 400);

		private final List<BlockPos> found = new ArrayList<>();
		private final Map<String, Integer> counts = new LinkedHashMap<>();

		public XRay() {
			super("X-Ray", "Through-wall markers for ores and other valuable blocks in range (chunk scan).", Category.VISUALS);
		}

		static boolean isOre(String path) {
			return path.contains("_ore") || path.equals("ancient_debris");
		}

		static boolean isValuable(String path) {
			return path.contains("diamond_block") || path.contains("emerald_block") || path.contains("netherite_block")
					|| path.contains("ancient_debris") || path.contains("spawner") || path.contains("enchanting_table")
					|| path.contains("dragon_egg") || path.contains("beacon");
		}

		static int colorFor(String path) {
			if (path.contains("debris")) {
				return COL_ORANGE;
			}
			if (path.contains("diamond")) {
				return COL_CYAN;
			}
			if (path.contains("emerald")) {
				return COL_GREEN;
			}
			if (path.contains("spawner")) {
				return COL_RED;
			}
			if (path.contains("chest") || path.contains("shulker")) {
				return COL_YELLOW;
			}
			return 0xFFAAAAFF;
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			if (!every(Math.max(10, scanInterval.get()), 0)) {
				return;
			}
			found.clear();
			found.addAll(scanBlocks(mc.player.blockPosition(), scanRadius.get().intValue(), path -> switch (category.get()) {
				case "Ores + Storage" -> isOre(path) || StorageESP.isStorage(path);
				case "Valuable Blocks" -> isOre(path) || isValuable(path);
				default -> isOre(path);
			}, 512, 200_000));
			counts.clear();
			for (BlockPos pos : found) {
				counts.merge(blockPathAt(pos), 1, Integer::sum);
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null) {
				return;
			}
			for (BlockPos pos : found) {
				String path = blockPathAt(pos);
				var proj = project(mc, graphics, Vec3.atCenterOf(pos));
				if (proj.visible()) {
					drawMarker(graphics, proj.x(), proj.y(), 3, colorFor(path));
				}
			}
			int x = graphics.guiWidth() - 150;
			int y = 70;
			int shown = Math.min(8, counts.size());
			Ctx.fill(graphics, x, y, x + 142, y + 14 + shown * 10, 0xB0101016);
			Ctx.drawText(graphics, "X-Ray (" + found.size() + ")", x + 4, y + 3, COL_CYAN);
			int line = y + 15;
			for (var e : counts.entrySet()) {
				if (line >= y + 14 + shown * 10) {
					break;
				}
				Ctx.fill(graphics, x + 4, line + 4, x + 9, line + 7, colorFor(e.getKey()));
				Ctx.drawText(graphics, e.getKey() + " x" + e.getValue(), x + 12, line, 0xFFCCCCCC);
				line += 10;
			}
		}
	}

	// =============================================================================
	// 47. Entity Indicators
	// =============================================================================
	public static final class EntityIndicators extends Module {
		private final Setting.DoubleSetting range = dbl("Range", 64.0, 8.0, 256.0, 4.0);
		private final Setting.BoolSetting players = bool("Players", true);
		private final Setting.BoolSetting mobs = bool("Mobs", true);
		private final Setting.IntSetting margin = int_("Edge Margin", 14, 4, 60);
		private final Setting.BoolSetting showDistance = bool("Show Distance", true);

		private final List<Entity> snapshot = new ArrayList<>();

		public EntityIndicators() {
			super("Entity Indicators", "Off-screen edge arrows point toward entities outside your view.", Category.VISUALS);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc) || !every(4, 0)) {
				return;
			}
			snapshot.clear();
			for (Entity e : entitiesInRange(range.get())) {
				boolean player = e instanceof Player;
				if (player && !players.get()) {
					continue;
				}
				if (!player && !mobs.get()) {
					continue;
				}
				if (snapshot.size() < 128) {
					snapshot.add(e);
				}
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null) {
				return;
			}
			int cx = graphics.guiWidth() / 2;
			int cy = graphics.guiHeight() / 2;
			int rx = cx - margin.get();
			int ry = cy - margin.get();
			for (Entity e : snapshot) {
				if (!e.isAlive()) {
					continue;
				}
				boolean player = e instanceof Player;
				var proj = project(mc, graphics, e.getEyePosition());
				if (proj.visible() && proj.depth() > 0) {
					continue;
				}
				double yawTo = Math.toDegrees(Math.atan2(-(e.getX() - mc.player.getX()), e.getZ() - mc.player.getZ()));
				double rel = Math.toRadians(Ctx.wrapDegrees((float) (yawTo - mc.player.getYRot())));
				int ix = cx + (int) (Math.sin(rel) * rx);
				int iy = cy + (int) (-Math.cos(rel) * ry);
				ix = Math.max(margin.get(), Math.min(graphics.guiWidth() - margin.get(), ix));
				iy = Math.max(margin.get(), Math.min(graphics.guiHeight() - margin.get(), iy));
				int color = player ? COL_RED : COL_ORANGE;
				drawMarker(graphics, ix, iy, 4, color);
				if (showDistance.get()) {
					String d = formatDistance(distance(mc.player, e));
					drawText(graphics, d, ix + 5, iy - 3, withAlpha(color, 220));
				}
			}
		}
	}

	// =============================================================================
	// 48. Player Highlights
	// =============================================================================
	public static final class PlayerHighlights extends Module {
		private final Setting.DoubleSetting range = dbl("Range", 64.0, 8.0, 256.0, 4.0);
		private final Setting.BoolSetting thick = bool("Thick Outline", true);
		private final Setting.BoolSetting showHeldItem = bool("Show Held Item", true);
		private final Setting.BoolSetting colorByRelation = bool("Color By Friend/Enemy", true);

		private final List<Player> snapshot = new ArrayList<>();

		public PlayerHighlights() {
			super("Player Highlights", "Highlighted player boxes coloured by relation (friend/enemy/stranger) with held-item labels.", Category.VISUALS);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc) || !every(4, 0)) {
				return;
			}
			snapshot.clear();
			snapshot.addAll(playersInRange(range.get()));
			if (snapshot.size() > 128) {
				snapshot.subList(128, snapshot.size()).clear();
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null) {
				return;
			}
			for (Player player : snapshot) {
				if (!player.isAlive()) {
					continue;
				}
				String name = displayName(player);
				int color = COL_WHITE;
				if (colorByRelation.get()) {
					if (PlayerData.isFriend(name)) {
						color = COL_GREEN;
					} else if (PlayerData.isEnemy(name)) {
						color = COL_RED;
					} else if (PlayerData.totemPops.getOrDefault(PlayerData.norm(name), 0) > 0) {
						color = COL_YELLOW;
					}
				}
				Ctx.drawProjectedBox(mc, graphics, player.getBoundingBox().inflate(0.04), color);
				if (thick.get()) {
					Ctx.drawProjectedBox(mc, graphics, player.getBoundingBox().inflate(0.12), withAlpha(color, 120));
				}
				if (showHeldItem.get()) {
					String held = itemPath(player.getMainHandItem());
					if (!held.isEmpty()) {
						var proj = project(mc, graphics, player.getBoundingBox().getCenter()
								.add(0, player.getBoundingBox().getYsize() / 2.0 + 0.25, 0));
						if (proj.visible()) {
							drawText(graphics, held, (int) proj.x() - textWidth(held) / 2, (int) proj.y() + 9, withAlpha(color, 230));
						}
					}
				}
			}
		}
	}

	// =============================================================================
	// 49. Trajectory Preview
	// =============================================================================
	public static final class TrajectoryPreview extends Module {
		private final Setting.ChoiceSetting projectile = choice("Projectile", "Ender Pearl", "Ender Pearl", "Arrow", "Snowball", "Fireball");
		private final Setting.IntSetting chargePercent = int_("Charge Percent", 100, 10, 100);
		private final Setting.BoolSetting showLanding = bool("Show Landing Point", true);
		private final Setting.IntSetting maxPoints = int_("Max Points", 60, 10, 200);
		private final Setting.BoolSetting requireHeld = bool("Only With Projectile Held", true);

		private final List<Vec3> points = new ArrayList<>();
		private Vec3 landing;

		public TrajectoryPreview() {
			super("Trajectory Preview", "Shows the full flight path and landing point of your next throw/shot from your current aim.", Category.VISUALS);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			points.clear();
			landing = null;
			if (requireHeld.get() && !holdsProjectile(mc)) {
				return;
			}
			double[] params = switch (projectile.get()) {
				case "Arrow" -> new double[]{3.0, 0.05, 0.99};
				case "Snowball" -> new double[]{1.5, 0.03, 0.99};
				case "Fireball" -> new double[]{1.0, 0.0, 1.0};
				default -> new double[]{1.5, 0.03, 0.99};
			};
			double speed = params[0] * (chargePercent.get() / 100.0);
			Vec3 pos = mc.player.getEyePosition();
			Vec3 vel = lookVector(mc.player).scale(speed);
			for (int t = 0; t < maxPoints.get() * 3; t++) {
				points.add(new Vec3(pos.x, pos.y, pos.z));
				Vec3 prev = pos;
				vel = new Vec3(vel.x * params[2], (vel.y - params[1]) * params[2], vel.z * params[2]);
				pos = pos.add(vel);
				BlockPos bp = BlockPos.containing(pos.x, pos.y, pos.z);
				if (isSolidBlock(bp)) {
					landing = prev;
					break;
				}
				if (t > maxPoints.get()) {
					break;
				}
			}
		}

		private boolean holdsProjectile(Minecraft mc) {
			String held = itemPath(mainHand());
			return switch (projectile.get()) {
				case "Ender Pearl" -> held.contains("ender_pearl");
				case "Arrow" -> held.contains("bow") || held.contains("crossbow");
				case "Snowball" -> held.contains("snowball");
				case "Fireball" -> held.contains("fire_charge");
				default -> true;
			};
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null) {
				return;
			}
			for (Vec3 point : points) {
				var proj = project(mc, graphics, point);
				if (proj.visible()) {
					drawMarker(graphics, proj.x(), proj.y(), 1, 0xFF55EEFF);
				}
			}
			if (showLanding.get() && landing != null) {
				var proj = project(mc, graphics, landing);
				if (proj.visible()) {
					drawMarker(graphics, proj.x(), proj.y(), 5, COL_RED);
					drawText(graphics, "landing", (int) proj.x() + 6, (int) proj.y() - 4, COL_RED);
				}
			}
		}
	}

	// =============================================================================
	// 50. World Information
	// =============================================================================
	public static final class WorldInformation extends Module {
		private final Setting.BoolSetting showBiome = bool("Show Biome", true);
		private final Setting.BoolSetting showTime = bool("Show Time", true);
		private final Setting.BoolSetting showWeather = bool("Show Weather", true);
		private final Setting.BoolSetting showDimension = bool("Show Dimension", true);
		private final Setting.BoolSetting showPosition = bool("Show Position", true);

		public WorldInformation() {
			super("World Information", "Ambient world readout: biome, day time, weather, dimension and position.", Category.VISUALS);
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null) {
				return;
			}
			List<String> lines = new ArrayList<>();
			if (showPosition.get()) {
				lines.add(String.format("%d, %d, %d", mc.player.getBlockX(), mc.player.getBlockY(), mc.player.getBlockZ()));
			}
			if (showBiome.get()) {
				try {
					Holder<Biome> biome = mc.level.getBiome(mc.player.blockPosition());
					String path = biome.unwrapKey().map(k -> k.identifier().getPath()).orElse("unknown");
					lines.add("Biome: " + path);
				} catch (Throwable ignored) {
				}
			}
			if (showDimension.get()) {
				try {
					lines.add("Dimension: " + mc.level.dimension().identifier().getPath());
				} catch (Throwable ignored) {
				}
			}
			if (showTime.get()) {
				long dayTime = Ctx.dayTimeTicks(mc.level);
				if (dayTime < 0) {
					lines.add("Time: --:--");
				} else {
					long hours = ((dayTime % 24000) + 6000) / 1000;
					long mins = ((dayTime % 1000) * 60) / 1000;
					lines.add(String.format("Time: %02d:%02d", hours % 24, mins));
				}
			}
			if (showWeather.get()) {
				try {
					String weather = mc.level.isThundering() ? "Thunderstorm" : mc.level.isRaining() ? "Rain" : "Clear";
					lines.add("Weather: " + weather);
				} catch (Throwable ignored) {
				}
			}
			if (lines.isEmpty()) {
				return;
			}
			int x = 8;
			int y = 44;
			int w = 150;
			int h = lines.size() * 10 + 6;
			Ctx.fill(graphics, x, y, x + w, y + h, 0xB0101016);
			int line = y + 3;
			for (String text : lines) {
				Ctx.drawText(graphics, text, x + 4, line, 0xFFCCCCCC);
				line += 10;
			}
		}
	}
}
