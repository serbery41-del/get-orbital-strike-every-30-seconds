package com.nullarena.mixin;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import net.minecraft.network.packet.s2c.play.PlayerListS2CPacket;
import net.minecraft.server.network.ServerPlayerEntity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Keep player profiles for rendering and chat, but mark everyone unlisted in the Tab overlay. */
@Mixin(PlayerListS2CPacket.class)
abstract class HideTabEntriesMixin {
    @Shadow @Final @Mutable private List<PlayerListS2CPacket.Entry> entries;
    @Inject(method = "<init>(Ljava/util/EnumSet;Ljava/util/Collection;)V", at = @At("TAIL"))
    private void nullArena$hideBatch(EnumSet<PlayerListS2CPacket.Action> actions, Collection<ServerPlayerEntity> players, CallbackInfo ci) {
        if (actions.contains(PlayerListS2CPacket.Action.UPDATE_LISTED)) nullArena$hide();
    }
    @Inject(method = "<init>(Lnet/minecraft/network/packet/s2c/play/PlayerListS2CPacket$Action;Lnet/minecraft/server/network/ServerPlayerEntity;)V", at = @At("TAIL"))
    private void nullArena$hideSingle(PlayerListS2CPacket.Action action, ServerPlayerEntity player, CallbackInfo ci) {
        if (action == PlayerListS2CPacket.Action.UPDATE_LISTED) nullArena$hide();
    }
    private void nullArena$hide() {
        List<PlayerListS2CPacket.Entry> hidden = new ArrayList<>(entries.size());
        for (var entry : entries) hidden.add(new PlayerListS2CPacket.Entry(entry.profileId(), entry.profile(), false,
            entry.latency(), entry.gameMode(), entry.displayName(), entry.showHat(), entry.listOrder(), entry.chatSession()));
        entries = hidden;
    }
}
