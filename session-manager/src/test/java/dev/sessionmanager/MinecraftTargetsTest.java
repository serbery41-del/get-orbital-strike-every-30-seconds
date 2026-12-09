package dev.sessionmanager;

import net.minecraft.client.Minecraft;
import net.minecraft.client.User;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Detect Minecraft field/method changes which compilation of an accessor cannot catch. */
class MinecraftTargetsTest {
    @Test void minecraftMixinFieldsExistWithExpectedTypes() throws Exception {
        assertEquals(User.class, Minecraft.class.getDeclaredField("user").getType());
        assertEquals("com.mojang.authlib.minecraft.UserApiService", Minecraft.class.getDeclaredField("userApiService").getType().getName());
        assertEquals("java.util.concurrent.CompletableFuture", Minecraft.class.getDeclaredField("profileFuture").getType().getName());
        assertEquals("net.minecraft.client.gui.screens.social.PlayerSocialManager", Minecraft.class.getDeclaredField("playerSocialManager").getType().getName());
        assertEquals("net.minecraft.client.gui.screens.social.RemoteFriendListUpdateHandler", Minecraft.class.getDeclaredField("remoteFriendListUpdateHandler").getType().getName());
        assertEquals("net.minecraft.client.multiplayer.ProfileKeyPairManager", Minecraft.class.getDeclaredField("profileKeyPairManager").getType().getName());
        assertEquals("net.minecraft.client.multiplayer.chat.report.ReportingContext", Minecraft.class.getDeclaredField("reportingContext").getType().getName());
        assertEquals("com.mojang.realmsclient.gui.RealmsDataFetcher", Minecraft.class.getDeclaredField("realmsDataFetcher").getType().getName());
        assertNotNull(net.minecraft.client.resources.SplashManager.class.getDeclaredField("user"));
        assertNotNull(com.mojang.realmsclient.RealmsAvailability.class.getDeclaredField("future"));
        assertNotNull(com.mojang.realmsclient.client.RealmsClient.class.getDeclaredField("realmsClientInstance"));
        assertNotNull(com.mojang.realmsclient.client.RealmsClient.class.getDeclaredConstructor(String.class, String.class, Minecraft.class));
        assertNotNull(JoinMultiplayerScreen.class.getDeclaredMethod("init"));
    }
}
