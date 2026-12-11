package com.nullarena.mixin;

import com.nullarena.GuardManager;
import net.minecraft.command.argument.EntityAnchorArgumentType;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.item.ItemStack;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LivingEntity.class)
abstract class DeathProtectorMixin {
    @Unique private boolean nullArena$markedProtector;

    @Inject(method = "tryUseDeathProtector", at = @At("HEAD"))
    private void nullArena$beforePop(DamageSource source, CallbackInfoReturnable<Boolean> info) {
        LivingEntity self = (LivingEntity) (Object) this;
        ItemStack main = self.getMainHandStack();
        ItemStack selected = main.contains(DataComponentTypes.DEATH_PROTECTION) ? main : self.getOffHandStack();
        nullArena$markedProtector = GuardManager.isNullTotem(selected);
    }

    @Inject(method = "tryUseDeathProtector", at = @At("RETURN"))
    private void nullArena$afterPop(DamageSource source, CallbackInfoReturnable<Boolean> info) {
        if (info.getReturnValueZ() && nullArena$markedProtector && (Object) this instanceof ServerPlayerEntity player)
            GuardManager.popped(player);
        nullArena$markedProtector = false;
    }

    @Inject(
        method = "lookAt(Lnet/minecraft/command/argument/EntityAnchorArgumentType$EntityAnchor;Lnet/minecraft/util/math/Vec3d;)V",
        at = @At("HEAD"),
        cancellable = true,
        require = 0
    )
    private void nullArena$suppressFollowGaze(
            EntityAnchorArgumentType.EntityAnchor anchorPoint, Vec3d target, CallbackInfo ci) {
        if ((Object) this instanceof ServerPlayerEntity player && GuardManager.shouldSuppressFollowGaze(player)) {
            ci.cancel();
        }
    }

    @Inject(method = "takeKnockback(DDD)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void nullArena$blockFriendlyKnockback(double strength, double x, double z, CallbackInfo ci) {
        LivingEntity self = (LivingEntity) (Object) this;
        LivingEntity attacker = self.getAttacker();
        if (attacker != null && GuardManager.areProtectedTeammates(self, attacker)) {
            self.setAttacker(null);
            ci.cancel();
        }
    }
}
