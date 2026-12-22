package dev.arena.homebase.cardboard.mixin;

import dev.arena.homebase.cardboard.Events;
import net.minecraft.world.entity.monster.zombie.Zombie;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Zombie.class)
abstract class ZombieMixin {
    @Inject(method = "isSunSensitive", at = @At("HEAD"), cancellable = true)
    private void homebase$sun(CallbackInfoReturnable<Boolean> ci) {
        if (!Events.burnsInDay((Zombie) (Object) this)) ci.setReturnValue(false);
    }
}
