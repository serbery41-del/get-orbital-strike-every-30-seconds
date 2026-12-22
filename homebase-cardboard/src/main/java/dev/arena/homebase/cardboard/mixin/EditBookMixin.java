package dev.arena.homebase.cardboard.mixin;

import dev.arena.homebase.cardboard.Events;
import java.util.List;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.FilteredText;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;

@Mixin(ServerGamePacketListenerImpl.class)
abstract class EditBookMixin {
    @Shadow public ServerPlayer player;

    @Inject(method = "updateBookContents", at = @At("HEAD"), cancellable = true)
    private void homebase$edit(List<FilteredText> pages, int slot, CallbackInfo ci) {
        if (Events.bookCancelled(player, slot, pages.stream().map(FilteredText::raw).toList(), false)) ci.cancel();
    }

    @Inject(method = "signBook", at = @At("HEAD"), cancellable = true)
    private void homebase$sign(FilteredText title, List<FilteredText> pages, int slot, CallbackInfo ci) {
        if (Events.bookCancelled(player, slot, pages.stream().map(FilteredText::raw).toList(), true)) ci.cancel();
    }
}
