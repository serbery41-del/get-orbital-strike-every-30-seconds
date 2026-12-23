package dev.arena.homebase.fabric;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

/**
 * Ported Homebase SMP & utility features for native Fabric: Blood Moon, Last Stand, Auto Smelt,
 * Supply Drops, Homes, Spawn, Player Warps, persistent toggles, and basic utility commands.
 */
final class Features {
    static final List<String> TOGGLE_IDS = List.of("blood_moon", "last_stand", "auto_smelt", "supply_drops", "homes", "player_warps");
    private static final Path STORE_FILE = Path.of("config", "homebase", "state.properties");
    private static final Map<Block, Item> SMELT = Map.of(
        Blocks.IRON_ORE, Items.IRON_INGOT,
        Blocks.DEEPSLATE_IRON_ORE, Items.IRON_INGOT,
        Blocks.GOLD_ORE, Items.GOLD_INGOT,
        Blocks.DEEPSLATE_GOLD_ORE, Items.GOLD_INGOT,
        Blocks.NETHER_GOLD_ORE, Items.GOLD_INGOT,
        Blocks.COPPER_ORE, Items.COPPER_INGOT,
        Blocks.DEEPSLATE_COPPER_ORE, Items.COPPER_INGOT,
        Blocks.ANCIENT_DEBRIS, Items.NETHERITE_SCRAP
    );

    private final Properties props = new Properties();
    private final Map<UUID, Long> lastStandCd = new HashMap<>();
    private final Map<UUID, Long> warpCd = new HashMap<>();
    private final Set<UUID> afk = new HashSet<>();
    private final Map<UUID, Vec3> lastPos = new HashMap<>();
    private final List<DropSpot> activeDrops = new ArrayList<>();
    private record DropSpot(ResourceKey<Level> dim, BlockPos pos) {}

    private boolean bloodMoon;
    private long bloodMoonEndsAt, lastNight = -1;
    private int ticks;
    boolean hideTabList = true;
    String invisVoice = "off";
    final Map<UUID, String> playerVoices = new HashMap<>();

    void init() {
        try {
            if (Files.exists(STORE_FILE)) {
                try (Reader r = Files.newBufferedReader(STORE_FILE)) { props.load(r); }
            }
        } catch (IOException e) { HomebaseFabric.LOG.warn("Could not read {}: {}", STORE_FILE, e.getMessage()); }
        hideTabList = Boolean.parseBoolean(props.getProperty("scripted.hide_tab_list", "true"));
        invisVoice = dev.arena.homebase.common.VoicePresets.get(props.getProperty("scripted.invis_voice", "off")).id();
        playerVoices.clear();
        for (String key : props.stringPropertyNames()) {
            if (key.startsWith("scripted.voice.")) {
                try {
                    UUID id = UUID.fromString(key.substring("scripted.voice.".length()));
                    String val = dev.arena.homebase.common.VoicePresets.get(props.getProperty(key)).id();
                    if (!val.equals("off")) playerVoices.put(id, val);
                } catch (IllegalArgumentException ignored) {}
            }
        }
    }

    void setHideTabList(MinecraftServer server, boolean hide) {
        hideTabList = hide;
        props.setProperty("scripted.hide_tab_list", Boolean.toString(hide));
        save();
        applyAllTabVisibility(server);
    }

    void applyAllTabVisibility(MinecraftServer server) {
        if (server == null) return;
        for (ServerPlayer p : server.getPlayerList().getPlayers()) applyTabVisibility(server, p);
    }

    void applyTabVisibility(MinecraftServer server, ServerPlayer target) {
        if (server == null || target == null) return;
        List<ServerPlayer> all = server.getPlayerList().getPlayers();
        if (all.isEmpty()) return;
        if (hideTabList) {
            List<UUID> remove = new ArrayList<>();
            for (ServerPlayer o : all) if (!o.getUUID().equals(target.getUUID())) remove.add(o.getUUID());
            if (!remove.isEmpty()) {
                target.connection.send(new net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket(remove));
                List<UUID> self = List.of(target.getUUID());
                var pkt = new net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket(self);
                for (ServerPlayer o : all) if (!o.getUUID().equals(target.getUUID())) o.connection.send(pkt);
            }
        } else {
            var addAll = net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket.createPlayerInitializing(all);
            target.connection.send(addAll);
            var addSelf = net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket.createPlayerInitializing(List.of(target));
            for (ServerPlayer o : all) if (!o.getUUID().equals(target.getUUID())) o.connection.send(addSelf);
        }
    }

    void setInvisVoice(String presetId) {
        invisVoice = dev.arena.homebase.common.VoicePresets.get(presetId).id();
        props.setProperty("scripted.invis_voice", invisVoice);
        save();
    }

    void clearAllVoices() {
        playerVoices.clear();
        props.stringPropertyNames().stream().filter(k -> k.startsWith("scripted.voice.")).toList().forEach(props::remove);
        save();
    }

    void setPlayerVoice(UUID id, String presetId) {
        String norm = dev.arena.homebase.common.VoicePresets.get(presetId).id();
        if (norm.equals("off")) {
            playerVoices.remove(id);
            props.remove("scripted.voice." + id);
        } else {
            playerVoices.put(id, norm);
            props.setProperty("scripted.voice." + id, norm);
        }
        save();
    }

    void save() {
        try {
            Files.createDirectories(STORE_FILE.getParent());
            try (Writer w = Files.newBufferedWriter(STORE_FILE)) { props.store(w, "Homebase Fabric state"); }
        } catch (IOException e) { HomebaseFabric.LOG.warn("Could not save {}: {}", STORE_FILE, e.getMessage()); }
    }

    boolean enabled(String id) {
        String def = (id.equals("homes") || id.equals("player_warps")) ? "true" : "false";
        return Boolean.parseBoolean(props.getProperty("feature." + id, def));
    }

    void setEnabled(String id, boolean on) {
        props.setProperty("feature." + id, Boolean.toString(on));
        if (id.equals("blood_moon") && !on) bloodMoon = false;
        save();
    }

    boolean isBloodMoon() { return bloodMoon; }

    void startBloodMoon(MinecraftServer server, int minutes) {
        bloodMoon = true;
        bloodMoonEndsAt = System.currentTimeMillis() + Math.max(1, Math.min(60, minutes)) * 60_000L;
        ServerLevel overworld = server.overworld();
        overworld.setDayTime(13500);
                broadcast(server, "☾ A Blood Moon rises! Monsters grow stronger and drop extra loot.", ChatFormatting.RED);
    }

    void stopBloodMoon(MinecraftServer server) {
        if (!bloodMoon) return;
        bloodMoon = false;
        broadcast(server, "☀ The Blood Moon fades.", ChatFormatting.GREEN);
    }

    void tick(MinecraftServer server) {
        ticks++;
        if (ticks % 40 == 0) {
            if (bloodMoon && System.currentTimeMillis() >= bloodMoonEndsAt) stopBloodMoon(server);
            ServerLevel overworld = server.overworld();
            long day = overworld.getDayTime() / 24000L, tod = overworld.getDayTime() % 24000L;
            if (bloodMoon && tod < 12000) stopBloodMoon(server);
            if (enabled("blood_moon") && !bloodMoon && tod >= 12800 && tod <= 13600 && day != lastNight) {
                lastNight = day;
                if (ThreadLocalRandom.current().nextInt(100) < 15) startBloodMoon(server, 10);
            }
            activeDrops.removeIf(d -> {
                ServerLevel l = server.getLevel(d.dim());
                if (l == null || !l.getBlockState(d.pos()).is(Blocks.CHEST)) return true;
                l.sendParticles(ParticleTypes.FLAME, d.pos().getX() + 0.5, d.pos().getY() + 1.5, d.pos().getZ() + 0.5, 10, 0.15, 2.0, 0.15, 0.02);
                return false;
            });
            for (ServerPlayer p : server.getPlayerList().getPlayers()) {
                Vec3 prev = lastPos.put(p.getUUID(), p.position());
                if (prev != null && prev.distanceToSqr(p.position()) > 0.04 && afk.remove(p.getUUID()))
                    p.sendSystemMessage(Component.literal("You are no longer AFK.").withStyle(ChatFormatting.GRAY));
            }
        }
        // Periodic supply drop every 30 minutes when toggled on and players are online.
        if (enabled("supply_drops") && ticks % (20 * 60 * 30) == 0 && !server.getPlayerList().getPlayers().isEmpty()) {
            supplyDrop(server, server.overworld(), server.overworld().getRespawnData().pos());
        }
    }

    // ---------------- combat & block events ----------------

    void onEntityLoad(Entity entity, ServerLevel level) {
        if (bloodMoon && entity instanceof Monster m) {
            m.addEffect(new MobEffectInstance(MobEffects.SPEED, 20 * 60 * 5, 0, false, false));
            level.sendParticles(ParticleTypes.CRIMSON_SPORE, m.getX(), m.getY() + 1, m.getZ(), 8, 0.3, 0.4, 0.3, 0.02);
        }
    }

    void onAfterDamage(LivingEntity victim, DamageSource source, float baseDamage, float damageTaken, boolean blocked) {
        if (!enabled("last_stand") || !(victim instanceof ServerPlayer p) || !p.isAlive() || p.getHealth() > 8f) return;
        long now = System.currentTimeMillis();
        if (now < lastStandCd.getOrDefault(p.getUUID(), 0L)) return;
        lastStandCd.put(p.getUUID(), now + 45_000L);
        p.addEffect(new MobEffectInstance(MobEffects.SPEED, 100, 1, false, true));
        p.addEffect(new MobEffectInstance(MobEffects.RESISTANCE, 100, 0, false, true));
        p.level().sendParticles(ParticleTypes.TOTEM_OF_UNDYING, p.getX(), p.getY() + 1, p.getZ(), 18, 0.4, 0.6, 0.4, 0.15);
                {}
    }

    void onDeath(LivingEntity victim, DamageSource source) {
        if (!bloodMoon || !(victim instanceof Monster m)) return;
        ServerLevel level = (ServerLevel) m.level();
        level.addFreshEntity(new ExperienceOrb(level, m.getX(), m.getY(), m.getZ(), 10));
        if (ThreadLocalRandom.current().nextInt(3) == 0) {
            Item bonus = switch (ThreadLocalRandom.current().nextInt(4)) {
                case 0 -> Items.GOLD_NUGGET;
                case 1 -> Items.IRON_NUGGET;
                case 2 -> Items.EXPERIENCE_BOTTLE;
                default -> Items.GOLDEN_APPLE;
            };
            level.addFreshEntity(new ItemEntity(level, m.getX(), m.getY() + 0.3, m.getZ(), new ItemStack(bonus)));
        }
    }

    boolean beforeBreak(Level world, net.minecraft.world.entity.player.Player player, BlockPos pos, BlockState state, BlockEntity be) {
        if (!enabled("auto_smelt") || !(world instanceof ServerLevel level) || !(player instanceof ServerPlayer sp)) return true;
        if (sp.isCreative()) return true;
        Item out = SMELT.get(state.getBlock());
        if (out == null) return true;
        ItemStack tool = sp.getMainHandItem();
        if (!tool.getItem().toString().endsWith("_pickaxe")) return true;
        var enchants = level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
        if (EnchantmentHelper.getItemEnchantmentLevel(enchants.getOrThrow(Enchantments.SILK_TOUCH), tool) > 0) return true;
        int fortune = EnchantmentHelper.getItemEnchantmentLevel(enchants.getOrThrow(Enchantments.FORTUNE), tool);
        int base = out == Items.COPPER_INGOT ? ThreadLocalRandom.current().nextInt(2, 6) : 1;
        int bonus = fortune > 0 && out != Items.NETHERITE_SCRAP ? ThreadLocalRandom.current().nextInt(0, fortune + 1) : 0;
        level.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
        level.addFreshEntity(new ItemEntity(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, new ItemStack(out, base + bonus)));
        level.addFreshEntity(new ExperienceOrb(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, 2));
        level.sendParticles(ParticleTypes.FLAME, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, 6, 0.25, 0.25, 0.25, 0.01);
        return false;
    }

    // ---------------- supply drops ----------------

    BlockPos supplyDrop(MinecraftServer server, ServerLevel level, BlockPos center) {
        var rng = ThreadLocalRandom.current();
        int x = center.getX() + rng.nextInt(-200, 201), z = center.getZ() + rng.nextInt(-200, 201);
        level.getChunk(x >> 4, z >> 4);
        int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        BlockPos pos = new BlockPos(x, y, z);
        level.setBlock(pos, Blocks.CHEST.defaultBlockState(), 3);
        if (level.getBlockEntity(pos) instanceof ChestBlockEntity chest) {
            ItemStack[] loot = {
                new ItemStack(Items.DIAMOND, rng.nextInt(1, 7)),
                new ItemStack(Items.GOLDEN_APPLE, rng.nextInt(1, 7)),
                new ItemStack(Items.ENDER_PEARL, rng.nextInt(2, 9)),
                new ItemStack(Items.TOTEM_OF_UNDYING, 1),
                new ItemStack(Items.NETHERITE_INGOT, 1)
            };
            for (ItemStack s : loot) chest.setItem(rng.nextInt(chest.getContainerSize()), s);
            chest.setChanged();
        }
        activeDrops.add(new DropSpot(level.dimension(), pos));
        LightningBolt bolt = EntityType.LIGHTNING_BOLT.create(level, EntitySpawnReason.COMMAND);
        if (bolt != null) { bolt.setVisualOnly(true); bolt.snapTo(x + 0.5, y, z + 0.5); level.addFreshEntity(bolt); }
        broadcast(server, "★ Supply drop landed at " + x + ", " + y + ", " + z + "!", ChatFormatting.GOLD);
        return pos;
    }

    // ---------------- homes, spawn & player warps ----------------

    private void putLoc(String key, ServerLevel level, Vec3 pos, float yaw, float pitch) {
        props.setProperty(key, level.dimension().identifier() + "," + pos.x + "," + pos.y + "," + pos.z + "," + yaw + "," + pitch);
        save();
    }

    private boolean tpKey(ServerPlayer p, String key) {
        String raw = props.getProperty(key);
        if (raw == null) return false;
        String[] parts = raw.split(",");
        if (parts.length < 4) return false;
        Identifier id = Identifier.tryParse(parts[0]);
        if (id == null) return false;
        ServerLevel level = p.level().getServer().getLevel(ResourceKey.create(Registries.DIMENSION, id));
        if (level == null) return false;
        double x = Double.parseDouble(parts[1]), y = Double.parseDouble(parts[2]), z = Double.parseDouble(parts[3]);
        float yaw = parts.length > 4 ? Float.parseFloat(parts[4]) : p.getYRot();
        float pitch = parts.length > 5 ? Float.parseFloat(parts[5]) : p.getXRot();
        p.teleportTo(level, x, y, z, Set.of(), yaw, pitch, false);
        return true;
    }

    String setSpawn(ServerPlayer p) { putLoc("spawn", p.level(), p.position(), p.getYRot(), p.getXRot()); return "Server spawn set."; }
    String goSpawn(ServerPlayer p) {
        if (tpKey(p, "spawn")) return "Teleported to spawn.";
        BlockPos s = p.level().getServer().overworld().getRespawnData().pos();
        p.teleportTo(p.level().getServer().overworld(), s.getX() + 0.5, s.getY(), s.getZ() + 0.5, Set.of(), 0, 0, false);
        return "Teleported to world spawn.";
    }

    String setHome(ServerPlayer p, String raw) {
        if (!enabled("homes")) return "Homes are turned off.";
        String name = clean(raw);
        String prefix = "home." + p.getUUID() + ".";
        List<String> mine = keysWithPrefix(prefix);
        if (!props.containsKey(prefix + name) && mine.size() >= 3) return "You already have 3 homes.";
        putLoc(prefix + name, p.level(), p.position(), p.getYRot(), p.getXRot());
        return "Home '" + name + "' set.";
    }

    String goHome(ServerPlayer p, String raw) {
        if (!enabled("homes")) return "Homes are turned off.";
        String name = clean(raw);
        return tpKey(p, "home." + p.getUUID() + "." + name) ? "Teleported to home '" + name + "'." : "No home called '" + name + "'.";
    }

    String delHome(ServerPlayer p, String raw) {
        String key = "home." + p.getUUID() + "." + clean(raw);
        if (props.remove(key) == null) return "No home called '" + clean(raw) + "'.";
        save();
        return "Deleted home '" + clean(raw) + "'.";
    }

    String listHomes(ServerPlayer p) {
        List<String> mine = keysWithPrefix("home." + p.getUUID() + ".");
        return mine.isEmpty() ? "No homes yet. /sethome [name]" : "Homes: " + String.join(", ", mine);
    }

    String setWarp(ServerPlayer p, String raw) {
        if (!enabled("player_warps")) return "Player warps are turned off.";
        String name = clean(raw);
        String owner = props.getProperty("pwarp_owner." + name);
        if (owner != null && !owner.equals(p.getUUID().toString())) return "That warp belongs to someone else.";
        if (owner == null) {
            long count = keysWithPrefix("pwarp_owner.").stream().filter(k -> p.getUUID().toString().equals(props.getProperty("pwarp_owner." + k))).count();
            if (count >= 3) return "You already have 3 public warps.";
        }
        props.setProperty("pwarp_owner." + name, p.getUUID().toString());
        putLoc("pwarp." + name, p.level(), p.position(), p.getYRot(), p.getXRot());
        return "Public warp '" + name + "' set.";
    }

    String delWarp(ServerPlayer p, String raw) {
        String name = clean(raw);
        String owner = props.getProperty("pwarp_owner." + name);
        if (owner == null) return "No warp called '" + name + "'.";
        if (!owner.equals(p.getUUID().toString())) return "That warp belongs to someone else.";
        props.remove("pwarp_owner." + name);
        props.remove("pwarp." + name);
        save();
        return "Removed warp '" + name + "'.";
    }

    String listWarps() {
        List<String> names = keysWithPrefix("pwarp.");
        return names.isEmpty() ? "No player warps yet. /pwarp set <name>" : "Player warps: " + String.join(", ", names);
    }

    String goWarp(ServerPlayer p, String raw) {
        if (!enabled("player_warps")) return "Player warps are turned off.";
        String name = clean(raw);
        long now = System.currentTimeMillis();
        if (now < warpCd.getOrDefault(p.getUUID(), 0L)) return "Warp cooldown: " + ((warpCd.get(p.getUUID()) - now + 999) / 1000) + "s.";
        if (!tpKey(p, "pwarp." + name)) return "No warp called '" + name + "'.";
        warpCd.put(p.getUUID(), now + 10_000L);
        return "Teleported to '" + name + "'.";
    }

    // ---------------- utilities ----------------

    String toggleAfk(ServerPlayer p) {
        boolean now = afk.add(p.getUUID());
        if (!now) afk.remove(p.getUUID());
        broadcast(p.level().getServer(), p.getName().getString() + (now ? " is now AFK." : " is no longer AFK."), ChatFormatting.GRAY);
        return now ? "You are now AFK." : "Welcome back!";
    }

    void openTrash(ServerPlayer p) {
        SimpleContainer bin = new SimpleContainer(36);
        p.openMenu(new SimpleMenuProvider((id, inv, pl) -> new ChestMenu(MenuType.GENERIC_9x4, id, inv, bin, 4),
            Component.literal("Trash: items here are deleted")));
    }

    private List<String> keysWithPrefix(String prefix) {
        List<String> out = new ArrayList<>();
        for (String k : props.stringPropertyNames()) if (k.startsWith(prefix)) out.add(k.substring(prefix.length()));
        Collections.sort(out);
        return out;
    }

    private static String clean(String raw) {
        String s = raw == null ? "" : raw.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]", "");
        return s.isEmpty() ? "home" : s.length() > 24 ? s.substring(0, 24) : s;
    }

    private static void broadcast(MinecraftServer server, String msg, ChatFormatting color) {
        server.getPlayerList().broadcastSystemMessage(Component.literal(msg).withStyle(color), false);
    }

    void clearTemp() { activeDrops.clear(); bloodMoon = false; afk.clear(); lastPos.clear(); }
    boolean hasHome(ServerPlayer p, String name) { return props.containsKey("home." + p.getUUID() + "." + clean(name)); }
    boolean hasWarp(String name) { return props.containsKey("pwarp." + clean(name)); }
    void deleteRaw(String key) { props.remove(key); save(); }
}
