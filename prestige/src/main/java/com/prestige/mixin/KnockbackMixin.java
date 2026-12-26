package com.prestige.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.LivingEntity;

import com.prestige.core.Module;
import com.prestige.core.ModuleManager;
import com.prestige.core.PrestigeCore;
import com.prestige.core.Setting;

/**
 * Scales incoming knockback strength when the Velocity and/or Anti Knockback
 * modules are enabled. Implemented as an argument modification so vanilla
 * knockback direction/spread logic is preserved exactly, only scaled.
 */
@Mixin(LivingEntity.class)
public abstract class KnockbackMixin {
	@ModifyVariable(method = "knockback(DDD)V", at = @At("HEAD"), argsOnly = true, require = 0)
	private double prestige$scaleKnockback(double strength) {
		// Only the local player: never scale knockback dealt to mobs/others.
		Minecraft mc = Minecraft.getInstance();
		if (mc == null || mc.player == null || (Object) this != mc.player) {
			return strength;
		}
		ModuleManager manager = PrestigeCore.manager();
		if (manager == null) {
			return strength;
		}
		double ratio = 1.0;
		Module velocity = manager.get("Velocity");
		if (velocity != null && velocity.enabled) {
			Setting<Integer> s = velocity.setting("Horizontal Percent");
			ratio *= (s == null ? 100 : s.get()) / 100.0;
		}
		Module antiKb = manager.get("Anti Knockback");
		if (antiKb != null && antiKb.enabled) {
			Setting<Integer> s = antiKb.setting("Strength Reduction Percent");
			ratio *= 1.0 - (s == null ? 0 : s.get()) / 100.0;
		}
		return strength * ratio;
	}
}
