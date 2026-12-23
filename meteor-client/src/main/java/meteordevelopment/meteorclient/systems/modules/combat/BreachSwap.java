/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.systems.modules.combat;

import meteordevelopment.meteorclient.events.entity.player.AttackEntityEvent;
import meteordevelopment.meteorclient.events.entity.player.DoAttackEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Categories;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.Utils;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.MaceItem;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.phys.EntityHitResult;

/**
 * Lightweight manual-hit attribute swapper strictly for Breach, Density, and optional shield-breaking axe swaps.
 */
public class BreachSwap extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    private final Setting<Mode> mode = sgGeneral.add(new EnumSetting.Builder<Mode>()
        .name("mode")
        .description("Swapping priority between Breach and Density maces on manual attacks.")
        .defaultValue(Mode.Smart)
        .build()
    );

    private final Setting<Double> densityMinFall = sgGeneral.add(new DoubleSetting.Builder()
        .name("density-min-fall")
        .description("Minimum fall distance before picking Density over Breach.")
        .defaultValue(3.5)
        .min(0.0)
        .sliderRange(0.0, 20.0)
        .visible(() -> mode.get() == Mode.Smart)
        .build()
    );

    private final Setting<Double> breachMinArmor = sgGeneral.add(new DoubleSetting.Builder()
        .name("breach-min-armor")
        .description("Minimum target armor before prioritizing Breach on ground.")
        .defaultValue(0.0)
        .min(0.0)
        .sliderRange(0.0, 30.0)
        .build()
    );

    private final Setting<Boolean> strictGroundBreachAirDensity = sgGeneral.add(new BoolSetting.Builder()
        .name("strict-ground-breach-air-density")
        .description("Strictly uses Breach on ground only and Density in air only.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> strictPacketOrder = sgGeneral.add(new BoolSetting.Builder()
        .name("strict-packet-order")
        .description("Swaps cleanly in TickEvent.Pre and attacks on the following tick to avoid Grim PacketOrderO/Post flags.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> axeOnShield = sgGeneral.add(new BoolSetting.Builder()
        .name("axe-on-shield")
        .description("Swaps to a hotbar axe when attacking a blocking target.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> swapBack = sgGeneral.add(new BoolSetting.Builder()
        .name("swap-back")
        .description("Restores your previous hotbar slot after the attack.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Integer> swapBackDelay = sgGeneral.add(new IntSetting.Builder()
        .name("swap-back-delay")
        .description("Ticks to wait before swapping back.")
        .defaultValue(1)
        .min(0)
        .sliderRange(0, 10)
        .visible(swapBack::get)
        .build()
    );

    private final Setting<Boolean> onlyFromWeapon = sgGeneral.add(new BoolSetting.Builder()
        .name("only-from-weapon")
        .description("Only triggers when you click while holding a sword, axe, or mace.")
        .defaultValue(false)
        .build()
    );

    private final Setting<Boolean> antiBreak = sgGeneral.add(new BoolSetting.Builder()
        .name("anti-break")
        .description("Skips tools with low durability.")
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

    private int previousSlot = -1;
    private int restoreTimer;
    private int queuedSwapSlot = -1;
    private int queuedTargetId = -1;
    private String queuedLabel;
    private boolean swappedThisTick;
    private String lastSwap;

    public BreachSwap() {
        super(Categories.Combat, "breach-swap", "Swaps cleanly between Breach (ground) and Density (air) maces on manual attacks.");
    }

    @Override
    public void onDeactivate() {
        restore();
        queuedSwapSlot = -1;
        queuedTargetId = -1;
        queuedLabel = null;
        swappedThisTick = false;
        lastSwap = null;
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null || mc.gameMode == null) return;
        swappedThisTick = false;

        if (queuedSwapSlot != -1) {
            if (mc.player.getInventory().getSelectedSlot() != queuedSwapSlot) {
                int current = mc.player.getInventory().getSelectedSlot();
                if (InvUtils.swap(queuedSwapSlot, false)) {
                    swappedThisTick = true;
                    lastSwap = queuedLabel;
                    if (swapBack.get() && previousSlot == -1) previousSlot = current;
                } else {
                    queuedSwapSlot = -1;
                    queuedTargetId = -1;
                    queuedLabel = null;
                }
                return;
            }
            // Slot is already active on this tick: execute the deferred hit cleanly in TickEvent.Pre.
            queuedSwapSlot = -1;
            if (queuedTargetId != -1 && mc.level.getEntity(queuedTargetId) instanceof LivingEntity target && target.isAlive()) {
                mc.gameMode.attack(mc.player, target);
                mc.player.swing(InteractionHand.MAIN_HAND);
                if (swapBack.get()) restoreTimer = Math.max(1, swapBackDelay.get());
            }
            queuedTargetId = -1;
            queuedLabel = null;
            return;
        }

        if (restoreTimer > 0 && !swappedThisTick) {
            restoreTimer--;
            if (restoreTimer == 0) restore();
        }
    }

    @EventHandler
    private void onDoAttack(DoAttackEvent event) {
        if (!strictPacketOrder.get() || mc.player == null || !(mc.hitResult instanceof EntityHitResult ehr) || !(ehr.getEntity() instanceof LivingEntity target)) return;

        ItemStack held = mc.player.getMainHandItem();
        if (onlyFromWeapon.get() && !held.is(ItemTags.SWORDS) && !held.is(ItemTags.AXES) && !(held.getItem() instanceof MaceItem)) return;

        Pick pick = pickSlot(target);
        if (pick == null || pick.slot == mc.player.getInventory().getSelectedSlot()) return;

        // Cancel the raw click so the slot swap happens strictly in TickEvent.Pre before the attack packet.
        queuedSwapSlot = pick.slot;
        queuedTargetId = target.getId();
        queuedLabel = pick.label;
        event.cancel();
    }

    @EventHandler
    private void onAttack(AttackEntityEvent event) {
        if (strictPacketOrder.get() || mc.player == null || !(event.entity instanceof LivingEntity target)) return;

        ItemStack held = mc.player.getMainHandItem();
        if (onlyFromWeapon.get() && !held.is(ItemTags.SWORDS) && !held.is(ItemTags.AXES) && !(held.getItem() instanceof MaceItem)) return;

        Pick pick = pickSlot(target);
        if (pick == null || pick.slot == mc.player.getInventory().getSelectedSlot()) return;

        int current = mc.player.getInventory().getSelectedSlot();
        if (InvUtils.swap(pick.slot, false)) {
            lastSwap = pick.label;
            if (swapBack.get()) {
                if (previousSlot == -1) previousSlot = current;
                restoreTimer = Math.max(1, swapBackDelay.get());
            }
        }
    }

    private Pick pickSlot(LivingEntity target) {
        if (mc.player == null) return null;
        if (axeOnShield.get() && target.isBlocking()) {
            int axe = findAxe();
            if (axe != -1) return new Pick(axe, "AXE");
        }

        boolean inAir = !mc.player.onGround() && !mc.player.isFallFlying();
        boolean fallingEnough = inAir && mc.player.fallDistance >= densityMinFall.get();
        double armor = target.getAttributeValue(Attributes.ARMOR);

        return switch (mode.get()) {
            case Breach -> {
                if (strictGroundBreachAirDensity.get() && inAir) yield null;
                int s = findMace(true, false);
                yield s == -1 ? null : new Pick(s, "BREACH");
            }
            case Density -> {
                if (strictGroundBreachAirDensity.get() && !inAir) yield null;
                int s = findMace(false, true);
                yield s == -1 ? null : new Pick(s, "DENSITY");
            }
            case Smart -> {
                if (strictGroundBreachAirDensity.get()) {
                    if (inAir) {
                        int s = findMace(false, true);
                        yield s == -1 ? null : new Pick(s, "DENSITY");
                    } else if (armor >= breachMinArmor.get()) {
                        int s = findMace(true, false);
                        yield s == -1 ? null : new Pick(s, "BREACH");
                    }
                    yield null;
                }
                if (fallingEnough) {
                    int s = findMace(false, true);
                    if (s != -1) yield new Pick(s, "DENSITY");
                    s = findMace(true, false);
                    yield s == -1 ? null : new Pick(s, "BREACH");
                } else if (armor >= breachMinArmor.get()) {
                    int s = findMace(true, false);
                    yield s == -1 ? null : new Pick(s, "BREACH");
                }
                yield null;
            }
        };
    }

    private record Pick(int slot, String label) {}

    private void restore() {
        if (mc.player != null && previousSlot >= 0 && previousSlot < 9) {
            InvUtils.swap(previousSlot, false);
        }
        previousSlot = -1;
        restoreTimer = 0;
    }

    private int findAxe() {
        if (mc.player == null) return -1;
        for (int i = 0; i < 9; i++) {
            ItemStack s = mc.player.getInventory().getItem(i);
            if (s.is(ItemTags.AXES) && isUsable(s)) return i;
        }
        return -1;
    }

    private int findMace(boolean wantBreach, boolean wantDensity) {
        if (mc.player == null) return -1;
        int bestSlot = -1;
        int bestLvl = 0;
        for (int i = 0; i < 9; i++) {
            ItemStack s = mc.player.getInventory().getItem(i);
            if (!(s.getItem() instanceof MaceItem) || !isUsable(s)) continue;
            int lvl = 0;
            if (wantBreach) lvl = Utils.getEnchantmentLevel(s, Enchantments.BREACH);
            else if (wantDensity) lvl = Utils.getEnchantmentLevel(s, Enchantments.DENSITY);
            if (lvl > bestLvl) {
                bestLvl = lvl;
                bestSlot = i;
            }
        }
        return bestSlot;
    }

    private boolean isUsable(ItemStack stack) {
        return !antiBreak.get() || !stack.isDamageableItem() || (stack.getMaxDamage() - stack.getDamageValue()) > minDurability.get();
    }

    @Override
    public String getInfoString() {
        return lastSwap;
    }

    public enum Mode {
        Smart,
        Breach,
        Density
    }
}
