package com.prestige.core;

import java.util.List;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import com.prestige.gui.ClickGui;

/**
 * Prestige client commands, prefixed with {@code .} in chat (handled by the
 * Command Manager module and mixin): {@code .toggle}, {@code .enable},
 * {@code .disable}, {@code .bind}, {@code .friend}, {@code .enemy},
 * {@code .waypoint}, {@code .preset}, {@code .goto} (rotate to a waypoint),
 * {@code .config} (save/load), {@code .list} and {@code .help}.
 */
public final class CommandManager {
	private CommandManager() {
	}

	/** Returns true when the line was a Prestige command and must not be sent to the server. */
	public static boolean handle(String raw) {
		if (raw == null) {
			return false;
		}
		String line = raw.trim();
		String prefix = ".";
		ModuleManager mgr = PrestigeCore.manager();
		if (mgr != null) {
			Module cm = mgr.get("Command Manager");
			if (cm != null) {
				Setting<String> p = cm.setting("Prefix");
				if (p != null && !p.get().isEmpty()) {
					prefix = p.get().trim();
				}
			}
		}
		if (!line.startsWith(prefix)) {
			return false;
		}
		String[] parts = line.substring(prefix.length()).split("\\s+");
		if (parts.length == 0 || parts[0].isEmpty()) {
			return false;
		}
		String cmd = parts[0].toLowerCase();
		ModuleManager manager = PrestigeCore.manager();
		switch (cmd) {
			case "help" -> say(String.join("\n", List.of(
					"Prestige commands:",
					".toggle <module>  .enable <module>  .disable <module>",
					".bind <module> <key|none>   .list [search]",
					".friend add|remove|list <name>   .enemy add|remove|list <name>",
					".waypoint add <name> | remove <name> | list | goto <name>",
					".preset <name>   .config save|load   .gui   .search <text>")));
			case "gui" -> ClickGui.toggle(Ctx.mc());
			case "toggle" -> {
				Module m = find(manager, parts);
				if (m != null) {
					m.toggle();
					say(m.name + " -> " + m.enabled);
				}
			}
			case "enable" -> {
				Module m = find(manager, parts);
				if (m != null) {
					m.setEnabled(true);
				}
			}
			case "disable" -> {
				Module m = find(manager, parts);
				if (m != null) {
					m.setEnabled(false);
				}
			}
			case "bind" -> {
				if (parts.length >= 3) {
					Module m = manager == null ? null : manager.get(joinFrom(parts, 1, parts.length - 1));
					String keyText = parts[parts.length - 1];
					if (m != null) {
						m.keybind = keyText.equalsIgnoreCase("none") ? -1 : parseKey(keyText);
						say(m.name + " bound to " + (m.keybind < 0 ? "nothing" : Input.keyName(m.keybind)));
					}
				}
			}
			case "list" -> {
				String query = parts.length > 1 ? joinFrom(parts, 1, parts.length) : "";
				List<Module> found = manager == null ? List.of() : manager.search(query);
				StringBuilder sb = new StringBuilder();
				for (Module m : found) {
					sb.append(m.enabled ? "[ON] " : "[OFF]").append(' ').append(m.name).append('\n');
				}
				say(sb.toString().isEmpty() ? "No modules match." : sb.toString());
			}
			case "search" -> {
				String query = parts.length > 1 ? joinFrom(parts, 1, parts.length) : "";
				Module searchModule = manager == null ? null : manager.get("Module Search");
				if (searchModule != null) {
					Setting<String> s = searchModule.setting("Query");
					if (s != null) {
						s.set(query);
					}
					searchModule.setEnabled(true);
					say("Searching modules for '" + query + "'.");
				}
			}
			case "friend", "enemy" -> handlePeople(cmd, parts);
			case "waypoint" -> handleWaypoint(parts);
			case "preset" -> handlePreset(parts);
			case "config" -> {
				if (manager != null && parts.length > 1) {
					switch (parts[1].toLowerCase()) {
						case "save" -> say(ConfigManager.save(manager) ? "Config saved." : "Config save failed.");
						case "load" -> say(ConfigManager.load(manager) ? "Config loaded." : "No config to load.");
						default -> say("Usage: .config save|load");
					}
				}
			}
			default -> say("Unknown Prestige command '." + cmd + "'. Try .help");
		}
		return true;
	}

	private static void handlePeople(String cmd, String[] parts) {
		boolean friend = cmd.equals("friend");
		String action = parts.length > 1 ? parts[1].toLowerCase() : "list";
		if (action.equals("list")) {
			say((friend ? "Friends: " : "Enemies: ") + (friend ? PlayerData.friends : PlayerData.enemies));
			return;
		}
		String name = parts.length > 2 ? parts[2] : "";
		if (name.isEmpty()) {
			say("Usage: ." + cmd + " add|remove <name>");
			return;
		}
		switch (action) {
			case "add" -> {
				boolean added = friend ? PlayerData.addFriend(name) : PlayerData.addEnemy(name);
				say(name + (added ? " added as " + cmd + "." : " was already listed."));
				ConfigManager.save(PrestigeCore.manager());
			}
			case "remove" -> {
				boolean removed = (friend ? PlayerData.friends : PlayerData.enemies).remove(PlayerData.norm(name));
				say(name + (removed ? " removed." : " was not listed."));
				ConfigManager.save(PrestigeCore.manager());
			}
			default -> say("Usage: ." + cmd + " add|remove|list [name]");
		}
	}

	private static void handleWaypoint(String[] parts) {
		String action = parts.length > 1 ? parts[1].toLowerCase() : "list";
		Minecraft mc = Ctx.mc();
		switch (action) {
			case "list" -> {
				StringBuilder sb = new StringBuilder();
				for (PlayerData.Waypoint w : PlayerData.waypoints) {
					sb.append(w.name()).append(" @ ").append(Math.round(w.x())).append(", ")
							.append(Math.round(w.y())).append(", ").append(Math.round(w.z())).append('\n');
				}
				say(sb.isEmpty() ? "No waypoints." : sb.toString());
			}
			case "add" -> {
				if (mc == null || mc.player == null) {
					say("Join a world first.");
					return;
				}
				String name = parts.length > 2 ? joinFrom(parts, 2, parts.length) : "waypoint";
				var p = mc.player;
				String dim = "";
				try {
					dim = mc.level.dimension().location().toString();
				} catch (Throwable ignored) {
				}
				PlayerData.waypoints.add(new PlayerData.Waypoint(name, p.getX(), p.getY(), p.getZ(), dim, Theme.accent()));
				say("Waypoint '" + name + "' added.");
				ConfigManager.save(PrestigeCore.manager());
			}
			case "remove" -> {
				String name = parts.length > 2 ? joinFrom(parts, 2, parts.length) : "";
				boolean removed = PlayerData.waypoints.removeIf(w -> w.name().equalsIgnoreCase(name));
				say(removed ? "Waypoint removed." : "No waypoint named '" + name + "'.");
				ConfigManager.save(PrestigeCore.manager());
			}
			case "goto" -> {
				String name = parts.length > 2 ? joinFrom(parts, 2, parts.length) : "";
				PlayerData.Waypoint found = null;
				for (PlayerData.Waypoint w : PlayerData.waypoints) {
					if (w.name().equalsIgnoreCase(name)) {
						found = w;
					}
				}
				if (found == null || mc == null || mc.player == null) {
					say("No such waypoint.");
					return;
				}
				Ctx.rotateToward(new net.minecraft.world.phys.Vec3(found.x(), found.y(), found.z()), 1.0, true);
				say("Facing waypoint '" + found.name() + "'.");
			}
			default -> say("Usage: .waypoint add|remove|list|goto");
		}
	}

	private static void handlePreset(String[] parts) {
		if (parts.length < 2) {
			say("Usage: .preset <pvp|legit|builder|miner|off>");
			return;
		}
		ModuleManager manager = PrestigeCore.manager();
		Module presets = manager == null ? null : manager.get("Feature Presets");
		if (presets == null) {
			say("Preset system unavailable.");
			return;
		}
		Setting<String> choice = presets.setting("Preset");
		if (choice != null) {
			String wanted = parts[1];
			for (String option : new Setting.ChoiceSetting("x", wanted, "PvP", "Legit", "Builder", "Miner", "Survival", "All Off").options()) {
				if (option.equalsIgnoreCase(wanted)) {
					choice.set(option);
				}
			}
		}
		presets.setEnabled(true);
		say("Preset applied: " + (choice == null ? parts[1] : choice.get()));
	}

	private static Module find(ModuleManager manager, String[] parts) {
		if (manager == null || parts.length < 2) {
			say("Usage requires a module name.");
			return null;
		}
		Module m = manager.get(joinFrom(parts, 1, parts.length));
		if (m == null) {
			say("No module named '" + joinFrom(parts, 1, parts.length) + "'.");
		}
		return m;
	}

	private static String joinFrom(String[] parts, int from, int to) {
		StringBuilder sb = new StringBuilder();
		for (int i = from; i < to && i < parts.length; i++) {
			if (sb.length() > 0) {
				sb.append(' ');
			}
			sb.append(parts[i]);
		}
		return sb.toString();
	}

	/** Parses a simple key name (letter, digit, F-key, or a named special) to a GLFW code. */
	public static int parseKey(String text) {
		if (text == null || text.isEmpty()) {
			return -1;
		}
		String t = text.trim().toUpperCase();
		if (t.length() == 1) {
			char c = t.charAt(0);
			if (c >= 'A' && c <= 'Z') {
				return org.lwjgl.glfw.GLFW.GLFW_KEY_A + (c - 'A');
			}
			if (c >= '0' && c <= '9') {
				return org.lwjgl.glfw.GLFW.GLFW_KEY_0 + (c - '0');
			}
			return -1;
		}
		if (t.startsWith("F") && t.length() <= 3) {
			try {
				int n = Integer.parseInt(t.substring(1));
				if (n >= 1 && n <= 12) {
					return org.lwjgl.glfw.GLFW.GLFW_KEY_F1 + (n - 1);
				}
			} catch (NumberFormatException ignored) {
			}
		}
		return switch (t) {
			case "SHIFT", "RSHIFT" -> org.lwjgl.glfw.GLFW.GLFW_KEY_RIGHT_SHIFT;
			case "LSHIFT" -> org.lwjgl.glfw.GLFW.GLFW_KEY_LEFT_SHIFT;
			case "SPACE" -> org.lwjgl.glfw.GLFW.GLFW_KEY_SPACE;
			case "ESC", "ESCAPE" -> org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE;
			default -> -1;
		};
	}

	public static void say(String message) {
		Minecraft mc = Ctx.mc();
		PlayerData.logEvent(message);
		if (mc != null && mc.player != null) {
			try {
				mc.player.displayClientMessage(Component.literal("[Prestige] " + message), false);
			} catch (Throwable ignored) {
			}
		}
		Notifications.push(message.lines().findFirst().orElse(message));
	}
}
