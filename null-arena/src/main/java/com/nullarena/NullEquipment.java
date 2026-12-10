package com.nullarena;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.block.entity.BannerPatterns;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.BannerPatternsComponent;
import net.minecraft.component.type.InstrumentComponent;
import net.minecraft.component.type.LoreComponent;
import net.minecraft.component.type.NbtComponent;
import net.minecraft.component.type.PotionContentsComponent;
import net.minecraft.enchantment.Enchantments;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.item.Instrument;
import net.minecraft.item.Instruments;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.item.equipment.trim.ArmorTrim;
import net.minecraft.item.equipment.trim.ArmorTrimMaterial;
import net.minecraft.item.equipment.trim.ArmorTrimMaterials;
import net.minecraft.item.equipment.trim.ArmorTrimPatterns;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.potion.Potions;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.DyeColor;
import net.minecraft.util.Formatting;

/** Vanilla-compatible NULL soldier kit and custom squad gear based on the Unstable Universe wiki. */
final class NullEquipment {
    private NullEquipment() { }

    enum Rank { SOLDIER, GENERAL, COMMANDER }
    enum WeaponStyle { SWORD, AXE, MACE }
    enum HornVariant {
        DREAM(Instruments.DREAM_GOAT_HORN, "dream"),
        YEARN(Instruments.YEARN_GOAT_HORN, "yearn");

        final RegistryKey<Instrument> key;
        final String id;
        HornVariant(RegistryKey<Instrument> key, String id) {
            this.key = key;
            this.id = id;
        }
    }

    enum TrimStyle {
        DEFAULT(null),
        NETHERITE(ArmorTrimMaterials.NETHERITE),
        QUARTZ(ArmorTrimMaterials.QUARTZ),
        REDSTONE(ArmorTrimMaterials.REDSTONE),
        AMETHYST(ArmorTrimMaterials.AMETHYST),
        DIAMOND(ArmorTrimMaterials.DIAMOND),
        EMERALD(ArmorTrimMaterials.EMERALD),
        LAPIS(ArmorTrimMaterials.LAPIS);

        final RegistryKey<ArmorTrimMaterial> material;
        TrimStyle(RegistryKey<ArmorTrimMaterial> material) { this.material = material; }
    }

    static void equip(ServerPlayerEntity bot, Rank rank) {
        equip(bot, rank, WeaponStyle.SWORD, TrimStyle.DEFAULT);
    }

    static void equip(ServerPlayerEntity bot, Rank rank, WeaponStyle weapon, TrimStyle trim) {
        RegistryKey<ArmorTrimMaterial> base = trim == null || trim == TrimStyle.DEFAULT
            ? ArmorTrimMaterials.NETHERITE : trim.material;
        RegistryKey<ArmorTrimMaterial> chest = (trim == null || trim == TrimStyle.DEFAULT)
            ? (rank == Rank.COMMANDER ? ArmorTrimMaterials.QUARTZ
                : rank == Rank.GENERAL ? ArmorTrimMaterials.REDSTONE : ArmorTrimMaterials.NETHERITE)
            : trim.material;
        bot.equipStack(EquipmentSlot.MAINHAND, weapon(bot, weapon));
        bot.equipStack(EquipmentSlot.OFFHAND, shield(bot));
        bot.equipStack(EquipmentSlot.HEAD, armor(bot, Items.NETHERITE_HELMET, base));
        bot.equipStack(EquipmentSlot.CHEST, armor(bot, Items.NETHERITE_CHESTPLATE, chest));
        bot.equipStack(EquipmentSlot.LEGS, armor(bot, Items.NETHERITE_LEGGINGS, base));
        bot.equipStack(EquipmentSlot.FEET, armor(bot, Items.NETHERITE_BOOTS, base));

        // Stock the guard's tactical inventory with End Stone and combat potions in main inventory slots (9..18)
        // while keeping hotbar slots 1..8 empty so VexBot never swaps off its weapon or wedges drinking in combat.
        var inv = bot.getInventory();
        for (int slot = 1; slot <= 18; slot++) {
            inv.setStack(slot, ItemStack.EMPTY);
        }
        inv.setStack(9, new ItemStack(Items.END_STONE, 64));
        inv.setStack(10, PotionContentsComponent.createStack(Items.SPLASH_POTION, Potions.STRONG_HEALING));
        inv.setStack(11, PotionContentsComponent.createStack(Items.SPLASH_POTION, Potions.STRONG_HEALING));
        inv.setStack(12, PotionContentsComponent.createStack(Items.POTION, Potions.STRONG_STRENGTH));
        inv.setStack(13, PotionContentsComponent.createStack(Items.POTION, Potions.STRONG_SWIFTNESS));
        inv.setStack(14, PotionContentsComponent.createStack(Items.POTION, Potions.LONG_FIRE_RESISTANCE));
        inv.setStack(15, PotionContentsComponent.createStack(Items.SPLASH_POTION, Potions.STRONG_REGENERATION));
        if (rank != Rank.SOLDIER) {
            inv.setStack(16, PotionContentsComponent.createStack(Items.SPLASH_POTION, Potions.STRONG_TURTLE_MASTER));
            inv.setStack(17, new ItemStack(Items.END_STONE, 64));
        }
    }

    static void equipWeapon(ServerPlayerEntity bot, WeaponStyle style) {
        bot.equipStack(EquipmentSlot.MAINHAND, weapon(bot, style));
    }

    static List<ItemStack> kit(ServerPlayerEntity player, Rank rank) {
        return kit(player, rank, WeaponStyle.SWORD, TrimStyle.DEFAULT);
    }

    static List<ItemStack> kit(ServerPlayerEntity player, Rank rank, WeaponStyle weaponStyle, TrimStyle trim) {
        RegistryKey<ArmorTrimMaterial> base = trim == null || trim == TrimStyle.DEFAULT
            ? ArmorTrimMaterials.NETHERITE : trim.material;
        RegistryKey<ArmorTrimMaterial> chest = (trim == null || trim == TrimStyle.DEFAULT)
            ? (rank == Rank.COMMANDER ? ArmorTrimMaterials.QUARTZ
                : rank == Rank.GENERAL ? ArmorTrimMaterials.REDSTONE : ArmorTrimMaterials.NETHERITE)
            : trim.material;
        List<ItemStack> items = new ArrayList<>();
        items.add(armor(player, Items.NETHERITE_HELMET, base));
        items.add(armor(player, Items.NETHERITE_CHESTPLATE, chest));
        items.add(armor(player, Items.NETHERITE_LEGGINGS, base));
        items.add(armor(player, Items.NETHERITE_BOOTS, base));
        items.add(shield(player));
        items.add(weapon(player, weaponStyle == null ? WeaponStyle.SWORD : weaponStyle));
        items.add(new ItemStack(Items.END_STONE, 64));
        if (rank != Rank.SOLDIER) {
            items.add(new ItemStack(Items.END_STONE, 64));
        }
        items.add(PotionContentsComponent.createStack(Items.SPLASH_POTION, Potions.STRONG_HEALING));
        items.add(PotionContentsComponent.createStack(Items.SPLASH_POTION, Potions.STRONG_HEALING));
        items.add(PotionContentsComponent.createStack(Items.POTION, Potions.STRONG_STRENGTH));
        items.add(PotionContentsComponent.createStack(Items.POTION, Potions.STRONG_SWIFTNESS));
        items.add(PotionContentsComponent.createStack(Items.POTION, Potions.LONG_FIRE_RESISTANCE));
        items.add(PotionContentsComponent.createStack(Items.SPLASH_POTION, Potions.STRONG_REGENERATION));
        if (rank != Rank.SOLDIER) {
            items.add(PotionContentsComponent.createStack(Items.SPLASH_POTION, Potions.STRONG_TURTLE_MASTER));
        }
        return items;
    }

    static ItemStack makeHorn(ServerPlayerEntity player, HornVariant variant) {
        HornVariant chosen = variant == null ? HornVariant.DREAM : variant;
        RegistryEntry<Instrument> entry = player.getEntityWorld()
            .getRegistryManager().getEntryOrThrow(chosen.key);
        ItemStack horn = new ItemStack(Items.GOAT_HORN);
        horn.set(DataComponentTypes.INSTRUMENT, new InstrumentComponent(entry));
        NbtCompound marker = new NbtCompound();
        marker.putBoolean("null_arena_horn", true);
        marker.putString("null_arena_horn_variant", chosen.id);
        horn.set(DataComponentTypes.CUSTOM_DATA, NbtComponent.of(marker));
        horn.set(DataComponentTypes.CUSTOM_NAME, Text.literal("Horn of NULL"));
        horn.set(DataComponentTypes.LORE, new LoreComponent(List.of(
            Text.literal("Right-click at a player to focus your NULL squad.").formatted(Formatting.GRAY),
            Text.literal("Right-click empty air or sneak-use to rally guards.").formatted(Formatting.DARK_GRAY))));
        return horn;
    }

    static boolean isHorn(ItemStack stack) {
        NbtComponent data = stack.get(DataComponentTypes.CUSTOM_DATA);
        return stack.isOf(Items.GOAT_HORN) && data != null
            && data.copyNbt().getBoolean("null_arena_horn", false);
    }

    static RegistryEntry<Instrument> resolveHornInstrument(ServerPlayerEntity player, ItemStack stack) {
        var registries = player.getEntityWorld().getRegistryManager();
        InstrumentComponent comp = stack.get(DataComponentTypes.INSTRUMENT);
        if (comp != null) {
            var opt = comp.getInstrument(registries);
            if (opt.isPresent()) return opt.get();
        }
        NbtComponent data = stack.get(DataComponentTypes.CUSTOM_DATA);
        String variant = data == null ? "dream" : data.copyNbt().getString("null_arena_horn_variant", "dream");
        RegistryKey<Instrument> key = "yearn".equalsIgnoreCase(variant)
            ? Instruments.YEARN_GOAT_HORN : Instruments.DREAM_GOAT_HORN;
        return registries.getEntryOrThrow(key);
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

    private static ItemStack weapon(ServerPlayerEntity bot, WeaponStyle style) {
        var registries = bot.getEntityWorld().getRegistryManager();
        if (style == WeaponStyle.MACE) {
            ItemStack mace = new ItemStack(Items.MACE);
            mace.addEnchantment(registries.getEntryOrThrow(Enchantments.DENSITY), 3);
            mace.addEnchantment(registries.getEntryOrThrow(Enchantments.WIND_BURST), 1);
            mace.addEnchantment(registries.getEntryOrThrow(Enchantments.UNBREAKING), 3);
            return mace;
        }
        ItemStack stack = new ItemStack(style == WeaponStyle.AXE ? Items.NETHERITE_AXE : Items.NETHERITE_SWORD);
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
