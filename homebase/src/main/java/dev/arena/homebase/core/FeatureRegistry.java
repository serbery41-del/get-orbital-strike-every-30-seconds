package dev.arena.homebase.core;

import static dev.arena.homebase.core.Feature.Cat.*;
import static dev.arena.homebase.core.Feature.Setting.*;

import dev.arena.homebase.bots.BotMods;
import dev.arena.homebase.edit.EditMods;
import dev.arena.homebase.kits.KitMods;
import dev.arena.homebase.modes.*;
import dev.arena.homebase.modules.*;
import java.util.*;
import java.util.function.Supplier;

/** Every panel entry. Since 1.1 every entry is built; soon() stays for future placeholders (no factory, no switch). */
public final class FeatureRegistry {
    private final Map<String, Feature> byId = new LinkedHashMap<>();

    /** Global stacking rules for SMP modes (shown under Plugins, not counted as a feature). */
    public static final Feature STACKING = new Feature(PLUGINS, "stacking", "Stacking rules",
        "How SMP modes combine when more than one is on", "COMPARATOR", false, null, List.of(
            num("max_damage_percent", "Max damage multiplier (%)", 160, 100, 300),
            num("max_effect_level", "Max effect level from modes", 2, 1, 5),
            num("max_hearts", "Max hearts from all modes", 30, 10, 100),
            bool("snowball_guard", "Snowball guard (no rewards for farming weaker players)", true),
            num("farm_cooldown_minutes", "Same-victim reward cooldown (min)", 10, 0, 240),
            num("power_gap", "Power gap that blocks kill rewards", 12, 1, 100),
            choice("health_owner", "Who owns max hearts", "lifesteal", "lifesteal", "shared"),
            text("priority", "Mode priority (first wins)", "unstable,lifesteal,bliss,infuse,strength,trim,level,ranked,glitch"),
            bool("rotation", "Seasonal rotation", false),
            num("rotation_weeks", "Weeks per season", 4, 1, 52),
            text("rotation_sets", "Seasons (modes joined by +, seasons by |)", "lifesteal+ranked|bliss+trim|unstable+level|infuse+strength")));

    public FeatureRegistry() {
        combat(); items(); world(); players(); staff(); plugins(); kits(); bosses();
    }

    private void on(Feature.Cat c, String id, String name, String desc, String icon, boolean defOn, Supplier<? extends Mod> f, Feature.Setting... s) {
        if (byId.put(id, new Feature(c, id, name, desc, icon, defOn, f, List.of(s))) != null) throw new IllegalStateException("Duplicate " + id);
    }
    private void soon(Feature.Cat c, String id, String name, String desc, String icon) {
        if (byId.put(id, new Feature(c, id, name, desc, icon, false, null, List.of())) != null) throw new IllegalStateException("Duplicate " + id);
    }

    private void combat() {
        on(COMBAT, "bots", "Practice bots", "Fighting bots: stacked, archer, mace, spear, Slayer; easy, normal or hard", "PLAYER_HEAD", true, BotMods.Bots::new,
            num("max_bots", "Max bots on the server", 500, 1, 2000), num("budget_ms", "Bot AI time per tick (ms)", 6, 1, 20));
        on(COMBAT, "bot_armies", "Bot armies", "Spawn bot armies sized to what the server can handle", "IRON_SWORD", true, BotMods.Armies::new,
            num("army_cap", "Largest army", 200, 2, 1000), num("mspt_limit", "Refuse armies above this MSPT", 40, 10, 50));
        on(COMBAT, "totem_cooldown", "Totem cooldown", "Seconds before another totem can save you", "TOTEM_OF_UNDYING", false, CombatMods.TotemCooldown::new,
            num("seconds", "Cooldown (seconds)", 10, 1, 300));
        on(COMBAT, "totem_limit", "Totem limit", "Most totems a player can carry", "TOTEM_OF_UNDYING", false, CombatMods.TotemLimit::new,
            num("max", "Max totems", 2, 0, 36));
        on(COMBAT, "no_totems", "No totems", "Totems never pop", "BARRIER", false, CombatMods.NoTotems::new);
        on(COMBAT, "pearl_cooldown", "Pearl cooldown", "Longer ender pearl cooldown", "ENDER_PEARL", true, CombatMods.PearlCooldown::new,
            num("seconds", "Cooldown (seconds)", 3, 1, 120));
        on(COMBAT, "pearl_cannon", "Pearl cannons", "Allow or block TNT pearl cannons and stasis-chamber launches", "ENDER_PEARL", true, CombatMods.PearlCannon::new,
            choice("mode", "Pearl cannons", "block", "allow", "block"), num("max_distance", "Longest pearl teleport (blocks)", 160, 16, 2000));
        on(COMBAT, "mace_ban", "Mace ban", "Maces can't be crafted, held or used", "MACE", false, () -> new CombatMods.FixedBan("MACE"));
        on(COMBAT, "mace_damage_cap", "Mace damage cap", "Caps how hard a mace smash can hit", "MACE", true, () -> new CombatMods.WeaponCap("MACE"),
            num("cap", "Max damage per hit", 16, 1, 200));
        on(COMBAT, "mace_cooldown", "Mace cooldown", "Cooldown after every mace hit", "MACE", false, CombatMods.MaceCooldown::new,
            num("seconds", "Cooldown (seconds)", 5, 1, 120));
        on(COMBAT, "spear_ban", "Spear ban", "Spears can't be crafted, held or used", "TRIDENT", false, () -> new CombatMods.FixedBan("*_SPEAR"));
        on(COMBAT, "spear_damage_cap", "Spear damage cap", "Caps spear lunge damage", "TRIDENT", false, () -> new CombatMods.WeaponCap("*_SPEAR"),
            num("cap", "Max damage per hit", 12, 1, 200));
        on(COMBAT, "netherite_ban", "Netherite ban", "No netherite armour and/or tools", "NETHERITE_INGOT", false, CombatMods.NetheriteBan::new,
            choice("scope", "What is banned", "armour", "armour", "tools", "all"));
        on(COMBAT, "elytra_ban", "Elytra ban", "No elytra and no gliding", "ELYTRA", false, () -> new CombatMods.FixedBan("ELYTRA"));
        on(COMBAT, "crystal_ban", "Crystal ban", "End crystals can't be placed or carried", "END_CRYSTAL", false, () -> new CombatMods.FixedBan("END_CRYSTAL"));
        on(COMBAT, "crystal_damage_cap", "Crystal damage cap", "Caps end crystal explosion damage on players", "END_CRYSTAL", true, CombatMods.CrystalCap::new,
            num("cap", "Max damage", 20, 1, 200));
        on(COMBAT, "anchor_ban", "Anchor bombing off", "Respawn anchors can't be used outside the Nether", "RESPAWN_ANCHOR", true, CombatMods.AnchorBan::new);
        on(COMBAT, "bed_bombing_off", "Bed bombing off", "Beds can't be used in the Nether or End", "RED_BED", true, CombatMods.BedBombing::new);
        on(COMBAT, "tnt_minecart_ban", "TNT minecart ban", "TNT minecarts can't be crafted or placed", "TNT_MINECART", true, () -> new CombatMods.FixedBan("TNT_MINECART"));
        on(COMBAT, "combat_log", "Combat log", "Logging out while tagged kills you", "IRON_SWORD", true, CombatMods.CombatLog::new,
            num("seconds", "Tag length (seconds)", 20, 3, 120), choice("punish", "On logout while tagged", "kill", "kill", "none"), bool("broadcast", "Announce combat loggers", true));
        on(COMBAT, "combat_commands", "No commands in combat", "Blocks commands while combat-tagged", "COMMAND_BLOCK", true, CombatMods.CombatCommands::new,
            text("allowed", "Still allowed", "msg,tell,r,w,kit"));
        on(COMBAT, "combat_elytra", "No elytra in combat", "Blocks gliding while combat-tagged", "ELYTRA", true, CombatMods.CombatElytra::new);
        on(COMBAT, "no_pvp", "PvP off", "Turns player-vs-player damage off everywhere", "SHIELD", false, CombatMods.NoPvp::new);
        on(COMBAT, "max_damage", "Damage limit", "Caps any single hit on a player", "IRON_CHESTPLATE", false, CombatMods.MaxDamage::new,
            num("cap", "Max damage per hit", 20, 1, 200));
        on(COMBAT, "gapple_cooldown", "Golden apple cooldown", "Cooldown after eating a golden apple", "GOLDEN_APPLE", false, () -> new CombatMods.EatCooldown("GOLDEN_APPLE"),
            num("seconds", "Cooldown (seconds)", 10, 1, 300));
        on(COMBAT, "god_apple_ban", "God apple ban", "Enchanted golden apples are banned", "ENCHANTED_GOLDEN_APPLE", true, () -> new CombatMods.FixedBan("ENCHANTED_GOLDEN_APPLE"));
        on(COMBAT, "wind_charge_cooldown", "Wind charge cooldown", "Longer wind charge cooldown", "WIND_CHARGE", false, CombatMods.WindCooldown::new,
            num("seconds", "Cooldown (seconds)", 2, 1, 60));
        on(COMBAT, "kill_streaks", "Kill streaks", "Announces kill streaks", "SKELETON_SKULL", true, CombatMods.KillStreaks::new,
            text("announce_at", "Announce at", "3,5,10,20"));
        on(COMBAT, "newbie_protection", "New player protection", "New players can't fight or be hit for a while", "TURTLE_HELMET", true, CombatMods.NewbieProtection::new,
            num("minutes", "Protected playtime (minutes)", 30, 1, 600));
        on(COMBAT, "knockback", "Knockback tuning", "Scale how far hits knock players and mobs back", "SLIME_BALL", false, CombatItemExtras.Knockback::new,
            bool("players_only", "Only change knockback on players", true), num("horizontal", "Sideways knockback (%)", 100, 0, 300), num("vertical", "Upward knockback (%)", 100, 0, 300));
        on(COMBAT, "legacy_pvp", "1.8-style PvP", "No attack cooldown, so you can click as fast as you like", "STONE_SWORD", false, CombatItemExtras.LegacyPvp::new,
            bool("no_sweep", "No sweeping-edge hits", true));
        on(COMBAT, "shield_tuning", "Shield tuning", "How fast shields go up and how long axes disable them", "SHIELD", false, CombatItemExtras.ShieldTuning::new,
            num("block_delay", "Ticks before a raised shield blocks", 5, 0, 40), num("axe_ticks", "Axe disables a shield for (ticks)", 100, 0, 400));
        on(COMBAT, "vexbot", "VexBot bots", "Bots are run by the VexBot plugin when it's installed (real player bots)", "NETHERITE_SWORD", true, BotMods.VexBotBridge::new,
            choice("hard_preset", "VexBot preset for hard bots", "hard", "medium", "hard", "expert", "professional", "perfect"), bool("stats_off", "Turn VexBot's anonymous stats off", true));
        on(COMBAT, "duels", "Duels", "/duel a player with a kit; your inventory comes back after", "DIAMOND_SWORD", false, CombatItemExtras.Duels::new,
            text("kit", "Default duel kit (blank = own gear)", "pvp_smp"));
        on(COMBAT, "blood_moon", "Blood moon", "Stronger, faster monsters with extra loot: /homebase bloodmoon", "REDSTONE", false, ExtraMods.BloodMoon::new,
            num("chance", "Night chance (%)", 15, 0, 100), num("minutes", "Duration (minutes)", 10, 1, 60),
            num("damage_bonus", "Extra mob damage (%)", 35, 0, 200), num("loot_multiplier", "Loot multiplier", 2, 1, 5));
        on(COMBAT, "hit_freeze_frame", "Hit impact flash", "Silent crit & flash particles on heavy hits and totem pops", "BLAZE_POWDER", false, ScriptedExtras.HitFreezeFrame::new,
            num("min_damage", "Minimum hit damage", 10, 1, 100), bool("brief_slow", "Tiny slowness impact on big hits", false));
        on(COMBAT, "last_stand", "Last stand", "Brief Speed and Resistance burst at low health", "GOLDEN_APPLE", false, ExtraMods.LastStand::new,
            num("health", "Trigger health (half-hearts)", 8, 2, 18), num("seconds", "Burst length (s)", 5, 1, 30), num("cooldown", "Cooldown (s)", 45, 5, 600));
    }

    private void items() {
        on(ITEMS, "banned_items", "Banned items", "Your own list of items nobody can use", "BARRIER", true, ItemMods.BannedItems::new,
            text("items", "Items (comma separated, * wildcards ok)", "BEDROCK,BARRIER,COMMAND_BLOCK"));
        on(ITEMS, "item_limits", "Item limits", "Most of an item a player can carry", "CHEST", true, ItemMods.ItemLimits::new,
            text("limits", "ITEM:max, ...", "ENCHANTED_GOLDEN_APPLE:1,TOTEM_OF_UNDYING:3,COBWEB:32"));
        on(ITEMS, "enchant_limits", "Enchant limits", "Highest level allowed for each enchantment", "ENCHANTED_BOOK", true, ItemMods.EnchantLimits::new,
            text("limits", "ENCHANT:max, ...", "PROTECTION:3,SHARPNESS:4,POWER:4"));
        on(ITEMS, "disable_recipes", "Disabled recipes", "Items that can't be crafted", "CRAFTING_TABLE", false, ItemMods.DisableRecipes::new,
            text("items", "Items", "RESPAWN_ANCHOR"));
        on(ITEMS, "grappling_hook", "Grappling hook", "Fishing rod that pulls you forward: /homebase give grappling_hook", "FISHING_ROD", false, ExtraMods.GrapplingHook::new,
            num("cooldown", "Cooldown (s)", 3, 0, 60), num("power", "Pull power (tenths)", 12, 8, 25), bool("no_fall", "Block fall damage after launch", true));
        on(ITEMS, "auto_smelt", "Auto smelt", "Ores mined with a pickaxe drop smelted ingots with extra XP", "BLAST_FURNACE", false, ExtraMods.AutoSmelt::new,
            num("bonus_xp", "Bonus XP per ore", 1, 0, 10), bool("skip_silk", "Respect Silk Touch", true));
        on(ITEMS, "one_time_crafts", "One-time crafts", "Items that can only ever be crafted once on the server", "HEAVY_CORE", true, ItemMods.OneTimeCrafts::new,
            text("items", "Items", "MACE"));
        on(ITEMS, "potion_limits", "Potion limits", "Banned potion types", "POTION", true, ItemMods.PotionLimits::new,
            text("potions", "Potion types", "STRONG_STRENGTH,STRONG_HARMING,STRONG_TURTLE_MASTER"));
        on(ITEMS, "mending_off", "No mending", "Removes mending from villagers and loot chests", "ENCHANTED_BOOK", false, ItemMods.MendingOff::new);
        on(ITEMS, "durability", "Durability", "How fast gear wears out", "ANVIL", false, ItemMods.Durability::new,
            num("percent", "Wear speed (%)", 100, 10, 500));
        on(ITEMS, "netherite_upgrade_off", "No netherite upgrades", "Smithing tables can't make netherite gear", "SMITHING_TABLE", false, ItemMods.NetheriteUpgradeOff::new);
        on(ITEMS, "tipped_arrow_ban", "Tipped arrow ban", "Tipped arrows are banned", "TIPPED_ARROW", false, () -> new CombatMods.FixedBan("TIPPED_ARROW"));
        on(ITEMS, "shulker_limit", "Shulker limit", "Most shulker boxes a player can carry", "SHULKER_BOX", false, ItemMods.ShulkerLimit::new,
            num("max", "Max shulker boxes", 3, 0, 36));
        on(ITEMS, "recipe_editor", "Recipe editor", "Make crafting recipes in a chest GUI: /homebase recipe new <id>", "CRAFTER", false, CombatItemExtras.RecipeEditor::new);
        on(ITEMS, "custom_crafts", "Custom crafts", "Brand-new recipes typed as RESULT=ABC/DEF/GHI;A=ITEM", "CRAFTING_TABLE", false, CombatItemExtras.CustomCrafts::new,
            text("recipes", "Recipes (one per line or split by |)", "TRIDENT=  P/ P /S  ;P=PRISMARINE_SHARD;S=STICK|NAME_TAG=  S/ P /P  ;S=STRING;P=PAPER"));
        on(ITEMS, "anvil_cost_cap", "Anvil cost cap", "Caps anvil costs so 'Too expensive!' never shows", "ANVIL", false, CombatItemExtras.AnvilCostCap::new,
            num("cap", "Highest level cost", 39, 1, 100));
        on(ITEMS, "dupe_patches", "Dupe patches", "Blocks storage-minecart and book-size duplication tricks", "STRUCTURE_VOID", true, CombatItemExtras.DupePatches::new,
            bool("storage_carts", "Stop chest/hopper carts going through portals", true), num("max_book_chars", "Longest book (characters)", 12000, 500, 100000));
        on(ITEMS, "item_pictures", "SMP item pictures", "Custom textures for SMP items from your resource pack", "PAINTING", false, CombatItemExtras.ItemPictures::new,
            text("models", "Item models (tag=namespace:model, * = all)", "*=homebase:<tag>"), text("resource_pack", "Resource pack URL (blank = none)", ""),
            text("pack_sha1", "Resource pack SHA-1", ""), bool("required", "Kick players who refuse the pack", false));
        on(ITEMS, "loot_tables", "Loot tables", "Remove or add items in chest (and mob) loot", "CHEST_MINECART", false, CombatItemExtras.LootTables::new,
            bool("mob_drops", "Also change mob drops", false), text("remove", "Never in loot", "ENCHANTED_GOLDEN_APPLE"), text("add", "Extra loot ITEM:amount:chance%", "DIAMOND:1:10,GOLDEN_APPLE:1:25"));
    }

    private void world() {
        on(WORLD, "world_edit", "World Edit", "Wooden-axe wand, //set //copy //paste //undo, shapes and brushes", "WOODEN_AXE", true, EditMods.WorldEdit::new,
            num("max_ms", "Time per tick (ms, max 30)", 30, 1, 30), num("max_blocks", "Max blocks per edit", 1_000_000, 1000, 10_000_000), num("history", "Undo steps per player", 10, 1, 50));
        on(WORLD, "schematics", "Schematics", "Load .litematic files (Null Capital included) and paste them", "STRUCTURE_BLOCK", true, EditMods.Schematics::new,
            num("paste_limit", "Max blocks per paste", 3_000_000, 1000, 20_000_000));
        on(WORLD, "pregen", "Pregen", "Generate chunks ahead of time without lagging", "GRASS_BLOCK", true, WorldMods.Pregen::new,
            num("radius", "Default radius (chunks)", 50, 1, 2000), num("parallel", "Chunks in flight", 8, 1, 64));
        on(WORLD, "gamerules", "Gamerules", "Every gamerule on one page", "COMMAND_BLOCK", true, WorldMods.GameRules::new,
            bool("all_worlds", "Apply to all worlds", true));
        on(WORLD, "world_border", "World border", "Border size and centre", "STRUCTURE_VOID", false, WorldMods.Border::new,
            text("world", "World", "world"), num("size", "Size (blocks)", 10000, 16, 60_000_000), num("center_x", "Centre X", 0, -30_000_000, 30_000_000), num("center_z", "Centre Z", 0, -30_000_000, 30_000_000));
        on(WORLD, "border_shrink", "Border shrink", "Shrinks the border over time once turned on", "BARRIER", false, WorldMods.BorderShrink::new,
            text("world", "World", "world"), num("target", "Final size", 500, 16, 60_000_000), num("minutes", "Over (minutes)", 60, 1, 10080));
        on(WORLD, "vein_miner", "Vein miner", "Sneak-mine a whole ore vein", "DIAMOND_PICKAXE", false, () -> new WorldMods.VeinMiner(false),
            num("max", "Max blocks", 64, 2, 512), bool("sneak", "Only while sneaking", true));
        on(WORLD, "tree_feller", "Tree feller", "Sneak-chop a whole tree", "DIAMOND_AXE", false, () -> new WorldMods.VeinMiner(true),
            num("max", "Max blocks", 128, 2, 512), bool("sneak", "Only while sneaking", true));
        on(WORLD, "villager_no_trade", "Villager trading off", "Villagers and wandering traders won't trade", "EMERALD", false, WorldMods.VillagerNoTrade::new);
        on(WORLD, "mob_cap", "Mob cap per chunk", "Stops spawns in crowded chunks", "ZOMBIE_HEAD", true, WorldMods.MobCap::new,
            num("per_chunk", "Max mobs per chunk", 40, 1, 500));
        on(WORLD, "no_phantoms", "No phantoms", "Phantoms don't spawn", "PHANTOM_MEMBRANE", false, () -> new WorldMods.NoSpawn("PHANTOM"));
        on(WORLD, "no_creeper_grief", "No creeper grief", "Creepers don't break blocks", "CREEPER_HEAD", false, () -> new WorldMods.NoExplodeGrief("CREEPER"));
        on(WORLD, "no_enderman_grief", "No enderman grief", "Endermen don't pick up blocks", "ENDER_EYE", false, WorldMods.NoEndermanGrief::new);
        on(WORLD, "no_ghast_grief", "No ghast grief", "Ghast fireballs don't break blocks", "FIRE_CHARGE", false, () -> new WorldMods.NoExplodeGrief("FIREBALL"));
        on(WORLD, "no_wither_build", "No wither building", "Players can't build withers", "WITHER_SKELETON_SKULL", false, WorldMods.NoWitherBuild::new);
        on(WORLD, "end_disabled", "End closed", "End portals don't work", "END_PORTAL_FRAME", false, () -> new WorldMods.PortalBlock("THE_END"));
        on(WORLD, "nether_disabled", "Nether closed", "Nether portals don't work", "OBSIDIAN", false, () -> new WorldMods.PortalBlock("NETHER"));
        on(WORLD, "crop_trample_off", "No crop trampling", "Farmland can't be trampled", "FARMLAND", true, WorldMods.CropTrample::new);
        on(WORLD, "ice_melt_off", "No ice melt", "Ice and snow don't melt", "ICE", false, WorldMods.IceMelt::new);
        on(WORLD, "fire_spread_off", "No fire spread", "Fire doesn't spread or burn blocks", "FLINT_AND_STEEL", false, WorldMods.FireSpread::new);
        on(WORLD, "random_tp", "Random teleport", "/rtp to a random safe spot", "COMPASS", false, WorldMods.RandomTp::new,
            num("radius", "Radius (blocks)", 5000, 100, 1_000_000), num("cooldown", "Cooldown (seconds)", 300, 0, 86400));
        on(WORLD, "weather_lock", "Weather lock", "Keeps the weather clear", "SUNFLOWER", false, WorldMods.WeatherLock::new);
        on(WORLD, "ground_item_cleanup", "Ground item cleanup", "Clears dropped items on a timer", "HOPPER", false, WorldMods.ItemCleanup::new,
            num("minutes", "Every (minutes)", 10, 1, 120), bool("warn", "Warn 30s before", true));
        on(WORLD, "broken_worlds", "Broken worlds", "Unstable-style maps: broken worlds, war front, arenas and more", "CRYING_OBSIDIAN", false, WorldMods.BrokenWorlds::new);
        on(WORLD, "villager_discount_cap", "Villager discount cap", "Limits zombie-cure and hero discounts", "EMERALD", false, WorldExtras.VillagerDiscountCap::new,
            num("max_percent", "Biggest discount (% of the price)", 50, 0, 100));
        on(WORLD, "villager_mover", "Villager mover", "Sneak + right-click a villager to carry it as an item", "LEAD", false, WorldExtras.VillagerMover::new);
        on(WORLD, "end_open_timer", "End opening timer", "The End stays closed until a set time", "CLOCK", false, WorldExtras.EndOpenTimer::new,
            text("opens_at", "Opens at (yyyy-MM-dd HH:mm, server time)", "2027-01-01 18:00"));
        on(WORLD, "spawn_region", "Spawn region", "No building, chest raiding, PvP or explosions near spawn", "BEACON", false, WorldExtras.SpawnRegion::new,
            num("radius", "Radius (blocks)", 48, 4, 1000), bool("allow_use", "Let players open chests and doors there", false));
        on(WORLD, "mob_stacking", "Mob stacking", "Naturally spawned mobs merge into one with a count", "SPAWNER", false, WorldExtras.MobStacking::new,
            num("radius", "Merge radius (blocks)", 6, 1, 32), num("max", "Biggest stack", 25, 2, 500));
        on(WORLD, "hopper_limiter", "Hopper limiter", "Most hoppers (and hopper carts) in one chunk", "HOPPER", false, WorldExtras.HopperLimiter::new,
            num("per_chunk", "Hoppers per chunk", 64, 1, 1024));
        on(WORLD, "redstone_limiter", "Redstone limiter", "Pauses redstone in chunks that update too fast", "REDSTONE", false, WorldExtras.RedstoneLimiter::new,
            num("per_second", "Redstone updates per chunk per second", 2000, 50, 100000));
        on(WORLD, "spawner_pickup", "Spawner pickup", "Mine spawners with Silk Touch and keep the mob", "SPAWNER", false, WorldExtras.SpawnerPickup::new,
            bool("no_silk", "Any pickaxe works (no Silk Touch needed)", false));
        on(WORLD, "chunk_loaders", "Chunk loaders", "Keep chosen chunks loaded: /homebase chunkloader add", "LODESTONE", false, WorldExtras.ChunkLoaders::new,
            num("max", "Most loaded chunks", 16, 1, 256));
        on(WORLD, "custom_ores", "Custom ores", "Extra ore veins in newly generated chunks", "DEEPSLATE_DIAMOND_ORE", false, WorldExtras.CustomOres::new,
            text("ores", "ORE:veins per chunk:min Y:max Y", "DEEPSLATE_DIAMOND_ORE:1:-60:-20,IRON_ORE:2:0:64"));
        on(WORLD, "fast_leaf_decay", "Fast leaf decay", "Leaves vanish within seconds after you cut a tree", "OAK_LEAVES", true, WorldExtras.FastLeafDecay::new);
        on(WORLD, "structure_toggles", "Structure toggles", "Stop chosen structures generating in new chunks", "MOSSY_COBBLESTONE", false, WorldExtras.StructureToggles::new,
            text("blocked", "Blocked structures (ids)", "ancient_city"));
        on(WORLD, "mob_heads", "Mob heads", "Zombies, skeletons, creepers and more can drop their heads", "CREEPER_HEAD", false, WorldExtras.MobHeads::new,
            num("percent", "Drop chance (%)", 5, 1, 100));
        on(WORLD, "supply_drops", "Supply drops", "Loot crates drop from the sky with flare particles: /homebase supplydrop", "CHEST", false, ExtraMods.SupplyDrops::new,
            num("minutes", "Every (minutes)", 30, 1, 360), num("radius", "Radius from spawn (blocks)", 250, 20, 5000),
            text("loot", "Loot ITEM:max, ...", "DIAMOND:6,GOLDEN_APPLE:6,ENDER_PEARL:8,TOTEM_OF_UNDYING:1,NETHERITE_INGOT:1"));
        on(WORLD, "no_wither_grief", "No wither grief", "Stops natural withers and skulls breaking blocks (cannons bypass)", "WITHER_ROSE", false, ScriptedExtras.NoWitherGrief::new);
        on(WORLD, "auto_torch", "Auto torch", "Places a torch from your inventory when mining in the dark", "TORCH", false, ScriptedExtras.AutoTorch::new,
            num("max_light", "Max light level", 6, 0, 15));
    }

    private void players() {
        on(PLAYERS, "homes", "Homes", "/sethome, /home, /delhome, /homes", "RED_BED", true, PlayerMods.Homes::new, num("max", "Homes per player", 3, 1, 50));
        on(PLAYERS, "spawn", "Spawn", "/spawn and /setspawn", "BEACON", true, PlayerMods.Spawn::new);
        on(PLAYERS, "tpa", "Teleport requests", "/tpa, /tpaccept, /tpdeny", "ENDER_EYE", true, PlayerMods.Tpa::new, num("timeout", "Request timeout (seconds)", 60, 10, 600));
        on(PLAYERS, "back", "Back", "/back to where you died", "RECOVERY_COMPASS", false, PlayerMods.Back::new);
        on(PLAYERS, "trust", "Trust list", "/trust allies so you can't hurt each other", "WHITE_BANNER", true, PlayerMods.Trust::new);
        on(PLAYERS, "nicknames", "Nicknames", "/nick in chat and tab", "NAME_TAG", false, PlayerMods.Nicknames::new, num("max_length", "Max length", 16, 3, 32));
        on(PLAYERS, "death_chests", "Death chests", "Your items go into a locked chest when you die", "CHEST", true, PlayerMods.DeathChests::new,
            num("unlock_minutes", "Anyone can open after (minutes)", 15, 1, 1440));
        on(PLAYERS, "tab_list", "Tab list", "Header and footer with TPS and players", "OAK_SIGN", true, PlayerMods.TabList::new,
            text("header", "Header (MiniMessage)", "<light_purple><bold>Homebase SMP</bold></light_purple>"),
            text("footer", "Footer (MiniMessage)", "<gray>TPS <white><tps></white> · <white><online></white> online · ping <white><ping></white>ms</gray>"));
        on(PLAYERS, "join_message", "Join message", "Custom join message", "OAK_DOOR", true, () -> new PlayerMods.JoinQuit(true),
            text("text", "Message (MiniMessage)", "<green>+</green> <gray><player></gray>"));
        on(PLAYERS, "quit_message", "Quit message", "Custom quit message", "IRON_DOOR", true, () -> new PlayerMods.JoinQuit(false),
            text("text", "Message (MiniMessage)", "<red>-</red> <gray><player></gray>"));
        on(PLAYERS, "motd", "MOTD", "Server list message", "PAINTING", true, PlayerMods.Motd::new,
            text("line1", "Line 1", "<gradient:#a855f7:#6366f1><bold>Homebase SMP</bold></gradient>"), text("line2", "Line 2", "<gray>Survival · read /kit rules"));
        on(PLAYERS, "first_join_kit", "First join kit", "Items new players start with", "BUNDLE", false, PlayerMods.FirstJoinKit::new,
            text("items", "ITEM:amount, ...", "STONE_SWORD:1,BREAD:16"));
        on(PLAYERS, "keep_xp", "Keep XP", "Players keep their levels on death", "EXPERIENCE_BOTTLE", false, PlayerMods.KeepXp::new);
        on(PLAYERS, "no_fall_damage", "No fall damage", "Disables fall damage for survival players", "FEATHER", false, ScriptedExtras.NoFallDamage::new,
            num("min_blocks", "Ignore falls above (blocks)", 0, 0, 100));
        on(PLAYERS, "no_hunger", "No hunger", "Keeps hunger and saturation full", "COOKED_BEEF", false, ScriptedExtras.NoHunger::new);
        on(PLAYERS, "keep_inventory", "Keep inventory", "Keep items and XP on death without touching gamerules", "CHEST", false, ScriptedExtras.KeepInventory::new,
            bool("keep_xp", "Also keep XP", true));
        on(PLAYERS, "instant_respawn", "Instant respawn", "Respawn immediately with zero death-screen delay", "TOTEM_OF_UNDYING", false, ScriptedExtras.InstantRespawn::new);
        on(PLAYERS, "double_jump", "Double jump", "Smooth survival double jump", "RABBIT_FOOT", false, ScriptedExtras.DoubleJump::new,
            num("power", "Power (tenths)", 12, 5, 30), num("cooldown", "Cooldown (seconds)", 2, 0, 30), bool("no_fall", "Safe fall after jump", true));
        on(PLAYERS, "no_void_death", "No void death", "Saves players who fall into the void back to spawn", "ENDER_PEARL", false, ScriptedExtras.NoVoidDeath::new,
            num("depth", "Blocks below min height", 4, 0, 64));
        on(PLAYERS, "hide_death_messages", "Hide death messages", "No death messages in chat", "SKELETON_SKULL", false, PlayerMods.HideDeaths::new);
        on(PLAYERS, "player_heads", "Player heads", "Players drop their head when killed by a player", "PLAYER_HEAD", false, PlayerMods.PlayerHeads::new);
        on(PLAYERS, "sleep_percentage", "Sleep percentage", "Share of players needed to skip the night", "WHITE_BED", true, PlayerMods.SleepPercent::new,
            num("percent", "Percent", 50, 0, 100));
        on(PLAYERS, "chat_format", "Chat format", "How chat lines look", "WRITABLE_BOOK", false, PlayerMods.ChatFormat::new,
            text("format", "Format (MiniMessage)", "<name> <dark_gray>»</dark_gray> <message>"));
        on(PLAYERS, "playtime", "Playtime", "/playtime", "CLOCK", true, PlayerMods.Playtime::new);
        on(PLAYERS, "coords_hud", "Coordinates HUD", "/coords shows your position above the hotbar", "COMPASS", false, PlayerMods.CoordsHud::new);
        on(PLAYERS, "overhead_nicks", "Overhead nicknames", "Nicknames from /nick float above heads", "NAME_TAG", false, PlayerExtras.OverheadNicks::new,
            text("format", "Format (MiniMessage: <nick> <name>)", "<white><nick></white>"));
        on(PLAYERS, "skin", "/skin", "Copy another player's skin with /skin <player>", "ARMOR_STAND", false, PlayerExtras.Skin::new,
            bool("mojang_lookup", "Look up offline players' skins from Mojang", false));
        on(PLAYERS, "teams", "Teams", "/teams: team chat, team home and no friendly fire", "BLUE_BANNER", false, PlayerExtras.Teams::new,
            num("max_size", "Players per team", 6, 2, 50), bool("friendly_fire", "Teammates can hurt each other", false));
        on(PLAYERS, "afk", "AFK", "Marks idle players AFK in tab; /afk", "LIGHT_GRAY_BED", true, PlayerExtras.Afk::new,
            num("minutes", "AFK after (minutes)", 5, 1, 120), num("kick_minutes", "Kick after (minutes, 0 = never)", 0, 0, 600), bool("announce", "Announce in chat", false));
        on(PLAYERS, "sit", "Sit", "Right-click stairs or slabs (or /sit) to sit", "OAK_STAIRS", true, PlayerExtras.Sit::new);
        on(PLAYERS, "scoreboard", "Sidebar scoreboard", "A live sidebar with your own lines", "ITEM_FRAME", false, PlayerExtras.Sidebar::new,
            text("title", "Title (MiniMessage)", "<gradient:#a855f7:#6366f1><bold>Homebase</bold></gradient>"),
            text("lines", "Lines split by | (<player> <online> <tps> <ping> <kills> <deaths> <world>)", "<gray>Player <white><player>|<gray>Online <white><online>|<gray>Kills <white><kills>|<gray>Deaths <white><deaths>|<gray>TPS <white><tps>"));
        on(PLAYERS, "welcome_book", "Welcome book", "A book with your server's info on first join", "WRITTEN_BOOK", false, PlayerExtras.WelcomeBook::new,
            text("title", "Book title", "Welcome!"), text("author", "Author", "Staff"),
            text("pages", "Pages split by | (MiniMessage)", "<bold>Welcome!</bold><newline><newline>Read /kit rules before you start.|Have fun and be nice."), bool("every_join", "Give it on every join", false));
        on(PLAYERS, "player_shops", "Player shops", "Chest shops: /shop sell while looking at your chest", "BARREL", false, PlayerExtras.PlayerShops::new,
            num("max_shops", "Shops per player", 5, 1, 100));
        on(PLAYERS, "private_vaults", "Private vaults", "/pv opens extra storage pages", "ENDER_CHEST", false, PlayerExtras.PrivateVaults::new,
            num("vaults", "Vaults per player", 2, 1, 20), num("rows", "Rows per vault", 3, 1, 6));
        on(PLAYERS, "trash", "Trash", "/trash: a bin that deletes what you leave in it", "COMPOSTER", true, PlayerExtras.Trash::new);
        on(PLAYERS, "portable_crafting", "Portable crafting", "/craft, /stonecutter, /smithing (and optional /anvil, /enderchest)", "CRAFTING_TABLE", false, PlayerExtras.PortableCrafting::new,
            bool("anvil", "Allow /anvil", false), bool("enderchest", "Allow /enderchest", false));
        on(PLAYERS, "death_coords", "Death coordinates", "Tells you where you died", "RECOVERY_COMPASS", true, PlayerExtras.DeathCoords::new);
        on(PLAYERS, "bounties", "Bounties", "/bounty <player> <amount>: the killer collects", "SKELETON_SKULL", false, PlayerExtras.Bounties::new,
            text("currency", "Currency item", "DIAMOND"), num("min", "Smallest bounty", 5, 1, 1000));
        on(PLAYERS, "player_warps", "Player warps", "Public warps players share: /pwarp set|del|list|<name>", "ENDER_PEARL", false, ExtraMods.PlayerWarps::new,
            num("max_per_player", "Max warps per player", 3, 1, 50), num("cooldown", "Teleport cooldown (s)", 10, 0, 300));
    }

    private void staff() {
        on(STAFF, "bans", "Bans", "/hban and /hunban with time limits", "IRON_BARS", true, StaffMods.Bans::new);
        on(STAFF, "mutes", "Mutes", "/hmute and /hunmute", "BOOK", true, StaffMods.Mutes::new);
        on(STAFF, "kicks", "Kicks", "/hkick with a reason", "LEATHER_BOOTS", true, StaffMods.Kicks::new);
        on(STAFF, "warnings", "Warnings", "/hwarn, with an automatic ban after too many", "YELLOW_BANNER", true, StaffMods.Warnings::new,
            num("auto_ban_at", "Auto-ban at warnings (0 = never)", 3, 0, 50), text("auto_ban_for", "Auto-ban length", "1d"));
        on(STAFF, "history", "Punishment history", "/history <player>", "KNOWLEDGE_BOOK", true, StaffMods.History::new);
        on(STAFF, "vanish", "Vanish", "/vanish hides you from players", "GLASS", true, StaffMods.Vanish::new);
        on(STAFF, "staff_mode", "Staff mode", "/staffmode stores your inventory and gives creative + vanish", "COMPASS", true, StaffMods.StaffMode::new);
        on(STAFF, "freeze", "Freeze", "/freeze stops a player moving", "PACKED_ICE", true, StaffMods.Freeze::new);
        on(STAFF, "invsee", "Invsee", "/invsee opens a player's inventory", "CHEST", true, StaffMods.Invsee::new);
        on(STAFF, "endersee", "Endersee", "/endersee opens a player's ender chest", "ENDER_CHEST", true, StaffMods.Endersee::new);
        on(STAFF, "grief_log", "Grief log", "Logs block breaks, places and chest opens; /homebase grief", "SPYGLASS", true, StaffMods.GriefLog::new,
            num("radius", "Lookup radius", 8, 1, 64), num("memory", "Entries kept in memory", 200_000, 1000, 2_000_000));
        on(STAFF, "xray_alerts", "X-ray alerts", "Tells staff about suspicious diamond and debris mining", "DIAMOND_ORE", true, StaffMods.XrayAlerts::new,
            num("threshold", "Ores in 5 minutes", 16, 2, 200));
        on(STAFF, "command_spy", "Command spy", "Staff see players' commands", "ENDER_EYE", false, StaffMods.CommandSpy::new);
        on(STAFF, "staff_chat", "Staff chat", "/sc private staff chat", "WRITABLE_BOOK", true, StaffMods.StaffChat::new);
        on(STAFF, "chat_filter", "Chat filter", "Blocks or stars out words", "PAPER", false, StaffMods.ChatFilter::new,
            text("words", "Words", "badword1,badword2"), choice("mode", "Action", "censor", "censor", "block"));
        on(STAFF, "slow_chat", "Slow chat", "Seconds between messages", "SLIME_BALL", false, StaffMods.SlowChat::new, num("seconds", "Seconds", 3, 1, 600));
        on(STAFF, "clear_chat", "Clear chat", "/clearchat", "SPONGE", true, StaffMods.ClearChat::new);
        on(STAFF, "announcements", "Announcements", "Rotating timed messages", "BELL", false, StaffMods.Announcements::new,
            num("minutes", "Every (minutes)", 10, 1, 240), text("messages", "Messages (split with |)", "<light_purple>Read the rules with /kit rules|<gray>Be nice, have fun"));
        on(STAFF, "broadcast", "Broadcast", "/bc server-wide message", "GOAT_HORN", true, StaffMods.Broadcast::new);
        on(STAFF, "maintenance", "Maintenance mode", "Only staff can join while on", "REDSTONE_TORCH", false, StaffMods.Maintenance::new,
            text("message", "Kick message", "We're doing maintenance - back soon!"));
        on(STAFF, "alt_alerts", "Alt alerts", "Tells staff when accounts share a connection", "PLAYER_HEAD", true, StaffMods.AltAlerts::new);
        on(STAFF, "command_blocker", "Command blocker", "Hides plugin and version commands from players", "STRUCTURE_VOID", true, StaffMods.CommandBlocker::new,
            text("commands", "Blocked", "pl,plugins,ver,version,about,icanhasbukkit,?,help"));
        on(STAFF, "staff_list", "Staff list", "/staff shows online staff", "PLAYER_HEAD", true, StaffMods.StaffList::new);
        on(STAFF, "lag_report", "Lag report", "/homebase lag: TPS, MSPT, entities, bots, edits", "CLOCK", true, StaffMods.LagReport::new);
        on(STAFF, "backups", "Backups", "/homebase backup zips Homebase data (and worlds if you want)", "CHEST_MINECART", true, StaffMods.Backups::new,
            num("keep", "Backups to keep", 5, 1, 100), bool("worlds", "Include worlds", false), num("hours", "Automatic every (hours, 0 = off)", 0, 0, 168));
        on(STAFF, "anticheat_fly", "Anti-cheat: fly", "Alerts staff when someone hovers or climbs in mid-air", "FEATHER", false, StaffExtras.AntiFly::new,
            num("air_ticks", "Moves in the air before a flag", 14, 8, 60), num("alert_every", "Alert every N violations", 5, 1, 50), bool("setback", "Pull them back to the ground", false));
        on(STAFF, "anticheat_reach", "Anti-cheat: reach", "Alerts staff about hits from too far away", "STICK", false, StaffExtras.AntiReach::new,
            num("margin_tenths", "Extra reach allowed (tenths of a block)", 6, 0, 30), num("alert_every", "Alert every N violations", 3, 1, 50), bool("cancel", "Cancel the hit", false));
        on(STAFF, "anticheat_speed", "Anti-cheat: speed", "Alerts staff about moving faster than possible", "SUGAR", false, StaffExtras.AntiSpeed::new,
            num("max_blocks_per_second_tenths", "Top speed (tenths of a block per second)", 95, 50, 500), num("alert_every", "Alert every N violations", 5, 1, 50));
        on(STAFF, "anticheat_autoclick", "Anti-cheat: autoclicker", "Alerts staff about too many clicks per second", "STONE_BUTTON", false, StaffExtras.AntiAutoclick::new,
            num("max_cps", "Clicks per second allowed", 20, 8, 50), num("alert_every", "Alert every N violations", 10, 1, 100), bool("cancel", "Cancel hits above the limit", false));
        on(STAFF, "events", "Events", "Open an event; players /event join to go there", "FIREWORK_ROCKET", false, StaffExtras.Events::new,
            bool("return_on_stop", "Send players back when it ends", true));
        on(STAFF, "koth", "King of the Hill", "Hold the hill alone to win: /homebase koth", "GOLDEN_HELMET", false, StaffExtras.Koth::new,
            num("radius", "Hill radius (blocks)", 5, 2, 50), num("capture_seconds", "Seconds to capture", 120, 10, 1800), num("max_minutes", "Ends after (minutes)", 30, 1, 240),
            text("reward", "Reward ITEM:amount", "DIAMOND:16,GOLDEN_APPLE:8"));
        on(STAFF, "reports", "Reports", "/report players; staff see them right away", "WRITABLE_BOOK", true, StaffExtras.Reports::new,
            num("cooldown", "Seconds between reports", 60, 0, 3600));
        on(STAFF, "ip_bans", "IP bans", "/hipban bans a connection (stored as a salted hash)", "IRON_DOOR", false, StaffExtras.IpBans::new);
        on(STAFF, "block_rollback", "Block rollback", "Undo a player's blocks from the Grief log: /homebase undo", "CLOCK", false, StaffExtras.BlockRollback::new,
            num("ms_per_tick", "Time per tick (ms)", 5, 1, 30));
        on(STAFF, "discord_bridge", "Discord bridge", "Sends chat, joins and deaths to a Discord webhook", "NOTE_BLOCK", false, StaffExtras.DiscordBridge::new,
            text("webhook", "Webhook URL", ""), text("name", "Name in Discord", "Minecraft"), bool("chat", "Chat", true), bool("joins", "Joins and leaves", true),
            bool("deaths", "Deaths", true), bool("start_stop", "Server start and stop", true));
        on(STAFF, "log_export", "Log export", "Zip grief logs, punishments and reports: /homebase export", "PAPER", false, StaffExtras.LogExport::new,
            num("days", "Days to include", 7, 1, 365));
        on(STAFF, "silent_join", "Silent join/quit", "Hides join and leave messages for clean filming", "GHAST_TEAR", false, ScriptedExtras.SilentJoin::new,
            bool("all_players", "Hide for all players (not just admins)", false));
    }

    private void plugins() {
        on(PLUGINS, "strength", "Strength SMP", "Kills raise your strength, deaths lower it", "BLAZE_POWDER", false, StrengthMode::new,
            num("min", "Lowest strength", -3, -10, 0), num("max", "Highest strength", 5, 1, 20), num("percent", "Damage per level (%)", 6, 1, 25),
            text("bans", "Banned while this mode is on", ""));
        on(PLUGINS, "bliss", "Bliss SMP", "Gems with two tiers, two ultimate gems and energy", "AMETHYST_SHARD", false, BlissMode::new,
            num("start_energy", "Starting energy", 5, 1, 10), num("cooldown1", "Gem ability cooldown (s)", 60, 5, 600), num("cooldown2", "Ultimate gem cooldown (s)", 90, 5, 600),
            bool("starter", "Give a random gem on first join", true),
            text("bans", "Banned while this mode is on", ""));
        on(PLUGINS, "unstable", "Unstable SMP", "Orbital strike rods, the Totem of Null, armies and broken worlds", "CRYING_OBSIDIAN", false, UnstableMode::new,
            num("nuke_cd", "Nuke cooldown (s)", 0, 0, 3600), num("stab_cd", "Stab cooldown (s)", 0, 0, 3600), num("dogs_cd", "Dogs cooldown (s)", 0, 0, 3600),
            num("nuke_tnt", "Nuke TNT cap", 300, 10, 1000), num("dogs", "Dogs per strike", 50, 1, 100), num("stab_tnt", "Stab TNT cap", 96, 8, 192),
            text("bans", "Banned while this mode is on", ""));
        on(PLUGINS, "glitch", "Glitch SMP", "Random glitches hit the server", "STRUCTURE_VOID", false, GlitchMode::new,
            num("minutes", "Every (minutes)", 15, 1, 240), text("events", "Glitches", "levitate,shuffle,phase,nausea,timeskip"),
            text("bans", "Banned while this mode is on", ""));
        on(PLUGINS, "infuse", "Infuse SMP", "Carry an infusion for a permanent effect, spark it for more", "HEART_OF_THE_SEA", false, InfuseMode::new,
            num("spark_seconds", "Spark length (s)", 30, 5, 300), num("spark_cooldown", "Spark cooldown (s)", 120, 10, 3600), bool("starter", "Give a random infusion on first join", true),
            text("bans", "Banned while this mode is on", ""));
        on(PLUGINS, "lifesteal", "Lifesteal SMP", "Kills steal a heart; /withdraw turns hearts into items", "RED_DYE", false, LifestealMode::new,
            num("start", "Starting hearts", 10, 1, 50), num("max", "Max hearts", 20, 2, 100),
            choice("elimination", "At 0 hearts", "spectator", "spectator", "ban", "none"), bool("natural", "Non-PvP deaths lose hearts", false), bool("recipe", "Craftable hearts", true),
            text("bans", "Banned while this mode is on", "ENCHANTED_GOLDEN_APPLE"));
        on(PLUGINS, "ranked", "Ranked SMP", "Elo rating from PvP with rank tiers", "GOLD_INGOT", false, RankedMode::new,
            num("start", "Starting Elo", 1000, 0, 5000), num("k", "K-factor", 32, 1, 100), bool("tab", "Show rank in tab", true),
            text("bans", "Banned while this mode is on", "END_CRYSTAL,RESPAWN_ANCHOR"));
        on(PLUGINS, "trim", "Trim SMP", "Armour trims give perks; full sets are stronger", "SENTRY_ARMOR_TRIM_SMITHING_TEMPLATE", false, TrimMode::new,
            bool("full_set", "Full set bonus", true),
            text("bans", "Banned while this mode is on", ""));
        on(PLUGINS, "level", "Level SMP", "Earn levels from kills, mobs and mining for hearts and perks", "EXPERIENCE_BOTTLE", false, LevelMode::new,
            num("max", "Max level", 20, 1, 100), num("hearts_every", "One heart every N levels", 4, 1, 50),
            text("bans", "Banned while this mode is on", ""));
    }

    private void kits() {
        on(KITS, "kits", "Kits", "Players claim kits with /kits (623 kits from KIts.zip plus your own)", "BUNDLE", true, KitMods.Kits::new,
            bool("bundled", "Show the KIts.zip kits", true), text("allowed", "Kits players may claim (* wildcards, blank = none)", "pvp_*"),
            num("cooldown", "Seconds between claims of the same kit", 600, 0, 86400), bool("combat_block", "No claiming while in combat", true), bool("replace", "Clear the inventory first", false));
        on(KITS, "respawn_kit", "Respawn kit", "Give a kit every time a player respawns", "TOTEM_OF_UNDYING", false, KitMods.RespawnKit::new,
            text("kit", "Kit", "pvp_smp"), bool("replace", "Clear the inventory first", false), bool("first_join", "Also on first join", true));
        on(KITS, "bot_kits", "Bot kits", "Bots wear kits from the library", "ARMOR_STAND", false, KitMods.BotKits::new,
            text("stacked", "Stacked bot kit", "pvp_smp"), text("archer", "Archer bot kit", ""), text("mace", "Mace bot kit", "pvp_mace"), text("spear", "Spear bot kit", "pvp_spearmace"),
            text("slayer", "Slayer bot kit", "pvp_sword"), text("null", "Null bot kit", "nullsolider"), text("army_kits", "Random kits for armies", "pvp_smp,pvp_sword,pvp_axe,pvp_uhc"));
    }

    private void bosses() {
        on(BOSSES, "boss_wither_king", "Wither King", "Giant wither skeleton with guards and skull volleys: /homebase witherking", "WITHER_SKELETON_SKULL", false, BossMods.WitherKing::new,
            num("health", "Health", 400, 20, 2048), num("damage_percent", "Damage (%)", 100, 10, 500), num("max_alive", "Most alive at once", 1, 1, 10), num("xp", "XP dropped", 500, 0, 10000));
        on(BOSSES, "boss_warden", "Warden Overlord", "Tougher Warden with darkness, shockwaves and pulls: /homebase warden", "SCULK_SHRIEKER", false, BossMods.WardenOverlord::new,
            num("health", "Health", 800, 20, 2048), num("damage_percent", "Damage (%)", 100, 10, 500), num("max_alive", "Most alive at once", 1, 1, 10), num("xp", "XP dropped", 600, 0, 10000));
        on(BOSSES, "boss_null_titan", "Null Titan", "Huge Null that blinks, pulls and summons shades: /homebase nulltitan", "CRYING_OBSIDIAN", false, BossMods.NullTitan::new,
            num("health", "Health", 600, 20, 2048), num("damage_percent", "Damage (%)", 100, 10, 500), num("max_alive", "Most alive at once", 1, 1, 10), num("xp", "XP dropped", 800, 0, 10000));
    }

    public Collection<Feature> all() { return byId.values(); }
    public Feature get(String id) { return id.equals(STACKING.id) ? STACKING : byId.get(id); }
    public List<Feature> in(Feature.Cat c) { return byId.values().stream().filter(f -> f.cat == c).toList(); }
    public int size() { return byId.size(); }
    public List<Feature> search(String q) {
        String needle = q.toLowerCase(Locale.ROOT).trim();
        if (needle.isEmpty()) return List.of();
        return byId.values().stream().filter(f -> f.name.toLowerCase(Locale.ROOT).contains(needle)
            || f.description.toLowerCase(Locale.ROOT).contains(needle) || f.id.contains(needle)).toList();
    }
}
