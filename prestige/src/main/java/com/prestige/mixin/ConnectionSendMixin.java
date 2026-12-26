package com.prestige.mixin;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;

import com.prestige.core.PlayerData;

/**
 * Counts outbound packets by type for the Packet Diagnostics / Network
 * Monitor modules. Counting only: packets are never altered, delayed or
 * dropped, and nothing is cancelled. Class names are cached so the hook
 * stays allocation-light on hot paths.
 */
@Mixin(Connection.class)
public abstract class ConnectionSendMixin {
	private static final ConcurrentMap<Class<?>, String> PRESTIGE_NAMES = new ConcurrentHashMap<>();

	@Inject(method = "send(Lnet/minecraft/network/protocol/Packet;)V", at = @At("HEAD"), require = 0)
	private void prestige$countSent(Packet<?> packet, CallbackInfo ci) {
		if (packet == null) {
			return;
		}
		try {
			Class<?> type = packet.getClass();
			String name = PRESTIGE_NAMES.get(type);
			if (name == null) {
				name = type.getSimpleName();
				PRESTIGE_NAMES.put(type, name);
			}
			PlayerData.recordSentPacket(name);
		} catch (Throwable ignored) {
			// Counting must never interfere with sending.
		}
	}
}
