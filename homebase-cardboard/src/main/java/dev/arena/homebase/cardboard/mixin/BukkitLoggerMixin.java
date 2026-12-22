package dev.arena.homebase.cardboard.mixin;

import java.util.logging.LogRecord;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Cardboard's plugin logger drops stack traces, which makes every plugin error impossible to report. */
@Pseudo
@Mixin(targets = "org.cardboardpowered.BukkitLogger", remap = false)
public abstract class BukkitLoggerMixin {
    @Inject(method = "log(Ljava/util/logging/LogRecord;)V", at = @At("TAIL"), remap = false)
    private void homebase$trace(LogRecord record, CallbackInfo ci) {
        if (record.getThrown() != null) record.getThrown().printStackTrace();
    }
}
