package dev.sessionmanager.mixin;

import com.mojang.authlib.minecraft.UserApiService;
import com.mojang.realmsclient.gui.RealmsDataFetcher;
import com.mojang.authlib.yggdrasil.ProfileResult;
import net.minecraft.client.Minecraft;
import net.minecraft.client.User;
import net.minecraft.client.gui.screens.social.PlayerSocialManager;
import net.minecraft.client.gui.screens.social.RemoteFriendListUpdateHandler;
import net.minecraft.client.multiplayer.ProfileKeyPairManager;
import net.minecraft.client.multiplayer.chat.report.ReportingContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;
import java.util.concurrent.CompletableFuture;

@Mixin(Minecraft.class)
public interface MinecraftAccessor {
    @Mutable @Accessor("user") void sessionmanager$setUser(User user);
    @Mutable @Accessor("userApiService") void sessionmanager$setUserApiService(UserApiService service);
    @Mutable @Accessor("profileFuture") void sessionmanager$setProfileFuture(CompletableFuture<ProfileResult> profile);
    @Mutable @Accessor("profileKeyPairManager") void sessionmanager$setProfileKeyPairManager(ProfileKeyPairManager keys);
    @Mutable @Accessor("reportingContext") void sessionmanager$setReportingContext(ReportingContext context);
    @Mutable @Accessor("realmsDataFetcher") void sessionmanager$setRealmsDataFetcher(RealmsDataFetcher fetcher);
    @Mutable @Accessor("playerSocialManager") void sessionmanager$setPlayerSocialManager(PlayerSocialManager manager);
    @Accessor("remoteFriendListUpdateHandler") RemoteFriendListUpdateHandler sessionmanager$getFriendsHandler();
    @Mutable @Accessor("remoteFriendListUpdateHandler") void sessionmanager$setFriendsHandler(RemoteFriendListUpdateHandler handler);
}
