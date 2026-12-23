package dev.arena.homebase.fabric;

import dev.arena.homebase.bots.Names;
import dev.arena.homebase.modes.Strike;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.monster.piglin.AbstractPiglin;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.entity.projectile.hurtingprojectile.WitherSkull;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** One-shot cannon rods, the Null Horn and the Totem of Null. No cooldowns and no chat messages. */
final class Cannons {
    static final Map<String, String> ITEMS = new LinkedHashMap<>();
    static {
        ITEMS.put("nuke", "Orbital Strike Cannon");
        ITEMS.put("stab", "Stab Shot Cannon");
        ITEMS.put("wither", "Wither Cannon");
        ITEMS.put("arrows", "Arrow Cannon");
        ITEMS.put("pearl", "Orbital Pearl Cannon");
        ITEMS.put("dogs", "Dogs Cannon");
        ITEMS.put("mob", "Orbital Mob Cannon");
        ITEMS.put("arrowrain", "Orbital Arrow Cannon");
        ITEMS.put("enderpearl", "Ender Pearl Cannon");
        ITEMS.put("wind", "Orbital Wind Charge Cannon");
        ITEMS.put("anvil", "Orbital Anvil Cannon");
        ITEMS.put("sulfur", "Sulfur Cube Cannon");
        ITEMS.put("minecart", "Orbital TNT Minecart Cannon");
        ITEMS.put("horn", "Null Horn");
        ITEMS.put("totem", "Totem of Null");
    }
    private static final String KEY = "homebase";
    static final int GUARD = 50;

    private record Skull(WitherSkull skull, ServerLevel level) {}
    private final List<Skull> skulls = new ArrayList<>();
    private final Map<UUID, List<Bots.Bot>> guards = new HashMap<>();
    private int ticks;

    static ItemStack stack(String kind) {
        Item base = kind.equals("horn") ? Items.GOAT_HORN : kind.equals("totem") ? Items.TOTEM_OF_UNDYING : Items.FISHING_ROD;
        ItemStack s = new ItemStack(base);
        s.set(DataComponents.CUSTOM_NAME, Component.literal(ITEMS.get(kind)).withStyle(style -> style.withItalic(false)));
        CompoundTag tag = new CompoundTag();
        tag.putString(KEY, kind);
        s.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        // One durability left on the rods: they are single shots.
        if (base == Items.FISHING_ROD) s.setDamageValue(s.getMaxDamage() - 1);
        return s;
    }

    static String kind(ItemStack s) {
        CustomData data = s.get(DataComponents.CUSTOM_DATA);
        return data == null ? "" : data.copyTag().getStringOr(KEY, "");
    }

    String give(ServerPlayer p, String kind) {
        if (!ITEMS.containsKey(kind)) return "Items: " + String.join(", ", ITEMS.keySet());
        ItemStack s = stack(kind);
        if (!p.getInventory().add(s)) p.drop(s, false);
        return "Gave " + ITEMS.get(kind);
    }

    void clear() {
        TEMP.forEach(Entity::discard);
        TEMP.clear();
        skulls.clear();
        guards.clear();
    }

    InteractionResult use(Player player, Level level, InteractionHand hand) {
        if (!(player instanceof ServerPlayer p) || !(level instanceof ServerLevel world)) return InteractionResult.PASS;
        ItemStack held = p.getItemInHand(hand);
        String kind = kind(held);
        if (kind.isEmpty() || kind.equals("totem") || p.isSpectator()) return InteractionResult.PASS;
        HitResult hit = p.pick(160, 1f, false);
        Vec3 target = hit.getLocation();
        if (kind.equals("horn")) {
            gather(p, world, p.position(), true);
            return InteractionResult.SUCCESS;
        }
        boolean aimed = kind.equals("arrows") || kind.equals("enderpearl");
        if (hit.getType() == HitResult.Type.MISS && !aimed) {
            return InteractionResult.SUCCESS;
        }
        switch (kind) {
            case "nuke" -> nuke(world, p, target, 300);
            case "stab" -> stab(world, p, target, 96);
            case "wither" -> wither(world, p, target);
            case "arrows" -> arrows(world, p);
            case "pearl" -> gather(p, world, target, false);
            case "dogs" -> dogs(world, p, target);
            case "mob" -> mobs(world, p, target);
            case "arrowrain" -> arrowRain(world, p, target);
            case "enderpearl" -> enderPearl(world, p);
            case "wind" -> wind(world, p, target);
            case "anvil" -> SilentCannons.anvil(world, target);
            case "sulfur" -> SilentCannons.sulfur(world, p, target);
            case "minecart" -> SilentCannons.minecarts(world, p, target);
            default -> { return InteractionResult.PASS; }
        }
        held.shrink(1);
        return InteractionResult.SUCCESS;
    }

    // ---------------- cannons ----------------

    private static void tnt(ServerLevel level, LivingEntity owner, double x, double y, double z, double vx, double vy, double vz, int fuse) {
        PrimedTnt t = new PrimedTnt(level, x, y, z, owner);
        t.setDeltaMovement(vx, vy, vz);
        t.setFuse(fuse);
        t.setSilent(true);
        level.addFreshEntity(t);
    }
    private static void tnt(ServerLevel level, LivingEntity owner, double x, double y, double z, double vx, double vz, int fuse) {
        tnt(level, owner, x, y, z, vx, 0, vz, fuse);
    }

    /** Every charge leaves one point high above the target in the same tick and arcs out into rings. */
    int nuke(ServerLevel level, LivingEntity owner, Vec3 at, int cap) {
        double top = Math.min(level.getMaxY() - 1, at.y + Strike.DROP);
        int fall = Strike.fallTicks(Math.max(1, top - at.y));
        List<Strike.Charge> charges = Strike.nuke(cap, ThreadLocalRandom.current().nextLong());
        HomebaseFabric.SCHEDULER.later(30, () -> {
            for (Strike.Charge c : charges) {
                double distance = Math.hypot(c.dx(), c.dz()), speed = distance == 0 ? 0 : Strike.launchSpeed(distance, fall) / distance;
                tnt(level, owner, at.x, top, at.z, c.dx() * speed, c.dz() * speed, fall + 4);
            }
        });
        return charges.size();
    }

    /** Clean laser-straight Wemmbu Stab Shot: centered silent 3x3 shaft + 10x depth blast punch. */
    private void stab(ServerLevel level, LivingEntity owner, Vec3 at, int cap) {
        int bx = (int) Math.floor(at.x), bz = (int) Math.floor(at.z);
        double cx = bx + 0.5, cz = bz + 0.5;
        int startY = (int) Math.floor(at.y);
        List<Integer> ys = Strike.stab(startY, level.getMinY() + 1, cap);
        double top = Math.min(level.getMaxY() - 1, startY + Strike.DROP);
        int beamTicks = 18;
        HomebaseFabric.SCHEDULER.later(30, () -> {
            tnt(level, owner, cx, top, cz, 0, -(top - startY) / beamTicks, 0, beamTicks);
            for (int n = 0; n < ys.size(); n++) {
                int y = ys.get(n);
                boolean blast = n % 2 == 0;
                boolean shock = n % 8 == 0;
                HomebaseFabric.SCHEDULER.later(beamTicks + n / 4 + 1, () -> {
                    BlockPos below = new BlockPos(bx, y - 1, bz);
                    if (level.getBlockState(below).getBlock().getExplosionResistance() >= 1200) return;
                    for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) for (int dy = -1; dy <= 1; dy++) {
                        BlockPos bp = new BlockPos(bx + dx, y + dy, bz + dz);
                        if (!level.getBlockState(bp).isAir() && level.getBlockState(bp).getBlock().getExplosionResistance() < 1200)
                            level.removeBlock(bp, false);
                    }
                    if (blast) tnt(level, owner, cx, y, cz, 0, -0.4, 0, 1);
                    if (shock) {
                        HomebaseFabric.CROWD.blast(level, new Vec3(cx, y, cz), 16.0, owner == null ? null : owner.getName().getString());
                        level.explode(owner, cx, y, cz, 8.0f, Level.ExplosionInteraction.MOB);
                    }
                });
            }
        });
    }

    /** Spoke's Wither Cannon: 240 silent blue charged skulls in 6 sweeping concentric angled waves. */
    private void wither(ServerLevel level, ServerPlayer p, Vec3 at) {
        for (int k = 0; k < 240; k++) {
            int wave = k / 40;
            int idx = k % 40;
            double a = idx * (Math.PI * 2.0 / 40.0) + wave * 0.14;
            double r = wave == 0 ? 1.5 : (idx % 2 == 0 ? 1.0 : 0.62) * (4.0 + wave * 4.8);
            Vec3 from = new Vec3(at.x + Math.cos(a) * r, Math.min(level.getMaxY() - 1, at.y + 46 + wave * 3), at.z + Math.sin(a) * r);
            Vec3 vel = new Vec3(-Math.cos(a) * (wave == 0 ? 0.0 : 0.22), -2.4, -Math.sin(a) * (wave == 0 ? 0.0 : 0.22));
            HomebaseFabric.SCHEDULER.later(3 + wave * 6L, () -> {
                WitherSkull s = new WitherSkull(level, p, vel);
                s.setPos(from.x, from.y, from.z);
                s.setDeltaMovement(vel);
                s.setDangerous(true);
                s.setSilent(true);
                level.addFreshEntity(s);
                skulls.add(new Skull(s, level));
            });
        }
    }

    /** 200 piercing arrows in one second, wherever you look. */
    private void arrows(ServerLevel level, ServerPlayer p) {
        ItemStack bow = new ItemStack(Items.CROSSBOW);
        bow.enchant(level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.PIERCING), 4);
        for (int burst = 0; burst < 20; burst++)
            HomebaseFabric.SCHEDULER.later(1 + burst, () -> {
                if (p.isRemoved()) return;
                Vec3 dir = p.getLookAngle(), muzzle = p.getEyePosition().add(dir.scale(1.5));
                for (int k = 0; k < 10; k++) {
                    Arrow a = new Arrow(level, muzzle.x, muzzle.y, muzzle.z, new ItemStack(Items.ARROW), bow);
                    a.setOwner(p);
                    a.shoot(dir.x, dir.y, dir.z, 6f, 2f);
                    a.setBaseDamage(2.5);
                    a.pickup = AbstractArrow.Pickup.DISALLOWED;
                    level.addFreshEntity(a);
                    HomebaseFabric.SCHEDULER.later(100, a::discard);
                }
            });
    }

    private static LivingEntity victim(ServerLevel level, ServerPlayer p, Vec3 at) {
        ServerPlayer best = null;
        double d = 400;
        for (ServerPlayer o : level.players())
            if (o != p && !o.isCreative() && !o.isSpectator() && o.position().distanceToSqr(at) < d) { d = o.position().distanceToSqr(at); best = o; }
        return best;
    }

    private static double rnd(double r) { return ThreadLocalRandom.current().nextDouble(-r, r); }

    /** Temporary entities, so a server stop never saves them into the world. */
    private static final Set<Entity> TEMP = new HashSet<>();
    static void keep(Entity e) {
        TEMP.removeIf(Entity::isRemoved);
        TEMP.add(e);
    }

    /** Spawns a temporary entity that removes itself after some seconds. */
    private static Entity temporary(ServerLevel level, EntityType<?> type, double x, double y, double z, int seconds) {
        Entity e = type.create(level, EntitySpawnReason.COMMAND);
        if (e == null) return null;
        e.snapTo(x, y, z, 0, 0);
        level.addFreshEntity(e);
        keep(e);
        HomebaseFabric.SCHEDULER.later(seconds * 20L, e::discard);
        return e;
    }

    private void dogs(ServerLevel level, ServerPlayer p, Vec3 at) {
        LivingEntity victim = victim(level, p, at);
        for (int k = 0; k < 80; k++) {
            double x = at.x + rnd(4), y = at.y + 20 + k % 5, z = at.z + rnd(4);
            HomebaseFabric.SCHEDULER.later(1 + k / 10, () -> {
                Entity e = temporary(level, EntityType.WOLF, x, y, z, 60);
                if (e instanceof TamableAnimal wolf) {
                    wolf.setSilent(true);
                    wolf.tame(p);
                    wolf.setItemSlot(EquipmentSlot.BODY, new ItemStack(Items.WOLF_ARMOR));
                    wolf.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.STRENGTH, 20 * 60, 4, false, false));
                    wolf.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.SPEED, 20 * 60, 2, false, false));
                    if (victim != null) wolf.setTarget(victim);
                }
            });
        }
    }

    private void mobs(ServerLevel level, ServerPlayer p, Vec3 at) {
        LivingEntity victim = victim(level, p, at);
        List<EntityType<?>> types = List.of(
            EntityType.WARDEN, EntityType.WARDEN, EntityType.WARDEN, EntityType.WARDEN,
            EntityType.CREAKING, EntityType.CREAKING, EntityType.CREAKING, EntityType.CREAKING, EntityType.CREAKING, EntityType.CREAKING, EntityType.CREAKING, EntityType.CREAKING,
            EntityType.PIGLIN_BRUTE, EntityType.PIGLIN_BRUTE, EntityType.PIGLIN_BRUTE, EntityType.PIGLIN_BRUTE, EntityType.PIGLIN_BRUTE,
            EntityType.PIGLIN_BRUTE, EntityType.PIGLIN_BRUTE, EntityType.PIGLIN_BRUTE, EntityType.PIGLIN_BRUTE, EntityType.PIGLIN_BRUTE);
        for (int k = 0; k < types.size(); k++) {
            EntityType<?> type = types.get(k);
            double x = at.x + rnd(4), z = at.z + rnd(4);
            HomebaseFabric.SCHEDULER.later(1 + k * 2L, () -> {
                Entity e = temporary(level, type, x, at.y + 4, z, 60);
                if (e != null) e.setSilent(true);
                if (e instanceof AbstractPiglin piglin) piglin.setImmuneToZombification(true);
                if (e instanceof Mob m) {
                    m.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.STRENGTH, 20 * 60, 3, false, false));
                    m.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.SPEED, 20 * 60, 1, false, false));
                    m.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.RESISTANCE, 20 * 60, 1, false, false));
                }
                if (e instanceof Mob m && victim != null) {
                    if (m instanceof Warden w) w.increaseAngerAt(victim, 150, false);
                    m.setTarget(victim);
                }
            });
        }
    }

    private void arrowRain(ServerLevel level, ServerPlayer p, Vec3 at) {
        double top = Math.min(level.getMaxY() - 1, at.y + 30);
        for (int k = 0; k < 360; k++) {
            double x = at.x + rnd(5), y = top + rnd(2), z = at.z + rnd(5);
            HomebaseFabric.SCHEDULER.later(1 + k / 18, () -> {
                Arrow a = new Arrow(level, x, y, z, new ItemStack(Items.ARROW), null);
                a.setOwner(p);
                a.shoot(0, -1, 0, 4f, 0f);
                a.setBaseDamage(2.5);
                a.pickup = AbstractArrow.Pickup.DISALLOWED;
                level.addFreshEntity(a);
                HomebaseFabric.SCHEDULER.later(160, a::discard);
            });
        }
    }

    private void enderPearl(ServerLevel level, ServerPlayer p) {
        Vec3 dir = p.getLookAngle(), from = p.getEyePosition().add(dir);
        Entity e = EntityType.ENDER_PEARL.create(level, EntitySpawnReason.COMMAND);
        if (!(e instanceof Projectile pearl)) return;
        pearl.snapTo(from.x, from.y, from.z, 0, 0);
        pearl.setOwner(p);
        pearl.setSilent(true);
        pearl.setDeltaMovement(dir.scale(10.0));
        level.addFreshEntity(pearl);
    }

    private void wind(ServerLevel level, ServerPlayer p, Vec3 at) {
        for (int k = 0; k < 160; k++) {
            int ring = k / 32;
            double a = (k % 32) * (Math.PI * 2.0 / 32.0) + ring * 0.1;
            double r = 1.2 + ring * 1.8;
            double x = at.x + Math.cos(a) * r, y = at.y + 12 + ring * 2, z = at.z + Math.sin(a) * r;
            HomebaseFabric.SCHEDULER.later(1 + ring * 2L, () -> {
                Entity e = temporary(level, EntityType.WIND_CHARGE, x, y, z, 8);
                if (e instanceof Projectile charge) {
                    charge.setSilent(true);
                    charge.setOwner(p);
                    charge.setDeltaMovement(0, -2.2, 0);
                }
            });
        }
        HomebaseFabric.SCHEDULER.later(6, () -> {
            for (LivingEntity le : level.getEntitiesOfClass(LivingEntity.class, new net.minecraft.world.phys.AABB(at.x - 12, at.y - 8, at.z - 12, at.x + 12, at.y + 8, at.z + 12))) {
                if (le == p) continue;
                Vec3 away = le.position().subtract(at);
                away = new Vec3(away.x, 0, away.z);
                if (away.lengthSqr() < 1e-4) away = new Vec3(1, 0, 0);
                away = away.normalize();
                le.setDeltaMovement(away.x * 3.0, 2.0, away.z * 3.0);
                le.hurtMarked = true;
            }
        });
    }

    /** Brings the player's bots to a spot: around them for the horn, into the fight for the pearl cannon. */
    private void gather(ServerPlayer p, ServerLevel level, Vec3 at, boolean follow) {
        int n = 0;
        for (Bots.Bot b : HomebaseFabric.BOTS.all()) {
            if (!p.getUUID().equals(b.owner) || b.body.level() != level) continue;
            double x = at.x + (n % 5) - 2, z = at.z + (n / 5) % 5 - 2;
            b.body.teleportTo(x, Bots.standY(level, x, at.y, z), z);
            b.follow = follow;
            if (!follow) b.guard = false;
            b.target = null;
            n++;
        }
    }

    // ---------------- ticking: skull blasts and the Totem of Null ----------------

    void tick(MinecraftServer server) {
        for (Iterator<Skull> it = skulls.iterator(); it.hasNext(); ) {
            Skull s = it.next();
            if (s.skull.isRemoved()) {
                HomebaseFabric.CROWD.blast(s.level, s.skull.position(), 24.0, null);
                s.level.explode(null, s.skull.getX(), s.skull.getY(), s.skull.getZ(), 20f, Level.ExplosionInteraction.MOB);
                it.remove();
            } else if (s.skull.tickCount > 100) {
                s.skull.discard();
                it.remove();
            }
        }
        if (++ticks % 10 != 0) return;
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            boolean carried = false;
            ItemStack fresh = null;
            for (int slot = 0; slot < p.getInventory().getContainerSize(); slot++) {
                ItemStack s = p.getInventory().getItem(slot);
                if (!kind(s).equals("totem")) continue;
                carried = true;
                if (s.get(DataComponents.CUSTOM_DATA).copyTag().getStringOr("used", "").isEmpty()) fresh = s;
            }
            List<Bots.Bot> guard = guards.get(p.getUUID());
            if (guard == null && fresh != null && p.isAlive() && !p.isCreative() && !p.isSpectator()) {
                CompoundTag tag = fresh.get(DataComponents.CUSTOM_DATA).copyTag();
                tag.putString("used", "1");
                fresh.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
                summon(p);
            } else if (guard != null && (!carried || !p.isAlive())) {
                // The totem was popped or dropped, or the owner died: the Null leave.
                guard.forEach(HomebaseFabric.BOTS::remove);
                guards.remove(p.getUUID());
            }
        }
        guards.entrySet().removeIf(e -> {
            if (server.getPlayerList().getPlayer(e.getKey()) != null) return false;
            e.getValue().forEach(HomebaseFabric.BOTS::remove);
            return true;
        });
    }

    private void summon(ServerPlayer p) {
        ServerLevel level = p.level();
        List<Bots.Bot> guard = new ArrayList<>();
        for (int k = 0; k < GUARD; k++) {
            double a = k * Math.PI * 2 / 8 + (k / 8) * 0.4, r = 6.0 + 2.2 * (k / 8);
            double x = p.getX() + Math.cos(a) * r, z = p.getZ() + Math.sin(a) * r;
            Bots.Bot b = HomebaseFabric.BOTS.spawn(level, new Vec3(x, Bots.standY(level, x, p.getY(), z), z), p.getYRot(), "NULL", true,
                "null-" + p.getUUID(), p.getUUID(), Names.nullName());
            if (b == null) break;
            b.follow = true;
            b.guard = true;
            guard.add(b);
        }
        guards.put(p.getUUID(), guard);
        give(p, "horn");
    }
}
