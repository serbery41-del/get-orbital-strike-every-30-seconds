package com.prestige.gui;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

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
import com.prestige.core.ScreenAccess;
import com.prestige.core.Setting;
import com.prestige.core.Theme;

/**
 * Prestige ClickGUI: one minimal dark-glass window per category. Windows are
 * draggable by their title bar, collapsible, and scroll with the mouse wheel.
 * Left-click a module toggles it, right-click expands its settings inline,
 * middle-click captures a keybind. Opened/closed with Right Shift.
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
		ScreenAccess.set(mc, new PrestigeScreen());
	}

	// Palette: minimal dark glass over the theme accent.
	private static final int COL_WINDOW = 0xC2121418;
	private static final int COL_HEADER = 0xE61A1E24;
	private static final int COL_BOX = 0xFF22262E;
	private static final int COL_BORDER = 0xFF2A2F38;
	private static final int COL_TEXT = 0xFFE8EAED;
	private static final int COL_DIM = 0xFF9AA3AF;
	private static final int COL_FAINT = 0xFF5F6873;

	private static final int WIN_W = 172;
	private static final int HEADER_H = 15;
	private static final int ROW_H = 13;
	private static final int SET_H = 12;
	private static final int SEARCH_W = 180;
	private static final int SEARCH_H = 16;

	@FunctionalInterface
	private interface HitAction {
		void run(int button);
	}

	private record Hit(int x, int y, int w, int h, int button, HitAction action) {
		boolean contains(int mx, int my) {
			return mx >= x && mx < x + w && my >= y && my < y + h;
		}
	}

	private static final class Frame {
		final Category category;
		int x;
		int y;
		int scroll;
		boolean collapsed;

		Frame(Category category, int x, int y) {
			this.category = category;
			this.x = x;
			this.y = y;
		}
	}

	private final List<Frame> frames = new ArrayList<>();
	private boolean framesInit;
	private final List<Hit> hits = new ArrayList<>();

	private String searchQuery = "";
	private boolean searchFocused;

	private Module expanded;
	private Module captureBindFor;
	private Setting.TextSetting captureTextFor;

	private Frame dragFrame;
	private int dragOffX;
	private int dragOffY;
	private int clickX;
	private int clickY;

	private Setting<?> dragSetting;
	private int dragX;
	private int dragW;
	private double dragMin;
	private double dragMax;

	private String toast = "";
	private long toastUntil;

	public PrestigeScreen() {
		super(Component.literal("Prestige"));
	}

	private ModuleManager manager() {
		return PrestigeCore.manager();
	}

	@Override
	public void removed() {
		openFlag = false;
		super.removed();
	}

	private void layoutFrames() {
		frames.clear();
		int x = 8;
		int y = 8;
		for (Category cat : Category.values()) {
			if (x + WIN_W > Math.max(200, width - 8)) {
				x = 8;
				y += 264;
			}
			frames.add(new Frame(cat, x, y));
			x += WIN_W + 6;
		}
		framesInit = true;
	}

	private void showToast(String message) {
		toast = message;
		toastUntil = System.currentTimeMillis() + 1800L;
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		openFlag = true;
		hits.clear();
		if (width <= 0 || height <= 0) {
			return;
		}
		Minecraft mc = Minecraft.getInstance();
		if (!framesInit) {
			layoutFrames();
		}
		// Poll-based dragging (window headers and setting sliders), mirroring
		// the proven pattern: a drag ends when the left button is released.
		if (dragFrame != null) {
			if (mc == null || !Input.mouseButtonDown(0)) {
				dragFrame = null;
			} else {
				dragFrame.x = Input.mouseX(mc) - dragOffX;
				dragFrame.y = Input.mouseY(mc) - dragOffY;
			}
		}
		if (dragSetting != null) {
			if (mc == null || !Input.mouseButtonDown(0)) {
				dragSetting = null;
			} else {
				applyDrag(Input.mouseX(mc));
			}
		}
		int accent = Theme.accent();
		ModuleManager manager = manager();
		if (manager != null) {
			for (Frame frame : frames) {
				renderFrame(graphics, frame, manager, mouseX, mouseY, accent);
			}
		}
		renderFooter(graphics, manager, accent);
		renderSearch(graphics, manager, accent);
		if (!toast.isEmpty() && System.currentTimeMillis() < toastUntil) {
			int tw = Ctx.textWidth(toast) + 12;
			int tx = (width - tw) / 2;
			int ty = height - 34;
			Ctx.fill(graphics, tx, ty, tx + tw, ty + 13, COL_BOX);
			Ctx.outline(graphics, tx, ty, tw, 13, COL_BORDER);
			Ctx.drawCenteredText(graphics, toast, tx + tw / 2, ty + 2, COL_TEXT);
		}
	}

	private void renderFrame(GuiGraphicsExtractor g, Frame f, ModuleManager manager, int mouseX, int mouseY, int accent) {
		// Keep the window reachable on screen.
		f.x = Math.max(0, Math.min(f.x, Math.max(0, width - WIN_W)));
		f.y = Math.max(0, Math.min(f.y, Math.max(0, height - HEADER_H - 8)));
		boolean searching = !searchQuery.trim().isEmpty();
		List<Module> modules = manager.byCategory(f.category);
		if (searching) {
			modules = modules.stream().filter(this::matchesSearch).toList();
		}

		int contentH = 0;
		for (Module m : modules) {
			contentH += ROW_H;
			if (expanded == m) {
				contentH += SET_H + m.settings.size() * SET_H;
			}
		}
		int maxView = Math.max(40, Math.min(contentH, height - f.y - HEADER_H - 26));
		int viewH = f.collapsed && !searching ? 0 : maxView;
		if (contentH <= viewH) {
			f.scroll = 0;
		} else {
			f.scroll = Math.max(0, Math.min(f.scroll, contentH - viewH));
		}
		int winH = HEADER_H + viewH;

		Ctx.fill(g, f.x, f.y, f.x + WIN_W, f.y + winH, COL_WINDOW);
		Ctx.outline(g, f.x, f.y, WIN_W, winH, COL_BORDER);

		// Header: draggable; the small button at the right collapses the window.
		Ctx.fill(g, f.x, f.y, f.x + WIN_W, f.y + HEADER_H, COL_HEADER);
		Ctx.drawText(g, f.category.label, f.x + 6, f.y + 3, COL_TEXT);
		String count = String.valueOf(modules.size());
		Ctx.drawText(g, count, f.x + WIN_W - 22 - Ctx.textWidth(count), f.y + 3, COL_FAINT);
		Ctx.fill(g, f.x + WIN_W - 15, f.y + 2, f.x + WIN_W - 3, f.y + 13, COL_BOX);
		Ctx.drawCenteredText(g, (f.collapsed && !searching) ? "+" : "-", f.x + WIN_W - 9, f.y + 3, COL_DIM);
		hits.add(new Hit(f.x, f.y, WIN_W, HEADER_H, 0, button -> {
			dragFrame = f;
			dragOffX = clickX - f.x;
			dragOffY = clickY - f.y;
		}));
		hits.add(new Hit(f.x + WIN_W - 15, f.y + 2, 12, 11, -1, button -> f.collapsed = !f.collapsed));
		if (f.collapsed && !searching) {
			return;
		}

		int viewTop = f.y + HEADER_H;
		int viewBottom = viewTop + viewH;
		int offset = 0;
		for (Module m : modules) {
			int rowY = viewTop + offset - f.scroll;
			offset += ROW_H;
			boolean visible = rowY >= viewTop && rowY + ROW_H <= viewBottom;
			if (visible) {
				boolean hover = mouseX >= f.x && mouseX < f.x + WIN_W && mouseY >= rowY && mouseY < rowY + ROW_H;
				if (hover) {
					Ctx.fill(g, f.x + 1, rowY, f.x + WIN_W - 1, rowY + ROW_H, (accent & 0x00FFFFFF) | 0x22000000);
				}
				Ctx.fill(g, f.x + 5, rowY + 4, f.x + 10, rowY + 9, m.enabled ? accent : COL_FAINT);
				Ctx.drawText(g, truncate(m.name, WIN_W - 42), f.x + 14, rowY + 2, m.enabled ? COL_TEXT : COL_DIM);
				if (m.keybind >= 0) {
					String bind = Input.keyName(m.keybind);
					Ctx.drawText(g, bind, f.x + WIN_W - 4 - Ctx.textWidth(bind), rowY + 2, COL_FAINT);
				}
				hits.add(new Hit(f.x, rowY, WIN_W, ROW_H, -1, button -> {
					if (button == 0) {
						m.toggle();
					} else if (button == 1) {
						expanded = expanded == m ? null : m;
					} else if (button == 2) {
						captureBindFor = m;
						captureTextFor = null;
						showToast("Press a key for " + m.name + " (ESC cancels)");
					}
				}));
			}
			if (expanded == m) {
				offset += renderSettings(g, f, m, viewTop + offset - f.scroll, viewTop, viewBottom, mouseY, accent);
			}
		}

		// Scrollbar thumb when the content overflows.
		if (contentH > viewH) {
			int trackH = viewH;
			int thumbH = Math.max(12, viewH * viewH / contentH);
			int thumbY = viewTop + (viewH - thumbH) * f.scroll / Math.max(1, contentH - viewH);
			Ctx.fill(g, f.x + WIN_W - 4, viewTop, f.x + WIN_W - 2, viewTop + trackH, COL_BOX);
			Ctx.fill(g, f.x + WIN_W - 4, thumbY, f.x + WIN_W - 2, thumbY + thumbH, accent);
		}
	}

	/** Draws the keybind row plus every setting of an expanded module. Returns consumed height. */
	private int renderSettings(GuiGraphicsExtractor g, Frame f, Module m, int startY, int viewTop, int viewBottom, int mouseY, int accent) {
		int y = startY;
		// Keybind row.
		if (y >= viewTop && y + SET_H <= viewBottom) {
			drawSettingLabel(g, f, "Keybind", y, COL_FAINT);
			String value = captureBindFor == m ? "press key..."
					: (m.keybind >= 0 ? Input.keyName(m.keybind) : "NONE");
			drawValueBox(g, f, value, y, captureBindFor == m);
			hits.add(new Hit(f.x + WIN_W - 86, y + 1, 82, SET_H - 2, -1, button -> {
				if (button == 0) {
					captureBindFor = m;
					captureTextFor = null;
					showToast("Press a key for " + m.name + " (ESC cancels)");
				} else if (button == 1 && m.keybind >= 0) {
					m.keybind = -1;
					showToast(m.name + " unbound");
				}
			}));
		}
		y += SET_H;
		for (Setting<?> setting : m.settings) {
			if (y >= viewTop && y + SET_H <= viewBottom) {
				renderSetting(g, f, setting, y, accent);
			}
			y += SET_H;
		}
		return y - startY;
	}

	private void renderSetting(GuiGraphicsExtractor g, Frame f, Setting<?> setting, int y, int accent) {
		drawSettingLabel(g, f, setting.name, y, COL_DIM);
		if (setting instanceof Setting.BoolSetting bool) {
			boolean on = bool.get();
			int bx = f.x + WIN_W - 40;
			Ctx.fill(g, bx, y + 1, bx + 36, y + SET_H - 1, on ? accent : COL_BOX);
			Ctx.drawCenteredText(g, on ? "ON" : "OFF", bx + 18, y + 2, on ? 0xFF0B0D10 : COL_FAINT);
			hits.add(new Hit(bx, y + 1, 36, SET_H - 2, -1, button -> bool.toggle()));
		} else if (setting instanceof Setting.IntSetting intS) {
			renderSlider(g, f, y, intS.min, intS.max, intS.get(), String.valueOf(intS.get()), accent);
			hits.add(new Hit(f.x + 82, y, WIN_W - 82 - 34, SET_H, -1, button -> {
				if (button == 0) {
					beginSliderDrag(setting, f.x + 82, WIN_W - 82 - 34, intS.min, intS.max);
				} else {
					intS.adjust(button == 1 ? -1 : 1);
				}
			}));
		} else if (setting instanceof Setting.DoubleSetting dblS) {
			renderSlider(g, f, y, dblS.min, dblS.max, dblS.get(), fmtDouble(dblS.get(), dblS.step), accent);
			hits.add(new Hit(f.x + 82, y, WIN_W - 82 - 34, SET_H, -1, button -> {
				if (button == 0) {
					beginSliderDrag(setting, f.x + 82, WIN_W - 82 - 34, dblS.min, dblS.max);
				} else {
					dblS.adjust(button == 1 ? -1 : 1);
				}
			}));
		} else if (setting instanceof Setting.ChoiceSetting choice) {
			drawValueBox(g, f, truncate(choice.get(), 76), y, false);
			hits.add(new Hit(f.x + WIN_W - 86, y + 1, 82, SET_H - 2, -1,
					button -> choice.adjust(button == 1 ? -1 : 1)));
		} else if (setting instanceof Setting.TextSetting text) {
			String value = text.get() == null ? "" : text.get();
			if (captureTextFor == text) {
				value += "_";
			}
			drawValueBox(g, f, truncate(value, 76), y, captureTextFor == text);
			hits.add(new Hit(f.x + WIN_W - 86, y + 1, 82, SET_H - 2, -1, button -> {
				if (button == 0) {
					captureTextFor = text;
					captureBindFor = null;
				}
			}));
		}
	}

	private void drawSettingLabel(GuiGraphicsExtractor g, Frame f, String text, int y, int color) {
		Ctx.drawText(g, truncate(text, 68), f.x + 10, y + 2, color);
	}

	private void drawValueBox(GuiGraphicsExtractor g, Frame f, String value, int y, boolean active) {
		int bx = f.x + WIN_W - 86;
		Ctx.fill(g, bx, y + 1, bx + 82, y + SET_H - 1, COL_BOX);
		Ctx.outline(g, bx, y + 1, 82, SET_H - 2, COL_BORDER);
		Ctx.drawText(g, value, bx + 4, y + 2, active ? COL_TEXT : COL_DIM);
	}

	private void renderSlider(GuiGraphicsExtractor g, Frame f, int y, double min, double max, double value, String text, int accent) {
		int sx = f.x + 82;
		int sw = WIN_W - 82 - 34;
		double frac = max <= min ? 0 : Math.max(0, Math.min(1, (value - min) / (max - min)));
		Ctx.fill(g, sx, y + 5, sx + sw, y + 7, COL_BOX);
		int fillW = (int) Math.round(frac * sw);
		if (fillW > 0) {
			Ctx.fill(g, sx, y + 5, sx + fillW, y + 7, accent);
		}
		int knobX = sx + Math.max(0, Math.min(sw - 3, fillW - 1));
		Ctx.fill(g, knobX, y + 3, knobX + 3, y + 9, COL_TEXT);
		Ctx.drawText(g, text, f.x + WIN_W - 4 - Ctx.textWidth(text), y + 2, COL_DIM);
	}

	private void beginSliderDrag(Setting<?> setting, int x, int w, double min, double max) {
		dragSetting = setting;
		dragX = x;
		dragW = w;
		dragMin = min;
		dragMax = max;
		applyDrag(clickX);
	}

	private void applyDrag(int mouseX) {
		if (dragSetting == null) {
			return;
		}
		double frac = dragW <= 0 ? 0 : (mouseX - dragX) / (double) dragW;
		frac = Math.max(0, Math.min(1, frac));
		double v = dragMin + frac * (dragMax - dragMin);
		if (dragSetting instanceof Setting.IntSetting intS) {
			intS.set((int) Math.round(v));
		} else if (dragSetting instanceof Setting.DoubleSetting dblS) {
			dblS.set(v);
		}
	}

	private boolean matchesSearch(Module m) {
		String q = searchQuery.trim().toLowerCase(Locale.ROOT);
		if (q.isEmpty()) {
			return true;
		}
		return m.name.toLowerCase(Locale.ROOT).contains(q)
				|| (m.description != null && m.description.toLowerCase(Locale.ROOT).contains(q))
				|| m.category.label.toLowerCase(Locale.ROOT).contains(q);
	}

	private int searchBoxX() {
		return Math.max(0, (width - SEARCH_W) / 2);
	}

	private void resetScrolls() {
		for (Frame f : frames) {
			f.scroll = 0;
		}
	}

	private void renderSearch(GuiGraphicsExtractor g, ModuleManager manager, int accent) {
		int x = searchBoxX();
		int y = 8;
		Ctx.fill(g, x, y, x + SEARCH_W, y + SEARCH_H, COL_HEADER);
		Ctx.outline(g, x, y, SEARCH_W, SEARCH_H, searchFocused ? accent : COL_BORDER);
		String shown;
		if (!searchQuery.isEmpty()) {
			shown = searchQuery + (searchFocused ? "_" : "");
		} else {
			shown = searchFocused ? "_" : "Search modules...";
		}
		Ctx.drawText(g, truncate(shown, SEARCH_W - 52), x + 6, y + 4,
				searchQuery.isEmpty() && !searchFocused ? COL_FAINT : COL_TEXT);
		if (!searchQuery.trim().isEmpty() && manager != null) {
			int n = 0;
			for (Module m : manager.modules()) {
				if (matchesSearch(m)) {
					n++;
				}
			}
			String cnt = n + " hits";
			Ctx.drawText(g, cnt, x + SEARCH_W - 4 - Ctx.textWidth(cnt), y + 4, COL_FAINT);
		}
		hits.add(new Hit(x, y, SEARCH_W, SEARCH_H, -1, button -> {
			searchFocused = true;
			captureTextFor = null;
			captureBindFor = null;
		}));
	}

	private void renderFooter(GuiGraphicsExtractor g, ModuleManager manager, int accent) {
		String hint = "PRESTIGE  |  LMB toggle  .  RMB settings  .  MMB bind  .  drag headers  .  wheel scrolls  .  RShift closes";
		Ctx.drawText(g, hint, 8, height - 14, COL_FAINT);
		String[] labels = {"Save", "Load", "Reset"};
		int bw = 46;
		int totalW = labels.length * bw + (labels.length - 1) * 4;
		int startX = width - 8 - totalW;
		int by = height - 18;
		for (int i = 0; i < labels.length; i++) {
			int bx = startX + i * (bw + 4);
			Ctx.fill(g, bx, by, bx + bw, by + 14, COL_BOX);
			Ctx.outline(g, bx, by, bw, 14, COL_BORDER);
			Ctx.drawCenteredText(g, labels[i], bx + bw / 2, by + 3, COL_TEXT);
			final int idx = i;
			hits.add(new Hit(bx, by, bw, 14, -1, button -> {
				if (manager == null) {
					return;
				}
				switch (idx) {
					case 0 -> showToast(ConfigManager.save(manager) ? "Config saved" : "Config save failed");
					case 1 -> showToast(ConfigManager.load(manager) ? "Config loaded" : "No config to load");
					case 2 -> {
						ConfigManager.resetDefaults(manager);
						showToast("Defaults restored");
					}
					default -> {
					}
				}
			}));
		}
	}

	private static String truncate(String text, int maxPx) {
		if (text == null || maxPx <= 0) {
			return "";
		}
		if (Ctx.textWidth(text) <= maxPx) {
			return text;
		}
		String t = text;
		while (!t.isEmpty() && Ctx.textWidth(t + "..") > maxPx) {
			t = t.substring(0, t.length() - 1);
		}
		return t.isEmpty() ? "" : t + "..";
	}

	private static String fmtDouble(double value, double step) {
		int dec;
		if (step >= 1.0) {
			dec = 0;
		} else if (step == 0.25) {
			dec = 2;
		} else if (step >= 0.1) {
			dec = 1;
		} else {
			dec = 2;
		}
		return String.format(Locale.ROOT, "%." + dec + "f", value);
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		clickX = (int) event.x();
		clickY = (int) event.y();
		if (searchFocused && (clickX < searchBoxX() || clickX >= searchBoxX() + SEARCH_W || clickY < 8 || clickY >= 8 + SEARCH_H)) {
			searchFocused = false;
		}
		int button = event.button();
		for (int i = hits.size() - 1; i >= 0; i--) {
			Hit hit = hits.get(i);
			if ((hit.button() == -1 || hit.button() == button) && hit.contains(clickX, clickY)) {
				hit.action().run(button);
				return true;
			}
		}
		return super.mouseClicked(event, doubleClick);
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
		int mx = (int) mouseX;
		int my = (int) mouseY;
		int step = (int) Math.signum(verticalAmount) * 36;
		if (step != 0) {
			for (int i = frames.size() - 1; i >= 0; i--) {
				Frame f = frames.get(i);
				if (mx >= f.x && mx < f.x + WIN_W && my >= f.y && my < f.y + HEADER_H + 400) {
					f.scroll = Math.max(0, f.scroll - step);
					return true;
				}
			}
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
		if (searchFocused) {
			if (key == GLFW.GLFW_KEY_BACKSPACE) {
				if (!searchQuery.isEmpty()) {
					searchQuery = searchQuery.substring(0, searchQuery.length() - 1);
				}
				resetScrolls();
				return true;
			}
			if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER || key == GLFW.GLFW_KEY_ESCAPE) {
				searchFocused = false;
				return true;
			}
			return true;
		}
		if (captureTextFor != null) {
			if (key == GLFW.GLFW_KEY_BACKSPACE) {
				String v = captureTextFor.get();
				captureTextFor.set(v == null || v.isEmpty() ? "" : v.substring(0, v.length() - 1));
				return true;
			}
			if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER || key == GLFW.GLFW_KEY_ESCAPE) {
				captureTextFor = null;
				return true;
			}
			return super.keyPressed(event);
		}
		if (key == GLFW.GLFW_KEY_RIGHT_SHIFT || key == GLFW.GLFW_KEY_ESCAPE) {
			close();
			return true;
		}
		return super.keyPressed(event);
	}

	@Override
	public boolean charTyped(CharacterEvent event) {
		if (searchFocused) {
			searchQuery += event.codepointAsString();
			resetScrolls();
			return true;
		}
		if (captureTextFor != null) {
			captureTextFor.set(captureTextFor.get() + event.codepointAsString());
			return true;
		}
		return super.charTyped(event);
	}

	private void close() {
		Minecraft mc = Minecraft.getInstance();
		ScreenAccess.set(mc, null);
	}
}
