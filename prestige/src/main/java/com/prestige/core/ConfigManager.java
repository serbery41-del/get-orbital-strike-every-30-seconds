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
		root.addProperty("version", 2);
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
		if (root == null || manager == null) {
			return;
		}
		if (root.has("modules") && root.get("modules").isJsonArray()) {
			for (JsonElement el : root.getAsJsonArray("modules")) {
				// One malformed entry must never abort the rest of the load.
				try {
					if (!el.isJsonObject()) {
						continue;
					}
					JsonObject obj = el.getAsJsonObject();
					Module m = manager.get(stringOr(obj, "name", ""));
					if (m == null) {
						continue;
					}
					if (obj.has("keybind") && obj.get("keybind").isJsonPrimitive()) {
						try {
							m.keybind = obj.get("keybind").getAsInt();
						} catch (Exception ignored) {
						}
					}
					if (obj.has("settings") && obj.get("settings").isJsonObject()) {
						JsonObject settings = obj.getAsJsonObject("settings");
						for (Setting<?> setting : m.settings) {
							try {
								if (settings.has(setting.name)) {
									setting.deserialize(settings.get(setting.name));
								}
							} catch (Throwable ignored) {
							}
						}
					}
					boolean enabled = obj.has("enabled") && obj.get("enabled").isJsonPrimitive()
							&& obj.get("enabled").getAsBoolean();
					m.setEnabled(enabled, false);
				} catch (Throwable ignored) {
				}
			}
		}
		// Only replace a player-data list when the file actually carries it, so
		// loading a partial or legacy config never wipes friends/waypoints.
		if (root.has("friends") && root.get("friends").isJsonArray()) {
			PlayerData.friends.clear();
			for (JsonElement el : root.getAsJsonArray("friends")) {
				try {
					if (el.isJsonPrimitive()) {
						PlayerData.friends.add(el.getAsString());
					}
				} catch (Throwable ignored) {
				}
			}
		}
		if (root.has("enemies") && root.get("enemies").isJsonArray()) {
			PlayerData.enemies.clear();
			for (JsonElement el : root.getAsJsonArray("enemies")) {
				try {
					if (el.isJsonPrimitive()) {
						PlayerData.enemies.add(el.getAsString());
					}
				} catch (Throwable ignored) {
				}
			}
		}
		if (root.has("waypoints") && root.get("waypoints").isJsonArray()) {
			PlayerData.waypoints.clear();
			for (JsonElement el : root.getAsJsonArray("waypoints")) {
				try {
					if (!el.isJsonObject()) {
						continue;
					}
					JsonObject o = el.getAsJsonObject();
					PlayerData.waypoints.add(new PlayerData.Waypoint(
							stringOr(o, "name", "waypoint"),
							doubleOr(o, "x", 0),
							doubleOr(o, "y", 0),
							doubleOr(o, "z", 0),
							stringOr(o, "dimension", ""),
							intOr(o, "color", 0xFFAA55FF)));
				} catch (Throwable ignored) {
				}
			}
		}
	}

	private static String stringOr(JsonObject obj, String key, String fallback) {
		try {
			return obj.has(key) && obj.get(key).isJsonPrimitive() ? obj.get(key).getAsString() : fallback;
		} catch (Exception e) {
			return fallback;
		}
	}

	private static double doubleOr(JsonObject obj, String key, double fallback) {
		try {
			return obj.has(key) && obj.get(key).isJsonPrimitive() ? obj.get(key).getAsDouble() : fallback;
		} catch (Exception e) {
			return fallback;
		}
	}

	private static int intOr(JsonObject obj, String key, int fallback) {
		try {
			return obj.has(key) && obj.get(key).isJsonPrimitive() ? obj.get(key).getAsInt() : fallback;
		} catch (Exception e) {
			return fallback;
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
			try {
				Files.move(tmp, file, java.nio.file.StandardCopyOption.ATOMIC_MOVE,
						java.nio.file.StandardCopyOption.REPLACE_EXISTING);
			} catch (IOException atomicFail) {
				Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
			}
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
			// Preserve the unreadable file for inspection instead of silently discarding it.
			try {
				if (Files.exists(file)) {
					Files.copy(file, file.resolveSibling(file.getFileName() + ".broken"),
							java.nio.file.StandardCopyOption.REPLACE_EXISTING);
				}
			} catch (Exception ignored) {
			}
			return false;
		}
	}
}
