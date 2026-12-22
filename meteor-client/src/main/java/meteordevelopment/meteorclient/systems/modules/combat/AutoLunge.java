/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.systems.modules.combat;

import meteordevelopment.meteorclient.events.entity.player.DoAttackEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Categories;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.Utils;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.orbit.EventHandler;
import meteordevelopment.orbit.EventPriority;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.phys.HitResult;

/**
 * Automatically swaps to a Lunge spear (default Lunge III) when you click while holding a Wind Charge,
 * lets the attack execute the lunge cleanly, and swaps right back to your Wind Charge.
 */
public class AutoLunge extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    private final Setting<Boolean> onlyHoldingWindCharge = sgGeneral.add(new BoolSetting.Builder()
        .name("only-holding-wind-charge")
        .description("Only triggers when you click while holding a Wind Charge.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> checkOffhandWindCharge = sgGeneral.add(new BoolSetting.Builder()
        .name("check-offhand")
        .description("Also counts a Wind Charge held in your offhand.")
        .defaultValue(false)
        .visible(onlyHoldingWindCharge::get)
        .build()
    );

    private final Setting<Integer> minLungeLevel = sgGeneral.add(new IntSetting.Builder()
        .name("min-lunge-level")
        .description("Minimum Lunge enchantment level required on the hotbar spear.")
        .defaultValue(3)
        .min(1)
        .max(3)
        .sliderRange(1, 3)
        .build()
    );

    private final Setting<Boolean> swapBack = sgGeneral.add(new BoolSetting.Builder()
        .name("swap-back")
        .description("Swaps back to your Wind Charge slot after lunging.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Integer> swapBackDelay = sgGeneral.add(new IntSetting.Builder()
        .name("swap-back-delay")
        .description("Ticks to wait before swapping back (0 restores at end of the same tick, 1+ is safer on servers).")
        .defaultValue(1)
        .min(0)
        .max(10)
        .sliderRange(0, 10)
        .visible(swapBack::get)
        .build()
    );

    private final Setting<Integer> cooldown = sgGeneral.add(new IntSetting.Builder()
        .name("cooldown")
        .description("Minimum ticks between auto-lunge swaps.")
        .defaultValue(2)
        .min(0)
        .max(40)
        .sliderRange(0, 20)
        .build()
    );

    private final Setting<Boolean> skipBlocks = sgGeneral.add(new BoolSetting.Builder()
        .name("skip-blocks")
        .description("Does not swap if you are clicking directly on a block.")
        .defaultValue(false)
        .build()
    );

    private final Setting<Boolean> respectCooldown = sgGeneral.add(new BoolSetting.Builder()
        .name("respect-attack-cooldown")
        .description("Only triggers once your attack cooldown bar reaches min-cooldown.")
        .defaultValue(false)
        .build()
    );

    private final Setting<Double> minCooldown = sgGeneral.add(new DoubleSetting.Builder()
        .name("min-cooldown")
        .description("Minimum attack cooldown charge (0.1 - 1.0) required before lunging.")
        .defaultValue(0.85)
        .min(0.1)
        .max(1.0)
        .sliderRange(0.1, 1.0)
        .visible(respectCooldown::get)
        .build()
    );

    private final Setting<Boolean> pauseOnUse = sgGeneral.add(new BoolSetting.Builder()
        .name("pause-on-use")
        .description("Pauses while eating, drinking, or using an item.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> throwWindChargeAfter = sgGeneral.add(new BoolSetting.Builder()
        .name("throw-wind-charge-after")
        .description("Automatically throws your Wind Charge right after swapping back from a lunge.")
        .defaultValue(false)
        .visible(swapBack::get)
        .build()
    );

    private final Setting<Boolean> antiBreak = sgGeneral.add(new BoolSetting.Builder()
        .name("anti-break")
        .description("Skips spears with low remaining durability.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Integer> minDurability = sgGeneral.add(new IntSetting.Builder()
        .name("min-durability")
        .description("Minimum remaining durability required when anti-break is on.")
        .defaultValue(10)
        .min(1)
        .max(100)
        .sliderRange(1, 100)
        .visible(antiBreak::get)
        .build()
    );

    private int previousSlot = -1;
    private int swapBackTimer;
    private boolean swapBackSameTick;
    private boolean throwAfterRestore;
    private int cooldownTimer;
    private int lastLungeLevel;

    public AutoLunge() {
        super(Categories.Combat, "auto-lunge", "Auto-swaps to a Lunge III spear when clicking with a Wind Charge, then swaps right back.");
    }

    @Override
    public void onActivate() {
        resetState();
    }

    @Override
    public void onDeactivate() {
        restoreSlot(false);
        resetState();
    }

    private void resetState() {
        previousSlot = -1;
        swapBackTimer = 0;
        swapBackSameTick = false;
        throwAfterRestore = false;
        cooldownTimer = 0;
        lastLungeLevel = 0;
    }

    @EventHandler(priority = EventPriority.HIGH)
    private void onDoAttack(DoAttackEvent event) {
        if (mc.player == null || mc.gameMode == null || mc.level == null) return;
        if (cooldownTimer > 0) return;
        if (pauseOnUse.get() && mc.player.isUsingItem()) return;
        if (skipBlocks.get() && mc.hitResult != null && mc.hitResult.getType() == HitResult.Type.BLOCK) return;
        if (respectCooldown.get() && mc.player.getAttackStrengthScale(0.5f) < minCooldown.get()) return;

        if (onlyHoldingWindCharge.get() && !isHoldingWindCharge()) return;

        SpearPick pick = findBestLungeSpear();
        if (pick.slot == -1) return;

        int currentSlot = mc.player.getInventory().getSelectedSlot();
        lastLungeLevel = pick.level;
        cooldownTimer = cooldown.get();

        if (pick.slot == currentSlot) return;

        // Swap before vanilla startAttack() executes so the attack packet triggers Lunge cleanly.
        if (!InvUtils.swap(pick.slot, false)) return;

        if (swapBack.get()) {
            if (previousSlot == -1) previousSlot = currentSlot;
            int delay = swapBackDelay.get();
            if (delay == 0) {
                swapBackSameTick = true;
                swapBackTimer = 0;
            } else {
                swapBackSameTick = false;
                swapBackTimer = delay;
            }
            throwAfterRestore = throwWindChargeAfter.get();
        }
    }

    @EventHandler
    private void onTickPre(TickEvent.Pre event) {
        if (cooldownTimer > 0) cooldownTimer--;

        if (swapBackTimer > 0) {
            swapBackTimer--;
            if (swapBackTimer == 0) {
                restoreSlot(throwAfterRestore);
            }
        }
    }

    @EventHandler
    private void onTickPost(TickEvent.Post event) {
        if (swapBackSameTick) {
            swapBackSameTick = false;
            restoreSlot(throwAfterRestore);
        }
    }

    private void restoreSlot(boolean shouldThrowWind) {
        if (mc.player != null && previousSlot >= 0 && previousSlot < 9) {
            InvUtils.swap(previousSlot, false);
            if (shouldThrowWind && mc.gameMode != null && mc.player.getMainHandItem().is(Items.WIND_CHARGE)) {
                mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND);
            }
        }
        previousSlot = -1;
        swapBackTimer = 0;
        swapBackSameTick = false;
        throwAfterRestore = false;
    }

    private boolean isHoldingWindCharge() {
        if (mc.player == null) return false;
        if (mc.player.getMainHandItem().is(Items.WIND_CHARGE)) return true;
        return checkOffhandWindCharge.get() && mc.player.getOffhandItem().is(Items.WIND_CHARGE);
    }

    private SpearPick findBestLungeSpear() {
        if (mc.player == null) return SpearPick.NONE;

        int minLvl = minLungeLevel.get();
        int bestSlot = -1;
        int bestLevel = -1;
        int bestDurability = -1;

        for (int i = 0; i < 9; i++) {
            ItemStack stack = mc.player.getInventory().getItem(i);
            if (!stack.is(ItemTags.SPEARS) || !isUsable(stack)) continue;

            int lunge = Utils.getEnchantmentLevel(stack, Enchantments.LUNGE);
            if (lunge < minLvl) continue;

            int remaining = stack.isDamageableItem() ? stack.getMaxDamage() - stack.getDamageValue() : Integer.MAX_VALUE;
            if (lunge > bestLevel || (lunge == bestLevel && remaining > bestDurability)) {
                bestLevel = lunge;
                bestDurability = remaining;
                bestSlot = i;
            }
        }

        return bestSlot == -1 ? SpearPick.NONE : new SpearPick(bestSlot, bestLevel);
    }

    private boolean isUsable(ItemStack stack) {
        return !antiBreak.get() || !stack.isDamageableItem() || (stack.getMaxDamage() - stack.getDamageValue()) > minDurability.get();
    }

    @Override
    public String getInfoString() {
        if (cooldownTimer > 0) return cooldownTimer + "t";
        if (lastLungeLevel > 0) return "L" + lastLungeLevel;
        return null;
    }

    private record SpearPick(int slot, int level) {
        static final SpearPick NONE = new SpearPick(-1, 0);
    }
}
