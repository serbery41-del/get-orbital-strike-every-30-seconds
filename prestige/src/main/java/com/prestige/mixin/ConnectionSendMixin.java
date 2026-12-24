package com.prestige.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;

import com.prestige.core.PlayerData;

/**
 * Records every outbound packet type/count for Packet Diagnostics and the
 * Network Monitor. Read-only: never alters packet flow.
 */
@Mixin(Connection.class)
public abstract class ConnectionSendMixin {
	@Inject(method = "send(Lnet/minecraft/network/protocol/Packet;)V", at = @At("HEAD"), require = 1)
	private void prestige$recordSent(Packet<?> packet, CallbackInfo ci) {
		if (packet != null) {
			PlayerData.recordSentPacket(packet.getClass().getSimpleName());
		}
	}
}
