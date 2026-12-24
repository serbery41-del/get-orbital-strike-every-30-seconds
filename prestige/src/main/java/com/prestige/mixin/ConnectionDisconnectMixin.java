package com.prestige.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;

import com.prestige.core.PacketHub;

/**
 * Records server disconnects (including possible Grim kicks) as
 * client-observable detection-proxy events with the server's reason text.
 */
@Mixin(Connection.class)
public abstract class ConnectionDisconnectMixin {
	@Inject(method = "disconnect(Lnet/minecraft/network/chat/Component;)V", at = @At("HEAD"), require = 0)
	private void prestige$onDisconnect(Component reason, CallbackInfo ci) {
		PacketHub.onDisconnect(reason == null ? "" : reason.getString());
	}
}
