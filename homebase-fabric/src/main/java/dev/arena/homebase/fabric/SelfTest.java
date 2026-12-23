package dev.arena.homebase.fabric;

import net.minecraft.util.ProblemReporter;
import net.minecraft.world.level.storage.TagValueOutput;
import dev.arena.homebase.common.ArmyType;
import dev.arena.homebase.common.Structures;
import dev.arena.homebase.edit.Litematic;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.equipment.trim.ArmorTrim;
import net.minecraft.world.item.equipment.trim.TrimPatterns;
import net.minecraft.world.level.block.Blocks;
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

    /** Kits, the Null kit, the clown rule and the two silent cannons, on a fresh stone pad. */
    private static void extras(ServerLevel level) {
        for (int x = -8; x <= 8; x++) for (int z = -8; z <= 8; z++) level.setBlock(new BlockPos(x, 249, z), Builder.state("minecraft:stone"), 2);
        Vec3 at = new Vec3(0.5, 250, 0.5);
        try {
            int failed = 0, kits = 0;
            for (String name : Kits.names()) { Kits.Kit k = Kits.load(level, name); if (k == null) failed++; else { kits++; failed += k.failed(); } }
            check("kits", kits > 10 && failed == 0, kits + " kits, " + failed + " unreadable items " + Kits.ERRORS);

            Bots.Bot nul = HomebaseFabric.BOTS.spawn(level, at.add(6, 0, 6), 0, "NULL", true, "kit", null, "N");
            ArmorTrim helm = nul.body.getItemBySlot(EquipmentSlot.HEAD).get(DataComponents.TRIM);
            check("null_kit", helm != null && helm.pattern().is(TrimPatterns.FLOW) && nul.body.getMainHandItem().is(Items.NETHERITE_SWORD)
                && nul.body.getOffhandItem().is(Items.SHIELD), nul.body.getMainHandItem() + " / " + nul.body.getOffhandItem());
            HomebaseFabric.BOTS.remove(nul);

            Bots.Bot clown = HomebaseFabric.BOTS.spawn(level, at, 0, "CLOWN", false, "c", null, "Clown");
            Bots.Bot other = HomebaseFabric.BOTS.spawn(level, at.add(3, 0, 0), 0, "ARCHER", false, "o", null, "Other");
            boolean visible = HomebaseFabric.BOTS.scan(clown) == other.body;
            other.body.addEffect(new MobEffectInstance(MobEffects.INVISIBILITY, 1000, 0));
            boolean invisible = HomebaseFabric.BOTS.scan(clown) == null;
            other.body.removeEffect(MobEffects.INVISIBILITY);
            other.body.setInvisible(false);
            Kits.Kit dress = Kits.load(level, "clownsoldier");
            EquipmentSlot[] slots = {EquipmentSlot.FEET, EquipmentSlot.LEGS, EquipmentSlot.CHEST, EquipmentSlot.HEAD};
            for (int i = 0; i < 4; i++) if (dress.inv()[36 + i] != null) other.body.setItemSlot(slots[i], dress.inv()[36 + i].copy());
            boolean trimmed = HomebaseFabric.BOTS.scan(clown) == null;
            check("clown_rule", visible && invisible && trimmed, "attacks visible=" + visible + " spares invisible=" + invisible + " spares trims=" + trimmed);
            HomebaseFabric.BOTS.removeAll();
        } catch (Exception e) { check("clown_rule", false, e.toString()); }

        newBehaviour(level, at, () -> anvilAndCubes(level, at));
    }

    /** Black Null skin, the clown leader's kit, cobwebs and lava, and the TNT minecart cannon. */
    private static void newBehaviour(ServerLevel level, Vec3 at, Runnable done) {
        Bots.Bot nul = HomebaseFabric.BOTS.spawn(level, at.add(6, 0, 6), 0, "NULL", true, "skin", null, "N");
        TagValueOutput saved = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        nul.body.saveWithoutId(saved);
        String profile = String.valueOf(saved.buildResult().get("profile"));
        Bots.Bot nulB = HomebaseFabric.BOTS.spawn(level, at.add(4, 0, 6), 0, "NULL", true, "other-null", null, "NB");
        Bots.Bot foe = HomebaseFabric.BOTS.spawn(level, at.add(10, 0, 6), 0, "STACKED", false, "foe", null, "Foe");
        LivingEntity pick = HomebaseFabric.BOTS.scan(nul);
        check("null_rules", Cannons.GUARD == 50 && foe.body.equals(pick) && !nulB.body.equals(pick), "guard=" + Cannons.GUARD + " pick=" + (pick == null ? "null" : pick.getName().getString()));
        HomebaseFabric.BOTS.remove(nulB);
        HomebaseFabric.BOTS.remove(foe);
        check("null_black_skin", profile.contains("block/black_concrete") && !nul.body.hasEffect(MobEffects.INVISIBILITY), profile);
        HomebaseFabric.BOTS.remove(nul);

        Bots.Bot leader = HomebaseFabric.BOTS.spawn(level, at.add(-6, 0, -6), 0, "CLOWN", false, "lead", null, "Leader");
        HomebaseFabric.BOTS.dressLeader(level, leader.body);
        check("clown_leader_kit", leader.body.getMainHandItem().is(Items.NETHERITE_SWORD) && leader.body.getOffhandItem().is(Items.TOTEM_OF_UNDYING)
            && HomebaseFabric.BOTS.spared(leader.body), leader.body.getMainHandItem() + " / " + leader.body.getOffhandItem());
        HomebaseFabric.BOTS.remove(leader);

        boolean prevUtil = HomebaseFabric.BOTS.clownUtilities;
        HomebaseFabric.BOTS.clownUtilities = true;
        HomebaseFabric.BOTS.spawn(level, at, 0, "CLOWN", false, "c", null, "Clown");
        HomebaseFabric.BOTS.spawn(level, at.add(3, 0, 0), 0, "STACKED", false, "v", null, "Victim");
        boolean[] seen = new boolean[2];
        for (int tick = 1; tick < 160; tick += 2) HomebaseFabric.SCHEDULER.later(tick, () -> {
            for (BlockPos p : BlockPos.betweenClosed(-7, 250, -7, 7, 252, 7)) {
                if (level.getBlockState(p).is(Blocks.COBWEB)) seen[0] = true;
                if (level.getBlockState(p).is(Blocks.LAVA)) seen[1] = true;
            }
        });
        HomebaseFabric.SCHEDULER.later(160, () -> {
            HomebaseFabric.BOTS.clownUtilities = prevUtil;
            HomebaseFabric.BOTS.removeAll();
            int left = 0;
            for (BlockPos p : BlockPos.betweenClosed(-8, 250, -8, 8, 252, 8))
                if (level.getBlockState(p).is(Blocks.COBWEB) || level.getBlockState(p).is(Blocks.LAVA)) left++;
            check("clown_utilities", seen[0] && seen[1] && left == 0 && HomebaseFabric.BOTS.utilityBlocks() == 0, "cobweb=" + seen[0] + " lava=" + seen[1] + " left after=" + left);
            Bots.Bot target = HomebaseFabric.BOTS.spawn(level, at, 0, "STACKED", false, "t", null, "Cart target");
            List<Entity> carts = SilentCannons.minecarts(level, null, at);
            boolean quiet = carts.size() == 25 && carts.stream().allMatch(Entity::isSilent);
            HomebaseFabric.SCHEDULER.later(100, () -> {
                boolean hurt = !target.body.isAlive() || target.body.getHealth() < 24 || target.totems < 2;
                long flying = carts.stream().filter(c -> !c.isRemoved()).count();
                int broken = 0;
                for (int x = -8; x <= 8; x++) for (int z = -8; z <= 8; z++) if (level.getBlockState(new BlockPos(x, 249, z)).isAir()) broken++;
                check("minecart_cannon", quiet && hurt && flying == 0 && broken > 10, "silent=" + quiet + " hurt=" + hurt + " carts left=" + flying + " floor blocks broken=" + broken);
                HomebaseFabric.BOTS.removeAll();
                for (int x = -8; x <= 8; x++) for (int z = -8; z <= 8; z++) level.setBlock(new BlockPos(x, 249, z), Builder.state("minecraft:stone"), 2);
                done.run();
            });
        });
    }

    private static void anvilAndCubes(ServerLevel level, Vec3 at) {
        Bots.Bot target = HomebaseFabric.BOTS.spawn(level, at, 0, "STACKED", false, "t", null, "Anvil target");
        List<FallingBlockEntity> anvils = SilentCannons.anvil(level, at);
        boolean silent = anvils.size() == 49 && anvils.stream().allMatch(Entity::isSilent);
        HomebaseFabric.SCHEDULER.later(80, () -> {
            boolean hurt = !target.body.isAlive() || target.body.getHealth() < 24 || target.totems < 2;
            int placed = 0;
            for (int x = -4; x <= 4; x++) for (int z = -4; z <= 4; z++) for (int y = 250; y < 254; y++)
                if (level.getBlockState(new BlockPos(x, y, z)).is(Blocks.ANVIL)) placed++;
            check("anvil_cannon", silent && hurt && placed == 0, anvils.size() + " silent=" + silent + " hurt=" + hurt + " anvils left=" + placed);
            HomebaseFabric.BOTS.removeAll();
            Bots.Bot second = HomebaseFabric.BOTS.spawn(level, at, 0, "STACKED", false, "t", null, "Cube target");
            SilentCannons.sulfur(level, null, at);
            HomebaseFabric.SCHEDULER.later(160, () -> {
                boolean wounded = !second.body.isAlive() || second.body.getHealth() < 24 || second.totems < 2;
                int broken = 0;
                for (int x = -8; x <= 8; x++) for (int z = -8; z <= 8; z++) if (level.getBlockState(new BlockPos(x, 249, z)).isAir()) broken++;
                check("sulfur_cannon", wounded && broken > 10, "target hurt=" + wounded + " floor blocks broken=" + broken);
                HomebaseFabric.BOTS.removeAll();
                // Verify ported native Fabric features
                boolean wasSmelt = HomebaseFabric.FEATURES.enabled("auto_smelt");
                HomebaseFabric.FEATURES.setEnabled("auto_smelt", !wasSmelt);
                boolean toggled = HomebaseFabric.FEATURES.enabled("auto_smelt") == !wasSmelt;
                HomebaseFabric.FEATURES.setEnabled("auto_smelt", wasSmelt);
                check("feature_toggles", toggled, "auto_smelt round-trip");

                HomebaseFabric.FEATURES.startBloodMoon(level.getServer(), 5);
                boolean moonOn = HomebaseFabric.FEATURES.isBloodMoon();
                HomebaseFabric.FEATURES.stopBloodMoon(level.getServer());
                check("blood_moon", moonOn && !HomebaseFabric.FEATURES.isBloodMoon(), "start/stop");

                BlockPos drop = HomebaseFabric.FEATURES.supplyDrop(level.getServer(), level, new BlockPos(0, 250, 0));
                boolean hasChest = level.getBlockState(drop).is(Blocks.CHEST);
                level.setBlock(drop, Blocks.AIR.defaultBlockState(), 3);
                HomebaseFabric.FEATURES.clearTemp();
                check("supply_drop", hasChest, drop.getX() + "," + drop.getY() + "," + drop.getZ());

                double[] fslot = dev.arena.homebase.common.PlayStyle.formation("circle", 0, 5);
                check("bot_formation_math", fslot != null && fslot.length == 2, fslot[0] + "," + fslot[1]);

                Bots.Bot d = HomebaseFabric.BOTS.spawn(level, at, 0, "STACKED", false, "dummy-test", null, "Dummy");
                d.dummy = true;
                boolean shield = d.hasShield();
                HomebaseFabric.BOTS.remove(d);
                check("dummy_and_shield", shield, "hasShield=" + shield);

                HomebaseFabric.CROWD.resetStats();
                int queued = HomebaseFabric.CROWD.summon(level, at.x, at.y, at.z, 50, "random", true, 12);
                HomebaseFabric.SCHEDULER.later(25, () -> {
                    int fc = HomebaseFabric.CROWD.count(), cells = HomebaseFabric.CROWD.cells();
                    double avg = HomebaseFabric.CROWD.averageTickMs();
                    int killed = HomebaseFabric.CROWD.blast(level, at, 24.0, "NukeTest");
                    HomebaseFabric.CROWD.flushDeaths(level.getServer());
                    int left = HomebaseFabric.CROWD.count(), leftCells = HomebaseFabric.CROWD.cells();
                    int lines = HomebaseFabric.CROWD.emittedDeathLines();
                    HomebaseFabric.CROWD.clear();
                    check("frozen_crowd", queued == 50 && fc == 50 && cells > 0 && avg < 2.0 && killed == 50 && left == 0 && leftCells == 0 && lines == 6,
                        String.format(Locale.ROOT, "%d frozen bots, %d cells, avg %.3f ms/tick, blast killed=%d, left=%d, lines=%d", fc, cells, avg, killed, left, lines));
                    HomebaseFabric.LOG.info("HOMEBASE_SELFTEST_DONE pass={} fail={}", pass, fail);
                });
            });
        });
    }

    private static void strike(ServerLevel level) {
        int charges = HomebaseFabric.CANNONS.nuke(level, null, new Vec3(0.5, 200, 0.5), 300);
        HomebaseFabric.SCHEDULER.later(35, () -> {
            int live = level.getEntitiesOfClass(PrimedTnt.class, new AABB(-80, 190, -80, 80, 330, 80)).size();
            check("orbital_strike", charges > 200 && live == charges, live + "/" + charges + " TNT in the air");
            HomebaseFabric.SCHEDULER.later(160, () -> extras(level));
        });
    }
}
