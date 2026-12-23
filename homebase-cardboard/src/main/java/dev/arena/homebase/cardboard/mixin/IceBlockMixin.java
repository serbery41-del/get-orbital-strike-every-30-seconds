package dev.arena.homebase.cardboard.mixin;

import dev.arena.homebase.cardboard.Events;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.IceBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Fires BlockFadeEvent when ice melts so the ice-melt toggle works on Cardboard. */
@Mixin(IceBlock.class)
abstract class IceBlockMixin {
    @Inject(method = "melt", at = @At("HEAD"), cancellable = true)
    private void homebase$melt(BlockState state, Level level, BlockPos pos, CallbackInfo ci) {
        if (Events.meltCancelled(level, pos, Blocks.WATER.defaultBlockState())) ci.cancel();
    }
}
