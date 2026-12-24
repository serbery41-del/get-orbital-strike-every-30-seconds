package com.prestige;

import java.lang.reflect.Method;

import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;

import com.prestige.core.ConfigManager;
import com.prestige.core.Ctx;
import com.prestige.core.Input;
import com.prestige.core.ModuleManager;
import com.prestige.core.PacketHub;
import com.prestige.core.PlayerData;
import com.prestige.core.TestFramework;
import com.prestige.core.PrestigeCore;
import com.prestige.core.ScreenAccess;
import com.prestige.gui.ClickGui;
import com.prestige.gui.PrestigeScreen;
import com.prestige.hud.PrestigeHud;
import com.prestige.modules.PrestigeModules;

/**
 * Prestige client entrypoint (Minecraft 26.2, Fabric, Java 25).
 *
 * <p>Registers all 100 modules, loads the persisted configuration, hooks the
 * client tick and HUD, and runs the shared per-tick bookkeeping (input edge
 * polling, keybind dispatch, session statistics, fall-distance tracking,
 * latency sampling, crash containment). Right Shift toggles the ClickGUI.
 *
 * <p>Combat/movement automation in Prestige is intended for authorized
 * testing environments (singleplayer, private test servers you own or have
 * permission to test on). No anti-cheat evasion or bypass functionality is
 * included.
 */
public final class Prestige implements ClientModInitializer {
	public static final String MOD_ID = "prestige";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	private static ModuleManager manager;
	private static boolean loaded;

	private static Vec3 lastPos;
	private static float lastHealth = -1;
	private static boolean wasAlive;
	private static boolean lastOffhandTotem;
	private static Method getFpsMethod;
	private static KeyMapping toggleGuiKey;
	private static long tickStartNs;

	public static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath(MOD_ID, path);
	}

	@Override
	public void onInitializeClient() {
		manager = new ModuleManager();
		PrestigeCore.setManager(manager);
		PrestigeModules.registerAll(manager);
		ConfigManager.load(manager);
		loaded = true;

		// Registered keybind for the ClickGUI (default Right Shift, rebindable in Controls).
		// This is the primary open path: it does not depend on GLFW polling state.
		try {
			KeyMapping.Category category = KeyMapping.Category.register(id("gui"));
			toggleGuiKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
					"key.prestige.toggle_gui", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_RIGHT_SHIFT, category));
			LOGGER.info("[Prestige] GUI keybind registered (default Right Shift)");
		} catch (Throwable t) {
			LOGGER.warn("[Prestige] Could not register GUI keybind; input polling fallback remains active", t);
		}

		Thread.setDefaultUncaughtExceptionHandler((thread, throwable) -> {
			PlayerData.recordCrash("uncaught:" + thread.getName(), throwable);
			if (manager != null) {
				try {
					ConfigManager.save(manager);
				} catch (Throwable ignored) {
				}
			}
		});
		Runtime.getRuntime().addShutdownHook(new Thread(() -> {
			try {
				if (manager != null) {
					ConfigManager.save(manager);
				}
			} catch (Throwable ignored) {
			}
		}, "prestige-save"));

		ClientTickEvents.END_CLIENT_TICK.register(this::onClientTick);
		HudElementRegistry.attachElementAfter(VanillaHudElements.SUBTITLES, id("main"), PrestigeHud::render);

		LOGGER.info("[Prestige] Loaded {} modules for Minecraft 26.2", manager.modules().size());
		PlayerData.logEvent("Prestige initialized with " + manager.modules().size() + " modules");
	}

	private void onClientTick(Minecraft mc) {
		tickStartNs = System.nanoTime();
		try {
			Input.poll();
			boolean screenOpen = ScreenAccess.hasScreenOpen(mc);

			// ClickGUI toggle (Right Shift) — only when no other screen is capturing input.
			// ClickGUI toggle: registered keybind first, GLFW polling as fallback.
			boolean guiKeyPressed = false;
			if (toggleGuiKey != null) {
				boolean queued = false;
				while (toggleGuiKey.consumeClick()) {
					queued = true;
				}
				// While our own screen is open it handles Right Shift itself (to close).
				if (queued && !(ScreenAccess.current(mc) instanceof PrestigeScreen)) {
					guiKeyPressed = true;
				}
			}
			if (!screenOpen && (guiKeyPressed || Input.keyPressedEdge(GLFW.GLFW_KEY_RIGHT_SHIFT))) {
				ClickGui.toggle(mc);
				screenOpen = true;
			}

			if (!screenOpen) {
				manager.dispatchKeybinds();
			}

			trackSession(mc);
			manager.tick(mc);
			PacketHub.tick(mc);
			TestFramework.tick(mc);
		} catch (Throwable t) {
			PlayerData.recordCrash("core-tick", t);
		} finally {
			long elapsed = System.nanoTime() - tickStartNs;
			PlayerData.lastTickDurationNs = elapsed;
			double ms = elapsed / 1_000_000_000.0;
			PlayerData.avgTickMs = PlayerData.avgTickMs == 0 ? ms : PlayerData.avgTickMs * 0.9 + ms * 0.1;
		}
	}

	/** Shared session bookkeeping that several modules read. */
	private void trackSession(Minecraft mc) {
		PlayerData.ticks++;
		if (mc == null || mc.player == null || mc.level == null) {
			lastPos = null;
			lastHealth = -1;
			return;
		}
		var player = mc.player;
		Vec3 pos = player.position();

		if (lastPos != null) {
			double dx = pos.x - lastPos.x;
			double dy = pos.y - lastPos.y;
			double dz = pos.z - lastPos.z;
			PlayerData.distanceTravelled += Math.sqrt(dx * dx + dy * dy + dz * dz);
		}
		lastPos = pos;

		float health = player.getHealth();
		if (lastHealth >= 0) {
			if (health < lastHealth - 0.01f) {
				PlayerData.totalDamageTaken += lastHealth - health;
				PlayerData.logEvent("Took " + Math.round((lastHealth - health) * 10) / 10.0 + " damage");
				if (manager.isEnabled("Combat Logging")) {
					PlayerData.appendToLogFile("combat.log",
							"damage taken " + (lastHealth - health) + " hp=" + health);
				}
			}
			if (wasAlive && health <= 0.01f) {
				PlayerData.deaths++;
				PlayerData.logEvent("Died");
				if (manager.isEnabled("Combat Logging")) {
					PlayerData.appendToLogFile("combat.log", "death at " + pos);
				}
			}
			if (!wasAlive && health > 0.01f && lastHealth <= 0.01f) {
				PlayerData.logEvent("Respawned");
			}
		}
		wasAlive = health > 0.01f;
		lastHealth = health;

		// Own totem pops: totem leaves the offhand while the player survives a lethal hit.
		boolean hasTotem = Ctx.itemPath(Ctx.offHand()).contains("totem");
		if (lastOffhandTotem && !hasTotem && health > 0.01f) {
			// Heuristic only: counted when Totem Counter is watching.
			if (manager.isEnabled("Totem Counter")) {
				PlayerData.recordTotemPop("You");
			}
		}
		lastOffhandTotem = hasTotem;

		Ctx.updateFallTracker();

		if (PlayerData.ticks % 20 == 0) {
			int ping = Ctx.pingOfSelf();
			if (ping >= 0) {
				PlayerData.recordLatency(ping);
			}
			PlayerData.currentFps = readFps(mc);
		}
		if (PlayerData.ticks % 1800 == 0 && loaded) {
			ConfigManager.save(manager);
		}
	}

	private int readFps(Minecraft mc) {
		try {
			if (getFpsMethod == null) {
				getFpsMethod = Minecraft.class.getMethod("getFps");
			}
			Object v = getFpsMethod.invoke(null);
			return v instanceof Number n ? n.intValue() : 0;
		} catch (Throwable t) {
			return 0;
		}
	}

	/** Current manager (for tests and other subsystems). */
	public static ModuleManager manager() {
		return manager;
	}

	public static boolean isScreenOpen(Minecraft mc) {
		return ScreenAccess.current(mc) instanceof PrestigeScreen;
	}
}
