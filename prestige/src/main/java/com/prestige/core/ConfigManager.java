package com.prestige.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import net.fabricmc.loader.api.FabricLoader;

/**
 * Persists the full Prestige state (module enabled flags, keybinds, every
 * setting, friends, enemies and waypoints) as JSON under
 * {@code <gameDir>/prestige/}. Named profiles are separate files in the same
 * directory (profile-1.json .. profile-5.json).
 */
public final class ConfigManager {
	private ConfigManager() {
	}

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

	public static Path configDir() {
		try {
			return FabricLoader.getInstance().getGameDir().resolve("prestige");
		} catch (Throwable t) {
			return Path.of("prestige-config");
		}
	}

	public static Path mainConfigFile() {
		return configDir().resolve("config.json");
	}

	public static Path profileFile(int slot) {
		int s = Math.max(1, Math.min(5, slot));
		return configDir().resolve("profile-" + s + ".json");
	}

	public static boolean profileExists(int slot) {
		return Files.exists(profileFile(slot));
	}

	public static JsonObject serialize(ModuleManager manager) {
		JsonObject root = new JsonObject();
		JsonArray modules = new JsonArray();
		for (Module m : manager.modules()) {
			JsonObject obj = new JsonObject();
			obj.addProperty("name", m.name);
			obj.addProperty("enabled", m.enabled);
			obj.addProperty("keybind", m.keybind);
			JsonObject settings = new JsonObject();
			for (Setting<?> s : m.settings) {
				settings.add(s.name, s.serialize());
			}
			obj.add("settings", settings);
			modules.add(obj);
		}
		root.add("modules", modules);

		JsonArray friends = new JsonArray();
		PlayerData.friends.forEach(friends::add);
		root.add("friends", friends);
		JsonArray enemies = new JsonArray();
		PlayerData.enemies.forEach(enemies::add);
		root.add("enemies", enemies);

		JsonArray waypoints = new JsonArray();
		for (PlayerData.Waypoint w : PlayerData.waypoints) {
			JsonObject obj = new JsonObject();
			obj.addProperty("name", w.name());
			obj.addProperty("x", w.x());
			obj.addProperty("y", w.y());
			obj.addProperty("z", w.z());
			obj.addProperty("dimension", w.dimension());
			obj.addProperty("color", w.color());
			waypoints.add(obj);
		}
		root.add("waypoints", waypoints);
		return root;
	}

	public static void deserialize(ModuleManager manager, JsonObject root) {
		if (root == null) {
			return;
		}
		if (root.has("modules") && root.get("modules").isJsonArray()) {
			for (JsonElement el : root.getAsJsonArray("modules")) {
				if (!el.isJsonObject()) {
					continue;
				}
				JsonObject obj = el.getAsJsonObject();
				String name = obj.has("name") ? obj.get("name").getAsString() : "";
				Module m = manager.get(name);
				if (m == null) {
					continue;
				}
				if (obj.has("keybind")) {
					m.keybind = obj.get("keybind").getAsInt();
				}
				if (obj.has("settings") && obj.get("settings").isJsonObject()) {
					JsonObject settings = obj.getAsJsonObject("settings");
					for (Setting<?> s : m.settings) {
						if (settings.has(s.name)) {
							s.deserialize(settings.get(s.name));
						}
					}
				}
				boolean enabled = obj.has("enabled") && obj.get("enabled").getAsBoolean();
				m.setEnabled(enabled, false);
			}
		}
		PlayerData.friends.clear();
		PlayerData.enemies.clear();
		PlayerData.waypoints.clear();
		if (root.has("friends")) {
			for (JsonElement el : root.getAsJsonArray("friends")) {
				PlayerData.friends.add(el.getAsString());
			}
		}
		if (root.has("enemies")) {
			for (JsonElement el : root.getAsJsonArray("enemies")) {
				PlayerData.enemies.add(el.getAsString());
			}
		}
		if (root.has("waypoints")) {
			for (JsonElement el : root.getAsJsonArray("waypoints")) {
				if (el.isJsonObject()) {
					JsonObject o = el.getAsJsonObject();
					PlayerData.waypoints.add(new PlayerData.Waypoint(
							o.has("name") ? o.get("name").getAsString() : "waypoint",
							o.has("x") ? o.get("x").getAsDouble() : 0,
							o.has("y") ? o.get("y").getAsDouble() : 0,
							o.has("z") ? o.get("z").getAsDouble() : 0,
							o.has("dimension") ? o.get("dimension").getAsString() : "",
							o.has("color") ? o.get("color").getAsInt() : 0xFFAA55FF));
				}
			}
		}
	}

	public static boolean save(ModuleManager manager) {
		return writeJson(mainConfigFile(), serialize(manager));
	}

	public static boolean load(ModuleManager manager) {
		return readInto(mainConfigFile(), manager);
	}

	public static boolean saveProfile(ModuleManager manager, int slot) {
		return writeJson(profileFile(slot), serialize(manager));
	}

	public static boolean loadProfile(ModuleManager manager, int slot) {
		return readInto(profileFile(slot), manager);
	}

	public static void resetDefaults(ModuleManager manager) {
		for (Module m : manager.modules()) {
			for (Setting<?> s : m.settings) {
				s.reset();
			}
			m.keybind = -1;
			m.setEnabled(false, false);
		}
		PlayerData.friends.clear();
		PlayerData.enemies.clear();
		PlayerData.waypoints.clear();
	}

	private static boolean writeJson(Path file, JsonObject root) {
		try {
			Files.createDirectories(file.getParent());
			Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
			Files.writeString(tmp, GSON.toJson(root), StandardCharsets.UTF_8);
			Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
			return true;
		} catch (IOException e) {
			PlayerData.logEvent("Config save failed: " + e.getMessage());
			return false;
		}
	}

	private static boolean readInto(Path file, ModuleManager manager) {
		try {
			if (!Files.exists(file)) {
				return false;
			}
			String text = Files.readString(file, StandardCharsets.UTF_8);
			JsonElement parsed = JsonParser.parseString(text);
			if (parsed.isJsonObject()) {
				deserialize(manager, parsed.getAsJsonObject());
				return true;
			}
			return false;
		} catch (Exception e) {
			PlayerData.logEvent("Config load failed: " + e.getMessage());
			return false;
		}
	}
}
