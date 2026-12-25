package dev.silenttweaks.mixin;

import dev.silenttweaks.Config;
import dev.silenttweaks.SilentTweaks;
import net.minecraft.world.entity.item.ItemEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Shortens the vanilla 6000-tick (300 s) dropped-item despawn lifetime to the configured value.
 * Infinite-materials items (e.g. from /give Infinity) are left alone.
 */
@Mixin(ItemEntity.class)
public abstract class ItemDespawnMixin {
    @Inject(method = "tick", at = @At("HEAD"))
    private void silenttweaks$fastDespawn(CallbackInfo ci) {
        Config cfg = SilentTweaks.CONFIG;
        if (cfg == null || !cfg.itemDespawnEnabled) return;
        ItemEntity self = (ItemEntity) (Object) this;
        if (self.hasInfiniteMaterials()) return;
        int limit = cfg.itemDespawnTicks;
        if (SilentTweaks.governorActive) {
            limit = (int) (limit * cfg.governorClearAgeFactor);
        }
        if (self.tickCount >= limit) self.discard();
    }
}
