package com.voidfarlands.mixin;

import com.voidfarlands.PearlReturn;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ThrownEnderpearl.class)
public class PearlVoidMixin {
    @Inject(method="tick",at=@At("HEAD"),cancellable=true)
    private void voidfarlands$return(CallbackInfo ci) {
        if(PearlReturn.intercept((ThrownEnderpearl)(Object)this)) ci.cancel();
    }
}
