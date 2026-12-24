package com.prestige.gui;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.lwjgl.glfw.GLFW;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import com.prestige.core.Category;
import com.prestige.core.ConfigManager;
import com.prestige.core.Ctx;
import com.prestige.core.Input;
import com.prestige.core.Module;
import com.prestige.core.ModuleManager;
import com.prestige.core.PlayerData;
import com.prestige.core.PrestigeCore;
import com.prestige.core.Setting;
import com.prestige.core.Evidence;
import com.prestige.core.TestFramework;
import com.prestige.core.Theme;

/**
 * The BOB MADRID ClickGUI: a real 26.2 {@link Screen} with a sidebar category
 * list, module cards, a settings panel for the selected module, search,
 * filters, favorites, themes and profiles. Opened with Right Shift.
 */
public class PrestigeScreen extends Screen {
	private static boolean openFlag;

	public static boolean isOpen() {
		return openFlag;
	}

	public static void open(Minecraft mc) {
		if (mc == null) {
			return;
		}
		com.prestige.core.ScreenAccess.set(mc, new PrestigeScreen());
	}

	// Palette
	private static final int COL_PANEL = 0xD9081424;
	private static final int COL_BOX = 0xC20D1D33;
	private static final int COL_BOX2 = 0xD9122A44;
	private static final int COL_BORDER = 0xFF21507E;
	private static final int COL_TEXT = 0xFFD9E6EF;
	private static final int COL_DIM = 0xFF93B4CC;
	private static final int COL_FAINT = 0xFF64809C;
	private static final int COL_DARK_ON_ACCENT = 0xFF05231A;
	private static final int COL_GOLD = 0xFFFFC94D;

	private static final Category[] SIDEBAR_ORDER = {
			Category.COMBAT_TESTING, Category.MOVEMENT_TESTING, Category.PACKET_DIAGNOSTICS,
			Category.INVENTORY_TESTING, Category.GRIM_ANALYSIS,
			Category.COMBAT, Category.MOVEMENT, Category.VISUALS, Category.WORLD,
			Category.INVENTORY, Category.UTILITY, Category.ADVANCED
	};
	private static final String[] FILTER_LABELS = {"All", "Active", "Favorites", "Keybound"};
	private static final int[] SCALE_PRESETS = {100, 125, 150};

	private Category tab = Category.MOVEMENT;
	private Module selected;
	private String search = "";
	private int filter;
	private boolean compact;
	private int scaleIdx;
	private int profileIdx;
	private int view; // 0 modules, 1 scenarios, 2 reports
	private String selectedScenarioId;
	private int selectedReportIdx;
	private int cardScroll;
	private int settingsScroll;

	private Module captureBindFor;
	private Setting.TextSetting captureTextFor;
	private boolean captureSearch;

	private Setting<?> dragSetting;
	private int dragX;
	private int dragW;
	private double dragMin;
	private double dragMax;

	private final Set<String> favorites = new LinkedHashSet<>();
	private final Deque<String> recent = new ArrayDeque<>();

	private String toast = "";
	private long toastUntil;

	private int fpsFrames;
	private long fpsWindowStart;
	private int displayFps;

	private int mainRectX, mainRectY, mainRectW, mainRectH;
	private int setRectX, setRectY, setRectW, setRectH;

	private record Hit(int x, int y, int w, int h, Runnable action) {
		boolean contains(int mx, int my) {
			return mx >= x && mx < x + w && my >= y && my < y + h;
		}
	}

	private final List<Hit> hits = new ArrayList<>();
	private final List<Hit> hitsRight = new ArrayList<>();

	public PrestigeScreen() {
		super(Component.literal("BOB CLIENT"));
		openFlag = true;
		loadFavorites();
	}

	@Override
	public void removed() {
		openFlag = false;
		captureBindFor = null;
		captureTextFor = null;
		captureSearch = false;
		dragSetting = null;
		saveFavorites();
		super.removed();
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	private ModuleManager manager() {
		return PrestigeCore.manager();
	}

	private static int blend(int bg, int fg, double t) {
		int r = (int) (((bg >> 16) & 0xFF) * (1.0 - t) + ((fg >> 16) & 0xFF) * t);
		int g = (int) (((bg >> 8) & 0xFF) * (1.0 - t) + ((fg >> 8) & 0xFF) * t);
		int b = (int) ((bg & 0xFF) * (1.0 - t) + (fg & 0xFF) * t);
		return 0xFF000000 | (r << 16) | (g << 8) | b;
	}

	private static String truncate(String s, int maxW) {
		if (s == null) {
			return "";
		}
		if (Ctx.textWidth(s) <= maxW) {
			return s;
		}
		String suffix = "...";
		int sw = Ctx.textWidth(suffix);
		int end = s.length();
		while (end > 0 && Ctx.textWidth(s.substring(0, end)) + sw > maxW) {
			end--;
		}
		return s.substring(0, end) + suffix;
	}

	private void showToast(String msg) {
		toast = msg;
		toastUntil = System.currentTimeMillis() + 2600L;
	}

	private void updateFps() {
		long now = System.currentTimeMillis();
		if (fpsWindowStart == 0L) {
			fpsWindowStart = now;
		}
		fpsFrames++;
		if (now - fpsWindowStart >= 500L) {
			displayFps = (int) Math.round(fpsFrames * 1000.0 / Math.max(1L, now - fpsWindowStart));
			fpsFrames = 0;
			fpsWindowStart = now;
		}
	}

	// --- Rendering ------------------------------------------------------------

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		hits.clear();
		hitsRight.clear();
		updateFps();
		Minecraft mc = Minecraft.getInstance();
		if (dragSetting != null) {
			if (mc == null || !Input.mouseButtonDown(0)) {
				dragSetting = null;
			} else {
				applyDrag(Input.mouseX(mc));
			}
		}
		int accent = Theme.accent();

		double sf = 1.0 + scaleIdx * 0.15;
		int w = Math.max(320, Math.min((int) (648 * sf), this.width - 16));
		int h = Math.max(250, Math.min((int) (412 * sf), this.height - 16));
		int x = (this.width - w) / 2;
		int y = Math.max(6, (this.height - h) / 2);

		Ctx.fill(graphics, x, y, x + w, y + h, COL_PANEL);
		Ctx.outline(graphics, x, y, w, h, COL_BORDER);
		Ctx.outline(graphics, x + 2, y + 2, w - 4, h - 4, blend(COL_PANEL, accent, 0.20));

		int headerH = 32;
		int footerH = 15;
		int sidebarW = 126;
		int rightW = 188;
		int likedRight = x + w - rightW;
		int mainX = x + sidebarW + 10;
		int mainW = Math.max(80, likedRight - x - sidebarW - 18);

		drawHeader(graphics, x, y, w, headerH, accent);
		Ctx.fill(graphics, x + 4, y + headerH + 2, x + w - 4, y + headerH + 3, COL_BORDER);
		drawSidebar(graphics, x, y, sidebarW, headerH, footerH, h, accent);
		drawMain(graphics, mainX, y + headerH + 8, mainW, y + h - footerH, accent);
		drawSettingsPanel(graphics, likedRight, y + headerH + 4, rightW - 4, y + h - footerH - 2, accent);
		drawFooter(graphics, x, y + h - footerH, w, footerH, accent);

		if (!toast.isEmpty() && System.currentTimeMillis() < toastUntil) {
			int tw = Ctx.textWidth(toast) + 16;
			int tx = x + (w - tw) / 2;
			int ty = y + h - footerH - 20;
			Ctx.fill(graphics, tx, ty, tx + tw, ty + 13, blend(COL_BOX2, accent, 0.25));
			Ctx.outline(graphics, tx, ty, tw, 13, accent);
			Ctx.drawCenteredText(graphics, toast, tx + tw / 2, ty + 3, COL_TEXT);
		}
	}

	private void drawHeader(GuiGraphicsExtractor g, int x, int y, int w, int headerH, int accent) {
		int brandX = x + 27;
		int brandY = y + 7;
		drawLogoMark(g, x + 9, y + 6, accent);
		Ctx.drawText(g, "BOB ", brandX, brandY, 0xFFFFFFFF);
		int madridX = brandX + Ctx.textWidth("BOB ");
		Ctx.drawText(g, "CLIENT", madridX, brandY, accent);
		int chipX = madridX + Ctx.textWidth("CLIENT") + 6;
		String chip = "FABRIC v2.4.0";
		int chipW = Ctx.textWidth(chip) + 8;
		if (chipX + chipW < x + w - 260) {
			Ctx.fill(g, chipX, y + 7, chipX + chipW, y + 17, blend(COL_BOX2, accent, 0.35));
			Ctx.drawText(g, chip, chipX + 4, y + 8, accent);
		}

		// Right-side controls: GUI Scale, Compact Mode, Theme.
		int ctrlY = y + 8;
		int themeW = 104;
		int themeX = x + w - 10 - themeW;
		String themeLabel = themeDisplayName();
		boolean wide = w >= 560;
		if (wide) {
			Ctx.drawText(g, "Theme", themeX, y + 1, COL_FAINT);
		}
		Ctx.fill(g, themeX, ctrlY, themeX + themeW, ctrlY + 11, COL_BOX2);
		Ctx.outline(g, themeX, ctrlY, themeW, 11, COL_BORDER);
		Ctx.drawCenteredText(g, truncate(themeLabel, themeW - 14), themeX + themeW / 2, ctrlY + 2, COL_TEXT);
		hits.add(new Hit(themeX, ctrlY, themeW, 11, () -> cycleTheme(1)));
		hitsRight.add(new Hit(themeX, ctrlY, themeW, 11, () -> cycleTheme(-1)));

		String compactLabel = "Compact Mode";
		int compactTextX = themeX - 6 - Ctx.textWidth(compactLabel);
		if (wide) {
			Ctx.drawText(g, compactLabel, compactTextX, ctrlY + 2, compact ? COL_TEXT : COL_FAINT);
		}
		int pillX = compactTextX - 22;
		drawPill(g, pillX, ctrlY + 1, 20, 9, compact, accent);
		hits.add(new Hit(pillX - 2, ctrlY - 1, 24, 13, () -> {
			compact = !compact;
			showToast(compact ? "Compact mode on" : "Compact mode off");
		}));

		String scaleText = SCALE_PRESETS[scaleIdx] + "%";
		int scaleW = 44;
		int scaleX = pillX - 8 - scaleW;
		if (wide) {
			Ctx.drawText(g, "GUI Scale", scaleX, y + 1, COL_FAINT);
		}
		Ctx.fill(g, scaleX, ctrlY, scaleX + scaleW, ctrlY + 11, COL_BOX2);
		Ctx.outline(g, scaleX, ctrlY, scaleW, 11, COL_BORDER);
		Ctx.drawCenteredText(g, scaleText, scaleX + scaleW / 2, ctrlY + 2, COL_TEXT);
		hits.add(new Hit(scaleX, ctrlY, scaleW, 11, () -> {
			scaleIdx = (scaleIdx + 1) % SCALE_PRESETS.length;
		}));
		hitsRight.add(new Hit(scaleX, ctrlY, scaleW, 11, () -> {
			scaleIdx = (scaleIdx + SCALE_PRESETS.length - 1) % SCALE_PRESETS.length;
		}));

		// Search box between brand and controls.
		int searchX = chipX + chipW + 10;
		if (searchX < brandX + 130) {
			searchX = brandX + 130;
		}
		int searchW = Math.max(90, scaleX - 12 - searchX);
		Ctx.fill(g, searchX, ctrlY, searchX + searchW, ctrlY + 11, COL_BOX);
		Ctx.outline(g, searchX, ctrlY, searchW, 11, captureSearch ? accent : COL_BORDER);
		String searchText;
		if (captureSearch || !search.isEmpty()) {
			searchText = search + (captureSearch ? "_" : "");
			Ctx.drawText(g, truncate(searchText, searchW - 8), searchX + 4, ctrlY + 2, COL_TEXT);
		} else {
			searchText = "[Ctrl + F] Search modules, binds, or configs...";
			Ctx.drawText(g, truncate(searchText, searchW - 8), searchX + 4, ctrlY + 2, COL_FAINT);
		}
		final int sx = searchX;
		final int sy = ctrlY;
		final int sw = searchW;
		hits.add(new Hit(sx, sy, sw, 11, () -> {
			captureSearch = true;
			captureTextFor = null;
			captureBindFor = null;
		}));
	}

	private void drawSidebar(GuiGraphicsExtractor g, int x, int y, int sidebarW, int headerH, int footerH, int panelH, int accent) {
		ModuleManager manager = manager();
		int rowY = y + headerH + 8;
		int rowH = 19;
		for (Category cat : SIDEBAR_ORDER) {
			boolean isTab = tab == cat && search.isEmpty();
			if (isTab) {
				Ctx.fill(g, x + 4, rowY, x + sidebarW - 2, rowY + rowH - 2, COL_BOX2);
				Ctx.fill(g, x + 4, rowY, x + 7, rowY + rowH - 2, accent);
			}
			int dotColor = isTab ? accent : COL_FAINT;
			Ctx.fill(g, x + 12, rowY + 5, x + 17, rowY + 10, dotColor);
			Ctx.drawText(g, cat.label, x + 24, rowY + 5, isTab ? 0xFFFFFFFF : COL_DIM);
			boolean anyActive = manager != null && manager.byCategory(cat).stream().anyMatch(m -> m.enabled);
			if (anyActive) {
				String a = "ACTIVE";
				int aw = Ctx.textWidth(a) + 6;
				int ax = x + sidebarW - 4 - aw;
				Ctx.fill(g, ax, rowY + 3, ax + aw, rowY + 12, blend(COL_BOX, accent, 0.30));
				Ctx.drawText(g, a, ax + 3, rowY + 4, accent);
			}
			final Category selectedCat = cat;
			final int hitY = rowY;
			hits.add(new Hit(x + 4, hitY, sidebarW - 6, rowH - 2, () -> {
				tab = selectedCat;
				view = 0;
				search = "";
				captureSearch = false;
				cardScroll = 0;
			}));
			rowY += rowH;
		}

		// BOB testing views (Test Scenarios / Session Reports).
		Ctx.fill(g, x + 8, rowY + 2, x + sidebarW - 10, rowY + 3, COL_BORDER);
		rowY += 6;
		String[][] viewRows = {{"Test Scenarios", "1"}, {"Session Reports", "2"}};
		for (String[] vr : viewRows) {
			int v = Integer.parseInt(vr[1]);
			boolean isView = view == v;
			if (isView) {
				Ctx.fill(g, x + 4, rowY, x + sidebarW - 2, rowY + rowH - 2, COL_BOX2);
				Ctx.fill(g, x + 4, rowY, x + 7, rowY + rowH - 2, accent);
			}
			Ctx.fill(g, x + 12, rowY + 5, x + 17, rowY + 10, isView ? accent : COL_FAINT);
			Ctx.drawText(g, vr[0], x + 24, rowY + 5, isView ? 0xFFFFFFFF : COL_DIM);
			if (v == 1 && TestFramework.isActive()) {
				String a = "LIVE";
				int aw = Ctx.textWidth(a) + 6;
				int ax = x + sidebarW - 4 - aw;
				Ctx.fill(g, ax, rowY + 3, ax + aw, rowY + 12, blend(COL_BOX, accent, 0.30));
				Ctx.drawText(g, a, ax + 3, rowY + 4, accent);
			}
			final int fv = v;
			final int hitY2 = rowY;
			hits.add(new Hit(x + 4, hitY2, sidebarW - 6, rowH - 2, () -> {
				view = fv;
				captureSearch = false;
				cardScroll = 0;
			}));
			rowY += rowH;
		}

		// Profile selector + user box at the bottom of the sidebar.
		int bottomY = y + panelH - footerH;
		int profY = bottomY - 46;
		Ctx.fill(g, x + 6, profY, x + sidebarW - 6, profY + 18, COL_BOX);
		Ctx.outline(g, x + 6, profY, sidebarW - 12, 18, COL_BORDER);
		Ctx.fill(g, x + 10, profY + 5, x + 16, profY + 12, COL_FAINT);
		Ctx.drawText(g, truncate(profileLabel(), sidebarW - 36), x + 21, profY + 5, COL_TEXT);
		Ctx.drawText(g, ">", x + sidebarW - 14, profY + 5, COL_DIM);
		hits.add(new Hit(x + 6, profY, sidebarW - 12, 18, this::cycleProfile));

		int userY = bottomY - 24;
		Ctx.fill(g, x + 11, userY + 2, x + 25, userY + 16, blend(COL_BOX2, accent, 0.45));
		String user = "Guest";
		try {
			Minecraft mc = Minecraft.getInstance();
			if (mc != null && mc.player != null) {
				user = mc.player.getName().getString();
			}
		} catch (Throwable ignored) {
		}
		Ctx.drawText(g, truncate(user, sidebarW - 40), x + 31, userY + 2, COL_TEXT);
		Ctx.drawText(g, "BOB CLIENT", x + 31, userY + 12, COL_FAINT);
	}

	private void drawMain(GuiGraphicsExtractor g, int x, int y, int w, int bottomY, int accent) {
		ModuleManager manager = manager();
		if (view == 1) {
			drawScenariosView(g, x, y, w, bottomY, accent);
			return;
		}
		if (view == 2) {
			drawReportsView(g, x, y, w, bottomY, accent);
			return;
		}
		boolean searching = !search.isEmpty();
		String title = searching ? "SEARCH RESULTS" : tab.label.toUpperCase(java.util.Locale.ROOT);
		Ctx.drawText(g, title, x, y, 0xFFFFFFFF);

		List<Module> base = manager == null ? List.of()
				: (searching ? manager.search(search) : manager.byCategory(tab));
		long activeCount = base.stream().filter(m -> m.enabled).count();
		String sub = activeCount + " modules active | Total " + base.size();
		Ctx.drawText(g, sub, x, y + 10, COL_FAINT);

		// Filter chips on the right of the title row.
		int chipY = y;
		int cx = x + w;
		for (int i = FILTER_LABELS.length - 1; i >= 0; i--) {
			String label = FILTER_LABELS[i];
			int cw = Ctx.textWidth(label) + 12;
			cx -= cw;
			boolean active = filter == i;
			Ctx.fill(g, cx, chipY, cx + cw, chipY + 11, active ? blend(COL_BOX2, accent, 0.30) : COL_BOX);
			Ctx.outline(g, cx, chipY, cw, 11, active ? accent : COL_BORDER);
			Ctx.drawCenteredText(g, label, cx + cw / 2, chipY + 2, active ? accent : COL_DIM);
			final int f = i;
			final int fx = cx;
			hits.add(new Hit(fx, chipY, cw, 11, () -> {
				filter = f;
				cardScroll = 0;
			}));
			cx -= 4;
		}

		int boxesY = y + 22;
		int boxesBottom = boxesY;
		if (!compact) {
			int halfW = (w - 6) / 2;
			boolean hasRecent = !recent.isEmpty();
			boolean hasFavs = !favorites.isEmpty();
			if (hasRecent && hasFavs) {
				boxesBottom = drawChipBox(g, x, boxesY, halfW, "Recently Enabled", recentChips(manager), accent);
				drawChipBox(g, x + halfW + 6, boxesY, halfW, "Favorites", favoriteChips(manager), accent);
			} else if (hasRecent) {
				boxesBottom = drawChipBox(g, x, boxesY, w, "Recently Enabled", recentChips(manager), accent);
			} else if (hasFavs) {
				boxesBottom = drawChipBox(g, x, boxesY, w, "Favorites", favoriteChips(manager), accent);
			}
			if (hasRecent || hasFavs) {
				boxesBottom += 6;
			}
		}

		List<Module> visible = new ArrayList<>();
		for (Module m : base) {
			if (filter == 1 && !m.enabled) {
				continue;
			}
			if (filter == 2 && !favorites.contains(m.name)) {
				continue;
			}
			if (filter == 3 && m.keybind < 0) {
				continue;
			}
			visible.add(m);
		}

		int areaX = x;
		int areaY = boxesBottom;
		int areaW = w;
		int areaH = Math.max(20, bottomY - areaY - 2);
		mainRectX = areaX;
		mainRectY = areaY;
		mainRectW = areaW;
		mainRectH = areaH;

		int cardH = compact ? 24 : 38;
		int gap = 6;
		int cardW = Math.max(90, (areaW - gap) / 2);
		int rows = (visible.size() + 1) / 2;
		int totalH = rows * (cardH + gap);
		int maxScroll = Math.max(0, totalH - areaH + gap);
		cardScroll = Math.max(0, Math.min(cardScroll, maxScroll));

		g.enableScissor(areaX, areaY, areaX + areaW, areaY + areaH);
		if (visible.isEmpty()) {
			Ctx.drawCenteredText(g, "No modules match the current filter.", areaX + areaW / 2, areaY + 10, COL_FAINT);
		}
		for (int i = 0; i < visible.size(); i++) {
			Module m = visible.get(i);
			int col = i % 2;
			int row = i / 2;
			int cardX = areaX + col * (cardW + gap);
			int cardY = areaY - cardScroll + row * (cardH + gap);
			if (cardY + cardH < areaY || cardY > areaY + areaH) {
				continue;
			}
			boolean fullyVisible = cardY >= areaY && cardY + cardH <= areaY + areaH;
			boolean isSelected = selected != null && selected.name.equals(m.name);
			int bg = isSelected ? blend(COL_BOX2, accent, 0.28) : COL_BOX;
			Ctx.fill(g, cardX, cardY, cardX + cardW, cardY + cardH, bg);
			Ctx.outline(g, cardX, cardY, cardW, cardH, isSelected ? accent : COL_BORDER);
			Ctx.drawText(g, truncate(m.name, cardW - 44), cardX + 8, cardY + 4,
					m.enabled ? 0xFFFFFFFF : COL_TEXT);

			// Toggle pill (top-right).
			int pillX = cardX + cardW - 28;
			int pillY = cardY + 4;
			drawPill(g, pillX, pillY, 20, 9, m.enabled, accent);

			if (!compact) {
				Ctx.drawText(g, truncate(m.description, cardW - 16), cardX + 8, cardY + 14, COL_FAINT);
				// Keybind chip (bottom-left).
				String bind = m.keybind >= 0 ? Input.keyName(m.keybind) : "NONE";
				int bw = Ctx.textWidth(bind) + 8;
				int bx = cardX + 8;
				int by = cardY + cardH - 12;
				Ctx.fill(g, bx, by, bx + bw, by + 9, COL_BOX2);
				Ctx.outline(g, bx, by, bw, 9, COL_BORDER);
				Ctx.drawText(g, bind, bx + 4, by + 1, m.keybind >= 0 ? accent : COL_FAINT);
				// Favorite star (bottom-right).
				boolean fav = favorites.contains(m.name);
				Ctx.drawText(g, "*", cardX + cardW - 24, by + 1, fav ? COL_GOLD : COL_FAINT);
			}

			if (fullyVisible) {
				final Module target = m;
				hits.add(new Hit(cardX, cardY, cardW, cardH, () -> selectModule(target)));
				hits.add(new Hit(pillX - 2, pillY - 2, 24, 13, () -> toggleModule(target)));
				if (!compact) {
					String bind = target.keybind >= 0 ? Input.keyName(target.keybind) : "NONE";
					int bw = Ctx.textWidth(bind) + 8;
					hits.add(new Hit(cardX + 8, cardY + cardH - 12, bw, 9, () -> {
						selectModule(target);
						captureBindFor = target;
						captureTextFor = null;
						captureSearch = false;
						showToast("Press a key for " + target.name);
					}));
					hits.add(new Hit(cardX + cardW - 28, cardY + cardH - 13, 14, 11, () -> toggleFavorite(target)));
				}
			}
		}
		g.disableScissor();

		if (maxScroll > 0) {
			int trackX = areaX + areaW - 4;
			Ctx.fill(g, trackX, areaY, trackX + 3, areaY + areaH, 0xFF1A2B38);
			int thumbH = Math.max(14, areaH * areaH / Math.max(1, totalH));
			int thumbY = areaY + (areaH - thumbH) * cardScroll / Math.max(1, maxScroll);
			Ctx.fill(g, trackX, thumbY, trackX + 3, thumbY + thumbH, blend(COL_BOX2, accent, 0.5));
		}
	}

	private int drawChipBox(GuiGraphicsExtractor g, int x, int y, int w, String label, List<Module> chips, int accent) {
		int h = 24;
		Ctx.fill(g, x, y, x + w, y + h, COL_BOX);
		Ctx.outline(g, x, y, w, h, COL_BORDER);
		Ctx.drawText(g, label, x + 6, y + 3, COL_DIM);
		int cx = x + 6;
		int cy = y + 13;
		for (Module m : chips) {
			String text = m.name + (m.keybind >= 0 ? " (" + Input.keyName(m.keybind) + ")" : "");
			int cw = Ctx.textWidth(text) + 8;
			if (cx + cw > x + w - 4) {
				break;
			}
			Ctx.fill(g, cx, cy, cx + cw, cy + 9, COL_BOX2);
			Ctx.outline(g, cx, cy, cw, 9, blend(COL_BOX2, accent, 0.4));
			Ctx.drawText(g, text, cx + 4, cy + 1, COL_TEXT);
			final Module target = m;
			hits.add(new Hit(cx, cy, cw, 9, () -> {
				tab = target.category;
				search = "";
				captureSearch = false;
				cardScroll = 0;
				selectModule(target);
			}));
			cx += cw + 4;
		}
		return y + h;
	}

	private List<Module> recentChips(ModuleManager manager) {
		List<Module> out = new ArrayList<>();
		if (manager == null) {
			return out;
		}
		for (String name : recent) {
			Module m = manager.get(name);
			if (m != null) {
				out.add(m);
			}
		}
		return out;
	}

	private List<Module> favoriteChips(ModuleManager manager) {
		List<Module> out = new ArrayList<>();
		if (manager == null) {
			return out;
		}
		for (String name : favorites) {
			Module m = manager.get(name);
			if (m != null) {
				out.add(m);
			}
		}
		return out;
	}

	private void drawSettingsPanel(GuiGraphicsExtractor g, int x, int y, int w, int bottomY, int accent) {
		Ctx.fill(g, x, y, x + w, bottomY, blend(COL_PANEL, 0xFF000000, 0.0));
		Ctx.fill(g, x, y, x + 1, bottomY, COL_BORDER);
		int innerX = x + 8;
		int innerW = w - 16;
		if (view == 1) {
			drawScenarioPanel(g, x, y, w, bottomY, accent);
			return;
		}
		if (view == 2) {
			drawReportPanel(g, x, y, w, bottomY, accent);
			return;
		}
		if (selected == null) {
			Ctx.drawText(g, "Select a module", innerX, y + 6, COL_FAINT);
			Ctx.drawText(g, "Click a card to edit", innerX, y + 16, COL_FAINT);
			Ctx.drawText(g, "its settings here.", innerX, y + 26, COL_FAINT);
			setRectX = innerX;
			setRectY = y;
			setRectW = innerW;
			setRectH = Math.max(0, bottomY - y);
			return;
		}
		Module m = selected;
		Ctx.drawText(g, truncate(m.name + " Settings", innerW - 52), innerX, y + 2, 0xFFFFFFFF);
		String badge = m.enabled ? "Active" : "Off";
		int bw = Ctx.textWidth(badge) + 10;
		int bx = x + w - 8 - bw;
		Ctx.fill(g, bx, y + 1, bx + bw, y + 11, m.enabled ? accent : COL_BOX2);
		Ctx.drawText(g, badge, bx + 5, y + 2, m.enabled ? COL_DARK_ON_ACCENT : COL_FAINT);

		// Reset button.
		int btnY = y + 15;
		Ctx.fill(g, innerX, btnY, innerX + innerW, btnY + 12, COL_BOX2);
		Ctx.outline(g, innerX, btnY, innerW, 12, COL_BORDER);
		Ctx.drawCenteredText(g, "Reset to Default", innerX + innerW / 2, btnY + 2, COL_TEXT);
		hits.add(new Hit(innerX, btnY, innerW, 12, () -> {
			for (Setting<?> s : m.settings) {
				s.reset();
			}
			showToast(m.name + " reset to defaults");
			PlayerData.logEvent("Reset " + m.name + " to defaults");
		}));

		int listY = btnY + 16;
		int listH = Math.max(16, bottomY - listY);
		setRectX = innerX;
		setRectY = listY;
		setRectW = innerW;
		setRectH = listH;

		// Total height first so scroll can clamp.
		int totalH = 0;
		for (Setting<?> s : m.settings) {
			totalH += settingBlockHeight(s) + 4;
		}
		totalH += 24; // keybind row
		int maxScroll = Math.max(0, totalH - listH);
		settingsScroll = Math.max(0, Math.min(settingsScroll, maxScroll));

		g.enableScissor(innerX - 2, listY, innerX + innerW + 2, listY + listH);
		int sy = listY - settingsScroll;
		for (Setting<?> s : m.settings) {
			int bh = settingBlockHeight(s);
			if (sy + bh >= listY && sy <= listY + listH) {
				boolean fullyVisible = sy >= listY && sy + bh <= listY + listH;
				drawSettingRow(g, s, m, innerX, sy, innerW, accent, fullyVisible);
			}
			sy += bh + 4;
		}
		// Keybind row.
		if (sy >= listY && sy + 20 <= listY + listH) {
			Ctx.drawText(g, "Keybind", innerX, sy + 1, COL_DIM);
			String label = captureBindFor == m ? "Press a key... (Esc cancels)"
					: "(Press Key: " + (m.keybind >= 0 ? Input.keyName(m.keybind) : "Unbound") + ")";
			Ctx.fill(g, innerX, sy + 10, innerX + innerW, sy + 20, COL_BOX);
			Ctx.outline(g, innerX, sy + 10, innerW, 10, captureBindFor == m ? accent : COL_BORDER);
			Ctx.drawCenteredText(g, truncate(label, innerW - 8), innerX + innerW / 2, sy + 11,
					captureBindFor == m ? accent : COL_TEXT);
			hits.add(new Hit(innerX, sy, innerW, 20, () -> {
				selectModule(m);
				captureBindFor = m;
				captureTextFor = null;
				captureSearch = false;
				showToast("Press a key for " + m.name);
			}));
		}
		g.disableScissor();

		if (maxScroll > 0) {
			int trackX = x + w - 5;
			Ctx.fill(g, trackX, listY, trackX + 3, listY + listH, 0xFF1A2B38);
			int thumbH = Math.max(12, listH * listH / Math.max(1, totalH));
			int thumbY = listY + (listH - thumbH) * settingsScroll / Math.max(1, maxScroll);
			Ctx.fill(g, trackX, thumbY, trackX + 3, thumbY + thumbH, blend(COL_BOX2, accent, 0.5));
		}
	}

	private int settingBlockHeight(Setting<?> s) {
		if (s instanceof Setting.IntSetting || s instanceof Setting.DoubleSetting) {
			return 30;
		}
		if (s instanceof Setting.ChoiceSetting) {
			return 20;
		}
		if (s instanceof Setting.TextSetting) {
			return 20;
		}
		return 14; // bool
	}

	private void drawSettingRow(GuiGraphicsExtractor g, Setting<?> s, Module owner, int x, int y, int w, int accent, boolean fullyVisible) {
		if (s instanceof Setting.BoolSetting boolS) {
			Ctx.outline(g, x, y + 1, 9, 9, COL_BORDER);
			if (Boolean.TRUE.equals(boolS.get())) {
				Ctx.fill(g, x + 2, y + 3, x + 7, y + 8, accent);
			}
			Ctx.drawText(g, truncate(s.name, w - 20), x + 15, y + 1, COL_TEXT);
			if (fullyVisible) {
				hits.add(new Hit(x, y, w, 12, () -> {
					boolS.toggle();
					PlayerData.logEvent(owner.name + " -> " + s.name + " = " + boolS.get());
				}));
			}
			return;
		}
		if (s instanceof Setting.IntSetting intS) {
			Ctx.drawText(g, truncate(s.name, w - 44), x, y, COL_DIM);
			String v = String.valueOf(intS.get());
			Ctx.drawText(g, v, x + w - Ctx.textWidth(v), y, COL_TEXT);
			drawSlider(g, x, y + 12, w, (intS.get() - intS.min) / (double) Math.max(1, intS.max - intS.min), accent);
			Ctx.drawText(g, String.valueOf(intS.min), x, y + 21, COL_FAINT);
			String max = String.valueOf(intS.max);
			Ctx.drawText(g, max, x + w - Ctx.textWidth(max), y + 21, COL_FAINT);
			if (fullyVisible) {
				final int sx = x;
				final int sy = y;
				hits.add(new Hit(sx, sy, w, 26, () -> beginDrag(intS, double.class, intS.min, intS.max, sx, sx + w)));
			}
			return;
		}
		if (s instanceof Setting.DoubleSetting dblS) {
			Ctx.drawText(g, truncate(s.name, w - 52), x, y, COL_DIM);
			String v = formatDouble(dblS.get());
			Ctx.drawText(g, v, x + w - Ctx.textWidth(v), y, COL_TEXT);
			drawSlider(g, x, y + 12, w, (dblS.get() - dblS.min) / Math.max(0.0001, dblS.max - dblS.min), accent);
			Ctx.drawText(g, formatDouble(dblS.min), x, y + 21, COL_FAINT);
			String max = formatDouble(dblS.max);
			Ctx.drawText(g, max, x + w - Ctx.textWidth(max), y + 21, COL_FAINT);
			if (fullyVisible) {
				final int sx = x;
				final int sy = y;
				hits.add(new Hit(sx, sy, w, 26, () -> beginDrag(dblS, double.class, dblS.min, dblS.max, sx, sx + w)));
			}
			return;
		}
		if (s instanceof Setting.ChoiceSetting) {
			Ctx.drawText(g, truncate(s.name, w - 86), x, y + 2, COL_DIM);
			String v = String.valueOf(s.get());
			int bw = Math.min(w - 4, Ctx.textWidth(v) + 22);
			int bx = x + w - bw;
			Ctx.fill(g, bx, y + 1, bx + bw, y + 12, COL_BOX2);
			Ctx.outline(g, bx, y + 1, bw, 11, COL_BORDER);
			Ctx.drawText(g, truncate(v, bw - 20), bx + 5, y + 3, COL_TEXT);
			Ctx.drawText(g, "v", bx + bw - 10, y + 3, COL_FAINT);
			if (fullyVisible) {
				hits.add(new Hit(bx, y + 1, bw, 11, () -> {
					s.adjust(1);
					PlayerData.logEvent(owner.name + " -> " + s.name + " = " + s.get());
				}));
				hitsRight.add(new Hit(bx, y + 1, bw, 11, () -> {
					s.adjust(-1);
					PlayerData.logEvent(owner.name + " -> " + s.name + " = " + s.get());
				}));
			}
			return;
		}
		if (s instanceof Setting.TextSetting textS) {
			Ctx.drawText(g, truncate(s.name, w - 86), x, y + 2, COL_DIM);
			String v = textS.get() == null || textS.get().isEmpty() ? "(empty)" : textS.get();
			int bw = Math.min(w - 4, Math.max(56, Ctx.textWidth(v) + 12));
			int bx = x + w - bw;
			boolean capturing = captureTextFor == textS;
			Ctx.fill(g, bx, y + 1, bx + bw, y + 12, COL_BOX);
			Ctx.outline(g, bx, y + 1, bw, 11, capturing ? accent : COL_BORDER);
			Ctx.drawText(g, truncate(v + (capturing ? "_" : ""), bw - 8), bx + 4, y + 3, capturing ? accent : COL_TEXT);
			if (fullyVisible) {
				hits.add(new Hit(bx, y, bw, 14, () -> {
					captureTextFor = textS;
					captureSearch = false;
					captureBindFor = null;
				}));
			}
			return;
		}
		// Fallback generic row.
		Ctx.drawText(g, truncate(s.name, w - 50), x, y + 1, COL_DIM);
		String v = fmtValue(s);
		Ctx.drawText(g, v, x + w - Ctx.textWidth(v), y + 1, COL_TEXT);
	}

	private void drawSlider(GuiGraphicsExtractor g, int x, int y, int w, double frac, int accent) {
		frac = Math.max(0.0, Math.min(1.0, frac));
		Ctx.fill(g, x, y, x + w, y + 3, 0xFF2A3F4E);
		int fillW = (int) Math.round(w * frac);
		if (fillW > 0) {
			Ctx.fill(g, x, y, x + fillW, y + 3, accent);
		}
		int knobX = Math.max(x, Math.min(x + w - 5, x + fillW - 2));
		Ctx.fill(g, knobX, y - 2, knobX + 5, y + 5, 0xFFFFFFFF);
	}

	private void drawPill(GuiGraphicsExtractor g, int x, int y, int w, int h, boolean on, int accent) {
		Ctx.fill(g, x, y, x + w, y + h, on ? accent : 0xFF3A4A55);
		int knobW = Math.max(5, w / 2 - 2);
		int knobX = on ? x + w - knobW - 1 : x + 1;
		Ctx.fill(g, knobX, y + 1, knobX + knobW, y + h - 1, 0xFFFFFFFF);
	}

	private void drawFooter(GuiGraphicsExtractor g, int x, int y, int w, int footerH, int accent) {
		Ctx.fill(g, x + 2, y, x + w - 2, y + 1, COL_BORDER);
		ModuleManager manager = manager();
		long enabled = manager == null ? 0 : manager.enabledCount();
		int total = manager == null ? 0 : manager.modules().size();
		String ping = footerPing();
		String stats = "FPS: " + displayFps + " | Ping: " + ping + " | Modules: " + enabled + "/" + total + " | ";
		String brand = "BOB CLIENT - Built to Test";
		int totalW = Ctx.textWidth(stats) + Ctx.textWidth(brand);
		int sx = x + w - 8 - totalW;
		Ctx.drawText(g, stats, sx, y + footerH - 8, COL_FAINT);
		Ctx.drawText(g, brand, sx + Ctx.textWidth(stats), y + footerH - 8, accent);
	}

	private String footerPing() {
		try {
			Minecraft mc = Minecraft.getInstance();
			if (mc != null && mc.player != null && mc.getConnection() != null) {
				var info = mc.getConnection().getPlayerInfo(mc.player.getUUID());
				if (info != null && info.getLatency() >= 0) {
					return info.getLatency() + "ms";
				}
			}
		} catch (Throwable ignored) {
		}
		return "--";
	}

	// --- Actions ----------------------------------------------------------------

	private void selectModule(Module m) {
		selected = m;
		settingsScroll = 0;
	}

	private void toggleModule(Module m) {
		ModuleManager manager = manager();
		boolean now;
		if (manager != null) {
			now = manager.toggle(m.name);
		} else {
			m.toggle();
			now = m.enabled;
		}
		if (now) {
			recent.remove(m.name);
			recent.addFirst(m.name);
			while (recent.size() > 5) {
				recent.removeLast();
			}
		}
		showToast("Module '" + m.name + "' " + (now ? "enabled" : "disabled"));
		PlayerData.logEvent("Module " + m.name + " " + (now ? "enabled" : "disabled"));
	}

	private void toggleFavorite(Module m) {
		if (favorites.contains(m.name)) {
			favorites.remove(m.name);
			showToast(m.name + " removed from favorites");
		} else {
			favorites.add(m.name);
			showToast(m.name + " added to favorites");
		}
		saveFavorites();
	}

	private void cycleProfile() {
		ModuleManager manager = manager();
		profileIdx = (profileIdx + 1) % 6;
		if (manager != null) {
			if (profileIdx == 0) {
				ConfigManager.load(manager);
			} else {
				ConfigManager.loadProfile(manager, profileIdx);
			}
			showToast("Loaded " + profileLabel());
		}
		cardScroll = 0;
	}

	private String profileLabel() {
		return profileIdx == 0 ? "Default.json" : "Profile" + profileIdx + ".json";
	}

	private String themeDisplayName() {
		String value = "Prestige";
		ModuleManager manager = manager();
		if (manager != null) {
			Module tm = manager.get("Theme Manager");
			if (tm != null) {
				Setting<String> s = tm.setting("Accent");
				if (s != null && s.get() != null) {
					value = s.get();
				}
			}
		}
		return switch (value) {
			case "Ice" -> "Midnight Cyan";
			case "Emerald" -> "Matrix Green";
			case "Crimson" -> "Crimson";
			case "Azure" -> "Electric Blue";
			case "Amber" -> "Amber";
			case "Rose" -> "Rose";
			case "Prestige" -> "Prestige Violet";
			default -> "Prestige Violet";
		};
	}

	private void cycleTheme(int dir) {
		ModuleManager manager = manager();
		if (manager == null) {
			return;
		}
		Module tm = manager.get("Theme Manager");
		if (tm == null) {
			return;
		}
		Setting<String> s = tm.setting("Accent");
		if (s != null) {
			s.adjust(dir);
			showToast("Theme: " + themeDisplayName());
		}
	}

	private void beginDrag(Setting<?> s, Class<?> unused, double min, double max, int x1, int x2) {
		dragSetting = s;
		dragX = x1;
		dragW = Math.max(1, x2 - x1);
		dragMin = min;
		dragMax = max;
		Minecraft mc = Minecraft.getInstance();
		if (mc != null) {
			applyDrag(Input.mouseX(mc));
		}
	}

	@SuppressWarnings("unchecked")
	private void applyDrag(int mouseX) {
		if (dragSetting == null) {
			return;
		}
		double frac = (mouseX - dragX) / (double) dragW;
		frac = Math.max(0.0, Math.min(1.0, frac));
		double val = dragMin + frac * (dragMax - dragMin);
		if (dragSetting instanceof Setting.IntSetting intS) {
			int iv = (int) Math.round(val);
			if (intS.step > 0) {
				iv = Math.round(iv / (float) intS.step) * intS.step;
			}
			iv = Math.max(intS.min, Math.min(intS.max, iv));
			intS.set(iv);
		} else if (dragSetting instanceof Setting.DoubleSetting dblS) {
			if (dblS.step > 0) {
				val = Math.round(val / dblS.step) * dblS.step;
			}
			val = Math.max(dblS.min, Math.min(dblS.max, val));
			dblS.set(Math.round(val * 100.0) / 100.0);
		}
	}

	private String fmtValue(Setting<?> s) {
		if (s instanceof Setting.BoolSetting) {
			return Boolean.TRUE.equals(s.get()) ? "ON" : "OFF";
		}
		if (s instanceof Setting.DoubleSetting) {
			return formatDouble((Double) s.get());
		}
		if (s instanceof Setting.TextSetting) {
			String v = (String) s.get();
			return v == null || v.isEmpty() ? "(empty)" : v;
		}
		return String.valueOf(s.get());
	}

	private String formatDouble(double v) {
		double r = Math.round(v * 100.0) / 100.0;
		if (r == Math.rint(r)) {
			return String.valueOf((long) r);
		}
		return String.valueOf(r);
	}


	// --- BOB CLIENT testing views ----------------------------------------------

	private void drawScenariosView(GuiGraphicsExtractor g, int x, int y, int w, int bottomY, int accent) {
		Ctx.drawText(g, "TEST SCENARIOS", x, y, 0xFFFFFFFF);
		String sub = TestFramework.isActive()
				? "Running: " + TestFramework.active().name() + " " + (int) (TestFramework.progress() * 100) + "%"
				: "Select a scenario, then start the test";
		Ctx.drawText(g, sub, x, y + 10, COL_FAINT);
		int listY = y + 24;
		if (TestFramework.isActive() && promptVisible()) {
			for (String line : wrapText(TestFramework.prompt(), w - 8)) {
				Ctx.drawText(g, line, x, listY, accent);
				listY += 10;
			}
			listY += 4;
		}
		int rowH = 28;
		int ry = listY;
		for (TestFramework.ScenarioDef def : TestFramework.scenarios()) {
			if (ry + rowH > bottomY - 20) {
				break;
			}
			boolean sel = def.id().equals(selectedScenarioId);
			boolean running = TestFramework.isActive() && TestFramework.active().id().equals(def.id());
			Ctx.fill(g, x, ry, x + w, ry + rowH - 2, sel ? blend(COL_BOX2, accent, 0.28) : COL_BOX);
			Ctx.outline(g, x, ry, w, rowH - 2, sel ? accent : COL_BORDER);
			Ctx.drawText(g, truncate(def.name(), w - 70), x + 8, ry + 3, running ? accent : 0xFFFFFFFF);
			Ctx.drawText(g, TestFramework.durationSeconds() + "s", x + w - 34, ry + 3, COL_FAINT);
			Ctx.drawText(g, truncate(def.description(), w - 16), x + 8, ry + 14, COL_FAINT);
			final String id = def.id();
			final int hitY = ry;
			hits.add(new Hit(x, hitY, w, rowH - 2, () -> selectedScenarioId = id));
			ry += rowH;
		}
		int btnY = bottomY - 15;
		String btn = TestFramework.isActive() ? "Abort Test" : "Start Selected Test";
		Ctx.fill(g, x, btnY, x + w, btnY + 13, blend(COL_BOX2, accent, 0.35));
		Ctx.outline(g, x, btnY, w, 13, accent);
		Ctx.drawCenteredText(g, btn, x + w / 2, btnY + 3, COL_TEXT);
		hits.add(new Hit(x, btnY, w, 13, () -> {
			if (TestFramework.isActive()) {
				TestFramework.abort("aborted from GUI");
				showToast("Test aborted");
			} else {
				String id = selectedScenarioId != null ? selectedScenarioId : TestFramework.scenarios().get(0).id();
				selectedScenarioId = id;
				TestFramework.start(id);
				showToast("Started " + TestFramework.definition(id).name());
			}
		}));
	}

	private boolean promptVisible() {
		ModuleManager m = manager();
		if (m == null) {
			return true;
		}
		Module sm = m.get("Test Scenario Manager");
		if (sm == null) {
			return true;
		}
		Setting<Boolean> s = sm.setting("Prompt HUD");
		return s == null || Boolean.TRUE.equals(s.get());
	}

	private void drawScenarioPanel(GuiGraphicsExtractor g, int x, int y, int w, int bottomY, int accent) {
		int innerX = x + 8;
		int innerW = w - 16;
		String id = selectedScenarioId;
		if (id == null && !TestFramework.scenarios().isEmpty()) {
			id = TestFramework.scenarios().get(0).id();
			selectedScenarioId = id;
		}
		TestFramework.ScenarioDef def = id == null ? null : TestFramework.definition(id);
		if (def == null) {
			Ctx.drawText(g, "No scenario selected", innerX, y + 6, COL_FAINT);
			return;
		}
		int ly = y + 2;
		Ctx.drawText(g, truncate(def.name(), innerW), innerX, ly, 0xFFFFFFFF);
		ly += 12;
		for (String line : wrapText(def.description(), innerW)) {
			Ctx.drawText(g, line, innerX, ly, COL_DIM);
			ly += 10;
		}
		ly += 4;
		Ctx.drawText(g, "Instructions:", innerX, ly, accent);
		ly += 11;
		for (String line : wrapText(def.instructions(), innerW)) {
			Ctx.drawText(g, line, innerX, ly, COL_TEXT);
			ly += 10;
		}
		ly += 4;
		Ctx.drawText(g, "Expected checks:", innerX, ly, accent);
		ly += 11;
		for (String line : TestFramework.checkDescriptions(def.id())) {
			Ctx.drawText(g, truncate(line, innerW), innerX, ly, COL_DIM);
			ly += 10;
		}
		ly += 4;
		Ctx.drawText(g, "Expected clean: " + def.expectedClean(), innerX, ly, COL_FAINT);
		ly += 11;
		Ctx.drawText(g, TestFramework.isActive()
				? "Status: RUNNING " + (int) (TestFramework.progress() * 100) + "%"
				: "Status: idle", innerX, ly, COL_FAINT);
	}

	private void drawReportsView(GuiGraphicsExtractor g, int x, int y, int w, int bottomY, int accent) {
		Ctx.drawText(g, "SESSION REPORTS", x, y, 0xFFFFFFFF);
		List<TestFramework.Report> history = TestFramework.history();
		Ctx.drawText(g, history.size() + " recorded runs | newest first", x, y + 10, COL_FAINT);
		int ry = y + 24;
		if (history.isEmpty()) {
			Ctx.drawText(g, "No test runs yet. Start a scenario from Test Scenarios.", x, ry, COL_FAINT);
			return;
		}
		SimpleDateFormat fmt = new SimpleDateFormat("HH:mm:ss");
		for (int i = 0; i < history.size(); i++) {
			if (ry + 15 > bottomY) {
				break;
			}
			TestFramework.Report r = history.get(i);
			boolean sel = i == selectedReportIdx;
			Ctx.fill(g, x, ry, x + w, ry + 13, sel ? blend(COL_BOX2, accent, 0.28) : COL_BOX);
			Ctx.outline(g, x, ry, w, 13, sel ? accent : COL_BORDER);
			Ctx.drawText(g, fmt.format(new Date(r.startedAtMs())), x + 6, ry + 3, COL_FAINT);
			Ctx.drawText(g, truncate(r.scenarioName(), w - 150), x + 58, ry + 3, COL_TEXT);
			int vc = "FAIL".equals(r.overall()) ? 0xFFFF3355 : "WARN".equals(r.overall()) ? 0xFFFFD23E : accent;
			Ctx.drawText(g, r.overall(), x + w - Ctx.textWidth(r.overall()) - 6, ry + 3, vc);
			final int idx = i;
			final int hitY = ry;
			hits.add(new Hit(x, hitY, w, 13, () -> selectedReportIdx = idx));
			ry += 15;
		}
	}

	private void drawReportPanel(GuiGraphicsExtractor g, int x, int y, int w, int bottomY, int accent) {
		int innerX = x + 8;
		int innerW = w - 16;
		List<TestFramework.Report> history = TestFramework.history();
		if (history.isEmpty() || selectedReportIdx < 0 || selectedReportIdx >= history.size()) {
			Ctx.drawText(g, "Select a report", innerX, y + 6, COL_FAINT);
			return;
		}
		TestFramework.Report r = history.get(selectedReportIdx);
		int ly = y + 2;
		Ctx.drawText(g, truncate(r.scenarioName(), innerW), innerX, ly, 0xFFFFFFFF);
		ly += 12;
		int vc = "FAIL".equals(r.overall()) ? 0xFFFF3355 : "WARN".equals(r.overall()) ? 0xFFFFD23E : accent;
		Ctx.drawText(g, "Overall: " + r.overall() + "  (" + (r.durationMs() / 1000) + "s)", innerX, ly, vc);
		ly += 14;
		for (TestFramework.CheckResult c : r.checks()) {
			String line = c.label() + ": " + c.actual() + "/" + c.expected() + " " + c.verdict();
			for (String wl : wrapText(line, innerW)) {
				Ctx.drawText(g, truncate(wl, innerW), innerX, ly, COL_DIM);
				ly += 10;
			}
		}
		int btnY = bottomY - 32;
		Ctx.fill(g, innerX, btnY, innerX + innerW, btnY + 12, blend(COL_BOX2, accent, 0.35));
		Ctx.outline(g, innerX, btnY, innerW, 12, accent);
		Ctx.drawCenteredText(g, "Export Report", innerX + innerW / 2, btnY + 2, COL_TEXT);
		hits.add(new Hit(innerX, btnY, innerW, 12, () -> {
			java.nio.file.Path p = TestFramework.exportReport(r);
			showToast(p == null ? "Export failed" : "Exported " + p.getFileName());
		}));
		int btn2Y = bottomY - 16;
		Ctx.fill(g, innerX, btn2Y, innerX + innerW, btn2Y + 12, COL_BOX2);
		Ctx.outline(g, innerX, btn2Y, innerW, 12, COL_BORDER);
		Ctx.drawCenteredText(g, "Capture Evidence", innerX + innerW / 2, btn2Y + 2, COL_DIM);
		hits.add(new Hit(innerX, btn2Y, innerW, 12, () -> {
			java.nio.file.Path p = Evidence.capture("gui-report");
			showToast(p == null ? "Capture failed" : "Evidence " + p.getFileName());
		}));
	}

	private static List<String> wrapText(String text, int maxW) {
		List<String> out = new ArrayList<>();
		if (text == null || text.isEmpty()) {
			return out;
		}
		StringBuilder line = new StringBuilder();
		for (String word : text.split(" ")) {
			String candidate = line.length() == 0 ? word : line + " " + word;
			if (Ctx.textWidth(candidate) > maxW && line.length() > 0) {
				out.add(line.toString());
				line = new StringBuilder(word);
			} else {
				line = new StringBuilder(candidate);
			}
		}
		if (line.length() > 0) {
			out.add(line.toString());
		}
		return out;
	}

	private void drawLogoMark(GuiGraphicsExtractor g, int x, int y, int accent) {
		String[] rows = {"11110", "10001", "10001", "11110", "10001", "10001", "11110"};
		for (int r = 0; r < rows.length; r++) {
			for (int c = 0; c < 5; c++) {
				if (rows[r].charAt(c) == '1') {
					Ctx.fill(g, x + c * 2, y + r * 2, x + c * 2 + 2, y + r * 2 + 2, accent);
				}
			}
		}
	}

	// --- Favorites persistence --------------------------------------------------

	private Path favoritesFile() {
		return ConfigManager.configDir().resolve("favorites.txt");
	}

	private void loadFavorites() {
		try {
			Path p = favoritesFile();
			if (Files.exists(p)) {
				for (String line : Files.readAllLines(p, StandardCharsets.UTF_8)) {
					String t = line.trim();
					if (!t.isEmpty()) {
						favorites.add(t);
					}
				}
			}
		} catch (Throwable ignored) {
		}
	}

	private void saveFavorites() {
		try {
			Files.write(favoritesFile(), favorites, StandardCharsets.UTF_8);
		} catch (Throwable ignored) {
		}
	}

	// --- Input ------------------------------------------------------------------

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		int mx = (int) event.x();
		int my = (int) event.y();
		int button = event.button();
		List<Hit> pool = button == 1 ? hitsRight : hits;
		for (int i = pool.size() - 1; i >= 0; i--) {
			Hit hit = pool.get(i);
			if (hit.contains(mx, my)) {
				hit.action().run();
				return true;
			}
		}
		if (button == 1) {
			for (int i = hits.size() - 1; i >= 0; i--) {
				Hit hit = hits.get(i);
				if (hit.contains(mx, my)) {
					hit.action().run();
					return true;
				}
			}
		}
		return super.mouseClicked(event, doubleClick);
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
		int mx = (int) mouseX;
		int my = (int) mouseY;
		int step = (int) Math.signum(verticalAmount) * 36;
		if (mx >= mainRectX && mx < mainRectX + mainRectW && my >= mainRectY && my < mainRectY + mainRectH) {
			cardScroll = Math.max(0, cardScroll - step);
			return true;
		}
		if (mx >= setRectX && mx < setRectX + setRectW && my >= setRectY && my < setRectY + setRectH) {
			settingsScroll = Math.max(0, settingsScroll - step);
			return true;
		}
		return super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount);
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		int key = event.key();
		if (captureBindFor != null) {
			if (key == GLFW.GLFW_KEY_ESCAPE) {
				captureBindFor = null;
				return true;
			}
			captureBindFor.keybind = key == GLFW.GLFW_KEY_BACKSPACE ? -1 : key;
			PlayerData.logEvent("Bound " + captureBindFor.name + " to " + Input.keyName(captureBindFor.keybind));
			showToast(captureBindFor.name + " bound to " + Input.keyName(captureBindFor.keybind));
			captureBindFor = null;
			return true;
		}
		if (captureTextFor != null || captureSearch) {
			if (key == GLFW.GLFW_KEY_BACKSPACE) {
				if (captureSearch) {
					search = search.isEmpty() ? "" : search.substring(0, search.length() - 1);
				} else if (captureTextFor != null) {
					String v = captureTextFor.get();
					captureTextFor.set(v == null || v.isEmpty() ? "" : v.substring(0, v.length() - 1));
				}
				return true;
			}
			if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
				captureTextFor = null;
				captureSearch = false;
				cardScroll = 0;
				return true;
			}
			if (key == GLFW.GLFW_KEY_ESCAPE) {
				if (captureSearch) {
					search = "";
					cardScroll = 0;
				}
				captureTextFor = null;
				captureSearch = false;
				return true;
			}
			return super.keyPressed(event);
		}
		if (key == GLFW.GLFW_KEY_F
				&& (Input.keyDown(GLFW.GLFW_KEY_LEFT_CONTROL) || Input.keyDown(GLFW.GLFW_KEY_RIGHT_CONTROL))) {
			captureSearch = true;
			captureTextFor = null;
			captureBindFor = null;
			return true;
		}
		if (key == GLFW.GLFW_KEY_RIGHT_SHIFT || key == GLFW.GLFW_KEY_ESCAPE) {
			close();
			return true;
		}
		if (key == GLFW.GLFW_KEY_PAGE_DOWN) {
			cardScroll += 120;
			return true;
		}
		if (key == GLFW.GLFW_KEY_PAGE_UP) {
			cardScroll = Math.max(0, cardScroll - 120);
			return true;
		}
		return super.keyPressed(event);
	}

	@Override
	public boolean charTyped(CharacterEvent event) {
		String typed = event.codepointAsString();
		if (captureSearch) {
			search += typed;
			cardScroll = 0;
			return true;
		}
		if (captureTextFor != null) {
			captureTextFor.set(captureTextFor.get() + typed);
			return true;
		}
		return super.charTyped(event);
	}

	private void close() {
		Minecraft mc = Minecraft.getInstance();
		com.prestige.core.ScreenAccess.set(mc, null);
	}
}
