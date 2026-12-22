package dev.arena.homebase.cardboard.mixin;

import dev.arena.homebase.cardboard.Events;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Lets bosses keep zombies from burning in daylight on Cardboard. */
@Pseudo
@Mixin(targets = "org.bukkit.craftbukkit.entity.CraftZombie", remap = false)
public abstract class CraftZombieMixin {
    @Inject(method = "setShouldBurnInDay", at = @At("HEAD"), remap = false)
    private void homebase$sun(boolean burn, CallbackInfo ci) { Events.burnInDay(this, burn); }
}
