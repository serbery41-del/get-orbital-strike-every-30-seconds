package com.nullarena.mixin;

import com.nullarena.GuardManager;
import net.minecraft.command.argument.EntityAnchorArgumentType;
import net.minecraft.entity.Entity;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Catch direct position snaps from VexBot follow goals while allowing vanilla portal transit and teammate protection. */
@Mixin(Entity.class)
abstract class GuardEntityPositionMixin {
    @Unique private boolean nullArena$portalTickActive;

    @Inject(method = "tickPortalTeleportation()V", at = @At("HEAD"), require = 0)
    private void nullArena$enterVanillaPortal(CallbackInfo ci) {
        if ((Object) this instanceof ServerPlayerEntity) {
            nullArena$portalTickActive = true;
            GuardManager.beginAuthorizedTeleport();
        }
    }

    @Inject(method = "tickPortalTeleportation()V", at = @At("RETURN"), require = 0)
    private void nullArena$exitVanillaPortal(CallbackInfo ci) {
        if (nullArena$portalTickActive) {
            nullArena$portalTickActive = false;
            GuardManager.endAuthorizedTeleport();
        }
    }

    @Inject(method = "isInSameTeam(Lnet/minecraft/entity/Entity;)Z", at = @At("HEAD"), cancellable = true, require = 0)
    private void nullArena$protectNullTeammates(Entity other, CallbackInfoReturnable<Boolean> cir) {
        if (GuardManager.areProtectedTeammates((Entity) (Object) this, other)) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "setPos(DDD)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void nullArena$guardSetRawPos(double x, double y, double z, CallbackInfo ci) {
        if ((Object) this instanceof ServerPlayerEntity player
                && player.age >= 1
                && GuardManager.shouldBlockTeleport(player, player.getEntityWorld(), x, y, z)) {
            ci.cancel();
        }
    }

    @Inject(method = "setPosition(DDD)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void nullArena$guardSetPos(double x, double y, double z, CallbackInfo ci) {
        if ((Object) this instanceof ServerPlayerEntity player
                && player.age >= 1
                && GuardManager.shouldBlockTeleport(player, player.getEntityWorld(), x, y, z)) {
            ci.cancel();
        }
    }

    @Inject(method = "refreshPositionAndAngles(DDDFF)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void nullArena$guardRefreshPos(double x, double y, double z, float yaw, float pitch, CallbackInfo ci) {
        if ((Object) this instanceof ServerPlayerEntity player
                && player.age >= 1
                && GuardManager.shouldBlockTeleport(player, player.getEntityWorld(), x, y, z)) {
            ci.cancel();
        }
    }

    @Inject(method = "refreshPositionAfterTeleport(DDD)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void nullArena$guardRefreshAfterTp(double x, double y, double z, CallbackInfo ci) {
        if ((Object) this instanceof ServerPlayerEntity player
                && player.age >= 1
                && GuardManager.shouldBlockTeleport(player, player.getEntityWorld(), x, y, z)) {
            ci.cancel();
        }
    }

    @Inject(method = "updatePosition(DDD)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void nullArena$guardUpdatePos(double x, double y, double z, CallbackInfo ci) {
        if ((Object) this instanceof ServerPlayerEntity player
                && player.age >= 1
                && GuardManager.shouldBlockTeleport(player, player.getEntityWorld(), x, y, z)) {
            ci.cancel();
        }
    }

    @Inject(method = "updatePositionAndAngles(DDDFF)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void nullArena$guardUpdatePosAndAngles(double x, double y, double z, float yaw, float pitch, CallbackInfo ci) {
        if ((Object) this instanceof ServerPlayerEntity player
                && player.age >= 1
                && GuardManager.shouldBlockTeleport(player, player.getEntityWorld(), x, y, z)) {
            ci.cancel();
        }
    }

    @Inject(
        method = "lookAt(Lnet/minecraft/command/argument/EntityAnchorArgumentType$EntityAnchor;Lnet/minecraft/util/math/Vec3d;)V",
        at = @At("HEAD"),
        cancellable = true,
        require = 0
    )
    private void nullArena$suppressEntityFollowGaze(
            EntityAnchorArgumentType.EntityAnchor anchorPoint, Vec3d target, CallbackInfo ci) {
        if ((Object) this instanceof ServerPlayerEntity player && GuardManager.shouldSuppressFollowGaze(player)) {
            ci.cancel();
        }
    }
}
