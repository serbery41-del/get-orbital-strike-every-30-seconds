/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.systems.modules.combat;

import meteordevelopment.meteorclient.events.entity.player.AttackEntityEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Categories;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.entity.DamageUtils;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.MaceItem;

public class AutoWeapon extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    private final Setting<Weapon> weapon = sgGeneral.add(new EnumSetting.Builder<Weapon>()
        .name("weapon")
        .description("What type of weapon to prefer.")
        .defaultValue(Weapon.Sword)
        .build()
    );

    private final Setting<Integer> threshold = sgGeneral.add(new IntSetting.Builder()
        .name("threshold")
        .description("If the non-preferred weapon deals at least this much more damage, swap to it instead.")
        .defaultValue(4)
        .min(0)
        .sliderRange(0, 20)
        .build()
    );

    private final Setting<Boolean> preserveMaceFall = sgGeneral.add(new BoolSetting.Builder()
        .name("preserve-mace-fall")
        .description("Keeps your mace equipped when falling so a smash attack isn't interrupted.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> antiBreak = sgGeneral.add(new BoolSetting.Builder()
        .name("anti-break")
        .description("Prevents you from breaking your weapon.")
        .defaultValue(false)
        .build()
    );

    private final Setting<Integer> minDurability = sgGeneral.add(new IntSetting.Builder()
        .name("min-durability")
        .description("Minimum remaining durability required when anti-break is enabled.")
        .defaultValue(10)
        .min(1)
        .sliderRange(1, 100)
        .visible(antiBreak::get)
        .build()
    );

    public AutoWeapon() {
        super(Categories.Combat, "auto-weapon", "Finds the best weapon to use in your hotbar.");
    }

    @EventHandler
    private void onAttack(AttackEntityEvent event) {
        if (mc.player == null || !(event.entity instanceof LivingEntity livingEntity)) return;
        if (preserveMaceFall.get() && mc.player.fallDistance > 1.5 && !mc.player.isFallFlying()
            && mc.player.getMainHandItem().getItem() instanceof MaceItem) return;

        int slot = getBestWeapon(livingEntity);
        if (slot != -1) InvUtils.swap(slot, false);
    }

    private int getBestWeapon(LivingEntity target) {
        if (mc.player == null) return -1;
        int current = mc.player.getInventory().getSelectedSlot();
        int slotS = -1, slotA = -1;
        double damageS = Double.NEGATIVE_INFINITY, damageA = Double.NEGATIVE_INFINITY;

        for (int i = 0; i < 9; i++) {
            ItemStack stack = mc.player.getInventory().getItem(i);
            if (!isUsable(stack)) continue;

            if (stack.is(ItemTags.SWORDS)) {
                double dmg = DamageUtils.getAttackDamage(mc.player, target, stack);
                if (dmg > damageS) {
                    damageS = dmg;
                    slotS = i;
                }
            } else if (stack.is(ItemTags.AXES)) {
                double dmg = DamageUtils.getAttackDamage(mc.player, target, stack);
                if (dmg > damageA) {
                    damageA = dmg;
                    slotA = i;
                }
            }
        }

        if (slotS == -1 && slotA == -1) return current;
        if (slotS == -1) return slotA;
        if (slotA == -1) return slotS;

        if (weapon.get() == Weapon.Sword) {
            return (damageA - damageS) >= threshold.get() ? slotA : slotS;
        }
        return (damageS - damageA) >= threshold.get() ? slotS : slotA;
    }

    private boolean isUsable(ItemStack stack) {
        return !antiBreak.get() || !stack.isDamageableItem() || (stack.getMaxDamage() - stack.getDamageValue()) > minDurability.get();
    }

    public enum Weapon {
        Sword,
        Axe
    }
}
