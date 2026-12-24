package com.prestige.modules;

import static com.prestige.core.Ctx.*;

import java.util.ArrayList;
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

		public AutoInventory() {
			super("Auto Inventory", "Housekeeping: consolidates partial stacks and fills empty hotbar slots with useful gear.", Category.INVENTORY);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc) || !every(Math.max(2, interval.get()), 0)) {
				return;
			}
			var menu = playerMenu();
			if (menu == null || menu() != menu) {
				return; // container open: player-menu clicks would desync
			}
			if (consolidate.get()) {
				// Find a partial stack with a matching stack elsewhere and merge via shift-click.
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
							return;
						}
					}
				}
			}
			if (fillHotbar.get()) {
				int emptyHotbar = -1;
				for (int i = 36; i <= 44; i++) {
					if (menuStack(i).isEmpty()) {
						emptyHotbar = i;
						break;
					}
				}
				if (emptyHotbar >= 0) {
					int best = -1;
					int bestScore = -1;
					for (int i = 9; i <= 35; i++) {
						ItemStack s = menuStack(i);
						if (s.isEmpty()) {
							continue;
						}
						int score = (isToolPath(itemPath(s)) ? 100 : 0) + tierScore(itemPath(s)) + (isFood(s) ? 10 : 0);
						if (score > bestScore) {
							bestScore = score;
							best = i;
						}
					}
					if (best >= 0) {
						clickSlot(best, 0, ContainerInput.QUICK_MOVE);
					}
				}
			}
		}
	}

	// =============================================================================
	// 52. Auto Loot
	// =============================================================================
	public static final class AutoLoot extends Module {
		private final Setting.IntSetting delay = int_("Delay Ticks", 2, 1, 20);
		private final Setting.BoolSetting chestsOnly = bool("Chests Only", false);
		private final Setting.BoolSetting reverse = bool("Reverse Order", false);

		private int cursor;
		private int lastContainerId = -1;

		public AutoLoot() {
			super("Auto Loot", "Shift-loots an open container slot by slot until it is empty.", Category.INVENTORY);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			var menu = menu();
			var inv = playerMenu();
			if (menu == null || inv == null || menu == inv) {
				return;
			}
			if (menu.containerId != lastContainerId) {
				lastContainerId = menu.containerId;
				cursor = 0;
			}
			if (chestsOnly.get()) {
				String kind = menu.getClass().getSimpleName().toLowerCase();
				if (!kind.contains("chest") && !kind.contains("container") && !kind.contains("shulker")) {
					return;
				}
			}
			if (!every(Math.max(1, delay.get()), 0)) {
				return;
			}
			int count = menu.slots.size();
			if (count <= 0) {
				return;
			}
			int containerSlots = Math.max(0, count - 36);
			if (containerSlots <= 0) {
				return;
			}
			for (int attempt = 0; attempt < containerSlots; attempt++) {
				int index = reverse.get() ? (containerSlots - 1 - (cursor % containerSlots)) : (cursor % containerSlots);
				cursor++;
				if (!menu.slots.get(index).getItem().isEmpty()) {
					try {
						mc.gameMode.handleContainerInput(menu.containerId, index, 0, ContainerInput.QUICK_MOVE, mc.player);
					} catch (Throwable ignored) {
					}
					return;
				}
			}
		}
	}

	// =============================================================================
	// 53. Auto Tool
	// =============================================================================
	public static final class AutoTool extends Module {
		private final Setting.IntSetting interval = int_("Check Interval", 5, 1, 40);
		private final Setting.ChoiceSetting behaviour = choice("Behaviour", "Match Crosshair Block", "Match Crosshair Block", "Best Pickaxe Always");
		private final Setting.BoolSetting keepSword = bool("Don't Switch Off Sword In Combat Range", false);

		public AutoTool() {
			super("Auto Tool", "Auto-selects the best tool for the block under your crosshair (axe/shovel/pickaxe by block type).", Category.INVENTORY);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc) || !every(Math.max(1, interval.get()), 0)) {
				return;
			}
			if (menu() != playerMenu()) {
				return;
			}
			if (keepSword.get() && CombatModules.isSword(mainHand())) {
				Entity near = nearestTarget(6, true, false, true);
				if (near != null) {
					return;
				}
			}
			int slot;
			if (behaviour.get().equals("Best Pickaxe Always")) {
				slot = bestToolSlotFor("stone");
			} else {
				BlockHitResult hit = crosshairBlock(6);
				if (hit == null || hit.getType() == net.minecraft.world.phys.HitResult.Type.MISS) {
					return;
				}
				String path = blockPathAt(hit.getBlockPos());
				slot = bestToolSlotFor(path);
				if (slot < 0) {
					slot = bestToolSlotFor("stone");
				}
			}
			if (slot < 0) {
				return;
			}
			ItemStack wanted = menuStack(slot);
			if (mainHand().getItem() != wanted.getItem()) {
				CombatModules.equipSlot(slot);
			}
		}
	}

	// =============================================================================
	// 54. Auto Mine
	// =============================================================================
	public static final class AutoMine extends Module {
		private final Setting.ChoiceSetting targetMode = choice("Target", "Crosshair Block", "Crosshair Block", "Nearest Ore", "Nearest Wood", "Nearest Stone");
		private final Setting.DoubleSetting searchRadius = dbl("Search Radius", 12.0, 3.0, 32.0, 1.0);
		private final Setting.DoubleSetting stopDistance = dbl("Stop Distance", 4.0, 1.5, 6.0, 0.5);
		private final Setting.BoolSetting equipTool = bool("Equip Best Tool", true);

		private BlockPos targetPos;
		private int refresh;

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
		}

		private boolean matches(String path) {
			return switch (targetMode.get()) {
				case "Nearest Ore" -> path.contains("_ore") || path.equals("ancient_debris");
				case "Nearest Wood" -> path.contains("log") || path.contains("wood");
				case "Nearest Stone" -> path.contains("stone") || path.contains("deepslate") || path.contains("netherrack");
				default -> false;
			};
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			if (targetMode.get().equals("Crosshair Block")) {
				BlockHitResult hit = crosshairBlock(6);
				targetPos = (hit != null && hit.getType() != net.minecraft.world.phys.HitResult.Type.MISS)
						? hit.getBlockPos() : null;
			} else if (targetPos == null || !every(25, 7) || ++refresh > 40) {
				refresh = 0;
				var found = scanBlocks(mc.player.blockPosition(), searchRadius.get().intValue(), this::matches, 1, 60_000);
				targetPos = found.isEmpty() ? null : found.get(0);
			}
			if (targetPos == null) {
				setKeyDown(mc.options.keyAttack, false);
				return;
			}
			if (!targetMode.get().equals("Crosshair Block") && !matches(blockPathAt(targetPos))) {
				// Target block was mined/broken: re-scan instead of walking to air.
				targetPos = null;
				setKeyDown(mc.options.keyAttack, false);
				return;
			}
			Vec3 centre = Vec3.atCenterOf(targetPos);
			double dist = mc.player.getEyePosition().distanceTo(centre);
			rotateToward(centre, 0.6, true);
			if (equipTool.get() && every(10, 0) && menu() == playerMenu()) {
				int slot = bestToolSlotFor(blockPathAt(targetPos));
				if (slot >= 0 && mainHand().getItem() != menuStack(slot).getItem()) {
					CombatModules.equipSlot(slot);
				}
			}
			if (dist > stopDistance.get()) {
				setKeyDown(mc.options.keyAttack, false);
				Vec3 to = centre.subtract(mc.player.position());
				to = new Vec3(to.x, 0, to.z);
				if (to.lengthSqr() > 1.0E-4) {
					to = to.normalize().scale(0.22);
					Vec3 vel = mc.player.getDeltaMovement();
					mc.player.setDeltaMovement(to.x, vel.y, to.z);
					if (wallInFront(mc.player, 0.8)) {
						jump();
					}
				}
			} else {
				setKeyDown(mc.options.keyAttack, true);
			}
		}
	}

	// =============================================================================
	// 55. Inventory Sorting
	// =============================================================================
	public static final class InventorySorting extends Module {
		private final Setting.ChoiceSetting sortBy = choice("Sort By", "Category", "Category", "Name", "Durability");
		private final Setting.IntSetting interval = int_("Interval Ticks", 8, 2, 60);
		private final Setting.BoolSetting sortHotbar = bool("Also Sort Hotbar", false);

		public InventorySorting() {
			super("Inventory Sorting", "Sorts the main inventory (combat gear first, then tools, armour, consumables) one swap at a time.", Category.INVENTORY);
		}

		private int key(ItemStack s) {
			return switch (sortBy.get()) {
				case "Name" -> itemPath(s).hashCode() & 0xFFFF;
				case "Durability" -> (100 - (s.getMaxDamage() <= 0 ? 0 : (int) (100.0 * s.getDamageValue() / s.getMaxDamage())));
				default -> categoryRank(s) * 1000 - tierScore(itemPath(s));
			};
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc) || !every(Math.max(1, interval.get()), 0)) {
				return;
			}
			if (menu() != playerMenu()) {
				return;
			}
			int from = 9;
			int to = sortHotbar.get() ? 44 : 35;
			for (int i = from; i < to; i++) {
				ItemStack a = menuStack(i);
				ItemStack b = menuStack(i + 1);
				if (a.isEmpty() && !b.isEmpty()) {
					swapMenuSlots(i, i + 1);
					return;
				}
				if (!a.isEmpty() && !b.isEmpty() && key(a) > key(b)) {
					swapMenuSlots(i, i + 1);
					return;
				}
			}
		}
	}

	// =============================================================================
	// 56. Hotbar Manager
	// =============================================================================
	public static final class HotbarManager extends Module {
		private final Setting.ChoiceSetting[] slotTypes = new Setting.ChoiceSetting[9];
		private final Setting.IntSetting interval = int_("Check Interval", 20, 5, 100);

		public HotbarManager() {
			super("Hotbar Manager", "Maintains a fixed hotbar layout: each designated slot always holds its assigned item type.", Category.INVENTORY);
			String[] presets = {"Sword", "Pickaxe", "Axe", "Food", "Potion", "Pearl", "Block", "Shield", "Any"};
			for (int i = 0; i < 9; i++) {
				slotTypes[i] = choice("Slot " + (i + 1), presets[i],
						"Any", "Sword", "Axe", "Pickaxe", "Shovel", "Food", "Potion", "Pearl", "Block", "Shield", "Totem", "Mace");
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

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc) || !every(Math.max(2, interval.get()), 0)) {
				return;
			}
			if (menu() != playerMenu()) {
				return;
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
				int source = -1;
				for (int i = 9; i <= 35 && source < 0; i++) {
					if (matchesType(menuStack(i), type)) {
						source = i;
					}
				}
				for (int i = 36; i <= 44 && source < 0; i++) {
					if (i != menuSlot && matchesType(menuStack(i), type)
							&& slotTypes[i - 36].get().equals("Any")) {
						source = i;
					}
				}
				if (source >= 0) {
					swapMenuSlots(menuSlot, source);
					return;
				}
			}
		}
	}

	// =============================================================================
	// 57. Armor Manager
	// =============================================================================
	public static final class ArmorManager extends Module {
		private final Setting.IntSetting durabilityPercent = int_("Replace Below Percent", 25, 1, 90);
		private final Setting.BoolSetting equipMissing = bool("Equip Missing Pieces", true);
		private final Setting.IntSetting interval = int_("Check Interval", 10, 2, 60);

		private int cursor;

		public ArmorManager() {
			super("Armor Manager", "Swaps in the best spare armour when a worn piece's durability runs low (and fills empty slots).", Category.INVENTORY);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc) || !every(Math.max(1, interval.get()), 0)) {
				return;
			}
			if (menu() != playerMenu()) {
				return;
			}
			int[] armourMenuSlots = {5, 6, 7, 8};
			String[] suffixes = {"_helmet", "_chestplate", "_leggings", "_boots"};
			int idx = cursor % 4;
			cursor++;
			int menuSlot = armourMenuSlots[idx];
			String suffix = suffixes[idx];
			ItemStack current = menuStack(menuSlot);
			boolean needs = current.isEmpty() && equipMissing.get();
			if (!current.isEmpty() && current.getMaxDamage() > 0) {
				float remaining = 1.0f - (float) current.getDamageValue() / current.getMaxDamage();
				needs = remaining * 100.0f <= durabilityPercent.get();
			}
			if (!needs) {
				return;
			}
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
	// 58. Equipment Manager
	// =============================================================================
	public static final class EquipmentManager extends Module {
		private final Setting.ChoiceSetting offhandLoadout = choice("Offhand Loadout", "Totem", "Totem", "Shield", "Pearl", "None");
		private final Setting.IntSetting interval = int_("Check Interval", 30, 5, 100);
		private final Setting.BoolSetting fillArmor = bool("Fill Empty Armour Slots", true);
		private final Setting.BoolSetting keepWeaponSelected = bool("Keep Best Weapon Selected", false);

		public EquipmentManager() {
			super("Equipment Manager", "Maintains your full loadout: offhand item, complete armour, and (optionally) best weapon in hand.", Category.INVENTORY);
		}

		private boolean offhandMatches() {
			return switch (offhandLoadout.get()) {
				case "Totem" -> CombatModules.isTotem(offHand());
				case "Shield" -> CombatModules.isShield(offHand());
				case "Pearl" -> itemPath(offHand()).contains("ender_pearl");
				default -> true;
			};
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc) || !every(Math.max(2, interval.get()), 0)) {
				return;
			}
			if (menu() != playerMenu()) {
				return;
			}
			switch (offhandLoadout.get()) {
				case "Totem" -> ensureInOffHand(CombatModules::isTotem);
				case "Shield" -> ensureInOffHand(CombatModules::isShield);
				case "Pearl" -> ensureInOffHand(s -> itemPath(s).contains("ender_pearl"));
				default -> {
				}
			}
			if (fillArmor.get()) {
				int[] armourMenuSlots = {5, 6, 7, 8};
				String[] suffixes = {"_helmet", "_chestplate", "_leggings", "_boots"};
				for (int a = 0; a < 4; a++) {
					if (!menuStack(armourMenuSlots[a]).isEmpty()) {
						continue;
					}
					final String suffix = suffixes[a];
					int best = CombatModules.bestSlot(s -> itemPath(s).endsWith(suffix));
					if (best >= 0 && best != armourMenuSlots[a]) {
						swapMenuSlots(armourMenuSlots[a], best);
						return;
					}
				}
			}
			if (keepWeaponSelected.get()) {
				int bs = CombatModules.bestSlot(s -> CombatModules.isSword(s) || CombatModules.isAxe(s) || CombatModules.isMace(s));
				if (bs >= 0 && tierScore(itemPath(menuStack(bs))) > tierScore(itemPath(mainHand()))) {
					CombatModules.equipSlot(bs);
				}
			}
		}
	}

	// =============================================================================
	// 59. Item Search
	// =============================================================================
	public static final class ItemSearch extends Module {
		private final Setting.TextSetting query = text("Query", "diamond");
		private final Setting.BoolSetting showCounts = bool("Show Counts", true);
		private final Setting.IntSetting maxResults = int_("Max Results", 8, 1, 20);

		private final List<String> cached = new ArrayList<>();

		public ItemSearch() {
			super("Item Search", "Live inventory search: lists matching items with slot numbers and stack counts (edit Query in the GUI).", Category.INVENTORY);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc) || !every(10, 0)) {
				return;
			}
			refreshSearch();
		}

		private void refreshSearch() {
			cached.clear();
			String q = query.get() == null ? "" : query.get().trim().toLowerCase();
			if (q.isEmpty()) {
				cached.add("Item Search: set a Query");
				return;
			}
			for (int i = 5; i <= 45 && cached.size() < maxResults.get(); i++) {
				ItemStack s = menuStack(i);
				if (s.isEmpty()) {
					continue;
				}
				String hover = "";
				try {
					hover = s.getHoverName().getString().toLowerCase();
				} catch (Throwable ignored) {
				}
				if (itemPath(s).contains(q) || hover.contains(q)) {
					String where = i >= 36 && i <= 44 ? "hotbar " + (i - 35) : i == 45 ? "offhand" : "inv " + (i - 8);
					cached.add(where + ": " + itemPath(s) + (showCounts.get() ? " x" + s.getCount() : ""));
				}
			}
			if (cached.isEmpty()) {
				cached.add("No items match '" + q + "'");
			}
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
			int x = graphics.guiWidth() - 180;
			int y = graphics.guiHeight() - 20 - lines.size() * 10;
			Ctx.fill(graphics, x, y, x + 172, y + lines.size() * 10 + 6, 0xB0101016);
			Ctx.outline(graphics, x, y, 172, lines.size() * 10 + 6, Theme.accent());
			int line = y + 3;
			for (String text : lines) {
				Ctx.drawText(graphics, text, x + 4, line, 0xFFCCCCCC);
				line += 10;
			}
		}
	}

	// =============================================================================
	// 60. Durability Monitor
	// =============================================================================
	public static final class DurabilityMonitor extends Module {
		private final Setting.IntSetting warningPercent = int_("Warning Percent", 25, 1, 90);
		private final Setting.BoolSetting showArmor = bool("Show Armour", true);
		private final Setting.BoolSetting showHeld = bool("Show Held Items", true);
		private final Setting.BoolSetting notify = bool("Notify When Critical", true);

		private final Set<String> warned = new HashSet<>();

		public DurabilityMonitor() {
			super("Durability Monitor", "Durability bars/warnings for armour and held items; flags pieces about to break.", Category.INVENTORY);
		}

		private float durability(ItemStack s) {
			if (s.isEmpty() || s.getMaxDamage() <= 0) {
				return 1.0f;
			}
			return 1.0f - (float) s.getDamageValue() / s.getMaxDamage();
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc) || !every(10, 0)) {
				return;
			}
			int[] slots = {5, 6, 7, 8, 45, 36 + selectedHotbarIndex()};
			for (int slot : slots) {
				ItemStack s = menuStack(slot);
				float d = durability(s);
				String key = slot + ":" + itemPath(s);
				if (d * 100.0f > 50.0f) {
					// Item recovered (repaired/swapped): allow a future warning.
					warned.remove(key);
				}
				if (!s.isEmpty() && s.getMaxDamage() > 0 && d * 100.0f <= warningPercent.get()) {
					if (notify.get() && warned.add(key)) {
						Notifications.push("Durability critical: " + itemPath(s) + " " + Math.round(d * 100) + "%");
					}
				}
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null) {
				return;
			}
			List<String> lines = new ArrayList<>();
			if (showArmor.get()) {
				String[] labels = {"head", "chest", "legs", "boots"};
				for (int a = 0; a < 4; a++) {
					ItemStack s = menuStack(5 + a);
					if (!s.isEmpty() && s.getMaxDamage() > 0) {
						lines.add(labels[a] + " " + Math.round(durability(s) * 100) + "% " + itemPath(s));
					}
				}
			}
			if (showHeld.get()) {
				ItemStack main = mainHand();
				if (!main.isEmpty() && main.getMaxDamage() > 0) {
					lines.add("hand " + Math.round(durability(main) * 100) + "% " + itemPath(main));
				}
				ItemStack off = offHand();
				if (!off.isEmpty() && off.getMaxDamage() > 0) {
					lines.add("off " + Math.round(durability(off) * 100) + "% " + itemPath(off));
				}
			}
			if (lines.isEmpty()) {
				return;
			}
			int x = 8;
			int y = graphics.guiHeight() - 16 - lines.size() * 10;
			Ctx.fill(graphics, x, y, x + 190, y + lines.size() * 10 + 4, 0xB0101016);
			int line = y + 2;
			for (String text : lines) {
				float d = parsePercent(text);
				int color = d <= warningPercent.get() ? 0xFFFF4444 : d <= 50 ? 0xFFFFAA22 : 0xFFCCCCCC;
				Ctx.drawText(graphics, text, x + 4, line, color);
				line += 10;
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
