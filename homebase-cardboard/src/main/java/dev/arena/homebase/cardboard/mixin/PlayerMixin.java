package dev.arena.homebase.cardboard.mixin;

import dev.arena.homebase.cardboard.Events;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;

@Mixin(Player.class)
abstract class PlayerMixin {
    @Inject(method = "startFallFlying", at = @At("HEAD"), cancellable = true)
    private void homebase$glide(CallbackInfo ci) {
        if (Events.glideCancelled((Player) (Object) this)) ci.cancel();
    }
}
