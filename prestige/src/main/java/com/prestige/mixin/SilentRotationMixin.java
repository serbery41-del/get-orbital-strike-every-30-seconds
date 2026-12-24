package com.prestige.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.client.player.LocalPlayer;

import com.prestige.core.Ctx;

/**
 * Server-side silent rotation: while a spoofed rotation is armed (Auto Mace
 * packet silent aim), the rotation written into outgoing movement packets is
 * the spoofed one, while the local player's real rotation — and therefore
 * physics input direction and the rendered camera (POV) — stays untouched.
 *
 * Primary path hooks sendPosition (packets are built and sent inside that
 * call). The tick HEAD/TAIL hooks are a fallback used only until the
 * sendPosition hook is seen, so a method-name mismatch can never crash the
 * game (require = 0) and the feature degrades to the module-side fallback.
 */
@Mixin(LocalPlayer.class)
public abstract class SilentRotationMixin {
	private float prestige$savedYaw;
	private float prestige$savedPitch;
	private boolean prestige$applied;
	private boolean prestige$viaPosition;
	private boolean prestige$positionHookSeen;

	@Inject(method = "sendPosition", at = @At("HEAD"), require = 0)
	private void prestige$applyForPackets(CallbackInfo ci) {
		prestige$positionHookSeen = true;
		if (prestige$applied || !Ctx.silentRotationLive()) {
			return;
		}
		LocalPlayer p = (LocalPlayer) (Object) this;
		prestige$savedYaw = p.getYRot();
		prestige$savedPitch = p.getXRot();
		p.setYRot(Ctx.silentYaw);
		p.setXRot(Ctx.silentPitch);
		prestige$applied = true;
		prestige$viaPosition = true;
	}

	@Inject(method = "sendPosition", at = @At("RETURN"), require = 0)
	private void prestige$restoreAfterPackets(CallbackInfo ci) {
		if (!prestige$applied || !prestige$viaPosition) {
			return;
		}
		LocalPlayer p = (LocalPlayer) (Object) this;
		p.setYRot(prestige$savedYaw);
		p.setXRot(prestige$savedPitch);
		prestige$applied = false;
		prestige$viaPosition = false;
	}

	@Inject(method = "tick", at = @At("HEAD"), require = 0)
	private void prestige$applyForTick(CallbackInfo ci) {
		if (prestige$applied || prestige$positionHookSeen || !Ctx.silentRotationLive()) {
			return;
		}
		LocalPlayer p = (LocalPlayer) (Object) this;
		prestige$savedYaw = p.getYRot();
		prestige$savedPitch = p.getXRot();
		p.setYRot(Ctx.silentYaw);
		p.setXRot(Ctx.silentPitch);
		prestige$applied = true;
	}

	@Inject(method = "tick", at = @At("TAIL"), require = 0)
	private void prestige$restoreAfterTick(CallbackInfo ci) {
		if (!prestige$applied || prestige$viaPosition) {
			return;
		}
		LocalPlayer p = (LocalPlayer) (Object) this;
		p.setYRot(prestige$savedYaw);
		p.setXRot(prestige$savedPitch);
		prestige$applied = false;
	}
}
