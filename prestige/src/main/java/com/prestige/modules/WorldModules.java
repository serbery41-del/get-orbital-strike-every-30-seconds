package com.prestige.modules;

import static com.prestige.core.Ctx.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.stream.Stream;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import com.prestige.core.Category;
import com.prestige.core.ConfigManager;
import com.prestige.core.Ctx;
import com.prestige.core.Module;
import com.prestige.core.PlayerData;
import com.prestige.core.SchematicParser;
import com.prestige.core.Setting;
import com.prestige.core.Theme;

/** World modules 76–85. */
public final class WorldModules {
	private WorldModules() {
	}

	static Predicate<ItemStack> buildingBlock(String choice) {
		return switch (choice) {
			case "Obsidian" -> s -> itemPath(s).equals("obsidian");
			case "Cobblestone" -> s -> itemPath(s).equals("cobblestone");
			case "Deepslate" -> s -> itemPath(s).equals("deepslate") || itemPath(s).equals("cobbled_deepslate");
			case "Netherrack" -> s -> itemPath(s).equals("netherrack");
			default -> s -> !s.isEmpty() && (itemPath(s).contains("obsidian") || itemPath(s).contains("cobblestone")
					|| itemPath(s).contains("deepslate") || itemPath(s).contains("netherrack")
					|| itemPath(s).contains("planks") || itemPath(s).contains("stone_bricks"));
		};
	}

	// =============================================================================
	// 76. Block Interaction
	// =============================================================================
	public static final class BlockInteraction extends Module {
		private final Setting.BoolSetting autoInteract = bool("Auto Interact", true);
		private final Setting.IntSetting interval = int_("Interact Interval", 12, 2, 100);
		private final Setting.BoolSetting showInfo = bool("Show Target Block Info", true);
		private final Setting.ChoiceSetting interactKind = choice("Interactables", "Non-GUI Blocks", "Non-GUI Blocks", "All Blocks");
		private final Setting.DoubleSetting maxRange = dbl("Max Range", 6.0, 3.0, 12.0, 0.5);
		private final Setting.BoolSetting requireUseHeld = bool("Require Use Key Held", false);
		private final Setting.BoolSetting highlightInteractable = bool("Highlight Interactable", true);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private int timer;
		private long interactions;
		private long attempts;
		private long skippedGui;
		private long skippedKind;
		private String lastInteractName = "-";
		private int lastInteractTick = -1;
		private String lastTargetPath = "-";
		private boolean lastTargetInteractable;
		private final java.util.Set<String> distinctPaths = new java.util.HashSet<>();
		private String nearestScanName = "-";
		private double nearestScanDist = -1;

		public BlockInteraction() {
			super("Block Interaction", "Shows targeted-block info and auto-uses interactable blocks (doors, buttons, levers, chests...) while looking at them.", Category.WORLD);
		}

		@Override
		public void onDisable() {
			timer = 0;
			lastTargetPath = "-";
			lastTargetInteractable = false;
		}

		static boolean isGuiBlock(String path) {
			return path.contains("chest") || path.contains("bed") || path.contains("crafting_table")
					|| path.contains("furnace") || path.contains("anvil") || path.contains("enchanting_table")
					|| path.contains("ender_chest") || path.contains("shulker_box");
		}

		static boolean isInteractable(String path) {
			return path.contains("door") || path.contains("trapdoor") || path.contains("button")
					|| path.contains("lever") || path.contains("fence_gate") || path.contains("chest")
					|| path.contains("bed") || path.contains("crafting_table") || path.contains("furnace")
					|| path.contains("anvil") || path.contains("enchanting_table");
		}

		private boolean kindAllows(String path) {
			if (!isInteractable(path)) {
				skippedKind++;
				return false;
			}
			if (interactKind.get().equals("Non-GUI Blocks") && isGuiBlock(path)) {
				skippedGui++;
				return false; // do not loop-open chests/tables the player just closed
			}
			return true;
		}

		private boolean gateOpen(Minecraft mc) {
			if (!autoInteract.get()) {
				return false;
			}
			return !requireUseHeld.get() || isKeyDown(mc.options.keyUse);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			lastTargetInteractable = false;
			if (timer > 0) {
				timer--;
				return;
			}
			BlockHitResult hit = crosshairBlock(maxRange.get());
			if (hit == null || hit.getType() == net.minecraft.world.phys.HitResult.Type.MISS) {
				lastTargetPath = "-";
				return;
			}
			String path = blockPathAt(hit.getBlockPos());
			lastTargetPath = path;
			lastTargetInteractable = isInteractable(path);
			if (tickCount % 20 == 0) {
				scanNearest(mc);
			}
			if (!gateOpen(mc)) {
				return;
			}
			if (!kindAllows(path)) {
				return;
			}
			attempts++;
			if (useOnBlock(hit.getBlockPos(), hit.getDirection())) {
				if (firstInteractTick < 0) {
					firstInteractTick = tickCount;
				}
				interactions++;
				distinctPaths.add(path);
				lastInteractName = path;
				lastInteractTick = tickCount;
				timer = interval.get();
			}
		}

		private void scanNearest(Minecraft mc) {
			nearestScanName = "-";
			nestScanReset();
			try {
				java.util.List<BlockPos> hits = scanBlocks(mc.player.blockPosition(), (int) Math.ceil(maxRange.get()), BlockInteraction::isInteractable, 24, 20000);
				double best = -1;
				for (BlockPos bp : hits) {
					double d = mc.player.position().distanceTo(Vec3.atCenterOf(bp));
					if (best < 0 || d < best) {
						best = d;
						nearestScanDist = d;
						nearestScanName = blockPathAt(bp);
					}
				}
			} catch (Throwable ignored) {
			}
		}

		private void nestScanReset() {
			nearestScanDist = -1;
		}

		private int firstInteractTick = -1;

		private double interactionsPerMin() {
			if (firstInteractTick < 0 || tickCount <= firstInteractTick) {
				return 0;
			}
			double mins = (tickCount - firstInteractTick) / 1200.0;
			return mins <= 0 ? 0 : interactions / mins;
		}

		private String distinctText() {
			StringBuilder sb = new StringBuilder();
			for (String path : distinctPaths) {
				if (sb.length() > 0) {
					sb.append(", ");
				}
				sb.append(path);
				if (sb.length() > 60) {
					break;
				}
			}
			return sb.length() == 0 ? "(none)" : sb.toString();
		}

		private String agoText() {
			if (lastInteractTick < 0) {
				return "never";
			}
			int secs = Math.max(0, (tickCount - lastInteractTick) / 20);
			return secs < 2 ? "just now" : secs + "s ago";
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null) {
				return;
			}
			BlockHitResult hit = crosshairBlock(maxRange.get());
			if (hit != null && hit.getType() != net.minecraft.world.phys.HitResult.Type.MISS) {
				BlockPos pos = hit.getBlockPos();
				String path = blockPathAt(pos);
				if (highlightInteractable.get() && isInteractable(path)) {
					Ctx.drawProjectedBlock(mc, graphics, pos, Theme.accent());
				}
				if (showInfo.get()) {
					String text = path + " @ " + pos.getX() + "," + pos.getY() + "," + pos.getZ()
							+ " face " + hit.getDirection().getName();
					int x = graphics.guiWidth() / 2 - textWidth(text) / 2;
					int y = graphics.guiHeight() / 2 + 30;
					Ctx.fill(graphics, x - 5, y - 3, x + textWidth(text) + 5, y + 11, 0xB0101016);
					Ctx.drawText(graphics, text, x, y, isInteractable(path) ? Theme.accent() : 0xFFCCCCCC);
				}
			}
			if (debugHud.get()) {
				int w = 210;
				int h = 122;
				int x = 4;
				int y = 8;
				Ctx.fill(graphics, x, y, x + w, y + h, 0xB0081424);
				Ctx.outline(graphics, x, y, w, h, Theme.accent());
				Ctx.drawText(graphics, "Block Interaction [debug]", x + 4, y + 3, Theme.accent());
				int line = y + 15;
				Ctx.drawText(graphics, "Interactions: " + interactions + "  Attempts: " + attempts, x + 4, line, 0xFFDDDDDD);
				line += 11;
				Ctx.drawText(graphics, "Skipped GUI: " + skippedGui + "  Other: " + skippedKind, x + 4, line, 0xFFAAAAAA);
				line += 11;
				Ctx.drawText(graphics, "Target: " + lastTargetPath + (lastTargetInteractable ? " (interactable)" : ""), x + 4, line, 0xFF888888);
				line += 11;
				Ctx.drawText(graphics, "Last: " + lastInteractName + " " + agoText() + "  Cooldown: " + timer, x + 4, line, 0xFF666666);
				line += 11;
				Ctx.drawText(graphics, "Kind: " + interactKind.get() + "  Range: " + maxRange.get(), x + 4, line, 0xFF555555);
				line += 11;
				Ctx.drawText(graphics, "Distinct: " + distinctPaths.size() + "  ScanNear: " + nearestScanName + " " + (nearestScanDist < 0 ? "-" : formatDistance(nearestScanDist) + "m"), x + 4, line, 0xFF444444);
				line += 11;
				Ctx.drawText(graphics, "Rate " + String.format("%.1f", interactionsPerMin()) + "/min  " + distinctText(), x + 4, line, 0xFF333333);
			}
		}
	}


	// =============================================================================
	public static final class Scaffold extends Module {
		private final Setting.ChoiceSetting block = choice("Block", "Any Building Block", "Any Building Block", "Obsidian", "Cobblestone", "Deepslate", "Netherrack");
		private final Setting.IntSetting delay = int_("Delay Ticks", 2, 0, 20);
		private final Setting.BoolSetting extendForward = bool("Extend Forward", true);
		private final Setting.BoolSetting extendSideways = bool("Extend Sideways", false);
		private final Setting.BoolSetting rotate = bool("Rotate", true);
		private final Setting.BoolSetting onlyWhileMoving = bool("Only While Moving", true);
		private final Setting.BoolSetting towerWithJump = bool("Tower (Jump+Shift)", false);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);
		private final Setting.BoolSetting requireLookDown = bool("Require Looking Down", false);
		private final Setting.DoubleSetting lookDownPitch = dbl("Look-Down Pitch Degrees", 45.0, 10.0, 89.0, 5.0);

		private int timer;
		private int previousSlot = -1;
		private long placed;
		private long failedNoFace;
		private long failedNoBlock;
		private long towerPlaced;
		private String lastBlockName = "-";
		private boolean lastWasTower;
		private BlockPos lastPlacedCell;
		private Vec3 lastPlayerPos;
		private double travelled;
		private int firstPlaceTick = -1;

		public Scaffold() {
			super("Scaffold", "Bridges automatically: places blocks beneath (and ahead of) you while you walk over gaps; optional sideways bridge and jump-tower.", Category.WORLD);
		}

		@Override
		public void onDisable() {
			if (previousSlot >= 0) {
				selectHotbar(previousSlot);
				previousSlot = -1;
			}
		}

		private boolean isMoving(Minecraft mc) {
			return isKeyDown(mc.options.keyUp) || isKeyDown(mc.options.keyLeft) || isKeyDown(mc.options.keyRight)
					|| isKeyDown(mc.options.keyDown);
		}

		private boolean pitchGate(Minecraft mc) {
			if (!requireLookDown.get()) {
				return true;
			}
			return mc.player.getXRot() >= lookDownPitch.get();
		}

		private void trackTravel(Minecraft mc) {
			Vec3 now = mc.player.position();
			if (lastPlayerPos != null) {
				travelled += now.distanceTo(lastPlayerPos);
			}
			lastPlayerPos = now;
		}

		private double placementsPerMin() {
			if (firstPlaceTick < 0 || tickCount <= firstPlaceTick) {
				return 0;
			}
			double mins = (tickCount - firstPlaceTick) / 1200.0;
			return mins <= 0 ? 0 : placed / mins;
		}

		private boolean towering(Minecraft mc) {
			return towerWithJump.get() && isKeyDown(mc.options.keyJump) && isKeyDown(mc.options.keyShift);
		}

		private void addTargetCells(Minecraft mc, BlockPos under, List<BlockPos> cells) {
			if (isAir(under)) {
				cells.add(under);
			}
			if (extendForward.get()) {
				Vec3 vel = mc.player.getDeltaMovement();
				double len = Math.hypot(vel.x, vel.z);
				if (len > 0.01) {
					int dx = Math.round((float) (vel.x / len));
					int dz = Math.round((float) (vel.z / len));
					BlockPos front = under.offset(dx, 0, dz);
					if (isAir(front)) {
						cells.add(front);
					}
				}
			}
			if (extendSideways.get()) {
				Vec3 look = lookVector(mc.player);
				int sx = Math.abs(look.x) > Math.abs(look.z) ? 0 : (look.x >= 0 ? 1 : -1);
				int sz = Math.abs(look.x) > Math.abs(look.z) ? (look.z >= 0 ? 1 : -1) : 0;
				// Sideways = perpendicular to the dominant facing axis.
				int px = sz;
				int pz = sx;
				if (isKeyDown(mc.options.keyLeft)) {
					BlockPos side = under.offset(px, 0, pz);
					if (isAir(side)) {
						cells.add(side);
					}
				}
				if (isKeyDown(mc.options.keyRight)) {
					BlockPos side = under.offset(-px, 0, -pz);
					if (isAir(side)) {
						cells.add(side);
					}
				}
			}
		}

		private boolean tryPlace(Minecraft mc, BlockPos cell, boolean tower) {
			if (previousSlot < 0) {
				previousSlot = selectedHotbarIndex();
			}
			if (!CombatModules.equipBest(buildingBlock(block.get()))) {
				failedNoBlock++;
				return false;
			}
			lastBlockName = itemPath(mainHand());
			BlockHitResult face = findPlacementFace(cell);
			if (face == null) {
				failedNoFace++;
				return false;
			}
			if (rotate.get()) {
				rotateToward(Vec3.atCenterOf(cell), 1.0, true);
			}
			if (useOnBlock(face.getBlockPos(), face.getDirection())) {
				if (firstPlaceTick < 0) {
					firstPlaceTick = tickCount;
				}
				placed++;
				if (tower) {
					towerPlaced++;
				}
				lastWasTower = tower;
				lastPlacedCell = cell;
				timer = delay.get();
				return true;
			}
			return false;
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
			if (mc.player.isInWater() || mc.player.isInLava()) {
				return;
			}
			trackTravel(mc);
			if (!pitchGate(mc)) {
				return;
			}
			boolean tower = towering(mc);
			boolean moving = isMoving(mc);
			if (onlyWhileMoving.get() && !moving && !tower) {
				return;
			}
			BlockPos under = BlockPos.containing(mc.player.getX(), mc.player.getY() - 0.6, mc.player.getZ());
			List<BlockPos> cells = new ArrayList<>();
			addTargetCells(mc, under, cells);
			if (tower && cells.isEmpty() && isAir(under)) {
				cells.add(under);
			}
			for (BlockPos cell : cells) {
				if (tryPlace(mc, cell, tower)) {
					return;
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
			Ctx.drawText(graphics, "Scaffold [debug]", x + 4, y + 3, Theme.accent());
			int line = y + 15;
			Ctx.drawText(graphics, "Placed: " + placed + "  Tower: " + towerPlaced, x + 4, line, 0xFFDDDDDD);
			line += 11;
			Ctx.drawText(graphics, "No face: " + failedNoFace + "  No block: " + failedNoBlock, x + 4, line, 0xFFAAAAAA);
			line += 11;
			Ctx.drawText(graphics, "Block: " + lastBlockName + "  Choice: " + block.get(), x + 4, line, 0xFF888888);
			line += 11;
			Ctx.drawText(graphics, "Last tower: " + lastWasTower + "  Cell: " + (lastPlacedCell == null ? "-" : lastPlacedCell.toShortString()), x + 4, line, 0xFF666666);
			line += 11;
			Ctx.drawText(graphics, "Delay: " + delay.get() + "  Timer: " + timer + "  Moving: " + isMoving(mc), x + 4, line, 0xFF555555);
			line += 11;
			Ctx.drawText(graphics, "Travelled: " + Math.round(travelled) + "m  PitchGate: " + pitchGate(mc), x + 4, line, 0xFF444444);
			line += 11;
			Ctx.drawText(graphics, "Rate " + String.format("%.1f", placementsPerMin()) + "/min  Pitch: " + Math.round(mc.player.getXRot()) + "°", x + 4, line, 0xFF333333);
		}
	}


	// =============================================================================
	public static final class FastPlace extends Module {
		private final Setting.IntSetting cooldownTicks = int_("Use Cooldown Ticks", 0, 0, 4);
		private final Setting.BoolSetting repeatWhileHeld = bool("Repeat While Use Held", true);
		private final Setting.BoolSetting blocksOnly = bool("Blocks Only", true);
		private final Setting.DoubleSetting range = dbl("Crosshair Range", 6.0, 3.0, 16.0, 0.5);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private long placements;
		private long blockedGui;
		private long blockedKind;
		private long misses;
		private int placementsThisSecond;
		private int peakRate;
		private final java.util.Deque<Integer> rateHistory = new java.util.ArrayDeque<>();
		private final java.util.Map<String, Integer> byBlock = new java.util.HashMap<>();
		private int streak;
		private int bestStreak;
		private int lastPlaceTick = -1;
		private String lastPlaceTarget = "-";

		public FastPlace() {
			super("Fast Place", "Removes the item-use cooldown and (optionally) re-issues placement every tick while Use is held, with rate tracking.", Category.WORLD);
		}

		@Override
		public void onDisable() {
			setIntField(mc(), "itemUseCooldown", 0);
		}

		private void sampleSecond() {
			rateHistory.addLast(placementsThisSecond);
			while (rateHistory.size() > 40) {
				rateHistory.pollFirst();
			}
			peakRate = Math.max(peakRate, placementsThisSecond);
			placementsThisSecond = 0;
		}

		private double averageRate() {
			if (rateHistory.isEmpty()) {
				return 0;
			}
			long sum = 0;
			for (int v : rateHistory) {
				sum += v;
			}
			return sum / (double) rateHistory.size();
		}

		private boolean heldGate(Minecraft mc) {
			return !repeatWhileHeld.get() || isKeyDown(mc.options.keyUse);
		}

		private String agoText() {
			if (lastPlaceTick < 0) {
				return "never";
			}
			int secs = Math.max(0, (tickCount - lastPlaceTick) / 20);
			return secs < 2 ? "just now" : secs + "s ago";
		}

		private void drawStreakBar(GuiGraphicsExtractor graphics, int x, int y, int w) {
			int cap = 20;
			int filled = Math.max(0, Math.min(w, w * streak / cap));
			Ctx.fill(graphics, x, y, x + w, y + 3, 0xFF333340);
			if (filled > 0) {
				Ctx.fill(graphics, x, y, x + filled, y + 3, Theme.accent());
			}
		}

		private String cooldownText() {
			return "cd " + cooldownTicks.get() + "t applied";
		}

		private String crosshairText() {
			try {
				BlockHitResult hit = crosshairBlock(range.get());
				if (hit == null || hit.getType() == net.minecraft.world.phys.HitResult.Type.MISS) {
					return "--";
				}
				return blockPathAt(hit.getBlockPos());
			} catch (Throwable t) {
				return "--";
			}
		}

		private String summaryLine() {
			return placements + " placed · " + byBlock.size() + " kinds · peak " + peakRate + "/s";
		}

		private String topBlockText() {
			String best = "-";
			int bestN = 0;
			for (Map.Entry<String, Integer> e : byBlock.entrySet()) {
				if (e.getValue() > bestN) {
					bestN = e.getValue();
					best = e.getKey() + " x" + bestN;
				}
			}
			return best;
		}

		private void drawRateGraph(GuiGraphicsExtractor graphics, int gx, int gy) {
			int gw = 190;
			int gh = 16;
			Ctx.fill(graphics, gx, gy, gx + gw, gy + gh, 0xB0101016);
			int i = 0;
			for (int v : rateHistory) {
				int bh = Math.max(1, Math.min(gh, v * 2));
				Ctx.fill(graphics, gx + i * 4, gy + gh - bh, gx + i * 4 + 3, gy + gh, Theme.accent());
				i++;
				if (i >= 46) {
					break;
				}
			}
		}

		private boolean targetGate(BlockHitResult hit) {
			if (hit == null || hit.getType() == net.minecraft.world.phys.HitResult.Type.MISS) {
				misses++;
				return false;
			}
			if (blocksOnly.get() && !buildingBlock("Any Building Block").test(mainHand())) {
				blockedKind++;
				return false;
			}
			if (BlockInteraction.isGuiBlock(blockPathAt(hit.getBlockPos()))) {
				blockedGui++;
				return false; // placing against a chest would just re-open it
			}
			return true;
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc) || mc == null) {
				return;
			}
			if (tickCount % 20 == 0) {
				sampleSecond();
			}
			setIntField(mc, "itemUseCooldown", cooldownTicks.get());
			if (!heldGate(mc)) {
				streak = 0;
				return;
			}
			BlockHitResult hit = crosshairBlock(range.get());
			if (!targetGate(hit)) {
				return;
			}
			if (useOnBlock(hit.getBlockPos(), hit.getDirection())) {
				placements++;
				placementsThisSecond++;
				streak++;
				bestStreak = Math.max(bestStreak, streak);
				byBlock.merge(blockPathAt(hit.getBlockPos()), 1, Integer::sum);
				lastPlaceTick = tickCount;
				lastPlaceTarget = blockPathAt(hit.getBlockPos());
			} else {
				streak = 0;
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
			int h = 155;
			int x = 4;
			int y = 8;
			Ctx.fill(graphics, x, y, x + w, y + h, 0xB0081424);
			Ctx.outline(graphics, x, y, w, h, Theme.accent());
			Ctx.drawText(graphics, "Fast Place [debug]", x + 4, y + 3, Theme.accent());
			int line = y + 15;
			Ctx.drawText(graphics, "Placements: " + placements + "  Rate: " + placementsThisSecond + "/s", x + 4, line, 0xFFDDDDDD);
			line += 11;
			Ctx.drawText(graphics, "Peak: " + peakRate + "  Avg: " + String.format("%.1f", averageRate()), x + 4, line, 0xFFAAAAAA);
			line += 11;
			Ctx.drawText(graphics, "Blocked GUI: " + blockedGui + "  Kind: " + blockedKind + "  Miss: " + misses, x + 4, line, 0xFF888888);
			line += 11;
			Ctx.drawText(graphics, "Cooldown set: " + cooldownTicks.get() + "  Held: " + heldGate(mc) + "  " + cooldownText(), x + 4, line, 0xFF666666);
			line += 11;
			Ctx.drawText(graphics, "Range: " + range.get() + "  Held-item: " + itemPath(mainHand()), x + 4, line, 0xFF555555);
			line += 11;
			Ctx.drawText(graphics, "Streak: " + streak + "  Best: " + bestStreak + "  Top: " + topBlockText(), x + 4, line, 0xFF444444);
			line += 11;
			Ctx.drawText(graphics, summaryLine() + "  Last " + lastPlaceTarget + " " + agoText(), x + 4, line, 0xFF333333);
			line += 11;
			Ctx.drawText(graphics, "Aiming: " + crosshairText() + "  Kinds: " + byBlock.size(), x + 4, line, 0xFF222222);
			if (placements > 0) {
				line += 11;
				Ctx.drawText(graphics, "OK", x + 4, line, 0xFF111111);
			}
			line += 11;
			drawStreakBar(graphics, x + 4, line, w - 8);
			line += 3;
			line += 11;
			drawRateGraph(graphics, x + 4, line);
		}
	}


	// =============================================================================
	public static final class FastBreak extends Module {
		private final Setting.IntSetting extraClicks = int_("Extra Break Calls", 3, 1, 10);
		private final Setting.BoolSetting requireAttackHeld = bool("Require Attack Held", true);
		private final Setting.DoubleSetting range = dbl("Range", 6.0, 3.0, 8.0, 0.5);
		private final Setting.BoolSetting onlyCorrectTool = bool("Only With Correct Tool", false);
		private final Setting.IntSetting tickLimit = int_("Stop After Ticks On Block (0=off)", 0, 0, 400);
		private final Setting.BoolSetting showTarget = bool("Highlight Target Block", true);
		private final Setting.BoolSetting swingVisual = bool("Swing Hand Visual", false);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private long bursts;
		private long totalCalls;
		private long blocksTargeted;
		private long stoppedByLimit;
		private int sameBlockTicks;
		private BlockPos lastTarget;
		private String lastTargetPath = "-";
		private final java.util.Map<String, Integer> brokenKinds = new java.util.HashMap<>();
		private String lastBroken = "-";
		private int firstBurstTick = -1;

		public FastBreak() {
			super("Fast Break", "Accelerates block breaking by issuing extra vanilla break-progress updates per tick, with per-block tick limits and tracking.", Category.WORLD);
		}

		@Override
		public void onDisable() {
			sameBlockTicks = 0;
			lastTarget = null;
			lastTargetPath = "-";
		}

		private boolean heldGate(Minecraft mc) {
			return !requireAttackHeld.get() || isKeyDown(mc.options.keyAttack);
		}

		private boolean toolGate(BlockHitResult hit) {
			if (!onlyCorrectTool.get()) {
				return true;
			}
			int slot = InventoryModules.bestToolSlotFor(blockPathAt(hit.getBlockPos()));
			return slot < 0 || mainHand().getItem() == menuStack(slot).getItem();
		}

		private boolean limitReached() {
			return tickLimit.get() > 0 && sameBlockTicks >= tickLimit.get();
		}

		private int hardnessTicks(String path) {
			if (path.contains("bedrock") || path.contains("barrier")) {
				return Integer.MAX_VALUE;
			}
			if (path.contains("obsidian") || path.contains("ancient_debris") || path.contains("_ore")) {
				return 220;
			}
			if (path.contains("stone") || path.contains("deepslate") || path.contains("netherrack")) {
				return 150;
			}
			if (path.contains("log") || path.contains("wood") || path.contains("planks")) {
				return 90;
			}
			if (path.contains("dirt") || path.contains("sand") || path.contains("gravel") || path.contains("snow")) {
				return 35;
			}
			if (path.contains("leaves") || path.contains("wool")) {
				return 12;
			}
			return 60;
		}

		private int progressPct() {
			int est = hardnessTicks(lastTargetPath);
			if (est == Integer.MAX_VALUE || est <= 0) {
				return 0;
			}
			return Math.min(100, sameBlockTicks * 100 / est);
		}

		private String estText() {
			int est = hardnessTicks(lastTargetPath);
			return est == Integer.MAX_VALUE ? "unbreakable" : "est " + est + "t";
		}

		private String topBrokenText() {
			String best = "-";
			int bestN = 0;
			for (Map.Entry<String, Integer> e : brokenKinds.entrySet()) {
				if (e.getValue() > bestN) {
					bestN = e.getValue();
					best = e.getKey() + " x" + bestN;
				}
			}
			return best;
		}

		private double burstsPerMin() {
			if (firstBurstTick < 0) {
				return 0;
			}
			int now = mc() != null && mc().player != null ? mc().player.tickCount : firstBurstTick;
			double mins = Math.max(0, now - firstBurstTick) / 1200.0;
			return mins <= 0 ? 0 : bursts / mins;
		}

		private void creditBroken() {
			if (sameBlockTicks > 10 && lastTargetPath != null && !lastTargetPath.equals("-")) {
				brokenKinds.merge(lastTargetPath, 1, Integer::sum);
				lastBroken = lastTargetPath;
			}
		}

		private void noteTarget(BlockPos pos) {
			if (lastTarget != null && lastTarget.equals(pos)) {
				sameBlockTicks++;
			} else {
				creditBroken();
				lastTarget = pos;
				sameBlockTicks = 0;
				if (pos != null) {
					blocksTargeted++;
					lastTargetPath = blockPathAt(pos);
				}
			}
		}

		private void fireBurst(BlockHitResult hit) {
			try {
				for (int i = 0; i < extraClicks.get(); i++) {
					mc().gameMode.continueDestroyBlock(hit.getBlockPos(), hit.getDirection());
					totalCalls++;
				}
				if (firstBurstTick < 0) {
					firstBurstTick = mc().player.tickCount;
				}
				bursts++;
				if (swingVisual.get()) {
					swingMainHand();
				}
			} catch (Throwable ignored) {
			}
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc) || mc.gameMode == null) {
				return;
			}
			if (!heldGate(mc)) {
				noteTarget(null);
				return;
			}
			BlockHitResult hit = crosshairBlock(range.get());
			if (hit == null || hit.getType() == net.minecraft.world.phys.HitResult.Type.MISS) {
				noteTarget(null);
				return;
			}
			noteTarget(hit.getBlockPos());
			if (!toolGate(hit)) {
				return;
			}
			if (limitReached()) {
				stoppedByLimit++;
				return;
			}
			fireBurst(hit);
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null) {
				return;
			}
			if (lastTarget != null && showTarget.get()) {
				Ctx.drawProjectedBlock(mc, graphics, lastTarget, Theme.accent());
			}
			if (!debugHud.get()) {
				return;
			}
			int w = 210;
			int h = 144;
			int x = 4;
			int y = 8;
			Ctx.fill(graphics, x, y, x + w, y + h, 0xB0081424);
			Ctx.outline(graphics, x, y, w, h, Theme.accent());
			Ctx.drawText(graphics, "Fast Break [debug]", x + 4, y + 3, Theme.accent());
			int line = y + 15;
			Ctx.drawText(graphics, "Bursts: " + bursts + "  Calls: " + totalCalls, x + 4, line, 0xFFDDDDDD);
			line += 11;
			Ctx.drawText(graphics, "Blocks targeted: " + blocksTargeted + "  Limit stops: " + stoppedByLimit, x + 4, line, 0xFFAAAAAA);
			line += 11;
			Ctx.drawText(graphics, "Target: " + lastTargetPath + "  Ticks: " + sameBlockTicks, x + 4, line, 0xFF888888);
			line += 11;
			Ctx.drawText(graphics, "Limit: " + tickLimit.get() + "  Per burst: " + extraClicks.get(), x + 4, line, 0xFF666666);
			line += 11;
			Ctx.drawText(graphics, "Held gate: " + heldGate(mc) + "  Tool gate: " + onlyCorrectTool.get(), x + 4, line, 0xFF555555);
			line += 11;
			Ctx.drawText(graphics, "Progress ~" + progressPct() + "%  Last broken: " + lastBroken, x + 4, line, 0xFF444444);
			line += 11;
			Ctx.drawText(graphics, "Kinds broken: " + brokenKinds.size() + "  Total: " + brokenKinds.values().stream().mapToInt(Integer::intValue).sum(), x + 4, line, 0xFF333333);
			line += 11;
			Ctx.drawText(graphics, "Top: " + topBrokenText() + "  Bursts/min " + String.format("%.0f", burstsPerMin()) + "  " + estText(), x + 4, line, 0xFF222222);
			if (bursts > 0) {
				line += 11;
				Ctx.drawText(graphics, "OK", x + 4, line, 0xFF111111);
			}
		}
	}


	// =============================================================================
	public static final class ReachDisplay extends Module {
		private final Setting.BoolSetting showBlock = bool("Show Block Reach", true);
		private final Setting.BoolSetting showEntity = bool("Show Entity Reach", true);
		private final Setting.DoubleSetting limit = dbl("Highlight Above", 4.5, 2.0, 6.0, 0.25);
		private final Setting.BoolSetting showStats = bool("Show Min/Avg/Max", false);
		private final Setting.BoolSetting showGraph = bool("Show Reach Graph", false);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private final java.util.Deque<Double> blockHistory = new java.util.ArrayDeque<>();
		private final java.util.Deque<Double> entityHistory = new java.util.ArrayDeque<>();
		private double blockMin = -1;
		private double blockMax = -1;
		private double entityMin = -1;
		private double entityMax = -1;
		private long blockOver;
		private long entityOver;
		private int samples;
		private double lastBlockReach = -1;
		private double lastEntityReach = -1;

		public ReachDisplay() {
			super("Reach Display", "Live crosshair reach readout for blocks and entities, highlighted past your tolerance limit, with history statistics and graph.", Category.WORLD);
		}

		@Override
		public void onDisable() {
			blockHistory.clear();
			entityHistory.clear();
			blockMin = -1;
			blockMax = -1;
			entityMin = -1;
			entityMax = -1;
			blockOver = 0;
			entityOver = 0;
			samples = 0;
			lastBlockReach = -1;
			lastEntityReach = -1;
		}

		private double blockReach(Minecraft mc) {
			BlockHitResult hit = crosshairBlock(16);
			if (hit == null || hit.getType() == net.minecraft.world.phys.HitResult.Type.MISS) {
				return -1;
			}
			return mc.player.getEyePosition().distanceTo(hit.getLocation());
		}

		private double entityReach(Minecraft mc) {
			var target = crosshairEntity();
			if (target == null) {
				return -1;
			}
			// Eye to closest point on the hitbox: the distance your
			// attack actually travelled, not centre-to-centre.
			var bb = target.getBoundingBox();
			Vec3 eye = mc.player.getEyePosition();
			Vec3 closest = new Vec3(
					Math.max(bb.minX, Math.min(bb.maxX, eye.x)),
					Math.max(bb.minY, Math.min(bb.maxY, eye.y)),
					Math.max(bb.minZ, Math.min(bb.maxZ, eye.z)));
			return eye.distanceTo(closest);
		}

		private void record(java.util.Deque<Double> history, double value) {
			if (value < 0) {
				return;
			}
			history.addLast(value);
			while (history.size() > 48) {
				history.pollFirst();
			}
		}

		private void sample(Minecraft mc) {
			lastBlockReach = blockReach(mc);
			lastEntityReach = entityReach(mc);
			samples++;
			record(blockHistory, lastBlockReach);
			record(entityHistory, lastEntityReach);
			if (lastBlockReach >= 0) {
				blockMin = blockMin < 0 ? lastBlockReach : Math.min(blockMin, lastBlockReach);
				blockMax = Math.max(blockMax, lastBlockReach);
				if (lastBlockReach > limit.get()) {
					blockOver++;
				}
			}
			if (lastEntityReach >= 0) {
				entityMin = entityMin < 0 ? lastEntityReach : Math.min(entityMin, lastEntityReach);
				entityMax = Math.max(entityMax, lastEntityReach);
				if (lastEntityReach > limit.get()) {
					entityOver++;
				}
			}
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc) || !every(4, 0)) {
				return;
			}
			sample(mc);
		}

		private double averageOf(java.util.Deque<Double> history) {
			if (history.isEmpty()) {
				return -1;
			}
			double sum = 0;
			for (double v : history) {
				sum += v;
			}
			return sum / history.size();
		}

		private String overText() {
			return "OverLimit B/E: " + blockOver + "/" + entityOver + " · Limit " + limit.get() + "m";
		}

		private String avgText() {
			double b = averageOf(blockHistory);
			double e = averageOf(entityHistory);
			return "Avg B " + (b < 0 ? "--" : formatDistance(b) + "m") + " · Avg E " + (e < 0 ? "--" : formatDistance(e) + "m");
		}

		private String statsLine(String label, double min, double max, java.util.Deque<Double> history) {
			double avg = averageOf(history);
			if (min < 0 || avg < 0) {
				return label + ": --";
			}
			return label + " min " + formatDistance(min) + " avg " + formatDistance(avg) + " max " + formatDistance(max);
		}

		private void drawGraph(GuiGraphicsExtractor graphics, int gx, int gy) {
			int gw = 132;
			int gh = 16;
			Ctx.fill(graphics, gx, gy, gx + gw, gy + gh, 0xB0101016);
			// Limit reference line.
			int limY = (int) (gy + gh - Math.min(gh, limit.get() / 6.0 * gh));
			Ctx.fill(graphics, gx, limY, gx + gw, limY, 0xFFAA3333);
			int i = 0;
			for (double v : blockHistory) {
				int bh = Math.max(1, Math.min(gh, (int) (v / 6.0 * gh)));
				Ctx.fill(graphics, gx + i * 3, gy + gh - bh, gx + i * 3 + 1, gy + gh, 0xFF33DDFF);
				i++;
				if (i >= 44) {
					break;
				}
			}
			i = 0;
			for (double v : entityHistory) {
				int bh = Math.max(1, Math.min(gh, (int) (v / 6.0 * gh)));
				Ctx.fill(graphics, gx + i * 3 + 2, gy + gh - bh, gx + i * 3 + 2, gy + gh, 0xFFFFAA22);
				i++;
				if (i >= 44) {
					break;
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
			List<Boolean> overFlags = new ArrayList<>();
			if (showBlock.get()) {
				double d = lastBlockReach;
				lines.add("Block reach: " + (d < 0 ? "--" : formatDistance(d) + "m" + (d > limit.get() ? " !" : "")));
				overFlags.add(d > limit.get());
			}
			if (showEntity.get()) {
				double d = lastEntityReach;
				lines.add("Entity reach: " + (d < 0 ? "--" : formatDistance(d) + "m" + (d > limit.get() ? " !" : "")));
				overFlags.add(d > limit.get());
			}
			if (showStats.get()) {
				lines.add(statsLine("Block", blockMin, blockMax, blockHistory));
				overFlags.add(false);
				lines.add(statsLine("Entity", entityMin, entityMax, entityHistory));
				overFlags.add(false);
			}
			if (lines.isEmpty()) {
				return;
			}
			int x = graphics.guiWidth() / 2 - 70;
			int y = graphics.guiHeight() - 56 - (showStats.get() ? 20 : 0) - (showGraph.get() ? 18 : 0);
			Ctx.fill(graphics, x, y, x + 140, y + lines.size() * 10 + 6, 0xB0101016);
			Ctx.outline(graphics, x, y, 140, lines.size() * 10 + 6, Theme.accent());
			int line = y + 3;
			for (int i = 0; i < lines.size(); i++) {
				int color = overFlags.get(i) ? 0xFFFF4444 : 0xFFCCCCCC;
				Ctx.drawText(graphics, lines.get(i), x + 4, line, color);
				line += 10;
			}
			if (showGraph.get()) {
				drawGraph(graphics, x + 4, line + 1);
			}
			if (debugHud.get()) {
				String dbg = "Over B/E: " + blockOver + "/" + entityOver + " · Samples: " + samples + " · Limit: " + limit.get();
				Ctx.drawText(graphics, dbg, x + 4, y + lines.size() * 10 + 8, 0xFF666666);
				Ctx.drawText(graphics, overText(), x + 4, y + lines.size() * 10 + 18, 0xFF555555);
				Ctx.drawText(graphics, avgText(), x + 4, y + lines.size() * 10 + 28, 0xFF444444);
			}
		}
	}


	// =============================================================================
	public static final class MiningAssistant extends Module {
		private final Setting.BoolSetting showProgress = bool("Show Progress", true);
		private final Setting.BoolSetting showToolHint = bool("Show Tool Hint", true);
		private final Setting.BoolSetting showHardness = bool("Show Hardness Estimate", true);
		private final Setting.BoolSetting showRemaining = bool("Show Remaining Ticks", false);
		private final Setting.BoolSetting highlightTarget = bool("Highlight Mobbed Block", true);
		private final Setting.BoolSetting showBestInInventory = bool("Show Best Tool In Inventory", false);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private BlockPos miningPos;
		private String miningPath = "-";
		private int miningTicks;
		private long breaksCompleted;
		private String lastCompleted = "-";
		private String lastBestText = "-";
		private final java.util.Map<String, Integer> minedKinds = new java.util.HashMap<>();
		private long firstTickMs = -1;

		public MiningAssistant() {
			super("Mining Assistant", "Estimates block-break progress for the block you're mining, suggests the best tool (held and in inventory), tracks completed breaks.", Category.WORLD);
		}

		@Override
		public void onDisable() {
			miningPos = null;
			miningPath = "-";
			miningTicks = 0;
		}

		private boolean isCorrectTool(String path, String heldPath) {
			return (heldPath.contains("pickaxe") && (path.contains("stone") || path.contains("_ore") || path.contains("deepslate")
					|| path.contains("netherrack") || path.contains("obsidian") || path.contains("debris")))
					|| (heldPath.endsWith("_axe") && (path.contains("log") || path.contains("wood") || path.contains("planks")))
					|| (heldPath.contains("shovel") && (path.contains("dirt") || path.contains("sand") || path.contains("gravel")
					|| path.contains("clay") || path.contains("snow")))
					|| (heldPath.endsWith("_sword") && path.contains("leaves"));
		}

		private int estimatedTicks(String path) {
			int base;
			if (path.contains("bedrock") || path.contains("barrier")) {
				return Integer.MAX_VALUE;
			} else if (path.contains("_ore") || path.contains("obsidian") || path.contains("ancient_debris")) {
				base = 220;
			} else if (path.contains("stone") || path.contains("deepslate") || path.contains("netherrack")) {
				base = 150;
			} else if (path.contains("log") || path.contains("wood") || path.contains("planks")) {
				base = 90;
			} else if (path.contains("dirt") || path.contains("sand") || path.contains("gravel") || path.contains("snow")) {
				base = 35;
			} else if (path.contains("leaves") || path.contains("wool")) {
				base = 12;
			} else {
				base = 60;
			}
			String heldPath = itemPath(mainHand());
			int tier = tierScore(heldPath);
			if (isCorrectTool(path, heldPath)) {
				base = Math.max(1, base / (1 + tier / 12));
			}
			return base;
		}

		private String neededTool(String path) {
			if (path.contains("log") || path.contains("wood") || path.contains("planks")) {
				return "axe";
			}
			if (path.contains("dirt") || path.contains("sand") || path.contains("gravel")) {
				return "shovel";
			}
			return "pickaxe";
		}

		private String bestToolText(String path) {
			try {
				int slot = InventoryModules.bestToolSlotFor(path);
				if (slot < 0) {
					lastBestText = "inv: none";
					return lastBestText;
				}
				lastBestText = "inv: " + itemPath(menuStack(slot));
				return lastBestText;
			} catch (Throwable t) {
				lastBestText = "inv: ?";
				return lastBestText;
			}
		}

		private String remainingText(int est, int ticks) {
			if (est == Integer.MAX_VALUE) {
				return "unbreakable";
			}
			int left = Math.max(0, est - ticks);
			return "≈" + left + "t left";
		}

		private void checkCompleted() {
			if (miningPos != null && miningTicks > 5 && isAir(miningPos)) {
				breaksCompleted++;
				lastCompleted = miningPath;
				minedKinds.merge(miningPath, 1, Integer::sum);
			}
		}

		private String sessionText() {
			if (firstTickMs < 0) {
				return "session -";
			}
			long mins = (System.currentTimeMillis() - firstTickMs) / 60000;
			return "session " + mins + "min";
		}

		private String topKindText() {
			String best = "-";
			int bestN = 0;
			for (Map.Entry<String, Integer> e : minedKinds.entrySet()) {
				if (e.getValue() > bestN) {
					bestN = e.getValue();
					best = e.getKey() + " x" + bestN;
				}
			}
			return best;
		}

		private double breaksPerMin() {
			if (firstTickMs < 0) {
				return 0;
			}
			double mins = (System.currentTimeMillis() - firstTickMs) / 60000.0;
			return mins <= 0 ? 0 : breaksCompleted / mins;
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				miningPos = null;
				miningTicks = 0;
				miningPath = "-";
				return;
			}
			if (firstTickMs < 0) {
				firstTickMs = System.currentTimeMillis();
			}
			BlockHitResult hit = crosshairBlock(6);
			boolean mining = isKeyDown(mc.options.keyAttack) && hit != null
					&& hit.getType() != net.minecraft.world.phys.HitResult.Type.MISS;
			BlockPos pos = mining ? hit.getBlockPos() : null;
			if (pos != null && pos.equals(miningPos)) {
				miningTicks++;
			} else {
				checkCompleted();
				miningPos = pos;
				miningTicks = 0;
				miningPath = pos == null ? "-" : blockPathAt(pos);
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null || miningPos == null || !showProgress.get()) {
				return;
			}
			String path = blockPathAt(miningPos);
			int est = estimatedTicks(path);
			int pct = est == Integer.MAX_VALUE ? 0 : Math.min(100, miningTicks * 100 / Math.max(1, est));
			if (highlightTarget.get()) {
				int color = pct >= 100 ? 0xFF44DD66 : Theme.accent();
				Ctx.drawProjectedBlock(mc, graphics, miningPos, color);
			}
			int cx = graphics.guiWidth() / 2;
			int y = graphics.guiHeight() / 2 + 44;
			int w = 176;
			int extraLines = (showRemaining.get() ? 1 : 0) + (showBestInInventory.get() ? 1 : 0) + (debugHud.get() ? 3 : 0);
			Ctx.fill(graphics, cx - w / 2 - 4, y - 4, cx + w / 2 + 4, y + 30 + extraLines * 10, 0xB0101016);
			Ctx.outline(graphics, cx - w / 2 - 4, y - 4, w + 8, 34 + extraLines * 10, Theme.accent());
			Ctx.drawText(graphics, path + "  " + pct + "%", cx - w / 2, y, 0xFFFFFFFF);
			Ctx.fill(graphics, cx - w / 2, y + 11, cx + w / 2, y + 16, 0xFF333340);
			Ctx.fill(graphics, cx - w / 2, y + 11, cx + w / 2, y + 16, Theme.accent());
			String hint = showHardness.get() ? "est " + (est == Integer.MAX_VALUE ? "unbreakable" : est + " ticks") : "";
			if (showToolHint.get()) {
				String heldPath = itemPath(mainHand());
				String toolMark = isCorrectTool(path, heldPath) ? " ✓" : " ✗";
				hint += (hint.isEmpty() ? "" : "  ·  ") + "best: " + neededTool(path) + toolMark;
			}
			if (!hint.isEmpty()) {
				Ctx.drawText(graphics, hint, cx - w / 2, y + 19, 0xFFAAAAAA);
			}
			int line = y + 29;
			if (showRemaining.get()) {
				Ctx.drawText(graphics, remainingText(est, miningTicks) + "  ·  held " + itemPath(mainHand()), cx - w / 2, line, 0xFF888888);
				line += 10;
			}
			if (showBestInInventory.get()) {
				Ctx.drawText(graphics, bestToolText(path), cx - w / 2, line, 0xFF888888);
				line += 10;
			}
			if (debugHud.get()) {
				Ctx.drawText(graphics, "Done: " + breaksCompleted + " (" + lastCompleted + ") ticks " + miningTicks, cx - w / 2, line, 0xFF666666);
				line += 10;
				Ctx.drawText(graphics, "Top kind: " + topKindText() + "  " + String.format("%.1f", breaksPerMin()) + "/min", cx - w / 2, line, 0xFF555555);
				line += 10;
				Ctx.drawText(graphics, "Kinds: " + minedKinds.size() + "  " + sessionText(), cx - w / 2, line, 0xFF444444);
			}
		}
	}


	// =============================================================================
	public static final class OreFinder extends Module {
		private final Setting.DoubleSetting radius = dbl("Radius", 32.0, 4.0, 64.0, 4.0);
		private final Setting.IntSetting scanInterval = int_("Scan Interval Ticks", 50, 10, 200);
		private final Setting.ChoiceSetting ore = choice("Ore", "All Ores", "All Ores", "Diamonds", "Ancient Debris", "Gold", "Iron");
		private final Setting.IntSetting listSize = int_("List Size", 6, 1, 12);
		private final Setting.BoolSetting showMarkers = bool("Show Markers", true);
		private final Setting.IntSetting maxMarkers = int_("Max Markers", 64, 8, 256);
		private final Setting.BoolSetting showCounts = bool("Show Kind Counts", true);
		private final Setting.BoolSetting labelNearest = bool("Label Nearest Ore", true);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private final List<BlockPos> found = new ArrayList<>();
		private final java.util.Map<String, Integer> counts = new java.util.HashMap<>();
		private int scansRun;
		private long lastScanMs = -1;
		private BlockPos nearestPos;
		private String nearestName = "-";
		private double nearestDist = -1;
		private long scannedVolume;

		public OreFinder() {
			super("Ore Finder", "Nearest-ores finder with a sorted distance list, per-kind counts and through-wall markers (chunk scan).", Category.WORLD);
		}

		@Override
		public void onDisable() {
			found.clear();
			counts.clear();
			nearestPos = null;
			nearestName = "-";
			nearestDist = -1;
		}

		private boolean matches(String path) {
			return switch (ore.get()) {
				case "Diamonds" -> path.equals("diamond_ore") || path.equals("deepslate_diamond_ore");
				case "Ancient Debris" -> path.equals("ancient_debris");
				case "Gold" -> path.contains("gold_ore");
				case "Iron" -> path.contains("iron_ore");
				default -> path.contains("_ore") || path.equals("ancient_debris");
			};
		}

		private String kindOf(String path) {
			if (path.contains("diamond")) {
				return "diamond";
			}
			if (path.contains("debris")) {
				return "debris";
			}
			if (path.contains("gold")) {
				return "gold";
			}
			if (path.contains("iron")) {
				return "iron";
			}
			if (path.contains("coal")) {
				return "coal";
			}
			if (path.contains("redstone")) {
				return "redstone";
			}
			if (path.contains("lapis")) {
				return "lapis";
			}
			if (path.contains("emerald")) {
				return "emerald";
			}
			if (path.contains("copper")) {
				return "copper";
			}
			return "other";
		}

		private void analyze(Minecraft mc) {
			counts.clear();
			nearestPos = null;
			nearestName = "-";
			nearestDist = -1;
			for (BlockPos pos : found) {
				String path = blockPathAt(pos);
				counts.merge(kindOf(path), 1, Integer::sum);
				double d = mc.player.position().distanceTo(Vec3.atCenterOf(pos));
				if (nearestDist < 0 || d < nearestDist) {
					nearestDist = d;
					nearestPos = pos;
					nearestName = path;
				}
			}
		}

		private String nearestOfKind(Minecraft mc, String kind) {
			double best = -1;
			String label = "-";
			for (BlockPos pos : found) {
				String path = blockPathAt(pos);
				if (!kindOf(path).equals(kind)) {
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

		private String farthestText(Minecraft mc) {
			if (found.isEmpty()) {
				return "-";
			}
			BlockPos far = found.get(found.size() - 1);
			return blockPathAt(far) + " " + formatDistance(mc.player.position().distanceTo(Vec3.atCenterOf(far))) + "m";
		}

		private String modeText() {
			return ore.get() + " · kinds " + counts.size();
		}

		private String countsText() {
			StringBuilder sb = new StringBuilder();
			String[] order = {"diamond", "debris", "gold", "iron", "coal", "redstone", "lapis", "emerald", "copper"};
			for (String kind : order) {
				int n = counts.getOrDefault(kind, 0);
				if (n > 0) {
					if (sb.length() > 0) {
						sb.append("  ");
					}
					sb.append(kind).append(" x").append(n);
				}
			}
			return sb.length() == 0 ? "kinds: 0" : sb.toString();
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
			int r = radius.get().intValue();
			scannedVolume += (long) (2 * r + 1) * (2 * r + 1) * (2 * r + 1);
			found.clear();
			found.addAll(scanBlocks(mc.player.blockPosition(), radius.get().intValue(), this::matches, 256, 160_000));
			scansRun++;
			lastScanMs = System.currentTimeMillis() - started;
			analyze(mc);
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null) {
				return;
			}
			if (showMarkers.get()) {
				int markers = 0;
				for (BlockPos pos : found) {
					if (++markers > maxMarkers.get()) {
						break; // nearest first: cap the per-frame projection cost
					}
					Ctx.drawProjectedBlock(mc, graphics, pos, VisualModules.XRay.colorFor(blockPathAt(pos)));
				}
			}
			if (labelNearest.get() && nearestPos != null) {
				var proj = project(mc, graphics, Vec3.atCenterOf(nearestPos).add(0, 0.8, 0));
				if (proj.visible()) {
					String label = nearestName + " " + formatDistance(nearestDist) + "m";
					drawText(graphics, label, (int) proj.x() - textWidth(label) / 2, (int) proj.y(), 0xFFFFFFFF);
				}
			}
			int x = graphics.guiWidth() - 196;
			int y = 150;
			int shown = Math.min(listSize.get(), found.size());
			int extra = (showCounts.get() ? 10 : 0) + (debugHud.get() ? 50 : 0);
			Ctx.fill(graphics, x, y, x + 188, y + 14 + shown * 10 + extra, 0xB0101016);
			Ctx.drawText(graphics, "Ores (" + found.size() + ")", x + 4, y + 3, VisualModules.XRay.colorFor("diamond"));
			int line = y + 15;
			for (int i = 0; i < shown; i++) {
				BlockPos pos = found.get(i);
				double d = mc.player.position().distanceTo(Vec3.atCenterOf(pos));
				Ctx.drawText(graphics, VisualModules.ChestFinder.directionArrow(mc, Vec3.atCenterOf(pos)) + " "
						+ blockPathAt(pos) + "  " + formatDistance(d) + "m", x + 4, line, 0xFFCCCCCC);
				line += 10;
			}
			if (showCounts.get()) {
				Ctx.drawText(graphics, countsText(), x + 4, line, 0xFF888888);
				line += 10;
			}
			if (debugHud.get()) {
				Ctx.drawText(graphics, "Scans: " + scansRun + "  Last: " + lastScanMs + "ms  R:" + radius.get(), x + 4, line, 0xFF666666);
				line += 10;
				Ctx.drawText(graphics, "Nearest: " + nearestName + " " + (nearestDist < 0 ? "-" : formatDistance(nearestDist) + "m"), x + 4, line, 0xFF555555);
				line += 10;
				Ctx.drawText(graphics, "NearDia: " + nearestOfKind(mc, "diamond") + "  NearDebris: " + nearestOfKind(mc, "debris"), x + 4, line, 0xFF444444);
				line += 10;
				Ctx.drawText(graphics, "Farthest: " + farthestText(mc) + "  Vol: " + scannedVolume, x + 4, line, 0xFF333333);
				line += 10;
				Ctx.drawText(graphics, modeText(), x + 4, line, 0xFF222222);
			}
		}
	}


	// =============================================================================
	public static final class BlockOverlay extends Module {
		private final Setting.BoolSetting targetedOnly = bool("Only Targeted Block", true);
		private final Setting.BoolSetting faceMarker = bool("Highlight Hit Face", true);
		private final Setting.BoolSetting info = bool("Show Block Info", true);
		private final Setting.IntSetting outlinePasses = int_("Outline Passes", 2, 1, 4);
		private final Setting.BoolSetting showDistance = bool("Show Distance", true);
		private final Setting.BoolSetting showHardness = bool("Show Hardness", false);
		private final Setting.BoolSetting showBelowFeet = bool("Outline Block Below Feet", false);
		private final Setting.ChoiceSetting colorChoice = choice("Outline Color", "Theme", "Theme", "White", "Cyan", "Red", "Green");
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private long framesDrawn;
		private String lastTargetPath = "-";
		private String lastFace = "-";
		private double lastDist = -1;
		private final java.util.Deque<String> targetHistory = new java.util.ArrayDeque<>();
		private final Setting.BoolSetting colorByDistance = bool("Outline Red When Far", false);

		public BlockOverlay() {
			super("Block Overlay", "Enhanced outline for the block under your crosshair with hit-face highlighting, distance/hardness info and neighbour outlines.", Category.WORLD);
		}

		@Override
		public void onDisable() {
			lastTargetPath = "-";
			lastFace = "-";
			lastDist = -1;
		}

		private int colorForChoice() {
			return switch (colorChoice.get()) {
				case "White" -> 0xFFFFFFFF;
				case "Cyan" -> 0xFF33DDFF;
				case "Red" -> 0xFFFF4444;
				case "Green" -> 0xFF44DD66;
				default -> Theme.accent();
			};
		}

		private int solidNeighbors(BlockPos pos) {
			int n = 0;
			int[][] dirs = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
			for (int[] d : dirs) {
				if (isSolidBlock(pos.offset(d[0], d[1], d[2]))) {
					n++;
				}
			}
			return n;
		}

		private String historyText() {
			StringBuilder sb = new StringBuilder();
			for (String p : targetHistory) {
				if (sb.length() > 0) {
					sb.append(" > ");
				}
				sb.append(p);
			}
			return sb.length() == 0 ? "-" : sb.toString();
		}

		private String distTierText() {
			if (lastDist < 0) {
				return "no target";
			}
			if (lastDist <= 4.5) {
				return "touch range";
			}
			if (lastDist <= 6.0) {
				return "survival reach";
			}
			return "beyond survival";
		}

		private String hardnessText(String path) {
			int ticks;
			if (path.contains("bedrock") || path.contains("barrier")) {
				return "unbreakable";
			} else if (path.contains("obsidian") || path.contains("ancient_debris") || path.contains("_ore")) {
				ticks = 220;
			} else if (path.contains("stone") || path.contains("deepslate") || path.contains("netherrack")) {
				ticks = 150;
			} else if (path.contains("log") || path.contains("wood") || path.contains("planks")) {
				ticks = 90;
			} else if (path.contains("dirt") || path.contains("sand") || path.contains("gravel") || path.contains("snow")) {
				ticks = 35;
			} else if (path.contains("leaves") || path.contains("wool")) {
				ticks = 12;
			} else {
				ticks = 60;
			}
			return "~" + ticks + "t hand";
		}

		private String infoText(BlockPos pos, BlockHitResult hit) {
			String path = blockPathAt(pos);
			StringBuilder sb = new StringBuilder(path);
			sb.append(" [").append(pos.getX()).append(",").append(pos.getY()).append(",").append(pos.getZ()).append("]");
			if (showDistance.get()) {
				lastDist = mc().player.getEyePosition().distanceTo(hit.getLocation());
				sb.append(" ").append(formatDistance(lastDist)).append("m");
			}
			if (showHardness.get()) {
				sb.append(" ").append(hardnessText(path));
			}
			return sb.toString();
		}

		private void drawBox(GuiGraphicsExtractor graphics, BlockPos pos, int color, double inflate) {
			var box = new net.minecraft.world.phys.AABB(pos.getX(), pos.getY(), pos.getZ(),
					pos.getX() + 1, pos.getY() + 1, pos.getZ() + 1).inflate(inflate);
			Ctx.drawProjectedBox(mc(), graphics, box, color);
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null) {
				return;
			}
			framesDrawn++;
			int accent = colorForChoice();
			BlockHitResult hit = crosshairBlock(8);
			if (hit != null && hit.getType() != net.minecraft.world.phys.HitResult.Type.MISS) {
				BlockPos pos = hit.getBlockPos();
				String newPath = blockPathAt(pos);
				if (!newPath.equals(lastTargetPath)) {
					targetHistory.addLast(newPath);
					while (targetHistory.size() > 5) {
						targetHistory.pollFirst();
					}
				}
				lastTargetPath = newPath;
				lastFace = hit.getDirection().getName();
				for (int pass = 0; pass < outlinePasses.get(); pass++) {
					double inflate = pass * 0.03;
					drawBox(graphics, pos, withAlpha(accent, 255 - pass * 60), inflate);
				}
				if (faceMarker.get()) {
					Vec3 faceCentre = Vec3.atCenterOf(pos);
					var proj = project(mc, graphics, faceCentre);
					if (proj.visible()) {
						drawMarker(graphics, proj.x(), proj.y(), 4, 0xFFFFFFFF);
					}
				}
				if (info.get()) {
					String text = infoText(pos, hit);
					var proj = project(mc, graphics, Vec3.atCenterOf(pos).add(0, 0.8, 0));
					if (proj.visible()) {
						drawText(graphics, text, (int) proj.x() - textWidth(text) / 2, (int) proj.y(), 0xFFFFFFFF);
					}
				}
				if (!targetedOnly.get()) {
					int[][] dirs = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, 0, 1}, {0, 0, -1}};
					for (int[] d : dirs) {
						BlockPos n = pos.offset(d[0], d[1], d[2]);
						if (isSolidBlock(n)) {
							drawBox(graphics, n, withAlpha(accent, 70), 0.0);
						}
					}
				}
			} else {
				lastTargetPath = "-";
				lastFace = "-";
				lastDist = -1;
			}
			if (showBelowFeet.get()) {
				BlockPos below = mc.player.blockPosition().below();
				if (isSolidBlock(below)) {
					drawBox(graphics, below, withAlpha(accent, 120), 0.02);
				}
			}
			if (debugHud.get()) {
				int w = 210;
				int h = 111;
				int x = 4;
				int y = 8;
				Ctx.fill(graphics, x, y, x + w, y + h, 0xB0081424);
				Ctx.outline(graphics, x, y, w, h, Theme.accent());
				Ctx.drawText(graphics, "Block Overlay [debug]", x + 4, y + 3, Theme.accent());
				int line = y + 15;
				Ctx.drawText(graphics, "Frames: " + framesDrawn + "  Target: " + lastTargetPath, x + 4, line, 0xFFDDDDDD);
				line += 11;
				Ctx.drawText(graphics, "Face: " + lastFace + "  Dist: " + (lastDist < 0 ? "-" : formatDistance(lastDist) + "m"), x + 4, line, 0xFFAAAAAA);
				line += 11;
				Ctx.drawText(graphics, "Passes: " + outlinePasses.get() + "  Color: " + colorChoice.get(), x + 4, line, 0xFF888888);
				line += 11;
				Ctx.drawText(graphics, "Neighbours: " + (!targetedOnly.get()) + "  Below: " + showBelowFeet.get(), x + 4, line, 0xFF666666);
				line += 11;
				String solidText = "-";
				try {
					BlockHitResult h2 = crosshairBlock(8);
					if (h2 != null && h2.getType() != net.minecraft.world.phys.HitResult.Type.MISS) {
						solidText = String.valueOf(solidNeighbors(h2.getBlockPos()));
					}
				} catch (Throwable ignored) {
				}
				Ctx.drawText(graphics, "Solid nb: " + solidText + "  Tier: " + distTierText(), x + 4, line, 0xFF555555);
				line += 11;
				Ctx.drawText(graphics, "Hist: " + historyText(), x + 4, line, 0xFF444444);
				line += 11;
				String belowText = "-";
				try {
					BlockHitResult h3 = crosshairBlock(8);
					if (h3 != null && h3.getType() != net.minecraft.world.phys.HitResult.Type.MISS) {
						belowText = blockPathAt(h3.getBlockPos().below());
					}
				} catch (Throwable ignored) {
				}
				Ctx.drawText(graphics, "Below target: " + belowText, x + 4, line, 0xFF333333);
			}
		}
	}


	// =============================================================================
	public static final class SchematicViewer extends Module {
		private final Setting.TextSetting file = text("File", "");
		private final Setting.IntSetting offsetX = int_("Offset X", 0, -64, 64);
		private final Setting.IntSetting offsetY = int_("Offset Y", 0, -64, 64);
		private final Setting.IntSetting offsetZ = int_("Offset Z", 0, -64, 64);
		private final Setting.DoubleSetting range = dbl("Range", 24.0, 4.0, 64.0, 4.0);
		private final Setting.IntSetting maxMarkers = int_("Max Markers", 400, 50, 2000);
		private final Setting.BoolSetting showStatus = bool("Show Match Status", true);
		private final Setting.BoolSetting showMissingOnly = bool("Draw Missing Only", false);
		private final Setting.BoolSetting showBounds = bool("Draw Bounds Box", false);
		private final Setting.IntSetting refreshTicks = int_("Status Refresh Ticks", 10, 5, 100);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private SchematicParser.Schematic schematic;
		private List<BlockPos> nonAir = new ArrayList<>();
		private String loadedName = "";
		private String parseError = "";
		private int matched;
		private int missing;
		private int totalShown;
		private int parseCount;
		private int refreshCount;
		private BlockPos nearestMissingPos;
		private String nearestMissingName = "-";
		private double completionPct;

		public SchematicViewer() {
			super("Schematic Viewer", "Parses .litematic files from prestige/schematics/ and projects missing/matching blocks at your position with completion tracking.", Category.WORLD);
		}

		@Override
		public void onDisable() {
			matched = 0;
			missing = 0;
			totalShown = 0;
			nearestMissingPos = null;
			nearestMissingName = "-";
			completionPct = 0;
		}

		private Path resolveFile() {
			Path dir = ConfigManager.configDir().resolve("schematics");
			String wanted = file.get().trim();
			try {
				if (!wanted.isEmpty()) {
					Path p = dir.resolve(wanted);
					return Files.exists(p) ? p : null;
				}
				if (!Files.isDirectory(dir)) {
					return null;
				}
				try (Stream<Path> stream = Files.list(dir)) {
					return stream.filter(p -> p.getFileName().toString().endsWith(".litematic"))
							.sorted(Comparator.comparing(p -> p.getFileName().toString()))
							.findFirst().orElse(null);
				}
			} catch (IOException e) {
				return null;
			}
		}

		private String expectedPath(BlockPos local) {
			String expected = schematic.blockAt(local.getX(), local.getY(), local.getZ());
			return expected.contains(":") ? expected.substring(expected.indexOf(':') + 1) : expected;
		}

		private BlockPos originAt(Minecraft mc) {
			return mc.player.blockPosition().offset(offsetX.get(), offsetY.get(), offsetZ.get());
		}

		private void loadIfChanged() {
			Path path = resolveFile();
			String name = path == null ? "" : path.getFileName().toString();
			if (name.equals(loadedName)) {
				return;
			}
			loadedName = name;
			schematic = null;
			nonAir = new ArrayList<>();
			parseError = "";
			nearestMissingPos = null;
			nearestMissingName = "-";
			if (path != null) {
				try {
					schematic = SchematicParser.parse(path);
					parseCount++;
					// Cache non-air cells once: ticks/HUD iterate this list
					// instead of re-scanning the whole schematic volume.
					for (int y = 0; y < schematic.height(); y++) {
						for (int z = 0; z < schematic.length(); z++) {
							for (int x = 0; x < schematic.width(); x++) {
								String expected = schematic.blockAt(x, y, z);
								if (!expected.isEmpty() && !expected.endsWith(":air") && !expected.equals("minecraft:air")) {
									nonAir.add(new BlockPos(x, y, z));
								}
							}
						}
					}
				} catch (Exception e) {
					parseError = e.getMessage();
				}
			}
		}

		private void refreshStatus(Minecraft mc) {
			matched = 0;
			missing = 0;
			totalShown = 0;
			nearestMissingPos = null;
			nearestMissingName = "-";
			refreshCount++;
			BlockPos origin = originAt(mc);
			double range2 = range.get() * range.get();
			int drawn = 0;
			double bestMissingDist = -1;
			for (BlockPos local : nonAir) {
				if (drawn >= maxMarkers.get()) {
					break;
				}
				BlockPos world = origin.offset(local.getX(), local.getY(), local.getZ());
				double dist2 = world.distSqr(mc.player.blockPosition());
				if (dist2 > range2) {
					continue;
				}
				String actual = blockPathAt(world);
				String expected = expectedPath(local);
				if (actual.equals(expected)) {
					matched++;
				} else {
					missing++;
					if (bestMissingDist < 0 || dist2 < bestMissingDist) {
						bestMissingDist = dist2;
						nearestMissingPos = world;
						nearestMissingName = expected;
					}
				}
				drawn++;
			}
			totalShown = drawn;
			int denom = matched + missing;
			completionPct = denom <= 0 ? 0 : matched * 100.0 / denom;
		}

		private String nearestMissingText(Minecraft mc) {
			if (nearestMissingPos == null) {
				return "-";
			}
			double d = mc.player.position().distanceTo(Vec3.atCenterOf(nearestMissingPos));
			return nearestMissingName + " " + formatDistance(d) + "m @ " + nearestMissingPos.toShortString();
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			loadIfChanged();
			if (schematic == null || !every(Math.max(5, refreshTicks.get()), 0)) {
				return;
			}
			refreshStatus(mc);
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null) {
				return;
			}
			if (schematic == null) {
				String text = loadedName.isEmpty() ? "Schematic: drop a .litematic in prestige/schematics/"
						: "Schematic parse error: " + parseError;
				Ctx.drawText(graphics, text, 8, graphics.guiHeight() - 30, 0xFFFFAA22);
				return;
			}
			BlockPos origin = originAt(mc);
			if (showBounds.get()) {
				var bounds = new net.minecraft.world.phys.AABB(origin.getX(), origin.getY(), origin.getZ(),
						origin.getX() + schematic.width(), origin.getY() + schematic.height(),
						origin.getZ() + schematic.length());
				Ctx.drawProjectedBox(mc, graphics, bounds, withAlpha(Theme.accent(), 160));
			}
			int drawn = 0;
			for (BlockPos local : nonAir) {
				if (drawn >= maxMarkers.get()) {
					break;
				}
				BlockPos world = origin.offset(local.getX(), local.getY(), local.getZ());
				if (world.distSqr(mc.player.blockPosition()) > range.get() * range.get()) {
					continue;
				}
				String actual = blockPathAt(world);
				String expected = expectedPath(local);
				boolean ok = actual.equals(expected);
				if (showMissingOnly.get() && ok) {
					continue;
				}
				int color = showStatus.get()
						? (ok ? 0xFF44DD66 : 0xFFFFAA22)
						: Theme.accent();
				Ctx.drawProjectedBlock(mc, graphics, world, withAlpha(color, 200));
				drawn++;
			}
			String status = schematic.width() + "x" + schematic.height() + "x" + schematic.length()
					+ "  blocks " + schematic.nonAirCount() + "  shown " + totalShown
					+ "  ok " + matched + "  missing " + missing
					+ "  done " + String.format("%.0f%%", completionPct);
			Ctx.fill(graphics, 8, graphics.guiHeight() - 30, 8 + textWidth(status) + 8, graphics.guiHeight() - 18, 0xB0101016);
			Ctx.drawText(graphics, status, 12, graphics.guiHeight() - 27, 0xFFCCCCCC);
			if (debugHud.get()) {
				String dbg = "File: " + loadedName + "  Parses: " + parseCount + "  Refreshes: " + refreshCount;
				Ctx.drawText(graphics, dbg, 12, graphics.guiHeight() - 41, 0xFF888888);
				Ctx.drawText(graphics, "Nearest missing: " + nearestMissingText(mc), 12, graphics.guiHeight() - 52, 0xFF666666);
			}
		}
	}


	// =============================================================================
	public static final class BuildingAssistant extends Module {
		private final Setting.ChoiceSetting pattern = choice("Pattern", "Floor 3x3", "Floor 3x3", "Wall 3x2", "Square Ring", "Pillar Tower");
		private final Setting.ChoiceSetting block = choice("Block", "Any Building Block", "Any Building Block", "Obsidian", "Cobblestone", "Deepslate", "Netherrack");
		private final Setting.IntSetting delay = int_("Delay Ticks", 4, 0, 40);
		private final Setting.BoolSetting autoPlace = bool("Auto Place", true);
		private final Setting.BoolSetting reanchor = bool("Re-anchor At Player Each Cycle", false);
		private final Setting.BoolSetting showGhosts = bool("Show Ghost Markers", true);
		private final Setting.DoubleSetting requireReach = dbl("Require Reach (0=off)", 0.0, 0.0, 16.0, 0.5);
		private final Setting.BoolSetting showMaterials = bool("Show Materials Have/Need", false);
		private final Setting.BoolSetting rotateToBuild = bool("Rotate To Target", true);
		private final Setting.BoolSetting debugHud = bool("Debug HUD", false);

		private BlockPos anchor;
		private int[][] localOffsets;
		private int timer;
		private int remaining;
		private long placedCount;
		private String lastPlacedName = "-";

		private String progressText() {
			int total = localOffsets == null ? 0 : localOffsets.length;
			return remaining + "/" + total + " remaining";
		}
		private boolean wasComplete;
		private int completeNotifications;

		public BuildingAssistant() {
			super("Building Assistant", "Procedural building helper: builds floors/walls/rings/pillars from your anchor point with materials tracking and completion alerts.", Category.WORLD);
		}

		@Override
		public void onEnable() {
			anchor = null;
			wasComplete = false;
			captureAnchor();
		}

		@Override
		public void onDisable() {
			anchor = null;
			localOffsets = null;
			wasComplete = false;
		}

		private void captureAnchor() {
			Minecraft mc = mc();
			if (mc == null || mc.player == null) {
				return;
			}
			anchor = mc.player.blockPosition();
			localOffsets = offsetsFor(pattern.get());
			wasComplete = false;
		}

		static int[][] offsetsFor(String patternName) {
			List<int[]> list = new ArrayList<>();
			switch (patternName) {
				case "Wall 3x2" -> {
					for (int y = 0; y < 2; y++) {
						for (int x = -1; x <= 1; x++) {
							list.add(new int[]{x, y, 0});
						}
					}
				}
				case "Square Ring" -> {
					for (int x = -1; x <= 1; x++) {
						for (int z = -1; z <= 1; z++) {
							if (x == 0 && z == 0) {
								continue;
							}
							list.add(new int[]{x, 0, z});
						}
					}
				}
				case "Pillar Tower" -> {
					for (int y = 0; y < 6; y++) {
						list.add(new int[]{0, y, 0});
					}
				}
				default -> { // Floor 3x3
					for (int x = -1; x <= 1; x++) {
						for (int z = -1; z <= 1; z++) {
							list.add(new int[]{x, 0, z});
						}
					}
				}
			}
			return list.toArray(new int[0][]);
		}

		private BlockPos worldPos(int[] local) {
			// Pattern is axis-aligned around the anchor (yaw captured implicitly by anchor choice).
			return anchor.offset(local[0], local[1], local[2]);
		}

		private int haveCount() {
			try {
				return countItem(buildingBlock(block.get()));
			} catch (Throwable t) {
				return 0;
			}
		}

		private boolean withinReach(Minecraft mc, BlockPos cell) {
			double reach = requireReach.get();
			if (reach <= 0) {
				return true;
			}
			return mc.player.position().distanceTo(Vec3.atCenterOf(cell)) <= reach;
		}

		private void noteCompletion() {
			if (localOffsets != null && localOffsets.length > 0 && remaining == 0 && !wasComplete) {
				wasComplete = true;
				completeNotifications++;
				com.prestige.core.Notifications.push("Pattern complete: " + pattern.get());
			} else if (remaining > 0) {
				wasComplete = false;
			}
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			if (anchor == null || localOffsets == null || reanchor.get()) {
				captureAnchor();
			}
			if (anchor == null || localOffsets == null) {
				return;
			}
			if (timer > 0) {
				timer--;
				return;
			}
			remaining = 0;
			BlockPos feet = mc.player.blockPosition();
			for (int[] local : localOffsets) {
				BlockPos world = worldPos(local);
				if (world.equals(feet)) {
					continue; // placing into your own cell just fails/shoves
				}
				if (!isAir(world)) {
					continue;
				}
				remaining++;
				if (!autoPlace.get()) {
					continue;
				}
				if (!withinReach(mc, world)) {
					continue;
				}
				if (!CombatModules.equipBest(buildingBlock(block.get()))) {
					return;
				}
				BlockHitResult face = findPlacementFace(world);
				if (face != null) {
					if (rotateToBuild.get()) {
						rotateToward(Vec3.atCenterOf(world), 1.0, true);
					}
					if (useOnBlock(face.getBlockPos(), face.getDirection())) {
						placedCount++;
						lastPlacedName = itemPath(mainHand());
						timer = delay.get();
						return;
					}
				}
			}
			noteCompletion();
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null || anchor == null || localOffsets == null) {
				return;
			}
			int missingHere = 0;
			for (int[] local : localOffsets) {
				BlockPos world = worldPos(local);
				if (isAir(world)) {
					missingHere++;
					if (showGhosts.get()) {
						Ctx.drawProjectedBlock(mc, graphics, world, 0xFFFFAA22);
					}
				} else if (showGhosts.get()) {
					Ctx.drawProjectedBlock(mc, graphics, world, 0xFF44DD66);
				}
			}
			String text = "Building: " + pattern.get() + "  missing " + missingHere + "/" + localOffsets.length
					+ "  placed " + placedCount;
			Ctx.fill(graphics, 8, graphics.guiHeight() - 46, 8 + textWidth(text) + 8, graphics.guiHeight() - 34, 0xB0101016);
			Ctx.drawText(graphics, text, 12, graphics.guiHeight() - 43, 0xFFCCCCCC);
			int line = graphics.guiHeight() - 57;
			if (showMaterials.get()) {
				String mats = "Have " + haveCount() + " × " + block.get() + "  Need " + missingHere;
				Ctx.drawText(graphics, mats, 12, line, missingHere > haveCount() ? 0xFFFF6666 : 0xFF888888);
				line -= 11;
			}
			if (debugHud.get()) {
				Ctx.drawText(graphics, "Anchor: " + anchor.toShortString() + "  Last: " + lastPlacedName, 12, line, 0xFF666666);
				line -= 11;
				Ctx.drawText(graphics, "Completions: " + completeNotifications + "  Reach: " + requireReach.get(), 12, line, 0xFF555555);
				line -= 11;
				Ctx.drawText(graphics, progressText() + "  Complete: " + wasComplete, 12, line, 0xFF444444);
			}
		}
	}
}
