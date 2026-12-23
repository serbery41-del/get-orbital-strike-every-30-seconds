package dev.arena.homebase.fabric;

import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Block;
import dev.arena.homebase.bots.Names;
import dev.arena.homebase.common.ArmyType;
import dev.arena.homebase.common.ClownRule;
import dev.arena.homebase.common.Grid;
import dev.arena.homebase.common.PlayStyle;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownSplashPotion;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.item.alchemy.Potion;
import net.minecraft.core.Holder;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.equipment.trim.ArmorTrim;
import net.minecraft.world.item.equipment.trim.TrimMaterial;
import net.minecraft.world.item.equipment.trim.TrimMaterials;
import net.minecraft.world.item.equipment.trim.TrimPatterns;
import net.minecraft.world.phys.Vec3;

/**
 * Bots are vanilla Mannequins (player-shaped, no client mod needed) driven by a small brain. Think time is capped
 * per tick, target searches use a grid, and bots far from players and fights mostly sleep.
 */
final class Bots {
    static final String TAG = "homebase_bot";
    static final int MAX = 500, BUDGET_MS = 6;

    static final class Bot {
        final LivingEntity body;
        final String arch, team;
        final boolean hard;
        final UUID owner;
        LivingEntity target;
        boolean follow, guard, stay, dummy;
        /** Who attacked this bot (or its owner) first: fought even if the clown rule would spare them. */
        UUID provoker, mimicOwner;
        Vec3 walkTo, wanderTo;
        double[] slot;
        int age, attackCd, abilityCd, drawTicks, totems, strafe = 1, utilities, utilityCd, potionCd, wanderTicks, sneakTicks, blockTicks, shieldOff, gappleCd;
        long dummyStartMs;
        double dummyDamage;
        float wanderYaw;
        boolean hasShield() { return !arch.equals("ARCHER") && !arch.equals("NULL") && (hard || arch.equals("STACKED") || arch.equals("CLOWN")); }
        boolean blocking() { return blockTicks > 0 && shieldOff <= 0; }
        Bot(LivingEntity body, String arch, String team, boolean hard, UUID owner) {
            this.body = body; this.arch = arch; this.team = team; this.hard = hard; this.owner = owner;
            totems = arch.equals("STACKED") ? (hard ? 3 : 2) : arch.equals("CLOWN") ? 1 : 0;
        }
    }

    private final Map<UUID, Bot> bots = new HashMap<>();
    private final List<Bot> order = new ArrayList<>();
    private final Map<ServerLevel, Map<String, Grid<Bot>>> grids = new HashMap<>();
    private int cursor, counter, gridAge = -100, generation, pendingSpawns;
    private double totalMs;
    private long ticks;
    boolean vanillaLook = true;
    boolean frozen;
    boolean nullAggroClose = true;
    boolean nullPassive;
    double nullAggroRadius = 32.0;
    boolean clownUtilities = false;

    int count() { return bots.size(); }
    boolean isBot(Entity e) { return e != null && bots.containsKey(e.getUUID()); }
    Collection<Bot> all() { return order; }
    double averageTickMs() { return ticks == 0 ? 0 : totalMs / ticks; }
    void resetStats() { ticks = 0; totalMs = 0; }

    /** Also cancels soldiers still queued to spawn. */
    int removeAll() {
        generation++;
        pendingSpawns = 0;
        expireUtilities(true);
        int n = order.size();
        for (Bot b : order) b.body.discard();
        order.clear();
        bots.clear();
        grids.clear();
        spared.clear();
        Kits.clear();
        return n;
    }

    void remove(Bot b) {
        bots.remove(b.body.getUUID());
        order.remove(b);
        b.body.discard();
    }

    static Vec3 front(Vec3 from, float yaw, double dist) {
        double r = Math.toRadians(yaw);
        return from.add(-Math.sin(r) * dist, 0, Math.cos(r) * dist);
    }

    /** A free two-block space near the wanted height. */
    static double standY(ServerLevel level, double x, double y, double z) {
        int base = (int) Math.floor(y);
        for (int d : new int[]{0, 1, -1, 2, -2, 3, -3, 4, -4, 5, -5, 6, -6}) {
            BlockPos feet = BlockPos.containing(x, base + d, z);
            if (solid(level, feet.below()) && !solid(level, feet) && !solid(level, feet.above())) return base + d;
        }
        return y;
    }

    private static boolean solid(ServerLevel level, BlockPos p) { return level.getBlockState(p).blocksMotion(); }

    void refreshVanillaLook() {
        for (Bot b : order) {
            if (b.body.isRemoved()) continue;
            Component existing = b.body.getCustomName();
            String plain = existing == null ? (b.arch.equals("NULL") ? Names.nullName() : Names.normalName()) : existing.getString();
            b.body.setCustomName(vanillaLook
                ? Component.literal(plain)
                : Component.literal(plain).withStyle(b.arch.equals("NULL") ? ChatFormatting.DARK_PURPLE : b.hard ? ChatFormatting.RED : ChatFormatting.YELLOW));
            b.body.setCustomNameVisible(true);
        }
    }

    Bot spawn(ServerLevel level, Vec3 at, float yaw, String arch, boolean hard, String team, UUID owner, String name) {
        if (bots.size() >= MAX) return null;
        Entity raw = EntityType.MANNEQUIN.create(level, EntitySpawnReason.COMMAND);
        if (!(raw instanceof LivingEntity body)) return null;
        body.snapTo(at.x, at.y, at.z, yaw, 0);
        body.addTag(TAG);
        body.setCustomName(vanillaLook
            ? Component.literal(name)
            : Component.literal(name).withStyle(arch.equals("NULL") ? ChatFormatting.DARK_PURPLE : hard ? ChatFormatting.RED : ChatFormatting.YELLOW));
        body.setCustomNameVisible(true);
        equip(level, body, arch, hard);
        Names.NullRank nullRank = arch.equals("NULL") ? Names.nullRank(name) : Names.NullRank.SOLDIER;
        if (arch.equals("NULL")) nullKit(level, body, nullRank);
        double hp = arch.equals("NULL")
            ? switch (nullRank) { case COMMANDER -> 80; case GENERAL -> 70; case SOLDIER -> 60; }
            : switch (arch) { case "SLAYER" -> 60; case "STACKED", "CLOWN" -> 24; default -> 20; };
        AttributeInstance max = body.getAttribute(Attributes.MAX_HEALTH);
        if (max != null) max.setBaseValue(hp);
        body.setHealth((float) hp);
        if (arch.equals("SLAYER"))
            body.addEffect(new MobEffectInstance(MobEffects.INVISIBILITY, MobEffectInstance.INFINITE_DURATION, 0, false, false));
        // Clowns fight in their own lava.
        if (arch.equals("CLOWN")) body.addEffect(new MobEffectInstance(MobEffects.FIRE_RESISTANCE, MobEffectInstance.INFINITE_DURATION, 0, false, false));
        Bot bot = new Bot(body, arch, team, hard, owner);
        bot.age = ThreadLocalRandom.current().nextInt(10);
        bots.put(body.getUUID(), bot);
        order.add(bot);
        if (!level.addFreshEntity(body)) { remove(bot); return null; }
        if (arch.equals("NULL")) {
            blackSkin(level, body);
            // Re-apply once tracked so nearby clients definitely receive the black skin profile metadata.
            HomebaseFabric.SCHEDULER.later(1, () -> { if (!body.isRemoved()) blackSkin(level, body); });
        }
        return bot;
    }

    /** Solid black all over, using a texture every vanilla client already has (no resource pack). */
    private static void blackSkin(ServerLevel level, LivingEntity body) {
        MinecraftServer server = level.getServer();
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(),
            "data merge entity " + body.getUUID() + " {profile:{texture:\"minecraft:block/black_concrete\"}}");
    }

    /** The clown army's leader wears the bundled "clown" kit. */
    void dressLeader(ServerLevel level, LivingEntity body) {
        Kits.Kit k = Kits.load(level, "clown");
        if (k != null) wear(body, k);
    }

    // ---------------- clown utilities: cobwebs and lava ----------------

    private record Placed(ServerLevel level, BlockPos pos, Block block, int until) {}
    private final List<Placed> placed = new ArrayList<>();

    int utilityBlocks() { return placed.size(); }

    /** A cobweb, then lava, at the feet of a clown's target. Both disappear again after a few seconds. */
    private void utility(Bot b, ServerLevel level, LivingEntity t, double dist) {
        if (b.utilityCd > counter || dist > 6 || !b.body.hasLineOfSight(t)) return;
        BlockPos feet = t.blockPosition();
        BlockState there = level.getBlockState(feet);
        boolean lava = b.utilities % 2 == 1;
        // Lava goes into the clown's own cobweb: stuck first, then burned.
        boolean web = lava && placed.removeIf(p -> p.level == level && p.pos.equals(feet) && p.block == Blocks.COBWEB && there.is(Blocks.COBWEB));
        if (!web && !(there.isAir() || there.canBeReplaced() && there.getFluidState().isEmpty())) return;
        Block block = lava ? Blocks.LAVA : Blocks.COBWEB;
        level.setBlock(feet, block.defaultBlockState(), 2);
        // Lava is gone before its first flow tick.
        placed.add(new Placed(level, feet, block, counter + (lava ? 28 : 120)));
        b.utilities++;
        b.utilityCd = counter + (lava ? 100 : 60);
        b.body.swing(InteractionHand.MAIN_HAND, true);
    }

    private void expireUtilities(boolean all) {
        placed.removeIf(p -> {
            if (!all && counter < p.until) return false;
            BlockState now = p.level.getBlockState(p.pos);
            // Water may have turned the lava to obsidian in the meantime.
            if (now.is(p.block) || p.block == Blocks.LAVA && now.is(Blocks.OBSIDIAN)) p.level.setBlock(p.pos, Blocks.AIR.defaultBlockState(), 3);
            return true;
        });
    }

    private static ItemStack enchanted(ServerLevel level, Item item, ResourceKey<Enchantment> ench, int power) {
        ItemStack s = new ItemStack(item);
        if (power > 0) s.enchant(level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(ench), power);
        return s;
    }

    private static Item item(String id) { return BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(id)); }

    private static void equip(ServerLevel level, LivingEntity body, String arch, boolean hard) {
        boolean neth = hard || arch.equals("STACKED") || arch.equals("CLOWN");
        int prot = hard ? 4 : 2;
        body.setItemSlot(EquipmentSlot.HEAD, enchanted(level, neth ? Items.NETHERITE_HELMET : Items.DIAMOND_HELMET, Enchantments.PROTECTION, prot));
        body.setItemSlot(EquipmentSlot.CHEST, enchanted(level, neth ? Items.NETHERITE_CHESTPLATE : Items.DIAMOND_CHESTPLATE, Enchantments.PROTECTION, prot));
        body.setItemSlot(EquipmentSlot.LEGS, enchanted(level, neth ? Items.NETHERITE_LEGGINGS : Items.DIAMOND_LEGGINGS, Enchantments.PROTECTION, prot));
        body.setItemSlot(EquipmentSlot.FEET, enchanted(level, neth ? Items.NETHERITE_BOOTS : Items.DIAMOND_BOOTS, Enchantments.PROTECTION, prot));
        body.setItemSlot(EquipmentSlot.MAINHAND, switch (arch) {
            case "ARCHER" -> enchanted(level, Items.BOW, Enchantments.POWER, hard ? 4 : 2);
            case "MACE" -> new ItemStack(Items.MACE);
            case "SPEAR" -> new ItemStack(item(hard ? "netherite_spear" : "diamond_spear"));
            default -> enchanted(level, neth ? Items.NETHERITE_SWORD : Items.DIAMOND_SWORD, Enchantments.SHARPNESS, hard ? 5 : 2);
        });
        if (arch.equals("STACKED") || arch.equals("CLOWN")) body.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));
        if (arch.equals("NULL")) nullKit(level, body);
        else if (hard && (arch.equals("MACE") || arch.equals("SPEAR"))) body.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
    }

    /** The Null always wear the bundled Null kit ("nullsolider"): armour, sword and shield. */
    private static void nullKit(ServerLevel level, LivingEntity body) {
        nullKit(level, body, Names.NullRank.SOLDIER);
    }

    private static void nullKit(ServerLevel level, LivingEntity body, Names.NullRank rank) {
        String[] order = switch (rank) {
            case COMMANDER -> new String[]{"nullcommander", "null_________", "null____y____", "nullsolider"};
            case GENERAL -> new String[]{"null_lead", "null_chungie", "null_sup", "nullsolider"};
            case SOLDIER -> new String[]{"nullsolider"};
        };
        for (String id : order) {
            Kits.Kit k = Kits.load(level, id);
            if (k != null) { wear(body, k); return; }
        }
    }

    private static void wear(LivingEntity body, Kits.Kit k) {
        EquipmentSlot[] slots = {EquipmentSlot.FEET, EquipmentSlot.LEGS, EquipmentSlot.CHEST, EquipmentSlot.HEAD, EquipmentSlot.OFFHAND};
        for (int i = 0; i < slots.length; i++) if (k.inv()[36 + i] != null) body.setItemSlot(slots[i], k.inv()[36 + i].copy());
        ItemStack hand = k.inv()[0];
        for (int i = 1; hand == null && i < 9; i++) if (k.inv()[i] != null && k.inv()[i].is(Items.NETHERITE_SWORD)) hand = k.inv()[i];
        if (hand != null) body.setItemSlot(EquipmentSlot.MAINHAND, hand.copy());
    }

    // ---------------- who the clown army leaves alone ----------------

    private record Spared(boolean value, int until) {}
    private final Map<UUID, Spared> spared = new HashMap<>();
    private final Map<UUID, Spared> totemHolders = new HashMap<>();
    private final Map<UUID, Integer> leaderHealCd = new HashMap<>();
    private final Map<UUID, Integer> leaderTurtleCd = new HashMap<>();
    private final Map<UUID, Integer> leaderHurtAt = new HashMap<>();

    boolean hasNullTotem(LivingEntity e) {
        if (!(e instanceof ServerPlayer p)) return false;
        Spared s = totemHolders.get(p.getUUID());
        if (s != null && s.until > counter) return s.value;
        boolean has = false;
        for (int i = 0; i < p.getInventory().getContainerSize(); i++) {
            if (Cannons.kind(p.getInventory().getItem(i)).equals("totem")) { has = true; break; }
        }
        if (totemHolders.size() > 512) totemHolders.clear();
        totemHolders.put(p.getUUID(), new Spared(has, counter + 10));
        return has;
    }

    /** Invisible, or wearing the clown trims on all four armour pieces. Remembered for half a second. */
    boolean spared(LivingEntity e) {
        Spared s = spared.get(e.getUUID());
        if (s != null && s.until > counter) return s.value;
        int pieces = 0;
        for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
            ArmorTrim t = e.getItemBySlot(slot).get(DataComponents.TRIM);
            if (t != null && ClownRule.piece(t.material().is(TrimMaterials.REDSTONE), t.pattern().is(TrimPatterns.FLOW), t.pattern().is(TrimPatterns.SILENCE))) pieces++;
        }
        boolean value = ClownRule.spares(e.isInvisible() || e.hasEffect(MobEffects.INVISIBILITY), pieces);
        if (spared.size() > 2048) spared.clear();
        spared.put(e.getUUID(), new Spared(value, counter + 10));
        return value;
    }

    /** May this bot start a fight with e on its own? */
    private boolean picks(Bot b, LivingEntity e) { return enemy(b, e) && (!b.arch.equals("CLOWN") || !spared(e)); }

    /** The target a bot would choose right now (used by the self-test). */
    LivingEntity scan(Bot b) {
        spared.clear();
        gridAge = -100;
        return findTarget(b, (ServerLevel) b.body.level());
    }

    private static boolean nearPlayer(ServerLevel level, LivingEntity me) {
        for (ServerPlayer p : level.players()) if (p.distanceToSqr(me) < 64 * 64) return true;
        return false;
    }

    private static void trim(ServerLevel level, LivingEntity body, String material) {
        ResourceKey<TrimMaterial> key = switch (material) {
            case "gold" -> TrimMaterials.GOLD;
            case "amethyst" -> TrimMaterials.AMETHYST;
            case "emerald" -> TrimMaterials.EMERALD;
            case "copper" -> TrimMaterials.COPPER;
            case "iron" -> TrimMaterials.IRON;
            default -> TrimMaterials.REDSTONE;
        };
        ArmorTrim armorTrim = new ArmorTrim(level.registryAccess().lookupOrThrow(Registries.TRIM_MATERIAL).getOrThrow(key),
            level.registryAccess().lookupOrThrow(Registries.TRIM_PATTERN).getOrThrow(TrimPatterns.SILENCE));
        for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET})
            body.getItemBySlot(slot).set(DataComponents.TRIM, armorTrim);
    }

    /** Raises an army in ranks behind base, eight bots per tick. Returns how many will spawn. */
    int raise(ServerLevel level, Vec3 base, float yaw, ArmyType type, int want, boolean hard, String team, UUID owner) {
        int n = Math.max(0, Math.min(want, MAX - (bots.size() + pendingSpawns)));
        if (n <= 0) return 0;
        double r = Math.toRadians(yaw);
        Vec3 dir = new Vec3(-Math.sin(r), 0, Math.cos(r)), side = new Vec3(-dir.z, 0, dir.x);
        int queued = generation;
        pendingSpawns += n;
        for (int k = 0; k < n; k++) {
            int idx = k;
            double[] slot = ArmyType.slot(k, n);
            Vec3 at = base.add(side.scale(slot[0])).add(dir.scale(slot[1]));
            HomebaseFabric.SCHEDULER.later(1 + k / 8, () -> {
                if (queued == generation) pendingSpawns = Math.max(0, pendingSpawns - 1);
                if (queued != generation) return;
                String arch = type.arch(idx);
                String name = arch.equals("NULL") ? Names.nullName()
                    : arch.equals("CLOWN") ? Names.clownSoldier(idx)
                    : Names.normalName(idx);
                Bot b = spawn(level, new Vec3(at.x, standY(level, at.x, base.y, at.z), at.z), yaw, arch, hard, team, owner, name);
                String material = idx == 0 && type.commanderTrim() != null ? type.commanderTrim() : type.trim();
                if (b == null) return;
                if (idx == 0 && arch.equals("CLOWN")) dressLeader(level, b.body);
                else if (material != null) trim(level, b.body, material);
            });
        }
        return n;
    }

    /** Two armies facing each other 14 blocks ahead; neither attacks the owner unprovoked. */
    int war(ServerLevel level, Vec3 from, float yaw, ArmyType a, ArmyType b, int each, boolean hard, UUID owner) {
        Vec3 mid = front(from, yaw, 14);
        int n = raise(level, front(mid, yaw + 90, 8), yaw + 90, a, each, hard, a.id() + "-red", owner);
        int m = raise(level, front(mid, yaw - 90, 8), yaw - 90, b, Math.min(each, Math.max(0, n)), hard, b.id() + "-blue", owner);
        return n + m;
    }

    // ---------------- tick ----------------

    void tick(MinecraftServer server) {
        long start = System.nanoTime(), budget = BUDGET_MS * 1_000_000L;
        counter++;
        if (!placed.isEmpty()) expireUtilities(false);
        if (frozen) {
            totalMs += (System.nanoTime() - start) / 1e6;
            ticks++;
            return;
        }
        int n = order.size();
        for (int done = 0; done < n && !order.isEmpty(); done++) {
            if (System.nanoTime() - start > budget) break;
            if (cursor >= order.size()) cursor = 0;
            Bot b = order.get(cursor++);
            if (b.body.isRemoved() || !b.body.isAlive()) {
                bots.remove(b.body.getUUID());
                order.remove(--cursor);
                continue;
            }
            think(server, b, (ServerLevel) b.body.level());
        }
        totalMs += (System.nanoTime() - start) / 1e6;
        ticks++;
    }

    private boolean enemy(Bot b, LivingEntity e) {
        if (e == null || e.isRemoved() || !e.isAlive() || e == b.body || e.level() != b.body.level()) return false;
        if (b.arch.equals("NULL") && nullPassive) return false;
        if (e instanceof ServerPlayer p) {
            if (p.isCreative() || p.isSpectator()) return false;
            // Clowns attack everyone, even the player who summoned them!
            if (!b.arch.equals("CLOWN") && p.getUUID().equals(b.owner)) return false;
            if (b.arch.equals("NULL") && hasNullTotem(p)) return false;
            return true;
        }
        Bot o = bots.get(e.getUUID());
        if (o == null || o.dummy) return false;
        if (b.arch.equals("NULL")) return !o.arch.equals("NULL");
        return b.team == null || o.team == null ? !o.arch.equals(b.arch) : !Objects.equals(o.team, b.team);
    }

    private void wander(Bot b, ServerLevel level) {
        LivingEntity me = b.body;
        var rng = ThreadLocalRandom.current();
        if (b.wanderTicks <= 0 || b.wanderTo == null) {
            double ang = rng.nextDouble(Math.PI * 2), r = rng.nextDouble(4, 14);
            double tx = me.getX() + Math.cos(ang) * r, tz = me.getZ() + Math.sin(ang) * r;
            b.wanderTo = new Vec3(tx, standY(level, tx, me.getY(), tz), tz);
            b.wanderTicks = rng.nextInt(60, 160);
            b.wanderYaw = (float) rng.nextDouble(360);
            if (rng.nextInt(4) == 0) me.swing(InteractionHand.MAIN_HAND, true);
            if (rng.nextInt(5) == 0) { me.setShiftKeyDown(true); b.sneakTicks = rng.nextInt(12, 28); }
        }
        Vec3 to = b.wanderTo.subtract(me.position());
        if (to.horizontalDistance() > 1.4) {
            face(me, b.wanderTo.add(0, 1.6, 0));
            move(b, level, to, (b.hard ? 0.31 : 0.27) * 0.45);
            if (me.onGround() && rng.nextInt(45) == 0) me.setDeltaMovement(me.getDeltaMovement().x, 0.42, me.getDeltaMovement().z);
        } else if (b.age % 25 == 0) {
            me.setYRot(b.wanderYaw + (float) rng.nextDouble(-40, 40));
            me.setYHeadRot(me.getYRot());
        }
    }

    private void supportLeader(Bot b, ServerLevel level, ServerPlayer leader) {
        if (b.potionCd > 0 || leader.distanceToSqr(b.body) > 16 * 16) return;
        UUID id = leader.getUUID();
        if (leader.getHealth() < leader.getMaxHealth() * 0.75 && counter >= leaderHealCd.getOrDefault(id, 0)) {
            throwSplash(b, level, leader, Potions.STRONG_HEALING);
            leaderHealCd.put(id, counter + 100);
            b.potionCd = 160;
            return;
        }
        boolean inFight = b.target != null || counter - leaderHurtAt.getOrDefault(id, -10000) < 100;
        var res = leader.getEffect(MobEffects.RESISTANCE);
        boolean hasTurtle = res != null && res.getAmplifier() >= 2;
        if (inFight && !hasTurtle && counter >= leaderTurtleCd.getOrDefault(id, 0)) {
            throwSplash(b, level, leader, Potions.TURTLE_MASTER);
            leaderTurtleCd.put(id, counter + 400);
            b.potionCd = 160;
        }
    }

    private void throwSplash(Bot b, ServerLevel level, LivingEntity to, Holder<Potion> potion) {
        LivingEntity me = b.body;
        Vec3 from = me.getEyePosition(), d = to.position().add(0, 0.5, 0).subtract(from);
        double len = d.length();
        Vec3 vel = len < 1.5 ? new Vec3(0, 0.15, 0) : d.normalize().scale(Math.min(0.9, 0.35 + len * 0.045));
        vel = new Vec3(vel.x, 0.28, vel.z);
        ItemStack stack = PotionContents.createItemStack(Items.SPLASH_POTION, potion);
        ThrownSplashPotion pot = new ThrownSplashPotion(level, me, stack);
        pot.setPos(from.x, from.y, from.z);
        pot.setDeltaMovement(vel);
        level.addFreshEntity(pot);
        me.swing(InteractionHand.MAIN_HAND, true);
    }

    private LivingEntity findTargetWithin(Bot b, ServerLevel level, double r) {
        LivingEntity t = findTarget(b, level);
        return t != null && t.distanceToSqr(b.body) <= r * r ? t : null;
    }

    private void gapple(Bot b, ServerLevel level) {
        b.gappleCd = 240;
        b.body.addEffect(new MobEffectInstance(MobEffects.REGENERATION, 100, 1));
        b.body.addEffect(new MobEffectInstance(MobEffects.ABSORPTION, 2400, 0));
    }

    private static Vec3 formationSpot(ServerPlayer owner, double[] slot) {
        double yaw = Math.toRadians(owner.getYRot());
        Vec3 forward = new Vec3(-Math.sin(yaw), 0, Math.cos(yaw));
        Vec3 right = new Vec3(-forward.z, 0, forward.x);
        return owner.position().add(right.scale(slot[0])).add(forward.scale(slot[1]));
    }

    // ---------------- orders & training dummy ----------------

    private List<Bot> controlled(ServerPlayer p) {
        List<Bot> mine = new ArrayList<>();
        for (Bot b : order) if (!b.dummy && p.getUUID().equals(b.owner)) mine.add(b);
        if (!mine.isEmpty()) return mine;
        for (Bot b : order) if (!b.dummy && b.owner == null && b.body.level() == p.level() && b.body.distanceToSqr(p) <= 64 * 64) mine.add(b);
        return mine;
    }

    int orderFollow(ServerPlayer p) {
        List<Bot> list = controlled(p);
        for (Bot b : list) { b.follow = true; b.stay = false; b.walkTo = null; b.target = null; }
        return list.size();
    }

    int orderStay(ServerPlayer p) {
        List<Bot> list = controlled(p);
        for (Bot b : list) { b.follow = false; b.stay = true; b.walkTo = null; b.slot = null; b.target = null; }
        return list.size();
    }

    int orderWalk(ServerPlayer p, double dist) {
        List<Bot> list = controlled(p);
        Vec3 dest = front(p.position(), p.getYRot(), dist);
        for (Bot b : list) { b.follow = false; b.stay = false; b.slot = null; b.walkTo = dest; b.target = null; }
        return list.size();
    }

    int orderFormation(ServerPlayer p, String shape) {
        List<Bot> list = controlled(p);
        for (int i = 0; i < list.size(); i++) {
            Bot b = list.get(i);
            b.slot = shape.equals("off") ? null : PlayStyle.formation(shape, i, list.size());
            b.follow = true; b.stay = false; b.walkTo = null; b.target = null;
        }
        return list.size();
    }

    int orderAttack(ServerPlayer p, LivingEntity target) {
        List<Bot> list = controlled(p);
        for (Bot b : list) { b.stay = false; b.walkTo = null; b.provoker = target.getUUID(); b.target = target; }
        return list.size();
    }

    Bot spawnDummy(ServerLevel level, Vec3 at, float yaw, ServerPlayer owner) {
        Bot b = spawn(level, at, yaw, "STACKED", false, "dummy-" + owner.getUUID(), null, "Training Dummy");
        if (b == null) return null;
        b.dummy = true;
        b.mimicOwner = owner.getUUID();
        b.totems = 0;
        EquipmentSlot[] slots = {EquipmentSlot.FEET, EquipmentSlot.LEGS, EquipmentSlot.CHEST, EquipmentSlot.HEAD};
        for (EquipmentSlot s : slots) b.body.setItemSlot(s, owner.getItemBySlot(s).copy());
        b.body.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
        b.body.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
        b.body.setCustomName(Component.literal("Training Dummy").withStyle(ChatFormatting.GOLD));
        return b;
    }

    int removeDummies(UUID owner) {
        List<Bot> drop = new ArrayList<>();
        for (Bot b : order) if (b.dummy && (owner == null || owner.equals(b.mimicOwner))) drop.add(b);
        drop.forEach(this::remove);
        return drop.size();
    }

    private LivingEntity findTarget(Bot b, ServerLevel level) {
        LivingEntity best = null;
        double range = b.arch.equals("NULL") ? Math.max(8.0, nullAggroRadius) : 32.0;
        double bestD = range * range;
        for (ServerPlayer p : level.players()) {
            double d = p.distanceToSqr(b.body);
            if (d < bestD && picks(b, p)) { bestD = d; best = p; }
        }
        if (counter - gridAge >= 10) {
            gridAge = counter;
            grids.clear();
            for (Bot o : order) grids.computeIfAbsent((ServerLevel) o.body.level(), l -> new HashMap<>())
                .computeIfAbsent(o.team == null ? "" : o.team, t -> new Grid<>()).add(o.body.getX(), o.body.getY(), o.body.getZ(), o);
        }
        for (Map.Entry<String, Grid<Bot>> team : grids.getOrDefault(level, Map.of()).entrySet()) {
            if (b.team != null && team.getKey().equals(b.team)) continue;
            Bot o = team.getValue().nearest(b.body.getX(), b.body.getY(), b.body.getZ(), Math.sqrt(bestD), x -> x != b && picks(b, x.body));
            if (o != null && o.body.distanceToSqr(b.body) < bestD) { bestD = o.body.distanceToSqr(b.body); best = o.body; }
        }
        return best;
    }

    private void think(MinecraftServer server, Bot b, ServerLevel level) {
        b.age++;
        if (b.attackCd > 0) b.attackCd--;
        if (b.abilityCd > 0) b.abilityCd--;
        if (b.potionCd > 0) b.potionCd--;
        if (b.wanderTicks > 0) b.wanderTicks--;
        if (b.sneakTicks > 0 && --b.sneakTicks == 0) b.body.setShiftKeyDown(false);
        if (b.blockTicks > 0 && --b.blockTicks == 0) b.body.stopUsingItem();
        if (b.shieldOff > 0) b.shieldOff--;
        if (b.gappleCd > 0) b.gappleCd--;
        LivingEntity me = b.body;
        if (b.dummy) return;
        ServerPlayer leader = b.owner == null ? null : server.getPlayerList().getPlayer(b.owner);
        if (b.arch.equals("NULL") && leader != null && leader.isAlive() && leader.level() == level) supportLeader(b, level, leader);
        // Idle bots far from players only wake to look for a target (the same beat as the search below).
        if (b.target == null && !b.follow && b.age % 10 != 0 && !nearPlayer(level, me)) return;
        boolean nullScanNow = b.arch.equals("NULL") && nullAggroClose && !nullPassive && b.age % 2 == 0;
        if ((b.age % 10 == 0 || nullScanNow) && !enemy(b, b.target)) {
            if (b.arch.equals("NULL") && nullPassive) b.target = null;
            else if (b.arch.equals("NULL") && nullAggroClose) b.target = findTarget(b, level);
            else if (!b.guard || b.arch.equals("CLOWN") || b.arch.equals("NULL"))
                b.target = b.stay ? findTargetWithin(b, level, 8) : findTarget(b, level);
        }
        // A clown drops a target that turns invisible or puts the trims on, unless that target attacked first.
        if (b.arch.equals("CLOWN") && b.target != null && !b.target.getUUID().equals(b.provoker) && spared(b.target)) b.target = null;
        if (b.arch.equals("NULL") && b.target != null && (nullPassive || hasNullTotem(b.target))) b.target = null;
        if (b.target != null && (!enemy(b, b.target) || b.target.distanceToSqr(me) > 48 * 48)) b.target = null;
        if (b.walkTo != null && b.target == null) {
            Vec3 to = b.walkTo.subtract(me.position());
            if (to.horizontalDistance() < 1.2) { b.walkTo = null; return; }
            face(me, b.walkTo.add(0, 1.6, 0));
            move(b, level, to, (b.hard ? 0.31 : 0.27) * 0.8);
            return;
        }
        if (b.target == null) {
            if (b.arch.equals("NULL")) {
                boolean far = leader == null || leader.level() != level || leader.distanceToSqr(me) > 100 * 100;
                if (far) { wander(b, level); return; }
            }
            if (b.follow && leader != null && leader.level() == level) {
                Vec3 to = leader.position().subtract(me.position());
                double h = to.horizontalDistance();
                if (h > 45) {
                    Vec3 flat = new Vec3(to.x, 0, to.z).normalize();
                    double tx = leader.getX() - flat.x * 7.0, tz = leader.getZ() - flat.z * 7.0;
                    me.teleportTo(tx, standY(level, tx, leader.getY(), tz), tz);
                }
                else if (b.slot != null) {
                    Vec3 spot = formationSpot(leader, b.slot).subtract(me.position());
                    double sh = spot.horizontalDistance();
                    if (sh > 0.8) { face(me, leader.getEyePosition()); move(b, level, spot, Math.min(b.hard ? 0.31 : 0.27, 0.1 + sh * 0.1)); }
                }
                else if (h > 7.5) { face(me, leader.getEyePosition()); move(b, level, to, b.hard ? 0.31 : 0.27); }
                else if (h < 4.8 && h > 0.05) { face(me, leader.getEyePosition()); move(b, level, to.scale(-1), (b.hard ? 0.31 : 0.27) * 0.65); }
            }
            return;
        }
        LivingEntity t = b.target;
        face(me, t.getEyePosition());
        Vec3 to = t.position().subtract(me.position());
        double dist = to.length(), speed = b.hard ? 0.31 : 0.27;
        if ((b.arch.equals("STACKED") || b.arch.equals("CLOWN")) && me.getHealth() < 8f && b.gappleCd <= 0) gapple(b, level);
        if (b.hasShield() && b.shieldOff <= 0 && b.blockTicks <= 0 && dist < 4.5 && b.attackCd > 4 && b.age % 30 == 0) {
            me.startUsingItem(InteractionHand.OFF_HAND);
            b.blockTicks = 12;
        }
        if (b.arch.equals("CLOWN") && clownUtilities) utility(b, level, t, dist);
        if (b.arch.equals("ARCHER")) { archer(b, level, t, to, dist, speed); return; }
        if ((b.arch.equals("SLAYER") || b.arch.equals("NULL")) && b.abilityCd <= 0 && dist > 3 && dist < 20) blink(b, level, t);
        if (b.arch.equals("MACE") && me.onGround() && dist >= 3 && dist <= 9 && b.abilityCd <= 0) {
            Vec3 v = new Vec3(to.x, 0, to.z).normalize().scale(0.45);
            me.setDeltaMovement(v.x, 1.0, v.z);
            b.abilityCd = b.hard ? 50 : 80;
            return;
        }
        if (b.arch.equals("SPEAR") && me.onGround() && dist >= 3.5 && dist <= 7 && b.abilityCd <= 0) {
            Vec3 v = new Vec3(to.x, 0, to.z).normalize().scale(1.1);
            me.setDeltaMovement(v.x, 0.15, v.z);
            b.abilityCd = b.hard ? 40 : 70;
            return;
        }
        double reach = b.arch.equals("SPEAR") ? 4.0 : 3.0;
        if (dist > reach - 0.4) { if (me.onGround() || !b.arch.equals("MACE")) move(b, level, to, speed); }
        else if (b.hard) {
            if (b.age % 24 == 0) b.strafe = -b.strafe;
            move(b, level, new Vec3(-to.z * b.strafe, 0, to.x * b.strafe).add(to.scale(0.35)), speed * 0.85);
        }
        if (dist <= reach && b.attackCd <= 0 && me.hasLineOfSight(t)) {
            float damage = switch (b.arch) { case "MACE" -> me.onGround() ? 6 : 16; case "SPEAR" -> 7; default -> b.hard ? 11 : 8; };
            me.swing(InteractionHand.MAIN_HAND, true);
            t.hurtServer(level, level.damageSources().mobAttack(me), damage);
            if (b.arch.equals("NULL")) {
                t.addEffect(new MobEffectInstance(MobEffects.WITHER, 40, 0));
                t.addEffect(new MobEffectInstance(MobEffects.BLINDNESS, 20, 0));
            }
            b.attackCd = b.hard ? 11 : 14;
        }
    }

    private void archer(Bot b, ServerLevel level, LivingEntity t, Vec3 to, double dist, double speed) {
        LivingEntity me = b.body;
        if (dist < 7) move(b, level, to.scale(-1), speed);
        else if (dist > 15) move(b, level, to, speed);
        if (b.abilityCd > 0 || dist > 24 || !me.hasLineOfSight(t)) return;
        if (++b.drawTicks < 18) { if (b.drawTicks == 1) me.startUsingItem(InteractionHand.MAIN_HAND); return; }
        b.drawTicks = 0;
        me.stopUsingItem();
        double v = b.hard ? 3.0 : 2.6, flight = dist / v;
        Vec3 aim = t.position().add(0, t.getBbHeight() * 0.6, 0).subtract(me.getEyePosition());
        Arrow a = new Arrow(level, me.getX(), me.getEyeY() - 0.1, me.getZ(), new ItemStack(Items.ARROW), null);
        a.setOwner(me);
        a.shoot(aim.x, aim.y + 0.025 * flight * aim.length() / v, aim.z, (float) v, b.hard ? 0.5f : 2f);
        a.setBaseDamage(2.0);
        a.pickup = AbstractArrow.Pickup.DISALLOWED;
        level.addFreshEntity(a);
        // Stuck arrows would otherwise pile up and lag big archer armies.
        HomebaseFabric.SCHEDULER.later(100, a::discard);
        b.abilityCd = b.hard ? 14 : 22;
    }

    private void blink(Bot b, ServerLevel level, LivingEntity t) {
        Vec3 look = t.getLookAngle();
        Vec3 back = new Vec3(look.x, 0, look.z);
        if (back.lengthSqr() < 1e-4) return;
        Vec3 rawBehind = t.position().subtract(back.normalize().scale(3.5));
        Vec3 behind = new Vec3(rawBehind.x, standY(level, rawBehind.x, t.getY(), rawBehind.z), rawBehind.z);
        if (behind.y < t.getY() - 4) return;
        BlockPos p = BlockPos.containing(behind);
        if (solid(level, p) || solid(level, p.above())) return;
        level.sendParticles(ParticleTypes.PORTAL, b.body.getX(), b.body.getY() + 1, b.body.getZ(), 20, 0.3, 0.6, 0.3, 0.5);
        b.body.teleportTo(behind.x, behind.y, behind.z);
        b.abilityCd = b.hard ? 60 : 100;
    }

    static void sound(ServerLevel level, Entity at, SoundEvent sound) {
        // All sound effects disabled.
    }

    private static void face(LivingEntity me, Vec3 point) {
        Vec3 d = point.subtract(me.getEyePosition());
        float yaw = (float) Math.toDegrees(Math.atan2(-d.x, d.z));
        float pitch = (float) -Math.toDegrees(Math.atan2(d.y, d.horizontalDistance()));
        me.setYRot(yaw);
        me.setXRot(pitch);
        me.setYHeadRot(yaw);
        me.setYBodyRot(yaw);
    }

    private void move(Bot b, ServerLevel level, Vec3 dir, double speed) {
        LivingEntity me = b.body;
        double len = dir.horizontalDistance();
        if (len < 0.01) return;
        double dx = dir.x / len, dz = dir.z / len, y = me.getDeltaMovement().y;
        if (me.onGround()) {
            BlockPos ahead = BlockPos.containing(me.getX() + dx * 0.9, me.getY() + 0.1, me.getZ() + dz * 0.9);
            if (solid(level, ahead) && !solid(level, ahead.above()) && !solid(level, me.blockPosition().above(2))) y = 0.42;
        }
        me.setDeltaMovement(dx * speed, y, dz * speed);
    }

    // ---------------- events ----------------

    boolean allowDamage(LivingEntity victim, DamageSource source, float amount) {
        Entity attacker = source.getEntity();
        Bot b = bots.get(victim.getUUID());
        if (b != null) {
            if (b.dummy) {
                if (attacker instanceof ServerPlayer sp) {
                    long now = System.currentTimeMillis();
                    if (b.dummyStartMs == 0 || now - b.dummyStartMs > 5000) { b.dummyStartMs = now; b.dummyDamage = 0; }
                    b.dummyDamage += amount;
                    double secs = Math.max(0.5, (now - b.dummyStartMs) / 1000.0);
                    sp.displayClientMessage(Component.literal(String.format(Locale.ROOT, "Dummy: %.1f dmg · %.1f DPS", amount, b.dummyDamage / secs))
                        .withStyle(ChatFormatting.GOLD), true);
                }
                return false;
            }
            if (source.is(DamageTypeTags.IS_FALL)) return false;
            Bot mate = attacker == null ? null : bots.get(attacker.getUUID());
            // No friendly fire inside an army.
            if (mate != null && mate != b && mate.team.equals(b.team)) return false;
            if (b.blocking() && attacker instanceof LivingEntity le) {
                Vec3 facing = Vec3.directionFromRotation(0, b.body.getYRot()).normalize();
                Vec3 toAtk = le.position().subtract(b.body.position());
                Vec3 flat = new Vec3(toAtk.x, 0, toAtk.z);
                if (flat.lengthSqr() > 0 && facing.dot(flat.normalize()) > 0.3) {
                    if (le instanceof ServerPlayer sp && sp.getMainHandItem().getItem().toString().endsWith("_axe")) {
                        b.shieldOff = 100; b.blockTicks = 0; b.body.stopUsingItem();
                    }
                    return false;
                }
            }
            if (attacker instanceof LivingEntity le && enemy(b, le)) { b.target = le; b.provoker = le.getUUID(); }
        }
        if (victim instanceof ServerPlayer owner) {
            leaderHurtAt.put(owner.getUUID(), counter);
            if (attacker instanceof LivingEntity le)
                for (Bot o : order) if (owner.getUUID().equals(o.owner) && o.target == null && enemy(o, le)) { o.target = le; o.provoker = le.getUUID(); }
        }
        if (attacker instanceof ServerPlayer owner)
            for (Bot o : order) if (o.guard && owner.getUUID().equals(o.owner) && enemy(o, victim)) { o.target = victim; o.provoker = victim.getUUID(); }
        return true;
    }

    boolean allowDeath(LivingEntity victim, DamageSource source, float amount) {
        Bot b = bots.get(victim.getUUID());
        if (b == null || b.totems <= 0) return true;
        b.totems--;
        victim.setHealth(1);
        victim.addEffect(new MobEffectInstance(MobEffects.REGENERATION, 900, 1));
        victim.addEffect(new MobEffectInstance(MobEffects.ABSORPTION, 100, 1));
        victim.addEffect(new MobEffectInstance(MobEffects.FIRE_RESISTANCE, 800, 0));
        victim.level().broadcastEntityEvent(victim, (byte) 35);
        return false;
    }
}
