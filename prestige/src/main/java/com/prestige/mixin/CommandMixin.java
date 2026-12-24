package com.prestige.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.client.multiplayer.ClientPacketListener;

import com.prestige.core.CommandManager;
import com.prestige.core.ModuleManager;
import com.prestige.core.PrestigeCore;

/**
 * Intercepts outgoing chat commands so Prestige client commands (prefixed
 * with {@code .}) run locally instead of being sent to the server. Falls
 * through untouched when the Command Manager module is disabled.
 */
@Mixin(ClientPacketListener.class)
public abstract class CommandMixin {
	@Inject(method = "sendCommand(Ljava/lang/String;)V", at = @At("HEAD"), cancellable = true, require = 0)
	private void prestige$handleCommand(String command, CallbackInfo ci) {
		ModuleManager manager = PrestigeCore.manager();
		if (manager == null || !manager.isEnabled("Command Manager")) {
			return;
		}
		if (CommandManager.handle(command)) {
			ci.cancel();
		}
	}
}
