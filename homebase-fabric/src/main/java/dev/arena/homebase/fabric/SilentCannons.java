package dev.arena.homebase.fabric;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.arena.homebase.common.Silent;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.TagParser;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** The anvil and sulfur cube cannons: no sound, no particles, no messages. See the Paper edition for the design. */
final class SilentCannons {
    /** Returns the falling anvils. */
    static List<FallingBlockEntity> anvil(ServerLevel level, Vec3 at) {
        List<FallingBlockEntity> out = new ArrayList<>();
        for (double[] o : Silent.anvils()) {
            BlockPos from = BlockPos.containing(at.x + o[0], Math.min(level.getMaxY() - 1, at.y + Silent.ANVIL_HEIGHT + o[1]), at.z + o[2]);
            // FallingBlockEntity.fall replaces the block it starts in, so only start in air.
            if (!level.getBlockState(from).isAir()) continue;
            FallingBlockEntity f = FallingBlockEntity.fall(level, from, Blocks.ANVIL.defaultBlockState());
            f.setSilent(true);
            f.setHurtsEntities(Silent.ANVIL_DAMAGE_PER_BLOCK, Silent.ANVIL_MAX_DAMAGE);
            f.disableDrop();
            out.add(f);
            Cannons.keep(f);
            HomebaseFabric.SCHEDULER.later(200, f::discard);
        }
        return out;
    }

    /** 25 TNT minecarts fired straight down. Each ends in the silent blast, never in its own loud explosion. */
    static List<Entity> minecarts(ServerLevel level, ServerPlayer shooter, Vec3 at) {
        List<Entity> out = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            Vec3 from = new Vec3(at.x + (i % 5 - 2) * 1.5, Math.min(level.getMaxY() - 1, at.y + 25 + i % 4 * 2), at.z + (i / 5 - 2) * 1.5);
            if (level.getBlockState(BlockPos.containing(from)).blocksMotion()) continue;
            Entity cart = EntityType.TNT_MINECART.create(level, EntitySpawnReason.COMMAND);
            if (cart == null) continue;
            cart.setPos(from.x, from.y, from.z);
            cart.setSilent(true);
            cart.setDeltaMovement(0, -0.8, 0);
            level.addFreshEntity(cart);
            out.add(cart);
            Cannons.keep(cart);
            HomebaseFabric.SCHEDULER.later(1, () -> fall(level, cart, shooter, at.y, 0, from.y));
        }
        return out;
    }

    private static void fall(ServerLevel level, Entity cart, ServerPlayer shooter, double targetY, int age, double lastY) {
        if (cart.isRemoved()) return;
        // Vanilla would blow the cart up after a 3 block fall, so the fall is forgotten every tick.
        cart.resetFallDistance();
        double y = cart.getY();
        // Also ends at the target's height, so a cart never drops on through a hole an earlier one made.
        if (y <= targetY + 0.5 || cart.onGround() || age > 2 && lastY - y < 0.05 || age > 200) {
            blast(level, shooter, cart.position().add(0, 0.5, 0));
            cart.discard();
            return;
        }
        HomebaseFabric.SCHEDULER.later(1, () -> fall(level, cart, shooter, targetY, age + 1, y));
    }

    private record Live(Silent.Cube cube, Entity shell, Entity core) {}

    static void sulfur(ServerLevel level, ServerPlayer shooter, Vec3 at) {
        double top = Math.min(level.getMaxY() - 1, at.y + 12);
        for (int i = 0; i < Silent.CUBES; i++) {
            Silent.Cube c = Silent.Cube.of(i, at.x, top + i % 3, at.z);
            Live live = new Live(c, display(level, c, "yellow_stained_glass", 1f), display(level, c, "tnt", 0.6f));
            int fuse = Silent.FUSE + i * 2;
            HomebaseFabric.SCHEDULER.later(1, () -> step(level, live, shooter, fuse));
        }
    }

    private static Entity display(ServerLevel level, Silent.Cube c, String block, float size) {
        Entity d = EntityType.BLOCK_DISPLAY.create(level, EntitySpawnReason.COMMAND);
        if (d == null) throw new IllegalStateException("No block display");
        String snbt = String.format(Locale.ROOT, "{block_state:{Name:\"minecraft:%s\"},teleport_duration:1,transformation:{"
            + "translation:[%.3ff,%.3ff,%.3ff],scale:[%.3ff,%.3ff,%.3ff],left_rotation:[0f,0f,0f,1f],right_rotation:[0f,0f,0f,1f]}}",
            block, -size / 2, (1 - size) / 2, -size / 2, size, size, size);
        try { d.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), TagParser.parseCompoundFully(snbt))); }
        catch (CommandSyntaxException e) { throw new IllegalStateException(e); }
        d.setPos(c.x, c.y, c.z);
        level.addFreshEntity(d);
        Cannons.keep(d);
        return d;
    }

    private static void step(ServerLevel level, Live l, ServerPlayer shooter, int fuse) {
        if (l.shell.isRemoved()) { l.core.discard(); return; }
        Silent.Cube c = l.cube;
        if (c.age >= fuse) {
            blast(level, shooter, new Vec3(c.x, c.y + 0.5, c.z));
            l.shell.discard();
            l.core.discard();
            return;
        }
        c.step((x, y, z) -> level.getBlockState(BlockPos.containing(x, y, z)).blocksMotion());
        l.shell.teleportTo(c.x, c.y, c.z);
        l.core.teleportTo(c.x, c.y, c.z);
        HomebaseFabric.SCHEDULER.later(1, () -> step(level, l, shooter, fuse));
    }

    private static void blast(ServerLevel level, ServerPlayer shooter, Vec3 centre) {
        double r = Silent.BLAST_RADIUS + 1;
        HomebaseFabric.CROWD.blast(level, centre, r, shooter == null ? null : shooter.getName().getString());
        for (LivingEntity e : level.getEntitiesOfClass(LivingEntity.class, new AABB(centre.x - r, centre.y - r, centre.z - r, centre.x + r, centre.y + r, centre.z + r))) {
            if (e instanceof ServerPlayer p && (p.isCreative() || p.isSpectator())) continue;
            Vec3 body = e.position().add(0, e.getBbHeight() / 2, 0);
            float damage = Silent.damage(body.distanceTo(centre));
            if (damage <= 0) continue;
            e.invulnerableTime = 0;
            e.hurtServer(level, level.damageSources().explosion(null, shooter), damage);
            Vec3 push = body.subtract(centre);
            if (push.lengthSqr() > 1e-6) {
                Vec3 v = push.normalize();
                e.setDeltaMovement(e.getDeltaMovement().add(v.x * 0.6, 0.45, v.z * 0.6));
                e.hurtMarked = true;
            }
        }
        BlockPos middle = BlockPos.containing(centre);
        for (int[] o : Silent.ball()) {
            BlockPos pos = middle.offset(o[0], o[1], o[2]);
            if (!level.isInWorldBounds(pos)) continue;
            BlockState state = level.getBlockState(pos);
            if (state.isAir() || !state.getFluidState().isEmpty() || state.getBlock().getExplosionResistance() >= 9 || level.getBlockEntity(pos) != null) continue;
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
        }
    }
}
