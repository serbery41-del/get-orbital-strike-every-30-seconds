package dev.sessionmanager.mixin;

import com.mojang.realmsclient.RealmsAvailability;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;
import java.util.concurrent.CompletableFuture;

@Mixin(RealmsAvailability.class)
public interface RealmsAvailabilityAccessor {
    @Mutable @Accessor("future")
    static void sessionmanager$setFuture(CompletableFuture<RealmsAvailability.Result> future) {
        throw new AssertionError("Mixin not applied");
    }
}
