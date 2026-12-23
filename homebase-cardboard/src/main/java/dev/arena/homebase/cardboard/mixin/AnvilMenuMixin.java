package dev.arena.homebase.cardboard.mixin;

import dev.arena.homebase.cardboard.Events;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.AnvilMenu;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;

@Mixin(AnvilMenu.class)
abstract class AnvilMenuMixin {
    @Shadow public abstract void createResult();

    @Inject(method = "createResult", at = @At("TAIL"))
    private void homebase$anvil(CallbackInfo ci) {
        if (Events.anvil((AbstractContainerMenu) (Object) this)) createResult();
    }

    @ModifyConstant(method = "createResult", constant = @Constant(intValue = 40))
    private int homebase$limit(int vanilla) {
        return Events.maxRepairCost((AbstractContainerMenu) (Object) this, vanilla);
    }
}
