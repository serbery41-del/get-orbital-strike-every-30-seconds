package com.prestige.core;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;

import org.lwjgl.glfw.GLFW;

import net.minecraft.client.Minecraft;

/**
 * Edge-detected keyboard/mouse polling through GLFW's current context.
 * Polling (rather than mixins into the keyboard handler) keeps input working
 * regardless of the 26.2 input-event refactor, and gives the ClickGUI mouse
 * position/provides keybinds for every module.
 */
public final class Input {
	private Input() {
	}

	private static final Map<Integer, Boolean> prevKeys = new HashMap<>();
	private static final Map<Integer, Boolean> keyEdges = new HashMap<>();
	private static final Map<Integer, Boolean> prevButtons = new HashMap<>();
	private static final Map<Integer, Boolean> buttonEdges = new HashMap<>();

	public static long windowHandle() {
		long handle = 0L;
		try {
			handle = GLFW.glfwGetCurrentContext();
		} catch (Throwable ignored) {
		}
		if (handle != 0L) {
			return handle;
		}
		// Fallback: the current GLFW context can be unavailable on the tick
		// thread in 26.2, so read the native handle off the game window.
		try {
			Minecraft mc = Minecraft.getInstance();
			if (mc != null && mc.getWindow() != null) {
				Object win = mc.getWindow();
				for (String name : new String[]{"handle", "window", "glfwWindow"}) {
					try {
						Field f = Ctx.findField(win.getClass(), name);
						if (f != null) {
							f.setAccessible(true);
							Object v = f.get(win);
							if (v instanceof Number n && n.longValue() != 0L) {
								return n.longValue();
							}
						}
					} catch (Throwable ignored) {
					}
				}
			}
		} catch (Throwable ignored) {
		}
		return handle;
	}

	public static boolean keyDown(int glfwKey) {
		if (glfwKey < 0) {
			return false;
		}
		long handle = windowHandle();
		if (handle == 0L) {
			return false;
		}
		try {
			return GLFW.glfwGetKey(handle, glfwKey) == GLFW.GLFW_PRESS;
		} catch (Throwable t) {
			return false;
		}
	}

	public static boolean mouseButtonDown(int button) {
		long handle = windowHandle();
		if (handle == 0L) {
			return false;
		}
		try {
			return GLFW.glfwGetMouseButton(handle, button) == GLFW.GLFW_PRESS;
		} catch (Throwable t) {
			return false;
		}
	}

	/** Refresh edge state. Call once per client tick. */
	public static void poll() {
		keyEdges.clear();
		buttonEdges.clear();
		for (int code = 32; code <= 512; code++) {
			boolean now = keyDown(code);
			boolean before = prevKeys.getOrDefault(code, false);
			if (now && !before) {
				keyEdges.put(code, true);
			}
			prevKeys.put(code, now);
		}
		for (int b = 0; b <= 7; b++) {
			boolean now = mouseButtonDown(b);
			boolean before = prevButtons.getOrDefault(b, false);
			if (now && !before) {
				buttonEdges.put(b, true);
			}
			prevButtons.put(b, now);
		}
	}

	/** True only on the tick the key went down. */
	public static boolean keyPressedEdge(int glfwKey) {
		return keyEdges.getOrDefault(glfwKey, false);
	}

	public static boolean mousePressedEdge(int button) {
		return buttonEdges.getOrDefault(button, false);
	}

	/** Scaled GUI mouse coordinates (26.2 MouseHandler API). */
	public static int mouseX(Minecraft mc) {
		try {
			return (int) mc.mouseHandler.getScaledXPos(mc.getWindow());
		} catch (Throwable t) {
			return 0;
		}
	}

	public static int mouseY(Minecraft mc) {
		try {
			return (int) mc.mouseHandler.getScaledYPos(mc.getWindow());
		} catch (Throwable t) {
			return 0;
		}
	}

	/**
	 * Reads one character of typed input while a text capture is active.
	 * Returns {@code null} when nothing new was typed this tick; the returned
	 * string is "\b" for backspace and "\n" for enter.
	 */
	public static String pollTypedChar() {
		if (keyPressedEdge(GLFW.GLFW_KEY_BACKSPACE)) {
			return "\b";
		}
		if (keyPressedEdge(GLFW.GLFW_KEY_ENTER) || keyPressedEdge(GLFW.GLFW_KEY_KP_ENTER)) {
			return "\n";
		}
		boolean shift = keyDown(GLFW.GLFW_KEY_LEFT_SHIFT) || keyDown(GLFW.GLFW_KEY_RIGHT_SHIFT);
		for (int code = GLFW.GLFW_KEY_A; code <= GLFW.GLFW_KEY_Z; code++) {
			if (keyPressedEdge(code)) {
				char c = (char) ('a' + (code - GLFW.GLFW_KEY_A));
				return shift ? String.valueOf(Character.toUpperCase(c)) : String.valueOf(c);
			}
		}
		for (int code = GLFW.GLFW_KEY_0; code <= GLFW.GLFW_KEY_9; code++) {
			if (keyPressedEdge(code)) {
				return String.valueOf((char) ('0' + (code - GLFW.GLFW_KEY_0)));
			}
		}
		if (keyPressedEdge(GLFW.GLFW_KEY_SPACE)) {
			return " ";
		}
		if (keyPressedEdge(GLFW.GLFW_KEY_MINUS)) {
			return shift ? "_" : "-";
		}
		if (keyPressedEdge(GLFW.GLFW_KEY_PERIOD)) {
			return ".";
		}
		return null;
	}

	/** Human-readable label for a GLFW key code. */
	public static String keyName(int glfwKey) {
		if (glfwKey < 0) {
			return "Unbound";
		}
		return switch (glfwKey) {
			case GLFW.GLFW_KEY_RIGHT_SHIFT -> "RShift";
			case GLFW.GLFW_KEY_LEFT_SHIFT -> "LShift";
			case GLFW.GLFW_KEY_ESCAPE -> "Esc";
			case GLFW.GLFW_KEY_ENTER -> "Enter";
			case GLFW.GLFW_KEY_SPACE -> "Space";
			case GLFW.GLFW_KEY_BACKSPACE -> "Backspace";
			case GLFW.GLFW_KEY_DELETE -> "Delete";
			case GLFW.GLFW_KEY_HOME -> "Home";
			case GLFW.GLFW_KEY_END -> "End";
			case GLFW.GLFW_KEY_PAGE_UP -> "PgUp";
			case GLFW.GLFW_KEY_PAGE_DOWN -> "PgDn";
			case GLFW.GLFW_KEY_UP -> "Up";
			case GLFW.GLFW_KEY_DOWN -> "Down";
			case GLFW.GLFW_KEY_LEFT -> "Left";
			case GLFW.GLFW_KEY_RIGHT -> "Right";
			case GLFW.GLFW_KEY_CAPS_LOCK -> "Caps";
			case GLFW.GLFW_KEY_TAB -> "Tab";
			default -> {
				if (glfwKey >= GLFW.GLFW_KEY_F1 && glfwKey <= GLFW.GLFW_KEY_F12) {
					yield "F" + (glfwKey - GLFW.GLFW_KEY_F1 + 1);
				}
				if (glfwKey >= GLFW.GLFW_KEY_A && glfwKey <= GLFW.GLFW_KEY_Z) {
					yield String.valueOf((char) ('A' + (glfwKey - GLFW.GLFW_KEY_A)));
				}
				if (glfwKey >= GLFW.GLFW_KEY_0 && glfwKey <= GLFW.GLFW_KEY_9) {
					yield String.valueOf((char) ('0' + (glfwKey - GLFW.GLFW_KEY_0)));
				}
				if (glfwKey >= GLFW.GLFW_KEY_KP_0 && glfwKey <= GLFW.GLFW_KEY_KP_9) {
					yield "Num" + (glfwKey - GLFW.GLFW_KEY_KP_0);
				}
				yield "Key" + glfwKey;
			}
		};
	}
}
