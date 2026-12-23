package dev.arena.homebase.cardboard.mixin;

import dev.arena.homebase.cardboard.Events;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Cardboard calls an entity valid only once it has ticked; Bukkit means "in the world". */
@Pseudo
@Mixin(targets = "org.bukkit.craftbukkit.entity.CraftEntity", remap = false)
public abstract class CraftEntityMixin {
    @Inject(method = "isValid", at = @At("RETURN"), cancellable = true, remap = false)
    private void homebase$inWorld(CallbackInfoReturnable<Boolean> ci) {
        if (!ci.getReturnValueZ() && Events.inWorld(this)) ci.setReturnValue(true);
    }

    @Inject(method = "setPersistent", at = @At("HEAD"), remap = false)
    private void homebase$setPersistent(boolean persistent, CallbackInfo ci) { Events.persistent(this, persistent); }

    @Inject(method = "isPersistent", at = @At("HEAD"), cancellable = true, remap = false)
    private void homebase$isPersistent(CallbackInfoReturnable<Boolean> ci) { ci.setReturnValue(!Events.temporaryHandle(this)); }
}
