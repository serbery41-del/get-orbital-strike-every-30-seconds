/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.systems.modules.combat;

import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Categories;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.misc.Keybind;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.player.Rotations;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Items;

/**
 * Throws a Wind Charge downward on a keybind (or automatically while jumping) using a silent pitch flick.
 */
public class AutoWindCharge extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    @SuppressWarnings("unused")
    private final Setting<Keybind> keybind = sgGeneral.add(new KeybindSetting.Builder()
        .name("launch-key")
        .description("Press to silently flick down and launch yourself with a Wind Charge.")
        .action(this::requestLaunch)
        .build()
    );

    private final Setting<Double> pitch = sgGeneral.add(new DoubleSetting.Builder()
        .name("pitch")
        .description("Downward pitch angle used when throwing the Wind Charge (90 = straight down).")
        .defaultValue(90.0)
        .min(45.0)
        .max(90.0)
        .sliderRange(60.0, 90.0)
        .build()
    );

    private final Setting<Integer> cooldown = sgGeneral.add(new IntSetting.Builder()
        .name("cooldown")
        .description("Ticks between Wind Charge launches.")
        .defaultValue(15)
        .min(5)
        .sliderRange(5, 60)
        .build()
    );

    private final Setting<Boolean> silent = sgGeneral.add(new BoolSetting.Builder()
        .name("silent")
        .description("Flicks your head down server-side without snapping your real camera.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> swapBack = sgGeneral.add(new BoolSetting.Builder()
        .name("swap-back")
        .description("Swaps back to your previous hotbar slot after throwing.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> onlyGround = sgGeneral.add(new BoolSetting.Builder()
        .name("only-ground")
        .description("Only triggers while standing on the ground.")
        .defaultValue(false)
        .build()
    );

    private int timer;
    private boolean queued;

    public AutoWindCharge() {
        super(Categories.Combat, "auto-wind-charge", "Launches you with a Wind Charge using a configurable silent pitch flick.");
    }

    @Override
    public void onActivate() {
        timer = 0;
        queued = false;
    }

    public void requestLaunch() {
        if (!isActive() || timer > 0) return;
        queued = true;
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.gameMode == null) return;
        if (timer > 0) timer--;
        if (!queued || timer > 0) return;
        if (onlyGround.get() && !mc.player.onGround()) {
            queued = false;
            return;
        }

        FindItemResult wind = InvUtils.findInHotbar(Items.WIND_CHARGE);
        if (!wind.found()) {
            queued = false;
            return;
        }

        queued = false;
        timer = cooldown.get();
        double throwPitch = pitch.get();

        if (silent.get()) {
            Rotations.rotate(mc.player.getYRot(), throwPitch, 55, false, () -> throwCharge(wind.slot()));
        } else {
            mc.player.setXRot((float) throwPitch);
            throwCharge(wind.slot());
        }
    }

    private void throwCharge(int slot) {
        if (mc.player == null || mc.gameMode == null) return;
        if (!InvUtils.swap(slot, swapBack.get())) return;
        mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND);
        mc.player.swing(InteractionHand.MAIN_HAND);
        if (swapBack.get()) InvUtils.swapBack();
    }

    @Override
    public String getInfoString() {
        return timer > 0 ? timer + "t" : null;
    }
}
