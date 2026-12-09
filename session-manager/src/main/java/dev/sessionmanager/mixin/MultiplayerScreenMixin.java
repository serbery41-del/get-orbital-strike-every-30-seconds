package dev.sessionmanager.mixin;

import dev.sessionmanager.ui.TokenScreen;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(JoinMultiplayerScreen.class)
public abstract class MultiplayerScreenMixin extends Screen {
    protected MultiplayerScreenMixin(Component title) { super(title); }
    @Inject(method = "init", at = @At("TAIL"))
    private void sessionmanager$addButton(CallbackInfo info) {
        addRenderableWidget(Button.builder(Component.literal("Session Tokens"), b ->
            minecraft.setScreenAndShow(new TokenScreen(this))).bounds(width - 110, 5, 105, 20).build());
    }
}
