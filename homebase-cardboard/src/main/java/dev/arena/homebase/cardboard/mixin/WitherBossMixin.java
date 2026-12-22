package dev.arena.homebase.cardboard.mixin;

import dev.arena.homebase.cardboard.Events;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;

@Mixin(WitherBoss.class)
abstract class WitherBossMixin {
    // Only a wither built from soul sand starts this way.
    @Inject(method = "makeInvulnerable", at = @At("HEAD"))
    private void homebase$built(CallbackInfo ci) {
        Events.reason((WitherBoss) (Object) this, CreatureSpawnEvent.SpawnReason.BUILD_WITHER);
    }
}
