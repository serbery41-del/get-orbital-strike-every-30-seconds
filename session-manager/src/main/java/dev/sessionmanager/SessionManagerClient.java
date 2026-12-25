package dev.sessionmanager;

import com.google.gson.JsonParser;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.authlib.minecraft.UserApiService;
import com.mojang.authlib.yggdrasil.YggdrasilAuthenticationService;
import com.mojang.realmsclient.client.RealmsClient;
import com.mojang.realmsclient.gui.RealmsDataFetcher;
import dev.sessionmanager.config.ConfigManager;
import dev.sessionmanager.config.TokenConfig;
import dev.sessionmanager.mixin.MinecraftAccessor;
import dev.sessionmanager.mixin.RealmsClientAccessor;
import dev.sessionmanager.mixin.RealmsAvailabilityAccessor;
import dev.sessionmanager.mixin.SplashManagerAccessor;
import dev.sessionmanager.net.ProfileService;
import dev.sessionmanager.ui.TokenScreen;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.User;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.social.PlayerSocialManager;
import net.minecraft.client.gui.screens.social.RemoteFriendListUpdateHandler;
import net.minecraft.client.multiplayer.ProfileKeyPairManager;
import net.minecraft.client.multiplayer.chat.report.ReportingContext;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Util;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

public final class SessionManagerClient implements ClientModInitializer {
    public static ConfigManager config;
    public static final ProfileService PROFILES = new ProfileService();
    public static String notice = "Tokens are stored unencrypted. Never share them.";
    private static final SwitchGate requests = new SwitchGate();
    private static boolean started;
    private static String activeToken;
    private static boolean expiryWarned;
    private static long nextExpiryCheck;
    public static void invalidatePending() { requests.invalidate(); }
    @Override public void onInitializeClient() {
        config = new ConfigManager(net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir());
        var category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("sessionmanager", "controls"));
        var key = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.sessionmanager.open", InputConstants.Type.KEYSYM, InputConstants.KEY_N, category));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (!started) { started = true; autoLogin(client); }
            while (key.consumeClick()) if (client.gui.screen() == null) client.setScreenAndShow(new TokenScreen(null));
            if (activeToken != null && !expiryWarned && System.currentTimeMillis() >= nextExpiryCheck) {
                nextExpiryCheck = System.currentTimeMillis() + 30_000;
                String warning = expiryWarning(activeToken);
                if (!warning.isEmpty()) { expiryWarned = true; notifyUser(client, warning); }
            }
        });
    }
    public static void notifyUser(Minecraft client, String message) {
        notice = message;
        if (client.player != null) client.player.sendSystemMessage(Component.literal("[Session] " + message));
    }
    private static void autoLogin(Minecraft client) {
        int expected = requests.snapshot();
        CompletableFuture.runAsync(() -> {
            try {
                if (!config.exists()) return;
                TokenConfig saved = config.load();
                if (saved.accessToken().isBlank()) return;
                var profile = PROFILES.verify(saved.accessToken());
                client.execute(() -> {
                    if (!requests.isCurrent(expected)) return;
                    if (!disconnected(client) || (client.gui.screen() != null && !(client.gui.screen() instanceof TitleScreen))) {
                        notifyUser(client, "Auto-login skipped; open Session Tokens and choose Apply Now.");
                        return;
                    }
                    try {
                        applyVerified(client, profile, saved.accessToken());
                        notifyUser(client, "Validated and applied " + profile.name() + ". " + expiryWarning(saved.accessToken()));
                    } catch (RuntimeException e) { notifyUser(client, "Could not apply the session; restart with your launcher."); }
                });
            } catch (Exception e) {
                String message = e instanceof ProfileService.Failure ? e.getMessage() : "Could not load saved tokens.";
                client.execute(() -> { if (requests.isCurrent(expected)) notifyUser(client, message); });
            }
        });
    }
    /** A switch is only safe while disconnected, and only the latest request can win. */
    private static boolean disconnected(Minecraft client) {
        return client.level == null && client.player == null && client.getConnection() == null;
    }
    public static void applyNow(Minecraft client, Screen screen, String token, Consumer<String> result) {
        if (!disconnected(client)) { result.accept("Leave the world or server before switching accounts."); return; }
        int expected = requests.begin();
        CompletableFuture.supplyAsync(() -> {
            try { return new Verification(PROFILES.verify(token), null); }
            catch (ProfileService.Failure e) { return new Verification(null, e.getMessage()); }
        }).thenAccept(verification -> client.execute(() -> {
            if (client.gui.screen() != screen) return;
            if (!requests.isCurrent(expected)) { result.accept("Switch cancelled because the token or request changed."); return; }
            if (!disconnected(client)) { result.accept("Leave the world or server before switching accounts."); return; }
            if (verification.error() != null) { result.accept(verification.error()); return; }
            try {
                applyVerified(client, verification.profile(), token);
                String message = "Applied " + verification.profile().name() + ". " + expiryWarning(token);
                notifyUser(client, message);
                result.accept(message);
            } catch (RuntimeException e) { result.accept("Could not apply the session; restart with your launcher."); }
        }));
    }
    private record Verification(ProfileService.Profile profile, String error) {}
    private static void applyVerified(Minecraft client, ProfileService.Profile profile, String token) {
        apply(client, profile, token);
        activeToken = token;
        expiryWarned = !expiryWarning(token).isEmpty();
        nextExpiryCheck = 0;
    }
    private static void apply(Minecraft client, ProfileService.Profile profile, String token) {
        User user = new User(profile.name(), profile.id(), token, Optional.empty(), Optional.empty());
        // Prepare all replacement services before mutating the current session.
        var auth = new YggdrasilAuthenticationService(client.getProxy());
        UserApiService api = auth.createUserApiService(token);
        var friends = auth.createFriendsService(token);
        var handler = new RemoteFriendListUpdateHandler(friends, client);
        var social = new PlayerSocialManager(client, api, friends, handler);
        var keys = ProfileKeyPairManager.create(api, user, client.gameDirectory.toPath());
        var report = ReportingContext.create(net.minecraft.client.multiplayer.chat.report.ReportEnvironment.local(), api);
        var realms = RealmsClientAccessor.sessionmanager$create(user.getSessionId(), user.getName(), client);
        var realmsData = new RealmsDataFetcher(realms);
        var accessor = (MinecraftAccessor) client;
        accessor.sessionmanager$getFriendsHandler().stop();
        accessor.sessionmanager$setUser(user);
        accessor.sessionmanager$setUserApiService(api);
        accessor.sessionmanager$setFriendsHandler(handler);
        accessor.sessionmanager$setPlayerSocialManager(social);
        accessor.sessionmanager$setProfileKeyPairManager(keys);
        accessor.sessionmanager$setReportingContext(report);
        ((SplashManagerAccessor) client.gui.splashManager()).sessionmanager$setUser(user);
        synchronized (RealmsClient.class) {
            RealmsClientAccessor.sessionmanager$setInstance(realms);
            accessor.sessionmanager$setRealmsDataFetcher(realmsData);
            RealmsAvailabilityAccessor.sessionmanager$setFuture(null);
        }
        accessor.sessionmanager$setProfileFuture(CompletableFuture.supplyAsync(() -> client.services().sessionService().fetchProfile(user.getProfileId(), true), Util.nonCriticalIoPool()));
        if (social.isFriendListEnabled()) handler.start();
    }
    /** JWT expiry is a hint only; a successful profile request is authoritative. */
    public static String expiryWarning(String token) {
        try {
            String[] parts = token.split("\\.");
            if (parts.length != 3) return "";
            var json = JsonParser.parseString(new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8)).getAsJsonObject();
            long exp = json.get("exp").getAsLong();
            if (exp <= Instant.now().plusSeconds(3600).getEpochSecond()) return "Token may expire within an hour; update it.";
        } catch (RuntimeException ignored) { }
        return "";
    }
}
