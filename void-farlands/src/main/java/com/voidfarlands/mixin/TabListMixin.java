package com.voidfarlands.mixin;

import com.voidfarlands.VoidFarlands;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket.*;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import java.util.*;

/** Only changes vanilla UPDATE_LISTED. Keeps profiles/entity tracking/chat signatures intact. */
@Mixin(ClientboundPlayerInfoUpdatePacket.class)
public class TabListMixin {
    @Shadow @Final @Mutable private List<Entry> entries;
    @Inject(method="<init>(Ljava/util/EnumSet;Ljava/util/Collection;)V",at=@At("RETURN"))
    private void voidfarlands$hide(EnumSet<Action> actions,Collection<ServerPlayer> players,CallbackInfo ci) {
        voidfarlands$apply(players);
    }
    @Inject(method="<init>(Lnet/minecraft/network/protocol/game/ClientboundPlayerInfoUpdatePacket$Action;Lnet/minecraft/server/level/ServerPlayer;)V",at=@At("RETURN"))
    private void voidfarlands$hideSingle(Action action,ServerPlayer player,CallbackInfo ci) {
        voidfarlands$apply(List.of(player));
    }
    @Unique
    private void voidfarlands$apply(Collection<ServerPlayer> players) {
        if (VoidFarlands.CONFIG==null || !VoidFarlands.CONFIG.hideInvisibleFromTab) return;
        Set<UUID> hidden=new HashSet<>();
        for(ServerPlayer p:players) if(p.isInvisible()) hidden.add(p.getUUID());
        if(hidden.isEmpty()) return;
        entries=entries.stream().map(e -> hidden.contains(e.profileId()) ? new Entry(e.profileId(),e.profile(),false,e.latency(),e.gameMode(),e.displayName(),e.showHat(),e.listOrder(),e.chatSession()) : e).toList();
    }
}
