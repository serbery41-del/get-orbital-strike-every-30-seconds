package com.prestige.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.common.ClientboundKeepAlivePacket;
import net.minecraft.network.protocol.common.ClientboundPingPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;

import com.prestige.core.PacketHub;

/**
 * Listener-level packet observation for keepalive / transaction / teleport
 * signals. Deduplicated against {@link ConnectionReceiveMixin} inside
 * {@link PacketHub}; require=0 so a renamed handler in a future 26.x build
 * degrades to the Netty hook instead of crashing.
 */
@Mixin(ClientPacketListener.class)
public abstract class ClientPacketListenerMixin {
	@Inject(method = "handleKeepAlive(Lnet/minecraft/network/protocol/common/ClientboundKeepAlivePacket;)V",
			at = @At("HEAD"), require = 0)
	private void prestige$onKeepAlive(ClientboundKeepAlivePacket packet, CallbackInfo ci) {
		PacketHub.onReceive(packet);
	}

	@Inject(method = "handlePing(Lnet/minecraft/network/protocol/common/ClientboundPingPacket;)V",
			at = @At("HEAD"), require = 0)
	private void prestige$onPing(ClientboundPingPacket packet, CallbackInfo ci) {
		PacketHub.onReceive(packet);
	}

	@Inject(method = "handlePlayerPosition(Lnet/minecraft/network/protocol/game/ClientboundPlayerPositionPacket;)V",
			at = @At("HEAD"), require = 0)
	private void prestige$onTeleport(ClientboundPlayerPositionPacket packet, CallbackInfo ci) {
		PacketHub.onReceive(packet);
	}
}
