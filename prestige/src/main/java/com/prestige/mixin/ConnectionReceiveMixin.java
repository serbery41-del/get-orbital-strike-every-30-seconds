package com.prestige.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import io.netty.channel.ChannelHandlerContext;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;

import com.prestige.core.PacketHub;

/**
 * Observes inbound packets at the Netty boundary for the BOB testing suite
 * (keepalive cadence, transaction sync, teleport corrections). Read-only and
 * deduplicated in {@link PacketHub} against the listener-level hook, so it is
 * safe if either entry point is absent in a given 26.x build.
 */
@Mixin(Connection.class)
public abstract class ConnectionReceiveMixin {
	@Inject(method = "channelRead0", at = @At("HEAD"), require = 0)
	private void prestige$onReceive(ChannelHandlerContext ctx, Packet<?> packet, CallbackInfo ci) {
		if (packet != null) {
			PacketHub.onReceive(packet);
		}
	}
}
