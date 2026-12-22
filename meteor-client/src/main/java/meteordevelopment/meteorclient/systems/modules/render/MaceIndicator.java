/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.systems.modules.render;

import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.friends.Friends;
import meteordevelopment.meteorclient.systems.modules.Categories;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.PlayerUtils;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;

/**
 * Highlights nearby players with color-coded boxes for Stun Slam, Density, and Breach readiness.
 */
public class MaceIndicator extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    private final Setting<Double> range = sgGeneral.add(new DoubleSetting.Builder()
        .name("range")
        .description("Maximum distance to render indicators.")
        .defaultValue(12.0)
        .min(2.0)
        .sliderRange(2.0, 32.0)
        .build()
    );

    private final Setting<Double> densityFall = sgGeneral.add(new DoubleSetting.Builder()
        .name("density-fall")
        .description("Fall distance at which targets highlight with the Density color.")
        .defaultValue(3.5)
        .min(1.5)
        .sliderRange(1.5, 20.0)
        .build()
    );

    private final Setting<Double> breachArmor = sgGeneral.add(new DoubleSetting.Builder()
        .name("breach-armor")
        .description("Armor value at which targets highlight with the Breach color.")
        .defaultValue(8.0)
        .min(0.0)
        .sliderRange(0.0, 30.0)
        .build()
    );

    private final Setting<Boolean> ignoreFriends = sgGeneral.add(new BoolSetting.Builder()
        .name("ignore-friends")
        .description("Skips friends.")
        .defaultValue(true)
        .build()
    );

    private final Setting<ShapeMode> shapeMode = sgGeneral.add(new EnumSetting.Builder<ShapeMode>()
        .name("shape-mode")
        .description("How the target box is drawn.")
        .defaultValue(ShapeMode.Lines)
        .build()
    );

    private final Setting<SettingColor> stunColor = sgGeneral.add(new ColorSetting.Builder()
        .name("stun-color")
        .description("Color when target is blocking with a shield (ready for Stun Slam).")
        .defaultValue(new SettingColor(255, 85, 55, 220))
        .build()
    );

    private final Setting<SettingColor> densityColor = sgGeneral.add(new ColorSetting.Builder()
        .name("density-color")
        .description("Color when falling high enough for a strong Density slam.")
        .defaultValue(new SettingColor(195, 95, 255, 220))
        .build()
    );

    private final Setting<SettingColor> breachColor = sgGeneral.add(new ColorSetting.Builder()
        .name("breach-color")
        .description("Color when target armor favors a Breach mace.")
        .defaultValue(new SettingColor(65, 210, 255, 220))
        .build()
    );

    public MaceIndicator() {
        super(Categories.Render, "mace-indicator", "Color-codes nearby players by Stun Slam, Density, or Breach readiness.");
    }

    @EventHandler
    private void onRender3D(Render3DEvent event) {
        if (mc.player == null || mc.level == null) return;
        boolean fallingDensity = !mc.player.onGround() && !mc.player.isFallFlying() && mc.player.fallDistance >= densityFall.get();

        for (Player player : mc.level.players()) {
            if (player.equals(mc.player) || !player.isAlive() || player.isSpectator() || player.isCreative()) continue;
            if (ignoreFriends.get() && !Friends.get().shouldAttack(player)) continue;
            if (!PlayerUtils.isWithin(player, range.get())) continue;

            SettingColor color;
            if (player.isBlocking()) {
                color = stunColor.get();
            } else if (fallingDensity) {
                color = densityColor.get();
            } else if (player.getAttributeValue(Attributes.ARMOR) >= breachArmor.get()) {
                color = breachColor.get();
            } else {
                continue;
            }

            SettingColor side = new SettingColor(color.r, color.g, color.b, Math.min(color.a, 40));
            event.renderer.box(player.getBoundingBox(), side, color, shapeMode.get(), 0);
        }
    }
}
