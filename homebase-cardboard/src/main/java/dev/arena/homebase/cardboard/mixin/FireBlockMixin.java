package dev.arena.homebase.cardboard.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.arena.homebase.cardboard.Events;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.FireBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(FireBlock.class)
abstract class FireBlockMixin {
    @Inject(method = "checkBurnOut", at = @At("HEAD"), cancellable = true)
    private void homebase$burn(Level level, BlockPos pos, int chance, RandomSource random, int age, CallbackInfo ci) {
        if (Events.burnCancelled(level, pos)) ci.cancel();
    }

    @WrapOperation(method = "tick", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/server/level/ServerLevel;setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;I)Z"))
    private boolean homebase$spread(ServerLevel level, BlockPos target, BlockState to, int flags, Operation<Boolean> original,
                                    BlockState self, ServerLevel unused, BlockPos source, RandomSource random) {
        if (Events.fireSpreadCancelled(level, source, target, to)) return false;
        return original.call(level, target, to, flags);
    }
}
