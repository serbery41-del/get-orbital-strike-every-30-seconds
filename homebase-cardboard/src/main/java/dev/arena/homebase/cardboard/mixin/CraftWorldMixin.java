package dev.arena.homebase.cardboard.mixin;

import dev.arena.homebase.cardboard.Events;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Chunk tickets and force loading are empty stubs in Cardboard; bots and cannons need them. */
@Pseudo
@Mixin(targets = "org.cardboardpowered.impl.world.CraftWorld", remap = false)
public abstract class CraftWorldMixin {
    @Inject(method = "addPluginChunkTicket(IILorg/bukkit/plugin/Plugin;)Z", at = @At("HEAD"), cancellable = true, remap = false)
    private void homebase$ticket(int x, int z, @Coerce Object plugin, CallbackInfoReturnable<Boolean> ci) {
        ci.setReturnValue(Events.ticket(this, x, z, plugin, true));
    }

    @Inject(method = "removePluginChunkTicket(IILorg/bukkit/plugin/Plugin;)Z", at = @At("HEAD"), cancellable = true, remap = false, require = 0)
    private void homebase$untick(int x, int z, @Coerce Object plugin, CallbackInfoReturnable<Boolean> ci) {
        ci.setReturnValue(Events.ticket(this, x, z, plugin, false));
    }

    // Cardboard hands Minecraft a null filter here, which crashes every nearby-entity search without one.
    @Inject(method = "getNearbyEntities(Lorg/bukkit/util/BoundingBox;Ljava/util/function/Predicate;)Ljava/util/Collection;",
        at = @At("HEAD"), cancellable = true, remap = false)
    private void homebase$nearby(@Coerce Object box, java.util.function.Predicate<Object> filter, CallbackInfoReturnable<java.util.Collection<Object>> ci) {
        ci.setReturnValue(Events.nearby(this, box, filter));
    }

    @Inject(method = "setChunkForceLoaded(IIZ)V", at = @At("HEAD"), cancellable = true, remap = false)
    private void homebase$force(int x, int z, boolean on, CallbackInfo ci) {
        Events.force(this, x, z, on);
        ci.cancel();
    }

    @Inject(method = "spawnParticle(Lorg/bukkit/Particle;DDDIDDDDLjava/lang/Object;Z)V", at = @At("HEAD"), cancellable = true, remap = false)
    private void homebase$particle(@Coerce Object particle, double x, double y, double z, int count,
                                   double ox, double oy, double oz, double extra, Object data, boolean force, CallbackInfo ci) {
        Events.spawnParticle(this, (org.bukkit.Particle) particle, x, y, z, count, ox, oy, oz, extra, data, force);
        ci.cancel();
    }
}
