package com.prestige.modules;

import static com.prestige.core.Ctx.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

import com.prestige.core.Category;
import com.prestige.core.CommandManager;
import com.prestige.core.ConfigManager;
import com.prestige.core.Ctx;
import com.prestige.core.Module;
import com.prestige.core.ModuleManager;
import com.prestige.core.Notifications;
import com.prestige.core.PlayerData;
import com.prestige.core.PrestigeCore;
import com.prestige.core.Setting;
import com.prestige.core.Theme;

/** Utility modules 61–75. */
public final class UtilityModules {
	private UtilityModules() {
	}

	// =============================================================================
	// 61. Auto Clicker
	// =============================================================================
	public static final class AutoClicker extends Module {
		private final Setting.ChoiceSetting mode = choice("Mode", "Attack", "Attack", "Use", "Both");
		private final Setting.IntSetting cps = int_("CPS", 10, 1, 50);
		private final Setting.BoolSetting onlyHeld = bool("Only While Key Held", true);
		private final Setting.BoolSetting swingOnlyInRange = bool("Require Target In Range", true);
		private final Setting.BoolSetting respectCooldown = bool("Respect Attack Cooldown", true);

		private double accumulator;
		private boolean usePhase;

		public AutoClicker() {
			super("Auto Clicker", "Repeatedly attacks/uses at a configurable CPS while the corresponding key is held. Testing use only.", Category.UTILITY);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			boolean attackHeld = isKeyDown(mc.options.keyAttack);
			boolean useHeld = isKeyDown(mc.options.keyUse);
			boolean gate = switch (mode.get()) {
				case "Use" -> !onlyHeld.get() || useHeld;
				case "Both" -> !onlyHeld.get() || attackHeld || useHeld;
				default -> !onlyHeld.get() || attackHeld;
			};
			if (!gate) {
				accumulator = 0;
				return;
			}
			accumulator += cps.get() / 20.0;
			while (accumulator >= 1.0) {
				accumulator -= 1.0;
				if (respectCooldown.get() && !mode.get().equals("Use") && attackStrength(0.5f) < 0.9f) {
					continue; // do not waste clicks mid-swing
				}
				Entity target = crosshairEntity();
				boolean inRange = target != null && distance(mc.player, target) <= 6.0;
				switch (mode.get()) {
					case "Use" -> useMainHand();
					case "Both" -> {
						if (usePhase) {
							useMainHand();
						} else if (target != null && (!swingOnlyInRange.get() || inRange)) {
							attack(target);
						} else {
							swingMainHand();
						}
						usePhase = !usePhase;
					}
					default -> {
						if (target != null && (!swingOnlyInRange.get() || inRange)) {
							attack(target);
						} else {
							swingMainHand();
						}
					}
				}
			}
		}
	}

	// =============================================================================
	// 62. Combat Logging
	// =============================================================================
	public static final class CombatLogging extends Module {
		private final Setting.BoolSetting damageTaken = bool("Log Damage Taken", true);
		private final Setting.BoolSetting damageDealt = bool("Estimate Damage Dealt", true);
		private final Setting.BoolSetting deaths = bool("Log Deaths", true);
		private final Setting.BoolSetting chat = bool("Chat Toasts", false);

		private float lastHealth = -1;
		private final Map<java.util.UUID, Float> enemyHealth = new HashMap<>();
		private final java.util.Set<java.util.UUID> seenPlayers = new java.util.HashSet<>();

		public CombatLogging() {
			super("Combat Logging", "Writes a timestamped combat log (prestige/combat.log): damage taken/dealt, deaths and respawns.", Category.UTILITY);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			float health = mc.player.getHealth();
			if (lastHealth >= 0 && health < lastHealth - 0.01f && damageTaken.get()) {
				String line = "damage taken " + Math.round((lastHealth - health) * 10) / 10.0 + " hp=" + Math.round(health * 10) / 10.0;
				PlayerData.appendToLogFile("combat.log", line);
				if (chat.get()) {
					Notifications.push(line);
				}
			}
			if (lastHealth > 0.01f && health <= 0.01f && deaths.get()) {
				PlayerData.appendToLogFile("combat.log", "death at " + mc.player.position());
			}
			lastHealth = health;
			if (!damageDealt.get() || !every(4, 0)) {
				return;
			}
			seenPlayers.clear();
			for (Player enemy : playersInRange(24)) {
				seenPlayers.add(enemy.getUUID());
				float hp = enemy.getHealth();
				Float before = enemyHealth.put(enemy.getUUID(), hp);
				if (before != null && hp < before - 0.01f) {
					String line = "damage dealt ~" + Math.round((before - hp) * 10) / 10.0 + " to " + displayName(enemy);
					PlayerData.appendToLogFile("combat.log", line);
					if (chat.get()) {
						Notifications.push(line);
					}
				}
			}
			if (tickCount % 200 == 0 && enemyHealth.size() > 64) {
				enemyHealth.keySet().retainAll(seenPlayers);
			}
		}

	}

	// =============================================================================
	// 63. Module Manager
	// =============================================================================
	public static final class ModuleManagerModule extends Module {
		private final Setting.BoolSetting showPanel = bool("Show Status Panel", true);
		private final Setting.BoolSetting enableCombat = bool("Enable All Combat", false);
		private final Setting.BoolSetting enableVisuals = bool("Enable All Visuals", false);
		private final Setting.BoolSetting disableAll = bool("Disable Everything", false);
		private final Setting.BoolSetting saveOnToggle = bool("Auto-Save On Bulk Action", true);

		private final List<String> cachedLines = new ArrayList<>();
		private int cachedEnabled;
		private int cachedTotal;

		public ModuleManagerModule() {
			super("Module Manager", "Bulk module control panel: enable whole categories or disable everything, with a live status readout.", Category.UTILITY);
		}

		@Override
		public void onTick(Minecraft mc) {
			ModuleManager manager = PrestigeCore.manager();
			if (manager == null) {
				return;
			}
			boolean acted = false;
			if (enableCombat.get()) {
				manager.setCategoryEnabled(Category.COMBAT, true);
				enableCombat.set(false);
				acted = true;
			}
			if (enableVisuals.get()) {
				manager.setCategoryEnabled(Category.VISUALS, true);
				enableVisuals.set(false);
				acted = true;
			}
			if (disableAll.get()) {
				for (Module m : manager.modules()) {
					m.setEnabled(false, false);
				}
				setEnabled(true, false);
				disableAll.set(false);
				acted = true;
			}
			if (acted && saveOnToggle.get()) {
				ConfigManager.save(manager);
			}
			if (every(10, 0)) {
				cachedLines.clear();
				cachedEnabled = (int) manager.enabledCount();
				cachedTotal = manager.modules().size();
				for (Category cat : Category.values()) {
					long on = manager.byCategory(cat).stream().filter(m -> m.enabled).count();
					cachedLines.add(cat.label + " " + on + "/" + manager.countByCategory(cat));
				}
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null || !showPanel.get()) {
				return;
			}
			ModuleManager manager = PrestigeCore.manager();
			if (manager == null) {
				return;
			}
			int x = graphics.guiWidth() - 150;
			int y = 8;
			Ctx.fill(graphics, x, y, x + 142, y + 62, 0xB0101016);
			Ctx.outline(graphics, x, y, 142, 62, Theme.accent());
			Ctx.drawText(graphics, "Modules " + cachedEnabled + "/" + cachedTotal, x + 5, y + 3, Theme.accent());
			int line = y + 14;
			for (String text : cachedLines) {
				Ctx.drawText(graphics, text, x + 5, line, 0xFFCCCCCC);
				line += 10;
			}
		}
	}

	// =============================================================================
	// 64. Friend System
	// =============================================================================
	public static final class FriendSystem extends Module {
		private final Setting.TextSetting playerName = text("Player Name", "");
		private final Setting.ChoiceSetting action = choice("Action", "Add", "Add", "Remove", "List");
		private final Setting.BoolSetting apply = bool("Apply Action", false);
		private final Setting.BoolSetting showHud = bool("Show Friends HUD", true);

		public FriendSystem() {
			super("Friend System", "Manage the friend list (persisted) used by combat modules to avoid targeting allies. Set a name, pick Add/Remove, flip Apply.", Category.UTILITY);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!apply.get()) {
				return;
			}
			apply.set(false);
			String name = playerName.get().trim();
			if (name.isEmpty() && mc != null) {
				Entity cross = crosshairEntity();
				name = cross == null ? "" : displayName(cross);
			}
			switch (action.get()) {
				case "Add" -> {
					if (!name.isEmpty() && PlayerData.addFriend(name)) {
						Notifications.push(name + " added as friend");
					}
				}
				case "Remove" -> {
					if (!name.isEmpty() && PlayerData.friends.remove(PlayerData.norm(name))) {
						Notifications.push(name + " removed from friends");
					}
				}
				default -> CommandManager.say("Friends: " + PlayerData.friends);
			}
			ModuleManager manager = PrestigeCore.manager();
			if (manager != null) {
				ConfigManager.save(manager);
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null || !showHud.get() || PlayerData.friends.isEmpty()) {
				return;
			}
			int x = 8;
			int y = 210;
			int shown = Math.min(8, PlayerData.friends.size());
			Ctx.fill(graphics, x, y, x + 150, y + 14 + shown * 10, 0xB0101016);
			Ctx.drawText(graphics, "Friends (" + PlayerData.friends.size() + ")", x + 4, y + 3, 0xFF44DD66);
			int line = y + 15;
			for (String friend : PlayerData.friends) {
				if (line >= y + 14 + shown * 10) {
					break;
				}
				Ctx.drawText(graphics, friend, x + 4, line, 0xFFCCCCCC);
				line += 10;
			}
		}
	}

	// =============================================================================
	// 65. Enemy Tracker
	// =============================================================================
	public static final class EnemyTracker extends Module {
		private final Setting.DoubleSetting range = dbl("Range", 96.0, 8.0, 256.0, 4.0);
		private final Setting.BoolSetting showHealth = bool("Show Health", true);
		private final Setting.BoolSetting autoMarkAttackers = bool("Auto-Mark Attackers", true);
		private final Setting.BoolSetting hud = bool("Show HUD List", true);

		private final Map<String, Vec3> lastSeen = new HashMap<>();
		private final List<String> cachedLines = new ArrayList<>();
		private float lastHealth = -1;

		public EnemyTracker() {
			super("Enemy Tracker", "Tracks marked enemies (manual list + players who damage you): last-seen position, distance and health.", Category.UTILITY);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			if (every(5, 0)) {
				cachedLines.clear();
				for (Player enemy : playersInRange(range.get())) {
					String norm = PlayerData.norm(displayName(enemy));
					if (PlayerData.isEnemy(displayName(enemy))) {
						lastSeen.put(norm, enemy.position());
						cachedLines.add(displayName(enemy) + " " + formatDistance(distance(mc.player, enemy)) + "m"
								+ (showHealth.get() ? " hp" + Math.round(enemy.getHealth()) : ""));
					}
				}
				if (tickCount % 200 == 0) {
					lastSeen.keySet().retainAll(PlayerData.enemies);
				}
			}
			float health = mc.player.getHealth();
			if (autoMarkAttackers.get() && lastHealth >= 0 && health < lastHealth - 0.01f) {
				Entity nearest = nearestTarget(range.get(), true, false, false);
				if (nearest instanceof Player attacker && entityLookingAtPlayer(attacker, 45)) {
					String name = displayName(attacker);
					if (PlayerData.addEnemy(name)) {
						Notifications.push("Attacker marked as enemy: " + name);
						ModuleManager manager = PrestigeCore.manager();
						if (manager != null) {
							ConfigManager.save(manager);
						}
					}
				}
			}
			lastHealth = health;
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null || !hud.get()) {
				return;
			}
			List<String> lines = cachedLines;
			if (lines.isEmpty()) {
				return;
			}
			int x = graphics.guiWidth() - 170;
			int y = 200;
			int h = 14 + lines.size() * 10;
			Ctx.fill(graphics, x, y, x + 162, y + h, 0xB0101016);
			Ctx.outline(graphics, x, y, 162, h, 0xFFFF3344);
			Ctx.drawText(graphics, "Enemies", x + 4, y + 3, 0xFFFF3344);
			int lineY = y + 15;
			for (String text : lines) {
				Ctx.drawText(graphics, text, x + 4, lineY, 0xFFCCCCCC);
				lineY += 10;
			}
		}
	}

	// =============================================================================
	// 66. Waypoints
	// =============================================================================
	public static final class Waypoints extends Module {
		private final Setting.TextSetting name = text("Name", "home");
		private final Setting.BoolSetting addOnEnable = bool("Add At Player On Enable", false);
		private final Setting.BoolSetting showMarkers = bool("Show Markers", true);
		private final Setting.BoolSetting showList = bool("Show List", true);
		private final Setting.DoubleSetting range = dbl("Range", 512.0, 16.0, 4096.0, 16.0);

		public Waypoints() {
			super("Waypoints", "Persistent world waypoints (also manageable via .waypoint chat commands) with through-wall markers.", Category.UTILITY);
		}

		@Override
		public void onEnable() {
			if (!addOnEnable.get()) {
				return;
			}
			addOnEnable.set(false);
			Minecraft mc = mc();
			if (mc == null || mc.player == null) {
				return;
			}
			String dim = "";
			try {
				dim = mc.level.dimension().identifier().toString();
			} catch (Throwable ignored) {
			}
			String wpName = name.get().isBlank() ? "waypoint" : name.get().trim();
			PlayerData.waypoints.add(new PlayerData.Waypoint(wpName, mc.player.getX(), mc.player.getY(), mc.player.getZ(), dim, Theme.accent()));
			Notifications.push("Waypoint '" + wpName + "' added");
			ModuleManager manager = PrestigeCore.manager();
			if (manager != null) {
				ConfigManager.save(manager);
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null) {
				return;
			}
			String dim = "";
			try {
				dim = mc.level.dimension().identifier().toString();
			} catch (Throwable ignored) {
			}
			List<PlayerData.Waypoint> visible = new ArrayList<>();
			for (PlayerData.Waypoint w : PlayerData.waypoints) {
				if (!w.dimension().isEmpty() && !w.dimension().equals(dim)) {
					continue; // coordinates are meaningless in another dimension
				}
				double d = mc.player.position().distanceTo(new Vec3(w.x(), w.y(), w.z()));
				if (d <= range.get()) {
					visible.add(w);
				}
			}
			if (showMarkers.get()) {
				for (PlayerData.Waypoint w : visible) {
					var proj = project(mc, graphics, new Vec3(w.x(), w.y() + 1, w.z()));
					if (proj.visible()) {
						drawMarker(graphics, proj.x(), proj.y(), 5, w.color());
						String label = w.name();
						drawText(graphics, label, (int) proj.x() + 6, (int) proj.y() - 3, withAlpha(w.color(), 240));
					}
				}
			}
			if (showList.get() && !visible.isEmpty()) {
				int x = 8;
				int y = 250;
				int h = 14 + visible.size() * 10;
				Ctx.fill(graphics, x, y, x + 180, y + h, 0xB0101016);
				Ctx.drawText(graphics, "Waypoints", x + 4, y + 3, Theme.accent());
				int line = y + 15;
				for (PlayerData.Waypoint w : visible) {
					double d = mc.player.position().distanceTo(new Vec3(w.x(), w.y(), w.z()));
					Ctx.drawText(graphics, w.name() + "  " + formatDistance(d) + "m", x + 4, line, withAlpha(w.color(), 240));
					line += 10;
				}
			}
		}
	}

	// =============================================================================
	// 67. Coordinates HUD
	// =============================================================================
	public static final class CoordinatesHUD extends Module {
		private final Setting.BoolSetting chunkCoords = bool("Show Chunk Coordinates", true);
		private final Setting.BoolSetting netherCoords = bool("Show Nether-Scaled Coordinates", true);
		private final Setting.BoolSetting showBiome = bool("Show Biome", false);
		private final Setting.BoolSetting fractional = bool("Show Fractional Position", false);

		public CoordinatesHUD() {
			super("Coordinates HUD", "XYZ position with chunk coordinates and Nether-scaled (x/z / 8) conversion.", Category.UTILITY);
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null) {
				return;
			}
			List<String> lines = new ArrayList<>();
			int bx = mc.player.getBlockX();
			int by = mc.player.getBlockY();
			int bz = mc.player.getBlockZ();
			if (fractional.get()) {
				lines.add(String.format("XYZ: %.1f / %.1f / %.1f", mc.player.getX(), mc.player.getY(), mc.player.getZ()));
			} else {
				lines.add(String.format("XYZ: %d / %d / %d", bx, by, bz));
			}
			if (chunkCoords.get()) {
				lines.add(String.format("Chunk: %d, %d  (local %d, %d)", bx >> 4, bz >> 4, bx & 15, bz & 15));
			}
			if (netherCoords.get()) {
				lines.add(String.format("Nether: %d / %d", bx / 8, bz / 8));
			}
			if (showBiome.get()) {
				try {
					String path = mc.level.getBiome(mc.player.blockPosition()).unwrapKey()
							.map(k -> k.identifier().getPath()).orElse("unknown");
					lines.add("Biome: " + path);
				} catch (Throwable ignored) {
				}
			}
			int x = 8;
			int y = 8;
			Ctx.fill(graphics, x, y, x + 190, y + lines.size() * 10 + 4, 0xB0101016);
			int line = y + 3;
			for (String text : lines) {
				Ctx.drawText(graphics, text, x + 4, line, 0xFFCCCCCC);
				line += 10;
			}
		}
	}

	// =============================================================================
	// 68. Direction HUD
	// =============================================================================
	public static final class DirectionHUD extends Module {
		private final Setting.BoolSetting showDegrees = bool("Show Degrees", true);
		private final Setting.BoolSetting compassBar = bool("Show Compass Bar", true);
		private final Setting.BoolSetting showPitch = bool("Show Pitch", true);

		public DirectionHUD() {
			super("Direction HUD", "Compass heading (8-wind + degrees) with a scrolling cardinal strip and pitch readout.", Category.UTILITY);
		}

		private static final String[] WINDS = {"S", "SW", "W", "NW", "N", "NE", "E", "SE"};

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null) {
				return;
			}
			float yaw = ((mc.player.getYRot() % 360.0f) + 360.0f) % 360.0f;
			int idx = (int) Math.round(yaw / 45.0) % 8;
			String heading = WINDS[idx];
			if (showDegrees.get()) {
				heading += " " + Math.round(yaw) + "°";
			}
			int cx = graphics.guiWidth() / 2;
			int y = 22;
			String combined = showPitch.get()
					? heading + "  ·  pitch " + Math.round(mc.player.getXRot())
					: heading;
			Ctx.fill(graphics, cx - textWidth(combined) / 2 - 6, y - 3, cx + textWidth(combined) / 2 + 6, y + 11, 0xB0101016);
			Ctx.drawText(graphics, combined, cx - textWidth(combined) / 2, y, 0xFFFFFFFF);
			if (compassBar.get()) {
				int barY = y + 14;
				int half = 90;
				Ctx.fill(graphics, cx - half, barY, cx + half, barY + 1, 0xFF444455);
				for (int i = 0; i < 8; i++) {
					float windYaw = i * 45.0f;
					float rel = Ctx.wrapDegrees(windYaw - yaw);
					int px = cx + (int) (rel / 90.0 * half);
					if (px > cx - half && px < cx + half) {
						String label = WINDS[i];
						Ctx.drawText(graphics, label, px - textWidth(label) / 2, barY + 3, 0xFFAAAAAA);
					}
				}
				Ctx.fill(graphics, cx, barY - 2, cx + 1, barY + 3, Theme.accent());
			}
		}
	}

	// =============================================================================
	// 69. Potion HUD
	// =============================================================================
	public static final class PotionHUD extends Module {
		private final Setting.BoolSetting showDuration = bool("Show Duration", true);
		private final Setting.BoolSetting durationBars = bool("Duration Bars", true);
		private final Setting.BoolSetting showInfinite = bool("Show Infinite Effects", true);

		public PotionHUD() {
			super("Potion HUD", "Active status effects with amplifier levels and remaining-duration bars.", Category.UTILITY);
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null) {
				return;
			}
			var effects = activeEffects();
			if (effects.isEmpty()) {
				return;
			}
			int visibleRows = 0;
			for (var e : effects) {
				if (!(e.getDuration() < 0 && !showInfinite.get())) {
					visibleRows++;
				}
			}
			if (visibleRows == 0) {
				return;
			}
			int x = 8;
			int y = 86;
			int w = 170;
			int h = visibleRows * 12 + 8;
			Ctx.fill(graphics, x, y, x + w, y + h, 0xB0101016);
			int line = y + 4;
			for (var effect : effects) {
				String name = effectName(effect) + " " + roman(effect.getAmplifier() + 1);
				String right = "";
				int duration = effect.getDuration();
				if (duration < 0) {
					if (!showInfinite.get()) {
						continue;
					}
					right = "inf";
				} else if (showDuration.get()) {
					right = (duration / 20) + "s";
				}
				Ctx.drawText(graphics, name, x + 4, line, 0xFFFFFFFF);
				if (!right.isEmpty()) {
					Ctx.drawText(graphics, right, x + w - 4 - textWidth(right), line, 0xFFAAAAAA);
				}
				if (durationBars.get() && duration > 0) {
					float frac = Math.max(0, Math.min(1, duration / 2400.0f));
					Ctx.fill(graphics, x + 4, line + 9, x + w - 4, line + 10, 0xFF333340);
					Ctx.fill(graphics, x + 4, line + 9, x + 4 + (int) ((w - 8) * frac), line + 10, Theme.accent());
				}
				line += 12;
			}
		}

		static String roman(int level) {
			return switch (level) {
				case 1 -> "I";
				case 2 -> "II";
				case 3 -> "III";
				case 4 -> "IV";
				case 5 -> "V";
				default -> String.valueOf(level);
			};
		}
	}

	// =============================================================================
	// 70. Armor HUD
	// =============================================================================
	public static final class ArmorHUD extends Module {
		private final Setting.BoolSetting showTotal = bool("Show Total Points", true);
		private final Setting.BoolSetting showPieces = bool("Show Per-Piece Durability", true);

		public ArmorHUD() {
			super("Armor HUD", "Armour points readout with per-piece durability percentages.", Category.UTILITY);
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null) {
				return;
			}
			List<String> lines = new ArrayList<>();
			List<Integer> pcts = new ArrayList<>();
			if (showTotal.get()) {
				lines.add("Armor: " + mc.player.getArmorValue() + " pts");
				pcts.add(100);
			}
			if (showPieces.get()) {
				String[] labels = {"head", "chest", "legs", "boots"};
				for (int a = 0; a < 4; a++) {
					var s = menuStack(5 + a);
					if (!s.isEmpty()) {
						int pct = s.getMaxDamage() > 0
								? Math.round((1.0f - (float) s.getDamageValue() / s.getMaxDamage()) * 100)
								: 100;
						lines.add(labels[a] + " " + (s.getMaxDamage() > 0 ? pct + "%" : "—"));
						pcts.add(pct);
					}
				}
			}
			if (lines.isEmpty()) {
				return;
			}
			int x = 8;
			int y = 160;
			Ctx.fill(graphics, x, y, x + 150, y + lines.size() * 10 + 6, 0xB0101016);
			int line = y + 3;
			for (int i = 0; i < lines.size(); i++) {
				int pct = i < pcts.size() ? pcts.get(i) : 100;
				int color = pct <= 25 ? 0xFFFF4444 : pct <= 50 ? 0xFFFFAA22 : 0xFFCCCCCC;
				Ctx.drawText(graphics, textOf(lines, i), x + 4, line, color);
				line += 10;
			}
		}

		private static String textOf(List<String> lines, int i) {
			return lines.get(i);
		}
	}

	// =============================================================================
	// 71. FPS Display
	// =============================================================================
	public static final class FPSDisplay extends Module {
		private final Setting.BoolSetting showMs = bool("Show Frame Time", true);
		private final Setting.BoolSetting graph = bool("Show Mini Graph", true);

		private final java.util.Deque<Integer> history = new java.util.ArrayDeque<>();

		public FPSDisplay() {
			super("FPS Display", "Frame-rate readout with frame-time and a rolling FPS mini-graph.", Category.UTILITY);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!every(10, 0)) {
				return;
			}
			history.addLast(PlayerData.currentFps);
			while (history.size() > 40) {
				history.pollFirst();
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || graphics == null) {
				return;
			}
			String text = PlayerData.currentFps + " FPS" + (showMs.get() && PlayerData.currentFps > 0
					? "  (" + Math.round(1000.0 / PlayerData.currentFps) + "ms)" : "")
					+ (showMs.get() && PlayerData.avgTickMs > 0
					? "  tick " + String.format(java.util.Locale.ROOT, "%.1f", PlayerData.avgTickMs) + "ms" : "");
			int x = graphics.guiWidth() - textWidth(text) - 14;
			int y = 8;
			Ctx.fill(graphics, x - 4, y - 2, x + textWidth(text) + 4, y + 12, 0xB0101016);
			int color = PlayerData.currentFps >= 60 ? 0xFF44DD66 : PlayerData.currentFps >= 30 ? 0xFFFFAA22 : 0xFFFF4444;
			Ctx.drawText(graphics, text, x, y, color);
			if (graph.get() && !history.isEmpty()) {
				int gx = x;
				int gy = y + 16;
				int gw = 90;
				Ctx.fill(graphics, gx, gy, gx + gw, gy + 18, 0xB0101016);
				int i = 0;
				for (int fps : history) {
					int hgt = Math.max(1, Math.min(16, fps / 10));
					Ctx.fill(graphics, gx + i * 2, gy + 18 - hgt, gx + i * 2 + 1, gy + 18, Theme.accent());
					i++;
				}
			}
		}
	}

	// =============================================================================
	// 72. CPS Display
	// =============================================================================
	public static final class CPSDisplay extends Module {
		private final Setting.BoolSetting attack = bool("Show Attack CPS", true);
		private final Setting.BoolSetting use = bool("Show Use CPS", true);
		private final Setting.BoolSetting combined = bool("Show Combined", false);

		public CPSDisplay() {
			super("CPS Display", "Clicks-per-second counters for attacks and item uses (rolling 1s window).", Category.UTILITY);
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || graphics == null) {
				return;
			}
			List<String> lines = new ArrayList<>();
			if (attack.get()) {
				lines.add("ATK CPS: " + PlayerData.clicksPerSecond(true));
			}
			if (use.get()) {
				lines.add("USE CPS: " + PlayerData.clicksPerSecond(false));
			}
			if (combined.get()) {
				lines.add("TOTAL: " + (PlayerData.clicksPerSecond(true) + PlayerData.clicksPerSecond(false)));
			}
			if (lines.isEmpty()) {
				return;
			}
			int x = graphics.guiWidth() - 110;
			int y = 52;
			Ctx.fill(graphics, x, y, x + 102, y + lines.size() * 10 + 6, 0xB0101016);
			int line = y + 3;
			for (String text : lines) {
				Ctx.drawText(graphics, text, x + 4, line, 0xFFCCCCCC);
				line += 10;
			}
		}
	}

	// =============================================================================
	// 73. Ping Display
	// =============================================================================
	public static final class PingDisplay extends Module {
		private final Setting.BoolSetting showJitter = bool("Show Jitter", true);
		private final Setting.BoolSetting graph = bool("Show History Graph", true);
		private final Setting.IntSetting warnMs = int_("Warn Above Ms", 150, 30, 1000);

		public PingDisplay() {
			super("Ping Display", "Server latency readout with jitter and a rolling ping history graph.", Category.UTILITY);
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || graphics == null) {
				return;
			}
			int ping = PlayerData.currentPing;
			String text = ping < 0 ? "Ping: --" : "Ping: " + ping + "ms"
					+ (showJitter.get() ? "  (±" + PlayerData.latencyJitter() + ")" : "");
			int x = graphics.guiWidth() - textWidth(text) - 14;
			int y = 30;
			Ctx.fill(graphics, x - 4, y - 2, x + textWidth(text) + 4, y + 12, 0xB0101016);
			int color = ping < 0 ? 0xFFAAAAAA : ping <= warnMs.get() ? 0xFF44DD66 : 0xFFFF4444;
			Ctx.drawText(graphics, text, x, y, color);
			if (graph.get()) {
				var history = PlayerData.latencyHistory();
				if (!history.isEmpty()) {
					int gx = x;
					int gy = y + 16;
					Ctx.fill(graphics, gx, gy, gx + 90, gy + 18, 0xB0101016);
					int i = 0;
					for (int sample : history) {
						int hgt = Math.max(1, Math.min(16, sample / 15));
						Ctx.fill(graphics, gx + i, gy + 18 - hgt, gx + i + 1, gy + 18, color);
						i++;
						if (i >= 90) {
							break;
						}
					}
				}
			}
		}
	}

	// =============================================================================
	// 74. Server Information
	// =============================================================================
	public static final class ServerInformation extends Module {
		private final Setting.BoolSetting showAddress = bool("Show Address", true);
		private final Setting.BoolSetting showPlayers = bool("Show Player Count", true);
		private final Setting.BoolSetting showDimension = bool("Show Dimension", true);
		private final Setting.BoolSetting showPing = bool("Show Ping", true);

		public ServerInformation() {
			super("Server Information", "Connected server address, online player count, dimension and ping at a glance.", Category.UTILITY);
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null) {
				return;
			}
			List<String> lines = new ArrayList<>();
			if (showAddress.get()) {
				String address = "unknown";
				try {
					var connection = mc.getConnection();
					if (connection != null && connection.getConnection() != null) {
						address = String.valueOf(connection.getConnection().getRemoteAddress());
					}
				} catch (Throwable ignored) {
				}
				lines.add("Server: " + address);
			}
			if (showPlayers.get()) {
				int count = 0;
				for (Entity e : entities()) {
					if (e instanceof Player) {
						count++;
					}
				}
				lines.add("Players nearby: " + count);
			}
			if (showDimension.get()) {
				try {
					lines.add("Dimension: " + mc.level.dimension().identifier().getPath());
				} catch (Throwable ignored) {
				}
			}
			if (showPing.get()) {
				lines.add("Ping: " + (PlayerData.currentPing < 0 ? "--" : PlayerData.currentPing + "ms"));
			}
			int x = 8;
			int y = graphics.guiHeight() - 16 - lines.size() * 10;
			Ctx.fill(graphics, x, y, x + 220, y + lines.size() * 10 + 4, 0xB0101016);
			int line = y + 3;
			for (String text : lines) {
				Ctx.drawText(graphics, text, x + 4, line, 0xFFCCCCCC);
				line += 10;
			}
		}
	}

	// =============================================================================
	// 75. Session Statistics
	// =============================================================================
	public static final class SessionStatistics extends Module {
		private final Setting.BoolSetting showPanel = bool("Show Panel", true);
		private final Setting.BoolSetting detailed = bool("Detailed Counters", true);

		private final Map<java.util.UUID, Float> trackedHealth = new HashMap<>();
		private final java.util.Set<java.util.UUID> wasAlive = new java.util.HashSet<>();
		private long lastAttackCount;

		public SessionStatistics() {
			super("Session Statistics", "Session counters: playtime, distance, blocks placed/broken, damage, kills/deaths and jumps.", Category.UTILITY);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			java.util.Set<java.util.UUID> seenNow = new java.util.HashSet<>();
			for (Entity e : entitiesInRange(24)) {
				if (!(e instanceof LivingEntity living)) {
					continue;
				}
				seenNow.add(e.getUUID());
				boolean alive = living.isAlive() && living.getHealth() > 0;
				Float before = trackedHealth.put(e.getUUID(), living.getHealth());
				if (before != null && living.getHealth() < before - 0.01f) {
					PlayerData.totalDamageDealt += before - living.getHealth();
				}
				if (alive) {
					wasAlive.add(e.getUUID());
				}
			}
			if (tickCount % 200 == 0) {
				trackedHealth.keySet().retainAll(seenNow);
				wasAlive.retainAll(seenNow);
			}
			// Kill credit: Kill Aura's target disappearing while it was low-health.
			Entity auraTarget = CombatModules.KillAura.lastTarget;
			if (auraTarget != null && !auraTarget.isAlive()) {
				PlayerData.kills++;
				CombatModules.KillAura.lastTarget = null;
			}
			lastAttackCount = PlayerData.attacks;
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null || !showPanel.get()) {
				return;
			}
			long secs = PlayerData.sessionSeconds();
			List<String> lines = new ArrayList<>();
			lines.add(String.format("Session %02d:%02d:%02d", secs / 3600, (secs % 3600) / 60, secs % 60));
			lines.add("Distance: " + Math.round(PlayerData.distanceTravelled) + "m");
			if (detailed.get()) {
				lines.add("Blocks: +" + PlayerData.blocksPlaced + " / -" + PlayerData.blocksBroken);
				lines.add("Attacks: " + PlayerData.attacks + "  Uses: " + PlayerData.uses);
				lines.add("Dmg dealt ~" + Math.round(PlayerData.totalDamageDealt * 10) / 10.0
						+ "  taken " + Math.round(PlayerData.totalDamageTaken * 10) / 10.0);
				lines.add("K/D: " + PlayerData.kills + "/" + PlayerData.deaths + "  Jumps: " + PlayerData.jumps);
			}
			int x = graphics.guiWidth() - 180;
			int y = 120;
			int h = lines.size() * 10 + 6;
			Ctx.fill(graphics, x, y, x + 172, y + h, 0xB0101016);
			Ctx.outline(graphics, x, y, 172, h, Theme.accent());
			int line = y + 3;
			for (String text : lines) {
				Ctx.drawText(graphics, text, x + 4, line, 0xFFCCCCCC);
				line += 10;
			}
		}
	}
}
