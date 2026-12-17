package dev.arena.stasis;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class CoreTest {
    @Test
    void arenaIsExactly400BlocksWide() {
        Arena a = new Arena(0, 0, 400, 12);
        assertEquals(-200, a.minX());
        assertEquals(199, a.maxX());
        assertEquals(400, a.maxX() - a.minX() + 1);
        assertEquals(400, a.maxZ() - a.minZ() + 1);
        assertEquals(0.0, a.borderCenterX());
    }

    @Test
    void arenaWorksOffCenterAndNegative() {
        Arena a = new Arena(-1037, 5521, 400, 12);
        assertEquals(-1237, a.minX());
        assertEquals(-838, a.maxX());
        assertEquals(5321, a.minZ());
        assertEquals(5720, a.maxZ());
        assertTrue(a.contains(-1237, 5321));
        assertFalse(a.contains(-1238, 5321));
        assertFalse(a.contains(-837, 5500));
    }

    @Test
    void randomColumnsStayInsideTheMargin() {
        Arena a = new Arena(123, -456, 400, 12);
        Random r = new Random(42);
        for (int i = 0; i < 20000; i++) {
            int[] c = a.randomColumn(r);
            assertTrue(a.containsWithMargin(c[0], c[1]), "outside margin: " + c[0] + "," + c[1]);
        }
    }

    @Test
    void randomColumnsCoverTheWholeArea() {
        Arena a = new Arena(0, 0, 400, 12);
        Random r = new Random(7);
        int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE;
        for (int i = 0; i < 50000; i++) {
            int[] c = a.randomColumn(r);
            minX = Math.min(minX, c[0]);
            maxX = Math.max(maxX, c[0]);
        }
        assertEquals(a.minX() + 12, minX);
        assertEquals(a.maxX() - 12, maxX);
    }

    @Test
    void arenaRejectsBadSizes() {
        assertThrows(IllegalArgumentException.class, () -> new Arena(0, 0, 8, 0));
        assertThrows(IllegalArgumentException.class, () -> new Arena(0, 0, 400, 200));
    }

    @Test
    void spacingCheck() {
        List<int[]> taken = new ArrayList<>();
        taken.add(new int[]{0, 0});
        assertFalse(Arena.farEnough(taken, 10, 10, 20));
        assertTrue(Arena.farEnough(taken, 20, 0, 20));
        assertTrue(Arena.farEnough(new ArrayList<>(), 0, 0, 1000));
    }

    @Test
    void itemSpecParsing() {
        ItemSpec bow = ItemSpec.parse("bow 1 power:4 punch:1");
        assertEquals("BOW", bow.material());
        assertEquals(1, bow.amount());
        assertEquals(4, bow.enchantments().get("power"));
        assertEquals(1, bow.enchantments().get("punch"));
        assertNull(bow.potion());

        ItemSpec arrows = ItemSpec.parse("ARROW 32");
        assertEquals(32, arrows.amount());
        assertTrue(arrows.enchantments().isEmpty());

        ItemSpec potion = ItemSpec.parse("SPLASH_POTION 2 potion:STRONG_HEALING");
        assertEquals("strong_healing", potion.potion());

        assertEquals(1, ItemSpec.parse("TRIDENT loyalty:3").amount());
    }

    @Test
    void itemSpecRejectsGarbage() {
        assertThrows(IllegalArgumentException.class, () -> ItemSpec.parse(""));
        assertThrows(IllegalArgumentException.class, () -> ItemSpec.parse("ARROW 0"));
        assertThrows(IllegalArgumentException.class, () -> ItemSpec.parse("ARROW 65"));
        assertThrows(IllegalArgumentException.class, () -> ItemSpec.parse("BOW power"));
        assertThrows(IllegalArgumentException.class, () -> ItemSpec.parse("BOW power:x"));
        assertThrows(IllegalArgumentException.class, () -> ItemSpec.parse("BO-W"));
    }

    @Test
    void journalKeepsOnlyTheFirstOriginal() {
        RollbackJournal<Pos, String> j = new RollbackJournal<>();
        AtomicInteger reads = new AtomicInteger();
        assertTrue(j.recordIfAbsent(new Pos(1, 2, 3), () -> { reads.incrementAndGet(); return "grass"; }));
        assertFalse(j.recordIfAbsent(new Pos(1, 2, 3), () -> { reads.incrementAndGet(); return "cobweb"; }));
        assertEquals(1, reads.get(), "second change must not even read the block");
        assertEquals(1, j.size());
        assertEquals("grass", j.entries().iterator().next().getValue());
        j.clear();
        assertEquals(0, j.size());
    }

    @Test
    void posRoundTrip() {
        Pos p = new Pos(-12, -64, 3000000);
        assertEquals(p, Pos.decode(p.encode()));
        assertEquals(new Pos(-11, -62, 3000003), p.offset(1, 2, 3));
        assertThrows(IllegalArgumentException.class, () -> Pos.decode("1,2"));
    }

    @Test
    void chamberLayoutIsAWorkingStasis() {
        List<ChamberLayout.Placement> all = ChamberLayout.placements();
        Set<String> seen = new HashSet<>();
        for (ChamberLayout.Placement p : all)
            assertTrue(seen.add(p.dx() + "," + p.dy() + "," + p.dz()), "duplicate position " + p);

        ChamberLayout.Placement soul = find(all, 0, 0, 0);
        assertEquals(ChamberLayout.Part.SOUL_SAND, soul.part());
        assertEquals(ChamberLayout.Part.BUBBLE_COLUMN, find(all, 0, 1, 0).part());
        assertEquals(ChamberLayout.Part.BUBBLE_COLUMN, find(all, 0, 2, 0).part());
        assertEquals(ChamberLayout.Part.TRAPDOOR, find(all, 0, ChamberLayout.TRAPDOOR_DY, 0).part());

        // the water column is sealed on all four sides at every height
        for (int dy = 0; dy < ChamberLayout.HEIGHT; dy++)
            for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}})
                assertNotEquals(ChamberLayout.Part.CLEAR, find(all, d[0], dy, d[1]).part());

        // the button hangs on a solid support and faces the open arrival side
        assertEquals(ChamberLayout.Part.BUTTON, find(all, ChamberLayout.BUTTON_DX, ChamberLayout.BUTTON_DY, ChamberLayout.BUTTON_DZ).part());
        assertEquals(ChamberLayout.Part.BUTTON_SUPPORT, find(all, ChamberLayout.BUTTON_DX, ChamberLayout.BUTTON_DY, ChamberLayout.BUTTON_DZ - 1).part());

        // arrival spot: two clear blocks for the body, solid floor, button within reach
        assertEquals(ChamberLayout.Part.CLEAR, find(all, ChamberLayout.ARRIVAL_DX, ChamberLayout.ARRIVAL_DY, ChamberLayout.ARRIVAL_DZ).part());
        assertEquals(ChamberLayout.Part.CLEAR, find(all, ChamberLayout.ARRIVAL_DX, ChamberLayout.ARRIVAL_DY + 1, ChamberLayout.ARRIVAL_DZ).part());
        assertEquals(ChamberLayout.Part.FOUNDATION, find(all, ChamberLayout.ARRIVAL_DX, ChamberLayout.ARRIVAL_DY - 1, ChamberLayout.ARRIVAL_DZ).part());
        double eyeToButton = Math.hypot(ChamberLayout.ARRIVAL_DZ - (ChamberLayout.BUTTON_DZ + 0.5),
                (ChamberLayout.ARRIVAL_DY + 1.62) - (ChamberLayout.BUTTON_DY + 0.5));
        assertTrue(eyeToButton < 3.0, "button should be easy to reach from the arrival spot");
        assertTrue(ChamberLayout.PEARL_DY > 1 && ChamberLayout.PEARL_DY < ChamberLayout.TRAPDOOR_DY + 1);
    }

    private static ChamberLayout.Placement find(List<ChamberLayout.Placement> all, int dx, int dy, int dz) {
        for (ChamberLayout.Placement p : all) if (p.dx() == dx && p.dy() == dy && p.dz() == dz) return p;
        fail("no block at " + dx + "," + dy + "," + dz);
        return null;
    }

    @Test
    void arenaIs700BlocksWideByDefault() {
        Arena a = new Arena(0, 0, 700, 12);
        assertEquals(-350, a.minX());
        assertEquals(349, a.maxX());
        assertEquals(700, a.maxX() - a.minX() + 1);
        Random r = new Random(1);
        int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE;
        for (int i = 0; i < 20000; i++) {
            int[] c = a.randomColumn(r);
            assertTrue(a.containsWithMargin(c[0], c[1]));
            minX = Math.min(minX, c[0]);
            maxX = Math.max(maxX, c[0]);
        }
        // spots really spread over the whole arena, not clustered
        assertTrue(minX < -320 && maxX > 320, minX + ".." + maxX);
    }

    @Test
    void itemSpecFormatRoundTrips() {
        for (String line : List.of("NETHERITE_SWORD 1 sharpness:5 unbreaking:3", "SPLASH_POTION 3 potion:strong_healing", "DIAMOND 16",
                "TIPPED_ARROW 16 potion:strong_harming", "BOW 1 power:5 punch:2 flame:1")) {
            ItemSpec spec = ItemSpec.parse(line);
            assertEquals(spec, ItemSpec.parse(spec.format()), line);
        }
        assertEquals("16x Diamond", ItemSpec.parse("DIAMOND 16").displayName());
        assertEquals("3x Splash Potion (Strong Healing)", ItemSpec.parse("SPLASH_POTION 3 potion:strong_healing").displayName());
        assertEquals("Sharpness V, Unbreaking III", ItemSpec.parse("NETHERITE_SWORD 1 sharpness:5 unbreaking:3").enchantSummary());
    }

    @Test
    void rewardPicksThreeDifferentOptionsFromAllForty() {
        Random r = new Random(7);
        Set<Integer> seen = new HashSet<>();
        for (int i = 0; i < 2000; i++) {
            List<Integer> pick = Rewards.pickDistinct(40, 3, r);
            assertEquals(3, pick.size());
            assertEquals(3, new HashSet<>(pick).size(), "options must be different");
            for (int x : pick) assertTrue(x >= 0 && x < 40);
            seen.addAll(pick);
        }
        assertEquals(40, seen.size(), "every one of the 40 rewards can come up");
        assertEquals(2, Rewards.pickDistinct(2, 3, r).size());
    }

    @Test
    void shippedConfigHasRequestedValues() throws Exception {
        org.bukkit.configuration.file.YamlConfiguration c = org.bukkit.configuration.file.YamlConfiguration
                .loadConfiguration(new java.io.File("src/main/resources/config.yml"));
        assertEquals(700, c.getInt("border-size"));
        assertEquals(12, c.getInt("random-count"));
        assertEquals(300, c.getInt("border-shrink.delay-seconds"), "shrink after 5 minutes");
        assertTrue(c.getBoolean("border-shrink.enabled"));
        assertTrue(c.getInt("border-shrink.final-size") < 700);
        List<String> randomItems = c.getStringList("random-items");
        assertEquals(36, randomItems.size());
        assertEquals(36, new HashSet<>(randomItems).size());
        List<String> rewards = c.getStringList("reward-items");
        assertEquals(40, rewards.size(), "40 reward possibilities");
        assertEquals(40, new HashSet<>(rewards).size(), "no duplicate rewards");
        for (String line : rewards) ItemSpec.parse(line);
        for (String line : randomItems) ItemSpec.parse(line);
        assertTrue(randomItems.size() >= c.getInt("random-count"));
    }

    @Test
    void shrinkTimeIsReadable() {
        assertEquals("5 minutes", Arena.describeSeconds(300));
        assertEquals("1 minute", Arena.describeSeconds(60));
        assertEquals("45 seconds", Arena.describeSeconds(45));
    }

    @Test
    void kitHas32XpBottlesAnd16WindCharges() {
        assertEquals(32, Kits.XP_BOTTLES);
        assertEquals(16, Kits.WIND_CHARGES);
    }

    @Test
    void armorIsRandomButNeverWorseThanDiamondProtectionTwo() {
        java.util.Random r = new java.util.Random(7);
        Set<String> seen = new HashSet<>();
        int[] netheriteCount = new int[5];
        for (int i = 0; i < 4000; i++) {
            List<Kits.ArmorPiece> armor = Kits.rollArmor(Kits.ArmorRules.DEFAULT, r);
            assertEquals(4, armor.size());
            int n = 0;
            for (int slot = 0; slot < 4; slot++) {
                Kits.ArmorPiece p = armor.get(slot);
                assertEquals(slot, p.slot());
                assertTrue(p.protection() >= 2 && p.protection() <= 3, p.describe());
                if (p.netherite()) n++;
                seen.add(p.describe());
            }
            assertTrue(n >= 1, "everyone gets at least one netherite piece");
            netheriteCount[n]++;
        }
        assertEquals(16, seen.size(), "every slot x material x protection combination comes up");
        assertTrue(netheriteCount[1] > netheriteCount[2] && netheriteCount[2] > netheriteCount[3], java.util.Arrays.toString(netheriteCount));
        // misconfiguration can't go below diamond Protection II
        Kits.ArmorRules bad = new Kits.ArmorRules(0, 1, -3, 5);
        assertEquals(2, bad.minProtection());
        assertEquals(2, bad.maxProtection());
        assertEquals(0, bad.netheritePieces());
        assertEquals(1.0, bad.netheriteChance());
    }
}
