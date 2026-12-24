package com.prestige.modules;

import static com.prestige.core.Ctx.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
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

		private int timer;

		public BlockInteraction() {
			super("Block Interaction", "Shows targeted-block info and auto-uses interactable blocks (doors, buttons, chests...) while looking at them.", Category.WORLD);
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

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc) || !autoInteract.get()) {
				return;
			}
			if (timer > 0) {
				timer--;
				return;
			}
			BlockHitResult hit = crosshairBlock(6);
			if (hit == null || hit.getType() == net.minecraft.world.phys.HitResult.Type.MISS) {
				return;
			}
			String path = blockPathAt(hit.getBlockPos());
			if (!isInteractable(path)) {
				return;
			}
			if (interactKind.get().equals("Non-GUI Blocks") && isGuiBlock(path)) {
				return; // do not loop-open chests/tables the player just closed
			}
			if (useOnBlock(hit.getBlockPos(), hit.getDirection())) {
				timer = interval.get();
			}
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null || !showInfo.get()) {
				return;
			}
			BlockHitResult hit = crosshairBlock(6);
			if (hit == null || hit.getType() == net.minecraft.world.phys.HitResult.Type.MISS) {
				return;
			}
			BlockPos pos = hit.getBlockPos();
			String text = blockPathAt(pos) + " @ " + pos.getX() + "," + pos.getY() + "," + pos.getZ()
					+ " face " + hit.getDirection().getName();
			int x = graphics.guiWidth() / 2 - textWidth(text) / 2;
			int y = graphics.guiHeight() / 2 + 30;
			Ctx.fill(graphics, x - 5, y - 3, x + textWidth(text) + 5, y + 11, 0xB0101016);
			Ctx.drawText(graphics, text, x, y, 0xFFCCCCCC);
		}
	}

	// =============================================================================
	// 77. Scaffold
	// =============================================================================
	public static final class Scaffold extends Module {
		private final Setting.ChoiceSetting block = choice("Block", "Any Building Block", "Any Building Block", "Obsidian", "Cobblestone", "Deepslate", "Netherrack");
		private final Setting.IntSetting delay = int_("Delay Ticks", 2, 0, 20);
		private final Setting.BoolSetting extendForward = bool("Extend Forward", true);
		private final Setting.BoolSetting rotate = bool("Rotate", true);
		private final Setting.BoolSetting onlyWhileMoving = bool("Only While Moving", true);

		private int timer;
		private int previousSlot = -1;

		public Scaffold() {
			super("Scaffold", "Bridges automatically: places blocks beneath (and ahead of) you while you walk over gaps.", Category.WORLD);
		}

		@Override
		public void onDisable() {
			if (previousSlot >= 0) {
				selectHotbar(previousSlot);
				previousSlot = -1;
			}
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
			boolean moving = isKeyDown(mc.options.keyUp) || isKeyDown(mc.options.keyLeft) || isKeyDown(mc.options.keyRight);
			if (onlyWhileMoving.get() && !moving) {
				return;
			}
			BlockPos under = BlockPos.containing(mc.player.getX(), mc.player.getY() - 0.6, mc.player.getZ());
			List<BlockPos> cells = new ArrayList<>();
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
			for (BlockPos cell : cells) {
				if (previousSlot < 0) {
					previousSlot = selectedHotbarIndex();
				}
				if (!CombatModules.equipBest(buildingBlock(block.get()))) {
					return;
				}
				BlockHitResult face = findPlacementFace(cell);
				if (face == null) {
					continue;
				}
				if (rotate.get()) {
					rotateToward(Vec3.atCenterOf(cell), 1.0, true);
				}
				if (useOnBlock(face.getBlockPos(), face.getDirection())) {
					timer = delay.get();
					return;
				}
			}
		}
	}

	// =============================================================================
	// 78. Fast Place
	// =============================================================================
	public static final class FastPlace extends Module {
		private final Setting.IntSetting cooldownTicks = int_("Use Cooldown Ticks", 0, 0, 4);
		private final Setting.BoolSetting repeatWhileHeld = bool("Repeat While Use Held", true);
		private final Setting.BoolSetting blocksOnly = bool("Blocks Only", true);

		public FastPlace() {
			super("Fast Place", "Removes the item-use cooldown and (optionally) re-issues placement each tick while Use is held.", Category.WORLD);
		}

		@Override
		public void onDisable() {
			setIntField(mc(), "itemUseCooldown", 0);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc) || mc == null) {
				return;
			}
			setIntField(mc, "itemUseCooldown", cooldownTicks.get());
			if (!repeatWhileHeld.get() || !isKeyDown(mc.options.keyUse)) {
				return;
			}
			BlockHitResult hit = crosshairBlock(6);
			if (hit == null || hit.getType() == net.minecraft.world.phys.HitResult.Type.MISS) {
				return;
			}
			if (blocksOnly.get() && !buildingBlock("Any Building Block").test(mainHand())) {
				return;
			}
			if (BlockInteraction.isGuiBlock(blockPathAt(hit.getBlockPos()))) {
				return; // placing against a chest would just re-open it
			}
			useOnBlock(hit.getBlockPos(), hit.getDirection());
		}
	}

	// =============================================================================
	// 79. Fast Break
	// =============================================================================
	public static final class FastBreak extends Module {
		private final Setting.IntSetting extraClicks = int_("Extra Break Calls", 3, 1, 10);
		private final Setting.BoolSetting requireAttackHeld = bool("Require Attack Held", true);
		private final Setting.DoubleSetting range = dbl("Range", 6.0, 3.0, 8.0, 0.5);
		private final Setting.BoolSetting onlyCorrectTool = bool("Only With Correct Tool", false);

		public FastBreak() {
			super("Fast Break", "Accelerates block breaking by issuing extra vanilla break-progress updates per tick.", Category.WORLD);
		}

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc) || mc.gameMode == null) {
				return;
			}
			if (requireAttackHeld.get() && !isKeyDown(mc.options.keyAttack)) {
				return;
			}
			BlockHitResult hit = crosshairBlock(range.get());
			if (hit == null || hit.getType() == net.minecraft.world.phys.HitResult.Type.MISS) {
				return;
			}
			if (onlyCorrectTool.get()) {
				int slot = InventoryModules.bestToolSlotFor(blockPathAt(hit.getBlockPos()));
				if (slot >= 0 && mainHand().getItem() != menuStack(slot).getItem()) {
					return;
				}
			}
			try {
				for (int i = 0; i < extraClicks.get(); i++) {
					mc.gameMode.continueDestroyBlock(hit.getBlockPos(), hit.getDirection());
				}
			} catch (Throwable ignored) {
			}
		}
	}

	// =============================================================================
	// 80. Reach Display
	// =============================================================================
	public static final class ReachDisplay extends Module {
		private final Setting.BoolSetting showBlock = bool("Show Block Reach", true);
		private final Setting.BoolSetting showEntity = bool("Show Entity Reach", true);
		private final Setting.DoubleSetting limit = dbl("Highlight Above", 4.5, 2.0, 6.0, 0.25);

		public ReachDisplay() {
			super("Reach Display", "Live crosshair reach readout for blocks and entities, highlighted past your tolerance limit.", Category.WORLD);
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null) {
				return;
			}
			List<String> lines = new ArrayList<>();
			if (showBlock.get()) {
				BlockHitResult hit = crosshairBlock(16);
				if (hit != null && hit.getType() != net.minecraft.world.phys.HitResult.Type.MISS) {
					double d = mc.player.getEyePosition().distanceTo(hit.getLocation());
					lines.add("Block reach: " + formatDistance(d) + "m" + (d > limit.get() ? " !" : ""));
				} else {
					lines.add("Block reach: --");
				}
			}
			if (showEntity.get()) {
				var target = crosshairEntity();
				if (target != null) {
					// Eye to closest point on the hitbox: the distance your
					// attack actually travelled, not centre-to-centre.
					var bb = target.getBoundingBox();
					Vec3 eye = mc.player.getEyePosition();
					Vec3 closest = new Vec3(
							Math.max(bb.minX, Math.min(bb.maxX, eye.x)),
							Math.max(bb.minY, Math.min(bb.maxY, eye.y)),
							Math.max(bb.minZ, Math.min(bb.maxZ, eye.z)));
					double d = eye.distanceTo(closest);
					lines.add("Entity reach: " + formatDistance(d) + "m" + (d > limit.get() ? " !" : ""));
				} else {
					lines.add("Entity reach: --");
				}
			}
			int x = graphics.guiWidth() / 2 - 70;
			int y = graphics.guiHeight() - 56;
			Ctx.fill(graphics, x, y, x + 140, y + lines.size() * 10 + 6, 0xB0101016);
			int line = y + 3;
			for (String text : lines) {
				int color = text.endsWith("!") ? 0xFFFF4444 : 0xFFCCCCCC;
				Ctx.drawText(graphics, text, x + 4, line, color);
				line += 10;
			}
		}
	}

	// =============================================================================
	// 81. Mining Assistant
	// =============================================================================
	public static final class MiningAssistant extends Module {
		private final Setting.BoolSetting showProgress = bool("Show Progress", true);
		private final Setting.BoolSetting showToolHint = bool("Show Tool Hint", true);
		private final Setting.BoolSetting showHardness = bool("Show Hardness Estimate", true);

		private BlockPos miningPos;
		private int miningTicks;

		public MiningAssistant() {
			super("Mining Assistant", "Estimates block-break progress for the block you're mining and suggests the best tool for it.", Category.WORLD);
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
			ItemStack held = mainHand();
			String heldPath = itemPath(held);
			int tier = tierScore(heldPath);
			boolean correctTool = (heldPath.contains("pickaxe") && (path.contains("stone") || path.contains("_ore") || path.contains("deepslate")
					|| path.contains("netherrack") || path.contains("obsidian") || path.contains("debris")))
					|| (heldPath.endsWith("_axe") && (path.contains("log") || path.contains("wood") || path.contains("planks")))
					|| (heldPath.contains("shovel") && (path.contains("dirt") || path.contains("sand") || path.contains("gravel")
					|| path.contains("clay") || path.contains("snow")))
					|| (heldPath.endsWith("_sword") && path.contains("leaves"));
			if (correctTool) {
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

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				miningPos = null;
				miningTicks = 0;
				return;
			}
			BlockHitResult hit = crosshairBlock(6);
			boolean mining = isKeyDown(mc.options.keyAttack) && hit != null
					&& hit.getType() != net.minecraft.world.phys.HitResult.Type.MISS;
			BlockPos pos = mining ? hit.getBlockPos() : null;
			if (pos != null && pos.equals(miningPos)) {
				miningTicks++;
			} else {
				miningPos = pos;
				miningTicks = 0;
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
			int cx = graphics.guiWidth() / 2;
			int y = graphics.guiHeight() / 2 + 44;
			int w = 170;
			Ctx.fill(graphics, cx - w / 2 - 4, y - 4, cx + w / 2 + 4, y + 30, 0xB0101016);
			Ctx.drawText(graphics, path + "  " + pct + "%", cx - w / 2, y, 0xFFFFFFFF);
			Ctx.fill(graphics, cx - w / 2, y + 11, cx + w / 2, y + 16, 0xFF333340);
			Ctx.fill(graphics, cx - w / 2, y + 11, cx - w / 2 + w * pct / 100, y + 16, Theme.accent());
			String hint = showHardness.get() ? "est " + (est == Integer.MAX_VALUE ? "unbreakable" : est + " ticks") : "";
			if (showToolHint.get()) {
				hint += (hint.isEmpty() ? "" : "  ·  ") + "best: " + neededTool(path);
			}
			if (!hint.isEmpty()) {
				Ctx.drawText(graphics, hint, cx - w / 2, y + 19, 0xFFAAAAAA);
			}
		}
	}

	// =============================================================================
	// 82. Ore Finder
	// =============================================================================
	public static final class OreFinder extends Module {
		private final Setting.DoubleSetting radius = dbl("Radius", 32.0, 4.0, 64.0, 4.0);
		private final Setting.IntSetting scanInterval = int_("Scan Interval Ticks", 50, 10, 200);
		private final Setting.ChoiceSetting ore = choice("Ore", "All Ores", "All Ores", "Diamonds", "Ancient Debris", "Gold", "Iron");
		private final Setting.IntSetting listSize = int_("List Size", 6, 1, 12);

		private final List<BlockPos> found = new ArrayList<>();

		public OreFinder() {
			super("Ore Finder", "Nearest-ores finder with a sorted distance list and through-wall markers (chunk scan).", Category.WORLD);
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

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			if (!every(Math.max(5, scanInterval.get()), 0)) {
				return;
			}
			found.clear();
			found.addAll(scanBlocks(mc.player.blockPosition(), radius.get().intValue(), this::matches, 256, 160_000));
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null) {
				return;
			}
			int markers = 0;
			for (BlockPos pos : found) {
				if (++markers > 64) {
					break; // nearest first: cap the per-frame projection cost
				}
				Ctx.drawProjectedBlock(mc, graphics, pos, VisualModules.XRay.colorFor(blockPathAt(pos)));
			}
			int x = graphics.guiWidth() - 190;
			int y = 150;
			int shown = Math.min(listSize.get(), found.size());
			Ctx.fill(graphics, x, y, x + 182, y + 14 + shown * 10, 0xB0101016);
			Ctx.drawText(graphics, "Ores (" + found.size() + ")", x + 4, y + 3, VisualModules.XRay.colorFor("diamond"));
			int line = y + 15;
			for (int i = 0; i < shown; i++) {
				BlockPos pos = found.get(i);
				double d = mc.player.position().distanceTo(Vec3.atCenterOf(pos));
				Ctx.drawText(graphics, VisualModules.ChestFinder.directionArrow(mc, Vec3.atCenterOf(pos)) + " "
						+ blockPathAt(pos) + "  " + formatDistance(d) + "m", x + 4, line, 0xFFCCCCCC);
				line += 10;
			}
		}
	}

	// =============================================================================
	// 83. Block Overlay
	// =============================================================================
	public static final class BlockOverlay extends Module {
		private final Setting.BoolSetting targetedOnly = bool("Only Targeted Block", true);
		private final Setting.BoolSetting faceMarker = bool("Highlight Hit Face", true);
		private final Setting.BoolSetting info = bool("Show Block Info", true);
		private final Setting.IntSetting outlinePasses = int_("Outline Passes", 2, 1, 4);

		public BlockOverlay() {
			super("Block Overlay", "Enhanced outline for the block under your crosshair with hit-face highlighting and coordinates.", Category.WORLD);
		}

		@Override
		public void onHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
			Minecraft mc = mc();
			if (mc == null || !ready(mc) || graphics == null) {
				return;
			}
			BlockHitResult hit = crosshairBlock(8);
			if (hit == null || hit.getType() == net.minecraft.world.phys.HitResult.Type.MISS) {
				return;
			}
			BlockPos pos = hit.getBlockPos();
			int accent = Theme.accent();
			for (int pass = 0; pass < outlinePasses.get(); pass++) {
				double inflate = pass * 0.03;
				var box = new net.minecraft.world.phys.AABB(pos.getX(), pos.getY(), pos.getZ(),
						pos.getX() + 1, pos.getY() + 1, pos.getZ() + 1).inflate(inflate);
				Ctx.drawProjectedBox(mc, graphics, box, withAlpha(accent, 255 - pass * 60));
			}
			if (faceMarker.get()) {
				Vec3 faceCentre = Vec3.atCenterOf(pos);
				var proj = project(mc, graphics, faceCentre);
				if (proj.visible()) {
					drawMarker(graphics, proj.x(), proj.y(), 4, 0xFFFFFFFF);
				}
			}
			if (info.get()) {
				String text = blockPathAt(pos) + " [" + pos.getX() + "," + pos.getY() + "," + pos.getZ() + "]";
				var proj = project(mc, graphics, Vec3.atCenterOf(pos).add(0, 0.8, 0));
				if (proj.visible()) {
					drawText(graphics, text, (int) proj.x() - textWidth(text) / 2, (int) proj.y(), 0xFFFFFFFF);
				}
			}
			if (!targetedOnly.get()) {
				int[][] dirs = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
				for (int[] d : dirs) {
					BlockPos n = pos.offset(d[0], d[1], d[2]);
					if (isSolidBlock(n)) {
						var nbb = new net.minecraft.world.phys.AABB(n.getX(), n.getY(), n.getZ(),
								n.getX() + 1, n.getY() + 1, n.getZ() + 1);
						Ctx.drawProjectedBox(mc, graphics, nbb, withAlpha(accent, 70));
					}
				}
			}
		}
	}

	// =============================================================================
	// 84. Schematic Viewer
	// =============================================================================
	public static final class SchematicViewer extends Module {
		private final Setting.TextSetting file = text("File", "");
		private final Setting.IntSetting offsetX = int_("Offset X", 0, -64, 64);
		private final Setting.IntSetting offsetY = int_("Offset Y", 0, -64, 64);
		private final Setting.IntSetting offsetZ = int_("Offset Z", 0, -64, 64);
		private final Setting.DoubleSetting range = dbl("Range", 24.0, 4.0, 64.0, 4.0);
		private final Setting.IntSetting maxMarkers = int_("Max Markers", 400, 50, 2000);
		private final Setting.BoolSetting showStatus = bool("Show Match Status", true);

		private SchematicParser.Schematic schematic;
		private List<BlockPos> nonAir = new ArrayList<>();
		private String loadedName = "";
		private String parseError = "";
		private int matched;
		private int missing;
		private int totalShown;

		public SchematicViewer() {
			super("Schematic Viewer", "Parses .litematic files from prestige/schematics/ and projects missing/matching blocks at your position.", Category.WORLD);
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

		@Override
		public void onTick(Minecraft mc) {
			if (!ready(mc)) {
				return;
			}
			Path path = resolveFile();
			String name = path == null ? "" : path.getFileName().toString();
			if (!name.equals(loadedName)) {
				loadedName = name;
				schematic = null;
				nonAir = new ArrayList<>();
				parseError = "";
				if (path != null) {
					try {
						schematic = SchematicParser.parse(path);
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
			matched = 0;
			missing = 0;
			totalShown = 0;
			if (schematic == null || !every(10, 0)) {
				return;
			}
			BlockPos origin = mc.player.blockPosition().offset(offsetX.get(), offsetY.get(), offsetZ.get());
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
				String expected = schematic.blockAt(local.getX(), local.getY(), local.getZ());
				String expectedPath = expected.contains(":") ? expected.substring(expected.indexOf(':') + 1) : expected;
				if (actual.equals(expectedPath)) {
					matched++;
				} else {
					missing++;
				}
				drawn++;
			}
			totalShown = drawn;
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
			BlockPos origin = mc.player.blockPosition().offset(offsetX.get(), offsetY.get(), offsetZ.get());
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
				String expected = schematic.blockAt(local.getX(), local.getY(), local.getZ());
				String expectedPath = expected.contains(":") ? expected.substring(expected.indexOf(':') + 1) : expected;
				int color = showStatus.get()
						? (actual.equals(expectedPath) ? 0xFF44DD66 : 0xFFFFAA22)
						: Theme.accent();
				Ctx.drawProjectedBlock(mc, graphics, world, withAlpha(color, 200));
				drawn++;
			}
			String status = schematic.width() + "x" + schematic.height() + "x" + schematic.length()
					+ "  blocks " + schematic.nonAirCount() + "  shown " + totalShown
					+ "  ok " + matched + "  missing " + missing;
			Ctx.fill(graphics, 8, graphics.guiHeight() - 30, 8 + textWidth(status) + 8, graphics.guiHeight() - 18, 0xB0101016);
			Ctx.drawText(graphics, status, 12, graphics.guiHeight() - 27, 0xFFCCCCCC);
		}
	}

	// =============================================================================
	// 85. Building Assistant
	// =============================================================================
	public static final class BuildingAssistant extends Module {
		private final Setting.ChoiceSetting pattern = choice("Pattern", "Floor 3x3", "Floor 3x3", "Wall 3x2", "Square Ring", "Pillar Tower");
		private final Setting.ChoiceSetting block = choice("Block", "Any Building Block", "Any Building Block", "Obsidian", "Cobblestone", "Deepslate", "Netherrack");
		private final Setting.IntSetting delay = int_("Delay Ticks", 4, 0, 40);
		private final Setting.BoolSetting autoPlace = bool("Auto Place", true);
		private final Setting.BoolSetting reanchor = bool("Re-anchor At Player Each Cycle", false);

		private BlockPos anchor;
		private int[][] localOffsets;
		private int timer;
		private int remaining;

		public BuildingAssistant() {
			super("Building Assistant", "Procedural building helper: builds floors/walls/rings/pillars from your anchor point and facing.", Category.WORLD);
		}

		@Override
		public void onEnable() {
			anchor = null;
			captureAnchor();
		}

		@Override
		public void onDisable() {
			anchor = null;
			localOffsets = null;
		}

		private void captureAnchor() {
			Minecraft mc = mc();
			if (mc == null || mc.player == null) {
				return;
			}
			anchor = mc.player.blockPosition();
			localOffsets = offsetsFor(pattern.get());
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
				if (!CombatModules.equipBest(buildingBlock(block.get()))) {
					return;
				}
				BlockHitResult face = findPlacementFace(world);
				if (face != null) {
					rotateToward(Vec3.atCenterOf(world), 1.0, true);
					if (useOnBlock(face.getBlockPos(), face.getDirection())) {
						timer = delay.get();
						return;
					}
				}
			}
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
					Ctx.drawProjectedBlock(mc, graphics, world, 0xFFFFAA22);
				} else {
					Ctx.drawProjectedBlock(mc, graphics, world, 0xFF44DD66);
				}
			}
			String text = "Building: " + pattern.get() + "  missing " + missingHere + "/" + localOffsets.length;
			Ctx.fill(graphics, 8, graphics.guiHeight() - 46, 8 + textWidth(text) + 8, graphics.guiHeight() - 34, 0xB0101016);
			Ctx.drawText(graphics, text, 12, graphics.guiHeight() - 43, 0xFFCCCCCC);
		}
	}
}
