package com.nullarena;

import net.minecraft.block.entity.BannerPatterns;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.BannerPatternsComponent;
import net.minecraft.enchantment.Enchantments;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.item.equipment.trim.ArmorTrim;
import net.minecraft.item.equipment.trim.ArmorTrimMaterials;
import net.minecraft.item.equipment.trim.ArmorTrimPatterns;
import net.minecraft.item.equipment.trim.ArmorTrimMaterial;
import net.minecraft.registry.RegistryKey;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.DyeColor;

/** Vanilla-compatible NULL soldier kit based on the Unstable Universe wiki. */
final class NullEquipment {
    private NullEquipment() { }
    enum Rank { SOLDIER, GENERAL, COMMANDER }
    static void equip(ServerPlayerEntity bot, Rank rank) {
        bot.equipStack(EquipmentSlot.MAINHAND, sword(bot));
        bot.equipStack(EquipmentSlot.OFFHAND, shield(bot));
        bot.equipStack(EquipmentSlot.HEAD, armor(bot, Items.NETHERITE_HELMET, ArmorTrimMaterials.NETHERITE));
        bot.equipStack(EquipmentSlot.CHEST, armor(bot, Items.NETHERITE_CHESTPLATE, rank == Rank.COMMANDER ? ArmorTrimMaterials.QUARTZ : rank == Rank.GENERAL ? ArmorTrimMaterials.REDSTONE : ArmorTrimMaterials.NETHERITE));
        bot.equipStack(EquipmentSlot.LEGS, armor(bot, Items.NETHERITE_LEGGINGS, ArmorTrimMaterials.NETHERITE));
        bot.equipStack(EquipmentSlot.FEET, armor(bot, Items.NETHERITE_BOOTS, ArmorTrimMaterials.NETHERITE));
    }
    static java.util.List<ItemStack> kit(ServerPlayerEntity player, Rank rank) {
        RegistryKey<ArmorTrimMaterial> chest = rank == Rank.COMMANDER ? ArmorTrimMaterials.QUARTZ
            : rank == Rank.GENERAL ? ArmorTrimMaterials.REDSTONE : ArmorTrimMaterials.NETHERITE;
        return java.util.List.of(armor(player, Items.NETHERITE_HELMET, ArmorTrimMaterials.NETHERITE),
            armor(player, Items.NETHERITE_CHESTPLATE, chest),
            armor(player, Items.NETHERITE_LEGGINGS, ArmorTrimMaterials.NETHERITE),
            armor(player, Items.NETHERITE_BOOTS, ArmorTrimMaterials.NETHERITE), shield(player), sword(player));
    }
    private static ItemStack armor(ServerPlayerEntity bot, Item item, RegistryKey<ArmorTrimMaterial> material) {
        var registries = bot.getEntityWorld().getRegistryManager();
        ItemStack stack = new ItemStack(item);
        stack.set(DataComponentTypes.TRIM, new ArmorTrim(registries.getEntryOrThrow(material),
            registries.getEntryOrThrow(ArmorTrimPatterns.FLOW)));
        stack.addEnchantment(registries.getEntryOrThrow(Enchantments.PROTECTION), 4);
        stack.addEnchantment(registries.getEntryOrThrow(Enchantments.UNBREAKING), 3);
        return stack;
    }
    private static ItemStack sword(ServerPlayerEntity bot) {
        var registries = bot.getEntityWorld().getRegistryManager();
        ItemStack stack = new ItemStack(Items.NETHERITE_SWORD);
        stack.addEnchantment(registries.getEntryOrThrow(Enchantments.SHARPNESS), 3);
        stack.addEnchantment(registries.getEntryOrThrow(Enchantments.UNBREAKING), 3);
        return stack;
    }
    private static ItemStack shield(ServerPlayerEntity bot) {
        var registries = bot.getEntityWorld().getRegistryManager();
        ItemStack stack = new ItemStack(Items.SHIELD);
        stack.set(DataComponentTypes.BASE_COLOR, DyeColor.LIGHT_GRAY);
        stack.set(DataComponentTypes.BANNER_PATTERNS, new BannerPatternsComponent.Builder()
            .add(registries.getEntryOrThrow(BannerPatterns.BRICKS), DyeColor.BLACK)
            .add(registries.getEntryOrThrow(BannerPatterns.GRADIENT), DyeColor.BLACK)
            .add(registries.getEntryOrThrow(BannerPatterns.GRADIENT_UP), DyeColor.BLACK)
            .add(registries.getEntryOrThrow(BannerPatterns.STRIPE_DOWNRIGHT), DyeColor.BLACK)
            .add(registries.getEntryOrThrow(BannerPatterns.CIRCLE), DyeColor.WHITE)
            .add(registries.getEntryOrThrow(BannerPatterns.CURLY_BORDER), DyeColor.BLACK).build());
        stack.addEnchantment(registries.getEntryOrThrow(Enchantments.UNBREAKING), 3);
        stack.addEnchantment(registries.getEntryOrThrow(Enchantments.MENDING), 1);
        return stack;
    }
}
