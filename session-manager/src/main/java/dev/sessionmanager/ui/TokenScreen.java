package dev.sessionmanager.ui;

import dev.sessionmanager.SessionManagerClient;
import dev.sessionmanager.config.TokenConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import java.util.concurrent.CompletableFuture;

public final class TokenScreen extends Screen {
    private final Screen parent;
    private EditBox access, refresh;
    private String accessValue = "", refreshValue = "";
    private String status = SessionManagerClient.notice;
    private boolean busy;
    public TokenScreen(Screen parent) { super(Component.literal("Session Token Manager")); this.parent = parent; }
    @Override protected void init() {
        int x = width / 2 - 150, y = Math.max(20, height / 2 - 110);
        access = new EditBox(font, x, y + 28, 300, 20, Component.literal("Access Token"));
        refresh = new EditBox(font, x, y + 65, 300, 20, Component.literal("Refresh Token"));
        access.setMaxLength(32767); refresh.setMaxLength(32767);
        access.setValue(accessValue); refresh.setValue(refreshValue);
        access.setResponder(value -> { accessValue = value; SessionManagerClient.invalidatePending(); });
        refresh.setResponder(value -> { refreshValue = value; SessionManagerClient.invalidatePending(); });
        addRenderableWidget(access); addRenderableWidget(refresh);
        addRenderableWidget(Button.builder(Component.literal("Save"), b -> run(() -> {
            SessionManagerClient.config.save(current()); SessionManagerClient.invalidatePending();
            status = "Saved. Select Apply Now to switch accounts.";
        })).bounds(x, y + 92, 98, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Load"), b -> run(() -> {
            populate(SessionManagerClient.config.load()); status = "Loaded saved tokens.";
        })).bounds(x + 101, y + 92, 98, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Clear"), b -> run(() -> {
            SessionManagerClient.config.clear(); SessionManagerClient.invalidatePending(); populate(new TokenConfig("", ""));
            status = "Saved config deleted. Export copies are not deleted.";
        })).bounds(x + 202, y + 92, 98, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Test Connection"), b -> test()).bounds(x, y + 116, 98, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Export JSON"), b -> run(() -> {
            SessionManagerClient.config.exportFile(current()); status = "Exported to mods-config/session_export.json";
        })).bounds(x + 101, y + 116, 98, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Import JSON"), b -> run(() -> {
            populate(SessionManagerClient.config.importFile()); status = "Imported. Save to use on next start.";
        })).bounds(x + 202, y + 116, 98, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Apply Now"), b -> applyNow()).bounds(x, y + 140, 148, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Done"), b -> onClose()).bounds(x + 152, y + 140, 148, 20).build());
    }
    private TokenConfig current() { return new TokenConfig(access.getValue(), refresh.getValue()); }
    private void populate(TokenConfig config) { access.setValue(config.accessToken()); refresh.setValue(config.refreshToken()); SessionManagerClient.invalidatePending(); }
    private interface Operation { void run() throws Exception; }
    private void run(Operation operation) {
        try { operation.run(); } catch (Exception e) { status = "Operation failed. Check file and permissions."; }
    }
    private void test() {
        if (busy) return;
        String token = access.getValue().trim();
        busy = true; status = "Checking Minecraft Services...";
        CompletableFuture.supplyAsync(() -> {
            try { return "Valid profile: " + SessionManagerClient.PROFILES.verify(token).name() + ". " + SessionManagerClient.expiryWarning(token); }
            catch (Exception e) { return e.getMessage() == null ? "Verification failed." : e.getMessage(); }
        }).thenAccept(result -> Minecraft.getInstance().execute(() -> {
            busy = false;
            if (!accessValue.trim().equals(token)) { status = "Token changed; test it again."; return; }
            status = result; SessionManagerClient.notifyUser(Minecraft.getInstance(), result);
        }));
    }
    private void applyNow() {
        if (busy) return;
        busy = true; status = "Checking and applying account...";
        SessionManagerClient.applyNow(minecraft, this, access.getValue().trim(), message -> {
            busy = false; status = message;
        });
    }
    @Override public void onClose() {
        SessionManagerClient.invalidatePending();
        minecraft.setScreenAndShow(parent);
    }
    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        int x = width / 2 - 150, y = Math.max(20, height / 2 - 110);
        graphics.text(font, title, x, y, 0xFFFFFFFF, true);
        graphics.text(font, Component.literal("Access Token (Minecraft)"), x, y + 17, 0xFFFFFFFF, true);
        graphics.text(font, Component.literal("Refresh Token (optional, not used)"), x, y + 54, 0xFFFFFFFF, true);
        graphics.text(font, Component.literal(status), x, y + 166, 0xFFFFCC66, true);
        graphics.text(font, Component.literal("Tokens visible and unencrypted; keep private."), x, y + 178, 0xFFFFCC66, true);
    }
}
