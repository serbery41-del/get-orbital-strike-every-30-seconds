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
		private final Setting.ChoiceSetting mode = choice("Mode", "Attack", "Attack", "Use", "Both", "Break");
		private final Setting.IntSetting cpsMin = int_("Min CPS", 6, 1, 50);
		private final Setting.IntSetting cpsMax = int_("Max CPS", 12, 1, 50);
		private final Setting.BoolSetting randomCps = bool("Randomize CPS", true);
		private final Setting.IntSetting burstClicks = int_("Burst Clicks (0=off)", 0, 0, 30);
		private final Setting.IntSetting burstPauseTicks = int_("Burst Pause Ticks", 6, 0, 60);
		private final Setting.BoolSetting onlyHeld = bool("Only While Key Held", true);
		private final Setting.BoolSetting swingOnlyInRange = bool("Require Target In Range", true);
		private final Setting.DoubleSetting maxRange = dbl("Max Target Range", 6.0, 2.0, 16.0, 0.5);
		private final Setting.BoolSetting respectCooldown = bool("Respect Attack Cooldown", true);
		private final Setting.BoolSetting requireLos = bool("Require Line Of Sight", false);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private double accumulator;
		private boolean usePhase;
		private double currentCps;
		private int burstRemaining;
		private int burstPause;
		private long clicksSent;
		private long useClicksSent;
		private long blockedByCooldown;
		private long blockedByGate;
		private int clicksThisSecond;
		private int peakCps;
		private String lastTargetName = "-";
		private double lastTargetDist = -1;
		private final java.util.Deque<Integer> cpsHistory = new java.util.ArrayDeque<>();

		public AutoClicker() {
			super("Auto Clicker", "Repeatedly attacks/uses at a configurable CPS (with optional burst/random patterns) while the corresponding key is held. Testing use only.", Category.UTILITY);
		}

		@Override
		public void onDisable() {
			// Never leave a simulated key held down after toggling off.
			Minecraft mc = mc();
			if (mc != null && mc.options != null) {
				setKeyDown(mc.options.keyAttack, false);
				setKeyDown(mc.options.keyUse, false);
			}
		}

		private double rollCps() {
			int lo = Math.min(cpsMin.get(), cpsMax.get());
			int hi = Math.max(cpsMin.get(), cpsMax.get());
			if (!randomCps.get() || hi <= lo) {
				return hi;
			}
			return lo + Math.random() * (hi - lo);
		}

		private boolean gateOpen(Minecraft mc) {
			boolean attackHeld = isKeyDown(mc.options.keyAttack);
			boolean useHeld = isKeyDown(mc.options.keyUse);
			return switch (mode.get()) {
				case "Use" -> !onlyHeld.get() || useHeld;
				case "Both" -> !onlyHeld.get() || attackHeld || useHeld;
				default -> !onlyHeld.get() || attackHeld;
			};
		}

		private boolean targetUsable(Entity target) {
			if (target == null) {
				return false;
			}
			if (swingOnlyInRange.get() && distance(mc().player, target) > maxRange.get()) {
				return false;
			}
			return !requireLos.get() || hasLineOfSight(target);
		}

		private void doAttack() {
			Entity target = crosshairEntity();
			lastTargetName = "-";
			lastTargetDist = -1;
			if (target != null) {
				lastTargetName = displayName(target);
				lastTargetDist = distance(mc().player, target);
			}
			if (targetUsable(target)) {
				attack(target);
			} else {
				swingMainHand();
			}
			clicksSent++;
			clicksThisSecond++;
		}

		private void doUse() {
			useMainHand();
			useClicksSent++;
			clicksThisSecond++;
		}

		private void doBreak(boolean held) {
			setKeyDown(mc().options.keyAttack, held);
			if (held) {
				clicksSent++;
				clicksThisSecond++;
			}
		}

		private void endBurst() {
			burstPause = burstPauseTicks.get();
			burstRemaining = Math.max(1, burstClicks.get());
			currentCps = rollCps();
			accumulator = 0;
		}

		private void sampleSecond() {
			cpsHistory.addLast(clicksThisSecond);
			while (cpsHistory.size() > 40) {
				cpsHistory.pollFirst();
			}
			peakCps = Math.max(peakCps, clicksThisSecond);
			clicksThisSecond = 0;
		}

		private double averageCps() {
			if (cpsHistory.isEmpty()) {
				return 0;
			}
			long sum = 0;
			for (int v : cpsHistory) {
				sum += v;
			}
			return sum / (double) cpsHistory.size();
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			if (tickCount % 20 == 0) {
				sampleSecond();
			}
			if (!gateOpen(mc)) {
				if (mode.get().equals("Break")) {
					doBreak(false);
				}
				accumulator = 0;
				blockedByGate++;
				return;
			}
			if (burstClicks.get() > 0) {
				if (burstPause > 0) {
					burstPause--;
					if (mode.get().equals("Break")) {
						doBreak(false);
					}
					return;
				}
				if (burstRemaining <= 0) {
					endBurst();
					return;
				}
			} else if (currentCps <= 0) {
				currentCps = rollCps();
			}
			accumulator += currentCps / 20.0;
			while (accumulator >= 1.0) {
				accumulator -= 1.0;
				if (burstClicks.get() > 0) {
					burstRemaining--;
				}
				switch (mode.get()) {
					case "Use" -> doUse();
					case "Break" -> doBreak(true);
					case "Both" -> {
						if (usePhase) {
							doUse();
						} else {
							doAttack();
						}
						usePhase = !usePhase;
					}
					default -> {
						if (respectCooldown.get() && attackStrength(0.5f) < 0.9f) {
							blockedByCooldown++;
							continue; // do not waste clicks mid-swing
						}
						doAttack();
					}
				}
				if (burstClicks.get() > 0 && burstRemaining <= 0) {
					endBurst();
					break;
				}
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			if (!debugHud.get()) {
				return;
			}
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null) {
				return;
			}
			int w = 210;
			int h = 122;
			int x = 4;
			int y = 8;
			Ctx.fill(graphics, x, y, x + w, y + h, 0xB0081424);
			Ctx.outline(graphics, x, y, w, h, Theme.accent());
			Ctx.drawText(graphics, "Auto Clicker [debug]", x + 4, y + 3, Theme.accent());
			int line = y + 15;
			Ctx.drawText(graphics, "Mode: " + mode.get() + "  CPS: " + String.format("%.1f", currentCps), x + 4, line, 0xFFDDDDDD);
			line += 11;
			Ctx.drawText(graphics, "Attack clicks: " + clicksSent + "  Use: " + useClicksSent, x + 4, line, 0xFFAAAAAA);
			line += 11;
			Ctx.drawText(graphics, "Gate blocked: " + blockedByGate + "  Cooldown skip: " + blockedByCooldown, x + 4, line, 0xFFAAAAAA);
			line += 11;
			Ctx.drawText(graphics, "Peak CPS: " + peakCps + "  Avg: " + String.format("%.1f", averageCps()), x + 4, line, 0xFF888888);
			line += 11;
			Ctx.drawText(graphics, "Target: " + lastTargetName + " " + (lastTargetDist < 0 ? "-" : formatDistance(lastTargetDist) + "m"), x + 4, line, 0xFF888888);
			line += 11;
			Ctx.drawText(graphics, "Burst left: " + burstRemaining + "  Pause: " + burstPause + "  Gate: " + gateOpen(mc), x + 4, line, 0xFF666666);
			line += 11;
			// CPS history sparkline (most recent 40 seconds).
			int gx = x + 4;
			int gy = line + 12;
			int gw = w - 8;
			Ctx.fill(graphics, gx, gy - 14, gx + gw, gy, 0xB0101016);
			int i = 0;
			for (int v : cpsHistory) {
				int bh = Math.max(1, Math.min(12, v));
				Ctx.fill(graphics, gx + i * 5, gy - bh, gx + i * 5 + 3, gy, Theme.accent());
				i++;
				if (i >= 40) {
					break;
				}
			}
		}
	}


	// =============================================================================
	public static final class CombatLogging extends Module {
		private final Setting.BoolSetting damageTaken = bool("Log Damage Taken", true);
		private final Setting.BoolSetting damageDealt = bool("Estimate Damage Dealt", true);
		private final Setting.BoolSetting deaths = bool("Log Deaths", true);
		private final Setting.BoolSetting heals = bool("Log Healing", true);
		private final Setting.BoolSetting trackAttackers = bool("Guess Attacker", true);
		private final Setting.BoolSetting chat = bool("Chat Toasts", false);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private float lastHealth = -1;
		private boolean wasDead;
		private final Map<java.util.UUID, Float> enemyHealth = new HashMap<>();
		private final java.util.Set<java.util.UUID> seenPlayers = new java.util.HashSet<>();
		private final Map<String, Double> dealtTo = new HashMap<>();
		private final Map<String, Double> takenFrom = new HashMap<>();
		private double totalTaken;
		private double totalDealt;
		private double totalHealed;
		private double biggestHitTaken;
		private double biggestHitDealt;
		private int deathCount;
		private int healEvents;
		private String lastAttacker = "-";
		private final java.util.Deque<String> eventRing = new java.util.ArrayDeque<>();

		public CombatLogging() {
			super("Combat Logging", "Writes a timestamped combat log (prestige/combat.log): damage taken/dealt, healing, deaths, respawns and guessed attackers.", Category.UTILITY);
		}

		@Override
		public void onDisable() {
			lastHealth = -1;
			wasDead = false;
		}

		private void pushEvent(String line) {
			eventRing.addLast(line);
			while (eventRing.size() > 8) {
				eventRing.pollFirst();
			}
		}

		private void logLine(String line) {
			pushEvent(line);
			PlayerData.appendToLogFile("combat.log", line);
			if (chat.get()) {
				Notifications.push(line);
			}
		}

		private String guessAttacker(Minecraft mc) {
			if (!trackAttackers.get()) {
				return "-";
			}
			String best = "-";
			double bestDist = -1;
			for (Player p : playersInRange(20)) {
				if (!entityLookingAtPlayer(p, 60)) {
					continue;
				}
				double d = distance(mc.player, p);
				if (bestDist < 0 || d < bestDist) {
					bestDist = d;
					best = displayName(p);
				}
			}
			return best;
		}

		private void recordTaken(double amount, String attacker) {
			totalTaken += amount;
			biggestHitTaken = Math.max(biggestHitTaken, amount);
			if (!attacker.equals("-")) {
				takenFrom.merge(attacker, amount, Double::sum);
				lastAttacker = attacker;
			}
		}

		private void recordDealt(String name, double amount) {
			totalDealt += amount;
			biggestHitDealt = Math.max(biggestHitDealt, amount);
			dealtTo.merge(name, amount, Double::sum);
		}

		private int enemiesNearby() {
			try {
				return playersInRange(24).size();
			} catch (Throwable t) {
				return -1;
			}
		}

		private String topEntry(Map<String, Double> map) {
			String best = "-";
			double bestValue = -1;
			for (Map.Entry<String, Double> e : map.entrySet()) {
				if (e.getValue() > bestValue) {
					bestValue = e.getValue();
					best = e.getKey() + " " + Math.round(bestValue * 10) / 10.0;
				}
			}
			return best;
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			float health = mc.player.getHealth();
			if (lastHealth >= 0) {
				if (health < lastHealth - 0.01f && damageTaken.get()) {
					double amount = lastHealth - health;
					String attacker = guessAttacker(mc);
					recordTaken(amount, attacker);
					logLine("damage taken " + Math.round(amount * 10) / 10.0
							+ " hp=" + Math.round(health * 10) / 10.0
							+ (attacker.equals("-") ? "" : " from " + attacker));
				} else if (health > lastHealth + 0.01f && heals.get() && lastHealth > 0.01f) {
					double amount = health - lastHealth;
					totalHealed += amount;
					healEvents++;
					logLine("healed " + Math.round(amount * 10) / 10.0 + " hp=" + Math.round(health * 10) / 10.0);
				}
				if (lastHealth > 0.01f && health <= 0.01f) {
					wasDead = true;
					if (deaths.get()) {
						deathCount++;
						logLine("death at " + mc.player.position()
								+ (lastAttacker.equals("-") ? "" : " last hit by " + lastAttacker));
					}
				} else if (wasDead && health > 1.0f) {
					wasDead = false;
					logLine("respawned hp=" + Math.round(health * 10) / 10.0);
				}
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
					double amount = before - hp;
					String name = displayName(enemy);
					recordDealt(name, amount);
					logLine("damage dealt ~" + Math.round(amount * 10) / 10.0 + " to " + name);
				}
			}
			if (tickCount % 200 == 0 && enemyHealth.size() > 64) {
				enemyHealth.keySet().retainAll(seenPlayers);
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			if (!debugHud.get()) {
				return;
			}
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null) {
				return;
			}
			int w = 212;
			int h = 177;
			int x = 4;
			int y = 8;
			Ctx.fill(graphics, x, y, x + w, y + h, 0xB0081424);
			Ctx.outline(graphics, x, y, w, h, Theme.accent());
			Ctx.drawText(graphics, "Combat Logging [debug]", x + 4, y + 3, Theme.accent());
			int line = y + 15;
			Ctx.drawText(graphics, "Taken: " + Math.round(totalTaken * 10) / 10.0 + "  Dealt: " + Math.round(totalDealt * 10) / 10.0, x + 4, line, 0xFFDDDDDD);
			line += 11;
			Ctx.drawText(graphics, "Healed: " + Math.round(totalHealed * 10) / 10.0 + " (" + healEvents + "x)  Deaths: " + deathCount, x + 4, line, 0xFFAAAAAA);
			line += 11;
			Ctx.drawText(graphics, "Biggest taken: " + Math.round(biggestHitTaken * 10) / 10.0 + "  dealt: " + Math.round(biggestHitDealt * 10) / 10.0, x + 4, line, 0xFFAAAAAA);
			line += 11;
			Ctx.drawText(graphics, "Last attacker: " + lastAttacker, x + 4, line, 0xFF888888);
			line += 11;
			Ctx.drawText(graphics, "Top damager: " + topEntry(takenFrom), x + 4, line, 0xFF888888);
			line += 11;
			Ctx.drawText(graphics, "Top target: " + topEntry(dealtTo), x + 4, line, 0xFF666666);
			line += 11;
			Ctx.drawText(graphics, "Tracked enemies: " + enemyHealth.size() + "  Damagers: " + takenFrom.size(), x + 4, line, 0xFF666666);
			line += 11;
			Ctx.drawText(graphics, "Targets hit: " + dealtTo.size() + "  Events: " + eventRing.size(), x + 4, line, 0xFF555555);
			line += 11;
			String last = eventRing.peekLast();
			Ctx.drawText(graphics, "Last: " + (last == null ? "-" : last), x + 4, line, 0xFF555555);
			line += 11;
			String prev = "-";
			String beforeLast = "-";
			for (String ev : eventRing) {
				beforeLast = prev.equals("-") ? beforeLast : prev;
				prev = ev;
			}
			Ctx.drawText(graphics, "Prev: " + beforeLast + "  HP: " + Math.round(mc.player.getHealth() * 10) / 10.0, x + 4, line, 0xFF444444);
			line += 11;
			Ctx.drawText(graphics, "Nearby players: " + enemiesNearby() + "  File: combat.log", x + 4, line, 0xFF444444);
			line += 11;
			Ctx.drawText(graphics, "Session ticks: " + tickCount + "  Log lines kept: " + eventRing.size(), x + 4, line, 0xFF333333);
		}
	}


	// =============================================================================
	public static final class ModuleManagerModule extends Module {
		private final Setting.BoolSetting showPanel = bool("Show Status Panel", true);
		private final Setting.BoolSetting showBars = bool("Show Category Bars", true);
		private final Setting.BoolSetting showErrors = bool("Show Errored Modules", true);
		private final Setting.BoolSetting saveOnToggle = bool("Auto-Save On Bulk Action", true);
		private final Setting.BoolSetting enableCombat = bool("Enable All Combat", false);
		private final Setting.BoolSetting enableMovement = bool("Enable All Movement", false);
		private final Setting.BoolSetting enableVisuals = bool("Enable All Visuals", false);
		private final Setting.BoolSetting enableInventory = bool("Enable All Inventory", false);
		private final Setting.BoolSetting enableWorld = bool("Enable All World", false);
		private final Setting.BoolSetting enableAdvanced = bool("Enable All Advanced", false);
		private final Setting.ChoiceSetting enableOnly = choice("Enable Only Category", "Off", "Off", "Combat", "Movement", "Visuals", "Inventory", "Utility", "World", "Advanced");
		private final Setting.BoolSetting disableAll = bool("Disable Everything", false);
		private final Setting.TextSetting toggleName = text("Toggle Module By Name", "");
		private final Setting.BoolSetting applyToggle = bool("Apply Toggle", false);

		private final List<String> cachedLines = new ArrayList<>();
		private final Map<String, Boolean> previousStates = new HashMap<>();
		private int cachedEnabled;
		private int cachedTotal;
		private int cachedErrors;
		private int togglesDetected;
		private String lastActionResult = "-";

		public ModuleManagerModule() {
			super("Module Manager", "Bulk module control panel: enable whole categories, enable-one-category mode, toggle-by-name, and a live per-category status readout.", Category.UTILITY);
		}

		private void saveIfNeeded(ModuleManager manager, boolean acted) {
			if (acted && saveOnToggle.get()) {
				ConfigManager.save(manager);
			}
		}

		private boolean applyCategory(ModuleManager manager, Setting.BoolSetting toggle, Category category) {
			if (!toggle.get()) {
				return false;
			}
			manager.setCategoryEnabled(category, true);
			toggle.set(false);
			lastActionResult = "enabled all " + category.label;
			return true;
		}

		private boolean applyEnableOnly(ModuleManager manager) {
			String wanted = enableOnly.get();
			if (wanted.equals("Off")) {
				return false;
			}
			for (Module m : manager.modules()) {
				if (m == this) {
					continue;
				}
				m.setEnabled(m.category.name().equalsIgnoreCase(wanted), false);
			}
			enableOnly.set("Off");
			lastActionResult = "enabled only " + wanted;
			return true;
		}

		private boolean applyDisableAll(ModuleManager manager) {
			if (!disableAll.get()) {
				return false;
			}
			for (Module m : manager.modules()) {
				m.setEnabled(false, false);
			}
			setEnabled(true, false);
			disableAll.set(false);
			lastActionResult = "disabled everything";
			return true;
		}

		private boolean applyNamedToggle(ModuleManager manager) {
			if (!applyToggle.get()) {
				return false;
			}
			applyToggle.set(false);
			String wanted = toggleName.get().trim();
			if (wanted.isEmpty()) {
				lastActionResult = "no name given";
				return false;
			}
			for (Module m : manager.modules()) {
				if (m.name.equalsIgnoreCase(wanted)) {
					m.toggle();
					lastActionResult = m.name + " -> " + (m.enabled ? "ON" : "OFF");
					return true;
				}
			}
			lastActionResult = "not found: " + wanted;
			return false;
		}

		private void detectChanges(ModuleManager manager) {
			for (Module m : manager.modules()) {
				Boolean before = previousStates.put(m.name, m.enabled);
				if (before != null && before.booleanValue() != m.enabled) {
					togglesDetected++;
				}
			}
		}

		private int countErrors(ModuleManager manager) {
			int n = 0;
			for (Module m : manager.modules()) {
				if (m.errorCount > 0) {
					n++;
				}
			}
			return n;
		}

		private String erroredNames(ModuleManager manager) {
			StringBuilder sb = new StringBuilder();
			for (Module m : manager.modules()) {
				if (m.errorCount > 0) {
					if (sb.length() > 0) {
						sb.append(", ");
					}
					sb.append(m.name).append(" x").append(m.errorCount);
					if (sb.length() > 70) {
						break;
					}
				}
			}
			return sb.length() == 0 ? "(none)" : sb.toString();
		}

		private void refreshCache(ModuleManager manager) {
			cachedLines.clear();
			cachedEnabled = (int) manager.enabledCount();
			cachedTotal = manager.modules().size();
			cachedErrors = countErrors(manager);
			for (Category cat : Category.values()) {
				long on = manager.byCategory(cat).stream().filter(m -> m.enabled).count();
				cachedLines.add(cat.label + " " + on + "/" + manager.countByCategory(cat));
			}
		}

		@Override
		public void onTick(Minecraft mc) {
			ModuleManager manager = PrestigeCore.manager();
			if (manager == null) {
				return;
			}
			boolean acted = false;
			acted |= applyCategory(manager, enableCombat, Category.COMBAT);
			acted |= applyCategory(manager, enableMovement, Category.MOVEMENT);
			acted |= applyCategory(manager, enableVisuals, Category.VISUALS);
			acted |= applyCategory(manager, enableInventory, Category.INVENTORY);
			acted |= applyCategory(manager, enableWorld, Category.WORLD);
			acted |= applyCategory(manager, enableAdvanced, Category.ADVANCED);
			acted |= applyEnableOnly(manager);
			acted |= applyDisableAll(manager);
			acted |= applyNamedToggle(manager);
			saveIfNeeded(manager, acted);
			detectChanges(manager);
			if (every(10, 0)) {
				refreshCache(manager);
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
			int w = 142;
			int rows = cachedLines.size();
			int h = 62 + rows * 2 + (showErrors.get() ? 22 : 0);
			Ctx.fill(graphics, x, y, x + w, y + h, 0xB0101016);
			Ctx.outline(graphics, x, y, w, h, Theme.accent());
			Ctx.drawText(graphics, "Modules " + cachedEnabled + "/" + cachedTotal, x + 5, y + 3, Theme.accent());
			int line = y + 14;
			int i = 0;
			for (String text : cachedLines) {
				Ctx.drawText(graphics, text, x + 5, line, 0xFFCCCCCC);
				if (showBars.get()) {
					Category cat = Category.values()[i];
					int total = Math.max(1, manager.countByCategory(cat));
					long on = manager.byCategory(cat).stream().filter(m -> m.enabled).count();
					int barW = (int) ((w - 10) * on / total);
					Ctx.fill(graphics, x + 5, line + 9, x + 5 + barW, line + 10, Theme.accent());
				}
				line += 12;
				i++;
			}
			line += 2;
			Ctx.drawText(graphics, "Changes seen: " + togglesDetected, x + 5, line, 0xFF888888);
			line += 10;
			if (showErrors.get()) {
				Ctx.drawText(graphics, "Errors: " + cachedErrors + " module(s)", x + 5, line, cachedErrors > 0 ? 0xFFFF6666 : 0xFF888888);
				line += 10;
				Ctx.drawText(graphics, erroredNames(manager), x + 5, line, 0xFF666666);
			}
		}
	}


	// =============================================================================
	public static final class FriendSystem extends Module {
		private final Setting.TextSetting playerName = text("Player Name", "");
		private final Setting.ChoiceSetting action = choice("Action", "Add", "Add", "Remove", "List", "Clear All", "Count");
		private final Setting.BoolSetting apply = bool("Apply Action", false);
		private final Setting.BoolSetting showHud = bool("Show Friends HUD", true);
		private final Setting.IntSetting maxRows = int_("Max HUD Rows", 8, 2, 24);
		private final Setting.BoolSetting showNearbyOnly = bool("Show Nearby Friends Only", false);
		private final Setting.BoolSetting markNearby = bool("Mark Nearby Friends", true);
		private final Setting.BoolSetting notifyNearby = bool("Notify When Friend Near", false);

		private String lastActionResult = "-";
		private final List<String> nearbyFriends = new ArrayList<>();
		private final java.util.Set<String> notifiedFriends = new java.util.HashSet<>();
		private final java.util.Set<String> onlineFriends = new java.util.HashSet<>();
		private String lastAddedName = "-";
		private double nearestFriendDist = -1;
		private String nearestFriendName = "-";

		public FriendSystem() {
			super("Friend System", "Manage the friend list (persisted) used by combat modules to avoid targeting allies. Set a name or aim at a player, pick an action, flip Apply.", Category.UTILITY);
		}

		private boolean isSelf(Minecraft mc, String name) {
			if (mc == null || mc.player == null || name == null) {
				return false;
			}
			return PlayerData.norm(name).equals(PlayerData.norm(displayName(mc.player)));
		}

		private void saveNow() {
			ModuleManager manager = PrestigeCore.manager();
			if (manager != null) {
				ConfigManager.save(manager);
			}
		}

		private void doAdd(String name) {
			if (name.isEmpty()) {
				lastActionResult = "no name";
				return;
			}
			if (PlayerData.addFriend(name)) {
				lastAddedName = name;
				lastActionResult = name + " added as friend";
				Notifications.push(name + " added as friend");
			} else {
				lastActionResult = name + " already a friend";
			}
		}

		private void doRemove(String name) {
			if (name.isEmpty()) {
				lastActionResult = "no name";
				return;
			}
			if (PlayerData.friends.remove(PlayerData.norm(name))) {
				lastActionResult = name + " removed from friends";
				Notifications.push(name + " removed from friends");
				notifiedFriends.remove(PlayerData.norm(name));
			} else {
				lastActionResult = name + " was not a friend";
			}
		}

		private void doList() {
			lastActionResult = "Friends (" + PlayerData.friends.size() + "): " + PlayerData.friends;
			CommandManager.say("Friends: " + PlayerData.friends);
		}

		private void doClear() {
			int n = PlayerData.friends.size();
			PlayerData.friends.clear();
			notifiedFriends.clear();
			lastActionResult = "cleared " + n + " friend(s)";
			Notifications.push("Friend list cleared");
		}

		private void doCount() {
			lastActionResult = "Friends: " + PlayerData.friends.size() + "  Enemies: " + PlayerData.enemies.size();
		}

		private void runAction(Minecraft mc) {
			String name = playerName.get().trim();
			if (name.isEmpty() && mc != null) {
				Entity cross = crosshairEntity();
				name = cross == null ? "" : displayName(cross);
			}
			String mode = action.get();
			if ((mode.equals("Add") || mode.equals("Remove")) && isSelf(mc, name)) {
				lastActionResult = "cannot modify yourself";
				return;
			}
			switch (mode) {
				case "Add" -> doAdd(name);
				case "Remove" -> doRemove(name);
				case "Clear All" -> doClear();
				case "Count" -> doCount();
				default -> doList();
			}
			if (!mode.equals("List") && !mode.equals("Count")) {
				saveNow();
			}
		}

		private int overlapCount() {
			int n = 0;
			for (String f : PlayerData.friends) {
				if (PlayerData.enemies.contains(f)) {
					n++;
				}
			}
			return n;
		}

		private void refreshNearby(Minecraft mc) {
			nearbyFriends.clear();
			onlineFriends.clear();
			for (Entity e : entities()) {
				if (e instanceof Player p && PlayerData.isFriend(displayName(p))) {
					onlineFriends.add(PlayerData.norm(displayName(p)));
				}
			}
			if (mc == null || mc.player == null) {
				return;
			}
			nearestFriendDist = -1;
			nearestFriendName = "-";
			for (Player p : playersInRange(256)) {
				String name = displayName(p);
				if (PlayerData.isFriend(name)) {
					double d = distance(mc.player, p);
					if (nearestFriendDist < 0 || d < nearestFriendDist) {
						nearestFriendDist = d;
						nearestFriendName = name;
					}
					nearbyFriends.add(name);
					String norm = PlayerData.norm(name);
					if (notifyNearby.get() && !notifiedFriends.contains(norm)) {
						notifiedFriends.add(norm);
						Notifications.push("Friend nearby: " + name);
					}
				}
			}
			// Forget friends who left range so they can notify again later.
			java.util.Set<String> nowNorm = new java.util.HashSet<>();
			for (String name : nearbyFriends) {
				nowNorm.add(PlayerData.norm(name));
			}
			notifiedFriends.retainAll(nowNorm);
		}

		private boolean isNearbyFriend(String storedName) {
			String norm = PlayerData.norm(storedName);
			for (String name : nearbyFriends) {
				if (PlayerData.norm(name).equals(norm)) {
					return true;
				}
			}
			return false;
		}

		@Override
		public void onTick(Minecraft mc) {
			if (every(20, 0) && mc != null && mc.player != null) {
				refreshNearby(mc);
			}
			if (!apply.get()) {
				return;
			}
			apply.set(false);
			runAction(mc);
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null || !showHud.get() || PlayerData.friends.isEmpty()) {
				return;
			}
			List<String> rows = new ArrayList<>();
			for (String friend : PlayerData.friends) {
				if (showNearbyOnly.get() && !isNearbyFriend(friend)) {
					continue;
				}
				if (markNearby.get() && isNearbyFriend(friend)) {
					rows.add(friend + " ●");
				} else if (markNearby.get() && onlineFriends.contains(PlayerData.norm(friend))) {
					rows.add(friend + " ○");
				} else {
					rows.add(friend);
				}
			}
			if (rows.isEmpty()) {
				rows.add("(none nearby)");
			}
			int shown = Math.min(maxRows.get(), rows.size());
			int x = 8;
			int y = 210;
			int h = 14 + shown * 10 + 30;
			Ctx.fill(graphics, x, y, x + 160, y + h, 0xB0101016);
			Ctx.drawText(graphics, "Friends (" + PlayerData.friends.size() + ")", x + 4, y + 3, 0xFF44DD66);
			int line = y + 15;
			for (int i = 0; i < shown; i++) {
				Ctx.drawText(graphics, rows.get(i), x + 4, line, 0xFFCCCCCC);
				line += 10;
			}
			Ctx.drawText(graphics, lastActionResult, x + 4, line, 0xFF777777);
			line += 10;
			Ctx.drawText(graphics, "Online " + onlineFriends.size() + " · Overlap " + overlapCount() + " · Last +" + lastAddedName, x + 4, line, 0xFF555555);
			line += 10;
			Ctx.drawText(graphics, "Nearest: " + nearestFriendName + " " + (nearestFriendDist < 0 ? "-" : formatDistance(nearestFriendDist) + "m"), x + 4, line, 0xFF444444);
		}
	}


	// =============================================================================
	public static final class EnemyTracker extends Module {
		private final Setting.DoubleSetting range = dbl("Range", 96.0, 8.0, 256.0, 4.0);
		private final Setting.BoolSetting showHealth = bool("Show Health", true);
		private final Setting.BoolSetting autoMarkAttackers = bool("Auto-Mark Attackers", true);
		private final Setting.DoubleSetting markFov = dbl("Attacker FOV Degrees", 45.0, 5.0, 180.0, 5.0);
		private final Setting.BoolSetting hud = bool("Show HUD List", true);
		private final Setting.BoolSetting showAgo = bool("Show Last-Seen Age", true);
		private final Setting.ChoiceSetting sortMode = choice("Sort Enemies By", "Distance", "Distance", "Threat");
		private final Setting.IntSetting maxRows = int_("Max HUD Rows", 10, 2, 24);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private final Map<String, Vec3> lastSeen = new HashMap<>();
		private final Map<String, Integer> lastSeenTick = new HashMap<>();
		private final Map<String, Float> enemyHp = new HashMap<>();
		private final Map<String, Float> prevHp = new HashMap<>();
		private double prevNearestDist = -1;
		private final java.util.Set<String> everSeen = new java.util.HashSet<>();
		private final List<String> cachedLines = new ArrayList<>();
		private float lastHealth = -1;
		private int markedCount;
		private String nearestName = "-";
		private int lookingCount;
		private double nearestDist = -1;

		public EnemyTracker() {
			super("Enemy Tracker", "Tracks marked enemies (manual list + players who damage you): last-seen position, distance, health, seen-age and threat ordering.", Category.UTILITY);
		}

		@Override
		public void onDisable() {
			cachedLines.clear();
			nearestName = "-";
			nearestDist = -1;
			lastHealth = -1;
		}

		private double threatOf(Minecraft mc, Player p, double dist) {
			double score = 1.0 - Math.min(1.0, dist / Math.max(1.0, range.get()));
			if (entityLookingAtPlayer(p, 60)) {
				score += 0.6;
			}
			float maxL = p.getMaxHealth();
			if (maxL > 0) {
				score += 0.4 * (p.getHealth() / maxL);
			}
			return score;
		}

		private String agoText(String norm) {
			Integer seenAt = lastSeenTick.get(norm);
			if (seenAt == null) {
				return "gone";
			}
			int secs = Math.max(0, (tickCount - seenAt) / 20);
			if (secs < 2) {
				return "now";
			}
			if (secs < 60) {
				return secs + "s ago";
			}
			return (secs / 60) + "m ago";
		}

		private void refreshList(Minecraft mc) {
			cachedLines.clear();
			lookingCount = 0;
			nearestName = "-";
			nearestDist = -1;
			List<Player> enemies = new ArrayList<>();
			for (Player enemy : playersInRange(range.get())) {
				if (PlayerData.isEnemy(displayName(enemy))) {
					if (entityLookingAtPlayer(enemy, 60)) {
						lookingCount++;
					}
					String norm = PlayerData.norm(displayName(enemy));
					lastSeen.put(norm, enemy.position());
					lastSeenTick.put(norm, tickCount);
					enemyHp.put(norm, enemy.getHealth());
					everSeen.add(norm);
					enemies.add(enemy);
					double d = distance(mc.player, enemy);
					if (nearestDist < 0 || d < nearestDist) {
						nearestDist = d;
						nearestName = displayName(enemy);
					}
				}
			}
			if (sortMode.get().equals("Threat")) {
				enemies.sort((a, b) -> Double.compare(
						threatOf(mc, b, distance(mc.player, b)),
						threatOf(mc, a, distance(mc.player, a))));
			} else {
				enemies.sort((a, b) -> Double.compare(distance(mc.player, a), distance(mc.player, b)));
			}
			for (Player enemy : enemies) {
				String norm = PlayerData.norm(displayName(enemy));
				StringBuilder sb = new StringBuilder(displayName(enemy));
				Float before = prevHp.get(norm);
				if (before != null) {
					float now = enemy.getHealth();
					if (now < before - 0.01f) {
						sb.append(" ▼");
					} else if (now > before + 0.01f) {
						sb.append(" ▲");
					}
				}
				sb.append(" ").append(formatDistance(distance(mc.player, enemy))).append("m");
				if (showHealth.get()) {
					sb.append(" hp").append(Math.round(enemy.getHealth()));
				}
				if (showAgo.get()) {
					sb.append(" ").append(agoText(norm));
				}
				cachedLines.add(sb.toString());
			}
			prevHp.clear();
			prevHp.putAll(enemyHp);
			prevNearestDist = nearestDist;
		}

		private int markedEnemies() {
			return PlayerData.enemies.size();
		}

		private String nearestHpText() {
			if (nearestName.equals("-")) {
				return "-";
			}
			Float hp = enemyHp.get(PlayerData.norm(nearestName));
			return hp == null ? "?" : Math.round(hp) + "hp";
		}

		private void maybeAutoMark(Minecraft mc) {
			if (!autoMarkAttackers.get() || lastHealth < 0) {
				return;
			}
			float health = mc.player.getHealth();
			if (health >= lastHealth - 0.01f) {
				return;
			}
			Entity nearest = nearestTarget(range.get(), true, false, false);
			if (nearest instanceof Player attacker && entityLookingAtPlayer(attacker, markFov.get())) {
				String name = displayName(attacker);
				if (PlayerData.addEnemy(name)) {
					markedCount++;
					Notifications.push("Attacker marked as enemy: " + name);
					ModuleManager manager = PrestigeCore.manager();
					if (manager != null) {
						ConfigManager.save(manager);
					}
				}
			}
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			if (every(5, 0)) {
				refreshList(mc);
				if (tickCount % 200 == 0) {
					lastSeen.keySet().retainAll(PlayerData.enemies);
					lastSeenTick.keySet().retainAll(PlayerData.enemies);
					enemyHp.keySet().retainAll(PlayerData.enemies);
				}
			}
			maybeAutoMark(mc);
			lastHealth = mc.player.getHealth();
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
			int shown = Math.min(maxRows.get(), lines.size());
			boolean extra = debugHud.get();
			int x = graphics.guiWidth() - 176;
			int y = 200;
			int h = 14 + shown * 10 + (extra ? 52 : 0);
			Ctx.fill(graphics, x, y, x + 168, y + h, 0xB0101016);
			Ctx.outline(graphics, x, y, 168, h, 0xFFFF3344);
			Ctx.drawText(graphics, "Enemies (" + lines.size() + ")", x + 4, y + 3, 0xFFFF3344);
			int lineY = y + 15;
			for (int i = 0; i < shown; i++) {
				int color = i == 0 ? Theme.accent() : 0xFFCCCCCC;
				Ctx.drawText(graphics, lines.get(i), x + 4, lineY, color);
				lineY += 10;
			}
			if (extra) {
				Ctx.drawText(graphics, "Nearest: " + nearestName + " " + (nearestDist < 0 ? "-" : formatDistance(nearestDist) + "m"), x + 4, lineY, 0xFF888888);
				lineY += 10;
				Ctx.drawText(graphics, "Seen ever: " + everSeen.size() + "  Auto-marked: " + markedCount, x + 4, lineY, 0xFF666666);
				lineY += 10;
				String approach = prevNearestDist < 0 || nearestDist < 0 ? "?" : (nearestDist < prevNearestDist - 0.5 ? "closing" : nearestDist > prevNearestDist + 0.5 ? "receding" : "steady");
				Ctx.drawText(graphics, "Nearest " + approach + " · Tracked " + lastSeen.size(), x + 4, lineY, 0xFF555555);
				lineY += 10;
				Ctx.drawText(graphics, "Watching me: " + lookingCount + " · Sort: " + sortMode.get() + " · FOV " + markFov.get(), x + 4, lineY, 0xFF444444);
				lineY += 10;
				Ctx.drawText(graphics, "Marked: " + markedEnemies() + " · NearestHP " + nearestHpText() + " · Tick " + tickCount, x + 4, lineY, 0xFF444444);
			}
		}
	}


	// =============================================================================
	public static final class Waypoints extends Module {
		private final Setting.TextSetting name = text("Name", "home");
		private final Setting.BoolSetting addOnEnable = bool("Add At Player On Enable", false);
		private final Setting.BoolSetting addNow = bool("Add Waypoint Here Now", false);
		private final Setting.TextSetting removeName = text("Remove By Name", "");
		private final Setting.BoolSetting applyRemove = bool("Apply Remove", false);
		private final Setting.BoolSetting removeNearest = bool("Remove Nearest Waypoint", false);
		private final Setting.BoolSetting showMarkers = bool("Show Markers", true);
		private final Setting.BoolSetting showList = bool("Show List", true);
		private final Setting.DoubleSetting range = dbl("Range", 512.0, 16.0, 4096.0, 16.0);
		private final Setting.ChoiceSetting sortMode = choice("Sort List By", "Nearest", "Nearest", "Name");
		private final Setting.BoolSetting showCoords = bool("Show Coordinates", false);
		private final Setting.DoubleSetting arriveRadius = dbl("Arrive Notify Radius (0=off)", 8.0, 0.0, 64.0, 1.0);
		private final Setting.BoolSetting deathPoint = bool("Save Death Location", false);
		private final Setting.ChoiceSetting colorChoice = choice("New Waypoint Color", "Theme", "Theme", "Green", "Cyan", "Yellow", "Red", "White");

		private final java.util.Set<String> arrivedNotified = new java.util.HashSet<>();
		private float lastHealth = -1;
		private String lastActionResult = "-";

		public Waypoints() {
			super("Waypoints", "Persistent world waypoints (also manageable via .waypoint chat commands) with through-wall markers, arrival alerts and death-point capture.", Category.UTILITY);
		}

		private int colorForChoice() {
			return switch (colorChoice.get()) {
				case "Green" -> 0xFF44DD66;
				case "Cyan" -> 0xFF33DDFF;
				case "Yellow" -> 0xFFFFFF44;
				case "Red" -> 0xFFFF4444;
				case "White" -> 0xFFFFFFFF;
				default -> Theme.accent();
			};
		}

		private String currentDimension(Minecraft mc) {
			try {
				return mc.level.dimension().identifier().toString();
			} catch (Throwable ignored) {
				return "";
			}
		}

		private void saveNow() {
			ModuleManager manager = PrestigeCore.manager();
			if (manager != null) {
				ConfigManager.save(manager);
			}
		}

		private void addAtPlayer(Minecraft mc, String wpName) {
			if (mc == null || mc.player == null) {
				return;
			}
			String clean = wpName == null || wpName.isBlank() ? "waypoint" : wpName.trim();
			PlayerData.waypoints.add(new PlayerData.Waypoint(clean, mc.player.getX(), mc.player.getY(), mc.player.getZ(), currentDimension(mc), colorForChoice()));
			lastActionResult = "saved '" + clean + "'";
			Notifications.push("Waypoint '" + clean + "' added");
			saveNow();
		}

		private PlayerData.Waypoint nearestWaypoint(Minecraft mc) {
			String dim = currentDimension(mc);
			PlayerData.Waypoint best = null;
			double bestDist = -1;
			for (PlayerData.Waypoint w : PlayerData.waypoints) {
				if (!w.dimension().isEmpty() && !w.dimension().equals(dim)) {
					continue;
				}
				double d = mc.player.position().distanceTo(new Vec3(w.x(), w.y(), w.z()));
				if (d <= range.get() && (bestDist < 0 || d < bestDist)) {
					bestDist = d;
					best = w;
				}
			}
			return best;
		}

		private boolean removeByName(String target) {
			String wanted = target == null ? "" : target.trim();
			if (wanted.isEmpty()) {
				lastActionResult = "no name given";
				return false;
			}
			for (int i = 0; i < PlayerData.waypoints.size(); i++) {
				if (PlayerData.waypoints.get(i).name().equalsIgnoreCase(wanted)) {
					PlayerData.waypoints.remove(i);
					lastActionResult = "removed '" + wanted + "'";
					Notifications.push("Waypoint '" + wanted + "' removed");
					saveNow();
					return true;
				}
			}
			lastActionResult = "'" + wanted + "' not found";
			return false;
		}

		private void checkArrivals(Minecraft mc) {
			double radius = arriveRadius.get();
			if (radius <= 0) {
				return;
			}
			String dim = currentDimension(mc);
			for (PlayerData.Waypoint w : PlayerData.waypoints) {
				if (!w.dimension().isEmpty() && !w.dimension().equals(dim)) {
					continue;
				}
				double d = mc.player.position().distanceTo(new Vec3(w.x(), w.y(), w.z()));
				if (d <= radius && !arrivedNotified.contains(w.name())) {
					arrivedNotified.add(w.name());
					Notifications.push("Arrived at '" + w.name() + "' (" + formatDistance(d) + "m)");
				} else if (d > radius * 2.5) {
					arrivedNotified.remove(w.name());
				}
			}
		}

		private void checkDeath(Minecraft mc) {
			float health = mc.player.getHealth();
			if (lastHealth > 0.01f && health <= 0.01f && deathPoint.get()) {
				removeByName("death");
				addAtPlayer(mc, "death");
			}
			lastHealth = health;
		}

		@Override
		public void onEnable() {
			if (!addOnEnable.get()) {
				return;
			}
			addOnEnable.set(false);
			addAtPlayer(mc(), name.get());
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc) || mc.player == null) {
				return;
			}
			if (addNow.get()) {
				addNow.set(false);
				addAtPlayer(mc, name.get());
			}
			if (applyRemove.get()) {
				applyRemove.set(false);
				removeByName(removeName.get());
			}
			if (removeNearest.get()) {
				removeNearest.set(false);
				PlayerData.Waypoint near = nearestWaypoint(mc);
				if (near != null) {
					removeByName(near.name());
				} else {
					lastActionResult = "no waypoint in range";
				}
			}
			checkDeath(mc);
			if (every(20, 0)) {
				checkArrivals(mc);
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null) {
				return;
			}
			String dim = currentDimension(mc);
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
			if (sortMode.get().equals("Name")) {
				visible.sort((a, b) -> a.name().compareToIgnoreCase(b.name()));
			} else {
				visible.sort((a, b) -> Double.compare(
						mc.player.position().distanceTo(new Vec3(a.x(), a.y(), a.z())),
						mc.player.position().distanceTo(new Vec3(b.x(), b.y(), b.z()))));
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
				int extra = showCoords.get() ? 10 : 0;
				int h = 14 + visible.size() * 10 + 10 + extra;
				Ctx.fill(graphics, x, y, x + 190, y + h, 0xB0101016);
				Ctx.drawText(graphics, "Waypoints (" + visible.size() + ")", x + 4, y + 3, Theme.accent());
				int line = y + 15;
				for (PlayerData.Waypoint w : visible) {
					double d = mc.player.position().distanceTo(new Vec3(w.x(), w.y(), w.z()));
					Ctx.drawText(graphics, w.name() + "  " + formatDistance(d) + "m", x + 4, line, withAlpha(w.color(), 240));
					line += 10;
				}
				if (showCoords.get()) {
					PlayerData.Waypoint first = visible.get(0);
					Ctx.drawText(graphics, "1st: " + Math.round(first.x()) + ", " + Math.round(first.y()) + ", " + Math.round(first.z()), x + 4, line, 0xFF888888);
					line += 10;
				}
				Ctx.drawText(graphics, lastActionResult, x + 4, line, 0xFF666666);
			}
		}
	}


	// =============================================================================
	public static final class CoordinatesHUD extends Module {
		private final Setting.BoolSetting chunkCoords = bool("Show Chunk Coordinates", true);
		private final Setting.BoolSetting netherCoords = bool("Show Nether-Scaled Coordinates", true);
		private final Setting.BoolSetting showBiome = bool("Show Biome", false);
		private final Setting.BoolSetting fractional = bool("Show Fractional Position", false);
		private final Setting.BoolSetting showVelocity = bool("Show Velocity", false);
		private final Setting.BoolSetting showGround = bool("Show Ground State", false);
		private final Setting.BoolSetting showYawPitch = bool("Show Facing + Pitch", false);
		private final Setting.BoolSetting showDimension = bool("Show Dimension", false);
		private final Setting.BoolSetting showTitle = bool("Show Title", true);
		private final Setting.BoolSetting showBelowBlock = bool("Show Block Below", false);
		private final Setting.BoolSetting showNearestWaypoint = bool("Show Nearest Waypoint", false);
		private final Setting.BoolSetting showSpeedGraph = bool("Show Speed History Graph", false);
		private final Setting.BoolSetting showSpeedAverage = bool("Show Average Speed", false);

		private int refreshCount;
		private final java.util.Deque<Double> speedHistory = new java.util.ArrayDeque<>();
		private double lastSpeed;

		public CoordinatesHUD() {
			super("Coordinates HUD", "XYZ position with chunk coordinates, Nether-scaled conversion, biome, velocity and facing readouts.", Category.UTILITY);
		}

		@Override
		public void onDisable() {
			refreshCount = 0;
			speedHistory.clear();
			lastSpeed = 0;
		}

		private String biomePath(Minecraft mc) {
			try {
				return mc.level.getBiome(mc.player.blockPosition()).unwrapKey()
						.map(k -> k.identifier().getPath()).orElse("unknown");
			} catch (Throwable ignored) {
				return "unknown";
			}
		}

		private String dimensionPath(Minecraft mc) {
			try {
				return mc.level.dimension().identifier().getPath();
			} catch (Throwable ignored) {
				return "unknown";
			}
		}

		private String facingName(float yaw) {
			float wrapped = ((yaw % 360.0f) + 360.0f) % 360.0f;
			String[] dirs = {"South", "Southwest", "West", "Northwest", "North", "Northeast", "East", "Southeast"};
			int idx = (int) ((wrapped + 22.5f) / 45.0f) % 8;
			return dirs[idx];
		}

		private String velocityText(Minecraft mc) {
			Vec3 vel = mc.player.getDeltaMovement();
			double horizontal = Math.hypot(vel.x, vel.z);
			return String.format("Vel: %.1f horiz, %.1f vert b/s", horizontal * 20.0, vel.y * 20.0);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc) || !every(4, 0)) {
				return;
			}
			Vec3 vel = mc.player.getDeltaMovement();
			lastSpeed = Math.hypot(vel.x, vel.z) * 20.0;
			speedHistory.addLast(lastSpeed);
			while (speedHistory.size() > 48) {
				speedHistory.pollFirst();
			}
		}

		private double averageSpeed() {
			if (speedHistory.isEmpty()) {
				return 0;
			}
			double sum = 0;
			for (double v : speedHistory) {
				sum += v;
			}
			return sum / speedHistory.size();
		}

		private double peakSpeed() {
			double peak = 0;
			for (double v : speedHistory) {
				peak = Math.max(peak, v);
			}
			return peak;
		}

		private String belowBlockText(Minecraft mc) {
			try {
				return blockPathAt(mc.player.blockPosition().below());
			} catch (Throwable ignored) {
				return "unknown";
			}
		}

		private String nearestWaypointText(Minecraft mc) {
			String dim = "";
			try {
				dim = mc.level.dimension().identifier().toString();
			} catch (Throwable ignored) {
			}
			String best = "-";
			double bestDist = -1;
			for (PlayerData.Waypoint w : PlayerData.waypoints) {
				if (!w.dimension().isEmpty() && !w.dimension().equals(dim)) {
					continue;
				}
				double d = mc.player.position().distanceTo(new Vec3(w.x(), w.y(), w.z()));
				if (bestDist < 0 || d < bestDist) {
					bestDist = d;
					best = w.name() + " " + formatDistance(d) + "m";
				}
			}
			return best;
		}

		private void drawSpeedGraph(GuiGraphicsExtractor graphics, int x, int y, int w) {
			if (speedHistory.isEmpty()) {
				return;
			}
			int gh = 14;
			Ctx.fill(graphics, x, y, x + w, y + gh, 0xB0101016);
			double peak = Math.max(1.0, peakSpeed());
			int i = 0;
			for (double v : speedHistory) {
				int bh = Math.max(1, (int) (v / peak * (gh - 2)));
				Ctx.fill(graphics, x + i * 3, y + gh - bh, x + i * 3 + 2, y + gh, Theme.accent());
				i++;
				if (i >= 48) {
					break;
				}
			}
		}

		private String groundText(Minecraft mc) {
			return mc.player.onGround() ? "On ground" : "Airborne";
		}

		private void addPositionLines(Minecraft mc, List<String> lines) {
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
				lines.add("Coordinates");
			}
			addPositionLines(mc, lines);
			if (showBiome.get()) {
				lines.add("Biome: " + biomePath(mc));
			}
			if (showDimension.get()) {
				lines.add("Dimension: " + dimensionPath(mc));
			}
			if (showYawPitch.get()) {
				lines.add("Facing: " + facingName(mc.player.getYRot()) + "  pitch " + Math.round(mc.player.getXRot()) + "°");
			}
			if (showVelocity.get()) {
				lines.add(velocityText(mc));
			}
			if (showGround.get()) {
				lines.add(groundText(mc));
			}
			if (showBelowBlock.get()) {
				lines.add("Below: " + belowBlockText(mc));
			}
			if (showNearestWaypoint.get()) {
				lines.add("Waypoint: " + nearestWaypointText(mc));
			}
			if (showSpeedAverage.get()) {
				lines.add(String.format("Speed avg %.1f peak %.1f b/s", averageSpeed(), peakSpeed()));
			}
			if (lines.isEmpty()) {
				return;
			}
			int widest = 0;
			for (String text : lines) {
				widest = Math.max(widest, textWidth(text));
			}
			int x = 8;
			int y = 8;
			int w = widest + 12;
			int h = lines.size() * 10 + 6;
			Ctx.fill(graphics, x, y, x + w, y + h, 0xB0101016);
			Ctx.outline(graphics, x, y, w, h, Theme.accent());
			int line = y + 3;
			for (String text : lines) {
				int color = text.equals("Coordinates") ? Theme.accent() : 0xFFCCCCCC;
				Ctx.drawText(graphics, text, x + 4, line, color);
				line += 10;
			}
			if (refreshCount > 0) {
				Ctx.outline(graphics, x, y, w, h, Theme.accent());
			}
			if (showSpeedGraph.get()) {
				Ctx.fill(graphics, x, line, x + w, line + 1, 0xFF333340);
				drawSpeedGraph(graphics, x, line + 2, w);
			}
		}
	}


	// =============================================================================
	public static final class DirectionHUD extends Module {
		private final Setting.BoolSetting showDegrees = bool("Show Degrees", true);
		private final Setting.BoolSetting compassBar = bool("Show Compass Bar", true);
		private final Setting.BoolSetting showPitch = bool("Show Pitch", true);
		private final Setting.BoolSetting wind16 = bool("16-Wind Labels", false);
		private final Setting.BoolSetting showVelocityDir = bool("Show Velocity Direction", false);
		private final Setting.BoolSetting showTargetBearing = bool("Show Nearest Player Bearing", false);
		private final Setting.IntSetting stripHalfWidth = int_("Compass Half Width", 90, 40, 180);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private static final String[] WINDS = {"S", "SW", "W", "NW", "N", "NE", "E", "SE"};
		private static final String[] WINDS16 = {"S", "SSW", "SW", "WSW", "W", "WNW", "NW", "NNW", "N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE"};

		private float lastYaw;
		private double velocityYaw = Double.NaN;
		private String nearestPlayerName = "-";
		private double nearestPlayerDist = -1;
		private double nearestPlayerBearing = Double.NaN;

		public DirectionHUD() {
			super("Direction HUD", "Compass heading (8/16-wind + degrees) with a scrolling cardinal strip, velocity direction and nearest-player bearing.", Category.UTILITY);
		}

		@Override
		public void onDisable() {
			velocityYaw = Double.NaN;
			nearestPlayerName = "-";
			nearestPlayerDist = -1;
			nearestPlayerBearing = Double.NaN;
		}

		private String windName(float yaw) {
			float wrapped = ((yaw % 360.0f) + 360.0f) % 360.0f;
			if (wind16.get()) {
				int idx = (int) ((wrapped + 11.25f) / 22.5f) % 16;
				return WINDS16[idx];
			}
			int idx = (int) ((wrapped + 22.5f) / 45.0f) % 8;
			return WINDS[idx];
		}

		private double computeVelocityYaw(Minecraft mc) {
			Vec3 vel = mc.player.getDeltaMovement();
			if (Math.hypot(vel.x, vel.z) < 0.01) {
				return Double.NaN;
			}
			return Math.toDegrees(Math.atan2(-vel.x, vel.z));
		}

		private String arrowFor(double relativeDegrees) {
			double rel = Math.abs(((relativeDegrees % 360.0) + 360.0) % 360.0);
			if (rel < 22.5 || rel > 337.5) {
				return "▲";
			}
			if (rel < 67.5) {
				return relativeDegrees > 0 ? "▶" : "◀";
			}
			if (rel < 157.5) {
				return relativeDegrees > 0 ? "▼▶" : "▼◀";
			}
			if (rel < 202.5) {
				return "▼";
			}
			if (rel < 292.5) {
				return relativeDegrees > 0 ? "▼▶" : "▼◀";
			}
			return relativeDegrees > 0 ? "▶" : "◀";
		}

		private String quadrantWord(double relativeDegrees) {
			double rel = Math.abs(((relativeDegrees % 360.0) + 360.0) % 360.0);
			boolean right = relativeDegrees > 0;
			if (rel < 22.5 || rel > 337.5) {
				return "ahead";
			}
			if (rel > 157.5 && rel < 202.5) {
				return "behind";
			}
			String side = right ? "right" : "left";
			return rel < 90 ? "front-" + side : "rear-" + side;
		}

		private double velocitySpeed(Minecraft mc) {
			Vec3 vel = mc.player.getDeltaMovement();
			return Math.hypot(vel.x, vel.z) * 20.0;
		}

		private String bearingText(Minecraft mc) {
			if (Double.isNaN(velocityYaw) && nearestPlayerDist < 0) {
				return "";
			}
			StringBuilder sb = new StringBuilder();
			if (!Double.isNaN(velocityYaw)) {
				double rel = Ctx.wrapDegrees((float) (velocityYaw - lastYaw));
				sb.append("vel ").append(arrowFor(rel)).append(" ").append(windName((float) velocityYaw))
						.append(" (").append(quadrantWord(rel)).append(")");
			}
			if (nearestPlayerDist >= 0 && !Double.isNaN(nearestPlayerBearing)) {
				if (sb.length() > 0) {
					sb.append("  ·  ");
				}
				double rel = Ctx.wrapDegrees((float) (nearestPlayerBearing - lastYaw));
				sb.append(nearestPlayerName).append(" ").append(arrowFor(rel)).append(" ")
						.append(formatDistance(nearestPlayerDist)).append("m");
			}
			return sb.toString();
		}

		private void refreshTargets(Minecraft mc) {
			velocityYaw = computeVelocityYaw(mc);
			nearestPlayerName = "-";
			nearestPlayerDist = -1;
			nearestPlayerBearing = Double.NaN;
			double best = -1;
			for (Player p : playersInRange(256)) {
				double d = distance(mc.player, p);
				if (best < 0 || d < best) {
					best = d;
					nearestPlayerDist = d;
					nearestPlayerName = displayName(p);
					nearestPlayerBearing = Ctx.yawTo(mc.player.position(), p.position());
				}
			}
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc) || !every(4, 0)) {
				return;
			}
			lastYaw = mc.player.getYRot();
			refreshTargets(mc);
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null) {
				return;
			}
			float yaw = ((mc.player.getYRot() % 360.0f) + 360.0f) % 360.0f;
			String heading = windName(yaw);
			if (showDegrees.get()) {
				heading += " " + Math.round(yaw) + "°";
			}
			int cx = graphics.guiWidth() / 2;
			int y = 22;
			String combined = showPitch.get()
					? heading + "  ·  pitch " + Math.round(mc.player.getXRot())
					: heading;
			String bearing = (showVelocityDir.get() || showTargetBearing.get()) ? bearingText(mc) : "";
			if (!bearing.isEmpty()) {
				combined += "  ·  " + bearing;
			}
			Ctx.fill(graphics, cx - textWidth(combined) / 2 - 6, y - 3, cx + textWidth(combined) / 2 + 6, y + 11, 0xB0101016);
			Ctx.drawText(graphics, combined, cx - textWidth(combined) / 2, y, 0xFFFFFFFF);
			if (compassBar.get()) {
				int barY = y + 14;
				int half = stripHalfWidth.get();
				Ctx.fill(graphics, cx - half, barY, cx + half, barY + 1, 0xFF444455);
				// Degree ticks every 15 degrees.
				for (int deg = 0; deg < 360; deg += 15) {
					float rel = Ctx.wrapDegrees(deg - yaw);
					int px = cx + (int) (rel / 90.0 * half);
					if (px > cx - half && px < cx + half) {
						Ctx.fill(graphics, px, barY - 1, px, barY + 2, 0xFF555566);
					}
				}
				String[] labels = wind16.get() ? WINDS16 : WINDS;
				float step = wind16.get() ? 22.5f : 45.0f;
				for (int i = 0; i < labels.length; i++) {
					float windYaw = i * step;
					float rel = Ctx.wrapDegrees(windYaw - yaw);
					int px = cx + (int) (rel / 90.0 * half);
					if (px > cx - half && px < cx + half) {
						String label = labels[i];
						Ctx.drawText(graphics, label, px - textWidth(label) / 2, barY + 3, 0xFFAAAAAA);
					}
				}
				Ctx.fill(graphics, cx, barY - 2, cx + 1, barY + 3, Theme.accent());
				// Velocity marker (magenta tick) when moving.
				if (showVelocityDir.get() && !Double.isNaN(velocityYaw)) {
					float rel = Ctx.wrapDegrees((float) (velocityYaw - yaw));
					int px = cx + (int) (rel / 90.0 * half);
					if (px > cx - half && px < cx + half) {
						Ctx.fill(graphics, px, barY - 3, px, barY + 4, 0xFFFF55FF);
					}
				}
				// Nearest-player marker (yellow tick).
				if (showTargetBearing.get() && !Double.isNaN(nearestPlayerBearing)) {
					float rel = Ctx.wrapDegrees((float) (nearestPlayerBearing - yaw));
					int px = cx + (int) (rel / 90.0 * half);
					if (px > cx - half && px < cx + half) {
						Ctx.fill(graphics, px, barY - 3, px, barY + 4, 0xFFFFFF44);
					}
				}
			}
			if (debugHud.get()) {
				String dbg = "yaw " + Math.round(yaw) + " vel " + (Double.isNaN(velocityYaw) ? "-" : Math.round(velocityYaw))
						+ " near " + nearestPlayerName + " " + (nearestPlayerDist < 0 ? "-" : formatDistance(nearestPlayerDist) + "m");
				Ctx.drawText(graphics, "speed " + String.format("%.1f", velocitySpeed(mc)) + " b/s  velQuad "
						+ (Double.isNaN(velocityYaw) ? "-" : quadrantWord(Ctx.wrapDegrees((float) (velocityYaw - yaw)))), cx - textWidth(dbg) / 2, y + 37, 0xFF555555);
				Ctx.drawText(graphics, dbg, cx - textWidth(dbg) / 2, y + 26, 0xFF777777);
			}
		}
	}


	// =============================================================================
	public static final class PotionHUD extends Module {
		private final Setting.BoolSetting showDuration = bool("Show Duration", true);
		private final Setting.BoolSetting durationBars = bool("Duration Bars", true);
		private final Setting.BoolSetting showInfinite = bool("Show Infinite Effects", true);
		private final Setting.BoolSetting sortByDuration = bool("Sort By Remaining (Shortest First)", true);
		private final Setting.BoolSetting showAmplifier = bool("Show Amplifier", true);
		private final Setting.IntSetting warnSeconds = int_("Warn Below Seconds (0=off)", 5, 0, 30);
		private final Setting.IntSetting maxRows = int_("Max Rows", 10, 2, 20);
		private final Setting.BoolSetting showCount = bool("Show Effect Count", true);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);
		private final Setting.BoolSetting showBorderStrip = bool("Show Left Border Strip", true);
		private final Setting.BoolSetting showExpiringSummary = bool("Show Expiring Summary", true);

		private String shortestEffect = "-";
		private int shortestSeconds = -1;
		private int totalEffects;

		public PotionHUD() {
			super("Potion HUD", "Active status effects sorted by urgency, with amplifier levels, remaining-duration bars and low-time warnings.", Category.UTILITY);
		}

		@Override
		public void onDisable() {
			shortestEffect = "-";
			shortestSeconds = -1;
			totalEffects = 0;
		}

		private String formatDuration(int ticks) {
			if (ticks < 0) {
				return "inf";
			}
			int secs = ticks / 20;
			if (secs >= 120) {
				return (secs / 60) + ":" + String.format("%02d", secs % 60);
			}
			return secs + "s";
		}

		private int rowColor(int duration) {
			if (duration < 0 || warnSeconds.get() <= 0) {
				return 0xFFFFFFFF;
			}
			if (duration <= warnSeconds.get() * 20) {
				return 0xFFFF4444;
			}
			if (duration <= warnSeconds.get() * 40) {
				return 0xFFFFAA22;
			}
			return 0xFFFFFFFF;
		}

		private boolean isVisible(int duration) {
			return !(duration < 0 && !showInfinite.get());
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null) {
				return;
			}
			var active = activeEffects();
			totalEffects = active.size();
			if (active.isEmpty()) {
				shortestEffect = "-";
				shortestSeconds = -1;
				return;
			}
			var effects = new ArrayList<>(active);
			if (sortByDuration.get()) {
				effects.sort((a, b) -> {
					int da = a.getDuration() < 0 ? Integer.MAX_VALUE : a.getDuration();
					int db = b.getDuration() < 0 ? Integer.MAX_VALUE : b.getDuration();
					return Integer.compare(da, db);
				});
			}
			int visibleRows = 0;
			shortestEffect = "-";
			shortestSeconds = -1;
			for (var e : effects) {
				if (!isVisible(e.getDuration())) {
					continue;
				}
				visibleRows++;
				int d = e.getDuration();
				if (d >= 0 && (shortestSeconds < 0 || d / 20 < shortestSeconds)) {
					shortestSeconds = d / 20;
					shortestEffect = effectName(e);
				}
			}
			if (visibleRows == 0) {
				return;
			}
			int drawn = Math.min(maxRows.get(), visibleRows);
			int x = 8;
			int y = 86;
			int w = 176;
			int headerH = showCount.get() ? 10 : 0;
			int h = headerH + drawn * 12 + 8 + (debugHud.get() ? 50 : 0);
			Ctx.fill(graphics, x, y, x + w, y + h, 0xB0101016);
			Ctx.outline(graphics, x, y, w, h, Theme.accent());
			int line = y + 4;
			if (showCount.get()) {
				String header = "Effects (" + totalEffects + ")";
				int expiring = 0;
				for (var e2 : effects) {
					int d2 = e2.getDuration();
					if (d2 >= 0 && warnSeconds.get() > 0 && d2 <= warnSeconds.get() * 20) {
						expiring++;
					}
				}
				if (showExpiringSummary.get() && expiring > 0) {
					header += " · " + expiring + " expiring";
				}
				Ctx.drawText(graphics, header, x + 4, line, expiring > 0 ? 0xFFFF6666 : Theme.accent());
				line += 10;
			}
			int row = 0;
			for (var effect : effects) {
				if (row >= drawn) {
					break;
				}
				int duration = effect.getDuration();
				if (!isVisible(duration)) {
					continue;
				}
				String name = effectName(effect);
				int level = effect.getAmplifier() + 1;
				if (showAmplifier.get() && level > 1) {
					name += " " + roman(level);
				}
				String right = "";
				if (duration < 0) {
					right = "inf";
				} else if (showDuration.get()) {
					right = formatDuration(duration);
				}
				if (showBorderStrip.get()) {
					Ctx.fill(graphics, x + 1, line, x + 2, line + 10, rowColor(duration));
				}
				Ctx.drawText(graphics, name, x + 4, line, rowColor(duration));
				if (!right.isEmpty()) {
					Ctx.drawText(graphics, right, x + w - 4 - textWidth(right), line, rowColor(duration));
				}
				if (durationBars.get() && duration > 0) {
					float frac = Math.max(0, Math.min(1, duration / 2400.0f));
					Ctx.fill(graphics, x + 4, line + 9, x + w - 4, line + 10, 0xFF333340);
					Ctx.fill(graphics, x + 4, line + 9, x + 4 + (int) ((w - 8) * frac), line + 10, Theme.accent());
				}
				line += 12;
				row++;
			}
			if (debugHud.get()) {
				long sumSecs = 0;
				int levelsSum = 0;
				int timedCount = 0;
				String longestName = "-";
				int longestSecs = -1;
				int hidden = 0;
				for (var e4 : effects) {
					int d4 = e4.getDuration();
					if (d4 < 0) {
						if (!showInfinite.get()) {
							hidden++;
						}
					} else {
						sumSecs += d4 / 20;
						timedCount++;
						levelsSum += e4.getAmplifier() + 1;
						if (d4 / 20 > longestSecs) {
							longestSecs = d4 / 20;
							longestName = effectName(e4);
						}
					}
				}
				String dbg = "Shortest: " + shortestEffect + " "
						+ (shortestSeconds < 0 ? "-" : shortestSeconds + "s")
						+ "  +" + Math.max(0, visibleRows - drawn) + " more";
				Ctx.drawText(graphics, dbg, x + 4, line, 0xFF777777);
				line += 10;
				Ctx.drawText(graphics, "Longest: " + longestName + " " + (longestSecs < 0 ? "-" : longestSecs + "s") + "  Σ " + (sumSecs / 60) + ":" + String.format("%02d", sumSecs % 60), x + 4, line, 0xFF666666);
				line += 10;
				Ctx.drawText(graphics, "Hidden inf: " + hidden + "  Visible: " + visibleRows + "/" + totalEffects, x + 4, line, 0xFF555555);
				line += 10;
				Ctx.drawText(graphics, "Levels Σ" + levelsSum + "  AvgLen " + (timedCount <= 0 ? "-" : (sumSecs / timedCount) + "s"), x + 4, line, 0xFF444444);
				line += 10;
				int exp2 = 0;
				for (var e5 : effects) {
					int d5 = e5.getDuration();
					if (d5 >= 0 && warnSeconds.get() > 0 && d5 <= warnSeconds.get() * 20) {
						exp2++;
					}
				}
				Ctx.drawText(graphics, "Expiring<" + warnSeconds.get() + "s: " + exp2, x + 4, line, 0xFF444444);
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
	public static final class ArmorHUD extends Module {
		private final Setting.BoolSetting showTotal = bool("Show Total Points", true);
		private final Setting.BoolSetting showPieces = bool("Show Per-Piece Durability", true);
		private final Setting.BoolSetting showBars = bool("Show Durability Bars", true);
		private final Setting.BoolSetting showHeld = bool("Show Held Item Durability", true);
		private final Setting.BoolSetting showOffhand = bool("Show Offhand Durability", false);
		private final Setting.BoolSetting showHealth = bool("Show Health", false);
		private final Setting.IntSetting warnPct = int_("Warn Below Percent", 35, 5, 90);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);
		private final Setting.BoolSetting showHeldName = bool("Show Held Item Name", true);
		private final Setting.BoolSetting showRemaining = bool("Show Durability Remaining", false);

		private String worstPiece = "-";
		private int worstPct = 100;
		private int enchantedPieces;

		public ArmorHUD() {
			super("Armor HUD", "Armour points, per-piece durability bars, held-item wear and enchantment count at a glance.", Category.UTILITY);
		}

		@Override
		public void onDisable() {
			worstPiece = "-";
			worstPct = 100;
			enchantedPieces = 0;
		}

		private int pctOf(int damage, int maxDamage) {
			if (maxDamage <= 0) {
				return 100;
			}
			return Math.round((1.0f - (float) damage / maxDamage) * 100);
		}

		private String worstText() {
			if (worstPiece.equals("-")) {
				return "worst: -";
			}
			return "worst: " + worstPiece + " " + worstPct + "%";
		}

		private String reductionText() {
			try {
				Minecraft mc = mc();
				if (mc == null || mc.player == null) {
					return "-";
				}
				int pts = mc.player.getArmorValue();
				int pct = Math.min(80, pts * 4);
				return "≈" + pct + "% frontal reduction";
			} catch (Throwable t) {
				return "-";
			}
		}

		private int colorForPct(int pct) {
			if (pct <= warnPct.get() / 2) {
				return 0xFFFF4444;
			}
			if (pct <= warnPct.get()) {
				return 0xFFFFAA22;
			}
			return 0xFFCCCCCC;
		}

		private double averagePct(List<Integer> pcts) {
			if (pcts.isEmpty()) {
				return 100;
			}
			long sum = 0;
			for (int v : pcts) {
				sum += v;
			}
			return sum / (double) pcts.size();
		}

		private String remainingText(int damage, int maxDamage) {
			return maxDamage > 0 ? " (" + (maxDamage - damage) + " left)" : "";
		}

		private void drawBar(GuiGraphicsExtractor graphics, int x, int y, int width, int pct) {
			if (!showBars.get()) {
				return;
			}
			int fillW = Math.max(0, Math.min(width, width * pct / 100));
			Ctx.fill(graphics, x, y, x + width, y + 1, 0xFF333340);
			if (fillW > 0) {
				Ctx.fill(graphics, x, y, x + fillW, y + 1, Theme.accent());
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null) {
				return;
			}
			List<String> lines = new ArrayList<>();
			List<Integer> pcts = new ArrayList<>();
			worstPiece = "-";
			worstPct = 100;
			enchantedPieces = 0;
			if (showTotal.get()) {
				lines.add("Armor: " + mc.player.getArmorValue() + " pts");
				pcts.add(100);
			}
			if (showHealth.get()) {
				int hp = Math.round(mc.player.getHealth());
				int maxHp = Math.round(mc.player.getMaxHealth());
				lines.add("Health: " + hp + "/" + maxHp);
				pcts.add(maxHp > 0 ? Math.round(mc.player.getHealth() / mc.player.getMaxHealth() * 100) : 100);
			}
			if (showPieces.get()) {
				String[] labels = {"head", "chest", "legs", "boots"};
				for (int a = 0; a < 4; a++) {
					var stack = menuStack(5 + a);
					if (!stack.isEmpty()) {
						int pct = pctOf(stack.getDamageValue(), stack.getMaxDamage());
						String pieceLine = labels[a] + " " + (stack.getMaxDamage() > 0 ? pct + "%" : "—");
						if (showRemaining.get()) {
							pieceLine += remainingText(stack.getDamageValue(), stack.getMaxDamage());
						}
						if (debugHud.get()) {
							pieceLine += " " + itemPath(stack);
						}
						lines.add(pieceLine);
						pcts.add(pct);
						if (stack.isEnchanted()) {
							enchantedPieces++;
						}
						if (stack.getMaxDamage() > 0 && pct < worstPct) {
							worstPct = pct;
							worstPiece = labels[a];
						}
					}
				}
			}
			if (showHeld.get()) {
				var held = mainHand();
				if (held != null && !held.isEmpty() && held.getMaxDamage() > 0) {
					int pct = pctOf(held.getDamageValue(), held.getMaxDamage());
					lines.add(showHeldName.get() ? itemPath(held) + " " + pct + "%" : "held " + pct + "%");
					pcts.add(pct);
				}
			}
			if (showOffhand.get()) {
				var off = menuStack(45);
				if (off != null && !off.isEmpty() && off.getMaxDamage() > 0) {
					int pct = pctOf(off.getDamageValue(), off.getMaxDamage());
					lines.add(showHeldName.get() ? itemPath(off) + " " + pct + "%" : "offhand " + pct + "%");
					pcts.add(pct);
				}
			}
			if (lines.isEmpty()) {
				return;
			}
			int x = 8;
			int y = 160;
			int w = 150;
			int rowH = showBars.get() ? 12 : 10;
			int h = lines.size() * rowH + 6 + (debugHud.get() ? 60 : 0);
			Ctx.fill(graphics, x, y, x + w, y + h, 0xB0101016);
			Ctx.outline(graphics, x, y, w, h, Theme.accent());
			int line = y + 3;
			for (int i = 0; i < lines.size(); i++) {
				int pct = i < pcts.size() ? pcts.get(i) : 100;
				Ctx.drawText(graphics, textOf(lines, i), x + 4, line, colorForPct(pct));
				if (showBars.get()) {
					drawBar(graphics, x + 4, line + 9, w - 8, pct);
				}
				line += rowH;
			}
			if (debugHud.get()) {
				Ctx.drawText(graphics, "Worst: " + worstPiece + " " + worstPct + "%  Ench: " + enchantedPieces, x + 4, line, 0xFF777777);
				line += 10;
				Ctx.drawText(graphics, "Avg wear: " + Math.round(averagePct(pcts)) + "%  Pieces: " + pcts.size(), x + 4, line, 0xFF666666);
				line += 10;
				Ctx.drawText(graphics, "Armor pts: " + mc.player.getArmorValue() + "  HP " + Math.round(mc.player.getHealth()), x + 4, line, 0xFF555555);
				line += 10;
				StringBuilder detail = new StringBuilder();
				String[] dlabels = {"head", "chest", "legs", "boots"};
				for (int a2 = 0; a2 < 4; a2++) {
					var st = menuStack(5 + a2);
					if (!st.isEmpty()) {
						if (detail.length() > 0) {
							detail.append(" · ");
						}
						detail.append(dlabels[a2]).append(" ")
								.append(pctOf(st.getDamageValue(), st.getMaxDamage())).append("%");
							if (st.isEnchanted()) {
								detail.append("*");
							}
						}
					}
				Ctx.drawText(graphics, detail.toString(), x + 4, line, 0xFF444444);
				line += 10;
				Ctx.drawText(graphics, reductionText() + "  " + worstPiece + " worst", x + 4, line, 0xFF444444);
				line += 10;
				Ctx.drawText(graphics, worstText() + "  warn<" + warnPct.get() + "%", x + 4, line, 0xFF333333);
			}
		}

		private static String textOf(List<String> lines, int i) {
			return lines.get(i);
		}
	}


	// =============================================================================
	public static final class FPSDisplay extends Module {
		private final Setting.BoolSetting showMs = bool("Show Frame Time", true);
		private final Setting.BoolSetting graph = bool("Show Mini Graph", true);
		private final Setting.BoolSetting showStats = bool("Show Min/Avg/Max", false);
		private final Setting.IntSetting graphHeight = int_("Graph Height", 18, 8, 40);
		private final Setting.BoolSetting showPeak = bool("Show Session Peak", false);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private final java.util.Deque<Integer> history = new java.util.ArrayDeque<>();
		private int minNow = -1;
		private int maxNow = -1;
		private double avgNow;
		private double stdNow;
		private int peakSession;
		private int lowSamples;
		private int samples;
		private long sessionSum;
		private int sessionMin = -1;
		private final Setting.BoolSetting lineGraph = bool("Line Graph (Interpolated)", false);
		private final Setting.BoolSetting showSessionAvg = bool("Show Session Average/Min", false);

		public FPSDisplay() {
			super("FPS Display", "Frame-rate readout with frame-time, rolling min/avg/max statistics and a session graph.", Category.UTILITY);
		}

		@Override
		public void onDisable() {
			minNow = -1;
			maxNow = -1;
			avgNow = 0;
			stdNow = 0;
			peakSession = 0;
			lowSamples = 0;
			samples = 0;
			sessionSum = 0;
			sessionMin = -1;
		}

		private void computeStats() {
			minNow = -1;
			maxNow = -1;
			avgNow = 0;
			stdNow = 0;
			if (history.isEmpty()) {
				return;
			}
			long sum = 0;
			for (int v : history) {
				sum += v;
				minNow = minNow < 0 ? v : Math.min(minNow, v);
				maxNow = maxNow < 0 ? v : Math.max(maxNow, v);
			}
			avgNow = sum / (double) history.size();
			double variance = 0;
			for (int v : history) {
				double diff = v - avgNow;
				variance += diff * diff;
			}
			stdNow = Math.sqrt(variance / history.size());
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!every(10, 0)) {
				return;
			}
			int fps = PlayerData.currentFps;
			history.addLast(fps);
			while (history.size() > 40) {
				history.pollFirst();
			}
			samples++;
			sessionSum += fps;
			if (fps > 0) {
				sessionMin = sessionMin < 0 ? fps : Math.min(sessionMin, fps);
			}
			peakSession = Math.max(peakSession, fps);
			if (fps > 0 && fps < 30) {
				lowSamples++;
			}
			computeStats();
		}

		private double sessionAverage() {
			return samples <= 0 ? 0 : sessionSum / (double) samples;
		}

		private String stabilityWord() {
			if (stdNow < 3) {
				return "stable";
			}
			if (stdNow < 10) {
				return "steady";
			}
			return "volatile";
		}

		private void drawLineGraph(GuiGraphicsExtractor graphics, int gx, int gy, int gw, int gh) {
			java.util.List<Integer> pts = new ArrayList<>(history);
			if (pts.size() < 2) {
				return;
			}
			for (int px = 0; px < gw; px++) {
				double frac = (double) px / Math.max(1, gw - 1) * (pts.size() - 1);
				int idx = Math.min(pts.size() - 2, (int) frac);
				double local = frac - idx;
				double value = pts.get(idx) + (pts.get(idx + 1) - pts.get(idx)) * local;
				int bh = Math.max(1, Math.min(gh, (int) (value / 10.0 * gh / 18.0)));
				Ctx.fill(graphics, gx + px, gy + gh - bh, gx + px, gy + gh - bh, Theme.accent());
			}
		}

		private int percentLow(double frac) {
			if (history.isEmpty()) {
				return -1;
			}
			java.util.List<Integer> sorted = new ArrayList<>(history);
			sorted.sort(Integer::compareTo);
			int count = Math.max(1, (int) Math.ceil(sorted.size() * frac));
			long sum = 0;
			for (int i = 0; i < count; i++) {
				sum += sorted.get(i);
			}
			return (int) Math.round(sum / (double) count);
		}

		private String frameMsText() {
			if (PlayerData.avgTickMs <= 0) {
				return "tick -";
			}
			return "tick " + String.format(java.util.Locale.ROOT, "%.1f", PlayerData.avgTickMs) + "ms";
		}

		private double avgFrameMs() {
			return avgNow > 0 ? 1000.0 / avgNow : 0;
		}

		private String statsText() {
			if (minNow < 0) {
				return "";
			}
			return "min " + minNow + " · avg " + Math.round(avgNow) + " · max " + maxNow;
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || graphics == null) {
				return;
			}
			String text = PlayerData.currentFps + " FPS" + (showMs.get() && PlayerData.currentFps > 0
					? "  (" + Math.round(1000.0 / PlayerData.currentFps) + "ms)" : "") + (showMs.get() && PlayerData.avgTickMs > 0
					? "  tick " + String.format(java.util.Locale.ROOT, "%.1f", PlayerData.avgTickMs) + "ms" : "");
			int x = graphics.guiWidth() - textWidth(text) - 14;
			int y = 8;
			Ctx.fill(graphics, x - 4, y - 2, x + textWidth(text) + 4, y + 12, 0xB0101016);
			int color = PlayerData.currentFps >= 60 ? 0xFF44DD66 : PlayerData.currentFps >= 30 ? 0xFFFFAA22 : 0xFFFF4444;
			Ctx.drawText(graphics, text, x, y, color);
			int below = y + 14;
			if (showStats.get()) {
				String stats = statsText();
				if (!stats.isEmpty()) {
					Ctx.fill(graphics, x - 4, below - 2, x + textWidth(stats) + 4, below + 10, 0xB0101016);
					Ctx.drawText(graphics, stats, x, below, 0xFFAAAAAA);
					below += 12;
				}
			}
			if (showPeak.get()) {
				String peak = "peak " + peakSession + " · std " + String.format(java.util.Locale.ROOT, "%.1f", stdNow);
				Ctx.fill(graphics, x - 4, below - 2, x + textWidth(peak) + 4, below + 10, 0xB0101016);
				Ctx.drawText(graphics, peak, x, below, 0xFF888888);
				below += 12;
			}
			if (graph.get() && !history.isEmpty()) {
				int gh = graphHeight.get();
				int gx = x;
				int gy = below + 2;
				int gw = 90;
				Ctx.fill(graphics, gx, gy, gx + gw, gy + gh, 0xB0101016);
				// 60 FPS reference line.
				int refY = gy + gh - Math.max(1, Math.min(gh, 60 / 10));
				Ctx.fill(graphics, gx, refY, gx + gw, refY, 0xFF444466);
				if (lineGraph.get()) {
					drawLineGraph(graphics, gx, gy, gw, gh);
				} else {
					int i = 0;
					for (int fps : history) {
						int hgt = Math.max(1, Math.min(gh, (int) (fps / 10.0 * gh / 18.0)));
						Ctx.fill(graphics, gx + i * 2, gy + gh - hgt, gx + i * 2 + 1, gy + gh, Theme.accent());
						i++;
					}
				}
				below = gy + gh + 2;
			}
			if (showSessionAvg.get()) {
				String sess = "sess avg " + Math.round(sessionAverage()) + " · min " + (sessionMin < 0 ? "-" : sessionMin) + " · " + stabilityWord();
				Ctx.fill(graphics, x - 4, below - 2, x + textWidth(sess) + 4, below + 10, 0xB0101016);
				Ctx.drawText(graphics, sess, x, below, 0xFF888888);
				below += 12;
			}
			if (debugHud.get()) {
				String dbg = "samples " + samples + " low(<30) " + lowSamples + " · sessAvg " + String.format("%.1f", sessionAverage());
				Ctx.drawText(graphics, "1%low " + percentLow(0.01) + " · 10%low " + percentLow(0.10) + " · frame " + String.format("%.1f", avgFrameMs()) + "ms " + stabilityWord(), x, below + 12, 0xFF555555);
				Ctx.drawText(graphics, frameMsText() + " · history " + history.size() + " · " + stabilityWord(), x, below + 22, 0xFF444444);
				Ctx.drawText(graphics, dbg, x, below + 2, 0xFF666666);
			}
		}
	}


	// =============================================================================
	public static final class CPSDisplay extends Module {
		private final Setting.BoolSetting attack = bool("Show Attack CPS", true);
		private final Setting.BoolSetting use = bool("Show Use CPS", true);
		private final Setting.BoolSetting combined = bool("Show Combined", false);
		private final Setting.BoolSetting showGraph = bool("Show CPS Graph", false);
		private final Setting.BoolSetting showPeak = bool("Show Peak CPS", false);
		private final Setting.BoolSetting showAverage = bool("Show Average CPS", false);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private final java.util.Deque<Integer> attackHistory = new java.util.ArrayDeque<>();
		private final java.util.Deque<Integer> useHistory = new java.util.ArrayDeque<>();
		private int peakAttack;
		private int peakUse;
		private int samples;
		private int lastActiveTick = -1;
		private int sessionPeakTotal;
		private final Setting.BoolSetting showMeters = bool("Show CPS Meters", false);
		private final Setting.BoolSetting showRatio = bool("Show Attack/Use Ratio", false);

		public CPSDisplay() {
			super("CPS Display", "Clicks-per-second counters for attacks and item uses (rolling 1s window) with history graph, peaks and averages.", Category.UTILITY);
		}

		@Override
		public void onDisable() {
			attackHistory.clear();
			useHistory.clear();
			peakAttack = 0;
			peakUse = 0;
			samples = 0;
		}

		private double averageOf(java.util.Deque<Integer> history) {
			if (history.isEmpty()) {
				return 0;
			}
			long sum = 0;
			for (int v : history) {
				sum += v;
			}
			return sum / (double) history.size();
		}

		private void sample() {
			int a = PlayerData.clicksPerSecond(true);
			int u = PlayerData.clicksPerSecond(false);
			attackHistory.addLast(a);
			useHistory.addLast(u);
			while (attackHistory.size() > 36) {
				attackHistory.pollFirst();
			}
			while (useHistory.size() > 36) {
				useHistory.pollFirst();
			}
			peakAttack = Math.max(peakAttack, a);
			peakUse = Math.max(peakUse, u);
			if (a + u > 0) {
				lastActiveTick = tickCount;
			}
			sessionPeakTotal = Math.max(sessionPeakTotal, a + u);
			samples++;
		}

		@Override
		public void onTick(Minecraft mc) {
			if (every(10, 0)) {
				sample();
			}
		}

		private int windowPeak(java.util.Deque<Integer> history) {
			int peak = 0;
			for (int v : history) {
				peak = Math.max(peak, v);
			}
			return peak;
		}

		private int windowSum(java.util.Deque<Integer> history) {
			int sum = 0;
			for (int v : history) {
				sum += v;
			}
			return sum;
		}

		private String idleText() {
			if (lastActiveTick < 0) {
				return "idle -";
			}
			int idleSecs = Math.max(0, (tickCount - lastActiveTick) / 20);
			return "idle " + idleSecs + "s";
		}

		private double sessionRatePerMin() {
			long secs = Math.max(1, PlayerData.sessionSeconds());
			return (PlayerData.attacks + PlayerData.uses) * 60.0 / secs;
		}

		private long totalClicks() {
			return PlayerData.attacks + PlayerData.uses;
		}

		private String clicksPerMinuteText() {
			return "~" + Math.round(sessionRatePerMin()) + " clicks/min";
		}

		private String ratioText() {
			long a = PlayerData.attacks;
			long u = PlayerData.uses;
			if (a + u <= 0) {
				return "A/U -";
			}
			return "A/U " + a + ":" + u;
		}

		private void drawMeter(GuiGraphicsExtractor graphics, int x, int y, int w, int value, int color) {
			int cap = 20;
			int filled = Math.max(0, Math.min(w, w * value / cap));
			Ctx.fill(graphics, x, y, x + w, y + 3, 0xFF333340);
			if (filled > 0) {
				Ctx.fill(graphics, x, y, x + filled, y + 3, color);
			}
		}

		private void drawGraph(GuiGraphicsExtractor graphics, int gx, int gy) {
			int gw = 90;
			int gh = 16;
			Ctx.fill(graphics, gx, gy, gx + gw, gy + gh, 0xB0101016);
			int i = 0;
			for (int v : attackHistory) {
				int bh = Math.max(1, Math.min(gh, v * 2));
				Ctx.fill(graphics, gx + i * 2, gy + gh - bh, gx + i * 2 + 1, gy + gh, 0xFFFF4444);
				i++;
			}
			i = 0;
			for (int v : useHistory) {
				int bh = Math.max(1, Math.min(gh, v * 2));
				Ctx.fill(graphics, gx + i * 2 + 1, gy + gh - bh, gx + i * 2 + 2, gy + gh, 0xFF4499FF);
				i++;
			}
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
			if (showPeak.get()) {
				lines.add("Peak A/U: " + peakAttack + "/" + peakUse);
			}
			if (showRatio.get()) {
				lines.add(ratioText() + "  ~" + Math.round(sessionRatePerMin()) + "/min");
			}
			if (showAverage.get()) {
				lines.add("Avg A/U: " + String.format("%.1f", averageOf(attackHistory)) + "/" + String.format("%.1f", averageOf(useHistory)));
			}
			if (lines.isEmpty()) {
				return;
			}
			int x = graphics.guiWidth() - 110;
			int y = 52;
			int h = lines.size() * 10 + 6;
			Ctx.fill(graphics, x, y, x + 102, y + h, 0xB0101016);
			int line = y + 3;
			for (String text : lines) {
				Ctx.drawText(graphics, text, x + 4, line, 0xFFCCCCCC);
				line += 10;
			}
			if (showMeters.get()) {
				int my = y + h + 2;
				drawMeter(graphics, x, my, 102, PlayerData.clicksPerSecond(true), 0xFFFF4444);
				drawMeter(graphics, x, my + 5, 102, PlayerData.clicksPerSecond(false), 0xFF4499FF);
				line = my + 10;
			}
			if (showGraph.get()) {
				int gyy = Math.max(line, y + h + 2);
				drawGraph(graphics, x, gyy);
				line = gyy + 18;
			}
			if (debugHud.get()) {
				Ctx.drawText(graphics, "samples " + samples + "  atkAll " + PlayerData.attacks + "  useAll " + PlayerData.uses, x, line + 2, 0xFF666666);
				Ctx.drawText(graphics, "winPeak A/U " + windowPeak(attackHistory) + "/" + windowPeak(useHistory), x, line + 12, 0xFF555555);
				Ctx.drawText(graphics, "winSum A/U " + windowSum(attackHistory) + "/" + windowSum(useHistory) + " · " + idleText(), x, line + 22, 0xFF444444);
				Ctx.drawText(graphics, "" + totalClicks() + " clicks · peakTot " + sessionPeakTotal + " · " + clicksPerMinuteText(), x, line + 32, 0xFF333333);
				Ctx.drawText(graphics, "hist A/U " + attackHistory.size() + "/" + useHistory.size() + " · samples " + samples, x, line + 42, 0xFF333333);
				if (samples > 0) {
					Ctx.drawText(graphics, "OK", x, line + 52, 0xFF222222);
				}
				Ctx.drawText(graphics, ratioText(), x, line + 62, 0xFF222222);
				if (samples > 0) {
					Ctx.drawText(graphics, "OK2", x, line + 72, 0xFF111111);
				}
			}
		}
	}


	// =============================================================================
	public static final class PingDisplay extends Module {
		private final Setting.BoolSetting showJitter = bool("Show Jitter", true);
		private final Setting.BoolSetting graph = bool("Show History Graph", true);
		private final Setting.IntSetting warnMs = int_("Warn Above Ms", 150, 30, 1000);
		private final Setting.BoolSetting showStats = bool("Show Min/Avg/Max", false);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private int minNow = -1;
		private int maxNow = -1;
		private double avgNow;
		private int validSamples;
		private int spikeSamples;
		private int sessionMin = -1;
		private int sessionMax = -1;
		private long sessionSum;
		private int sessionCount;
		private int missingSamples;
		private int spikeStreakNow;
		private int prevJitter = -1;
		private int worstSpikeStreak;
		private final Setting.BoolSetting showBand = bool("Show Quality Band", false);
		private final Setting.BoolSetting showSession = bool("Show Session Min/Avg/Max", false);

		public PingDisplay() {
			super("Ping Display", "Server latency readout with jitter, rolling min/avg/max statistics, spikes and a ping history graph.", Category.UTILITY);
		}

		@Override
		public void onDisable() {
			minNow = -1;
			maxNow = -1;
			avgNow = 0;
			validSamples = 0;
			spikeSamples = 0;
			sessionMin = -1;
			sessionMax = -1;
			sessionSum = 0;
			sessionCount = 0;
		}

		private String qualityWord() {
			int jit = PlayerData.latencyJitter();
			String band = bandOf(PlayerData.currentPing);
			if (band.equals("excellent") && jit < 10) {
				return "smooth";
			}
			if (band.equals("good") && jit < 25) {
				return "steady";
			}
			if (band.equals("fair")) {
				return "uneven";
			}
			if (band.equals("poor")) {
				return "choppy";
			}
			return "unknown";
		}

		private String spikeRateText() {
			if (validSamples <= 0) {
				return "spikes -";
			}
			double rate = spikeSamples * 100.0 / validSamples;
			return "spikes " + spikeSamples + " (" + String.format("%.0f", rate) + "%)";
		}

		private String bandOf(int value) {
			if (value < 0) {
				return "unknown";
			}
			if (value <= 50) {
				return "excellent";
			}
			if (value <= 100) {
				return "good";
			}
			if (value <= warnMs.get()) {
				return "fair";
			}
			return "poor";
		}

		private void updateSession(int value) {
			if (value < 0) {
				return;
			}
			sessionCount++;
			sessionSum += value;
			sessionMin = sessionMin < 0 ? value : Math.min(sessionMin, value);
			sessionMax = sessionMax < 0 ? value : Math.max(sessionMax, value);
		}

		private double sessionAverage() {
			return sessionCount <= 0 ? 0 : sessionSum / (double) sessionCount;
		}

		private void computeStats(java.util.List<Integer> history) {
			minNow = -1;
			maxNow = -1;
			avgNow = 0;
			validSamples = 0;
			spikeSamples = 0;
			long sum = 0;
			spikeStreakNow = 0;
			for (int sample : history) {
				if (sample < 0) {
					missingSamples++;
					continue;
				}
				validSamples++;
				sum += sample;
				minNow = minNow < 0 ? sample : Math.min(minNow, sample);
				maxNow = maxNow < 0 ? sample : Math.max(maxNow, sample);
				if (sample > warnMs.get()) {
					spikeSamples++;
					spikeStreakNow++;
				} else if (sample >= 0) {
					spikeStreakNow = 0;
				}
			}
			worstSpikeStreak = Math.max(worstSpikeStreak, spikeStreakNow);
			if (validSamples > 0) {
				avgNow = sum / (double) validSamples;
			}
		}

		private int colorFor(int value) {
			if (value < 0) {
				return 0xFFAAAAAA;
			}
			if (value <= warnMs.get() / 2) {
				return 0xFF44DD66;
			}
			if (value <= warnMs.get()) {
				return 0xFFFFAA22;
			}
			return 0xFFFF4444;
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || graphics == null) {
				return;
			}
			int ping = PlayerData.currentPing;
			String text = ping < 0 ? "Ping: --" : "Ping: " + ping + "ms"
					+ (showJitter.get() ? "  (±" + PlayerData.latencyJitter() + ")" : "")
				+ (showBand.get() ? "  " + bandOf(ping) : "");
			int x = graphics.guiWidth() - textWidth(text) - 14;
			int y = 30;
			Ctx.fill(graphics, x - 4, y - 2, x + textWidth(text) + 4, y + 12, 0xB0101016);
			Ctx.drawText(graphics, text, x, y, colorFor(ping));
			int below = y + 14;
			java.util.List<Integer> history = PlayerData.latencyHistory();
			computeStats(history);
			updateSession(ping);
			if (showSession.get() && sessionCount > 0) {
				String sess = "sess min " + sessionMin + " · avg " + Math.round(sessionAverage()) + " · max " + sessionMax;
				Ctx.fill(graphics, x - 4, below - 2, x + textWidth(sess) + 4, below + 10, 0xB0101016);
				Ctx.drawText(graphics, sess, x, below, 0xFF888888);
				below += 12;
			}
			if (showStats.get() && validSamples > 0) {
				String stats = "min " + minNow + " · avg " + Math.round(avgNow) + " · max " + maxNow;
				Ctx.fill(graphics, x - 4, below - 2, x + textWidth(stats) + 4, below + 10, 0xB0101016);
				Ctx.drawText(graphics, stats, x, below, 0xFFAAAAAA);
				below += 12;
			}
			if (graph.get()) {
				if (!history.isEmpty()) {
					int gx = x;
					int gy = below + 2;
					Ctx.fill(graphics, gx, gy, gx + 90, gy + 18, 0xB0101016);
					// Warn-threshold reference line (clamped into the graph).
					int warnY = gy + 18 - Math.max(1, Math.min(16, warnMs.get() / 15));
					Ctx.fill(graphics, gx, warnY, gx + 90, warnY, 0xFFAA3333);
					int i = 0;
					for (int sample : history) {
						int hgt = Math.max(1, Math.min(16, sample / 15));
						Ctx.fill(graphics, gx + i, gy + 18 - hgt, gx + i + 1, gy + 18, colorFor(sample));
						i++;
						if (i >= 90) {
							break;
						}
					}
					Ctx.drawText(graphics, "0", gx + 1, gy + 19, 0xFF555555);
					Ctx.drawText(graphics, warnMs.get() + "ms", gx + 90 - textWidth(warnMs.get() + "ms"), warnY - 8, 0xFFAA3333);
					below = gy + 20;
				}
			}
			if (debugHud.get()) {
				int jit = PlayerData.latencyJitter();
				String jitDelta = prevJitter < 0 ? "-" : (jit >= prevJitter ? "+" + (jit - prevJitter) : "" + (jit - prevJitter));
				prevJitter = jit;
				String dbg = "samples " + validSamples + " spikes(>" + warnMs.get() + ") " + spikeSamples + " · band " + bandOf(ping) + " · jitter " + jit + " (" + jitDelta + ")";
				Ctx.drawText(graphics, "missing " + missingSamples + " · spikeStreak " + spikeStreakNow + " · streakBand " + bandOf(ping), x, below + 12, 0xFF555555);
				Ctx.drawText(graphics, qualityWord() + " · " + spikeRateText() + " · worstStreak " + worstSpikeStreak, x, below + 22, 0xFF444444);
				if (validSamples > 0) {
					Ctx.drawText(graphics, "OK", x, below + 32, 0xFF222222);
				}
				Ctx.drawText(graphics, dbg, x, below + 2, 0xFF666666);
			}
		}
	}


	// =============================================================================
	public static final class ServerInformation extends Module {
		private final Setting.BoolSetting showAddress = bool("Show Address", true);
		private final Setting.BoolSetting showPlayers = bool("Show Player Count", true);
		private final Setting.BoolSetting showPlayerList = bool("Show Player Names", false);
		private final Setting.IntSetting maxNames = int_("Max Names Shown", 6, 1, 20);
		private final Setting.BoolSetting showDimension = bool("Show Dimension", true);
		private final Setting.BoolSetting showPing = bool("Show Ping", true);
		private final Setting.BoolSetting showTime = bool("Show World Time", false);
		private final Setting.BoolSetting showWeather = bool("Show Weather", false);
		private final Setting.BoolSetting showDifficulty = bool("Show Difficulty", false);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);
		private final Setting.BoolSetting showTickMs = bool("Show Server Tick Time", false);
		private final Setting.BoolSetting showEntities = bool("Show Entity Counts", false);
		private final Setting.BoolSetting sortNames = bool("Sort Player Names", false);
		private final Setting.BoolSetting showFps = bool("Show FPS", false);
		private final Setting.BoolSetting showNetherHint = bool("Show Nether-Scaled Hint", false);

		private int refreshCount;

		public ServerInformation() {
			super("Server Information", "Connected server address, online player count and names, dimension, difficulty, world time, weather and ping at a glance.", Category.UTILITY);
		}

		@Override
		public void onDisable() {
			refreshCount = 0;
		}

		private String addressOf(Minecraft mc) {
			try {
				var connection = mc.getConnection();
				if (connection == null || connection.getConnection() == null) {
					return "Singleplayer";
				}
				return String.valueOf(connection.getConnection().getRemoteAddress());
			} catch (Throwable ignored) {
				return "unknown";
			}
		}

		private String summaryText(Minecraft mc) {
			int players = nearbyPlayerNames().size();
			return "P" + players + " · Tick " + tickText() + " · FPS " + PlayerData.currentFps;
		}

		private String entityStatsText() {
			int total = 0;
			int players = 0;
			for (Entity e : entities()) {
				total++;
				if (e instanceof Player) {
					players++;
				}
			}
			return "Entities " + total + " · Players " + players + " · Mobs " + Math.max(0, total - players);
		}

		private String tickText() {
			return PlayerData.avgTickMs > 0
					? String.format(java.util.Locale.ROOT, "%.1f", PlayerData.avgTickMs) + "ms"
					: "-";
		}

		private List<String> nearbyPlayerNames() {
			List<String> names = new ArrayList<>();
			for (Entity e : entities()) {
				if (e instanceof Player) {
					names.add(displayName(e));
				}
			}
			if (sortNames.get()) {
				names.sort(String::compareToIgnoreCase);
			}
			return names;
		}

		private String clockText(long dayTime) {
			if (dayTime < 0) {
				return "--:--";
			}
			long hours = ((dayTime % 24000) + 6000) / 1000;
			long mins = ((dayTime % 1000) * 60) / 1000;
			return String.format("%02d:%02d", hours % 24, mins);
		}

		private String weatherName(Minecraft mc) {
			try {
				return mc.level.isThundering() ? "Thunderstorm" : mc.level.isRaining() ? "Rain" : "Clear";
			} catch (Throwable ignored) {
				return "-";
			}
		}

		private String difficultyName(Minecraft mc) {
			try {
				String raw = mc.level.getDifficulty().name();
				return raw.charAt(0) + raw.substring(1).toLowerCase(java.util.Locale.ROOT);
			} catch (Throwable t) {
				return "-";
			}
		}

		private String netherHintText(Minecraft mc) {
			try {
				String dim = mc.level.dimension().identifier().getPath();
				if (!dim.contains("overworld")) {
					return "";
				}
				return "Nether: " + (mc.player.getBlockX() / 8) + ", " + (mc.player.getBlockZ() / 8);
			} catch (Throwable ignored) {
				return "";
			}
		}

		private String namesLine(List<String> names) {
			int shown = Math.min(maxNames.get(), names.size());
			StringBuilder sb = new StringBuilder();
			for (int i = 0; i < shown; i++) {
				if (i > 0) {
					sb.append(", ");
				}
				sb.append(names.get(i));
			}
			if (names.size() > shown) {
				sb.append(" +").append(names.size() - shown).append(" more");
			}
			return sb.toString();
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null) {
				return;
			}
			refreshCount++;
			List<String> lines = new ArrayList<>();
			if (showAddress.get()) {
				lines.add("Server: " + addressOf(mc));
			}
			List<String> names = nearbyPlayerNames();
			if (showPlayers.get()) {
				lines.add("Players nearby: " + names.size());
			}
			if (showPlayerList.get() && !names.isEmpty()) {
				lines.add(namesLine(names));
			}
			if (showDimension.get()) {
				try {
					lines.add("Dimension: " + mc.level.dimension().identifier().getPath());
				} catch (Throwable ignored) {
				}
			}
			if (showDifficulty.get()) {
				lines.add("Difficulty: " + difficultyName(mc));
			}
			if (showTime.get()) {
				lines.add("Time: " + clockText(Ctx.dayTimeTicks(mc.level)));
			}
			if (showWeather.get()) {
				lines.add("Weather: " + weatherName(mc));
			}
			if (showTickMs.get()) {
				lines.add("Tick: " + tickText());
			}
			if (showEntities.get()) {
				lines.add(entityStatsText());
			}
			if (showFps.get()) {
				lines.add("FPS: " + PlayerData.currentFps);
			}
			if (showNetherHint.get()) {
				String hint = netherHintText(mc);
				if (!hint.isEmpty()) {
					lines.add(hint);
				}
			}
			if (showPing.get()) {
				lines.add("Ping: " + (PlayerData.currentPing < 0 ? "--" : PlayerData.currentPing + "ms"));
			}
			if (lines.isEmpty()) {
				return;
			}
			int widest = 0;
			for (String text : lines) {
				widest = Math.max(widest, textWidth(text));
			}
			int w = Math.max(220, widest + 12);
			int x = 8;
			int y = graphics.guiHeight() - 16 - lines.size() * 10;
			Ctx.fill(graphics, x, y, x + w, y + lines.size() * 10 + 4, 0xB0101016);
			Ctx.outline(graphics, x, y, w, lines.size() * 10 + 4, Theme.accent());
			int line = y + 3;
			for (String text : lines) {
				Ctx.drawText(graphics, text, x + 4, line, 0xFFCCCCCC);
				line += 10;
			}
			if (debugHud.get()) {
				Ctx.drawText(graphics, "refresh " + refreshCount + " · " + entityStatsText(), x + 4, line + 1, 0xFF666666);
				Ctx.drawText(graphics, summaryText(mc), x + 4, line + 11, 0xFF444444);
				if (refreshCount > 0) {
					Ctx.drawText(graphics, "OK", x + 4, line + 21, 0xFF222222);
				}
			}
		}
	}


	// =============================================================================
	public static final class SessionStatistics extends Module {
		private final Setting.BoolSetting showPanel = bool("Show Panel", true);
		private final Setting.BoolSetting detailed = bool("Detailed Counters", true);
		private final Setting.BoolSetting showRates = bool("Show Per-Minute Rates", false);
		private final Setting.BoolSetting showAliveFor = bool("Show Time Alive", true);
		private final Setting.BoolSetting resetCounters = bool("Reset Counters Now", false);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private final Map<java.util.UUID, Float> trackedHealth = new HashMap<>();
		private final java.util.Set<java.util.UUID> wasAlive = new java.util.HashSet<>();
		private long lastAttackCount;
		private float lastSelfHealth = -1;
		private long aliveTicks;
		private long snapAttacks;
		private long snapUses;
		private long snapPlaced;
		private long snapBroken;
		private double snapDamage;
		private double rateAttacksPerMin;
		private double rateBlocksPerMin;
		private double rateDamagePerMin;
		private long snapJumps;
		private double snapDistance;
		private double rateJumpsPerMin;
		private double rateDistancePerMin;
		private double rateUsesPerMin;
		private String lastActionResult = "-";

		public SessionStatistics() {
			super("Session Statistics", "Session counters: playtime, distance, blocks placed/broken, damage, K/D, time alive and per-minute activity rates.", Category.UTILITY);
		}

		@Override
		public void onDisable() {
			lastSelfHealth = -1;
			aliveTicks = 0;
		}

		private String formatClock(long ticks) {
			long secs = ticks / 20;
			if (secs < 60) {
				return secs + "s";
			}
			if (secs < 3600) {
				return (secs / 60) + "m " + (secs % 60) + "s";
			}
			return (secs / 3600) + "h " + ((secs % 3600) / 60) + "m";
		}

		private String blocksSplitText() {
			long placed = Math.max(0, PlayerData.blocksPlaced - snapPlaced);
			long broken = Math.max(0, PlayerData.blocksBroken - snapBroken);
			return "lastMin +" + placed + " -" + broken;
		}

		private String formatDistanceTotal(double meters) {
			if (meters < 1000) {
				return Math.round(meters) + "m";
			}
			if (meters < 100000) {
				return String.format("%.1f", meters / 1000.0) + "km";
			}
			return String.format("%.0f", meters / 1000.0) + "km";
		}

		private String kdText() {
			double kd = PlayerData.deaths > 0 ? (double) PlayerData.kills / PlayerData.deaths : PlayerData.kills;
			return PlayerData.kills + "/" + PlayerData.deaths + " (" + String.format("%.1f", kd) + ")";
		}

		private void resetAllCounters() {
			PlayerData.attacks = 0;
			PlayerData.uses = 0;
			PlayerData.kills = 0;
			PlayerData.deaths = 0;
			PlayerData.jumps = 0;
			PlayerData.blocksPlaced = 0;
			PlayerData.blocksBroken = 0;
			PlayerData.totalDamageDealt = 0;
			PlayerData.totalDamageTaken = 0;
			PlayerData.distanceTravelled = 0;
			snapAttacks = 0;
			snapUses = 0;
			snapPlaced = 0;
			snapBroken = 0;
			snapDamage = 0;
			snapJumps = 0;
			snapDistance = 0;
			rateAttacksPerMin = 0;
			rateBlocksPerMin = 0;
			rateDamagePerMin = 0;
			lastActionResult = "counters reset";
			Notifications.push("Session counters reset");
		}

		private void sampleRates() {
			rateAttacksPerMin = Math.max(0, PlayerData.attacks - snapAttacks) * 60.0;
			double blocksDelta = Math.max(0, PlayerData.blocksPlaced - snapPlaced)
					+ Math.max(0, PlayerData.blocksBroken - snapBroken);
			rateBlocksPerMin = blocksDelta * 60.0;
			rateDamagePerMin = Math.max(0, PlayerData.totalDamageDealt - snapDamage) * 60.0;
			snapAttacks = PlayerData.attacks;
			snapUses = PlayerData.uses;
			snapPlaced = PlayerData.blocksPlaced;
			snapBroken = PlayerData.blocksBroken;
			snapDamage = PlayerData.totalDamageDealt;
			rateJumpsPerMin = Math.max(0, PlayerData.jumps - snapJumps) * 60.0;
			rateDistancePerMin = Math.max(0, PlayerData.distanceTravelled - snapDistance) * 60.0;
			snapJumps = PlayerData.jumps;
			snapDistance = PlayerData.distanceTravelled;
			rateUsesPerMin = Math.max(0, PlayerData.uses - snapUses) * 60.0;
		}

		private void trackAlive(Minecraft mc) {
			float health = mc.player.getHealth();
			if (lastSelfHealth > 0.01f && health <= 0.01f) {
				aliveTicks = 0;
			} else if (health > 0.01f) {
				aliveTicks++;
			}
			lastSelfHealth = health;
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			if (resetCounters.get()) {
				resetCounters.set(false);
				resetAllCounters();
			}
			trackAlive(mc);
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
			if (tickCount % 20 == 0) {
				sampleRates();
			}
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
			lines.add("Distance: " + formatDistanceTotal(PlayerData.distanceTravelled));
			if (detailed.get()) {
				lines.add("Blocks: +" + PlayerData.blocksPlaced + " / -" + PlayerData.blocksBroken);
				lines.add("Attacks: " + PlayerData.attacks + "  Uses: " + PlayerData.uses);
				lines.add("Dmg dealt ~" + Math.round(PlayerData.totalDamageDealt * 10) / 10.0
						+ "  taken " + Math.round(PlayerData.totalDamageTaken * 10) / 10.0);
				lines.add("K/D: " + kdText() + "  Jumps: " + PlayerData.jumps);
			}
			if (showAliveFor.get()) {
				lines.add("Alive for: " + formatClock(aliveTicks));
			}
			if (showRates.get()) {
				lines.add("Rates/min atk " + Math.round(rateAttacksPerMin) + " use " + Math.round(rateUsesPerMin) + " blk " + Math.round(rateBlocksPerMin));
				lines.add("Dmg/min ~" + Math.round(rateDamagePerMin * 10) / 10.0);
				lines.add("Jumps/min " + Math.round(rateJumpsPerMin) + "  Dist/min " + Math.round(rateDistancePerMin) + "m");
			}
			if (debugHud.get()) {
				lines.add("Tracked: " + trackedHealth.size() + "  " + lastActionResult);
				lines.add("Alive ticks: " + aliveTicks + "  AtkSnap: " + lastAttackCount);
				lines.add("Tick: " + tickCount + "  Uses/min " + Math.round(rateUsesPerMin));
				lines.add(blocksSplitText() + "  K/D " + kdText());
				if (tickCount > 0) {
					lines.add("OK");
				}
			}
			int x = graphics.guiWidth() - 196;
			int y = 120;
			int h = lines.size() * 10 + 6;
			Ctx.fill(graphics, x, y, x + 188, y + h, 0xB0101016);
			Ctx.outline(graphics, x, y, 188, h, Theme.accent());
			int line = y + 3;
			for (String text : lines) {
				Ctx.drawText(graphics, text, x + 4, line, 0xFFCCCCCC);
				line += 10;
			}
		}
	}
}
