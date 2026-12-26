package com.apexpvp;

import static org.junit.jupiter.api.Assertions.*;

import com.apexpvp.schematic.*;
import java.util.List;
import org.junit.jupiter.api.Test;

class SchematicTest {
    private final QualityScorer scorer = QualityScorer.defaults();

    @Test
    void everyFallbackArenaScoresAtLeastSeventy() {
        for (String tag : FallbackArenaGenerator.TAGS) {
            BlockGrid g = FallbackArenaGenerator.generate(tag);
            QualityScorer.Report r = scorer.score(g);
            assertTrue(r.total() >= 70, tag + " scored " + r.summary() + " " + r.reasons());
            assertTrue(r.spawns() != null && r.spawns().length >= 2, tag + " has two spawns");
            assertEquals(r.total(), r.symmetry() + r.footprint() + r.palette() + r.performance());
        }
    }

    @Test
    void unknownTagIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> FallbackArenaGenerator.generate("NOPE"));
    }

    @Test
    void lopsidedSingleBlockSlabScoresBadly() {
        BlockGrid.Builder b = new BlockGrid.Builder(200, 2, 6);
        b.fill(0, 0, 0, 199, 0, 5, "minecraft:stone");
        b.fill(0, 1, 0, 20, 1, 5, "minecraft:stone");
        QualityScorer.Report r = scorer.score(b.build("bad", "test", "test"));
        assertTrue(r.total() < 70, r.summary() + " " + r.reasons());
    }

    @Test
    void gradesAndSummary() {
        assertEquals("A+", QualityScorer.grade(88));
        assertEquals("B", QualityScorer.grade(70));
        assertEquals("F", QualityScorer.grade(10));
    }

    @Test
    void tagSuggesterRecognisesFallbackShapes() {
        assertTrue(TagSuggester.suggest(FallbackArenaGenerator.generate("SUMO")).contains("SUMO"));
        assertTrue(TagSuggester.suggest(FallbackArenaGenerator.generate("CRYSTAL")).contains("FLAT_BEDROCK"));
        assertTrue(TagSuggester.suggest(FallbackArenaGenerator.generate("FLAT_BEDROCK")).contains("FLAT_BEDROCK"));
        assertTrue(TagSuggester.suggest(FallbackArenaGenerator.generate("MOLE")).contains("MOLE"));
        for (String tag : FallbackArenaGenerator.TAGS) assertFalse(TagSuggester.suggest(FallbackArenaGenerator.generate(tag)).isEmpty(), tag);
        assertTrue(TagSuggester.suggest(new BlockGrid.Builder(8, 8, 8).build("empty", "t", "t")).isEmpty());
    }

    @Test
    void parseIndexReadsEntriesAndSkipsBadOnes() {
        String json = """
            {"schematics":[
              {"id":"a","name":"Arena A","url":"https://raw.githubusercontent.com/x/y/main/a.schem","sha256":"ab","tags":["crystal","flat"],"author":"me","license":"MIT"},
              {"id":"no-url"},
              {"id":"b","url":"https://github.com/x/b.schem"}
            ]}""";
        List<CatalogEntry> list = SchematicService.parseIndex("src", json);
        assertEquals(2, list.size());
        CatalogEntry a = list.get(0);
        assertEquals("Arena A", a.name());
        assertEquals(List.of("CRYSTAL", "FLAT"), a.tags());
        assertEquals("src", a.source());
        assertTrue(a.matches("arena", "CRYSTAL"));
        assertFalse(a.matches(null, "SUMO"));
        assertEquals("b", list.get(1).name());
        assertEquals("?", list.get(1).author());
        assertEquals(1, SchematicService.parseIndex("s", "[{\"id\":\"c\",\"url\":\"https://x\"}]").size());
    }
}
