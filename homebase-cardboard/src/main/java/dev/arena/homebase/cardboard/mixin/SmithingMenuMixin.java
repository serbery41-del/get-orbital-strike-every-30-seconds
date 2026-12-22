package dev.arena.homebase.cardboard.mixin;

import dev.arena.homebase.cardboard.Events;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.SmithingMenu;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;

@Mixin(SmithingMenu.class)
abstract class SmithingMenuMixin {
    @Inject(method = "createResult", at = @At("TAIL"))
    private void homebase$smithing(CallbackInfo ci) {
        Events.smithing((AbstractContainerMenu) (Object) this);
    }
}
