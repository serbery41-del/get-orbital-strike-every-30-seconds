package com.prestige.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.BlockHitResult;

import com.prestige.core.PlayerData;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;

/**
 * Counts successfully broken/placed blocks for Session Statistics.
 * {@code require = 0}: statistics degrade gracefully if a signature drifts.
 */
@Mixin(MultiPlayerGameMode.class)
public abstract class GameModeStatsMixin {
	@Inject(method = "destroyBlock(Lnet/minecraft/core/BlockPos;)Z", at = @At("RETURN"), require = 0)
	private void prestige$countBroken(BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
		if (Boolean.TRUE.equals(cir.getReturnValue())) {
			PlayerData.blocksBroken++;
		}
	}

	@Inject(method = "useItemOn(Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/InteractionHand;Lnet/minecraft/world/phys/BlockHitResult;)Lnet/minecraft/world/InteractionResult;",
			at = @At("RETURN"), require = 0)
	private void prestige$countPlaced(Player player, InteractionHand hand, BlockHitResult hit,
			CallbackInfoReturnable<InteractionResult> cir) {
		InteractionResult result = cir.getReturnValue();
		if (result != null && result.consumesAction()) {
			PlayerData.blocksPlaced++;
		}
	}
}
