package dev.arena.homebase.cardboard.mixin;

import dev.arena.homebase.cardboard.Events;
import net.kyori.adventure.text.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Restores Adventure tab list names (nicknames, mode suffixes, AFK tag) on Cardboard. */
@Pseudo
@Mixin(targets = "org.bukkit.craftbukkit.entity.CraftPlayer", remap = false)
public abstract class CraftPlayerMixin {
    @Inject(method = "playerListName(Lnet/kyori/adventure/text/Component;)V", at = @At("HEAD"), cancellable = true, remap = false)
    private void homebase$setListName(Component name, CallbackInfo ci) {
        Events.setListName(this, name);
        ci.cancel();
    }

    @Inject(method = "playerListName()Lnet/kyori/adventure/text/Component;", at = @At("HEAD"), cancellable = true, remap = false)
    private void homebase$getListName(CallbackInfoReturnable<Component> ci) {
        ci.setReturnValue(Events.getListName(this));
    }
}
