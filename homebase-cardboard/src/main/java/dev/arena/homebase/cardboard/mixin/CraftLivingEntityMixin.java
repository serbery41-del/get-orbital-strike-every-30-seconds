package dev.arena.homebase.cardboard.mixin;

import dev.arena.homebase.cardboard.Events;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Cardboard only gives mobs and armour stands an equipment view; Mannequins (the bots) need one too. */
@Pseudo
@Mixin(targets = "org.bukkit.craftbukkit.entity.CraftLivingEntity", remap = false)
public abstract class CraftLivingEntityMixin {
    @Inject(method = "getEquipment", at = @At("RETURN"), cancellable = true, remap = false)
    private void homebase$equipment(CallbackInfoReturnable<Object> ci) {
        if (ci.getReturnValue() == null) ci.setReturnValue(Events.equipment(this));
    }
}
