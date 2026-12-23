/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.systems.modules.combat;

import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.friends.Friends;
import meteordevelopment.meteorclient.systems.modules.Categories;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.entity.EntityUtils;
import meteordevelopment.meteorclient.utils.entity.SortPriority;
import meteordevelopment.meteorclient.utils.entity.TargetUtils;
import meteordevelopment.meteorclient.utils.entity.fakeplayer.FakePlayerEntity;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.player.PlayerUtils;
import meteordevelopment.meteorclient.utils.player.Rotations;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.tags.ItemTags;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * Automatically disables nearby blocking shields with a hotbar axe using Silent or Legit FOV flicks.
 */
public class AutoStun extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgAim = settings.createGroup("Aim & FOV");

    private final Setting<Double> range = sgGeneral.add(new DoubleSetting.Builder()
        .name("range")
        .description("Maximum distance to stun a blocking player.")
        .defaultValue(4.0)
        .min(1.0)
        .sliderRange(1.0, 6.0)
        .build()
    );

    private final Setting<Integer> cooldown = sgGeneral.add(new IntSetting.Builder()
        .name("cooldown")
        .description("Ticks between stun attempts.")
        .defaultValue(12)
        .min(1)
        .sliderRange(1, 40)
        .build()
    );

    private final Setting<Boolean> swapBack = sgGeneral.add(new BoolSetting.Builder()
        .name("swap-back")
        .description("Swaps back to your previous hotbar slot after stunning.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> ignoreFriends = sgGeneral.add(new BoolSetting.Builder()
        .name("ignore-friends")
        .description("Never stuns friends.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> onlyVisible = sgGeneral.add(new BoolSetting.Builder()
        .name("only-visible")
        .description("Requires line of sight to the blocking target.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> pauseOnUse = sgGeneral.add(new BoolSetting.Builder()
        .name("pause-on-use")
        .description("Pauses while eating or using an item.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> antiBreak = sgGeneral.add(new BoolSetting.Builder()
        .name("anti-break")
        .description("Skips axes with low remaining durability.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Integer> minDurability = sgGeneral.add(new IntSetting.Builder()
        .name("min-durability")
        .description("Minimum remaining durability required for axes.")
        .defaultValue(10)
        .min(1)
        .sliderRange(1, 100)
        .visible(antiBreak::get)
        .build()
    );

    private final Setting<AimMode> aimMode = sgAim.add(new EnumSetting.Builder<AimMode>()
        .name("aim-mode")
        .description("Silent snaps head server-side; Legit only stuns targets inside FOV.")
        .defaultValue(AimMode.Silent)
        .build()
    );

    private final Setting<Double> fov = sgAim.add(new DoubleSetting.Builder()
        .name("fov")
        .description("Total FOV cone in degrees (360 = full circle, 90 = +/- 45 degrees).")
        .defaultValue(360.0)
        .min(5.0)
        .max(360.0)
        .sliderRange(15.0, 360.0)
        .visible(() -> aimMode.get() == AimMode.Legit)
        .build()
    );

    private final List<Entity> targets = new ArrayList<>();
    private LivingEntity activeTarget;
    private int timer;

    public AutoStun() {
        super(Categories.Combat, "auto-stun", "Automatically breaks blocking players' shields with an axe.");
    }

    @Override
    public void onActivate() {
        targets.clear();
        activeTarget = null;
        timer = 0;
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null || mc.gameMode == null) return;
        if (timer > 0) timer--;
        activeTarget = null;
        if (timer > 0 || (pauseOnUse.get() && mc.player.isUsingItem())) return;

        int axeSlot = findAxe();
        if (axeSlot == -1) return;

        targets.clear();
        TargetUtils.getList(targets, this::isValidTarget, SortPriority.LowestDistance, 1);
        if (targets.isEmpty() || !(targets.getFirst() instanceof LivingEntity target)) return;

        activeTarget = target;
        Vec3 pos = target.position().add(0, target.getBbHeight() * 0.5, 0);
        double yaw = Rotations.getYaw(pos);
        double pitch = Rotations.getPitch(pos);

        Rotations.rotate(yaw, pitch, 45, false, () -> {
            if (mc.player == null || mc.gameMode == null || !target.isAlive()) return;
            if (!InvUtils.swap(axeSlot, swapBack.get())) return;
            mc.gameMode.attack(mc.player, target);
            mc.player.swing(InteractionHand.MAIN_HAND);
            if (swapBack.get()) InvUtils.swapBack();
        });
        timer = cooldown.get();
    }

    private int findAxe() {
        if (mc.player == null) return -1;
        for (int i = 0; i < 9; i++) {
            ItemStack s = mc.player.getInventory().getItem(i);
            if (s.is(ItemTags.AXES) && (!antiBreak.get() || !s.isDamageableItem()
                || (s.getMaxDamage() - s.getDamageValue()) > minDurability.get())) {
                return i;
            }
        }
        return -1;
    }

    private boolean isValidTarget(Entity entity) {
        if (mc.player == null || !(entity instanceof Player player)) return false;
        if (player.equals(mc.player) || !player.isAlive() || player.isCreative() || player.isSpectator()) return false;
        if (!player.isBlocking()) return false;
        if (ignoreFriends.get() && !Friends.get().shouldAttack(player)) return false;
        if (player instanceof FakePlayerEntity fake && fake.noHit) return false;
        if (!PlayerUtils.isWithin(player, range.get())) return false;
        if (onlyVisible.get() && !mc.player.hasLineOfSight(player)) return false;

        if (aimMode.get() == AimMode.Legit) {
            Vec3 eye = mc.player.getEyePosition(1.0f);
            Vec3 dir = player.position().add(0, player.getBbHeight() * 0.5, 0).subtract(eye);
            if (dir.lengthSqr() > 1e-6) {
                double dot = Mth.clamp(mc.player.getViewVector(1.0f).normalize().dot(dir.normalize()), -1.0, 1.0);
                if (Math.toDegrees(Math.acos(dot)) > fov.get() * 0.5) return false;
            }
        }
        return true;
    }

    @Override
    public String getInfoString() {
        return activeTarget != null ? EntityUtils.getName(activeTarget) : null;
    }

    public enum AimMode {
        Silent,
        Legit
    }
}
