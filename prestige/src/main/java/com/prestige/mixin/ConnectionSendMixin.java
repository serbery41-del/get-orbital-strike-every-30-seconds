package com.prestige.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;

import com.prestige.core.PacketHub;

/**
 * Routes every outbound packet through {@link PacketHub}: classification and
 * counting for the BOB testing suite, plus the opt-in latency/loss simulator
 * queues (transparent test harness, default off; only the client's own
 * outbound movement packets are ever delayed or dropped).
 */
@Mixin(Connection.class)
public abstract class ConnectionSendMixin {
	@Inject(method = "send(Lnet/minecraft/network/protocol/Packet;)V", at = @At("HEAD"), cancellable = true, require = 1)
	private void prestige$onSend(Packet<?> packet, CallbackInfo ci) {
		if (packet == null || PacketHub.isBypass()) {
			return;
		}
		boolean consumed = PacketHub.onSend(packet, (Connection) (Object) this);
		if (consumed) {
			ci.cancel();
		}
	}
}
