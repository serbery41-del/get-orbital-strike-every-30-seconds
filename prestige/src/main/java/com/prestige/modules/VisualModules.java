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
		private final Setting.ChoiceSetting colorMode = choice("Color", "By Health", "By Health", "Theme", "Players Red", "White", "By Relation");
		private final Setting.IntSetting maxEntities = int_("Max Entities", 64, 4, 512);
		private final Setting.BoolSetting skipInvisible = bool("Skip Invisible", false);
		private final Setting.BoolSetting skipFriends = bool("Skip Friends", false);
		private final Setting.BoolSetting hurtFlash = bool("Hurt Flash", true);
		private final Setting.DoubleSetting boxInflate = dbl("Box Inflate", 0.05, 0.0, 0.3, 0.01);
		private final Setting.BoolSetting showDistance = bool("Show Distance", false);
		private final Setting.BoolSetting fadeWithDistance = bool("Fade With Distance", false);
		private final Setting.BoolSetting healthBar = bool("Health Bar", true);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private final List<Entity> snapshot = new ArrayList<>();
		private int playersDrawn;
		private int mobsDrawn;
		private int skippedInvisible;
		private int skippedFriends;
		private double nearestDistance = -1;
		private String nearestName = "-";

		public ESP() {
			super("ESP", "Projected bounding-box ESP for players and mobs with health colouring.", Category.VISUALS);
		}

		@Override
		public void onDisable() {
			playersDrawn = 0;
			mobsDrawn = 0;
			skippedInvisible = 0;
			skippedFriends = 0;
			nearestDistance = -1;
			nearestName = "-";
		}

		private boolean isFriendOf(Entity e) {
			return e instanceof Player && PlayerData.isFriend(displayName(e));
		}

		private boolean isEnemyOf(Entity e) {
			return e instanceof Player && PlayerData.isEnemy(displayName(e));
		}

		private boolean shouldDraw(Entity e) {
			if (!(e instanceof LivingEntity)) {
				return false;
			}
			boolean player = e instanceof Player;
			if (player && !players.get()) {
				return false;
			}
			if (!player && !mobs.get()) {
				return false;
			}
			if (hostilesOnly.get() && !player && !isHostile(e)) {
				return false;
			}
			if (skipInvisible.get() && e.isInvisible()) {
				skippedInvisible++;
				return false;
			}
			if (skipFriends.get() && isFriendOf(e)) {
				skippedFriends++;
				return false;
			}
			return true;
		}

		private int baseColor(Entity e) {
			String mode = colorMode.get();
			if (mode.equals("Theme")) {
				return Theme.accent();
			}
			if (mode.equals("Players Red")) {
				return e instanceof Player ? COL_RED : COL_WHITE;
			}
			if (mode.equals("White")) {
				return COL_WHITE;
			}
			if (mode.equals("By Relation") && e instanceof Player) {
				if (isFriendOf(e)) {
					return COL_GREEN;
				}
				if (isEnemyOf(e)) {
					return COL_RED;
				}
				return COL_WHITE;
			}
			return byHealthColor(e);
		}

		private int colorFor(Entity e, double dist) {
			int color = baseColor(e);
			if (hurtFlash.get() && e instanceof LivingEntity living && living.hurtTime > 0) {
				color = COL_RED;
			}
			if (fadeWithDistance.get()) {
				double frac = 1.0 - Math.min(1.0, dist / Math.max(1.0, range.get()));
				int alpha = (int) Math.round(90 + 165 * frac);
				color = withAlpha(color, Math.max(40, Math.min(255, alpha)));
			}
			return color;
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
			skippedInvisible = 0;
			skippedFriends = 0;
			for (Entity e : entitiesInRange(range.get())) {
				if (shouldDraw(e)) {
					snapshot.add(e);
				}
			}
		}

		private void drawHealthBar(GuiGraphicsExtractor graphics, int x, int y, int w, float frac) {
			int filled = Math.round(Math.max(0.0f, Math.min(1.0f, frac)) * w);
			fill(graphics, x, y, x + w, y + 2, 0xAA000000);
			if (filled > 0) {
				int color = frac > 0.6f ? COL_GREEN : frac > 0.3f ? COL_YELLOW : COL_RED;
				fill(graphics, x, y, x + filled, y + 2, color);
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null) {
				return;
			}
			int drawn = 0;
			playersDrawn = 0;
			mobsDrawn = 0;
			nearestDistance = -1;
			nearestName = "-";
			for (Entity e : snapshot) {
				if (!e.isAlive() || ++drawn > maxEntities.get()) {
					continue;
				}
				double dist = distance(mc.player, e);
				if (nearestDistance < 0 || dist < nearestDistance) {
					nearestDistance = dist;
					nearestName = displayName(e);
				}
				if (e instanceof Player) {
					playersDrawn++;
				} else {
					mobsDrawn++;
				}
				int color = colorFor(e, dist);
				Ctx.drawProjectedBox(mc, graphics, e.getBoundingBox().inflate(boxInflate.get()), color);
				if ((showHealth.get() || healthBar.get() || showDistance.get()) && e instanceof LivingEntity living) {
					Vec3 top = e.getBoundingBox().getCenter().add(0, e.getBoundingBox().getYsize() / 2.0 + 0.3, 0);
					var proj = project(mc, graphics, top);
					if (proj.visible()) {
						int anchorX = (int) proj.x();
						int anchorY = (int) proj.y();
						StringBuilder sb = new StringBuilder();
						if (showHealth.get()) {
							sb.append(Math.round(living.getHealth()));
						}
						if (showDistance.get()) {
							if (sb.length() > 0) {
								sb.append(" ");
							}
							sb.append(formatDistance(dist)).append("m");
						}
						String text = sb.toString();
						if (!text.isEmpty()) {
							drawText(graphics, text, anchorX - textWidth(text) / 2, anchorY, 0xFFFFFFFF);
							anchorY += 9;
						}
						if (healthBar.get()) {
							float frac = living.getHealth() / Math.max(1.0f, living.getMaxHealth());
							drawHealthBar(graphics, anchorX - 12, anchorY, 24, frac);
						}
					}
				}
			}
			if (debugHud.get()) {
				int w = 200;
				int h = 89;
				fill(graphics, 4, 8, 4 + w, 8 + h, 0xB0081424);
				outline(graphics, 4, 8, w, h, Theme.accent());
				drawText(graphics, "ESP [debug]", 8, 11, Theme.accent());
				int line = 24;
				drawText(graphics, "Players: " + playersDrawn + "  Mobs: " + mobsDrawn, 8, line, 0xFFDDDDDD);
				line += 11;
				drawText(graphics, "Skipped inv/friend: " + skippedInvisible + "/" + skippedFriends, 8, line, 0xFFAAAAAA);
				line += 11;
				drawText(graphics, "Nearest: " + nearestName + " " + (nearestDistance < 0 ? "-" : formatDistance(nearestDistance) + "m"), 8, line, 0xFFAAAAAA);
				line += 11;
				drawText(graphics, "Color: " + colorMode.get() + "  Range: " + range.get(), 8, line, 0xFF888888);
				line += 11;
				drawText(graphics, "Cap: " + maxEntities.get() + "  Inflate: " + boxInflate.get(), 8, line, 0xFF666666);
			}
		}
	}

	// =============================================================================
	public static final class Tracers extends Module {
		private final Setting.BoolSetting players = bool("Players", true);
		private final Setting.BoolSetting mobs = bool("Mobs", true);
		private final Setting.DoubleSetting range = dbl("Range", 64.0, 8.0, 256.0, 4.0);
		private final Setting.ChoiceSetting origin = choice("Origin", "Bottom Center", "Bottom Center", "Center", "Top Center");
		private final Setting.BoolSetting throughWalls = bool("Through Walls", true);
		private final Setting.ChoiceSetting colorMode = choice("Color Mode", "By Type", "By Type", "By Health", "Theme");
		private final Setting.BoolSetting showDistance = bool("Show Distance", false);
		private final Setting.IntSetting markerSize = int_("Marker Size", 2, 1, 6);
		private final Setting.BoolSetting fadeWithDistance = bool("Fade With Distance", true);
		private final Setting.BoolSetting skipFriends = bool("Skip Friends", false);
		private final Setting.IntSetting maxTracers = int_("Max Tracers", 128, 8, 512);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private final List<Entity> snapshot = new ArrayList<>();
		private int drawnNow;
		private int blockedNow;
		private double nearestDistance = -1;
		private int drawnPlayers;
		private int drawnMobs;
		private String nearestPlayerLabel = "-";
		private String nearestMobLabel = "-";
		private double longestDrawn = -1;

		public Tracers() {
			super("Tracers", "Lines from the screen edge point to every tracked entity (true 3D projection).", Category.VISUALS);
		}

		@Override
		public void onDisable() {
			drawnNow = 0;
			blockedNow = 0;
			nearestDistance = -1;
		}

		private boolean shouldTrack(Entity e) {
			boolean player = e instanceof Player;
			if (player && !players.get()) {
				return false;
			}
			if (!player && !mobs.get()) {
				return false;
			}
			if (skipFriends.get() && player && PlayerData.isFriend(displayName(e))) {
				return false;
			}
			return true;
		}

		private int colorFor(Entity e, double dist) {
			int color = switch (colorMode.get()) {
				case "By Health" -> byHealthColor(e);
				case "Theme" -> Theme.accent();
				default -> e instanceof Player ? COL_RED : COL_ORANGE;
			};
			if (fadeWithDistance.get()) {
				double frac = 1.0 - Math.min(1.0, dist / Math.max(1.0, range.get()));
				int alpha = (int) Math.round(80 + 175 * frac);
				color = withAlpha(color, Math.max(40, Math.min(255, alpha)));
			}
			return color;
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc) || !every(4, 0)) {
				return;
			}
			snapshot.clear();
			for (Entity e : entitiesInRange(range.get())) {
				if (shouldTrack(e) && snapshot.size() < maxTracers.get()) {
					snapshot.add(e);
				}
			}
			updateNearest(mc);
		}

		private List<Entity> sortedByDistance(Minecraft mc) {
			List<Entity> copy = new ArrayList<>(snapshot);
			copy.sort((a, b) -> Double.compare(distance(mc.player, a), distance(mc.player, b)));
			return copy;
		}

		private void updateNearest(Minecraft mc) {
			double bestPlayer = -1;
			double bestMob = -1;
			nearestPlayerLabel = "-";
			nearestMobLabel = "-";
			for (Entity e : snapshot) {
				if (!e.isAlive()) {
					continue;
				}
				double d = distance(mc.player, e);
				if (e instanceof Player) {
					if (bestPlayer < 0 || d < bestPlayer) {
						bestPlayer = d;
						nearestPlayerLabel = displayName(e) + " " + formatDistance(d) + "m";
					}
				} else if (bestMob < 0 || d < bestMob) {
					bestMob = d;
					nearestMobLabel = displayName(e) + " " + formatDistance(d) + "m";
				}
			}
		}

		private double averageLength() {
			if (drawnNow <= 0 || longestDrawn < 0) {
				return -1;
			}
			return (nearestDistance + longestDrawn) / 2.0;
		}

		private String splitSummary() {
			return "P" + drawnPlayers + "/M" + drawnMobs + " of " + snapshot.size() + " tracked";
		}

		private String describeOrigin() {
			return switch (origin.get()) {
				case "Center" -> "screen center";
				case "Top Center" -> "top edge";
				default -> "bottom center (feet)";
			};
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
			drawnNow = 0;
			drawnPlayers = 0;
			drawnMobs = 0;
			blockedNow = 0;
			nearestDistance = -1;
			for (Entity e : sortedByDistance(mc)) {
				if (!e.isAlive()) {
					continue;
				}
				if (drawnNow >= maxTracers.get()) {
					break; // nearest-first: the cap now keeps the closest tracers
				}
				if (!throughWalls.get() && !hasLineOfSight(e)) {
					blockedNow++;
					continue;
				}
				var proj = project(mc, graphics, e.getEyePosition());
				if (!proj.visible()) {
					continue;
				}
				double dist = distance(mc.player, e);
				if (nearestDistance < 0 || dist < nearestDistance) {
					nearestDistance = dist;
				}
				if (dist > longestDrawn) {
					longestDrawn = dist;
				}
				int color = colorFor(e, dist);
				drawScreenLine(graphics, ox, oy, proj.x(), proj.y(), color);
				drawMarker(graphics, proj.x(), proj.y(), markerSize.get(), color);
				if (showDistance.get()) {
					String text = formatDistance(dist) + "m";
					drawText(graphics, text, (int) proj.x() + 5, (int) proj.y() - 3, withAlpha(color, 220));
				}
				drawnNow++;
				if (e instanceof Player) {
					drawnPlayers++;
				} else {
					drawnMobs++;
				}
			}
			if (debugHud.get()) {
				int w = 200;
				int h = 144;
				fill(graphics, 4, 8, 4 + w, 8 + h, 0xB0081424);
				outline(graphics, 4, 8, w, h, Theme.accent());
				drawText(graphics, "Tracers [debug]", 8, 11, Theme.accent());
				int line = 24;
				drawText(graphics, "Drawn: " + drawnNow + " (p" + drawnPlayers + " m" + drawnMobs + ")  Blocked: " + blockedNow, 8, line, 0xFFDDDDDD);
				line += 11;
				drawText(graphics, "Nearest: " + (nearestDistance < 0 ? "-" : formatDistance(nearestDistance) + "m"), 8, line, 0xFFAAAAAA);
				line += 11;
				drawText(graphics, "Origin: " + origin.get() + "  Walls: " + throughWalls.get(), 8, line, 0xFF888888);
				line += 11;
				drawText(graphics, "Color: " + colorMode.get() + "  Cap: " + maxTracers.get(), 8, line, 0xFF666666);
				line += 11;
				drawText(graphics, "Near P: " + nearestPlayerLabel, 8, line, 0xFF555555);
				line += 11;
				drawText(graphics, "Near M: " + nearestMobLabel + "  Origin: " + describeOrigin(), 8, line, 0xFF555555);
				line += 11;
				drawText(graphics, "Longest: " + (longestDrawn < 0 ? "-" : formatDistance(longestDrawn) + "m"), 8, line, 0xFF555555);
				line += 11;
				drawText(graphics, "AvgRange: " + (averageLength() < 0 ? "-" : formatDistance(averageLength()) + "m") + "  " + splitSummary(), 8, line, 0xFF555555);
				line += 11;
				drawText(graphics, "ThroughWalls: " + throughWalls.get() + "  Thickness: " + markerSize.get() + "  Labels: " + showDistance.get(), 8, line, 0xFF555555);
				line += 11;
				if (drawnNow > 0) {
					drawText(graphics, "OK", 8, line, 0xFF555555);
				}
			}
		}
	}

	// =============================================================================
	public static final class Nametags extends Module {
		private final Setting.DoubleSetting range = dbl("Range", 48.0, 4.0, 128.0, 4.0);
		private final Setting.BoolSetting players = bool("Players", true);
		private final Setting.BoolSetting mobs = bool("Mobs", true);
		private final Setting.BoolSetting showHealth = bool("Show Health", true);
		private final Setting.BoolSetting showDistance = bool("Show Distance", true);
		private final Setting.BoolSetting shadow = bool("Text Shadow", true);
		private final Setting.BoolSetting showHeldItem = bool("Show Held Item (Players)", false);
		private final Setting.BoolSetting healthBar = bool("Health Bar", false);
		private final Setting.BoolSetting background = bool("Background Panel", false);
		private final Setting.IntSetting maxTags = int_("Max Tags", 128, 4, 512);
		private final Setting.BoolSetting fadeWithDistance = bool("Fade With Distance", false);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private final List<Entity> snapshot = new ArrayList<>();
		private int drawnNow;
		private int playersNow;
		private int mobsNow;
		private int friendsNow;
		private int enemiesNow;
		private String nearestLabel = "-";
		private double nearestDist = -1;

		public Nametags() {
			super("Nametags", "Floating name/health/distance tags above entities (custom styling, works at any distance).", Category.VISUALS);
		}

		@Override
		public void onDisable() {
			drawnNow = 0;
			playersNow = 0;
			mobsNow = 0;
		}

		private boolean shouldTag(Entity e, Minecraft mc) {
			if (!(e instanceof LivingEntity)) {
				return false;
			}
			if (e == mc.player) {
				return false; // never tag yourself
			}
			boolean player = e instanceof Player;
			if (player && !players.get()) {
				return false;
			}
			if (!player && !mobs.get()) {
				return false;
			}
			return true;
		}

		private double averageTagDistance(Minecraft mc) {
			if (snapshot.isEmpty()) {
				return -1;
			}
			double sum = 0;
			for (Entity e : snapshot) {
				if (e.isAlive()) {
					sum += distance(mc.player, e);
				}
			}
			return sum / snapshot.size();
		}

		private String relationSummary() {
			return "F" + friendsNow + " E" + enemiesNow + " S" + Math.max(0, playersNow - friendsNow - enemiesNow);
		}

		private int alphaFor(double dist) {
			if (!fadeWithDistance.get()) {
				return 230;
			}
			double frac = 1.0 - Math.min(1.0, dist / Math.max(1.0, range.get()));
			return (int) Math.round(90 + 140 * frac);
		}

		private int colorFor(Entity e, boolean player) {
			if (player && PlayerData.isFriend(displayName(e))) {
				return COL_GREEN;
			}
			if (player && PlayerData.isEnemy(displayName(e))) {
				return COL_RED;
			}
			return COL_WHITE;
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc) || !every(4, 0)) {
				return;
			}
			snapshot.clear();
			for (Entity e : entitiesInRange(range.get())) {
				if (shouldTag(e, mc) && snapshot.size() < maxTags.get()) {
					snapshot.add(e);
				}
			}
		}

		private void drawHealthBar(GuiGraphicsExtractor graphics, int x, int y, int w, float frac) {
			int filled = Math.round(Math.max(0.0f, Math.min(1.0f, frac)) * w);
			fill(graphics, x, y, x + w, y + 2, 0xAA000000);
			if (filled > 0) {
				int color = frac > 0.6f ? COL_GREEN : frac > 0.3f ? COL_YELLOW : COL_RED;
				fill(graphics, x, y, x + filled, y + 2, color);
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null) {
				return;
			}
			drawnNow = 0;
			playersNow = 0;
			mobsNow = 0;
			friendsNow = 0;
			enemiesNow = 0;
			nearestDist = -1;
			nearestLabel = "-";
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
				LivingEntity living = (LivingEntity) e;
				StringBuilder sb = new StringBuilder(displayName(e));
				if (showHealth.get()) {
					sb.append(" ").append(Math.round(living.getHealth()));
				}
				if (showDistance.get()) {
					sb.append(" ").append(formatDistance(distance(mc.player, e))).append("m");
				}
				if (player && showHeldItem.get()) {
					String held = itemPath(((Player) e).getMainHandItem());
					if (!held.isEmpty()) {
						sb.append(" [").append(held).append("]");
					}
				}
				String text = sb.toString();
				int tw = textWidth(text);
				int x = (int) proj.x() - tw / 2;
				int y = (int) proj.y();
				int color = colorFor(e, player);
				if (background.get()) {
					fill(graphics, x - 2, y - 1, x + tw + 2, y + 9, 0x88000000);
				}
				if (shadow.get()) {
					drawText(graphics, text, x + 1, y + 1, 0xAA000000);
				}
				drawText(graphics, text, x, y, withAlpha(color, alphaFor(distance(mc.player, e))));
				if (healthBar.get()) {
					float frac = living.getHealth() / Math.max(1.0f, living.getMaxHealth());
					int barW = Math.min(40, Math.max(16, tw));
					drawHealthBar(graphics, (int) proj.x() - barW / 2, y + 10, barW, frac);
				}
				drawnNow++;
				if (player) {
					playersNow++;
					String nm = displayName(e);
					if (PlayerData.isFriend(nm)) {
						friendsNow++;
					} else if (PlayerData.isEnemy(nm)) {
						enemiesNow++;
					}
					double dd = distance(mc.player, e);
					if (nearestDist < 0 || dd < nearestDist) {
						nearestDist = dd;
						nearestLabel = nm;
					}
				} else {
					mobsNow++;
				}
			}
			if (debugHud.get()) {
				int w = 200;
				int h = 133;
				fill(graphics, 4, 8, 4 + w, 8 + h, 0xB0081424);
				outline(graphics, 4, 8, w, h, Theme.accent());
				drawText(graphics, "Nametags [debug]", 8, 11, Theme.accent());
				int line = 24;
				drawText(graphics, "Drawn: " + drawnNow + " (p " + playersNow + " m " + mobsNow + ")", 8, line, 0xFFDDDDDD);
				line += 11;
				drawText(graphics, "Range: " + range.get() + "  Cap: " + maxTags.get(), 8, line, 0xFFAAAAAA);
				line += 11;
				drawText(graphics, "Extras: held " + showHeldItem.get() + " bar " + healthBar.get() + " bg " + background.get(), 8, line, 0xFF888888);
				line += 11;
				drawText(graphics, "Shadow: " + shadow.get() + "  HP: " + showHealth.get() + "  Dist: " + showDistance.get(), 8, line, 0xFF666666);
				line += 11;
				drawText(graphics, "Friends/Enemies: " + friendsNow + "/" + enemiesNow + "  Nearest: " + nearestLabel + " " + (nearestDist < 0 ? "-" : formatDistance(nearestDist) + "m"), 8, line, 0xFF555555);
				line += 11;
				drawText(graphics, "AvgDist: " + String.format("%.1f", averageTagDistance(mc())) + "m  " + relationSummary() + "  Fade: " + fadeWithDistance.get(), 8, line, 0xFF555555);
				line += 11;
				drawText(graphics, "Cap: " + maxTags.get() + "  Panel: " + background.get() + "  Bar: " + healthBar.get(), 8, line, 0xFF555555);
				line += 11;
				drawText(graphics, "Shown: " + drawnNow + "  Players: " + playersNow + "  Mobs: " + mobsNow, 8, line, 0xFF555555);
				line += 11;
				if (drawnNow > 0) {
					drawText(graphics, "OK", 8, line, 0xFF555555);
				}
			}
		}
	}

	// =============================================================================
	public static final class StorageESP extends Module {
		private final Setting.DoubleSetting range = dbl("Range", 32.0, 4.0, 64.0, 4.0);
		private final Setting.IntSetting scanInterval = int_("Scan Interval Ticks", 40, 10, 200);
		private final Setting.ChoiceSetting storageType = choice("Storage Type", "All", "All", "Chests Only", "Shulkers Only", "Technical");
		private final Setting.BoolSetting showDistances = bool("Show Distance Labels", false);
		private final Setting.IntSetting maxDrawn = int_("Max Drawn", 128, 8, 512);
		private final Setting.BoolSetting markers = bool("Center Markers", true);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private final List<BlockPos> found = new ArrayList<>();
		private final Map<String, Integer> counts = new LinkedHashMap<>();
		private long scansRun;
		private long lastScanMs;
		private double nearestDistance = -1;
		private String nearestKind = "-";

		public StorageESP() {
			super("Storage ESP", "Outlines nearby storage blocks (chests, shulkers, barrels, droppers...) through walls.", Category.VISUALS);
		}

		@Override
		public void onDisable() {
			found.clear();
			counts.clear();
			scansRun = 0;
			lastScanMs = 0;
			nearestDistance = -1;
			nearestKind = "-";
		}

		static boolean isStorage(String path) {
			return path.contains("chest") || path.contains("shulker_box") || path.contains("barrel")
					|| path.contains("dropper") || path.contains("dispenser") || path.contains("hopper");
		}

		private boolean matchesType(String path) {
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
		}

		private static int colorForPath(String path) {
			if (path.contains("shulker")) {
				return 0xFFFF66BB;
			}
			if (path.contains("ender")) {
				return 0xFFAA55FF;
			}
			if (path.contains("barrel")) {
				return 0xFFCC9944;
			}
			if (path.contains("hopper") || path.contains("dropper") || path.contains("dispenser")) {
				return COL_ORANGE;
			}
			return COL_YELLOW;
		}

		private String kindOf(String path) {
			if (path.contains("shulker")) {
				return "shulker";
			}
			if (path.contains("ender")) {
				return "ender chest";
			}
			if (path.contains("trapped")) {
				return "trapped chest";
			}
			if (path.contains("chest")) {
				return "chest";
			}
			if (path.contains("barrel")) {
				return "barrel";
			}
			if (path.contains("hopper")) {
				return "hopper";
			}
			if (path.contains("dropper")) {
				return "dropper";
			}
			if (path.contains("dispenser")) {
				return "dispenser";
			}
			return path;
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			if (!every(Math.max(5, scanInterval.get()), 0)) {
				return;
			}
			long started = System.currentTimeMillis();
			BlockPos centre = mc.player.blockPosition();
			int r = range.get().intValue();
			found.clear();
			found.addAll(scanBlocks(centre, r, this::matchesType, maxDrawn.get(), 80_000));
			counts.clear();
			nearestDistance = -1;
			nearestKind = "-";
			Vec3 playerPos = mc.player.position();
			for (BlockPos pos : found) {
				String path = blockPathAt(pos);
				counts.merge(kindOf(path), 1, Integer::sum);
				double d = playerPos.distanceTo(Vec3.atCenterOf(pos));
				if (nearestDistance < 0 || d < nearestDistance) {
					nearestDistance = d;
					nearestKind = kindOf(path);
				}
			}
			scansRun++;
			lastScanMs = System.currentTimeMillis() - started;
		}

		private int totalOfKind(String kind) {
			return counts.getOrDefault(kind, 0);
		}

		private String closestOfKind(Minecraft mc, String kind) {
			double best = -1;
			String bestLabel = "-";
			for (BlockPos pos : found) {
				String path = blockPathAt(pos);
				if (!kindOf(path).equals(kind)) {
					continue;
				}
				double d = mc.player.position().distanceTo(Vec3.atCenterOf(pos));
				if (best < 0 || d < best) {
					best = d;
					bestLabel = formatDistance(d) + "m @ " + pos.getX() + "," + pos.getY() + "," + pos.getZ();
				}
			}
			return bestLabel;
		}

		private String kindsSummary() {
			StringBuilder sb = new StringBuilder();
			for (Map.Entry<String, Integer> e : counts.entrySet()) {
				if (sb.length() > 0) {
					sb.append("  ");
				}
				sb.append(e.getKey()).append(" x").append(e.getValue());
			}
			return sb.toString();
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null) {
				return;
			}
			int drawn = 0;
			for (BlockPos pos : found) {
				if (++drawn > maxDrawn.get()) {
					break;
				}
				String path = blockPathAt(pos);
				int color = colorForPath(path);
				Ctx.drawProjectedBlock(mc, graphics, pos, color);
				var proj = project(mc, graphics, Vec3.atCenterOf(pos));
				if (proj.visible()) {
					if (markers.get()) {
						drawMarker(graphics, proj.x(), proj.y(), 2, color);
					}
					if (showDistances.get()) {
						String text = formatDistance(mc.player.position().distanceTo(Vec3.atCenterOf(pos))) + "m";
						drawText(graphics, text, (int) proj.x() + 4, (int) proj.y() - 3, withAlpha(color, 220));
					}
				}
			}
			if (debugHud.get()) {
				int w = 200;
				int lines = 4 + Math.min(4, counts.size());
				int h = (lines + 2) * 11 + 8;
				fill(graphics, 4, 8, 4 + w, 8 + h, 0xB0081424);
				outline(graphics, 4, 8, w, h, Theme.accent());
				drawText(graphics, "Storage ESP [debug]", 8, 11, Theme.accent());
				int line = 24;
				drawText(graphics, "Found: " + found.size() + "  Scans: " + scansRun + " (" + lastScanMs + "ms)", 8, line, 0xFFDDDDDD);
				line += 11;
				drawText(graphics, "Nearest: " + nearestKind + " " + (nearestDistance < 0 ? "-" : formatDistance(nearestDistance) + "m"), 8, line, 0xFFAAAAAA);
				line += 11;
				int shown = 0;
				for (Map.Entry<String, Integer> e : counts.entrySet()) {
					if (shown++ >= 4) {
						break;
					}
					drawText(graphics, e.getKey() + " x" + e.getValue(), 8, line, 0xFFAAAAAA);
					line += 11;
				}
				drawText(graphics, "Type: " + storageType.get() + "  Range: " + range.get(), 8, line, 0xFF888888);
				line += 11;
				drawText(graphics, "Chests x" + totalOfKind("chest") + "  Shulkers x" + totalOfKind("shulker"), 8, line, 0xFF666666);
				line += 11;
				drawText(graphics, "Close chest: " + closestOfKind(mc, "chest"), 8, line, 0xFF555555);
			}
		}
	}

	// =============================================================================
	public static final class ChestFinder extends Module {
		private final Setting.DoubleSetting range = dbl("Range", 48.0, 8.0, 96.0, 4.0);
		private final Setting.IntSetting maxList = int_("Max Listed", 6, 1, 12);
		private final Setting.IntSetting scanInterval = int_("Scan Interval Ticks", 30, 10, 200);
		private final Setting.BoolSetting showMarkers = bool("Show Markers", true);
		private final Setting.ChoiceSetting sortMode = choice("Sort Mode", "Nearest", "Nearest", "Trapped First");
		private final Setting.BoolSetting showCoords = bool("Show Coordinates", false);
		private final Setting.BoolSetting includeShulkers = bool("Include Shulkers", false);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private final List<BlockPos> found = new ArrayList<>();
		private long scansRun;
		private long lastScanMs;
		private int lastFoundCount;
		private BlockPos nearestPos;
		private final double[] nearestHistory = new double[40];
		private int historyIdx;
		private String nearestTrappedLabel = "-";
		private final Setting.BoolSetting drawHistorySetting = bool("Draw History Graph", true);
		private final Setting.BoolSetting showHistory = bool("Show Nearest History", true);

		public ChestFinder() {
			super("Chest Finder", "Lists the nearest chests (incl. trapped/ender) by distance with directional markers.", Category.VISUALS);
		}

		@Override
		public void onDisable() {
			found.clear();
			scansRun = 0;
			lastScanMs = 0;
			lastFoundCount = 0;
			nearestPos = null;
		}

		private boolean isChestLike(String path) {
			if (path.equals("chest") || path.equals("trapped_chest") || path.equals("ender_chest")) {
				return true;
			}
			return includeShulkers.get() && path.contains("shulker_box");
		}

		private double distTo(Minecraft mc, BlockPos pos) {
			return mc.player.position().distanceTo(Vec3.atCenterOf(pos));
		}

		private void sortFound(Minecraft mc) {
			if (sortMode.get().equals("Trapped First")) {
				found.sort((a, b) -> {
					boolean aTrapped = blockPathAt(a).contains("trapped");
					boolean bTrapped = blockPathAt(b).contains("trapped");
					if (aTrapped != bTrapped) {
						return aTrapped ? -1 : 1;
					}
					return Double.compare(distTo(mc, a), distTo(mc, b));
				});
			} else {
				found.sort((a, b) -> Double.compare(distTo(mc, a), distTo(mc, b)));
			}
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			if (!every(Math.max(5, scanInterval.get()), 0)) {
				return;
			}
			long started = System.currentTimeMillis();
			found.clear();
			found.addAll(scanBlocks(mc.player.blockPosition(), range.get().intValue(),
					this::isChestLike, 256, 160_000));
			sortFound(mc);
			nearestTrappedLabel = "-";
			for (BlockPos pos : found) {
				if (blockPathAt(pos).contains("trapped")) {
					nearestTrappedLabel = formatDistance(distTo(mc, pos)) + "m @ " + pos.getX() + "," + pos.getY() + "," + pos.getZ();
					break;
				}
			}
			lastFoundCount = found.size();
			nearestPos = found.isEmpty() ? null : found.get(0);
			if (!found.isEmpty()) {
				nearestHistory[historyIdx % nearestHistory.length] = distTo(mc, found.get(0));
				historyIdx++;
			}
			scansRun++;
			lastScanMs = System.currentTimeMillis() - started;
		}

		private String labelFor(Minecraft mc, BlockPos pos) {
			StringBuilder sb = new StringBuilder();
			sb.append(directionArrow(mc, Vec3.atCenterOf(pos)));
			sb.append(" ").append(blockPathAt(pos));
			sb.append("  ").append(formatDistance(distTo(mc, pos))).append("m");
			if (showCoords.get()) {
				sb.append(" @ ").append(pos.getX()).append(",").append(pos.getY()).append(",").append(pos.getZ());
			}
			return sb.toString();
		}

		private double averageDistance(Minecraft mc) {
			if (found.isEmpty()) {
				return -1;
			}
			double sum = 0;
			for (BlockPos pos : found) {
				sum += distTo(mc, pos);
			}
			return sum / found.size();
		}

		private String farthestLabel(Minecraft mc) {
			if (found.isEmpty()) {
				return "-";
			}
			BlockPos far = found.get(found.size() - 1);
			return blockPathAt(far) + " " + formatDistance(distTo(mc, far)) + "m";
		}

		private int countKind(String substring) {
			int n = 0;
			for (BlockPos pos : found) {
				if (blockPathAt(pos).contains(substring)) {
					n++;
				}
			}
			return n;
		}

		private double maxHistory() {
			double max = 1.0;
			int n = Math.min(historyIdx, nearestHistory.length);
			for (int i = 0; i < n; i++) {
				max = Math.max(max, nearestHistory[i]);
			}
			return max;
		}

		private void drawHistory(GuiGraphicsExtractor g, int x, int y, int w, int h) {
			int n = Math.min(historyIdx, nearestHistory.length);
			if (n <= 1) {
				return;
			}
			double max = maxHistory();
			for (int i = 0; i < n; i++) {
				double v = nearestHistory[(historyIdx - n + i + nearestHistory.length * 2) % nearestHistory.length];
				int bw = Math.max(1, w / n);
				int bh = (int) Math.round(v / max * (h - 2));
				int bx = x + i * bw;
				fill(g, bx, y + h - bh, bx + bw - 1, y + h, COL_CYAN);
			}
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
			Ctx.fill(graphics, x, y, x + 196, y + 14 + Math.min(maxList.get(), found.size()) * 10, 0xB0101016);
			Ctx.outline(graphics, x, y, 196, 14 + Math.min(maxList.get(), found.size()) * 10, Theme.accent());
			Ctx.drawText(graphics, "Nearest chests (" + found.size() + ")", x + 4, y + 3, COL_CYAN);
			int line = y + 15;
			for (int i = 0; i < Math.min(maxList.get(), found.size()); i++) {
				BlockPos pos = found.get(i);
				Ctx.drawText(graphics, labelFor(mc, pos), x + 4, line, 0xFFCCCCCC);
				line += 10;
			}
			if (debugHud.get()) {
				int dx = 8;
				int dy = y - 74;
				fill(graphics, dx, dy, dx + 196, dy + 70, 0xB0081424);
				outline(graphics, dx, dy, 196, 70, Theme.accent());
				drawText(graphics, "Scans: " + scansRun + " (" + lastScanMs + "ms)  Found: " + lastFoundCount, dx + 4, dy + 3, 0xFFAAAAAA);
				drawText(graphics, "Nearest: " + (nearestPos == null ? "-" : nearestPos.toShortString())
						+ "  Sort: " + sortMode.get(), dx + 4, dy + 14, 0xFF888888);
				drawText(graphics, "Trapped x" + countKind("trapped") + "  Ender x" + countKind("ender") + "  Shulker x" + countKind("shulker"), dx + 4, dy + 25, 0xFF666666);
				drawText(graphics, "Nearest trapped: " + nearestTrappedLabel, dx + 4, dy + 36, 0xFF555555);
				drawText(graphics, "Avg: " + String.format("%.1f", averageDistance(mc())) + "m  Farthest: " + farthestLabel(mc), dx + 4, dy + 47, 0xFF555555);
				line += 11;
				if (drawHistorySetting.get() && showHistory.get()) {
					drawHistory(graphics, dx + 4, dy + 58, 188, 10);
				}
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
	public static final class XRay extends Module {
		private final Setting.DoubleSetting scanRadius = dbl("Scan Radius", 24.0, 4.0, 48.0, 2.0);
		private final Setting.ChoiceSetting category = choice("Category", "Ores", "Ores", "Ores + Storage", "Valuable Blocks");
		private final Setting.IntSetting scanInterval = int_("Scan Interval Ticks", 60, 20, 400);
		private final Setting.IntSetting maxMarkers = int_("Max Markers", 512, 16, 2048);
		private final Setting.IntSetting markerSize = int_("Marker Size", 3, 1, 8);
		private final Setting.IntSetting labelNearest = int_("Label Nearest Count", 0, 0, 12);
		private final Setting.BoolSetting sortCounts = bool("Sort Counts By Amount", true);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private final List<BlockPos> found = new ArrayList<>();
		private final Map<String, Integer> counts = new LinkedHashMap<>();
		private long scansRun;
		private long lastScanMs;
		private double nearestDistance = -1;
		private String nearestKind = "-";

		public XRay() {
			super("X-Ray", "Through-wall markers for ores and other valuable blocks in range (chunk scan).", Category.VISUALS);
		}

		@Override
		public void onDisable() {
			found.clear();
			counts.clear();
			scansRun = 0;
			lastScanMs = 0;
			nearestDistance = -1;
			nearestKind = "-";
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
			if (path.contains("gold")) {
				return COL_YELLOW;
			}
			if (path.contains("redstone")) {
				return COL_RED;
			}
			if (path.contains("lapis")) {
				return 0xFF4466FF;
			}
			return 0xFFAAAAFF;
		}

		private boolean matchesCategory(String path) {
			return switch (category.get()) {
				case "Ores + Storage" -> isOre(path) || StorageESP.isStorage(path);
				case "Valuable Blocks" -> isOre(path) || isValuable(path);
				default -> isOre(path);
			};
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			if (!every(Math.max(10, scanInterval.get()), 0)) {
				return;
			}
			long started = System.currentTimeMillis();
			found.clear();
			found.addAll(scanBlocks(mc.player.blockPosition(), scanRadius.get().intValue(), this::matchesCategory,
					maxMarkers.get(), 200_000));
			counts.clear();
			nearestDistance = -1;
			nearestKind = "-";
			Vec3 playerPos = mc.player.position();
			for (BlockPos pos : found) {
				String path = blockPathAt(pos);
				counts.merge(path, 1, Integer::sum);
				double d = playerPos.distanceTo(Vec3.atCenterOf(pos));
				if (nearestDistance < 0 || d < nearestDistance) {
					nearestDistance = d;
					nearestKind = path;
				}
			}
			if (sortCounts.get()) {
				List<Map.Entry<String, Integer>> sorted = new ArrayList<>(counts.entrySet());
				sorted.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
				counts.clear();
				for (Map.Entry<String, Integer> e : sorted) {
					counts.put(e.getKey(), e.getValue());
				}
			}
			scansRun++;
			lastScanMs = System.currentTimeMillis() - started;
		}

		private int countMatching(String substring) {
			int total = 0;
			for (Map.Entry<String, Integer> e : counts.entrySet()) {
				if (e.getKey().contains(substring)) {
					total += e.getValue();
				}
			}
			return total;
		}

		private String nearestOfKind(Minecraft mc, String substring) {
			double best = -1;
			String label = "-";
			for (BlockPos pos : found) {
				String path = blockPathAt(pos);
				if (!path.contains(substring)) {
					continue;
				}
				double d = mc.player.position().distanceTo(Vec3.atCenterOf(pos));
				if (best < 0 || d < best) {
					best = d;
					label = path + " " + formatDistance(d) + "m";
				}
			}
			return label;
		}

		private List<BlockPos> nearestBlocks(Minecraft mc, int n) {
			List<BlockPos> copy = new ArrayList<>(found);
			copy.sort((a, b) -> Double.compare(
					mc.player.position().distanceTo(Vec3.atCenterOf(a)),
					mc.player.position().distanceTo(Vec3.atCenterOf(b))));
			return copy.subList(0, Math.min(n, copy.size()));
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
					drawMarker(graphics, proj.x(), proj.y(), markerSize.get(), colorFor(path));
				}
			}
			if (labelNearest.get() > 0) {
				for (BlockPos pos : nearestBlocks(mc, labelNearest.get())) {
					var proj = project(mc, graphics, Vec3.atCenterOf(pos));
					if (proj.visible()) {
						String text = blockPathAt(pos) + " " + formatDistance(mc.player.position().distanceTo(Vec3.atCenterOf(pos))) + "m";
						drawText(graphics, text, (int) proj.x() + 5, (int) proj.y() - 3, 0xFFFFFFFF);
					}
				}
			}
			int x = graphics.guiWidth() - 166;
			int y = 70;
			int shown = Math.min(8, counts.size());
			Ctx.fill(graphics, x, y, x + 158, y + 14 + shown * 10, 0xB0101016);
			Ctx.outline(graphics, x, y, 158, 14 + shown * 10, Theme.accent());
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
			if (debugHud.get()) {
				fill(graphics, x, y - 32, x + 158, y - 4, 0xB0081424);
				outline(graphics, x, y - 32, 158, 28, Theme.accent());
				drawText(graphics, "Scans: " + scansRun + " (" + lastScanMs + "ms)  Cat: " + category.get(), x + 4, y - 29, 0xFFAAAAAA);
				drawText(graphics, "Nearest: " + nearestKind + " " + (nearestDistance < 0 ? "-" : formatDistance(nearestDistance) + "m"), x + 4, y - 18, 0xFF888888);
				fill(graphics, x, y - 54, x + 158, y - 34, 0xB0081424);
				// (counts panel below includes iron/copper totals)
				outline(graphics, x, y - 54, 158, 20, Theme.accent());
				drawText(graphics, "Kinds: " + counts.size() + "  Iron x" + countMatching("iron") + "  Copper x" + countMatching("copper"), x + 4, y - 51, 0xFF666666);
				drawText(graphics, "Diamond x" + countMatching("diamond") + "  Debris x" + countMatching("debris") + "  Gold x" + countMatching("gold"), x + 4, y - 41, 0xFF666666);
				drawText(graphics, "Near diamond: " + nearestOfKind(mc, "diamond"), x + 4, y + 4, 0xFF555555);
				fill(graphics, x, y - 76, x + 158, y - 56, 0xB0081424);
				outline(graphics, x, y - 76, 158, 20, Theme.accent());
				drawText(graphics, "Radius: " + scanRadius.get() + "  Max: " + maxMarkers.get() + "  Size: " + markerSize.get(), x + 4, y - 73, 0xFF555555);
				fill(graphics, x, y + 16, x + 158, y + 36, 0xB0081424);
				outline(graphics, x, y + 16, 158, 20, Theme.accent());
				drawText(graphics, "NearDebris: " + nearestOfKind(mc, "debris"), x + 4, y + 24, 0xFF555555);
			}
		}
	}

	// =============================================================================
	public static final class EntityIndicators extends Module {
		private final Setting.DoubleSetting range = dbl("Range", 64.0, 8.0, 256.0, 4.0);
		private final Setting.BoolSetting players = bool("Players", true);
		private final Setting.BoolSetting mobs = bool("Mobs", true);
		private final Setting.IntSetting margin = int_("Edge Margin", 14, 4, 60);
		private final Setting.BoolSetting showDistance = bool("Show Distance", true);
		private final Setting.BoolSetting showNames = bool("Show Names", false);
		private final Setting.IntSetting indicatorSize = int_("Indicator Size", 4, 2, 10);
		private final Setting.IntSetting maxIndicators = int_("Max Indicators", 128, 4, 512);
		private final Setting.ChoiceSetting colorMode = choice("Color Mode", "By Type", "By Type", "By Health", "Theme");
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private final List<Entity> snapshot = new ArrayList<>();
		private int shownNow;
		private int onScreenNow;
		private double nearestDistance = -1;
		private String nearestName = "-";
		private int leftNow;
		private int rightNow;
		private int behindNow;

		public EntityIndicators() {
			super("Entity Indicators", "Off-screen edge arrows point toward entities outside your view.", Category.VISUALS);
		}

		@Override
		public void onDisable() {
			shownNow = 0;
			onScreenNow = 0;
			nearestDistance = -1;
			nearestName = "-";
		}

		private boolean shouldIndicate(Entity e) {
			boolean player = e instanceof Player;
			if (player && !players.get()) {
				return false;
			}
			if (!player && !mobs.get()) {
				return false;
			}
			return true;
		}

		private int colorFor(Entity e) {
			return switch (colorMode.get()) {
				case "By Health" -> byHealthColor(e);
				case "Theme" -> Theme.accent();
				default -> e instanceof Player ? COL_RED : COL_ORANGE;
			};
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc) || !every(4, 0)) {
				return;
			}
			snapshot.clear();
			for (Entity e : entitiesInRange(range.get())) {
				if (shouldIndicate(e) && snapshot.size() < maxIndicators.get()) {
					snapshot.add(e);
				}
			}
		}

		private double relativeYawRadians(Minecraft mc, Entity e) {
			double yawTo = Math.toDegrees(Math.atan2(-(e.getX() - mc.player.getX()), e.getZ() - mc.player.getZ()));
			return Math.toRadians(Ctx.wrapDegrees((float) (yawTo - mc.player.getYRot())));
		}

		private String sideOf(double relRadians) {
			if (Math.abs(relRadians) > Math.PI / 2.0) {
				return "behind";
			}
			return relRadians > 0 ? "right" : "left";
		}

		private boolean isBehind(Minecraft mc, Entity e) {
			return Math.abs(relativeYawRadians(mc, e)) > Math.PI / 2.0;
		}

		private String nearestInDirection(Minecraft mc, String wantedSide) {
			String best = "-";
			double bestD = -1;
			for (Entity e : snapshot) {
				if (!e.isAlive()) {
					continue;
				}
				if (!sideOf(relativeYawRadians(mc, e)).equals(wantedSide)) {
					continue;
				}
				double d = distance(mc.player, e);
				if (bestD < 0 || d < bestD) {
					bestD = d;
					best = displayName(e) + " " + formatDistance(d) + "m";
				}
			}
			return best;
		}

		private String nearestBehindName(Minecraft mc) {
			String best = nearestInDirection(mc, "behind");
			return best;
		}

		private String kindSummary() {
			int p = 0;
			int m = 0;
			for (Entity e : snapshot) {
				if (!e.isAlive()) {
					continue;
				}
				if (e instanceof Player) {
					p++;
				} else {
					m++;
				}
			}
			return "P" + p + " M" + m;
		}

		private String sideSummary(Minecraft mc) {
			return "L:" + nearestInDirection(mc, "left") + "  R:" + nearestInDirection(mc, "right")
					+ "  B:" + nearestInDirection(mc, "behind");
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null) {
				return;
			}
			int cx = graphics.guiWidth() / 2;
			int cy = graphics.guiHeight() / 2;
			int rx = Math.max(10, cx - margin.get());
			int ry = Math.max(10, cy - margin.get());
			shownNow = 0;
			leftNow = 0;
			rightNow = 0;
			behindNow = 0;
			onScreenNow = 0;
			nearestDistance = -1;
			nearestName = "-";
			for (Entity e : snapshot) {
				if (!e.isAlive()) {
					continue;
				}
				boolean player = e instanceof Player;
				var proj = project(mc, graphics, e.getEyePosition());
				boolean onScreen = proj.visible() && proj.depth() > 0;
				if (onScreen) {
					onScreenNow++;
					continue;
				}
				double dist = distance(mc.player, e);
				if (nearestDistance < 0 || dist < nearestDistance) {
					nearestDistance = dist;
					nearestName = displayName(e);
				}
				double rel = relativeYawRadians(mc, e);
				int ix = cx + (int) (Math.sin(rel) * rx);
				int iy = cy + (int) (-Math.cos(rel) * ry);
				ix = Math.max(margin.get(), Math.min(graphics.guiWidth() - margin.get(), ix));
				iy = Math.max(margin.get(), Math.min(graphics.guiHeight() - margin.get(), iy));
				int color = colorFor(e);
				if (isBehind(mc, e)) {
					// Behind-you indicators sit at the bottom edge; tint them
					// brighter so they read differently from side indicators.
					color = withAlpha(color, 255);
					iy = graphics.guiHeight() - margin.get();
				}
				drawMarker(graphics, ix, iy, indicatorSize.get(), color);
				int labelX = ix + indicatorSize.get() + 2;
				if (showNames.get()) {
					String name = displayName(e);
					drawText(graphics, name, labelX, iy - 3, withAlpha(color, 220));
					labelX += textWidth(name) + 3;
				}
				if (showDistance.get()) {
					drawText(graphics, formatDistance(dist), labelX, iy - 3, withAlpha(color, 220));
				}
				shownNow++;
				String side = sideOf(rel);
				if (side.equals("left")) {
					leftNow++;
				} else if (side.equals("right")) {
					rightNow++;
				} else {
					behindNow++;
				}
			}
			if (debugHud.get()) {
				int w = 200;
				int h = 122;
				fill(graphics, 4, 8, 4 + w, 8 + h, 0xB0081424);
				outline(graphics, 4, 8, w, h, Theme.accent());
				drawText(graphics, "Entity Indicators [debug]", 8, 11, Theme.accent());
				int line = 24;
				drawText(graphics, "Shown: " + shownNow + "  OnScreen: " + onScreenNow, 8, line, 0xFFDDDDDD);
				line += 11;
				drawText(graphics, "Nearest off-screen: " + nearestName + " " + (nearestDistance < 0 ? "-" : formatDistance(nearestDistance) + "m"), 8, line, 0xFFAAAAAA);
				line += 11;
				drawText(graphics, "Range: " + range.get() + "  Cap: " + maxIndicators.get(), 8, line, 0xFF888888);
				line += 11;
				drawText(graphics, "Size: " + indicatorSize.get() + "  Color: " + colorMode.get(), 8, line, 0xFF666666);
				line += 11;
				drawText(graphics, "L/R/Behind: " + leftNow + "/" + rightNow + "/" + behindNow, 8, line, 0xFF555555);
				line += 11;
				drawText(graphics, sideSummary(mc), 8, line, 0xFF555555);
				line += 11;
				drawText(graphics, "Kinds: " + kindSummary() + "  Behind: " + nearestBehindName(mc), 8, line, 0xFF555555);
			}
		}
	}

	// =============================================================================
	public static final class PlayerHighlights extends Module {
		private final Setting.DoubleSetting range = dbl("Range", 64.0, 8.0, 256.0, 4.0);
		private final Setting.BoolSetting thick = bool("Thick Outline", true);
		private final Setting.BoolSetting showHeldItem = bool("Show Held Item", true);
		private final Setting.BoolSetting colorByRelation = bool("Color By Friend/Enemy", true);
		private final Setting.BoolSetting showTotemPops = bool("Show Totem Pops", true);
		private final Setting.BoolSetting showDistance = bool("Show Distance", false);
		private final Setting.BoolSetting showHealth = bool("Show Health", false);
		private final Setting.BoolSetting enemiesOnly = bool("Enemies Only", false);
		private final Setting.DoubleSetting boxInflate = dbl("Box Inflate", 0.04, 0.0, 0.25, 0.01);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private final List<Player> snapshot = new ArrayList<>();
		private int friendsNow;
		private int enemiesNow;
		private int strangersNow;
		private int poppedNow;
		private String nearestLabel = "-";
		private String nearestEnemyLabel = "-";
		private double nearestEnemyDist = -1;

		public PlayerHighlights() {
			super("Player Highlights", "Highlighted player boxes coloured by relation (friend/enemy/stranger) with held-item labels.", Category.VISUALS);
		}

		@Override
		public void onDisable() {
			friendsNow = 0;
			enemiesNow = 0;
			strangersNow = 0;
			poppedNow = 0;
			nearestLabel = "-";
		}

		private int totemPopsOf(Player player) {
			try {
				return PlayerData.totemPops.getOrDefault(PlayerData.norm(displayName(player)), 0);
			} catch (Throwable t) {
				return 0;
			}
		}

		private String relationOf(Player player) {
			String name = displayName(player);
			if (PlayerData.isFriend(name)) {
				return "friend";
			}
			if (PlayerData.isEnemy(name)) {
				return "enemy";
			}
			return "stranger";
		}

		private int colorFor(Player player) {
			if (!colorByRelation.get()) {
				return COL_WHITE;
			}
			String relation = relationOf(player);
			if (relation.equals("friend")) {
				return COL_GREEN;
			}
			if (relation.equals("enemy")) {
				return COL_RED;
			}
			if (totemPopsOf(player) > 0) {
				return COL_YELLOW;
			}
			return COL_WHITE;
		}

		private boolean shouldShow(Player player) {
			if (enemiesOnly.get()) {
				return PlayerData.isEnemy(displayName(player));
			}
			return true;
		}

		private String labelFor(Player player, double dist) {
			StringBuilder sb = new StringBuilder();
			if (showHealth.get()) {
				sb.append(Math.round(player.getHealth())).append("hp");
			}
			if (showTotemPops.get()) {
				int pops = totemPopsOf(player);
				if (pops > 0) {
					if (sb.length() > 0) {
						sb.append(" ");
					}
					sb.append("pops ").append(pops);
				}
			}
			if (showDistance.get()) {
				if (sb.length() > 0) {
					sb.append(" ");
				}
				sb.append(formatDistance(dist)).append("m");
			}
			return sb.toString();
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

		private String poppedNames() {
			StringBuilder sb = new StringBuilder();
			for (Player player : snapshot) {
				int pops = totemPopsOf(player);
				if (pops > 0) {
					if (sb.length() > 0) {
						sb.append(", ");
					}
					sb.append(displayName(player)).append(" x").append(pops);
					if (sb.length() > 60) {
						break;
					}
				}
			}
			return sb.length() == 0 ? "(none)" : sb.toString();
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null) {
				return;
			}
			friendsNow = 0;
			enemiesNow = 0;
			strangersNow = 0;
			poppedNow = 0;
			nearestLabel = "-";
			nearestEnemyLabel = "-";
			nearestEnemyDist = -1;
			double nearestDist = -1;
			for (Player player : snapshot) {
				if (!player.isAlive() || !shouldShow(player)) {
					continue;
				}
				String name = displayName(player);
				String relation = relationOf(player);
				int pops = totemPopsOf(player);
				if (relation.equals("friend")) {
					friendsNow++;
				} else if (relation.equals("enemy")) {
					enemiesNow++;
				} else {
					strangersNow++;
				}
				if (pops > 0) {
					poppedNow++;
				}
				double dist = distance(mc.player, player);
				if (nearestDist < 0 || dist < nearestDist) {
					nearestDist = dist;
					nearestLabel = name + " (" + relation + ")";
				}
				if (relation.equals("enemy") && (nearestEnemyDist < 0 || dist < nearestEnemyDist)) {
					nearestEnemyDist = dist;
					nearestEnemyLabel = name + " " + formatDistance(dist) + "m";
				}
				int color = colorFor(player);
				Ctx.drawProjectedBox(mc, graphics, player.getBoundingBox().inflate(boxInflate.get()), color);
				if (thick.get()) {
					Ctx.drawProjectedBox(mc, graphics, player.getBoundingBox().inflate(boxInflate.get() + 0.08), withAlpha(color, 120));
				}
				String label = labelFor(player, dist);
				String held = showHeldItem.get() ? itemPath(player.getMainHandItem()) : "";
				if (!label.isEmpty() || !held.isEmpty()) {
					var proj = project(mc, graphics, player.getBoundingBox().getCenter()
							.add(0, player.getBoundingBox().getYsize() / 2.0 + 0.25, 0));
					if (proj.visible()) {
						int ty = (int) proj.y() + 9;
						if (!held.isEmpty()) {
							drawText(graphics, held, (int) proj.x() - textWidth(held) / 2, ty, withAlpha(color, 230));
							ty += 9;
						}
						if (!label.isEmpty()) {
							drawText(graphics, label, (int) proj.x() - textWidth(label) / 2, ty, withAlpha(color, 200));
						}
					}
				}
			}
			if (debugHud.get()) {
				int w = 200;
				int h = 122;
				fill(graphics, 4, 8, 4 + w, 8 + h, 0xB0081424);
				outline(graphics, 4, 8, w, h, Theme.accent());
				drawText(graphics, "Player Highlights [debug]", 8, 11, Theme.accent());
				int line = 24;
				drawText(graphics, "F/E/S: " + friendsNow + "/" + enemiesNow + "/" + strangersNow, 8, line, 0xFFDDDDDD);
				line += 11;
				drawText(graphics, "Popped players: " + poppedNow, 8, line, 0xFFAAAAAA);
				line += 11;
				drawText(graphics, "Nearest: " + nearestLabel + " " + (nearestDist < 0 ? "-" : formatDistance(nearestDist) + "m"), 8, line, 0xFFAAAAAA);
				line += 11;
				drawText(graphics, "Inflate: " + boxInflate.get() + "  EnemiesOnly: " + enemiesOnly.get(), 8, line, 0xFF888888);
				line += 11;
				drawText(graphics, "Labels: hp " + showHealth.get() + " pops " + showTotemPops.get() + " dist " + showDistance.get(), 8, line, 0xFF666666);
				line += 11;
				drawText(graphics, "Nearest enemy: " + nearestEnemyLabel, 8, line, 0xFF555555);
				line += 11;
				drawText(graphics, "Popped: " + poppedNames(), 8, line, 0xFF555555);
			}
		}
	}

	// =============================================================================
	public static final class TrajectoryPreview extends Module {
		private final Setting.ChoiceSetting projectile = choice("Projectile", "Ender Pearl", "Ender Pearl", "Arrow", "Snowball", "Fireball");
		private final Setting.IntSetting chargePercent = int_("Charge Percent", 100, 10, 100);
		private final Setting.BoolSetting showLanding = bool("Show Landing Point", true);
		private final Setting.IntSetting maxPoints = int_("Max Points", 60, 10, 200);
		private final Setting.BoolSetting requireHeld = bool("Only With Projectile Held", true);
		private final Setting.ChoiceSetting previewColor = choice("Preview Color", "Cyan", "Cyan", "Theme", "White");
		private final Setting.BoolSetting showFlightTime = bool("Show Flight Time", true);
		private final Setting.BoolSetting showRange = bool("Show Landing Distance", true);
		private final Setting.IntSetting pointStride = int_("Point Stride", 1, 1, 6);
		private final Setting.BoolSetting showApex = bool("Show Apex Height", false);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private final List<Vec3> points = new ArrayList<>();
		private Vec3 landing;
		private int flightTicks = -1;
		private double apexY;
		private double landingRange = -1;
		private String lastBlocker = "-";
		private String landingTarget = "-";

		public TrajectoryPreview() {
			super("Trajectory Preview", "Shows the full flight path and landing point of your next throw/shot from your current aim.", Category.VISUALS);
		}

		@Override
		public void onDisable() {
			points.clear();
			landing = null;
			flightTicks = -1;
			apexY = 0;
			landingRange = -1;
			lastBlocker = "-";
		}

		private double[] paramsFor(String kind) {
			return switch (kind) {
				case "Arrow" -> new double[]{3.0, 0.05, 0.99};
				case "Snowball" -> new double[]{1.5, 0.03, 0.99};
				case "Fireball" -> new double[]{1.0, 0.0, 1.0};
				default -> new double[]{1.5, 0.03, 0.99};
			};
		}

		private int colorForPreview() {
			return switch (previewColor.get()) {
				case "Theme" -> Theme.accent();
				case "White" -> COL_WHITE;
				default -> 0xFF55EEFF;
			};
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

		private String heldItemPath() {
			return itemPath(mainHand());
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			points.clear();
			landing = null;
			flightTicks = -1;
			apexY = 0;
			landingRange = -1;
			if (requireHeld.get() && !holdsProjectile(mc)) {
				lastBlocker = "not holding " + projectile.get();
				return;
			}
			lastBlocker = "-";
			double[] params = paramsFor(projectile.get());
			double speed = params[0] * (chargePercent.get() / 100.0);
			Vec3 eye = mc.player.getEyePosition();
			Vec3 pos = eye;
			Vec3 vel = lookVector(mc.player).scale(speed);
			apexY = pos.y;
			int stride = Math.max(1, pointStride.get());
			for (int t = 0; t < maxPoints.get() * 3; t++) {
				if (t % stride == 0) {
					points.add(new Vec3(pos.x, pos.y, pos.z));
				}
				Vec3 prev = pos;
				vel = new Vec3(vel.x * params[2], (vel.y - params[1]) * params[2], vel.z * params[2]);
				pos = pos.add(vel);
				if (pos.y > apexY) {
					apexY = pos.y;
				}
				BlockPos bp = BlockPos.containing(pos.x, pos.y, pos.z);
				if (isSolidBlock(bp)) {
					landing = prev;
					flightTicks = t + 1;
					landingRange = Math.hypot(prev.x - eye.x, prev.z - eye.z);
					landingTarget = entityAtLanding(mc, prev);
					break;
				}
				if (t > maxPoints.get()) {
					break;
				}
			}
		}

		private String entityAtLanding(Minecraft mc, Vec3 point) {
			String best = "-";
			double bestD = 2.5;
			for (Entity e : entitiesInRange(48.0)) {
				if (e == mc.player || !e.isAlive()) {
					continue;
				}
				double d = e.getBoundingBox().getCenter().distanceTo(point);
				if (d < bestD) {
					bestD = d;
					best = displayName(e) + " (" + String.format("%.1f", d) + "m)";
				}
			}
			return best;
		}

		private String describeParams() {
			double[] p = paramsFor(projectile.get());
			double speed = p[0] * (chargePercent.get() / 100.0);
			return "v" + String.format("%.2f", speed) + " g" + p[1] + " drag" + p[2] + " stride" + pointStride.get();
		}

		private String describeLanding() {
			if (landing == null) {
				return "no landing (range cap)";
			}
			StringBuilder sb = new StringBuilder("lands");
			if (flightTicks >= 0) {
				sb.append(" in ").append(flightTicks).append("t");
			}
			if (!landingTarget.equals("-")) {
				sb.append(" near ").append(landingTarget);
			}
			return sb.toString();
		}

		private void drawLandingLabel(GuiGraphicsExtractor graphics, double x, double y) {
			StringBuilder sb = new StringBuilder("landing");
			if (showFlightTime.get() && flightTicks >= 0) {
				sb.append(" ").append(flightTicks).append("t");
			}
			if (showRange.get() && landingRange >= 0) {
				sb.append(" ").append(formatDistance(Math.round(landingRange * 10) / 10.0)).append("m");
			}
			drawText(graphics, sb.toString(), (int) x + 6, (int) y - 4, COL_RED);
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null) {
				return;
			}
			int color = colorForPreview();
			for (Vec3 point : points) {
				var proj = project(mc, graphics, point);
				if (proj.visible()) {
					drawMarker(graphics, proj.x(), proj.y(), 1, color);
				}
			}
			if (showLanding.get() && landing != null) {
				var proj = project(mc, graphics, landing);
				if (proj.visible()) {
					drawMarker(graphics, proj.x(), proj.y(), 5, COL_RED);
					drawLandingLabel(graphics, proj.x(), proj.y());
				}
			}
			if (debugHud.get()) {
				int w = 200;
				int h = 144;
				fill(graphics, 4, 8, 4 + w, 8 + h, 0xB0081424);
				outline(graphics, 4, 8, w, h, Theme.accent());
				drawText(graphics, "Trajectory [debug]", 8, 11, Theme.accent());
				int line = 24;
				drawText(graphics, "Projectile: " + projectile.get() + "  Charge: " + chargePercent.get() + "%", 8, line, 0xFFDDDDDD);
				line += 11;
				drawText(graphics, "Blocked: " + lastBlocker, 8, line, 0xFFAAAAAA);
				line += 11;
				drawText(graphics, "Points: " + points.size() + "  Flight: " + (flightTicks < 0 ? "-" : flightTicks + "t"), 8, line, 0xFFAAAAAA);
				line += 11;
				drawText(graphics, "Range: " + (landingRange < 0 ? "-" : String.format("%.1f", landingRange) + "m"), 8, line, 0xFF888888);
				line += 11;
				drawText(graphics, "Apex: " + String.format("%.1f", apexY) + "  Held: " + heldItemPath(), 8, line, 0xFF666666);
				line += 11;
				drawText(graphics, describeLanding(), 8, line, 0xFF555555);
				line += 11;
				drawText(graphics, describeParams() + "  Color: " + previewColor.get(), 8, line, 0xFF555555);
				line += 11;
				drawText(graphics, "ShowApex: " + showApex.get() + "  Landing: " + showLanding.get(), 8, line, 0xFF555555);
				line += 11;
				drawText(graphics, "Kind: " + projectile.get() + "  Stride: " + pointStride.get() + "  HeldOK: " + (!requireHeld.get() || holdsProjectile(mc)), 8, line, 0xFF555555);
			}
		}
	}

	// =============================================================================
	public static final class WorldInformation extends Module {
		private final Setting.BoolSetting showBiome = bool("Show Biome", true);
		private final Setting.BoolSetting showTime = bool("Show Time", true);
		private final Setting.BoolSetting showWeather = bool("Show Weather", true);
		private final Setting.BoolSetting showDimension = bool("Show Dimension", true);
		private final Setting.BoolSetting showPosition = bool("Show Position", true);
		private final Setting.BoolSetting showPrecise = bool("Precise Position Decimals", false);
		private final Setting.BoolSetting showChunk = bool("Show Chunk", false);
		private final Setting.BoolSetting showFacing = bool("Show Facing", false);
		private final Setting.BoolSetting showMoonPhase = bool("Show Moon Phase", false);
		private final Setting.BoolSetting showSpeed = bool("Show Horizontal Speed", false);
		private final Setting.BoolSetting showTitle = bool("Show Title", true);
		private final Setting.BoolSetting showDifficulty = bool("Show Difficulty", false);
		private final Setting.BoolSetting showPlayers = bool("Show Players Online Nearby", false);
		private final Setting.BoolSetting showFps = bool("Show FPS", false);
		private final Setting.BoolSetting showDayPhase = bool("Show Day Phase", false);

		private String lastBiome = "-";
		private String lastDimensionLabel = "-";
		private int refreshCount;

		public WorldInformation() {
			super("World Information", "Ambient world readout: biome, day time, weather, dimension and position.", Category.VISUALS);
		}

		@Override
		public void onDisable() {
			lastBiome = "-";
			lastDimensionLabel = "-";
			refreshCount = 0;
		}

		private String biomePath(Minecraft mc) {
			try {
				Holder<Biome> biome = mc.level.getBiome(mc.player.blockPosition());
				return biome.unwrapKey().map(k -> k.identifier().getPath()).orElse("unknown");
			} catch (Throwable t) {
				return "unknown";
			}
		}

		private String dimensionPath(Minecraft mc) {
			try {
				return mc.level.dimension().identifier().getPath();
			} catch (Throwable t) {
				return "unknown";
			}
		}

		private String clockText(long dayTime) {
			if (dayTime < 0) {
				return "--:--";
			}
			long hours = ((dayTime % 24000) + 6000) / 1000;
			long mins = ((dayTime % 1000) * 60) / 1000;
			return String.format("%02d:%02d", hours % 24, mins);
		}

		private String dayPhaseName(long dayTime) {
			if (dayTime < 0) {
				return "-";
			}
			long hours = ((dayTime % 24000) + 6000) / 1000;
			if (hours < 5) {
				return "Night";
			}
			if (hours < 7) {
				return "Dawn";
			}
			if (hours < 12) {
				return "Morning";
			}
			if (hours < 17) {
				return "Afternoon";
			}
			if (hours < 19) {
				return "Dusk";
			}
			return "Night";
		}

		private boolean isNightNow(long dayTime) {
			String phase = dayPhaseName(dayTime);
			return phase.equals("Night") || phase.equals("Dawn") || phase.equals("Dusk");
		}

		private String moonPhaseName(long dayTime) {
			if (dayTime < 0) {
				return "-";
			}
			long day = (dayTime / 24000L) % 8;
			String[] names = {"Full Moon", "Waning Gibbous", "Last Quarter", "Waning Crescent",
					"New Moon", "Waxing Crescent", "First Quarter", "Waxing Gibbous"};
			return names[(int) day];
		}

		private String facingName(float yaw) {
			float wrapped = ((yaw % 360.0f) + 360.0f) % 360.0f;
			String[] dirs = {"South", "Southwest", "West", "Northwest", "North", "Northeast", "East", "Southeast"};
			int idx = (int) ((wrapped + 22.5f) / 45.0f) % 8;
			return dirs[idx];
		}

		private String difficultyName(Minecraft mc) {
			try {
				String raw = mc.level.getDifficulty().name();
				return raw.charAt(0) + raw.substring(1).toLowerCase(java.util.Locale.ROOT);
			} catch (Throwable t) {
				return "-";
			}
		}

		private int playersNearby() {
			try {
				return playersInRange(512.0).size();
			} catch (Throwable t) {
				return -1;
			}
		}

		private String weatherName(Minecraft mc) {
			try {
				return mc.level.isThundering() ? "Thunderstorm" : mc.level.isRaining() ? "Rain" : "Clear";
			} catch (Throwable t) {
				return "-";
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null) {
				return;
			}
			refreshCount++;
			List<String> lines = new ArrayList<>();
			if (showTitle.get()) {
				lines.add("World");
			}
			if (showPosition.get()) {
				if (showPrecise.get()) {
					Vec3 pos = mc.player.position();
					lines.add(String.format("%.1f, %.1f, %.1f", pos.x, pos.y, pos.z));
				} else {
					lines.add(String.format("%d, %d, %d", mc.player.getBlockX(), mc.player.getBlockY(), mc.player.getBlockZ()));
				}
			}
			if (showChunk.get()) {
				lines.add("Chunk: " + (mc.player.getBlockX() >> 4) + ", " + (mc.player.getBlockZ() >> 4));
			}
			if (showBiome.get()) {
				lastBiome = biomePath(mc);
				lines.add("Biome: " + lastBiome);
			}
			if (showDimension.get()) {
				lastDimensionLabel = dimensionPath(mc);
				lines.add("Dimension: " + lastDimensionLabel);
			}
			if (showFacing.get()) {
				lines.add("Facing: " + facingName(mc.player.getYRot()));
			}
			if (showTime.get()) {
				lines.add("Time: " + clockText(Ctx.dayTimeTicks(mc.level)));
			}
			if (showMoonPhase.get()) {
				lines.add("Moon: " + moonPhaseName(Ctx.dayTimeTicks(mc.level)));
			}
			// (day phase line added below)
			if (showDayPhase.get()) {
				long dt2 = Ctx.dayTimeTicks(mc.level);
				lines.add("Phase: " + dayPhaseName(dt2) + (isNightNow(dt2) ? " (dark)" : ""));
			}
			if (showWeather.get()) {
				lines.add("Weather: " + weatherName(mc));
			}
			if (showDifficulty.get()) {
				lines.add("Difficulty: " + difficultyName(mc));
			}
			if (showPlayers.get()) {
				int nearby = playersNearby();
				lines.add("Players near: " + (nearby < 0 ? "-" : nearby));
			}
			if (showFps.get()) {
				lines.add("FPS: " + PlayerData.currentFps);
			}
			if (showTitle.get()) {
				lines.add("Refresh: " + refreshCount + "  Tick: " + mc.player.tickCount);
			}
			if (showSpeed.get()) {
				Vec3 vel = mc.player.getDeltaMovement();
				double h = Math.hypot(vel.x, vel.z);
				lines.add("Speed: " + String.format("%.1f", h * 20.0) + " b/s");
			}
			if (lines.isEmpty()) {
				return;
			}
			int x = 8;
			int y = 44;
			int w = 168;
			int h = lines.size() * 10 + 6;
			Ctx.fill(graphics, x, y, x + w, y + h, 0xB0081424);
			Ctx.outline(graphics, x, y, w, h, Theme.accent());
			int line = y + 3;
			for (String text : lines) {
				int color = text.equals("World") ? Theme.accent() : 0xFFCCCCCC;
				Ctx.drawText(graphics, text, x + 4, line, color);
				line += 10;
			}
		}
	}
}
