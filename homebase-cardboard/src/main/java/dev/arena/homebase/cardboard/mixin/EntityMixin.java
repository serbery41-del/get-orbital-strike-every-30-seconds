package dev.arena.homebase.cardboard.mixin;

import dev.arena.homebase.cardboard.Events;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.portal.TeleportTransition;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Entity.class)
abstract class EntityMixin {
    @ModifyExpressionValue(method = "handlePortal", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/PortalProcessor;getPortalDestination(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/entity/Entity;)Lnet/minecraft/world/level/portal/TeleportTransition;"))
    private TeleportTransition homebase$portal(TeleportTransition to) {
        return to == null || Events.mayPortal((Entity) (Object) this, to.newLevel(), to.position()) ? to : null;
    }

    @Inject(method = "shouldBeSaved", at = @At("HEAD"), cancellable = true)
    private void homebase$temporary(CallbackInfoReturnable<Boolean> ci) {
        if (Events.temporary((Entity) (Object) this)) ci.setReturnValue(false);
    }
}
