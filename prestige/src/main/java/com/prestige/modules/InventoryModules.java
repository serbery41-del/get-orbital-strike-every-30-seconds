package com.prestige.modules;

import static com.prestige.core.Ctx.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.BlockPos;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import com.prestige.core.Category;
import com.prestige.core.Ctx;
import com.prestige.core.Module;
import com.prestige.core.Notifications;
import com.prestige.core.PlayerData;
import com.prestige.core.Setting;
import com.prestige.core.Theme;

/**
 * Inventory modules 51–60. All manipulation goes through server-synced
 * container clicks on the player inventory menu (slots: 5–8 armour,
 * 9–35 main, 36–44 hotbar, 45 offhand).
 */
public final class InventoryModules {
	private InventoryModules() {
	}

	static int categoryRank(ItemStack s) {
		String p = itemPath(s);
		if (CombatModules.isSword(s) || CombatModules.isMace(s)) {
			return 0;
		}
		if (CombatModules.isAxe(s)) {
			return 1;
		}
		if (p.contains("pickaxe")) {
			return 2;
		}
		if (p.contains("shovel") || p.contains("hoe")) {
			return 3;
		}
		if (p.endsWith("_helmet") || p.endsWith("_chestplate") || p.endsWith("_leggings") || p.endsWith("_boots")) {
			return 4;
		}
		if (CombatModules.isTotem(s) || CombatModules.isShield(s)) {
			return 5;
		}
		if (isFood(s)) {
			return 6;
		}
		if (p.contains("potion")) {
			return 7;
		}
		if (p.contains("pearl") || p.contains("crystal") || p.contains("anchor")) {
			return 8;
		}
		return 9;
	}

	static boolean isToolPath(String path) {
		return path.endsWith("_sword") || path.endsWith("_axe") || path.contains("pickaxe")
				|| path.contains("shovel") || path.contains("hoe") || path.equals("mace")
				|| path.equals("bow") || path.equals("crossbow");
	}

	/** Best menu slot for a block type by its keyword (used by Auto Tool / Auto Mine). */
	static int bestToolSlotFor(String blockPath) {
		String needed;
		if (blockPath.contains("leaves")) {
			needed = "_sword"; // leaves break fastest with a sword (shears aside)
		} else if (blockPath.contains("log") || blockPath.contains("wood") || blockPath.contains("planks")
				|| blockPath.contains("pumpkin") || blockPath.contains("melon")) {
			needed = "_axe";
		} else if (blockPath.contains("dirt") || blockPath.contains("sand") || blockPath.contains("gravel")
				|| blockPath.contains("clay") || blockPath.contains("soul_sand") || blockPath.contains("snow")
				|| blockPath.contains("grass_block") || blockPath.contains("podzol")
				|| blockPath.contains("mycelium") || blockPath.contains("mud")) {
			needed = "shovel";
		} else {
			needed = "pickaxe";
		}
		final String want = needed;
		int best = -1;
		int bestScore = -1;
		for (int i = 5; i <= 45; i++) {
			ItemStack s = menuStack(i);
			if (s.isEmpty()) {
				continue;
			}
			String p = itemPath(s);
			if (!p.contains(want)) {
				continue;
			}
			int score = tierScore(p);
			if (score > bestScore) {
				bestScore = score;
				best = i;
			}
		}
		return best;
	}

	// =============================================================================
	// 51. Auto Inventory
	// =============================================================================
	public static final class AutoInventory extends Module {
		private final Setting.IntSetting interval = int_("Interval Ticks", 30, 5, 200);
		private final Setting.BoolSetting consolidate = bool("Consolidate Stacks", true);
		private final Setting.BoolSetting fillHotbar = bool("Fill Empty Hotbar Slots", true);
		private final Setting.BoolSetting parkJunk = bool("Park Junk In Corner Slot", false);
		private final Setting.TextSetting junkKeywords = text("Junk Keywords (comma separated)", "dirt,cobblestone,gravel,sand");
		private final Setting.BoolSetting onlyWhenSafe = bool("Pause Near Enemies", false);
		private final Setting.DoubleSetting enemyRange = dbl("Enemy Range", 12.0, 4.0, 32.0, 1.0);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private long merges;
		private long fills;
		private long parks;
		private String lastAction = "-";
		private int lastEmptyHotbar;
		private int lastPartialStacks;
		private long itemsMoved;

		public AutoInventory() {
			super("Auto Inventory", "Housekeeping: consolidates partial stacks and fills empty hotbar slots with useful gear.", Category.INVENTORY);
		}

		@Override
		public void onDisable() {
			lastAction = "-";
			lastEmptyHotbar = 0;
			lastPartialStacks = 0;
		}

		private boolean enemyNear() {
			try {
				return nearestTarget(enemyRange.get(), true, false, true) != null;
			} catch (Throwable t) {
				return false;
			}
		}

		private int countEmptyHotbar() {
			int n = 0;
			for (int i = 36; i <= 44; i++) {
				if (menuStack(i).isEmpty()) {
					n++;
				}
			}
			return n;
		}

		private int countPartialStacks() {
			int n = 0;
			for (int i = 9; i <= 44; i++) {
				ItemStack a = menuStack(i);
				if (!a.isEmpty() && a.getCount() < a.getMaxStackSize()) {
					n++;
				}
			}
			return n;
		}

		private boolean isJunk(ItemStack stack) {
			if (stack.isEmpty()) {
				return false;
			}
			if (isToolPath(itemPath(stack)) || CombatModules.isTotem(stack) || CombatModules.isShield(stack)) {
				return false; // never park gear as junk
			}
			String path = itemPath(stack);
			String raw = junkKeywords.get() == null ? "" : junkKeywords.get();
			for (String kw : raw.split(",")) {
				String k = kw.trim().toLowerCase();
				if (!k.isEmpty() && path.contains(k)) {
					return true;
				}
			}
			return false;
		}

		private boolean tryConsolidate() {
			for (int i = 9; i <= 44; i++) {
				ItemStack a = menuStack(i);
				if (a.isEmpty() || a.getCount() >= a.getMaxStackSize()) {
					continue;
				}
				for (int j = 9; j <= 44; j++) {
					if (j == i) {
						continue;
					}
					ItemStack b = menuStack(j);
					if (!b.isEmpty() && b.getItem() == a.getItem() && b.getCount() < b.getMaxStackSize()) {
						clickSlot(j, 0, ContainerInput.QUICK_MOVE);
						merges++;
						itemsMoved += b.getCount();
						lastAction = "merge " + itemPath(a) + " x" + a.getCount();
						return true;
					}
				}
			}
			return false;
		}

		private boolean tryFillHotbar() {
			int emptyHotbar = -1;
			for (int i = 36; i <= 44; i++) {
				if (menuStack(i).isEmpty()) {
					emptyHotbar = i;
					break;
				}
			}
			if (emptyHotbar < 0) {
				return false;
			}
			int best = -1;
			int bestScore = -1;
			for (int i = 9; i <= 35; i++) {
				ItemStack st = menuStack(i);
				if (st.isEmpty() || isJunk(st)) {
					continue;
				}
				int score = (isToolPath(itemPath(st)) ? 100 : 0) + tierScore(itemPath(st)) + (isFood(st) ? 10 : 0)
						+ (CombatModules.isTotem(st) || CombatModules.isShield(st) ? 15 : 0);
				if (score > bestScore) {
					bestScore = score;
					best = i;
				}
			}
			if (best >= 0) {
				clickSlot(best, 0, ContainerInput.QUICK_MOVE);
				fills++;
				lastAction = "fill hotbar from " + itemPath(menuStack(best));
				return true;
			}
			return false;
		}

		private boolean tryParkJunk() {
			// Junk goes to the last main-inventory slot rather than the
			// hotbar, keeping the quick slots clean without destroying items.
			int corner = 35;
			for (int i = 9; i <= 34; i++) {
				ItemStack st = menuStack(i);
				if (isJunk(st) && !menuStack(corner).isEmpty() && menuStack(corner).getItem() != st.getItem()) {
					swapMenuSlots(i, corner);
					parks++;
					lastAction = "park junk " + itemPath(st);
					return true;
				}
				if (isJunk(st) && menuStack(corner).isEmpty()) {
					swapMenuSlots(i, corner);
					parks++;
					lastAction = "park junk " + itemPath(st);
					return true;
				}
			}
			return false;
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc) || !every(Math.max(2, interval.get()), 0)) {
				return;
			}
			var invMenu = playerMenu();
			if (invMenu == null || menu() != invMenu) {
				lastAction = "container open";
				return; // container open: player-menu clicks would desync
			}
			if (onlyWhenSafe.get() && enemyNear()) {
				lastAction = "enemy near";
				return;
			}
			lastEmptyHotbar = countEmptyHotbar();
			lastPartialStacks = countPartialStacks();
			if (consolidate.get() && tryConsolidate()) {
				return;
			}
			if (fillHotbar.get() && tryFillHotbar()) {
				return;
			}
			if (parkJunk.get() && tryParkJunk()) {
				return;
			}
			lastAction = "tidy";
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			if (graphics == null || !enabled || !debugHud.get()) {
				return;
			}
			int w = 200;
			int h = 123;
			fill(graphics, 4, 8, 4 + w, 8 + h, 0xB0081424);
			outline(graphics, 4, 8, w, h, Theme.accent());
			drawText(graphics, "Auto Inventory [debug]", 8, 11, Theme.accent());
			int line = 24;
			drawText(graphics, "Last: " + lastAction, 8, line, 0xFFDDDDDD);
			line += 11;
			drawText(graphics, "Merges: " + merges + "  Fills: " + fills + "  Parks: " + parks, 8, line, 0xFFAAAAAA);
			line += 11;
			drawText(graphics, "Empty hotbar: " + lastEmptyHotbar + "  Partial: " + lastPartialStacks, 8, line, 0xFFAAAAAA);
			line += 11;
			drawText(graphics, "Interval: " + interval.get() + "t  SafePause: " + onlyWhenSafe.get(), 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "Consolidate: " + consolidate.get() + "  Fill: " + fillHotbar.get() + "  Park: " + parkJunk.get(), 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "Junk: " + junkKeywords.get(), 8, line, 0xFF666666);
			line += 11;
			drawText(graphics, "ItemsMoved: " + itemsMoved + "  Range: " + enemyRange.get() + "m", 8, line, 0xFF555555);
		}
	}

	// =============================================================================
	public static final class AutoLoot extends Module {
		private final Setting.IntSetting delay = int_("Delay Ticks", 2, 1, 20);
		private final Setting.BoolSetting chestsOnly = bool("Chests Only", false);
		private final Setting.BoolSetting reverse = bool("Reverse Order", false);
		private final Setting.IntSetting takesPerTick = int_("Takes Per Tick", 1, 1, 6);
		private final Setting.TextSetting skipKeywords = text("Skip Keywords (comma separated)", "");
		private final Setting.BoolSetting stopWhenFull = bool("Stop When Inventory Full", true);
		private final Setting.BoolSetting notifyDone = bool("Notify When Emptied", false);
		private final Setting.BoolSetting pauseWhileMoving = bool("Pause While Moving", false);
		private final Setting.IntSetting openDelayTicks = int_("Delay After Open Ticks", 0, 0, 40);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private int cursor;
		private int lastContainerId = -1;
		private long looted;
		private long skipped;
		private String lastContainer = "-";
		private boolean notifiedDone;
		private String lastAction = "-";
		private int openedAtTick = -10000;
		private int remainingUsefulNow;

		public AutoLoot() {
			super("Auto Loot", "Shift-loots an open container slot by slot until it is empty.", Category.INVENTORY);
		}

		@Override
		public void onDisable() {
			lastContainerId = -1;
			notifiedDone = false;
			lastAction = "-";
		}

		private int freeInventorySlots() {
			int free = 0;
			for (int i = 9; i <= 44; i++) {
				if (menuStack(i).isEmpty()) {
					free++;
				}
			}
			return free;
		}

		private boolean isSkipped(ItemStack stack) {
			String raw = skipKeywords.get() == null ? "" : skipKeywords.get();
			if (raw.trim().isEmpty()) {
				return false;
			}
			String path = itemPath(stack);
			for (String kw : raw.split(",")) {
				String k = kw.trim().toLowerCase();
				if (!k.isEmpty() && path.contains(k)) {
					return true;
				}
			}
			return false;
		}

		private boolean containerAllowed(String kind) {
			if (!chestsOnly.get()) {
				return true;
			}
			return kind.contains("chest") || kind.contains("container") || kind.contains("shulker") || kind.contains("barrel");
		}

		private int countRemainingUseful(net.minecraft.world.inventory.AbstractContainerMenu cMenu, int containerSlots) {
			int n = 0;
			for (int i = 0; i < containerSlots; i++) {
				ItemStack st = cMenu.slots.get(i).getItem();
				if (!st.isEmpty() && !isSkipped(st)) {
					n++;
				}
			}
			return n;
		}

		private boolean containerEmpty(net.minecraft.world.inventory.AbstractContainerMenu cMenu, int containerSlots) {
			for (int i = 0; i < containerSlots; i++) {
				ItemStack st = cMenu.slots.get(i).getItem();
				if (!st.isEmpty() && !isSkipped(st)) {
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
			var cMenu = menu();
			var inv = playerMenu();
			if (cMenu == null || inv == null || cMenu == inv) {
				lastAction = "no container";
				return;
			}
			if (cMenu.containerId != lastContainerId) {
				lastContainerId = cMenu.containerId;
				cursor = 0;
				notifiedDone = false;
				try {
					lastContainer = cMenu.getClass().getSimpleName();
				} catch (Throwable ignored) {
					lastContainer = "container";
				}
				PlayerData.logEvent("AutoLoot: opened " + lastContainer);
				try {
					openedAtTick = mc.player.tickCount;
				} catch (Throwable ignored) {
				}
			}
			String kind = cMenu.getClass().getSimpleName().toLowerCase();
			if (!containerAllowed(kind)) {
				lastAction = "container filtered out";
				return;
			}
			if (openDelayTicks.get() > 0) {
				try {
					if (mc.player.tickCount - openedAtTick < openDelayTicks.get()) {
						lastAction = "waiting after open";
						return;
					}
				} catch (Throwable ignored) {
				}
			}
			if (pauseWhileMoving.get()) {
				try {
					Vec3 vel = mc.player.getDeltaMovement();
					if (Math.hypot(vel.x, vel.z) > 0.08) {
						lastAction = "moving";
						return;
					}
				} catch (Throwable ignored) {
				}
			}
			if (!every(Math.max(1, delay.get()), 0)) {
				return;
			}
			int count = cMenu.slots.size();
			if (count <= 0) {
				return;
			}
			int containerSlots = Math.max(0, count - 36);
			if (containerSlots <= 0) {
				return;
			}
			if (stopWhenFull.get() && freeInventorySlots() <= 0) {
				lastAction = "inventory full";
				return;
			}
			remainingUsefulNow = countRemainingUseful(cMenu, containerSlots);
			if (containerEmpty(cMenu, containerSlots)) {
				lastAction = "emptied";
				if (notifyDone.get() && !notifiedDone) {
					notifiedDone = true;
					Notifications.push("Auto Loot: " + lastContainer + " emptied (" + looted + " taken)");
				}
				return;
			}
			int takes = 0;
			for (int attempt = 0; attempt < containerSlots && takes < takesPerTick.get(); attempt++) {
				int index = reverse.get() ? (containerSlots - 1 - (cursor % containerSlots)) : (cursor % containerSlots);
				cursor++;
				if (index < 0 || index >= cMenu.slots.size()) {
					continue;
				}
				ItemStack st = cMenu.slots.get(index).getItem();
				if (st.isEmpty()) {
					continue;
				}
				if (isSkipped(st)) {
					skipped++;
					lastAction = "skip " + itemPath(st);
					continue;
				}
				try {
					mc.gameMode.handleContainerInput(cMenu.containerId, index, 0, ContainerInput.QUICK_MOVE, mc.player);
					looted++;
					takes++;
					lastAction = "took " + itemPath(st);
				} catch (Throwable ignored) {
				}
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			if (graphics == null || !enabled || !debugHud.get()) {
				return;
			}
			int w = 200;
			int h = 123;
			fill(graphics, 4, 8, 4 + w, 8 + h, 0xB0081424);
			outline(graphics, 4, 8, w, h, Theme.accent());
			drawText(graphics, "Auto Loot [debug]", 8, 11, Theme.accent());
			int line = 24;
			drawText(graphics, "Container: " + lastContainer, 8, line, 0xFFDDDDDD);
			line += 11;
			drawText(graphics, "Last: " + lastAction, 8, line, 0xFFAAAAAA);
			line += 11;
			drawText(graphics, "Looted: " + looted + "  Skipped: " + skipped, 8, line, 0xFFAAAAAA);
			line += 11;
			drawText(graphics, "Free slots: " + freeInventorySlots() + "  Cursor: " + cursor, 8, line, 0xFFAAAAAA);
			line += 11;
			drawText(graphics, "Delay: " + delay.get() + "t  PerTick: " + takesPerTick.get() + "  Reverse: " + reverse.get(), 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "ChestsOnly: " + chestsOnly.get() + "  StopFull: " + stopWhenFull.get() + "  Notify: " + notifyDone.get(), 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "Remaining: " + remainingUsefulNow + "  OpenDelay: " + openDelayTicks.get() + "t  PauseMove: " + pauseWhileMoving.get(), 8, line, 0xFF666666);
		}
	}

	// =============================================================================
	public static final class AutoTool extends Module {
		private final Setting.IntSetting interval = int_("Check Interval", 5, 1, 40);
		private final Setting.ChoiceSetting behaviour = choice("Behaviour", "Match Crosshair Block", "Match Crosshair Block", "Best Pickaxe Always", "Best Weapon When Idle");
		private final Setting.BoolSetting keepSword = bool("Don't Switch Off Sword In Combat Range", false);
		private final Setting.IntSetting switchCooldown = int_("Switch Cooldown Ticks", 10, 0, 100);
		private final Setting.BoolSetting switchBack = bool("Switch Back When No Block", false);
		private final Setting.BoolSetting fallbackToEmptyHand = bool("Fallback To Empty Hand Slot", false);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private long switches;
		private String lastBlock = "-";
		private String lastTool = "-";
		private int lastSwitchTick = -10000;
		private int previousSlot = -1;
		private String lastAction = "-";
		private long blockSwitches;
		private long pickaxeSwitches;
		private long idleSwitches;
		private String neededTool = "-";

		public AutoTool() {
			super("Auto Tool", "Auto-selects the best tool for the block under your crosshair (axe/shovel/pickaxe by block type).", Category.INVENTORY);
		}

		@Override
		public void onDisable() {
			lastAction = "-";
			lastBlock = "-";
			lastTool = "-";
		}

		private boolean combatNear() {
			try {
				return nearestTarget(6, true, false, true) != null;
			} catch (Throwable t) {
				return false;
			}
		}

		private int bestWeaponSlot() {
			int best = -1;
			int bestScore = -1;
			for (int i = 36; i <= 44; i++) {
				ItemStack st = menuStack(i);
				if (st.isEmpty()) {
					continue;
				}
				boolean weapon = CombatModules.isSword(st) || CombatModules.isAxe(st) || CombatModules.isMace(st);
				if (!weapon) {
					continue;
				}
				int score = tierScore(itemPath(st)) + (CombatModules.isMace(st) ? 5 : 0);
				if (score > bestScore) {
					bestScore = score;
					best = i;
				}
			}
			return best;
		}

		private String neededToolFor(String blockPath) {
			if (blockPath == null) {
				return "none";
			}
			if (blockPath.contains("leaves")) {
				return "sword";
			}
			if (blockPath.contains("log") || blockPath.contains("wood") || blockPath.contains("planks")
					|| blockPath.contains("pumpkin") || blockPath.contains("melon")) {
				return "axe";
			}
			if (blockPath.contains("dirt") || blockPath.contains("sand") || blockPath.contains("gravel")
					|| blockPath.contains("clay") || blockPath.contains("soul_sand") || blockPath.contains("snow")
					|| blockPath.contains("grass_block") || blockPath.contains("podzol")
					|| blockPath.contains("mycelium") || blockPath.contains("mud")) {
				return "shovel";
			}
			return "pickaxe";
		}

		private int emptyHotbarSlot() {
			for (int i = 36; i <= 44; i++) {
				if (menuStack(i).isEmpty()) {
					return i;
				}
			}
			return -1;
		}

		private void switchTo(Minecraft mc, int slot, String reason) {
			if (slot < 0 || slot > 44) {
				return;
			}
			ItemStack wanted = menuStack(slot);
			if (wanted.isEmpty()) {
				return;
			}
			if (mainHand().getItem() == wanted.getItem() && mainHand().getCount() == wanted.getCount()) {
				lastAction = "already holding " + itemPath(wanted);
				return;
			}
			if (mc.player.tickCount - lastSwitchTick < switchCooldown.get()) {
				lastAction = "cooldown (" + (mc.player.tickCount - lastSwitchTick) + "/" + switchCooldown.get() + ")";
				return;
			}
			previousSlot = selectedHotbarIndex();
			CombatModules.equipSlot(slot);
			lastSwitchTick = mc.player.tickCount;
			switches++;
			lastTool = itemPath(wanted);
			lastAction = reason + " -> " + lastTool;
			PlayerData.logEvent("AutoTool: " + lastAction);
		}

		private int pickSlotForBlock(String path) {
			int slot = bestToolSlotFor(path);
			if (slot < 0 && behaviour.get().equals("Match Crosshair Block")) {
				slot = bestToolSlotFor("stone");
			}
			return slot;
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc) || !every(Math.max(1, interval.get()), 0)) {
				return;
			}
			if (menu() != playerMenu()) {
				lastAction = "container open";
				return;
			}
			if (keepSword.get() && CombatModules.isSword(mainHand()) && combatNear()) {
				lastAction = "keeping sword (combat near)";
				return;
			}
			String modeNow = behaviour.get();
			if (modeNow.equals("Best Pickaxe Always")) {
				lastBlock = "(always pickaxe)";
				neededTool = "pickaxe";
				switchTo(mc, pickSlotForBlock("stone"), "best pickaxe");
				return;
			}
			BlockHitResult hit = crosshairBlock(6);
			boolean noBlock = hit == null || hit.getType() == net.minecraft.world.phys.HitResult.Type.MISS;
			if (noBlock) {
				lastBlock = "-";
				if (modeNow.equals("Best Weapon When Idle")) {
					switchTo(mc, bestWeaponSlot(), "idle weapon");
				} else if (switchBack.get() && previousSlot >= 0) {
					CombatModules.equipSlot(36 + previousSlot);
					lastAction = "switched back to slot " + (previousSlot + 1);
					previousSlot = -1;
				} else {
					lastAction = "no block targeted";
				}
				return;
			}
			String path = blockPathAt(hit.getBlockPos());
			lastBlock = path;
			neededTool = neededToolFor(path);
			int slot = pickSlotForBlock(path);
			if (slot < 0) {
				lastAction = "no tool for " + path;
				if (fallbackToEmptyHand.get()) {
					switchTo(mc, emptyHotbarSlot(), "empty-hand fallback");
				}
				return;
			}
			switchTo(mc, slot, "for " + path);
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			if (graphics == null || !enabled || !debugHud.get()) {
				return;
			}
			int w = 200;
			int h = 156;
			fill(graphics, 4, 8, 4 + w, 8 + h, 0xB0081424);
			outline(graphics, 4, 8, w, h, Theme.accent());
			drawText(graphics, "Auto Tool [debug]", 8, 11, Theme.accent());
			int line = 24;
			drawText(graphics, "Mode: " + behaviour.get(), 8, line, 0xFFDDDDDD);
			line += 11;
			drawText(graphics, "Block: " + lastBlock, 8, line, 0xFFAAAAAA);
			line += 11;
			drawText(graphics, "Tool held: " + itemPath(mainHand()), 8, line, 0xFFAAAAAA);
			line += 11;
			drawText(graphics, "Last: " + lastAction, 8, line, 0xFFAAAAAA);
			line += 11;
			drawText(graphics, "Switches: " + switches + "  CD: " + switchCooldown.get() + "t", 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "KeepSword: " + keepSword.get() + "  SwitchBack: " + switchBack.get() + "  Interval: " + interval.get(), 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "Needs: " + neededTool + "  FallbackHand: " + fallbackToEmptyHand.get(), 8, line, 0xFF666666);
			line += 11;
			drawText(graphics, "PrevSlot: " + (previousSlot < 0 ? "-" : previousSlot + 1) + "  HeldSlot: " + (selectedHotbarIndex() + 1), 8, line, 0xFF555555);
			line += 11;
			drawText(graphics, "Block/Pick/Idle: " + blockSwitches + "/" + pickaxeSwitches + "/" + idleSwitches, 8, line, 0xFF555555);
			line += 11;
			drawText(graphics, "CooldownLeft: " + Math.max(0, switchCooldown.get() - (mc() != null && mc().player != null ? mc().player.tickCount - lastSwitchTick : 0)) + "t", 8, line, 0xFF555555);
		}
	}

	// =============================================================================
	public static final class AutoMine extends Module {
		private final Setting.ChoiceSetting targetMode = choice("Target", "Crosshair Block", "Crosshair Block", "Nearest Ore", "Nearest Wood", "Nearest Stone");
		private final Setting.DoubleSetting searchRadius = dbl("Search Radius", 12.0, 3.0, 32.0, 1.0);
		private final Setting.DoubleSetting stopDistance = dbl("Stop Distance", 4.0, 1.5, 6.0, 0.5);
		private final Setting.BoolSetting equipTool = bool("Equip Best Tool", true);
		private final Setting.DoubleSetting walkSpeed = dbl("Walk Speed", 0.22, 0.05, 0.6, 0.02);
		private final Setting.IntSetting rescanInterval = int_("Rescan Interval Ticks", 25, 5, 200);
		private final Setting.IntSetting maxMineTicks = int_("Max Mine Ticks Per Block", 400, 40, 2000);
		private final Setting.DoubleSetting rotateSpeed = dbl("Rotate Speed", 0.6, 0.05, 1.0, 0.05);
		private final Setting.BoolSetting requireTool = bool("Require Tool To Mine", false);
		private final Setting.IntSetting toolBreakPercent = int_("Stop Mining Below Tool Percent", 0, 0, 50);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private BlockPos targetPos;
		private int refresh;
		private int mineTicks;
		private long blocksMined;
		private String lastTargetPath = "-";
		private String lastAction = "-";
		private double lastDistance = -1;
		private BlockPos lastTargetCopy;
		private final Map<String, Long> minedHistory = new HashMap<>();
		private String lastMinedPath = "-";

		public AutoMine() {
			super("Auto Mine", "Walks to and continuously mines your chosen target block (crosshair or nearest ore/wood/stone).", Category.INVENTORY);
		}

		@Override
		public void onDisable() {
			Minecraft mc = mc();
			if (mc != null && mc.options != null) {
				setKeyDown(mc.options.keyAttack, false);
			}
			targetPos = null;
			mineTicks = 0;
			lastTargetCopy = null;
		}

		private String mostMined() {
			String best = "-";
			long bestN = -1;
			for (Map.Entry<String, Long> e : minedHistory.entrySet()) {
				if (e.getValue() > bestN) {
					bestN = e.getValue();
					best = e.getKey() + " x" + bestN;
				}
			}
			return best;
		}

		private boolean toolTooWorn() {
			if (toolBreakPercent.get() <= 0) {
				return false;
			}
			ItemStack held = mainHand();
			if (held.isEmpty() || held.getMaxDamage() <= 0) {
				return false;
			}
			float remaining = 1.0f - (float) held.getDamageValue() / held.getMaxDamage();
			return remaining * 100.0f < toolBreakPercent.get();
		}

		private boolean matches(String path) {
			return switch (targetMode.get()) {
				case "Nearest Ore" -> path.contains("_ore") || path.equals("ancient_debris");
				case "Nearest Wood" -> path.contains("log") || path.contains("wood");
				case "Nearest Stone" -> path.contains("stone") || path.contains("deepslate") || path.contains("netherrack");
				default -> false;
			};
		}

		private void setTarget(BlockPos pos, String action) {
			if (pos == null) {
				targetPos = null;
				lastTargetCopy = null;
				mineTicks = 0;
				return;
			}
			if (lastTargetCopy == null || !lastTargetCopy.equals(pos)) {
				// New block: count the previous one as mined if we had
				// been actively working on it.
				if (lastTargetCopy != null && mineTicks > 5) {
					blocksMined++;
					String gone = blockPathAt(lastTargetCopy);
					lastMinedPath = gone;
					minedHistory.merge(gone, 1L, Long::sum);
				}
				mineTicks = 0;
				lastTargetCopy = pos.immutable();
			}
			targetPos = pos;
			lastAction = action;
		}

		private boolean hasSuitableTool(String blockPath) {
			return bestToolSlotFor(blockPath) >= 0;
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			if (targetMode.get().equals("Crosshair Block")) {
				BlockHitResult hit = crosshairBlock(6);
				setTarget((hit != null && hit.getType() != net.minecraft.world.phys.HitResult.Type.MISS) ? hit.getBlockPos() : null, "crosshair");
			} else if (targetPos == null || !every(Math.max(2, rescanInterval.get()), 7) || ++refresh > 200) {
				refresh = 0;
				var found = scanBlocks(mc.player.blockPosition(), searchRadius.get().intValue(), this::matches, 1, 60_000);
				setTarget(found.isEmpty() ? null : found.get(0), "scan");
			}
			if (targetPos == null) {
				setKeyDown(mc.options.keyAttack, false);
				lastAction = "no target";
				lastDistance = -1;
				return;
			}
			String pathHere = blockPathAt(targetPos);
			lastTargetPath = pathHere;
			if (!targetMode.get().equals("Crosshair Block") && !matches(pathHere)) {
				// Target block was mined/broken: re-scan instead of walking to air.
				setTarget(null, "gone");
				setKeyDown(mc.options.keyAttack, false);
				return;
			}
			mineTicks++;
			if (mineTicks > maxMineTicks.get()) {
				lastAction = "gave up on " + pathHere + " (timeout)";
				setTarget(null, "timeout");
				setKeyDown(mc.options.keyAttack, false);
				return;
			}
			Vec3 centre = Vec3.atCenterOf(targetPos);
			double dist = mc.player.getEyePosition().distanceTo(centre);
			lastDistance = dist;
			rotateToward(centre, rotateSpeed.get(), true);
			if (equipTool.get() && every(10, 0) && menu() == playerMenu()) {
				int slot = bestToolSlotFor(pathHere);
				if (slot >= 0 && mainHand().getItem() != menuStack(slot).getItem()) {
					CombatModules.equipSlot(slot);
					lastAction = "equipped " + itemPath(menuStack(slot));
				}
			}
			if (toolTooWorn()) {
				setKeyDown(mc.options.keyAttack, false);
				lastAction = "tool worn below " + toolBreakPercent.get() + "%";
				return;
			}
			if (requireTool.get() && !hasSuitableTool(pathHere)) {
				setKeyDown(mc.options.keyAttack, false);
				lastAction = "no suitable tool for " + pathHere;
				return;
			}
			if (dist > stopDistance.get()) {
				setKeyDown(mc.options.keyAttack, false);
				lastAction = "walking to " + pathHere;
				Vec3 to = centre.subtract(mc.player.position());
				to = new Vec3(to.x, 0, to.z);
				if (to.lengthSqr() > 1.0E-4) {
					to = to.normalize().scale(walkSpeed.get());
					Vec3 vel = mc.player.getDeltaMovement();
					mc.player.setDeltaMovement(to.x, vel.y, to.z);
					if (wallInFront(mc.player, 0.8)) {
						jump();
					}
				}
			} else {
				setKeyDown(mc.options.keyAttack, true);
				lastAction = "mining " + pathHere;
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
			drawText(graphics, "Auto Mine [debug]", 8, 11, Theme.accent());
			int line = 24;
			drawText(graphics, "Target: " + targetMode.get(), 8, line, 0xFFDDDDDD);
			line += 11;
			drawText(graphics, "Block: " + lastTargetPath + "  Dist: " + (lastDistance < 0 ? "-" : String.format("%.1f", lastDistance)), 8, line, 0xFFAAAAAA);
			line += 11;
			drawText(graphics, "State: " + lastAction, 8, line, 0xFFAAAAAA);
			line += 11;
			drawText(graphics, "Mined: " + blocksMined + "  This block: " + mineTicks + "t", 8, line, 0xFFAAAAAA);
			line += 11;
			drawText(graphics, "Walk: " + walkSpeed.get() + "  Stop: " + stopDistance.get() + "  Radius: " + searchRadius.get(), 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "Tool: " + itemPath(mainHand()), 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "ReqTool: " + requireTool.get() + "  Rotate: " + rotateSpeed.get() + "  Rescan: " + rescanInterval.get() + "t", 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "Most mined: " + mostMined() + "  Last: " + lastMinedPath, 8, line, 0xFF666666);
			line += 11;
			drawText(graphics, "ToolBreakGuard: " + toolBreakPercent.get() + "%  MaxMine: " + maxMineTicks.get() + "t", 8, line, 0xFF555555);
			line += 11;
			drawText(graphics, "Refresh: " + refresh + "  Position: " + (targetPos == null ? "-" : targetPos.toShortString()), 8, line, 0xFF555555);
			line += 11;
			drawText(graphics, "EquipTool: " + equipTool.get(), 8, line, 0xFF555555);
		}
	}

	// =============================================================================
	public static final class InventorySorting extends Module {
		private final Setting.ChoiceSetting sortBy = choice("Sort By", "Category", "Category", "Name", "Durability", "Value");
		private final Setting.IntSetting interval = int_("Interval Ticks", 8, 2, 60);
		private final Setting.BoolSetting sortHotbar = bool("Also Sort Hotbar", false);
		private final Setting.IntSetting swapsPerRun = int_("Swaps Per Run", 1, 1, 6);
		private final Setting.BoolSetting compactEmpties = bool("Compact Empties To End", true);
		private final Setting.BoolSetting notifySorted = bool("Notify When Sorted", false);
		private final Setting.BoolSetting showProgress = bool("Show Progress Graph", true);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private long swaps;
		private long passes;
		private boolean sortedNotified;
		private int lastInversions = -1;
		private String lastAction = "-";
		private final int[] inversionHistory = new int[40];
		private int inversionIdx;
		private int startInversions = -1;
		private int peakInversions;
		private long totalItemMoves;

		public InventorySorting() {
			super("Inventory Sorting", "Sorts the main inventory (combat gear first, then tools, armour, consumables) one swap at a time.", Category.INVENTORY);
		}

		@Override
		public void onDisable() {
			lastAction = "-";
			lastInversions = -1;
			sortedNotified = false;
		}

		private int key(ItemStack s) {
			return switch (sortBy.get()) {
				case "Name" -> itemPath(s).hashCode() & 0xFFFF;
				case "Durability" -> (100 - (s.getMaxDamage() <= 0 ? 0 : (int) (100.0 * s.getDamageValue() / s.getMaxDamage())));
				case "Value" -> categoryRank(s) * 1000 - tierScore(itemPath(s)) * 10 - s.getCount();
				default -> categoryRank(s) * 1000 - tierScore(itemPath(s));
			};
		}

		private int rangeFrom() {
			return 9;
		}

		private int rangeTo() {
			return sortHotbar.get() ? 44 : 35;
		}

		/** Count adjacent out-of-order pairs; 0 means fully sorted. */
		private int countInversions() {
			int from = rangeFrom();
			int to = rangeTo();
			int inversions = 0;
			for (int i = from; i < to; i++) {
				ItemStack a = menuStack(i);
				ItemStack b = menuStack(i + 1);
				if (compactEmpties.get() && a.isEmpty() && !b.isEmpty()) {
					inversions++;
				} else if (!a.isEmpty() && !b.isEmpty() && key(a) > key(b)) {
					inversions++;
				}
			}
			return inversions;
		}

		private void noteSortedCheck() {
			if (lastInversions == 0 && !sortedNotified) {
				sortedNotified = true;
				lastAction = "sorted";
				if (notifySorted.get()) {
					Notifications.push("Inventory Sorting: inventory is sorted");
				}
			} else if (lastInversions > 0) {
				sortedNotified = false;
			}
		}

		private boolean doSwapPass() {
			int from = rangeFrom();
			int to = rangeTo();
			int done = 0;
			for (int i = from; i < to && done < swapsPerRun.get(); i++) {
				ItemStack a = menuStack(i);
				ItemStack b = menuStack(i + 1);
				boolean emptySwap = compactEmpties.get() && a.isEmpty() && !b.isEmpty();
				boolean orderSwap = !a.isEmpty() && !b.isEmpty() && key(a) > key(b);
				if (emptySwap || orderSwap) {
					swapMenuSlots(i, i + 1);
					swaps++;
					totalItemMoves += 2;
					done++;
					lastAction = "swap " + i + "<->" + (i + 1) + (emptySwap ? " (empty)" : " (order)");
					// Slot contents changed; restart the scan next tick so
					// keys are compared against fresh values.
					if (done >= swapsPerRun.get()) {
						break;
					}
				}
			}
			return done > 0;
		}

		private String describeLayout(StringBuilder sb) {
			int from = rangeFrom();
			int to = rangeTo();
			for (int i = from; i <= to; i++) {
				ItemStack st = menuStack(i);
				sb.append(st.isEmpty() ? "." : Character.toUpperCase(itemPath(st).charAt(0)));
			}
			return sb.toString();
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc) || !every(Math.max(1, interval.get()), 0)) {
				return;
			}
			if (menu() != playerMenu()) {
				lastAction = "container open";
				return;
			}
			lastInversions = countInversions();
			if (startInversions < 0 && lastInversions > 0) {
				startInversions = lastInversions;
			}
			if (lastInversions > peakInversions) {
				peakInversions = lastInversions;
			}
			if (lastInversions == 0) {
				startInversions = -1;
			}
			inversionHistory[inversionIdx % inversionHistory.length] = Math.max(0, lastInversions);
			inversionIdx++;
			noteSortedCheck();
			if (lastInversions == 0) {
				lastAction = "sorted";
				return;
			}
			passes++;
			doSwapPass();
		}

		private int firstInversionSlot() {
			int from = rangeFrom();
			int to = rangeTo();
			for (int i = from; i < to; i++) {
				ItemStack a = menuStack(i);
				ItemStack b = menuStack(i + 1);
				if (compactEmpties.get() && a.isEmpty() && !b.isEmpty()) {
					return i;
				}
				if (!a.isEmpty() && !b.isEmpty() && key(a) > key(b)) {
					return i;
				}
			}
			return -1;
		}

		private int progressPercent() {
			if (startInversions <= 0) {
				return lastInversions == 0 ? 100 : 0;
			}
			int left = Math.max(0, lastInversions);
			return (int) Math.round(100.0 * (startInversions - left) / startInversions);
		}

		private void drawProgress(GuiGraphicsExtractor g, int x, int y, int w, int h) {
			int n = Math.min(inversionIdx, inversionHistory.length);
			if (n <= 1 || startInversions <= 0) {
				return;
			}
			for (int i = 0; i < n; i++) {
				int v = inversionHistory[(inversionIdx - n + i + inversionHistory.length * 2) % inversionHistory.length];
				int bw = Math.max(1, w / n);
				int bh = (int) Math.round((double) v / startInversions * (h - 2));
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
			int h = 157;
			fill(graphics, 4, 8, 4 + w, 8 + h, 0xB0081424);
			outline(graphics, 4, 8, w, h, Theme.accent());
			drawText(graphics, "Inventory Sorting [debug]", 8, 11, Theme.accent());
			int line = 24;
			drawText(graphics, "Sort by: " + sortBy.get() + "  Hotbar: " + sortHotbar.get(), 8, line, 0xFFDDDDDD);
			line += 11;
			drawText(graphics, "Inversions left: " + lastInversions, 8, line, 0xFFAAAAAA);
			line += 11;
			drawText(graphics, "Swaps: " + swaps + "  Passes: " + passes, 8, line, 0xFFAAAAAA);
			line += 11;
			drawText(graphics, "Last: " + lastAction, 8, line, 0xFFAAAAAA);
			line += 11;
			drawText(graphics, "PerRun: " + swapsPerRun.get() + "  Compact: " + compactEmpties.get() + "  Interval: " + interval.get(), 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "Peak: " + peakInversions + "  Moves: " + totalItemMoves + "  Progress: " + progressPercent() + "%", 8, line, 0xFF666666);
			line += 11;
			drawText(graphics, "FirstInversion: " + firstInversionSlot(), 8, line, 0xFF555555);
			line += 11;
			StringBuilder sb = new StringBuilder();
			drawText(graphics, "Layout: " + describeLayout(sb), 8, line, 0xFF666666);
			if (showProgress.get()) {
				drawProgress(graphics, 8, 126, w - 16, 16);
			}
		}
	}

	// =============================================================================
	public static final class HotbarManager extends Module {
		private final Setting.ChoiceSetting[] slotTypes = new Setting.ChoiceSetting[9];
		private final Setting.IntSetting interval = int_("Check Interval", 20, 5, 100);
		private final Setting.BoolSetting preferBestTier = bool("Prefer Best Tier Source", true);
		private final Setting.BoolSetting searchOffhand = bool("Search Offhand Slot", false);
		private final Setting.BoolSetting notifyFills = bool("Notify On Fill", false);
		private final Setting.BoolSetting glowMissing = bool("Highlight Missing In HUD", true);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private long fills;
		private long checks;
		private String lastAction = "-";
		private int lastFilledSlot = -1;
		private final String[] missingNow = new String[9];
		private final long[] fillsBySlot = new long[9];

		public HotbarManager() {
			super("Hotbar Manager", "Maintains a fixed hotbar layout: each designated slot always holds its assigned item type.", Category.INVENTORY);
			String[] presets = {"Sword", "Pickaxe", "Axe", "Food", "Potion", "Pearl", "Block", "Shield", "Any"};
			for (int i = 0; i < 9; i++) {
				slotTypes[i] = choice("Slot " + (i + 1), presets[i],
						"Any", "Sword", "Axe", "Pickaxe", "Shovel", "Food", "Potion", "Pearl", "Block", "Shield", "Totem", "Mace");
			}
		}

		@Override
		public void onDisable() {
			lastAction = "-";
			lastFilledSlot = -1;
			for (int i = 0; i < 9; i++) {
				missingNow[i] = null;
			}
		}

		private boolean matchesType(ItemStack s, String type) {
			if (s.isEmpty()) {
				return false;
			}
			String p = itemPath(s);
			return switch (type) {
				case "Sword" -> CombatModules.isSword(s);
				case "Axe" -> CombatModules.isAxe(s);
				case "Pickaxe" -> p.contains("pickaxe");
				case "Shovel" -> p.contains("shovel");
				case "Food" -> isFood(s);
				case "Potion" -> p.contains("potion");
				case "Pearl" -> p.contains("ender_pearl");
				case "Block" -> p.contains("obsidian") || p.contains("cobblestone") || p.contains("netherrack") || p.contains("deepslate");
				case "Shield" -> CombatModules.isShield(s);
				case "Totem" -> CombatModules.isTotem(s);
				case "Mace" -> CombatModules.isMace(s);
				default -> true;
			};
		}

		private int slotScore(ItemStack s) {
			return tierScore(itemPath(s)) * 10 + s.getCount();
		}

		private int bestSourceInRange(String type, int from, int to, int excludeHotbar) {
			int best = -1;
			int bestScore = Integer.MIN_VALUE;
			for (int i = from; i <= to; i++) {
				if (excludeHotbar >= 0 && i - 36 == excludeHotbar) {
					continue;
				}
				ItemStack st = menuStack(i);
				if (!matchesType(st, type)) {
					continue;
				}
				if (!preferBestTier.get()) {
					return i; // first match wins
				}
				int score = slotScore(st);
				if (score > bestScore) {
					bestScore = score;
					best = i;
				}
			}
			return best;
		}

		private int findSource(String type, int hotbar) {
			int source = bestSourceInRange(type, 9, 35, -1);
			if (source < 0) {
				// Other hotbar slots currently assigned "Any" are fair game.
				for (int i = 36; i <= 44 && source < 0; i++) {
					if (i - 36 != hotbar && slotTypes[i - 36].get().equals("Any") && matchesType(menuStack(i), type)) {
						source = i;
					}
				}
			}
			if (source < 0 && searchOffhand.get() && matchesType(menuStack(45), type)) {
				source = 45;
			}
			return source;
		}

		private boolean doFill(Minecraft mc, int hotbar, String type) {
			int menuSlot = 36 + hotbar;
			if (matchesType(menuStack(menuSlot), type)) {
				return false;
			}
			int source = findSource(type, hotbar);
			if (source < 0) {
				return false;
			}
			swapMenuSlots(menuSlot, source);
			fills++;
			fillsBySlot[hotbar]++;
			lastFilledSlot = hotbar;
			lastAction = "slot " + (hotbar + 1) + " <- " + itemPath(menuStack(menuSlot)) + " (" + type + ")";
			if (notifyFills.get()) {
				Notifications.push("Hotbar Manager: slot " + (hotbar + 1) + " filled with " + type);
			}
			PlayerData.logEvent("HotbarManager: " + lastAction);
			return true;
		}

		private String mostFilledSlot() {
			int best = -1;
			long bestN = -1;
			for (int i = 0; i < 9; i++) {
				if (fillsBySlot[i] > bestN) {
					bestN = fillsBySlot[i];
					best = i;
				}
			}
			return best < 0 ? "-" : (best + 1) + " (x" + bestN + ")";
		}

		private int countMissing() {
			int n = 0;
			for (int i = 0; i < 9; i++) {
				if (missingNow[i] != null) {
					n++;
				}
			}
			return n;
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc) || !every(Math.max(2, interval.get()), 0)) {
				return;
			}
			if (menu() != playerMenu()) {
				lastAction = "container open";
				return;
			}
			checks++;
			for (int i = 0; i < 9; i++) {
				missingNow[i] = null;
			}
			for (int hotbar = 0; hotbar < 9; hotbar++) {
				String type = slotTypes[hotbar].get();
				if (type.equals("Any")) {
					continue;
				}
				int menuSlot = 36 + hotbar;
				if (matchesType(menuStack(menuSlot), type)) {
					continue;
				}
				if (doFill(mc, hotbar, type)) {
					return; // one change per check; re-evaluate next round
				}
				missingNow[hotbar] = type;
			}
			lastAction = countMissing() == 0 ? "layout ok" : "missing: " + countMissing();
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			if (graphics == null || !enabled || !debugHud.get()) {
				return;
			}
			int w = 216;
			int h = 201;
			fill(graphics, 4, 8, 4 + w, 8 + h, 0xB0081424);
			outline(graphics, 4, 8, w, h, Theme.accent());
			drawText(graphics, "Hotbar Manager [debug]", 8, 11, Theme.accent());
			int line = 24;
			drawText(graphics, "Fills: " + fills + "  Checks: " + checks + "  Missing: " + countMissing(), 8, line, 0xFFDDDDDD);
			line += 11;
			drawText(graphics, "Last: " + lastAction, 8, line, 0xFFAAAAAA);
			line += 11;
			for (int i = 0; i < 9; i++) {
				String type = slotTypes[i].get();
				boolean ok = type.equals("Any") || matchesType(menuStack(36 + i), type);
				String state = type.equals("Any") ? "-" : ok ? "OK" : "MISSING";
				int color = type.equals("Any") ? 0xFF888888 : ok ? 0xFF88FF88 : (glowMissing.get() ? 0xFFFF6666 : 0xFFFFAA22);
				drawText(graphics, (i + 1) + ": " + type + " [" + state + "] " + itemPath(menuStack(36 + i)), 8, line, color);
				line += 11;
			}
			drawText(graphics, "BestTier: " + preferBestTier.get() + "  Offhand: " + searchOffhand.get(), 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "MostFilled: " + mostFilledSlot() + "  LastSlot: " + (lastFilledSlot < 0 ? "-" : lastFilledSlot + 1), 8, line, 0xFF666666);
			line += 11;
			drawText(graphics, "Interval: " + interval.get() + "t  Notify: " + notifyFills.get() + "  Glow: " + glowMissing.get(), 8, line, 0xFF555555);
			line += 11;
			drawText(graphics, "Held: " + itemPath(mainHand()) + "  Sel: " + (selectedHotbarIndex() + 1), 8, line, 0xFF555555);
		}
	}

	// =============================================================================
	public static final class ArmorManager extends Module {
		private final Setting.IntSetting durabilityPercent = int_("Replace Below Percent", 25, 1, 90);
		private final Setting.BoolSetting equipMissing = bool("Equip Missing Pieces", true);
		private final Setting.IntSetting interval = int_("Check Interval", 10, 2, 60);
		private final Setting.BoolSetting protectElytra = bool("Protect Elytra Chestplate", true);
		private final Setting.IntSetting minTierGain = int_("Min Tier Gain To Swap", 0, 0, 40);
		private final Setting.BoolSetting notifyReplacements = bool("Notify On Replacement", false);
		private final Setting.BoolSetting checkAllEachRun = bool("Check All Pieces Each Run", false);
		private final Setting.DoubleSetting fresherMargin = dbl("Fresher Margin Percent", 5.0, 0.0, 50.0, 1.0);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private static final int[] ARMOUR_SLOTS = {5, 6, 7, 8};
		private static final String[] SUFFIXES = {"_helmet", "_chestplate", "_leggings", "_boots"};
		private static final String[] LABELS = {"helmet", "chestplate", "leggings", "boots"};

		private int cursor;
		private long replacements;
		private long missingFills;
		private long fresherSwaps;
		private final long[] perSlotSwaps = new long[4];
		private String lastAction = "-";
		private final float[] lastDurability = new float[4];
		private final int[] bestSpareScore = new int[]{-1, -1, -1, -1};
		private final int[] wornScore = new int[]{-1, -1, -1, -1};
		private String lastCheckedPiece = "-";
		private int piecesChecked;
		private final boolean[] needsSwap = new boolean[4];

		public ArmorManager() {
			super("Armor Manager", "Swaps in the best spare armour when a worn piece's durability runs low (and fills empty slots).", Category.INVENTORY);
		}

		@Override
		public void onDisable() {
			lastAction = "-";
			cursor = 0;
			lastCheckedPiece = "-";
		}

		private float remainingDurability(ItemStack s) {
			if (s.isEmpty() || s.getMaxDamage() <= 0) {
				return 1.0f;
			}
			return 1.0f - (float) s.getDamageValue() / s.getMaxDamage();
		}

		private boolean isElytra(ItemStack s) {
			return itemPath(s).contains("elytra");
		}

		private int scoreOf(ItemStack s) {
			return s.isEmpty() ? -1 : tierScore(itemPath(s));
		}

		private boolean candidateBetter(ItemStack candidate, ItemStack current, int currentScore, float currentDur) {
			int score = tierScore(itemPath(candidate));
			float dur = remainingDurability(candidate);
			int gain = current.isEmpty() ? Integer.MAX_VALUE : score - currentScore;
			boolean betterTier = score > currentScore && gain >= minTierGain.get();
			boolean sameTierFresher = score == currentScore && !current.isEmpty()
					&& dur * 100.0f > currentDur * 100.0f + fresherMargin.get();
			return betterTier || sameTierFresher;
		}

		private int findBestSpare(int idx, ItemStack current, int currentScore, float currentDur) {
			String suffix = SUFFIXES[idx];
			int best = -1;
			int bestScore = currentScore;
			int spareBest = -1;
			for (int i = 9; i <= 44; i++) {
				ItemStack cand = menuStack(i);
				if (cand.isEmpty() || !itemPath(cand).endsWith(suffix)) {
					continue;
				}
				int score = tierScore(itemPath(cand));
				if (score > spareBest) {
					spareBest = score;
				}
				if (!candidateBetter(cand, current, currentScore, currentDur)) {
					continue;
				}
				if (score > bestScore || best < 0) {
					bestScore = Math.max(bestScore, score);
					best = i;
				}
			}
			bestSpareScore[idx] = spareBest;
			return best;
		}

		private boolean checkPiece(int idx) {
			piecesChecked++;
			lastCheckedPiece = LABELS[idx];
			int menuSlot = ARMOUR_SLOTS[idx];
			ItemStack current = menuStack(menuSlot);
			lastDurability[idx] = remainingDurability(current);
			wornScore[idx] = scoreOf(current);
			if (protectElytra.get() && isElytra(current)) {
				lastAction = "elytra protected (" + LABELS[idx] + ")";
				return false;
			}
			boolean missing = current.isEmpty() && equipMissing.get();
			boolean worn = !current.isEmpty() && current.getMaxDamage() > 0
					&& remainingDurability(current) * 100.0f <= durabilityPercent.get();
			needsSwap[idx] = missing || worn;
			if (!missing && !worn) {
				lastAction = LABELS[idx] + " ok (" + Math.round(remainingDurability(current) * 100) + "%)";
				return false;
			}
			int currentScore = scoreOf(current);
			float currentDur = remainingDurability(current);
			int best = findBestSpare(idx, current, currentScore, currentDur);
			if (best < 0) {
				lastAction = LABELS[idx] + (missing ? " missing, no spare" : " worn, no better spare");
				return false;
			}
			String newPath = itemPath(menuStack(best));
			boolean fresher = !current.isEmpty() && tierScore(newPath) == currentScore;
			swapMenuSlots(menuSlot, best);
			replacements++;
			perSlotSwaps[idx]++;
			if (missing) {
				missingFills++;
			}
			if (fresher) {
				fresherSwaps++;
			}
			lastAction = LABELS[idx] + " -> " + newPath + (missing ? " (was empty)" : fresher ? " (fresher)" : " (was worn)");
			if (notifyReplacements.get()) {
				Notifications.push("Armor Manager: " + LABELS[idx] + " replaced with " + newPath);
			}
			PlayerData.logEvent("ArmorManager: " + lastAction);
			return true;
		}

		private int countNeedingSwap() {
			int n = 0;
			for (boolean b : needsSwap) {
				if (b) {
					n++;
				}
			}
			return n;
		}

		private String lowestDurabilityPiece() {
			int worst = -1;
			float worstPct = Float.MAX_VALUE;
			for (int a = 0; a < 4; a++) {
				ItemStack st = menuStack(ARMOUR_SLOTS[a]);
				if (st.isEmpty()) {
					return LABELS[a] + " (empty)";
				}
				float pct = remainingDurability(st) * 100.0f;
				if (pct < worstPct) {
					worstPct = pct;
					worst = a;
				}
			}
			return worst < 0 ? "-" : LABELS[worst] + " " + Math.round(worstPct) + "%";
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc) || !every(Math.max(1, interval.get()), 0)) {
				return;
			}
			if (menu() != playerMenu()) {
				lastAction = "container open";
				return;
			}
			if (checkAllEachRun.get()) {
				for (int idx = 0; idx < 4; idx++) {
					if (checkPiece(idx)) {
						return; // one swap per run; the rest next interval
					}
				}
				return;
			}
			int idx = cursor % 4;
			cursor++;
			checkPiece(idx);
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			if (graphics == null || !enabled || !debugHud.get()) {
				return;
			}
			int w = 216;
			int h = 168;
			fill(graphics, 4, 8, 4 + w, 8 + h, 0xB0081424);
			outline(graphics, 4, 8, w, h, Theme.accent());
			drawText(graphics, "Armor Manager [debug]", 8, 11, Theme.accent());
			int line = 24;
			drawText(graphics, "Last: " + lastAction, 8, line, 0xFFDDDDDD);
			line += 11;
			for (int a = 0; a < 4; a++) {
				ItemStack st = menuStack(ARMOUR_SLOTS[a]);
				int color = st.isEmpty() ? 0xFFFF6666 : lastDurability[a] * 100.0f <= durabilityPercent.get() ? 0xFFFFAA22 : 0xFF88FF88;
				drawText(graphics, LABELS[a] + ": " + (st.isEmpty() ? "(empty)" : Math.round(lastDurability[a] * 100) + "% " + itemPath(st))
						+ " swaps " + perSlotSwaps[a] + " spare " + bestSpareScore[a] + " worn " + wornScore[a], 8, line, color);
				line += 11;
			}
			drawText(graphics, "Replacements: " + replacements + "  Missing: " + missingFills + "  Fresher: " + fresherSwaps, 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "Below: " + durabilityPercent.get() + "%  ElytraProt: " + protectElytra.get() + "  Margin: " + fresherMargin.get() + "%", 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "MinGain: " + minTierGain.get() + "  EquipMissing: " + equipMissing.get() + "  Interval: " + interval.get(), 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "Checked: " + lastCheckedPiece + "  AllEachRun: " + checkAllEachRun.get() + "  Checks: " + piecesChecked, 8, line, 0xFF666666);
			line += 11;
			drawText(graphics, "NeedingSwap: " + countNeedingSwap() + "  Lowest: " + lowestDurabilityPiece(), 8, line, 0xFF555555);
		}
	}

	// =============================================================================
	public static final class EquipmentManager extends Module {
		private final Setting.ChoiceSetting offhandLoadout = choice("Offhand Loadout", "Totem", "Totem", "Shield", "Pearl", "None");
		private final Setting.IntSetting interval = int_("Check Interval", 30, 5, 100);
		private final Setting.BoolSetting fillArmor = bool("Fill Empty Armour Slots", true);
		private final Setting.BoolSetting keepWeaponSelected = bool("Keep Best Weapon Selected", false);
		private final Setting.BoolSetting keepFoodHotbar = bool("Keep Food In Hotbar", false);
		private final Setting.BoolSetting notifyChanges = bool("Notify On Change", false);
		private final Setting.IntSetting minWeaponDurability = int_("Min Weapon Durability Percent", 0, 0, 80);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private long offhandFills;
		private long armorFills;
		private long weaponEquips;
		private String lastAction = "-";
		private boolean offhandOkNow;
		private int armorPiecesNow;
		private String loadoutSummary = "-";

		public EquipmentManager() {
			super("Equipment Manager", "Maintains your full loadout: offhand item, complete armour, and (optionally) best weapon in hand.", Category.INVENTORY);
		}

		@Override
		public void onDisable() {
			lastAction = "-";
		}

		private boolean offhandMatches() {
			return switch (offhandLoadout.get()) {
				case "Totem" -> CombatModules.isTotem(offHand());
				case "Shield" -> CombatModules.isShield(offHand());
				case "Pearl" -> itemPath(offHand()).contains("ender_pearl");
				default -> true;
			};
		}

		private boolean fixOffhand() {
			String loadout = offhandLoadout.get();
			boolean before = offhandMatches();
			boolean changed = switch (loadout) {
				case "Totem" -> ensureInOffHand(CombatModules::isTotem);
				case "Shield" -> ensureInOffHand(CombatModules::isShield);
				case "Pearl" -> ensureInOffHand(st -> itemPath(st).contains("ender_pearl"));
				default -> false;
			};
			offhandOkNow = offhandMatches();
			if (changed && !before) {
				offhandFills++;
				lastAction = "offhand -> " + loadout.toLowerCase() + " (" + itemPath(offHand()) + ")";
				if (notifyChanges.get()) {
					Notifications.push("Equipment Manager: offhand set to " + loadout);
				}
				PlayerData.logEvent("EquipmentManager: " + lastAction);
				return true;
			}
			return false;
		}

		private int countArmorPieces() {
			int n = 0;
			for (int slot : new int[]{5, 6, 7, 8}) {
				if (!menuStack(slot).isEmpty()) {
					n++;
				}
			}
			return n;
		}

		private boolean fixArmor() {
			int[] armourMenuSlots = {5, 6, 7, 8};
			String[] suffixes = {"_helmet", "_chestplate", "_leggings", "_boots"};
			String[] labels = {"helmet", "chestplate", "leggings", "boots"};
			for (int a = 0; a < 4; a++) {
				if (!menuStack(armourMenuSlots[a]).isEmpty()) {
					continue;
				}
				final String suffix = suffixes[a];
				int best = CombatModules.bestSlot(st -> itemPath(st).endsWith(suffix));
				if (best >= 0 && best != armourMenuSlots[a]) {
					String path = itemPath(menuStack(best));
					swapMenuSlots(armourMenuSlots[a], best);
					armorFills++;
					lastAction = "filled " + labels[a] + " with " + path;
					if (notifyChanges.get()) {
						Notifications.push("Equipment Manager: " + labels[a] + " equipped (" + path + ")");
					}
					PlayerData.logEvent("EquipmentManager: " + lastAction);
					return true;
				}
			}
			return false;
		}

		private float durabilityOf(ItemStack st) {
			if (st.isEmpty() || st.getMaxDamage() <= 0) {
				return 1.0f;
			}
			return 1.0f - (float) st.getDamageValue() / st.getMaxDamage();
		}

		private String describeLoadout() {
			StringBuilder sb = new StringBuilder();
			sb.append("off=").append(itemPath(offHand()));
			sb.append(" main=").append(itemPath(mainHand()));
			sb.append(" armor=").append(armorPiecesNow).append("/4");
			return sb.toString();
		}

		private boolean fixWeapon() {
			int bs = CombatModules.bestSlot(st -> (CombatModules.isSword(st) || CombatModules.isAxe(st) || CombatModules.isMace(st))
					&& durabilityOf(st) * 100.0f >= minWeaponDurability.get());
			if (bs >= 0 && tierScore(itemPath(menuStack(bs))) > tierScore(itemPath(mainHand()))) {
				CombatModules.equipSlot(bs);
				weaponEquips++;
				lastAction = "weapon -> " + itemPath(mainHand());
				PlayerData.logEvent("EquipmentManager: " + lastAction);
				return true;
			}
			return false;
		}

		private boolean fixFood() {
			boolean hasFood = false;
			for (int i = 36; i <= 44; i++) {
				if (isFood(menuStack(i))) {
					hasFood = true;
					break;
				}
			}
			if (hasFood) {
				return false;
			}
			int slot = findHotbarSlot(InventoryModules::isFoodProxy);
			if (slot < 0) {
				slot = findMenuSlot(st -> isFood(st));
			}
			if (slot >= 0 && slot < 36) {
				clickSlot(slot, 0, ContainerInput.QUICK_MOVE);
				lastAction = "food moved to hotbar";
				return true;
			}
			return false;
		}

		static boolean isFoodProxy(ItemStack st) {
			return isFood(st);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc) || !every(Math.max(2, interval.get()), 0)) {
				return;
			}
			if (menu() != playerMenu()) {
				lastAction = "container open";
				return;
			}
			armorPiecesNow = countArmorPieces();
			loadoutSummary = describeLoadout();
			if (fixOffhand()) {
				return;
			}
			if (fillArmor.get() && fixArmor()) {
				return;
			}
			if (keepWeaponSelected.get() && fixWeapon()) {
				return;
			}
			if (keepFoodHotbar.get() && fixFood()) {
				return;
			}
			lastAction = "loadout ok";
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
			drawText(graphics, "Equipment Manager [debug]", 8, 11, Theme.accent());
			int line = 24;
			drawText(graphics, "Loadout: " + offhandLoadout.get() + "  OK: " + offhandOkNow, 8, line, 0xFFDDDDDD);
			line += 11;
			drawText(graphics, "Offhand: " + itemPath(offHand()) + "  Armor: " + armorPiecesNow + "/4", 8, line, 0xFFAAAAAA);
			line += 11;
			drawText(graphics, "Last: " + lastAction, 8, line, 0xFFAAAAAA);
			line += 11;
			drawText(graphics, "Fixes off/arm/wep: " + offhandFills + "/" + armorFills + "/" + weaponEquips, 8, line, 0xFFAAAAAA);
			line += 11;
			drawText(graphics, "Main: " + itemPath(mainHand()), 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "Interval: " + interval.get() + "t  Food: " + keepFoodHotbar.get() + "  Weapon: " + keepWeaponSelected.get(), 8, line, 0xFF888888);
			line += 11;
			drawText(graphics, "MinWpnDur: " + minWeaponDurability.get() + "%", 8, line, 0xFF666666);
			line += 11;
			drawText(graphics, loadoutSummary, 8, line, 0xFF666666);
			line += 11;
			drawText(graphics, "ArmorFill: " + fillArmor.get() + "  Notify: " + notifyChanges.get(), 8, line, 0xFF555555);
			line += 11;
			drawText(graphics, "Loadout: " + offhandLoadout.get() + "  Interval: " + interval.get() + "t", 8, line, 0xFF555555);
		}
	}

	// =============================================================================
	public static final class ItemSearch extends Module {
		private final Setting.TextSetting query = text("Query", "diamond");
		private final Setting.BoolSetting showCounts = bool("Show Counts", true);
		private final Setting.IntSetting maxResults = int_("Max Results", 8, 1, 20);
		private final Setting.ChoiceSetting matchMode = choice("Match Mode", "Contains", "Contains", "Starts With", "Exact", "Regex");
		private final Setting.BoolSetting caseSensitive = bool("Case Sensitive", false);
		private final Setting.BoolSetting includeArmour = bool("Include Armour Slots", true);
		private final Setting.BoolSetting includeOffhand = bool("Include Offhand", true);
		private final Setting.BoolSetting showTotal = bool("Show Total Count", true);
		private final Setting.BoolSetting matchHoverName = bool("Match Hover Name Too", true);

		private final List<String> cached = new ArrayList<>();
		private long searchesRun;
		private int lastMatchCount;
		private int lastTotalItems;
		private long lastScanMs;
		private String lastQuery = "";
		private boolean lastRegexValid = true;
		private final List<String> recentQueries = new ArrayList<>();

		public ItemSearch() {
			super("Item Search", "Live inventory search: lists matching items with slot numbers and stack counts (edit Query in the GUI).", Category.INVENTORY);
		}

		@Override
		public void onDisable() {
			cached.clear();
		}

		private String normalized(String value) {
			String v = value == null ? "" : value;
			return caseSensitive.get() ? v : v.toLowerCase();
		}

		private boolean matchesText(String candidate, String q, java.util.regex.Pattern regex) {
			if (candidate == null) {
				return false;
			}
			String c = normalized(candidate);
			String needle = normalized(q);
			return switch (matchMode.get()) {
				case "Starts With" -> c.startsWith(needle);
				case "Exact" -> c.equals(needle);
				case "Regex" -> regex != null && regex.matcher(candidate).find();
				default -> c.contains(needle);
			};
		}

		private java.util.regex.Pattern compileRegex(String q) {
			if (!matchMode.get().equals("Regex")) {
				return null;
			}
			try {
				int flags = caseSensitive.get() ? 0 : java.util.regex.Pattern.CASE_INSENSITIVE;
				lastRegexValid = true;
				return java.util.regex.Pattern.compile(q, flags);
			} catch (Throwable t) {
				lastRegexValid = false;
				return null;
			}
		}

		private void noteQuery(String q) {
			if (q == null || q.isEmpty()) {
				return;
			}
			recentQueries.remove(q);
			recentQueries.add(0, q);
			while (recentQueries.size() > 5) {
				recentQueries.remove(recentQueries.size() - 1);
			}
		}

		private String recentQueriesLine() {
			if (recentQueries.isEmpty()) {
				return "Recent: (none)";
			}
			return "Recent: " + String.join(", ", recentQueries);
		}

		private int distinctMatchKinds() {
			java.util.Set<String> kinds = new java.util.HashSet<>();
			for (String line : cached) {
				int colon = line.indexOf(": ");
				if (colon > 0) {
					String rest = line.substring(colon + 2);
					int space = rest.indexOf(' ');
					kinds.add(space > 0 ? rest.substring(0, space) : rest);
				}
			}
			return kinds.size();
		}

		private String slotLabel(int i) {
			if (i >= 36 && i <= 44) {
				return "hotbar " + (i - 35);
			}
			if (i == 45) {
				return "offhand";
			}
			if (i >= 5 && i <= 8) {
				return "armour " + (i - 4);
			}
			return "inv " + (i - 8);
		}

		private boolean slotIncluded(int i) {
			if (i >= 5 && i <= 8) {
				return includeArmour.get();
			}
			if (i == 45) {
				return includeOffhand.get();
			}
			return true;
		}

		private String hoverName(ItemStack stack) {
			try {
				return stack.getHoverName().getString();
			} catch (Throwable ignored) {
				return "";
			}
		}

		private void refreshSearch() {
			long started = System.currentTimeMillis();
			searchesRun++;
			cached.clear();
			String q = query.get() == null ? "" : query.get().trim();
			lastQuery = q;
			noteQuery(q);
			lastMatchCount = 0;
			lastTotalItems = 0;
			if (q.isEmpty()) {
				cached.add("Item Search: set a Query");
				lastScanMs = System.currentTimeMillis() - started;
				return;
			}
			java.util.regex.Pattern regex = compileRegex(q);
			if (matchMode.get().equals("Regex") && regex == null) {
				cached.add("Invalid regex: " + q);
				lastScanMs = System.currentTimeMillis() - started;
				return;
			}
			int totalCount = 0;
			for (int i = 5; i <= 45 && cached.size() < maxResults.get(); i++) {
				if (!slotIncluded(i)) {
					continue;
				}
				ItemStack st = menuStack(i);
				if (st.isEmpty()) {
					continue;
				}
				lastTotalItems++;
				String path = itemPath(st);
				String hover = matchHoverName.get() ? hoverName(st) : "";
				if (matchesText(path, q, regex) || (!hover.isEmpty() && matchesText(hover, q, regex))) {
					lastMatchCount++;
					totalCount += st.getCount();
					cached.add(slotLabel(i) + ": " + path + (showCounts.get() ? " x" + st.getCount() : ""));
				}
			}
			if (cached.isEmpty()) {
				cached.add("No items match '" + q + "'");
			} else if (showTotal.get()) {
				cached.add("Total x" + totalCount + " in " + lastMatchCount + " slots");
			}
			lastScanMs = System.currentTimeMillis() - started;
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc) || !every(10, 0)) {
				return;
			}
			refreshSearch();
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null) {
				return;
			}
			if (cached.isEmpty()) {
				refreshSearch();
			}
			List<String> lines = cached;
			int w = 196;
			int x = graphics.guiWidth() - w - 8;
			int y = graphics.guiHeight() - 20 - (lines.size() + 3) * 10;
			Ctx.fill(graphics, x, y, x + w, y + (lines.size() + 3) * 10 + 6, 0xB0081424);
			Ctx.outline(graphics, x, y, w, (lines.size() + 3) * 10 + 6, Theme.accent());
			String title = "Search '" + lastQuery + "' (" + matchMode.get() + ")";
			Ctx.drawText(graphics, title, x + 4, y + 3, Theme.accent());
			int line = y + 13;
			for (String text : lines) {
				Ctx.drawText(graphics, text, x + 4, line, 0xFFCCCCCC);
				line += 10;
			}
			Ctx.drawText(graphics, "Kinds: " + distinctMatchKinds() + "  RegexOK: " + lastRegexValid, x + 4, line, 0xFF666666);
			line += 10;
			Ctx.drawText(graphics, recentQueriesLine(), x + 4, line, 0xFF666666);
			line += 10;
			Ctx.drawText(graphics, "matches " + lastMatchCount + " / scanned " + lastTotalItems + " in " + lastScanMs + "ms",
					x + 4, line, 0xFF888888);
		}
	}

	// =============================================================================
	public static final class DurabilityMonitor extends Module {
		private final Setting.IntSetting warningPercent = int_("Warning Percent", 25, 1, 90);
		private final Setting.IntSetting criticalPercent = int_("Critical Percent", 10, 1, 50);
		private final Setting.BoolSetting showArmor = bool("Show Armour", true);
		private final Setting.BoolSetting showHeld = bool("Show Held Items", true);
		private final Setting.BoolSetting showHotbar = bool("Show Whole Hotbar", false);
		private final Setting.BoolSetting notify = bool("Notify When Critical", true);
		private final Setting.BoolSetting sortWorstFirst = bool("Sort Worst First", true);
		private final Setting.BoolSetting showBars = bool("Show Bars", true);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private final Set<String> warned = new HashSet<>();
		private long warningsSent;
		private long criticalSeen;
		private String worstLabel = "-";
		private float worstPercent = 100.0f;
		private int trackedNow;
		private String lastAction = "-";

		public DurabilityMonitor() {
			super("Durability Monitor", "Durability bars/warnings for armour and held items; flags pieces about to break.", Category.INVENTORY);
		}

		@Override
		public void onDisable() {
			warned.clear();
			lastAction = "-";
			worstLabel = "-";
			worstPercent = 100.0f;
			trackedNow = 0;
		}

		private float durability(ItemStack s) {
			if (s.isEmpty() || s.getMaxDamage() <= 0) {
				return 1.0f;
			}
			return 1.0f - (float) s.getDamageValue() / s.getMaxDamage();
		}

		private boolean damageable(ItemStack s) {
			return !s.isEmpty() && s.getMaxDamage() > 0;
		}

		private String slotKey(int slot, ItemStack s) {
			return slot + ":" + itemPath(s) + ":" + s.getCount();
		}

		private void checkSlot(int slot, String label) {
			ItemStack s = menuStack(slot);
			float d = durability(s);
			String key = slotKey(slot, s);
			if (d * 100.0f > 50.0f) {
				// Item recovered (repaired/swapped): allow a future warning.
				warned.remove(key);
			}
			if (damageable(s)) {
				trackedNow++;
				float pct = d * 100.0f;
				if (pct < worstPercent) {
					worstPercent = pct;
					worstLabel = label + " " + itemPath(s);
				}
				if (pct <= criticalPercent.get()) {
					criticalSeen++;
				}
				if (pct <= warningPercent.get()) {
					if (notify.get() && warned.add(key)) {
						warningsSent++;
						Notifications.push("Durability critical: " + itemPath(s) + " " + Math.round(pct) + "%");
						PlayerData.logEvent("DurabilityMonitor: " + label + " " + itemPath(s) + " at " + Math.round(pct) + "%");
					}
					lastAction = label + " low (" + Math.round(pct) + "%)";
				}
			}
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc) || !every(10, 0)) {
				return;
			}
			trackedNow = 0;
			worstPercent = 100.0f;
			worstLabel = "-";
			checkSlot(5, "head");
			checkSlot(6, "chest");
			checkSlot(7, "legs");
			checkSlot(8, "boots");
			checkSlot(45, "offhand");
			checkSlot(36 + selectedHotbarIndex(), "hand");
			if (showHotbar.get()) {
				for (int i = 36; i <= 44; i++) {
					checkSlot(i, "hotbar" + (i - 35));
				}
			}
		}

		private static final class Row {
			final String label;
			final float pct;
			final String path;

			Row(String label, float pct, String path) {
				this.label = label;
				this.pct = pct;
				this.path = path;
			}
		}

		private void addRow(List<Row> rows, String label, ItemStack s) {
			if (damageable(s)) {
				rows.add(new Row(label, durability(s) * 100.0f, itemPath(s)));
			}
		}

		private List<Row> collectRows() {
			List<Row> rows = new ArrayList<>();
			if (showArmor.get()) {
				String[] labels = {"head", "chest", "legs", "boots"};
				for (int a = 0; a < 4; a++) {
					addRow(rows, labels[a], menuStack(5 + a));
				}
			}
			if (showHeld.get()) {
				addRow(rows, "hand", mainHand());
				addRow(rows, "off", offHand());
			}
			if (showHotbar.get()) {
				for (int i = 36; i <= 44; i++) {
					addRow(rows, "hb" + (i - 35), menuStack(i));
				}
			}
			if (sortWorstFirst.get()) {
				rows.sort((a, b) -> Float.compare(a.pct, b.pct));
			}
			return rows;
		}

		private int colorFor(float pct) {
			if (pct <= criticalPercent.get()) {
				return 0xFFFF4444;
			}
			if (pct <= warningPercent.get()) {
				return 0xFFFFAA22;
			}
			if (pct <= 50) {
				return 0xFFCCCC66;
			}
			return 0xFF88FF88;
		}

		private void drawBar(GuiGraphicsExtractor graphics, int x, int y, int w, float pct, int color) {
			int filled = Math.round(Math.max(0.0f, Math.min(100.0f, pct)) / 100.0f * w);
			Ctx.fill(graphics, x, y, x + w, y + 3, 0xFF333333);
			if (filled > 0) {
				Ctx.fill(graphics, x, y, x + filled, y + 3, color);
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null) {
				return;
			}
			List<Row> rows = collectRows();
			if (rows.isEmpty()) {
				return;
			}
			int extra = debugHud.get() ? 5 : 0;
			int x = 8;
			int y = graphics.guiHeight() - 16 - (rows.size() + extra) * 10 - 4;
			Ctx.fill(graphics, x, y, x + 210, y + (rows.size() + extra) * 10 + 6, 0xB0081424);
			Ctx.outline(graphics, x, y, 210, (rows.size() + extra) * 10 + 6, Theme.accent());
			int line = y + 3;
			for (Row row : rows) {
				int color = colorFor(row.pct);
				String text = row.label + " " + Math.round(row.pct) + "% " + row.path;
				Ctx.drawText(graphics, text, x + 4, line, color);
				if (showBars.get()) {
					drawBar(graphics, x + 150, line + 3, 54, row.pct, color);
				}
				line += 10;
			}
			if (debugHud.get()) {
				Ctx.drawText(graphics, "Tracked: " + trackedNow + "  Worst: " + worstLabel + " " + Math.round(worstPercent) + "%", x + 4, line, 0xFF888888);
				line += 10;
				Ctx.drawText(graphics, "Warns: " + warningsSent + "  Critical ticks: " + criticalSeen, x + 4, line, 0xFF888888);
				line += 10;
				Ctx.drawText(graphics, "Last: " + lastAction, x + 4, line, 0xFF666666);
				line += 10;
				Ctx.drawText(graphics, "Warn/Crit: " + warningPercent.get() + "% / " + criticalPercent.get() + "%", x + 4, line, 0xFF555555);
				line += 10;
				Ctx.drawText(graphics, "SortWorst: " + sortWorstFirst.get() + "  Bars: " + showBars.get() + "  Hotbar: " + showHotbar.get(), x + 4, line, 0xFF555555);
				line += 10;
				Ctx.drawText(graphics, "Notify: " + notify.get() + "  Armor: " + showArmor.get() + "  Held: " + showHeld.get(), x + 4, line, 0xFF555555);
			}
		}

		private float parsePercent(String line) {
			int start = line.indexOf(' ') + 1;
			int end = line.indexOf('%', start);
			try {
				return Float.parseFloat(line.substring(start, end));
			} catch (Exception e) {
				return 100;
			}
		}
	}
}
