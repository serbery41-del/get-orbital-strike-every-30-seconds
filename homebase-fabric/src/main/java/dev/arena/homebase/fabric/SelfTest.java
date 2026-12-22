package dev.arena.homebase.fabric;

import dev.arena.homebase.common.ArmyType;
import dev.arena.homebase.common.Structures;
import dev.arena.homebase.edit.Litematic;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Console checks run by the CI smoke test on a real server: builds, items, armies, a 300-bot fight and a strike. */
final class SelfTest {
    private static int pass, fail;

    private static void check(String name, boolean ok, String detail) {
        if (ok) pass++; else fail++;
        HomebaseFabric.LOG.info("HOMEBASE_SELFTEST {} {} {}", ok ? "PASS" : "FAIL", name, detail);
    }

    static void run(MinecraftServer server) {
        pass = fail = 0;
        ServerLevel level = server.overworld();
        for (int x = -4; x <= 4; x++) for (int z = -4; z <= 4; z++) level.setChunkForced(x, z, true);
        try {
            for (String id : Builder.BUILT_IN) {
                Litematic l = Builder.builtIn(id);
                long unknown = l.palette.stream().filter(s -> Builder.state(s) == null).count();
                check("build_" + id, l.blocks() > 500 && unknown == 0, l.blocks() + " blocks, " + unknown + " unknown states");
            }
            for (String kind : Cannons.ITEMS.keySet()) check("item_" + kind, Cannons.kind(Cannons.stack(kind)).equals(kind), "");
        } catch (Exception e) { check("builds", false, e.toString()); }
        // A flat platform high in the air, so the checks don't depend on the terrain.
        for (int x = -40; x <= 40; x++) for (int z = -40; z <= 40; z++)
            level.setBlock(new BlockPos(x, 199, z), Builder.state("minecraft:obsidian"), 2);
        HomebaseFabric.BUILDER.paste(level, new BlockPos(-24, 230, -24), Structures.build("war_arena"), text -> {});
        HomebaseFabric.SCHEDULER.later(40, () -> {
            check("paste_arena", level.getBlockState(new BlockPos(-24, 231, -24)).blocksMotion(), "");
            armies(server, level);
        });
    }

    private static void armies(MinecraftServer server, ServerLevel level) {
        Vec3 at = new Vec3(0.5, 200, 0.5);
        for (ArmyType type : ArmyType.ALL) HomebaseFabric.BOTS.raise(level, at, 0, type, 4, true, type.id(), null);
        HomebaseFabric.SCHEDULER.later(10, () -> {
            int alive = HomebaseFabric.BOTS.count();
            // The armies fight each other at once, so some may already have fallen.
            check("armies_spawn", alive > ArmyType.ALL.size() * 2, alive + " bots from " + ArmyType.ALL.size() + " armies of 4");
            HomebaseFabric.BOTS.removeAll();
            duel(server, level, at);
        });
    }

    /** Two bots 12 blocks apart, with nobody watching, must find each other, close in and land hits. */
    private static void duel(MinecraftServer server, ServerLevel level, Vec3 at) {
        Bots.Bot a = HomebaseFabric.BOTS.spawn(level, at.add(-6, 0, 0), 0, "SPEAR", false, "duel-red", null, "A");
        Bots.Bot b = HomebaseFabric.BOTS.spawn(level, at.add(6, 0, 0), 0, "MACE", false, "duel-blue", null, "B");
        HomebaseFabric.SCHEDULER.later(100, () -> {
            double gap = a.body.distanceTo(b.body), hpA = a.body.getHealth(), hpB = b.body.getHealth();
            check("bots_duel", gap < 8 && (hpA < 20 || hpB < 20), String.format(Locale.ROOT, "gap %.1f, health %.1f and %.1f", gap, hpA, hpB));
            HomebaseFabric.BOTS.removeAll();
            war(server, level, at);
        });
    }

    private static void war(MinecraftServer server, ServerLevel level, Vec3 at) {
        int asked = HomebaseFabric.BOTS.war(level, at.add(0, 0, -14), 0, ArmyType.get("mixed"), ArmyType.get("kingdom"), 150, false, null);
        HomebaseFabric.SCHEDULER.later(25, () -> {
            int start = HomebaseFabric.BOTS.count();
            HomebaseFabric.BOTS.resetStats();
            HomebaseFabric.SCHEDULER.later(200, () -> {
                double ai = HomebaseFabric.BOTS.averageTickMs(), mspt = server.getAverageTickTimeNanos() / 1e6;
                int left = HomebaseFabric.BOTS.count();
                check("bots_crowd", asked == 300 && start > 200 && ai < Bots.BUDGET_MS + 3,
                    String.format(Locale.ROOT, "%d bots, %d left after 200 ticks, AI avg %.2f ms/tick, server %.1f MSPT", start, left, ai, mspt));
                long engaged = HomebaseFabric.BOTS.all().stream().filter(b -> b.target != null).count();
                long hurt = HomebaseFabric.BOTS.all().stream().filter(b -> b.body.getHealth() < b.body.getMaxHealth()).count();
                check("bots_fight", engaged > left / 2 && hurt + (start - left) > 10, engaged + " engaged, " + hurt + " hurt, " + (start - left) + " fallen");
                HomebaseFabric.BOTS.removeAll();
                strike(level);
            });
        });
    }

    private static void strike(ServerLevel level) {
        int charges = HomebaseFabric.CANNONS.nuke(level, null, new Vec3(0.5, 200, 0.5), 300);
        HomebaseFabric.SCHEDULER.later(35, () -> {
            int live = level.getEntitiesOfClass(PrimedTnt.class, new AABB(-80, 190, -80, 80, 330, 80)).size();
            check("orbital_strike", charges > 200 && live == charges, live + "/" + charges + " TNT in the air");
            HomebaseFabric.SCHEDULER.later(160, () -> HomebaseFabric.LOG.info("HOMEBASE_SELFTEST_DONE pass={} fail={}", pass, fail));
        });
    }
}
