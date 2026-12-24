package com.prestige.gui;

import java.util.ArrayList;
import java.util.List;

import org.lwjgl.glfw.GLFW;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import com.prestige.core.Category;
import com.prestige.core.Ctx;
import com.prestige.core.Input;
import com.prestige.core.Module;
import com.prestige.core.ModuleManager;
import com.prestige.core.PlayerData;
import com.prestige.core.PrestigeCore;
import com.prestige.core.Setting;
import com.prestige.core.Theme;

/**
 * The Prestige ClickGUI: a real 26.2 {@link Screen} with category tabs, module
 * search, per-module expansion (every setting is editable inline), keybind
 * capture and text capture. Opened with Right Shift (configurable via the
 * toggle key handled in the client entrypoint).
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

	private Category tab = Category.COMBAT;
	private String expandedModule;
	private String search = "";
	private int scroll;
	private Module captureBindFor;
	private Setting.TextSetting captureTextFor;
	private boolean captureSearch;

	private record Hit(int x, int y, int w, int h, Runnable action) {
		boolean contains(int mx, int my) {
			return mx >= x && mx < x + w && my >= y && my < y + h;
		}
	}

	private final List<Hit> hits = new ArrayList<>();
	private String hoverDescription = "";

	public PrestigeScreen() {
		super(Component.literal("Prestige"));
		openFlag = true;
	}

		@Override
	public void init(Minecraft minecraft, int width, int height) {
		super.init(minecraft, width, height);
		openFlag = true;
	}

	@Override
	public void removed() {
		openFlag = false;
		captureBindFor = null;
		captureTextFor = null;
		captureSearch = false;
		super.removed();
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	private ModuleManager manager() {
		return PrestigeCore.manager();
	}

	// --- Rendering ------------------------------------------------------------

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		hits.clear();
		hoverDescription = "";
		int accent = Theme.accent();
		int panel = Theme.panelColorWithAlpha();

		int w = Math.min(560, this.width - 16);
		int h = Math.min(this.height - 16, 430);
		int x = (this.width - w) / 2;
		int y = Math.max(8, (this.height - h) / 2);

		Ctx.fill(graphics, x, y, x + w, y + h, panel);
		Ctx.outline(graphics, x, y, w, h, accent);

		ModuleManager manager = manager();
		long enabledCount = manager == null ? 0 : manager.enabledCount();
		int total = manager == null ? 0 : manager.modules().size();

		Ctx.drawText(graphics, "PRESTIGE  §d26.2", x + 8, y + 6, accent);
		String right = enabledCount + "/" + total + " enabled   [RShift close]";
		Ctx.drawText(graphics, right, x + w - Ctx.textWidth(right) - 8, y + 6, 0xFFAAAAAA);

		// Category tabs.
		int tabY = y + 20;
		int tabX = x + 8;
		for (Category cat : Category.values()) {
			String label = cat.label;
			int tw = Ctx.textWidth(label) + 10;
			boolean active = search.isEmpty() && tab == cat;
			Ctx.fill(graphics, tabX, tabY, tabX + tw, tabY + 11, active ? accent : 0xFF22222E);
			Ctx.drawCenteredText(graphics, label, tabX + tw / 2, tabY + 2, active ? 0xFF101016 : 0xFFCCCCCC);
			final Category selected = cat;
			hits.add(new Hit(tabX, tabY, tw, 11, () -> {
				tab = selected;
				search = "";
				scroll = 0;
			}));
			tabX += tw + 4;
		}

		// Search line.
		int searchY = tabY + 15;
		String searchLabel = "Search: " + (search.isEmpty() ? "(click to type)" : search) + (captureSearch ? "_" : "");
		Ctx.fill(graphics, x + 8, searchY, x + w - 8, searchY + 11, 0xFF181824);
		Ctx.drawText(graphics, searchLabel, x + 12, searchY + 2, captureSearch ? accent : 0xFFAAAAAA);
		hits.add(new Hit(x + 8, searchY, w - 16, 11, () -> {
			captureSearch = true;
			captureTextFor = null;
			captureBindFor = null;
		}));

		// Module list.
		int listY = searchY + 15;
		int listBottom = y + h - 24;
		int rowH = 11;
		List<Module> visible = manager == null ? List.of()
				: (!search.isEmpty() ? manager.search(search) : manager.byCategory(tab));

		// Build rows (module header + optional expanded settings) with heights.
		record Row(Module module, boolean isSetting, Setting<?> setting, Module owner) {
		}
		List<Row> rows = new ArrayList<>();
		for (Module m : visible) {
			rows.add(new Row(m, false, null, m));
			if (m.name.equals(expandedModule)) {
				for (Setting<?> s : m.settings) {
					rows.add(new Row(m, true, s, m));
				}
				rows.add(new Row(m, true, null, m)); // bind row marker
			}
		}
		int maxScroll = Math.max(0, rows.size() - Math.max(1, (listBottom - listY) / rowH));
		scroll = Math.max(0, Math.min(scroll, maxScroll));

		graphics.enableScissor(x + 4, listY, x + w - 4, listBottom);
		int ry = listY - scroll * rowH;
		for (Row row : rows) {
			if (ry + rowH < listY) {
				ry += rowH;
				continue;
			}
			if (ry > listBottom) {
				break;
			}
			Module m = row.module();
			if (!row.isSetting()) {
				boolean expanded = m.name.equals(expandedModule);
				boolean over = mouseX >= x + 8 && mouseX < x + w - 8 && mouseY >= ry && mouseY < ry + rowH;
				if (over) {
					hoverDescription = m.description;
				}
				Ctx.fill(graphics, x + 8, ry, x + w - 8, ry + rowH - 1, expanded ? 0xFF26263A : 0x00101016);
				String box = m.enabled ? "[ON] " : "[OFF]";
				Ctx.drawText(graphics, box, x + 12, ry + 2, m.enabled ? accent : 0xFF666677);
				Ctx.drawText(graphics, m.name, x + 48, ry + 2, m.enabled ? 0xFFFFFFFF : 0xFFBBBBBB);
				String bind = m.keybind >= 0 ? Input.keyName(m.keybind) : "-";
				Ctx.drawText(graphics, expanded ? "▾" : "▸", x + w - 70, ry + 2, 0xFF888899);
				Ctx.drawText(graphics, bind, x + w - 8 - Ctx.textWidth(bind), ry + 2, 0xFF777788);
				final Module target = m;
				final int rowTop = ry;
				hits.add(new Hit(x + 8, rowTop, w - 16, rowH, () -> {
					if (expandedModule != null && expandedModule.equals(target.name)) {
						expandedModule = null;
					} else {
						expandedModule = target.name;
					}
				}));
				// Left third also toggles quickly via double-purpose: handled in mouseClicked by coordinates.
				rowToggleHits.put(target.name, new int[]{x + 8, rowTop, 40, rowH});
			} else if (row.setting() != null) {
				Setting<?> s = row.setting();
				int sx = x + 28;
				Ctx.drawText(graphics, s.name, sx, ry + 2, 0xFFAAAAAA);
				String value = settingDisplay(s);
				int vw = Math.max(70, Ctx.textWidth(value) + 10);
				int vx = x + w - 8 - vw;
				Ctx.fill(graphics, vx, ry, vx + vw, ry + rowH - 1, 0xFF1C1C28);
				boolean capturing = captureTextFor == s;
				Ctx.drawCenteredText(graphics, value + (capturing ? "_" : ""), vx + vw / 2, ry + 2,
						capturing ? accent : 0xFFFFFFFF);
				final Setting<?> targetSetting = s;
				final Module owner = row.owner();
				final int rowTop = ry;
				hits.add(new Hit(vx, rowTop, vw, rowH, () -> adjustSetting(targetSetting, 1, owner)));
				hitsRight.add(new Hit(vx, rowTop, vw, rowH, () -> adjustSetting(targetSetting, -1, owner)));
				if (s instanceof Setting.TextSetting) {
					hits.add(new Hit(sx, rowTop, Math.max(10, vx - sx - 4), rowH, () -> {
						captureTextFor = (Setting.TextSetting) targetSetting;
						captureSearch = false;
						captureBindFor = null;
					}));
				}
			} else {
				// Bind row for the expanded module.
				String label = captureBindFor == m ? "Press a key... (Esc cancels, BSpace unbinds)"
						: "Bind: " + Input.keyName(m.keybind) + "  (click, then press a key)";
				Ctx.drawText(graphics, label, x + 28, ry + 2, captureBindFor == m ? accent : 0xFF888899);
				final Module target = m;
				final int rowTop = ry;
				hits.add(new Hit(x + 28, rowTop, w - 60, rowH, () -> {
					captureBindFor = target;
					captureTextFor = null;
					captureSearch = false;
				}));
			}
			ry += rowH;
		}
		graphics.disableScissor();

		// Footer: hovered/expanded description + counts by category.
		String footer = hoverDescription.isEmpty()
				? (expandedModule != null && manager != null ? descOf(manager, expandedModule) : "Hover a module for its description. Wheel scrolls, click expands.")
				: hoverDescription;
		Ctx.drawText(graphics, footer, x + 8, y + h - 18, 0xFF9999AA);
		String counts = manager == null ? "" : countsLine(manager);
		Ctx.drawText(graphics, counts, x + 8, y + h - 9, 0xFF666677);
	}

	private final java.util.Map<String, int[]> rowToggleHits = new java.util.HashMap<>();
	private final List<Hit> hitsRight = new ArrayList<>();

	private String countsLine(ModuleManager manager) {
		StringBuilder sb = new StringBuilder();
		for (Category cat : Category.values()) {
			long on = manager.byCategory(cat).stream().filter(m -> m.enabled).count();
			sb.append(cat.label).append(' ').append(on).append('/').append(manager.countByCategory(cat)).append("  ");
		}
		return sb.toString();
	}

	private String descOf(ModuleManager manager, String moduleName) {
		Module m = manager.get(moduleName);
		return m == null ? "" : m.description;
	}

	private String settingDisplay(Setting<?> s) {
		if (s instanceof Setting.BoolSetting) {
			return (Boolean) s.get() ? "ON" : "OFF";
		}
		if (s instanceof Setting.DoubleSetting) {
			return String.valueOf(Math.round((Double) s.get() * 100.0) / 100.0);
		}
		if (s instanceof Setting.TextSetting) {
			String v = (String) s.get();
			return v.isEmpty() ? "(empty)" : v;
		}
		return String.valueOf(s.get());
	}

	private void adjustSetting(Setting<?> s, int direction, Module owner) {
		if (s instanceof Setting.TextSetting) {
			captureTextFor = (Setting.TextSetting) s;
			captureSearch = false;
			captureBindFor = null;
			return;
		}
		s.adjust(direction);
		if (owner != null) {
			com.prestige.core.PlayerData.logEvent(owner.name + " -> " + s.name + " = " + s.get());
		}
	}

	// --- Input ------------------------------------------------------------------

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		int mx = (int) event.x();
		int my = (int) event.y();
		int button = event.button();
		// Quick-toggle zone (the [ON]/[OFF] box) toggles without expanding.
		if (button == 0) {
			for (var entry : rowToggleHits.entrySet()) {
				int[] r = entry.getValue();
				if (mx >= r[0] && mx < r[0] + r[2] && my >= r[1] && my < r[1] + r[3]) {
					ModuleManager manager = manager();
					if (manager != null) {
						manager.toggle(entry.getKey());
					}
					return true;
				}
			}
		}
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
		scroll = Math.max(0, scroll - (int) Math.signum(verticalAmount) * 3);
		return true;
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
			captureBindFor = null;
			return true;
		}
		if (captureTextFor != null || captureSearch) {
			if (key == GLFW.GLFW_KEY_BACKSPACE) {
				if (captureSearch) {
					search = search.isEmpty() ? "" : search.substring(0, search.length() - 1);
				} else if (captureTextFor != null) {
					String v = captureTextFor.get();
					captureTextFor.set(v.isEmpty() ? "" : v.substring(0, v.length() - 1));
				}
				return true;
			}
			if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
				captureTextFor = null;
				captureSearch = false;
				scroll = 0;
				return true;
			}
			if (key == GLFW.GLFW_KEY_ESCAPE) {
				captureTextFor = null;
				captureSearch = false;
				return true;
			}
			return super.keyPressed(event);
		}
		if (key == GLFW.GLFW_KEY_RIGHT_SHIFT || key == GLFW.GLFW_KEY_ESCAPE) {
			close();
			return true;
		}
		if (key == GLFW.GLFW_KEY_PAGE_DOWN) {
			scroll += 10;
			return true;
		}
		if (key == GLFW.GLFW_KEY_PAGE_UP) {
			scroll = Math.max(0, scroll - 10);
			return true;
		}
		return super.keyPressed(event);
	}

	@Override
	public boolean charTyped(CharacterEvent event) {
		String typed = event.codepointAsString();
		if (captureSearch) {
			search += typed;
			scroll = 0;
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
