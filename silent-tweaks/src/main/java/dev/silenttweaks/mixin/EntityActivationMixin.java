package dev.silenttweaks.mixin;

import dev.silenttweaks.Config;
import dev.silenttweaks.SilentTweaks;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Entity activation ranges: mobs (monsters, animals, ambient) farther than the configured range
 * from every player only tick every Nth tick (N raised further while the MSPT governor is active).
 * Vehicles/passengers and anything near a player always tick normally.
 */
@Mixin(ServerLevel.class)
public abstract class EntityActivationMixin {
    @Inject(method = "tickNonPassenger", at = @At("HEAD"), cancellable = true)
    private void silenttweaks$activation(Entity entity, CallbackInfo ci) {
        Config cfg = SilentTweaks.CONFIG;
        if (cfg == null || !cfg.entityActivation) return;
        if (!(entity instanceof Mob)) return;
        if (entity.isPassenger() || !entity.getPassengers().isEmpty()) return;

        ServerLevel level = (ServerLevel) (Object) this;
        double rangeSq = cfg.activationRangeBlocks * cfg.activationRangeBlocks;
        boolean nearPlayer = false;
        for (ServerPlayer player : level.players()) {
            if (player.distanceToSqr(entity) <= rangeSq) {
                nearPlayer = true;
                break;
            }
        }
        if (nearPlayer) return;

        int interval = cfg.activationInterval;
        if (SilentTweaks.governorActive) {
            interval = Math.max(interval, cfg.governorActivationIntervalBoost);
        }
        if (interval <= 1) return;

        int mix = level.getServer().getTickCount() + entity.getId();
        if (Math.floorMod(mix, interval) != 0) ci.cancel();
    }
}
