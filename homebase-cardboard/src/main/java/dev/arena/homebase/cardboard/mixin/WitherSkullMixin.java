package dev.arena.homebase.cardboard.mixin;

import dev.arena.homebase.cardboard.Events;
import net.minecraft.world.entity.projectile.hurtingprojectile.WitherSkull;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(WitherSkull.class)
abstract class WitherSkullMixin {
    @ModifyConstant(method = "onHit", constant = @Constant(floatValue = 1.0F))
    private float homebase$prime(float radius) {
        return Events.prime((WitherSkull) (Object) this, radius);
    }
}
