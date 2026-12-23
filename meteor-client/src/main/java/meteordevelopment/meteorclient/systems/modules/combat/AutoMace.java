/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.systems.modules.combat;

import meteordevelopment.meteorclient.events.entity.player.AttackEntityEvent;
import meteordevelopment.meteorclient.events.entity.player.DoAttackEvent;
import meteordevelopment.meteorclient.events.packets.PacketEvent;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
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
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.player.PlayerUtils;
import meteordevelopment.meteorclient.utils.player.Rotations;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.orbit.EventHandler;
import meteordevelopment.orbit.EventPriority;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.tags.ItemTags;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.AgeableMob;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.MaceItem;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Configurable Breach/Density mace swapper and smash module with Silent/Legit FOV aiming and Stun Slams.
 */
public class AutoMace extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgEnchants = settings.createGroup("Breach & Density");
    private final SettingGroup sgAim = settings.createGroup("Aim & FOV");
    private final SettingGroup sgStealth = settings.createGroup("Stealth / Anti-Cheat");
    private final SettingGroup sgAccuracy = settings.createGroup("Accuracy");
    private final SettingGroup sgStun = settings.createGroup("Stun Slam");
    private final SettingGroup sgTargeting = settings.createGroup("Targeting");
    private final SettingGroup sgRender = settings.createGroup("Render");

    // General

    private final Setting<Boolean> autoAttack = sgGeneral.add(new BoolSetting.Builder()
        .name("auto-attack")
        .description("Automatically flicks, swaps to your Breach/Density mace, and attacks as soon as a target enters range.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> instantOnRange = sgGeneral.add(new BoolSetting.Builder()
        .name("instant-on-range")
        .description("Sends a raw silent rotation packet on the exact tick a target enters range. Leave OFF for smoother tick-synced rotations.")
        .defaultValue(false)
        .visible(autoAttack::get)
        .build()
    );

    private final Setting<SwapMode> swapMode = sgGeneral.add(new EnumSetting.Builder<SwapMode>()
        .name("swap-mode")
        .description("Which mace enchantments are eligible when swapping (Breach and Density only).")
        .defaultValue(SwapMode.Smart)
        .build()
    );

    private final Setting<Boolean> onlyOnFall = sgGeneral.add(new BoolSetting.Builder()
        .name("only-on-fall")
        .description("Only auto-attack while falling at least min-fall-distance.")
        .defaultValue(false)
        .build()
    );

    private final Setting<Double> minFall = sgGeneral.add(new DoubleSetting.Builder()
        .name("min-fall-distance")
        .description("Minimum fall distance counted as a falling smash.")
        .defaultValue(1.5)
        .min(0.0)
        .sliderRange(0.0, 25.0)
        .build()
    );

    private final Setting<Integer> attackDelay = sgGeneral.add(new IntSetting.Builder()
        .name("attack-delay")
        .description("Minimum ticks between smash attacks.")
        .defaultValue(5)
        .min(0)
        .sliderRange(0, 20)
        .build()
    );

    private final Setting<Boolean> respectCooldown = sgGeneral.add(new BoolSetting.Builder()
        .name("respect-attack-cooldown")
        .description("Waits for your mace attack cooldown bar before hitting on the ground so hits deal full damage instead of 1-heart spam.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Double> minCooldown = sgGeneral.add(new DoubleSetting.Builder()
        .name("min-cooldown")
        .description("Minimum attack cooldown charge (0.1 - 1.0) required before attacking on the ground.")
        .defaultValue(0.95)
        .min(0.1)
        .max(1.0)
        .sliderRange(0.1, 1.0)
        .visible(respectCooldown::get)
        .build()
    );

    private final Setting<Boolean> ignoreCooldownOnSmash = sgGeneral.add(new BoolSetting.Builder()
        .name("ignore-cooldown-on-smash")
        .description("Allows falling Density smashes (>= min-fall-distance) to fire immediately without waiting for the cooldown bar.")
        .defaultValue(true)
        .visible(respectCooldown::get)
        .build()
    );

    private final Setting<Boolean> waitForSmashFall = sgGeneral.add(new BoolSetting.Builder()
        .name("wait-for-smash-fall")
        .description("While airborne, waits until you have fallen at least min-fall-distance before attacking so you never waste a jump on a 1-heart slap.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> respectHurtTime = sgGeneral.add(new BoolSetting.Builder()
        .name("respect-hurt-time")
        .description("On the ground, skips targets still in hurt invulnerability frames so charged Breach hits never get wasted.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> preSwapGround = sgGeneral.add(new BoolSetting.Builder()
        .name("pre-swap-ground")
        .description("Swaps to your Breach mace first when fighting on the ground so it charges cleanly instead of resetting cooldown to 0 on hit.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> swapBack = sgGeneral.add(new BoolSetting.Builder()
        .name("swap-back")
        .description("Swaps back to your previous hotbar slot after attacking.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Integer> swapBackDelay = sgGeneral.add(new IntSetting.Builder()
        .name("swap-back-delay")
        .description("Ticks to wait before swapping back (0 swaps back immediately).")
        .defaultValue(2)
        .min(0)
        .sliderRange(0, 10)
        .visible(swapBack::get)
        .build()
    );

    private final Setting<Boolean> swing = sgGeneral.add(new BoolSetting.Builder()
        .name("swing")
        .description("Swings your main hand on attack.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> pauseOnUse = sgGeneral.add(new BoolSetting.Builder()
        .name("pause-on-use")
        .description("Pauses while eating, drinking, or using an item.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> onlyHoldingMace = sgGeneral.add(new BoolSetting.Builder()
        .name("only-holding-mace")
        .description("Only triggers when already holding a mace.")
        .defaultValue(false)
        .build()
    );

    private final Setting<Boolean> antiBreak = sgGeneral.add(new BoolSetting.Builder()
        .name("anti-break")
        .description("Skips maces and axes with low remaining durability.")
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

    // Breach & Density

    private final Setting<Double> densityMinFall = sgEnchants.add(new DoubleSetting.Builder()
        .name("density-min-fall")
        .description("Fall distance required before Density receives bonus score.")
        .defaultValue(1.5)
        .min(0.0)
        .sliderRange(0.0, 25.0)
        .build()
    );

    private final Setting<Double> densityFallWeight = sgEnchants.add(new DoubleSetting.Builder()
        .name("density-fall-weight")
        .description("Score added per block of fall distance per Density level.")
        .defaultValue(2.5)
        .min(0.1)
        .sliderRange(0.1, 15.0)
        .build()
    );

    private final Setting<Double> densityBaseBonus = sgEnchants.add(new DoubleSetting.Builder()
        .name("density-base-bonus")
        .description("Flat bonus added to Density maces when falling at least density-min-fall.")
        .defaultValue(35.0)
        .min(0.0)
        .sliderRange(0.0, 200.0)
        .build()
    );

    private final Setting<Boolean> densityRequireEnchant = sgEnchants.add(new BoolSetting.Builder()
        .name("density-require-enchant")
        .description("In DensityOnly mode, refuses maces without Density.")
        .defaultValue(true)
        .visible(() -> swapMode.get() == SwapMode.DensityOnly)
        .build()
    );

    private final Setting<Double> breachArmorThreshold = sgEnchants.add(new DoubleSetting.Builder()
        .name("breach-armor-threshold")
        .description("Target armor value required before Breach receives its flat bonus.")
        .defaultValue(8.0)
        .min(0.0)
        .sliderRange(0.0, 30.0)
        .build()
    );

    private final Setting<Double> breachArmorWeight = sgEnchants.add(new DoubleSetting.Builder()
        .name("breach-armor-weight")
        .description("Score added per armor point per Breach level.")
        .defaultValue(1.75)
        .min(0.1)
        .sliderRange(0.1, 15.0)
        .build()
    );

    private final Setting<Double> breachBaseBonus = sgEnchants.add(new DoubleSetting.Builder()
        .name("breach-base-bonus")
        .description("Flat bonus added to Breach maces when target armor meets threshold.")
        .defaultValue(25.0)
        .min(0.0)
        .sliderRange(0.0, 200.0)
        .build()
    );

    private final Setting<Boolean> strictGroundBreachAirDensity = sgEnchants.add(new BoolSetting.Builder()
        .name("strict-ground-breach-air-density")
        .description("In Smart mode, strictly uses Breach maces ONLY on the ground and Density maces ONLY in the air.")
        .defaultValue(true)
        .visible(() -> swapMode.get() == SwapMode.Smart)
        .build()
    );

    private final Setting<Double> breachOverrideFall = sgEnchants.add(new DoubleSetting.Builder()
        .name("breach-override-fall")
        .description("In Smart mode (when strict mode is off), prefers Breach over Density against armored targets below this fall distance.")
        .defaultValue(4.0)
        .min(0.0)
        .sliderRange(0.0, 25.0)
        .visible(() -> swapMode.get() == SwapMode.Smart && !strictGroundBreachAirDensity.get())
        .build()
    );

    private final Setting<Boolean> breachOnGround = sgEnchants.add(new BoolSetting.Builder()
        .name("breach-on-ground")
        .description("Allows swapping to Breach maces while standing on the ground.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> breachRequireEnchant = sgEnchants.add(new BoolSetting.Builder()
        .name("breach-require-enchant")
        .description("In BreachOnly mode, refuses maces without Breach.")
        .defaultValue(true)
        .visible(() -> swapMode.get() == SwapMode.BreachOnly)
        .build()
    );

    private final Setting<Boolean> ignoreUnenchanted = sgEnchants.add(new BoolSetting.Builder()
        .name("ignore-unenchanted")
        .description("Skips maces that have neither Breach nor Density.")
        .defaultValue(false)
        .build()
    );

    private final Setting<Boolean> swapOnManualAttack = sgEnchants.add(new BoolSetting.Builder()
        .name("swap-on-manual-attack")
        .description("Also swaps to the best Breach/Density mace on manual left-click attacks.")
        .defaultValue(true)
        .build()
    );

    // Aim & FOV

    private final Setting<AimMode> aimMode = sgAim.add(new EnumSetting.Builder<AimMode>()
        .name("aim-mode")
        .description("Legit moves smoothly inside your FOV with mouse-GCD steps; Silent rotates server-side only.")
        .defaultValue(AimMode.Legit)
        .build()
    );

    private final Setting<Boolean> silentUseFov = sgAim.add(new BoolSetting.Builder()
        .name("silent-use-fov")
        .description("Restricts Silent flicks to the FOV setting instead of snapping 360 degrees.")
        .defaultValue(true)
        .visible(() -> aimMode.get() == AimMode.Silent)
        .build()
    );

    private final Setting<Double> fov = sgAim.add(new DoubleSetting.Builder()
        .name("fov")
        .description("Total FOV cone in degrees (360 = full circle around you, 120 = +/- 60 degrees from your crosshair).")
        .defaultValue(120.0)
        .min(1.0)
        .max(360.0)
        .sliderRange(10.0, 360.0)
        .visible(() -> aimMode.get() == AimMode.Legit || silentUseFov.get())
        .build()
    );

    private final Setting<Boolean> legitMoveCamera = sgAim.add(new BoolSetting.Builder()
        .name("legit-move-camera")
        .description("Smoothly moves your real camera toward targets inside FOV in Legit mode.")
        .defaultValue(true)
        .visible(() -> aimMode.get() == AimMode.Legit)
        .build()
    );

    private final Setting<Double> legitTurnSpeed = sgAim.add(new DoubleSetting.Builder()
        .name("legit-turn-speed")
        .description("Maximum degrees per tick your camera turns toward a target in Legit mode.")
        .defaultValue(28.0)
        .min(1.0)
        .max(180.0)
        .sliderRange(5.0, 180.0)
        .visible(() -> aimMode.get() == AimMode.Legit && legitMoveCamera.get())
        .build()
    );

    private final Setting<Double> legitHitFov = sgAim.add(new DoubleSetting.Builder()
        .name("legit-hit-fov")
        .description("Angle tolerance in degrees before attacking in Legit mode with camera movement.")
        .defaultValue(14.0)
        .min(1.0)
        .max(90.0)
        .sliderRange(2.0, 45.0)
        .visible(() -> aimMode.get() == AimMode.Legit && legitMoveCamera.get())
        .build()
    );

    private final Setting<AimPart> aimPoint = sgAim.add(new EnumSetting.Builder<AimPart>()
        .name("aim-point")
        .description("Player body part to target. NearestPart picks whichever part (head, chest, torso, waist, legs) is closest to your eyes.")
        .defaultValue(AimPart.NearestPart)
        .build()
    );

    private final Setting<Boolean> predictMovement = sgAim.add(new BoolSetting.Builder()
        .name("predict-movement")
        .description("Leads the aim slightly using the target's velocity.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Double> predictFactor = sgAim.add(new DoubleSetting.Builder()
        .name("predict-factor")
        .description("Multiplier for velocity prediction.")
        .defaultValue(0.85)
        .min(0.0)
        .sliderRange(0.0, 3.0)
        .visible(predictMovement::get)
        .build()
    );

    private final Setting<Integer> rotationPriority = sgAim.add(new IntSetting.Builder()
        .name("rotation-priority")
        .description("Priority passed to Meteor's rotation manager.")
        .defaultValue(50)
        .min(0)
        .max(100)
        .sliderRange(0, 100)
        .build()
    );

    // Stealth / Anti-Cheat

    private final Setting<Boolean> gcdMouseFix = sgStealth.add(new BoolSetting.Builder()
        .name("gcd-mouse-fix")
        .description("Snaps rotation steps to your real Minecraft mouse sensitivity GCD so aim deltas match genuine mouse input.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> humanAimJitter = sgStealth.add(new BoolSetting.Builder()
        .name("human-aim-jitter")
        .description("Adds tiny natural angle jitter around the targeted body part instead of robotic pixel-exact lock.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Double> jitterStrength = sgStealth.add(new DoubleSetting.Builder()
        .name("jitter-strength")
        .description("Maximum subtle aim jitter in degrees.")
        .defaultValue(0.35)
        .min(0.05)
        .max(3.0)
        .sliderRange(0.05, 2.0)
        .visible(humanAimJitter::get)
        .build()
    );

    private final Setting<Boolean> randomDelayJitter = sgStealth.add(new BoolSetting.Builder()
        .name("random-delay-jitter")
        .description("Adds small random tick variation between attacks so timing is not a flat constant rhythm.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Integer> extraRandomDelay = sgStealth.add(new IntSetting.Builder()
        .name("extra-random-delay")
        .description("Maximum extra random ticks added to attack-delay.")
        .defaultValue(2)
        .min(1)
        .max(8)
        .sliderRange(1, 6)
        .visible(randomDelayJitter::get)
        .build()
    );

    private final Setting<Boolean> strictPacketOrder = sgStealth.add(new BoolSetting.Builder()
        .name("strict-packet-order")
        .description("Eliminates Grim Post/PacketOrderO/PacketOrderE/Simulation flags by never sending raw look packets, never attacking inside post-movement callbacks, and keeping slot swaps and attacks on separate ticks.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> requireServerRaycast = sgStealth.add(new BoolSetting.Builder()
        .name("require-server-raycast")
        .description("Only attacks when the rotation ALREADY sent to the server raycasts onto the target's unexpanded hitbox (fixes Grim Hitboxes flags).")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> kbSafeRotations = sgStealth.add(new BoolSetting.Builder()
        .name("kb-safe-rotations")
        .description("Avoids silent yaw divergence and attacking on the exact knockback impulse tick (hurtTime >= 9) to prevent Grim AntiKB/Simulation offsets.")
        .defaultValue(true)
        .build()
    );

    // Accuracy

    private final Setting<Double> accuracy = sgAccuracy.add(new DoubleSetting.Builder()
        .name("accuracy")
        .description("Target hit accuracy percentage. Lower values miss proportionally so gameplay feels more human.")
        .defaultValue(94.0)
        .min(0.0)
        .max(100.0)
        .sliderRange(0.0, 100.0)
        .build()
    );

    private final Setting<Boolean> closestHitboxLock = sgAccuracy.add(new BoolSetting.Builder()
        .name("closest-hitbox-lock")
        .description("When aim-point is ClosestPoint, clamps tightly inside the nearest face of the target's hitbox.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> noMissOnClick = sgAccuracy.add(new BoolSetting.Builder()
        .name("no-miss-on-click")
        .description("When you left-click air near a target in range, snaps onto the target (respecting accuracy % and FOV).")
        .defaultValue(false)
        .build()
    );

    private final Setting<Boolean> missSwing = sgAccuracy.add(new BoolSetting.Builder()
        .name("miss-swing")
        .description("Performs a slightly off-target swing on missed accuracy rolls so misses look natural.")
        .defaultValue(true)
        .visible(() -> accuracy.get() < 100.0)
        .build()
    );

    // Stun Slam

    private final Setting<Boolean> stunSlam = sgStun.add(new BoolSetting.Builder()
        .name("stun-slam")
        .description("Hits blocking targets with a hotbar axe to break their shield, then follows up cleanly with a mace slam.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Integer> stunDelay = sgStun.add(new IntSetting.Builder()
        .name("stun-delay")
        .description("Ticks to wait after the axe stun before the follow-up mace slam (2+ avoids same-tick double-attack flags and ensures the shield breaks first).")
        .defaultValue(2)
        .min(0)
        .sliderRange(0, 10)
        .visible(stunSlam::get)
        .build()
    );

    private final Setting<Boolean> stunWaitShieldDrop = sgStun.add(new BoolSetting.Builder()
        .name("stun-wait-shield-drop")
        .description("Waits until the target's shield actually drops after the axe hit before firing the follow-up mace slam.")
        .defaultValue(true)
        .visible(stunSlam::get)
        .build()
    );

    private final Setting<Boolean> stunPreSwapMace = sgStun.add(new BoolSetting.Builder()
        .name("stun-pre-swap-mace")
        .description("Swaps from the axe to the follow-up mace during stun-delay so the slam connects immediately when ready.")
        .defaultValue(true)
        .visible(stunSlam::get)
        .build()
    );

    private final Setting<Boolean> stunDisableCooldown = sgStun.add(new BoolSetting.Builder()
        .name("stun-disable-cooldown")
        .description("Tracks recently stunned targets (~4.75s) so AutoMace never wastes another axe swap while their shield is already disabled.")
        .defaultValue(true)
        .visible(stunSlam::get)
        .build()
    );

    private final Setting<Double> stunMinFall = sgStun.add(new DoubleSetting.Builder()
        .name("stun-min-fall")
        .description("Minimum fall distance before starting a stun slam (0 allows grounded stuns).")
        .defaultValue(0.0)
        .min(0.0)
        .sliderRange(0.0, 20.0)
        .visible(stunSlam::get)
        .build()
    );

    private final Setting<Boolean> stunOnlyFalling = sgStun.add(new BoolSetting.Builder()
        .name("stun-only-falling")
        .description("Only initiates stun slams while airborne and falling.")
        .defaultValue(false)
        .visible(stunSlam::get)
        .build()
    );

    private final Setting<Boolean> stunPreferBreachAfter = sgStun.add(new BoolSetting.Builder()
        .name("stun-prefer-breach-after")
        .description("Forces Breach priority on the follow-up slam immediately after stunning a shield.")
        .defaultValue(false)
        .visible(stunSlam::get)
        .build()
    );

    private final Setting<Boolean> stunRequireAxe = sgStun.add(new BoolSetting.Builder()
        .name("stun-require-axe")
        .description("Holds the smash against blocking targets if no usable axe is in the hotbar.")
        .defaultValue(false)
        .visible(stunSlam::get)
        .build()
    );

    private final Setting<Boolean> stunSwapBack = sgStun.add(new BoolSetting.Builder()
        .name("stun-swap-back")
        .description("Swaps back to your previous slot between the axe stun and the follow-up mace slam.")
        .defaultValue(false)
        .visible(stunSlam::get)
        .build()
    );

    private final Setting<Integer> stunMaxComboTicks = sgStun.add(new IntSetting.Builder()
        .name("stun-max-combo-ticks")
        .description("Maximum ticks to keep waiting for a follow-up slam after stunning a target.")
        .defaultValue(12)
        .min(2)
        .sliderRange(2, 40)
        .visible(stunSlam::get)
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
        .description("Maximum reach distance to attack targets (2.95 stays safely inside vanilla 3.0 survival reach).")
        .defaultValue(2.95)
        .min(1.0)
        .sliderRange(1.0, 6.0)
        .build()
    );

    private final Setting<Boolean> hitboxRange = sgTargeting.add(new BoolSetting.Builder()
        .name("hitbox-range")
        .description("Measures reach from your eyes to the closest point on the target's hitbox (much better for diving slams).")
        .defaultValue(true)
        .build()
    );

    private final Setting<SortPriority> priority = sgTargeting.add(new EnumSetting.Builder<SortPriority>()
        .name("priority")
        .description("How to choose between valid targets.")
        .defaultValue(SortPriority.LowestDistance)
        .build()
    );

    private final Setting<Boolean> onlyVisible = sgTargeting.add(new BoolSetting.Builder()
        .name("only-visible")
        .description("Only targets entities you have line of sight to.")
        .defaultValue(true)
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

    // Render

    private final Setting<Boolean> render = sgRender.add(new BoolSetting.Builder()
        .name("render")
        .description("Draws a highlight box around the active target.")
        .defaultValue(true)
        .build()
    );

    private final Setting<ShapeMode> shapeMode = sgRender.add(new EnumSetting.Builder<ShapeMode>()
        .name("shape-mode")
        .description("How the target box is drawn.")
        .defaultValue(ShapeMode.Both)
        .visible(render::get)
        .build()
    );

    private final Setting<SettingColor> sideColor = sgRender.add(new ColorSetting.Builder()
        .name("side-color")
        .description("Side color of the target box.")
        .defaultValue(new SettingColor(165, 85, 255, 45))
        .visible(render::get)
        .build()
    );

    private final Setting<SettingColor> lineColor = sgRender.add(new ColorSetting.Builder()
        .name("line-color")
        .description("Outline color of the target box.")
        .defaultValue(new SettingColor(200, 125, 255, 220))
        .visible(render::get)
        .build()
    );

    private final Setting<SettingColor> stunLineColor = sgRender.add(new ColorSetting.Builder()
        .name("stun-line-color")
        .description("Outline color while primed to execute a stun slam follow-up.")
        .defaultValue(new SettingColor(255, 95, 55, 240))
        .visible(render::get)
        .build()
    );

    private final List<Entity> targets = new ArrayList<>();
    private LivingEntity activeTarget;
    private String lastModeLabel;

    private int attackTimer;
    private int pendingSwapBackSlot = -1;
    private int swapBackTimer;

    private int pendingStunTargetId = -1;
    private int stunWaitTicks;
    private int stunTimeoutTicks;
    private boolean stunForceBreach;
    private long tickCounter;
    private final Map<Integer, Long> stunDisabledUntilTick = new HashMap<>();

    private float serverYaw;
    private float serverPitch;
    private boolean hasServerRotation;
    private boolean swappedSlotThisTick;
    private boolean attackedThisTick;
    private int queuedPreTickSwapSlot = -1;
    private boolean queuedPreTickSwapBack;

    public AutoMace() {
        super(Categories.Combat, "auto-mace", "Breach/Density mace swapper with GCD-smoothed Legit/Silent aiming, NearestPart targeting, and Stun Slams.");
    }

    @Override
    public void onActivate() {
        resetState();
        if (mc.player != null) {
            serverYaw = mc.player.getYRot();
            serverPitch = mc.player.getXRot();
            hasServerRotation = true;
        }
    }

    @Override
    public void onDeactivate() {
        restorePendingSwap();
        resetState();
    }

    private void resetState() {
        targets.clear();
        activeTarget = null;
        lastModeLabel = null;
        attackTimer = 0;
        pendingSwapBackSlot = -1;
        swapBackTimer = 0;
        stunDisabledUntilTick.clear();
        tickCounter = 0;
        hasServerRotation = false;
        swappedSlotThisTick = false;
        attackedThisTick = false;
        queuedPreTickSwapSlot = -1;
        queuedPreTickSwapBack = false;
        clearPendingStun();
    }

    @EventHandler
    private void onPacketSent(PacketEvent.Sent event) {
        if (event.packet instanceof ServerboundMovePlayerPacket packet) {
            serverYaw = packet.getYRot(serverYaw);
            serverPitch = packet.getXRot(serverPitch);
            hasServerRotation = true;
        }
    }

    private boolean isServerRayHitting(LivingEntity target) {
        if (mc.player == null) return false;
        float yaw = hasServerRotation ? serverYaw : mc.player.getYRot();
        float pitch = hasServerRotation ? serverPitch : mc.player.getXRot();
        double yawRad = Math.toRadians(yaw);
        double pitchRad = Math.toRadians(pitch);
        Vec3 dir = new Vec3(-Math.sin(yawRad) * Math.cos(pitchRad), -Math.sin(pitchRad), Math.cos(yawRad) * Math.cos(pitchRad));
        Vec3 eye = mc.player.getEyePosition(1.0f);
        Vec3 end = eye.add(dir.scale(range.get()));
        return target.getBoundingBox().clip(eye, end).isPresent();
    }

    private boolean isShieldDisabled(LivingEntity target) {
        if (!stunDisableCooldown.get()) return false;
        Long until = stunDisabledUntilTick.get(target.getId());
        if (until == null) return false;
        if (tickCounter >= until) {
            stunDisabledUntilTick.remove(target.getId());
            return false;
        }
        return true;
    }

    private void markShieldDisabled(LivingEntity target) {
        // Vanilla axe shield disable lasts 100 ticks (5s); track 95 ticks to stay safely in sync.
        stunDisabledUntilTick.put(target.getId(), tickCounter + 95L);
    }

    private int nextAttackDelay() {
        int base = attackDelay.get();
        if (!randomDelayJitter.get()) return base;
        return base + ThreadLocalRandom.current().nextInt(extraRandomDelay.get() + 1);
    }

    private void clearPendingStun() {
        pendingStunTargetId = -1;
        stunWaitTicks = 0;
        stunTimeoutTicks = 0;
        stunForceBreach = false;
    }

    private void restorePendingSwap() {
        if (mc.player != null && pendingSwapBackSlot >= 0 && pendingSwapBackSlot < 9) {
            InvUtils.swap(pendingSwapBackSlot, false);
        }
        pendingSwapBackSlot = -1;
        swapBackTimer = 0;
    }

    private void scheduleOrSwapSlot(int slot, boolean doSwapBack) {
        if (strictPacketOrder.get()) {
            queuedPreTickSwapSlot = slot;
            queuedPreTickSwapBack = doSwapBack;
        } else {
            prepareSwapSlot(slot, doSwapBack);
        }
    }

    @EventHandler
    private void onAttack(AttackEntityEvent event) {
        if (!swapOnManualAttack.get() || mc.player == null || !(event.entity instanceof LivingEntity living)) return;
        if (pauseOnUse.get() && mc.player.isUsingItem()) return;
        if (onlyHoldingMace.get() && !(mc.player.getMainHandItem().getItem() instanceof MaceItem)) return;

        boolean isFalling = isPlayerFalling(minFall.get());
        if (onlyOnFall.get() && !isFalling) return;

        if (stunSlam.get() && living.isBlocking() && !isShieldDisabled(living)) {
            int axeSlot = findUsableAxeSlot();
            if (axeSlot != -1) {
                scheduleOrSwapSlot(axeSlot, stunSwapBack.get());
                markShieldDisabled(living);
                pendingStunTargetId = living.getId();
                stunWaitTicks = stunDelay.get();
                stunTimeoutTicks = stunMaxComboTicks.get();
                stunForceBreach = stunPreferBreachAfter.get();
                lastModeLabel = "STUN";
                return;
            }
            if (stunRequireAxe.get()) return;
        }

        boolean onGround = mc.player.onGround();
        if (onGround && !breachOnGround.get()) return;
        MacePick pick = findBestMace(living, !onGround, false);
        if (pick.slot != -1) {
            scheduleOrSwapSlot(pick.slot, swapBack.get() && !(onGround && preSwapGround.get()));
            lastModeLabel = pick.label;
        }
    }

    @EventHandler(priority = EventPriority.MEDIUM)
    private void onDoAttack(DoAttackEvent event) {
        if (!noMissOnClick.get() || mc.player == null || mc.level == null || mc.gameMode == null) return;
        if (pauseOnUse.get() && mc.player.isUsingItem()) return;
        if (onlyHoldingMace.get() && !(mc.player.getMainHandItem().getItem() instanceof MaceItem)) return;
        if (mc.hitResult != null && (mc.hitResult.getType() == HitResult.Type.ENTITY || mc.hitResult.getType() == HitResult.Type.BLOCK)) {
            return;
        }

        targets.clear();
        TargetUtils.getList(targets, this::isValidTarget, priority.get(), 1);
        if (targets.isEmpty() || !(targets.getFirst() instanceof LivingEntity target)) return;

        boolean onGround = mc.player.onGround();
        boolean isFalling = isPlayerFalling(minFall.get());
        if (onlyOnFall.get() && !isFalling) return;
        if (!onGround && waitForSmashFall.get() && !isFalling && !mc.player.isFallFlying()) {
            // Wait until fallDistance >= minFall so a jump attack isn't wasted as a 1-heart slap.
            return;
        }

        if (stunSlam.get() && target.isBlocking() && !isShieldDisabled(target)) {
            int axeSlot = findUsableAxeSlot();
            if (axeSlot != -1) {
                if (!rollAccuracy()) {
                    lastModeLabel = "MISS";
                    attackTimer = nextAttackDelay();
                    return;
                }
                int slotBeforeStun = mc.player.getInventory().getSelectedSlot();
                if (tryAimAndAttack(target, axeSlot, stunSwapBack.get(), "STUN")) {
                    if (swapBack.get() && pendingSwapBackSlot == -1) {
                        pendingSwapBackSlot = slotBeforeStun;
                    }
                    markShieldDisabled(target);
                    pendingStunTargetId = target.getId();
                    stunWaitTicks = stunDelay.get();
                    stunTimeoutTicks = stunMaxComboTicks.get();
                    stunForceBreach = stunPreferBreachAfter.get();
                    event.cancel();
                }
                return;
            }
            if (stunRequireAxe.get()) return;
        }

        if (onGround && !breachOnGround.get()) return;
        MacePick pick = findBestMace(target, !onGround, false);
        if (pick.slot == -1) return;

        boolean isSmash = isFalling;
        if (onGround) {
            if (preSwapGround.get() && mc.player.getInventory().getSelectedSlot() != pick.slot) {
                // Swap to the Breach mace first so vanilla charges its attack bar instead of hitting at 0 charge.
                if (swapBack.get() && pendingSwapBackSlot == -1) {
                    pendingSwapBackSlot = mc.player.getInventory().getSelectedSlot();
                }
                scheduleOrSwapSlot(pick.slot, false);
                lastModeLabel = pick.label + " CHARGE";
                event.cancel();
                return;
            }
            if (respectHurtTime.get() && target.hurtTime > 0) {
                event.cancel();
                return;
            }
        }
        if (respectCooldown.get() && !(isSmash && ignoreCooldownOnSmash.get())
            && mc.player.getAttackStrengthScale(0.5f) < minCooldown.get()) {
            event.cancel();
            return;
        }

        if (!rollAccuracy()) {
            // Let vanilla's normal miss swing go through.
            lastModeLabel = "MISS";
            attackTimer = nextAttackDelay();
            return;
        }

        boolean doSwapBack = swapBack.get() && !(onGround && preSwapGround.get());
        if (tryAimAndAttack(target, pick.slot, doSwapBack, pick.label)) {
            attackTimer = nextAttackDelay();
            event.cancel();
        }
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null || mc.gameMode == null) return;
        tickCounter++;
        swappedSlotThisTick = false;
        attackedThisTick = false;

        if (queuedPreTickSwapSlot != -1) {
            int slotToSwap = queuedPreTickSwapSlot;
            boolean doBack = queuedPreTickSwapBack;
            queuedPreTickSwapSlot = -1;
            queuedPreTickSwapBack = false;
            prepareSwapSlot(slotToSwap, doBack);
        }

        if (attackTimer > 0) attackTimer--;
        if (swapBackTimer > 0 && !swappedSlotThisTick) {
            swapBackTimer--;
            if (swapBackTimer == 0 && pendingStunTargetId == -1) {
                restorePendingSwap();
                swappedSlotThisTick = true;
            }
        }

        activeTarget = null;
        if (!autoAttack.get()) return;
        if (pauseOnUse.get() && mc.player.isUsingItem()) return;
        if (onlyHoldingMace.get() && !(mc.player.getMainHandItem().getItem() instanceof MaceItem)) return;

        // Handle pending stun slam follow-up first.
        if (pendingStunTargetId != -1) {
            stunTimeoutTicks--;
            if (stunWaitTicks > 0) stunWaitTicks--;

            Entity entity = mc.level.getEntity(pendingStunTargetId);
            if (!(entity instanceof LivingEntity stunTarget) || !isValidTarget(stunTarget) || stunTimeoutTicks <= 0) {
                clearPendingStun();
                if (swapBack.get() && pendingSwapBackSlot != -1) {
                    restorePendingSwap();
                }
            } else {
                activeTarget = stunTarget;
                boolean stunOnGround = mc.player.onGround();
                MacePick pick = findBestMace(stunTarget, !stunOnGround, stunForceBreach);
                if (pick.slot == -1) {
                    clearPendingStun();
                    return;
                }

                // Pre-swap to the follow-up mace during stun-delay so the slam fires cleanly right when ready.
                if (stunPreSwapMace.get() && stunWaitTicks > 0 && mc.player.getInventory().getSelectedSlot() != pick.slot) {
                    if (InvUtils.swap(pick.slot, false)) {
                        swappedSlotThisTick = true;
                    }
                }

                // Keep camera smoothly tracking the target during stun-delay in Legit mode.
                if (aimMode.get() == AimMode.Legit && legitMoveCamera.get()) {
                    smoothRotateToward(getAimPosition(stunTarget));
                }

                lastModeLabel = "STUN SLAM";
                boolean shieldStillUp = stunWaitShieldDrop.get() && stunTarget.isBlocking() && stunTimeoutTicks > 2;
                if (stunWaitTicks <= 0 && !shieldStillUp) {
                    if (tryAimAndAttack(stunTarget, pick.slot, swapBack.get(), pick.label)) {
                        clearPendingStun();
                        attackTimer = nextAttackDelay();
                    }
                }
                return;
            }
        }

        // Regular target selection.
        targets.clear();
        TargetUtils.getList(targets, this::isValidTarget, priority.get(), 1);
        if (targets.isEmpty() || !(targets.getFirst() instanceof LivingEntity target)) {
            if (swapBack.get() && pendingSwapBackSlot != -1 && pendingStunTargetId == -1 && swapBackTimer == 0) {
                restorePendingSwap();
            }
            return;
        }

        activeTarget = target;
        boolean onGround = mc.player.onGround();
        boolean isFalling = isPlayerFalling(minFall.get());
        if (onlyOnFall.get() && !isFalling) return;

        // Stun slam opening: axe hit against blocking shield.
        if (stunSlam.get() && target.isBlocking() && !isShieldDisabled(target) && attackTimer <= 0) {
            boolean fallOk = !stunOnlyFalling.get() ? mc.player.fallDistance >= stunMinFall.get()
                : isPlayerFalling(Math.max(stunMinFall.get(), minFall.get()));
            if (fallOk) {
                int axeSlot = findUsableAxeSlot();
                if (axeSlot != -1) {
                    MacePick followUp = findBestMace(target, !onGround, stunPreferBreachAfter.get());
                    if (followUp.slot != -1) {
                        int slotBeforeStun = mc.player.getInventory().getSelectedSlot();
                        if (tryAimAndAttack(target, axeSlot, stunSwapBack.get(), "STUN")) {
                            if (swapBack.get() && pendingSwapBackSlot == -1) {
                                pendingSwapBackSlot = slotBeforeStun;
                            }
                            markShieldDisabled(target);
                            if (stunDelay.get() == 0 && instantOnRange.get() && !stunWaitShieldDrop.get() && target.isAlive()) {
                                // Only executes same-tick double attack when user explicitly sets stun-delay=0, instant-on-range=ON, wait-shield-drop=OFF.
                                executeHit(target, followUp.slot, swapBack.get(), followUp.label);
                                clearPendingStun();
                                attackTimer = nextAttackDelay();
                            } else {
                                pendingStunTargetId = target.getId();
                                stunWaitTicks = Math.max(1, stunDelay.get());
                                stunTimeoutTicks = stunMaxComboTicks.get();
                                stunForceBreach = stunPreferBreachAfter.get();
                                attackTimer = Math.max(1, stunDelay.get());
                            }
                            return;
                        }
                    }
                } else if (stunRequireAxe.get()) {
                    return;
                }
            }
        }

        if (onGround && !breachOnGround.get()) return;
        if (!onGround && waitForSmashFall.get() && !isFalling && !mc.player.isFallFlying()) {
            // Hold attack while rising or before min-fall-distance so dives hit a full Density smash.
            return;
        }

        MacePick pick = findBestMace(target, !onGround, false);
        if (pick.slot == -1) return;

        if (onGround && preSwapGround.get() && mc.player.getInventory().getSelectedSlot() != pick.slot) {
            // Pre-swap to Breach mace on ground so vanilla charges it instead of resetting cooldown to 0 on hit.
            if (swapBack.get() && pendingSwapBackSlot == -1) {
                pendingSwapBackSlot = mc.player.getInventory().getSelectedSlot();
            }
            prepareSwapSlot(pick.slot, false);
            lastModeLabel = pick.label;
            return;
        }

        if (attackTimer > 0) return;
        if (onGround && respectHurtTime.get() && target.hurtTime > 0) return;

        boolean bypassCooldown = isFalling && ignoreCooldownOnSmash.get();
        if (respectCooldown.get() && !bypassCooldown && mc.player.getAttackStrengthScale(0.5f) < minCooldown.get()) {
            lastModeLabel = pick.label + " " + Math.round(mc.player.getAttackStrengthScale(0.5f) * 100.0f) + "%";
            return;
        }

        if (!rollAccuracy()) {
            if (missSwing.get()) performMissSwing(target);
            lastModeLabel = "MISS";
            attackTimer = nextAttackDelay();
            return;
        }

        boolean doSwapBack = swapBack.get() && !(onGround && preSwapGround.get());
        if (tryAimAndAttack(target, pick.slot, doSwapBack, pick.label)) {
            attackTimer = nextAttackDelay();
        }
    }

    private boolean rollAccuracy() {
        double pct = accuracy.get();
        if (pct >= 100.0) return true;
        if (pct <= 0.0) return false;
        return ThreadLocalRandom.current().nextDouble(100.0) < pct;
    }

    private void performMissSwing(LivingEntity target) {
        if (mc.player == null) return;
        Vec3 aimVec = getAimPosition(target);
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        double yawOffset = (rng.nextBoolean() ? 1.0 : -1.0) * rng.nextDouble(10.0, 22.0);
        double pitchOffset = (rng.nextBoolean() ? 1.0 : -1.0) * rng.nextDouble(5.0, 12.0);
        float[] missRot = applyGcdAndJitter(mc.player.getYRot(), mc.player.getXRot(),
            Rotations.getYaw(aimVec) + yawOffset,
            Mth.clamp(Rotations.getPitch(aimVec) + pitchOffset, -90.0, 90.0),
            false);

        if (strictPacketOrder.get()) {
            // Rotate naturally via Meteor's movement-packet hook (no duplicate Rot packet!).
            if (aimMode.get() == AimMode.Legit && legitMoveCamera.get()) {
                mc.player.setYRot(missRot[0]);
                mc.player.setXRot(missRot[1]);
            } else {
                Rotations.rotate(missRot[0], missRot[1], rotationPriority.get(), false, null);
            }
            if (!swappedSlotThisTick && swing.get()) {
                mc.player.swing(InteractionHand.MAIN_HAND);
                attackedThisTick = true;
            }
            return;
        }

        if (mc.getConnection() != null) {
            mc.getConnection().send(new ServerboundMovePlayerPacket.Rot(
                missRot[0], missRot[1], mc.player.onGround(), mc.player.horizontalCollision
            ));
        }
        if (swing.get()) mc.player.swing(InteractionHand.MAIN_HAND);
    }

    private float[] applyGcdAndJitter(float currentYaw, float currentPitch, double targetYaw, double targetPitch, boolean applyJitter) {
        double yaw = targetYaw;
        double pitch = targetPitch;

        if (applyJitter && humanAimJitter.get()) {
            double strength = jitterStrength.get();
            ThreadLocalRandom rng = ThreadLocalRandom.current();
            yaw += rng.nextDouble(-strength, strength);
            pitch += rng.nextDouble(-strength * 0.7, strength * 0.7);
        }

        float finalYaw = (float) yaw;
        float finalPitch = (float) Mth.clamp(pitch, -90.0, 90.0);

        if (gcdMouseFix.get() && mc.options != null) {
            double sens = mc.options.sensitivity().get();
            double f = sens * 0.6 + 0.2;
            double gcd = f * f * f * 1.2;
            if (gcd > 1e-6) {
                double dYaw = Mth.wrapDegrees((float) (finalYaw - currentYaw));
                double dPitch = finalPitch - currentPitch;
                dYaw = Math.round(dYaw / gcd) * gcd;
                dPitch = Math.round(dPitch / gcd) * gcd;
                finalYaw = currentYaw + (float) dYaw;
                finalPitch = (float) Mth.clamp(currentPitch + dPitch, -90.0, 90.0);
            }
        }

        return new float[]{finalYaw, finalPitch};
    }

    private float[] smoothRotateToward(Vec3 aimVec) {
        if (mc.player == null) return new float[]{0f, 0f};
        double targetYaw = Rotations.getYaw(aimVec);
        double targetPitch = Rotations.getPitch(aimVec);
        double maxStep = legitTurnSpeed.get();
        double yawDelta = Mth.wrapDegrees((float) (targetYaw - mc.player.getYRot()));
        double pitchDelta = targetPitch - mc.player.getXRot();

        double steppedYaw = mc.player.getYRot() + Mth.clamp(yawDelta, -maxStep, maxStep);
        double steppedPitch = Mth.clamp(mc.player.getXRot() + Mth.clamp(pitchDelta, -maxStep, maxStep), -90.0, 90.0);

        float[] quantized = applyGcdAndJitter(mc.player.getYRot(), mc.player.getXRot(), steppedYaw, steppedPitch, true);
        mc.player.setYRot(quantized[0]);
        mc.player.setXRot(quantized[1]);
        return quantized;
    }

    private boolean tryAimAndAttack(LivingEntity target, int slot, boolean doSwapBack, String label) {
        if (mc.player == null || mc.gameMode == null) return false;

        Vec3 aimVec = getAimPosition(target);
        double targetYaw = Rotations.getYaw(aimVec);
        double targetPitch = Rotations.getPitch(aimVec);

        if (strictPacketOrder.get()) {
            // Never swap slots and attack on the same tick (eliminates Grim Post & PacketOrderE).
            if (attackedThisTick) return false;
            if (kbSafeRotations.get() && mc.player.hurtTime >= 9) return false;

            if (mc.player.getInventory().getSelectedSlot() != slot) {
                prepareSwapSlot(slot, doSwapBack);
                // Queue rotation on this same tick so next tick's raycast is already aligned.
                queueRotationOnly(aimVec, targetYaw, targetPitch);
                lastModeLabel = label;
                return false;
            }
            if (swappedSlotThisTick) {
                queueRotationOnly(aimVec, targetYaw, targetPitch);
                return false;
            }

            if (!queueRotationOnly(aimVec, targetYaw, targetPitch)) return false;

            // Only attack when the rotation ALREADY sent to the server raycasts onto the target's hitbox (eliminates Grim Hitboxes).
            if (requireServerRaycast.get() && !isServerRayHitting(target)) return false;

            // Attack & swing strictly inside TickEvent.Pre (before sendPosition — eliminates Grim PacketOrderO & Post).
            if (!target.isAlive()) return false;
            if (doSwapBack && pendingSwapBackSlot == -1) {
                pendingSwapBackSlot = mc.player.getInventory().getSelectedSlot();
            }
            if (doSwapBack) {
                swapBackTimer = Math.max(1, swapBackDelay.get());
            }
            mc.gameMode.attack(mc.player, target);
            if (swing.get()) mc.player.swing(InteractionHand.MAIN_HAND);
            attackedThisTick = true;
            lastModeLabel = label;
            return true;
        }

        if (aimMode.get() == AimMode.Legit) {
            if (!isWithinFov(aimVec, fov.get())) return false;

            if (legitMoveCamera.get()) {
                float[] rot = smoothRotateToward(aimVec);
                if (requireServerRaycast.get() && !isServerRayHitting(target)) return false;
                if (getAngleBetween(rot[0], rot[1], aimVec) > legitHitFov.get()) return false;
                executeHit(target, slot, doSwapBack, label);
                return true;
            }

            // Legit FOV cone with GCD-quantized silent packet inside the cone.
            float[] quantized = applyGcdAndJitter(mc.player.getYRot(), mc.player.getXRot(), targetYaw, targetPitch, true);
            return dispatchSilentAttack(target, slot, doSwapBack, label, quantized[0], quantized[1]);
        }

        // Silent mode: completely flicks server-side head rotation (unless silent-use-fov is enabled).
        if (silentUseFov.get() && !isWithinFov(aimVec, fov.get())) return false;
        float[] quantized = applyGcdAndJitter(mc.player.getYRot(), mc.player.getXRot(), targetYaw, targetPitch, true);
        return dispatchSilentAttack(target, slot, doSwapBack, label, quantized[0], quantized[1]);
    }

    private boolean queueRotationOnly(Vec3 aimVec, double targetYaw, double targetPitch) {
        if (mc.player == null) return false;
        if (kbSafeRotations.get() && mc.player.hurtTime >= 9) return false;
        if (aimMode.get() == AimMode.Legit) {
            if (!isWithinFov(aimVec, fov.get())) return false;
            if (legitMoveCamera.get()) {
                smoothRotateToward(aimVec);
            } else {
                float[] q = applyGcdAndJitter(mc.player.getYRot(), mc.player.getXRot(), targetYaw, targetPitch, true);
                Rotations.rotate(q[0], q[1], rotationPriority.get(), false, null);
            }
            return true;
        }

        if (silentUseFov.get() && !isWithinFov(aimVec, fov.get())) return false;
        float[] q = applyGcdAndJitter(mc.player.getYRot(), mc.player.getXRot(), targetYaw, targetPitch, true);
        Rotations.rotate(q[0], q[1], rotationPriority.get(), false, null);
        return true;
    }

    private boolean dispatchSilentAttack(LivingEntity target, int slot, boolean doSwapBack, String label, double yaw, double pitch) {
        if (mc.player == null) return false;

        if (instantOnRange.get() && !strictPacketOrder.get() && mc.getConnection() != null) {
            // Send silent look packet and strike immediately so fast dives never miss the range window.
            mc.getConnection().send(new ServerboundMovePlayerPacket.Rot(
                (float) yaw, (float) pitch, mc.player.onGround(), mc.player.horizontalCollision
            ));
            Rotations.setCamRotation(yaw, pitch);
            executeHit(target, slot, doSwapBack, label);
            return true;
        }

        Rotations.rotate(yaw, pitch, rotationPriority.get(), false, () -> executeHit(target, slot, doSwapBack, label));
        return true;
    }

    private void executeHit(LivingEntity target, int slot, boolean doSwapBack, String label) {
        if (mc.player == null || mc.gameMode == null || !target.isAlive()) return;
        int prevSlot = mc.player.getInventory().getSelectedSlot();
        if (slot != prevSlot) {
            if (!InvUtils.swap(slot, false)) return;
            swappedSlotThisTick = true;
            if (doSwapBack) {
                if (pendingSwapBackSlot == -1) pendingSwapBackSlot = prevSlot;
                swapBackTimer = Math.max(strictPacketOrder.get() ? 1 : 0, swapBackDelay.get());
            } else {
                pendingSwapBackSlot = -1;
                swapBackTimer = 0;
            }
        }

        mc.gameMode.attack(mc.player, target);
        if (swing.get()) mc.player.swing(InteractionHand.MAIN_HAND);
        attackedThisTick = true;
        lastModeLabel = label;

        if (doSwapBack && !strictPacketOrder.get() && swapBackDelay.get() == 0 && pendingStunTargetId == -1) {
            restorePendingSwap();
        }
    }

    private void prepareSwapSlot(int slot, boolean doSwapBack) {
        if (mc.player == null) return;
        int prevSlot = mc.player.getInventory().getSelectedSlot();
        if (slot == prevSlot) return;
        if (!InvUtils.swap(slot, false)) return;
        swappedSlotThisTick = true;
        if (doSwapBack) {
            if (pendingSwapBackSlot == -1) pendingSwapBackSlot = prevSlot;
            swapBackTimer = Math.max(1, swapBackDelay.get());
        }
    }

    private MacePick findBestMace(LivingEntity target, boolean inAir, boolean forceBreach) {
        if (mc.player == null) return MacePick.NONE;

        double armor = target.getAttributeValue(Attributes.ARMOR);
        double fallDist = mc.player.fallDistance;
        boolean densityEligible = fallDist >= densityMinFall.get();
        boolean breachEligible = armor >= breachArmorThreshold.get();

        int bestSlot = -1;
        double bestScore = Double.NEGATIVE_INFINITY;
        String bestLabel = "MACE";

        for (int i = 0; i < 9; i++) {
            ItemStack stack = mc.player.getInventory().getItem(i);
            if (!(stack.getItem() instanceof MaceItem) || !isUsable(stack)) continue;

            int density = Utils.getEnchantmentLevel(stack, Enchantments.DENSITY);
            int breach = Utils.getEnchantmentLevel(stack, Enchantments.BREACH);

            if (ignoreUnenchanted.get() && density == 0 && breach == 0) continue;

            SwapMode effectiveMode = forceBreach ? SwapMode.BreachFirst : swapMode.get();
            if (effectiveMode == SwapMode.DensityOnly && densityRequireEnchant.get() && density == 0) continue;
            if (effectiveMode == SwapMode.BreachOnly && breachRequireEnchant.get() && breach == 0) continue;

            if (effectiveMode == SwapMode.Smart && strictGroundBreachAirDensity.get()) {
                // Strictly Breach on ground only, Density in air only.
                if (!inAir && breach == 0) continue;
                if (inAir && density == 0) continue;
            }

            double score = 10.0;
            String label = "MACE";
            double durabilityBonus = stack.isDamageableItem()
                ? (stack.getMaxDamage() - stack.getDamageValue()) * 0.0001
                : 0.0;

            double densityScore = density > 0 && densityEligible
                ? densityBaseBonus.get() + density * fallDist * densityFallWeight.get()
                : density * 0.5;
            double breachScore = breach > 0
                ? (breachEligible ? breachBaseBonus.get() : 0.0) + breach * armor * breachArmorWeight.get()
                : 0.0;

            switch (effectiveMode) {
                case DensityOnly -> {
                    score += densityScore;
                    if (density > 0) label = "DENSITY";
                }
                case BreachOnly -> {
                    score += breachScore;
                    if (breach > 0) label = "BREACH";
                }
                case DensityFirst -> {
                    if (density > 0 && densityEligible) {
                        score += densityScore + 100.0;
                        label = "DENSITY";
                    } else if (breach > 0) {
                        score += breachScore;
                        label = "BREACH";
                    }
                }
                case BreachFirst -> {
                    if (breach > 0) {
                        score += breachScore + 100.0;
                        label = "BREACH";
                    } else if (density > 0 && densityEligible) {
                        score += densityScore;
                        label = "DENSITY";
                    }
                }
                case Smart -> {
                    if (strictGroundBreachAirDensity.get()) {
                        if (!inAir) {
                            score += breach * 100.0 + breachScore + durabilityBonus;
                            label = "BREACH";
                        } else {
                            score += density * 100.0 + densityScore + durabilityBonus;
                            label = "DENSITY";
                        }
                    } else if (!inAir) {
                        if (breach > 0) {
                            score += breachScore + 40.0;
                            label = "BREACH";
                        } else if (density > 0) {
                            score += densityScore;
                            label = "DENSITY";
                        }
                    } else if (fallDist < breachOverrideFall.get() && breachEligible && breach > 0) {
                        score += breachScore + 30.0;
                        label = "BREACH";
                    } else if (densityScore >= breachScore && density > 0) {
                        score += densityScore;
                        label = "DENSITY";
                    } else if (breach > 0) {
                        score += breachScore;
                        label = "BREACH";
                    }
                }
            }

            if (score > bestScore) {
                bestScore = score;
                bestSlot = i;
                bestLabel = label;
            }
        }

        return bestSlot == -1 ? MacePick.NONE : new MacePick(bestSlot, bestLabel);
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

    private boolean isPlayerFalling(double minDist) {
        return mc.player != null && !mc.player.onGround() && !mc.player.isFallFlying() && mc.player.fallDistance >= minDist;
    }

    private Vec3 getAimPosition(LivingEntity target) {
        Vec3 predOffset = Vec3.ZERO;
        if (predictMovement.get()) {
            Vec3 vel = target.getDeltaMovement();
            predOffset = new Vec3(vel.x * predictFactor.get(), vel.y * predictFactor.get() * 0.5, vel.z * predictFactor.get());
        }

        AABB box = target.getBoundingBox().move(predOffset);
        double h = box.getYsize();
        double cx = (box.minX + box.maxX) * 0.5;
        double cz = (box.minZ + box.maxZ) * 0.5;

        if (mc.player != null && (aimPoint.get() == AimPart.ClosestPoint || (closestHitboxLock.get() && aimPoint.get() == AimPart.NearestPart))) {
            // Check named anatomy points (head, chest, torso, waist, legs) AND the closest safe interior point, picking the nearest one.
            Vec3 eye = mc.player.getEyePosition(1.0f);
            if (aimPoint.get() == AimPart.ClosestPoint) {
                return clampInsideBox(eye, box);
            }

            Vec3[] parts = new Vec3[]{
                new Vec3(cx, box.maxY - Math.min(0.18, h * 0.12), cz), // Head
                new Vec3(cx, box.minY + h * 0.72, cz),                  // Chest
                new Vec3(cx, box.minY + h * 0.50, cz),                  // Body / Torso
                new Vec3(cx, box.minY + h * 0.35, cz),                  // Waist
                new Vec3(cx, box.minY + Math.min(0.22, h * 0.16), cz),  // Legs
                clampInsideBox(eye, box)                                // Nearest hitbox edge/limb point
            };

            Vec3 nearest = parts[0];
            double bestDistSq = eye.distanceToSqr(nearest);
            for (int i = 1; i < parts.length; i++) {
                double dSq = eye.distanceToSqr(parts[i]);
                if (dSq < bestDistSq) {
                    bestDistSq = dSq;
                    nearest = parts[i];
                }
            }
            return nearest;
        }

        if (aimPoint.get() == AimPart.NearestPart && mc.player != null) {
            Vec3 eye = mc.player.getEyePosition(1.0f);
            Vec3[] parts = new Vec3[]{
                new Vec3(cx, box.maxY - Math.min(0.18, h * 0.12), cz),
                new Vec3(cx, box.minY + h * 0.72, cz),
                new Vec3(cx, box.minY + h * 0.50, cz),
                new Vec3(cx, box.minY + h * 0.35, cz),
                new Vec3(cx, box.minY + Math.min(0.22, h * 0.16), cz)
            };

            Vec3 nearest = parts[0];
            double bestDistSq = eye.distanceToSqr(nearest);
            for (int i = 1; i < parts.length; i++) {
                double dSq = eye.distanceToSqr(parts[i]);
                if (dSq < bestDistSq) {
                    bestDistSq = dSq;
                    nearest = parts[i];
                }
            }
            return nearest;
        }

        double y = switch (aimPoint.get()) {
            case Head -> box.maxY - Math.min(0.18, h * 0.12);
            case Chest -> box.minY + h * 0.72;
            case Body, NearestPart, ClosestPoint -> box.minY + h * 0.50;
            case Waist -> box.minY + h * 0.35;
            case Legs -> box.minY + Math.min(0.22, h * 0.16);
            case Feet -> box.minY + 0.1;
        };
        return new Vec3(cx, y, cz);
    }

    private Vec3 clampInsideBox(Vec3 eye, AABB box) {
        double shrinkX = Math.min(0.08, box.getXsize() * 0.15);
        double shrinkY = Math.min(0.1, box.getYsize() * 0.15);
        double shrinkZ = Math.min(0.08, box.getZsize() * 0.15);
        return new Vec3(
            Mth.clamp(eye.x, box.minX + shrinkX, box.maxX - shrinkX),
            Mth.clamp(eye.y, box.minY + shrinkY, box.maxY - shrinkY),
            Mth.clamp(eye.z, box.minZ + shrinkZ, box.maxZ - shrinkZ)
        );
    }

    private boolean isWithinFov(Vec3 targetPos, double coneDegrees) {
        if (coneDegrees >= 360.0) return true;
        return getAngleTo(targetPos) <= coneDegrees * 0.5;
    }

    private double getAngleTo(Vec3 targetPos) {
        if (mc.player == null) return 180.0;
        return getAngleBetween(mc.player.getYRot(), mc.player.getXRot(), targetPos);
    }

    private double getAngleBetween(float yaw, float pitch, Vec3 targetPos) {
        if (mc.player == null) return 180.0;
        Vec3 eye = mc.player.getEyePosition(1.0f);
        Vec3 dir = targetPos.subtract(eye);
        if (dir.lengthSqr() < 1e-6) return 0.0;
        double yawRad = Math.toRadians(yaw);
        double pitchRad = Math.toRadians(pitch);
        Vec3 look = new Vec3(-Math.sin(yawRad) * Math.cos(pitchRad), -Math.sin(pitchRad), Math.cos(yawRad) * Math.cos(pitchRad));
        double dot = Mth.clamp(look.normalize().dot(dir.normalize()), -1.0, 1.0);
        return Math.toDegrees(Math.acos(dot));
    }

    private boolean isInAttackRange(Entity entity, double maxRange) {
        if (mc.player == null) return false;
        if (!hitboxRange.get()) return PlayerUtils.isWithin(entity, maxRange);
        Vec3 eye = mc.player.getEyePosition(1.0f);
        AABB box = entity.getBoundingBox();
        double cx = Mth.clamp(eye.x, box.minX, box.maxX);
        double cy = Mth.clamp(eye.y, box.minY, box.maxY);
        double cz = Mth.clamp(eye.z, box.minZ, box.maxZ);
        double dx = eye.x - cx;
        double dy = eye.y - cy;
        double dz = eye.z - cz;
        return (dx * dx + dy * dy + dz * dz) <= maxRange * maxRange;
    }

    private boolean isValidTarget(Entity entity) {
        if (mc.player == null || !(entity instanceof LivingEntity living)) return false;
        if (entity.equals(mc.player) || entity.equals(mc.getCameraEntity())) return false;
        if (!living.isAlive() || living.getHealth() <= 0) return false;
        if (!entities.get().contains(entity.getType())) return false;
        if (!isInAttackRange(entity, range.get())) return false;
        if (onlyVisible.get() && !mc.player.hasLineOfSight(entity)) return false;
        if (ignoreBabies.get() && entity instanceof AgeableMob mob && mob.isBaby()) return false;
        if (ignoreNamed.get() && entity.hasCustomName()) return false;

        if (entity instanceof Player player) {
            if (player.isCreative() || player.isSpectator()) return false;
            if (ignoreFriends.get() && !Friends.get().shouldAttack(player)) return false;
            if (player instanceof FakePlayerEntity fake && fake.noHit) return false;
        }

        if (aimMode.get() == AimMode.Legit && !isWithinFov(getAimPosition(living), fov.get())) return false;
        if (aimMode.get() == AimMode.Silent && silentUseFov.get() && !isWithinFov(getAimPosition(living), fov.get())) return false;
        return true;
    }

    @EventHandler
    private void onRender3D(Render3DEvent event) {
        if (!render.get() || activeTarget == null || !activeTarget.isAlive()) return;
        SettingColor outline = pendingStunTargetId == activeTarget.getId() ? stunLineColor.get() : lineColor.get();
        event.renderer.box(activeTarget.getBoundingBox(), sideColor.get(), outline, shapeMode.get(), 0);
    }

    @Override
    public String getInfoString() {
        String accSuffix = accuracy.get() < 100.0 ? String.format(" %.0f%%", accuracy.get()) : "";
        if (activeTarget != null) {
            return (lastModeLabel != null ? lastModeLabel + " " : "") + EntityUtils.getName(activeTarget) + accSuffix;
        }
        if (lastModeLabel != null) return lastModeLabel + accSuffix;
        return accuracy.get() < 100.0 ? String.format("%.0f%%", accuracy.get()) : null;
    }

    private record MacePick(int slot, String label) {
        static final MacePick NONE = new MacePick(-1, "");
    }

    public enum SwapMode {
        Smart,
        DensityOnly,
        BreachOnly,
        DensityFirst,
        BreachFirst
    }

    public enum AimMode {
        Silent,
        Legit
    }

    public enum AimPart {
        NearestPart,
        ClosestPoint,
        Head,
        Chest,
        Body,
        Waist,
        Legs,
        Feet
    }
}
