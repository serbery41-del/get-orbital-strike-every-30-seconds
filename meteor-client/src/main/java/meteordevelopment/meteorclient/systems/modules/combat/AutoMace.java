/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.systems.modules.combat;

import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.mixininterface.IServerboundMovePlayerPacket;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.friends.Friends;
import meteordevelopment.meteorclient.systems.modules.Categories;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.Utils;
import meteordevelopment.meteorclient.utils.entity.EntityUtils;
import meteordevelopment.meteorclient.utils.entity.SortPriority;
import meteordevelopment.meteorclient.utils.entity.TargetUtils;
import meteordevelopment.meteorclient.utils.entity.fakeplayer.FakePlayerEntity;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.player.PlayerUtils;
import meteordevelopment.meteorclient.utils.player.Rotations;
import meteordevelopment.meteorclient.utils.player.SwingMode;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.AgeableMob;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.MaceItem;
import net.minecraft.world.item.enchantment.Enchantments;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Automatically swaps to the best mace (Density / Breach / Wind Burst), optionally stuns blocking
 * shields with an axe, optionally launches with a wind charge, and smashes nearby targets.
 */
public class AutoMace extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgTargeting = settings.createGroup("Targeting");
    private final SettingGroup sgEnchants = settings.createGroup("Enchant Priority");
    private final SettingGroup sgExtras = settings.createGroup("Extras");
    private final SettingGroup sgRender = settings.createGroup("Render");

    // General

    private final Setting<SmashMode> mode = sgGeneral.add(new EnumSetting.Builder<SmashMode>()
        .name("mode")
        .description("Vanilla attacks during real falls; Packet spoofs vertical offset on ground; Both combines them.")
        .defaultValue(SmashMode.Vanilla)
        .build()
    );

    private final Setting<Double> minFall = sgGeneral.add(new DoubleSetting.Builder()
        .name("min-fall-distance")
        .description("Minimum fall distance before performing a vanilla smash attack.")
        .defaultValue(1.5)
        .min(1.5)
        .sliderRange(1.5, 20.0)
        .visible(() -> mode.get() != SmashMode.Packet)
        .build()
    );

    private final Setting<Double> extraHeight = sgGeneral.add(new DoubleSetting.Builder()
        .name("packet-extra-height")
        .description("Extra height spoofed in Packet/Both mode when attacking from the ground.")
        .defaultValue(0.0)
        .min(0.0)
        .sliderRange(0.0, 50.0)
        .visible(() -> mode.get() != SmashMode.Vanilla)
        .build()
    );

    private final Setting<Integer> attackDelay = sgGeneral.add(new IntSetting.Builder()
        .name("attack-delay")
        .description("Minimum ticks between smash attempts.")
        .defaultValue(2)
        .min(0)
        .sliderRange(0, 20)
        .build()
    );

    private final Setting<Boolean> rotate = sgGeneral.add(new BoolSetting.Builder()
        .name("rotate")
        .description("Rotates toward the target before attacking.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> swapBack = sgGeneral.add(new BoolSetting.Builder()
        .name("swap-back")
        .description("Swaps back to your previous hotbar slot after hitting.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> antiBreak = sgGeneral.add(new BoolSetting.Builder()
        .name("anti-break")
        .description("Skips maces and axes that are close to breaking.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Integer> minDurability = sgGeneral.add(new IntSetting.Builder()
        .name("min-durability")
        .description("Minimum remaining durability required when anti-break is on.")
        .defaultValue(10)
        .min(1)
        .sliderRange(1, 100)
        .visible(antiBreak::get)
        .build()
    );

    private final Setting<Boolean> pauseOnUse = sgGeneral.add(new BoolSetting.Builder()
        .name("pause-on-use")
        .description("Pauses while eating, drinking, or otherwise using an item.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> onlyWhenHoldingMace = sgGeneral.add(new BoolSetting.Builder()
        .name("only-holding-mace")
        .description("Only triggers when a mace is already selected in your main hand.")
        .defaultValue(false)
        .build()
    );

    // Targeting

    private final Setting<Set<EntityType<?>>> entities = sgTargeting.add(new EntityTypeListSetting.Builder()
        .name("entities")
        .description("Entities to target.")
        .onlyAttackable()
        .defaultValue(EntityTypes.PLAYER)
        .build()
    );

    private final Setting<Double> range = sgTargeting.add(new DoubleSetting.Builder()
        .name("range")
        .description("Maximum distance to attack a target.")
        .defaultValue(4.5)
        .min(1.0)
        .sliderRange(1.0, 6.0)
        .build()
    );

    private final Setting<SortPriority> priority = sgTargeting.add(new EnumSetting.Builder<SortPriority>()
        .name("priority")
        .description("How to pick between multiple valid targets.")
        .defaultValue(SortPriority.ClosestDistance)
        .build()
    );

    private final Setting<Boolean> ignoreFriends = sgTargeting.add(new BoolSetting.Builder()
        .name("ignore-friends")
        .description("Never targets players on your friends list.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> ignoreBabies = sgTargeting.add(new BoolSetting.Builder()
        .name("ignore-babies")
        .description("Ignores baby mobs.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> ignoreNamed = sgTargeting.add(new BoolSetting.Builder()
        .name("ignore-named")
        .description("Ignores nametagged mobs.")
        .defaultValue(false)
        .build()
    );

    // Enchant priority

    private final Setting<Boolean> preferDensity = sgEnchants.add(new BoolSetting.Builder()
        .name("prefer-density")
        .description("Favors Density maces when falling.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> preferBreach = sgEnchants.add(new BoolSetting.Builder()
        .name("prefer-breach")
        .description("Favors Breach maces against armored targets.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> preferWindBurst = sgEnchants.add(new BoolSetting.Builder()
        .name("prefer-wind-burst")
        .description("Adds priority to Wind Burst maces during aerial falls to chain smashes.")
        .defaultValue(false)
        .build()
    );

    // Extras

    private final Setting<Boolean> autoAxeStun = sgExtras.add(new BoolSetting.Builder()
        .name("auto-axe-stun")
        .description("Strikes a blocking target with a hotbar axe first to disable their shield.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> autoWindCharge = sgExtras.add(new BoolSetting.Builder()
        .name("auto-wind-charge")
        .description("Throws a Wind Charge downward when grounded near a target to launch for a smash.")
        .defaultValue(false)
        .build()
    );

    private final Setting<Double> windChargeRange = sgExtras.add(new DoubleSetting.Builder()
        .name("wind-charge-range")
        .description("Maximum distance to a target before launching with a Wind Charge.")
        .defaultValue(6.0)
        .min(1.5)
        .sliderRange(1.5, 10.0)
        .visible(autoWindCharge::get)
        .build()
    );

    private final Setting<Integer> windChargeCooldown = sgExtras.add(new IntSetting.Builder()
        .name("wind-charge-cooldown")
        .description("Ticks between automatic Wind Charge launches.")
        .defaultValue(30)
        .min(5)
        .sliderRange(5, 100)
        .visible(autoWindCharge::get)
        .build()
    );

    // Render

    private final Setting<Boolean> render = sgRender.add(new BoolSetting.Builder()
        .name("render")
        .description("Highlights the active target.")
        .defaultValue(true)
        .build()
    );

    private final Setting<ShapeMode> shapeMode = sgRender.add(new EnumSetting.Builder<ShapeMode>()
        .name("shape-mode")
        .description("How the target highlight box is drawn.")
        .defaultValue(ShapeMode.Both)
        .visible(render::get)
        .build()
    );

    private final Setting<SettingColor> sideColor = sgRender.add(new ColorSetting.Builder()
        .name("side-color")
        .description("Side color of the target highlight box.")
        .defaultValue(new SettingColor(180, 70, 255, 45))
        .visible(render::get)
        .build()
    );

    private final Setting<SettingColor> lineColor = sgRender.add(new ColorSetting.Builder()
        .name("line-color")
        .description("Outline color of the target highlight box.")
        .defaultValue(new SettingColor(200, 120, 255, 220))
        .visible(render::get)
        .build()
    );

    private final List<Entity> targets = new ArrayList<>();
    private LivingEntity activeTarget;
    private int attackTimer;
    private int windTimer;

    public AutoMace() {
        super(Categories.Combat, "auto-mace", "Automatically selects the best mace, breaks shields, and performs smash attacks.");
    }

    @Override
    public void onActivate() {
        targets.clear();
        activeTarget = null;
        attackTimer = 0;
        windTimer = 0;
    }

    @Override
    public void onDeactivate() {
        targets.clear();
        activeTarget = null;
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null || mc.gameMode == null) return;
        if (attackTimer > 0) attackTimer--;
        if (windTimer > 0) windTimer--;

        activeTarget = null;
        if (pauseOnUse.get() && mc.player.isUsingItem()) return;
        if (onlyWhenHoldingMace.get() && !(mc.player.getMainHandItem().getItem() instanceof MaceItem)) return;

        // Pick target within attack range (or wind charge range when auto-launch is enabled).
        double searchRange = autoWindCharge.get() ? Math.max(range.get(), windChargeRange.get()) : range.get();
        targets.clear();
        TargetUtils.getList(targets, e -> isValidTarget(e, searchRange), priority.get(), 1);
        if (targets.isEmpty() || !(targets.getFirst() instanceof LivingEntity target)) return;

        activeTarget = target;
        boolean inMelee = PlayerUtils.isWithin(target, range.get());
        boolean isFalling = mc.player.fallDistance >= minFall.get() && !mc.player.isFallFlying() && !mc.player.onGround();

        // Optional Wind Charge launch when on the ground near a target.
        if (autoWindCharge.get() && mc.player.onGround() && !mc.player.isFallFlying() && windTimer <= 0
            && PlayerUtils.isWithin(target, windChargeRange.get()) && findBestMaceSlot(target, true) != -1) {
            FindItemResult wind = InvUtils.findInHotbar(Items.WIND_CHARGE);
            if (wind.found()) {
                windTimer = windChargeCooldown.get();
                launchWindCharge(wind.slot());
                return;
            }
        }

        if (!inMelee || attackTimer > 0) return;

        boolean canVanilla = mode.get() != SmashMode.Packet && isFalling;
        boolean canPacket = mode.get() != SmashMode.Vanilla && mc.player.onGround() && !mc.player.isFallFlying();
        if (!canVanilla && !canPacket) return;

        int maceSlot = findBestMaceSlot(target, canVanilla);
        if (maceSlot == -1) return;

        // If target is blocking with a shield, stun with an axe first.
        if (autoAxeStun.get() && target.isBlocking()) {
            int axeSlot = findUsableAxeSlot();
            if (axeSlot != -1) {
                executeAttack(target, axeSlot, false);
                attackTimer = Math.max(1, attackDelay.get());
                return;
            }
        }

        executeAttack(target, maceSlot, canPacket);
        attackTimer = attackDelay.get();
    }

    private void launchWindCharge(int slot) {
        if (mc.player == null || mc.gameMode == null) return;
        Rotations.rotate(mc.player.getYRot(), 90.0, 40, () -> {
            if (mc.player == null || mc.gameMode == null) return;
            InvUtils.swap(slot, swapBack.get());
            mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND);
            if (swapBack.get()) InvUtils.swapBack();
        });
    }

    private void executeAttack(LivingEntity target, int slot, boolean packetSpoof) {
        Runnable hit = () -> {
            if (mc.player == null || mc.gameMode == null || !target.isAlive()) return;
            boolean swapped = InvUtils.swap(slot, swapBack.get());
            if (!swapped && mc.player.getInventory().getSelectedSlot() != slot) return;

            if (packetSpoof && mc.player.onGround() && !mc.player.isFallFlying()) {
                sendHeightPacket(0);
                sendHeightPacket(1.501 + extraHeight.get());
                sendHeightPacket(0);
            }

            mc.gameMode.attack(mc.player, target);
            SwingMode.Both.attackSwing(InteractionHand.MAIN_HAND);
            if (swapBack.get()) InvUtils.swapBack();
        };

        if (rotate.get()) {
            Rotations.rotate(Rotations.getYaw(target), Rotations.getPitch(target), 35, hit);
        } else {
            hit.run();
        }
    }

    private void sendHeightPacket(double offset) {
        if (mc.player == null || mc.player.connection == null) return;
        ServerboundMovePlayerPacket packet = new ServerboundMovePlayerPacket.Pos(
            mc.player.getX(), mc.player.getY() + offset, mc.player.getZ(), false, false
        );
        ((IServerboundMovePlayerPacket) packet).meteor$setTag(1337);
        mc.player.connection.send(packet);
    }

    private int findBestMaceSlot(LivingEntity target, boolean falling) {
        if (mc.player == null) return -1;
        int bestSlot = -1;
        double bestScore = Double.NEGATIVE_INFINITY;
        double armor = target.getAttributeValue(Attributes.ARMOR);

        for (int i = 0; i < 9; i++) {
            ItemStack stack = mc.player.getInventory().getItem(i);
            if (!(stack.getItem() instanceof MaceItem) || !isUsable(stack)) continue;

            double score = 10.0;
            if (preferDensity.get() && falling) {
                int density = Utils.getEnchantmentLevel(stack, Enchantments.DENSITY);
                if (density > 0) score += 50.0 + density * mc.player.fallDistance * 2.0;
            }
            if (preferBreach.get() && armor > 0) {
                int breach = Utils.getEnchantmentLevel(stack, Enchantments.BREACH);
                if (breach > 0) score += breach * armor * 1.25;
            }
            if (preferWindBurst.get() && falling) {
                int windBurst = Utils.getEnchantmentLevel(stack, Enchantments.WIND_BURST);
                if (windBurst > 0) score += windBurst * 18.0;
            }

            if (score > bestScore) {
                bestScore = score;
                bestSlot = i;
            }
        }

        return bestSlot;
    }

    private int findUsableAxeSlot() {
        if (mc.player == null) return -1;
        for (int i = 0; i < 9; i++) {
            ItemStack stack = mc.player.getInventory().getItem(i);
            if (stack.is(ItemTags.AXES) && isUsable(stack)) return i;
        }
        return -1;
    }

    private boolean isUsable(ItemStack stack) {
        return !antiBreak.get() || !stack.isDamageableItem() || (stack.getMaxDamage() - stack.getDamageValue()) > minDurability.get();
    }

    private boolean isValidTarget(Entity entity, double maxRange) {
        if (mc.player == null || !(entity instanceof LivingEntity living)) return false;
        if (entity.equals(mc.player) || entity.equals(mc.getCameraEntity())) return false;
        if (!living.isAlive() || living.getHealth() <= 0) return false;
        if (!entities.get().contains(entity.getType())) return false;
        if (!PlayerUtils.isWithin(entity, maxRange)) return false;
        if (ignoreBabies.get() && entity instanceof AgeableMob mob && mob.isBaby()) return false;
        if (ignoreNamed.get() && entity.hasCustomName()) return false;

        if (entity instanceof Player player) {
            if (player.isCreative() || player.isSpectator()) return false;
            if (ignoreFriends.get() && !Friends.get().shouldAttack(player)) return false;
            if (player instanceof FakePlayerEntity fake && fake.noHit) return false;
        }
        return true;
    }

    @EventHandler
    private void onRender3D(Render3DEvent event) {
        if (!render.get() || activeTarget == null || !activeTarget.isAlive()) return;
        event.renderer.box(activeTarget.getBoundingBox(), sideColor.get(), lineColor.get(), shapeMode.get(), 0);
    }

    @Override
    public String getInfoString() {
        if (activeTarget == null) return null;
        return EntityUtils.getName(activeTarget);
    }

    public enum SmashMode {
        Vanilla,
        Packet,
        Both
    }
}
