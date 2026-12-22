/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.systems.modules.combat;

import meteordevelopment.meteorclient.events.entity.player.AttackEntityEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Categories;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.Utils;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.MaceItem;
import net.minecraft.world.item.enchantment.Enchantments;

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
        .description("Minimum target armor before prioritizing Breach.")
        .defaultValue(8.0)
        .min(0.0)
        .sliderRange(0.0, 30.0)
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
    private String lastSwap;

    public BreachSwap() {
        super(Categories.Combat, "breach-swap", "Swaps cleanly between Breach and Density maces on manual attacks.");
    }

    @Override
    public void onDeactivate() {
        restore();
        lastSwap = null;
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (restoreTimer > 0) {
            restoreTimer--;
            if (restoreTimer == 0) restore();
        }
    }

    @EventHandler
    private void onAttack(AttackEntityEvent event) {
        if (mc.player == null || !(event.entity instanceof LivingEntity target)) return;

        ItemStack held = mc.player.getMainHandItem();
        if (onlyFromWeapon.get() && !held.is(ItemTags.SWORDS) && !held.is(ItemTags.AXES) && !(held.getItem() instanceof MaceItem)) {
            return;
        }

        int slot = -1;
        String label = null;

        if (axeOnShield.get() && target.isBlocking()) {
            slot = findAxe();
            label = "AXE";
        }

        if (slot == -1) {
            boolean falling = !mc.player.onGround() && !mc.player.isFallFlying() && mc.player.fallDistance >= densityMinFall.get();
            double armor = target.getAttributeValue(Attributes.ARMOR);

            switch (mode.get()) {
                case Breach -> {
                    slot = findMace(true, false);
                    label = "BREACH";
                }
                case Density -> {
                    slot = findMace(false, true);
                    label = "DENSITY";
                }
                case Smart -> {
                    if (falling) {
                        slot = findMace(false, true);
                        label = "DENSITY";
                        if (slot == -1) {
                            slot = findMace(true, false);
                            label = "BREACH";
                        }
                    } else if (armor >= breachMinArmor.get()) {
                        slot = findMace(true, false);
                        label = "BREACH";
                    }
                }
            }
        }

        if (slot == -1 || slot == mc.player.getInventory().getSelectedSlot()) return;

        int current = mc.player.getInventory().getSelectedSlot();
        if (InvUtils.swap(slot, false)) {
            lastSwap = label;
            if (swapBack.get()) {
                if (previousSlot == -1) previousSlot = current;
                restoreTimer = Math.max(1, swapBackDelay.get());
            }
        }
    }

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
