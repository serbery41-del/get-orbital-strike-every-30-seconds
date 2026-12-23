package dev.arena.homebase;

import static org.junit.jupiter.api.Assertions.*;

import dev.arena.homebase.bots.Bot;
import dev.arena.homebase.bots.BotMods;
import dev.arena.homebase.common.*;
import dev.arena.homebase.bots.Names;
import dev.arena.homebase.core.Commands;
import dev.arena.homebase.core.*;
import dev.arena.homebase.edit.*;
import dev.arena.homebase.modes.*;
import dev.arena.homebase.kits.KitMods;
import dev.arena.homebase.modules.CombatItemExtras;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Pure tests: no server needed. The in-game checks live in SelfTest and run in the Paper smoke test. */
class CoreTest {

    @Test void registryMatchesTheReferencePanel() {
        FeatureRegistry r = new FeatureRegistry();
        assertEquals(37, r.in(Feature.Cat.COMBAT).size());
        assertEquals(19, r.in(Feature.Cat.ITEMS).size());
        assertEquals(40, r.in(Feature.Cat.WORLD).size());
        assertEquals(39, r.in(Feature.Cat.PLAYERS).size());
        assertEquals(37, r.in(Feature.Cat.STAFF).size());
        assertEquals(9, r.in(Feature.Cat.PLUGINS).size());
        assertEquals(3, r.in(Feature.Cat.KITS).size());
        assertEquals(3, r.in(Feature.Cat.BOSSES).size());
        assertEquals(187, r.size(), "161 from 1.0 + 10 new in 1.1 + 6 new in 1.8 + 10 new in 1.10");
        for (Feature f : r.all()) assertTrue(f.implemented(), f.id + " should be built in 1.1");
        for (Feature f : r.in(Feature.Cat.BOSSES)) assertFalse(f.locked(), f.id);
        for (Feature f : r.in(Feature.Cat.PLUGINS)) assertNotNull(f.setting("bans"), f.id);
        for (String id : List.of("kits", "respawn_kit", "bot_kits", "vexbot", "duels", "mob_heads", "trash", "portable_crafting", "death_coords", "bounties"))
            assertNotNull(r.get(id), id);
        Feature unstable = r.get("unstable");
        assertNull(unstable.setting("horn_cd"), "the Null Horn is gone: Null only comes from the Totem of Null");
        assertNotNull(unstable.setting("stab_tnt"));
        assertFalse(unstable.description.toLowerCase(Locale.ROOT).contains("horn"));
    }

    @Test void clownArmySparesOnlyInvisibleAndFullyTrimmed() {
        assertTrue(dev.arena.homebase.common.ClownRule.spares(true, 0));
        assertTrue(dev.arena.homebase.common.ClownRule.spares(false, 4));
        assertFalse(dev.arena.homebase.common.ClownRule.spares(false, 3));
        assertFalse(dev.arena.homebase.common.ClownRule.piece(false, true, false));
    }

    @Test void silentCannonsMaths() {
        assertEquals(49, dev.arena.homebase.common.Silent.anvils().size());
        assertEquals(0f, dev.arena.homebase.common.Silent.damage(9));
        assertTrue(dev.arena.homebase.common.Silent.damage(0) >= 20);
        var cube = dev.arena.homebase.common.Silent.Cube.of(0, 0.5, 12, 0.5);
        double lowest = 12, highestAfter = 0;
        boolean landed = false;
        for (int i = 0; i < dev.arena.homebase.common.Silent.FUSE; i++) {
            cube.step((x, y, z) -> y < 0);
            lowest = Math.min(lowest, cube.y);
            if (cube.y < 0.01) landed = true;
            if (landed) highestAfter = Math.max(highestAfter, cube.y);
        }
        assertTrue(landed && highestAfter > 1 && lowest >= 0, "bounces: " + lowest + " " + highestAfter);
    }

    @Test void playStyleIsLearnedFromWhatSomebodyDoes() {
        var seen = new dev.arena.homebase.common.PlayStyle.Recorder();
        assertEquals(0, seen.profile().hits());
        for (int t = 0; t < 400; t++) {
            // Strafes, changing side every ten ticks; hits every eight ticks from 2.9 blocks, half of them crits.
            seen.tick(t, 3, (t / 10) % 2 == 0 ? 0.2 : -0.2, t % 40 == 0, t % 4 == 0);
            if (t % 8 == 0) seen.hit(t, 2.9, t % 16 == 0, true, "NETHERITE_SWORD");
            seen.hit(t - t % 8, 2.9, false, false, "NETHERITE_SWORD"); // same swing again: a sweep
        }
        seen.ate(7);
        var p = seen.profile();
        assertEquals(50, p.hits());
        assertEquals(8, p.attackTicks());
        assertEquals(2.9, p.reach(), 1e-9);
        assertEquals(0.5, p.critRate(), 0.01);
        assertEquals(1, p.strafe(), 0.01);
        assertEquals(10, p.strafeSwitch());
        assertEquals(0.25, p.blockRate(), 0.01);
        assertEquals(7, p.healAt(), 1e-9);
        assertEquals("NETHERITE_SWORD", p.weapon());
        assertEquals(p, dev.arena.homebase.common.PlayStyle.Profile.fromMap(p.toMap()));
        for (int n = 0; n < 5; n++) assertEquals(3, Math.hypot(dev.arena.homebase.common.PlayStyle.formation("circle", n, 5)[0], dev.arena.homebase.common.PlayStyle.formation("circle", n, 5)[1]), 1e-9);
    }

    @Test void botCommandWorksOutOfTheBox() {
        FeatureRegistry r = new FeatureRegistry();
        assertTrue(r.get("bots").defaultOn);
        assertTrue(r.get("bot_armies").defaultOn);
    }

    @Test void offCommandsNameARealFeature() throws IOException {
        FeatureRegistry r = new FeatureRegistry();
        String yml;
        try (InputStream in = CoreTest.class.getResourceAsStream("/plugin.yml")) { yml = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8); }
        Map<String, Object> root = new org.yaml.snakeyaml.Yaml().load(yml);
        @SuppressWarnings("unchecked") Map<String, Object> cmds = (Map<String, Object>) root.get("commands");
        for (String c : cmds.keySet())
            if (!List.of("homebase", "hb", "kit").contains(c)) assertTrue(Commands.COMMAND_FEATURE.containsKey(c), "no feature for /" + c);
        for (String id : Commands.COMMAND_FEATURE.values()) assertNotNull(r.get(id), id);
        for (String id : Commands.SUB_FEATURE.values()) assertNotNull(r.get(id), id);
    }

    @Test void nullNamesAreScrambledAndLegal() {
        Random random = new Random(7);
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 500; i++) {
            String n = Names.nullName(random);
            assertTrue(n.matches("[A-Za-z0-9_]{3,16}"), n);
            seen.add(n);
        }
        assertTrue(seen.size() > 490, "names should be random: " + seen.size());
        assertEquals(Names.NullRank.SOLDIER, Names.nullRank("a7K2m9Xp"));
        assertEquals(Names.NullRank.GENERAL, Names.nullRank("_x_6_00"));
        assertEquals(Names.NullRank.GENERAL, Names.nullRank("null_lead"));
        assertEquals(Names.NullRank.COMMANDER, Names.nullRank("________"));
        assertEquals(Names.NullRank.COMMANDER, Names.nullRank("____X____"));
        assertEquals(Names.NullRank.COMMANDER, Names.nullRank("null_________"));
    }

    @Test void voicePresetsProcessCleanly() {
        var all = dev.arena.homebase.common.VoicePresets.ALL;
        assertEquals(9, all.size(), "off + deep + chip + 6 more = 9 entries");
        assertTrue(dev.arena.homebase.common.VoicePresets.valid("deep"));
        assertTrue(dev.arena.homebase.common.VoicePresets.valid("chip"));
        assertEquals("deep", dev.arena.homebase.common.VoicePresets.resolve("deep", true, "chip").id());
        assertEquals("chip", dev.arena.homebase.common.VoicePresets.resolve(null, true, "chip").id());
        assertEquals("off", dev.arena.homebase.common.VoicePresets.resolve(null, false, "chip").id());
        for (var p : all) {
            var state = new dev.arena.homebase.common.VoicePresets.State();
            boolean changed = false;
            int maxBoundaryJump = 0;
            short prevLast = 0;
            for (int f = 0; f < 8; f++) {
                short[] frame = new short[960];
                for (int i = 0; i < frame.length; i++) {
                    int idx = f * frame.length + i;
                    frame[i] = (short) (Math.sin(idx * 0.04) * 12000);
                }
                short[] copy = frame.clone();
                dev.arena.homebase.common.VoicePresets.processPcm(copy, p, state);
                if (p == dev.arena.homebase.common.VoicePresets.OFF) {
                    assertArrayEquals(frame, copy);
                } else {
                    if (f >= 2) maxBoundaryJump = Math.max(maxBoundaryJump, Math.abs(copy[0] - prevLast));
                    prevLast = copy[copy.length - 1];
                    for (int i = 0; i < frame.length; i++) if (frame[i] != copy[i]) changed = true;
                }
            }
            if (p != dev.arena.homebase.common.VoicePresets.OFF) {
                assertTrue(changed, "preset should modify audio: " + p.id());
                if (p.id().equals("deep") || p.id().equals("chip")) {
                    assertTrue(maxBoundaryJump < 8000, "Hann shifter should avoid harsh frame-edge clicks for " + p.id() + " (jump=" + maxBoundaryJump + ")");
                }
            }
        }
    }

    @Test void crowdDeathBatchFormatting() {
        List<String> small = List.of("A died", "B died", "C died");
        assertEquals(3, dev.arena.homebase.bots.CrowdService.formatDeathBatch(small, 3).size());
        List<String> big = List.of("A was blown up", "B was blown up", "C was blown up", "D was blown up", "E was blown up", "F was blown up");
        List<String> out = dev.arena.homebase.bots.CrowdService.formatDeathBatch(big, 50);
        assertEquals(6, out.size(), "5 individual lines + 1 summary line");
        assertEquals("...and 45 more were obliterated!", out.get(5));
        assertTrue(dev.arena.homebase.bots.CrowdService.formatDeathBatch(List.of(), 0).isEmpty());
    }

    @Test void orbitalNukeRings() {
        List<Strike.Charge> c = Strike.nuke(300, 42);
        assertEquals(300, c.size(), "uses the whole TNT cap");
        assertEquals(0, c.get(0).ring());
        assertEquals(10, Strike.rings(300));
        Set<Integer> rings = new TreeSet<>();
        for (Strike.Charge ch : c) {
            if (ch.ring() == 0) continue;
            rings.add(ch.ring());
            double want = Strike.FIRST + Strike.GAP * (ch.ring() - 1), got = Math.hypot(ch.dx(), ch.dz());
            assertTrue(Math.abs(got - want) <= 0.81, "ring " + ch.ring() + " radius " + got);
        }
        assertEquals(10, rings.size());
        // outer rings hold more TNT than inner ones
        long inner = c.stream().filter(x -> x.ring() == 1).count(), outer = c.stream().filter(x -> x.ring() == 10).count();
        assertTrue(outer > inner * 4, inner + " vs " + outer);
        assertEquals(c, Strike.nuke(300, 42), "same seed, same layout");
        assertTrue(Strike.nuke(20, 1).size() <= 20);
        assertTrue(Strike.nuke(0, 1).isEmpty());
    }

    @Test void cannonShotsOpenIntoTheRings() {
        int ticks = Strike.fallTicks(120);
        assertTrue(ticks > 60 && ticks < 120, "fall ticks " + ticks);
        double speed = Strike.launchSpeed(51, ticks), x = 0;
        for (int t = 0; t < ticks; t++) { x += speed; speed *= 0.98; }
        assertEquals(51, x, 1e-6);
    }

    @Test void orbitalStabColumn() {
        List<Integer> ys = Strike.stab(64, -63, 96);
        assertEquals(64, ys.get(0));
        assertEquals(2, ys.get(0) - ys.get(1));
        assertTrue(ys.size() <= 96);
        assertEquals(64, Strike.stab(64, -63, 999).size());
        assertTrue(ys.stream().allMatch(y -> y > -63));
    }

    @Test void recipeLines() {
        Optional<Object[]> t = CombatItemExtras.Recipes.parseLine("TRIDENT=  P/ P /S  ;P=PRISMARINE_SHARD;S=STICK");
        assertTrue(t.isPresent());
        assertEquals("TRIDENT", t.get()[0]);
        assertEquals(1, t.get()[1]);
        @SuppressWarnings("unchecked") List<String> cells = (List<String>) t.get()[2];
        assertEquals(List.of("AIR", "AIR", "PRISMARINE_SHARD", "AIR", "PRISMARINE_SHARD", "AIR", "STICK", "AIR", "AIR"), cells);
        assertEquals(List.of("  c", " e ", "g  "), CombatItemExtras.Recipes.shape(cells));
        Optional<Object[]> n = CombatItemExtras.Recipes.parseLine("ARROW:8=F/S;F=FLINT;S=STICK");
        assertEquals(8, n.get()[1]);
        @SuppressWarnings("unchecked") List<String> small = (List<String>) n.get()[2];
        assertEquals(List.of("a", "d"), CombatItemExtras.Recipes.shape(small));
        assertTrue(CombatItemExtras.Recipes.parseLine("no equals sign").isEmpty());
        assertTrue(CombatItemExtras.Recipes.parseLine("STONE=XX;Y=DIRT").isEmpty(), "unknown key letter");
        assertTrue(CombatItemExtras.Recipes.shape(new ArrayList<>(Collections.nCopies(9, "AIR"))).isEmpty());
    }

    @Test void pluginYmlParsesAndDeclaresEveryCommand() throws IOException {
        String yml;
        try (InputStream in = CoreTest.class.getResourceAsStream("/plugin.yml")) { yml = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8); }
        Map<String, Object> root = new org.yaml.snakeyaml.Yaml().load(yml);
        @SuppressWarnings("unchecked") Map<String, Object> cmds = (Map<String, Object>) root.get("commands");
        for (String c : List.of("homebase", "kit", "kits", "duel", "bot", "teams", "shop", "pv", "bounty", "report", "event", "afk", "sit", "skin", "trash", "craft", "hipban", "hunipban"))
            assertTrue(cmds.containsKey(c), "plugin.yml is missing /" + c);
        assertEquals(List.of("VexBot", "voicechat"), root.get("softdepend"));
    }

    @Test void kitPatterns() {
        assertTrue(KitMods.matches("pvp_smp", "pvp_*"));
        assertTrue(KitMods.matches("spoke", "clown*, spoke"));
        assertFalse(KitMods.matches("spokenull", "spoke"));
        assertFalse(KitMods.matches("anything", ""));
        assertTrue(KitMods.matches("null_____", "*"));
        assertFalse(KitMods.matches("a.b", "a?b"));
    }

    @Test void everySettingDefaultIsInRange() {
        for (Feature f : new FeatureRegistry().all()) for (Feature.Setting s : f.settings) {
            switch (s.kind()) {
                case INT -> { int v = (Integer) s.def(); assertTrue(v >= s.min() && v <= s.max(), f.id + "." + s.key()); }
                case CHOICE -> assertTrue(s.options().contains((String) s.def()), f.id + "." + s.key());
                case BOOL -> assertInstanceOf(Boolean.class, s.def());
                case TEXT -> assertInstanceOf(String.class, s.def());
            }
        }
    }

    @Test void stackingResolvesConflicts() {
        assertEquals(1.5, Stacking.damage(List.of(1.3, 1.3, 1.3), 1.5), 1e-9);
        assertEquals(1 / 1.5, Stacking.damage(List.of(0.5), 1.5), 1e-9);
        assertEquals(1, Stacking.effect(List.of(0, 2, 1), 2));
        assertEquals(2, Stacking.effect(List.of(0, 2, 1), 3));
        assertEquals(-1, Stacking.effect(List.of(), 3));
        assertArrayEquals(new int[]{1016, 984}, Stacking.elo(1000, 1000, 32));
        assertTrue(Stacking.elo(800, 1600, 32)[0] - 800 > 16, "upsets earn more");
        assertFalse(Stacking.rewarded(true, 10, 0, 6, -1, 60_000), "far stronger killer gets nothing");
        assertFalse(Stacking.rewarded(true, 0, 0, 6, 5_000, 60_000), "same victim too soon");
        assertTrue(Stacking.rewarded(false, 10, 0, 6, 5_000, 60_000), "guard off");
        assertEquals(40.0, Stacking.maxHealth(List.of(30.0), 20), 1e-9);
        assertEquals(2.0, Stacking.maxHealth(List.of(-40.0), 20), 1e-9);
        assertEquals(Stacking.season(0, 4, 3), Stacking.season(27, 4, 3));
        assertNotEquals(Stacking.season(0, 4, 3), Stacking.season(28, 4, 3));
        List<String> n = Stacking.notes(Set.of("lifesteal", "bliss", "unstable"), "lifesteal", 150, false);
        assertTrue(n.stream().anyMatch(s -> s.contains("snowball")), n.toString());
    }

    @Test void parseHelpers() {
        assertEquals(-1, Parse.duration("perm"));
        assertEquals(1_800_000L, Parse.duration("30m"));
        assertEquals(7 * 86_400_000L, Parse.duration("7d"));
        assertThrows(IllegalArgumentException.class, () -> Parse.duration("soon"));
        assertEquals("permanent", Parse.human(-1));
        assertEquals("2h 0m", Parse.human(7_200_000));
        assertEquals(Map.of("MACE", 1, "TOTEM_OF_UNDYING", 2), Parse.pairs("mace:1, totem_of_undying:2, junk"));
        assertEquals((2 * 3 + 1) * (2 * 3 + 1), Parse.spiral(0, 0, 3).size());
        assertEquals(new HashSet<>(List.of("a", "b")), new HashSet<>(Parse.list("a, b,\n")));
    }

    @Test void shapes() {
        assertEquals(27, new Shapes.Cuboid(0, 0, 0, 2, 2, 2).count());
        long solid = new Shapes.Sphere(0, 0, 0, 10, false).count();
        assertEquals(4.0 / 3 * Math.PI * Math.pow(10.5, 3), solid, solid * 0.03);
        long hollow = new Shapes.Sphere(0, 0, 0, 10, true).count();
        assertTrue(hollow < solid / 3 && hollow > 0);
        assertEquals(5 * 5 + 3 * 3 + 1, new Shapes.Pyramid(0, 0, 0, 3, false).count());
        assertEquals((5 * 5 - 3 * 3) + (3 * 3 - 1) + 1, new Shapes.Pyramid(0, 0, 0, 3, true).count());
        Shapes.Cylinder c = new Shapes.Cylinder(0, 64, 0, 4, 10, false);
        assertEquals(10, c.maxY() - c.minY() + 1);
        assertTrue(c.contains(4, 70, 0));
        assertFalse(c.contains(4, 74, 0));
    }

    @Test void patterns() {
        List<PatternSpec.Part> p = PatternSpec.parse("70%stone,30%minecraft:cobblestone");
        assertEquals(2, p.size());
        assertEquals("minecraft:stone", p.get(0).block());
        assertEquals(70, p.get(0).weight(), 1e-9);
        assertEquals("minecraft:oak_stairs[facing=east,half=top]", PatternSpec.parse("oak_stairs[facing=east,half=top]").get(0).block());
        assertThrows(IllegalArgumentException.class, () -> PatternSpec.parse(" "));
        assertThrows(IllegalArgumentException.class, () -> PatternSpec.parse("-5%stone"));
    }

    @Test void editBudgetIsHardCapped() {
        assertEquals(30, EditQueue.HARD_CAP_MS);
    }

    @Test void levelCurve() {
        assertEquals(0, LevelMode.levelFor(24, 20));
        assertEquals(1, LevelMode.levelFor(25, 20));
        assertEquals(10, LevelMode.levelFor(2500, 20));
        assertEquals(20, LevelMode.levelFor(1_000_000, 20));
        assertEquals(100, LevelMode.pointsFor(2));
    }

    @Test void armyScalesToHost() {
        assertEquals(0, BotMods.hostCap(60, 40, 40));
        assertTrue(BotMods.hostCap(60, 40, 0) <= 40);
        assertTrue(BotMods.hostCap(5, 40, 0) <= 5);
    }

    @Test void litematicPackedArraySpansLongs() {
        // 3 bits per entry: entry 21 starts at bit 63 and spans two longs.
        long[] arr = new long[2];
        int bits = 3;
        int[] vals = new int[42];
        for (int i = 0; i < vals.length; i++) vals[i] = i % 8;
        for (int i = 0; i < vals.length; i++) {
            long start = (long) i * bits; int a = (int) (start >> 6), off = (int) (start & 63);
            arr[a] |= ((long) vals[i]) << off;
            if (off + bits > 64) arr[a + 1] |= ((long) vals[i]) >>> (64 - off);
        }
        for (int i = 0; i < vals.length; i++) assertEquals(vals[i], Litematic_get(arr, i, bits), "index " + i);
    }
    private static int Litematic_get(long[] arr, int i, int bits) {
        try {
            var m = Litematic.class.getDeclaredMethod("get", long[].class, int.class, int.class, long.class);
            m.setAccessible(true);
            return (int) m.invoke(null, arr, i, bits, (1L << bits) - 1);
        } catch (ReflectiveOperationException e) { throw new RuntimeException(e); }
    }

    @Test void syntheticLitematic() throws IOException {
        // 2x1x2 region: palette [air, stone, glass]; blocks: stone, air, glass, stone (x fastest, then z).
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        try (DataOutputStream d = new DataOutputStream(new GZIPOutputStream(raw))) {
            d.writeByte(10); d.writeUTF("");
            d.writeByte(3); d.writeUTF("Version"); d.writeInt(6);
            d.writeByte(10); d.writeUTF("Metadata");
            d.writeByte(8); d.writeUTF("Name"); d.writeUTF("Test");
            d.writeByte(8); d.writeUTF("Author"); d.writeUTF("Homebase");
            d.writeByte(0);
            d.writeByte(10); d.writeUTF("Regions");
            d.writeByte(10); d.writeUTF("r");
            vec(d, "Position", 0, 0, 0); vec(d, "Size", 2, 1, -2);
            d.writeByte(9); d.writeUTF("BlockStatePalette"); d.writeByte(10); d.writeInt(3);
            d.writeByte(8); d.writeUTF("Name"); d.writeUTF("minecraft:air"); d.writeByte(0);
            d.writeByte(8); d.writeUTF("Name"); d.writeUTF("minecraft:stone"); d.writeByte(0);
            d.writeByte(8); d.writeUTF("Name"); d.writeUTF("minecraft:glass");
            d.writeByte(10); d.writeUTF("Properties"); d.writeByte(8); d.writeUTF("b"); d.writeUTF("2"); d.writeByte(8); d.writeUTF("a"); d.writeUTF("1"); d.writeByte(0);
            d.writeByte(0);
            long packed = 1L | (0L << 2) | (2L << 4) | (1L << 6);
            d.writeByte(12); d.writeUTF("BlockStates"); d.writeInt(1); d.writeLong(packed);
            d.writeByte(9); d.writeUTF("TileEntities"); d.writeByte(10); d.writeInt(0);
            d.writeByte(0);
            d.writeByte(0);
            d.writeByte(0);
        }
        Litematic l = Litematic.read(new ByteArrayInputStream(raw.toByteArray()));
        assertEquals("Test", l.name);
        assertEquals(2, l.sizeX); assertEquals(1, l.sizeY); assertEquals(2, l.sizeZ);
        assertEquals(3, l.blocks());
        assertEquals(List.of("minecraft:stone", "minecraft:glass[a=1,b=2]"), l.palette);
    }
    private static void vec(DataOutputStream d, String name, int x, int y, int z) throws IOException {
        d.writeByte(10); d.writeUTF(name);
        d.writeByte(3); d.writeUTF("x"); d.writeInt(x);
        d.writeByte(3); d.writeUTF("y"); d.writeInt(y);
        d.writeByte(3); d.writeUTF("z"); d.writeInt(z);
        d.writeByte(0);
    }

    @Test void bundledNullCapitalParses() throws IOException {
        try (InputStream in = getClass().getResourceAsStream("/schematics/null_capital.litematic")) {
            assertNotNull(in, "Null Capital schematic must be bundled");
            Litematic l = Litematic.read(in);
            assertEquals(348, l.sizeX); assertEquals(333, l.sizeY); assertEquals(348, l.sizeZ);
            assertEquals(1_735_752, l.blocks(), "matches the file's own TotalBlocks metadata");
            assertTrue(l.palette.size() > 1000);
            assertEquals(4122, l.blockEntities);
        }
    }

    @Test void armyCatalogueAndFormation() {
        assertNotNull(ArmyType.get("null"));
        assertNotNull(ArmyType.get("CLOWN"));
        assertNull(ArmyType.get("nobody"));
        for (ArmyType a : ArmyType.ALL) for (String arch : a.arches()) Bot.Arch.valueOf(arch);
        assertEquals("STACKED", ArmyType.get("mixed").arch(4));
        Set<String> spots = new HashSet<>();
        for (int i = 0; i < 50; i++) spots.add(Arrays.toString(ArmyType.slot(i, 50)));
        assertEquals(50, spots.size());
    }

    @Test void gridFindsTheNearestAcrossCells() {
        Grid<String> g = new Grid<>();
        g.add(1, 64, 1, "far-same-cell-edge");
        g.add(17, 64, 8, "next-cell");
        g.add(-40, 64, -40, "outside");
        assertEquals("next-cell", g.nearest(15, 64, 8, 32, x -> true));
        assertEquals("far-same-cell-edge", g.nearest(15, 64, 8, 32, x -> !x.equals("next-cell")));
        assertNull(g.nearest(15, 64, 8, 1, x -> true));
        Random r = new Random(5);
        Grid<double[]> random = new Grid<>();
        List<double[]> points = new ArrayList<>();
        for (int i = 0; i < 400; i++) { double[] p = {r.nextDouble() * 200 - 100, r.nextDouble() * 20, r.nextDouble() * 200 - 100}; points.add(p); random.add(p[0], p[1], p[2], p); }
        for (int q = 0; q < 100; q++) {
            double x = r.nextDouble() * 200 - 100, z = r.nextDouble() * 200 - 100, best = 32 * 32;
            double[] want = null;
            for (double[] p : points) { double d = (p[0] - x) * (p[0] - x) + (p[1] - 10) * (p[1] - 10) + (p[2] - z) * (p[2] - z); if (d < best) { best = d; want = p; } }
            assertSame(want, random.nearest(x, 10, z, 32, p -> true));
        }
    }

    @Test void builtInStructuresAreFilled() {
        for (String name : Structures.NAMES) {
            Litematic l = Structures.build(name);
            assertTrue(l.blocks() > 500, name);
            for (int i = 0; i < l.blocks(); i++) {
                assertTrue(l.pos[i] >= 0 && l.pos[i] < l.sizeX * l.sizeY * l.sizeZ, name);
                assertTrue(l.pal[i] >= 0 && l.pal[i] < l.palette.size(), name);
            }
        }
    }

    /** A 2x1x1 Sponge v2 file: stone, then air. */
    private static byte[] tinySchem() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream d = new DataOutputStream(new GZIPOutputStream(bytes))) {
            d.writeByte(10); d.writeUTF("Schematic");
            for (String[] dim : new String[][]{{"Width", "2"}, {"Height", "1"}, {"Length", "1"}}) { d.writeByte(2); d.writeUTF(dim[0]); d.writeShort(Integer.parseInt(dim[1])); }
            d.writeByte(10); d.writeUTF("Palette");
            d.writeByte(3); d.writeUTF("minecraft:air"); d.writeInt(0);
            d.writeByte(3); d.writeUTF("minecraft:stone"); d.writeInt(1);
            d.writeByte(0);
            d.writeByte(7); d.writeUTF("BlockData"); d.writeInt(2); d.writeByte(1); d.writeByte(0);
            d.writeByte(0);
        }
        return bytes.toByteArray();
    }

    @Test void mapPacksFindWorldsAndSchematicsAndExtractSafely(@TempDir Path dir) throws IOException {
        ByteArrayOutputStream inner = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(inner)) { entry(z, "Sky War/level.dat", new byte[]{1}); entry(z, "Sky War/region/r.0.0.mca", new byte[]{2}); }
        try (ZipOutputStream z = new ZipOutputStream(Files.newOutputStream(dir.resolve("all maps in one.zip")))) {
            entry(z, "maps/Arena One/level.dat", new byte[]{1});
            entry(z, "maps/Arena One/session.lock", new byte[]{1});
            entry(z, "maps/builds/hut.schem", tinySchem());
            entry(z, "more.zip", inner.toByteArray());
        }
        List<MapPack.Found> found = MapPack.scan(dir);
        assertEquals(List.of("arena_one", "hut", "sky_war"), found.stream().map(MapPack.Found::id).sorted().toList());
        for (MapPack.Found f : found) {
            if (f.kind() == MapPack.Kind.SCHEMATIC) {
                Litematic l = Schem.read(f.id(), new ByteArrayInputStream(MapPack.schematicBytes(f)));
                assertEquals(1, l.blocks());
                assertEquals(List.of("minecraft:stone"), l.palette);
            } else {
                Path out = dir.resolve("out_" + f.id());
                MapPack.extractWorld(f, out);
                assertTrue(Files.exists(out.resolve("level.dat")));
                assertFalse(Files.exists(out.resolve("session.lock")));
            }
        }
        Path evil = dir.resolve("evil");
        Files.createDirectories(evil);
        try (ZipOutputStream z = new ZipOutputStream(Files.newOutputStream(evil.resolve("e.zip")))) {
            entry(z, "w/level.dat", new byte[]{1});
            entry(z, "w/../../escaped.txt", new byte[]{1});
        }
        MapPack.Found bad = MapPack.scan(evil).get(0);
        assertThrows(IOException.class, () -> MapPack.extractWorld(bad, evil.resolve("x")));
        assertFalse(Files.exists(dir.resolve("escaped.txt")));
    }

    private static void entry(ZipOutputStream z, String name, byte[] data) throws IOException {
        z.putNextEntry(new ZipEntry(name));
        z.write(data);
        z.closeEntry();
    }
}
