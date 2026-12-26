package com.apexpvp;

import static org.junit.jupiter.api.Assertions.*;

import com.apexpvp.rank.EloCalculator;
import com.apexpvp.rank.EloCalculator.Rating;
import com.apexpvp.rank.Tier;
import org.junit.jupiter.api.Test;

class EloAndTierTest {
    private final EloCalculator calc = EloCalculator.defaults();

    @Test
    void tierBoundariesMatchTheSpec() {
        assertEquals(Tier.LT5, Tier.of(0));
        assertEquals(Tier.LT5, Tier.of(899));
        assertEquals(Tier.HT5, Tier.of(900));
        assertEquals(Tier.LT4, Tier.of(1000));
        assertEquals(Tier.HT4, Tier.of(1100));
        assertEquals(Tier.LT3, Tier.of(1200));
        assertEquals(Tier.HT3, Tier.of(1300));
        assertEquals(Tier.LT2, Tier.of(1400));
        assertEquals(Tier.HT2, Tier.of(1500));
        assertEquals(Tier.HT2, Tier.of(1649));
        assertEquals(Tier.LT1, Tier.of(1650));
        assertEquals(Tier.LT1, Tier.of(1799));
        assertEquals(Tier.HT1, Tier.of(1800));
        assertEquals(Tier.HT1, Tier.of(5000));
        assertEquals("1800+", Tier.HT1.range());
        assertEquals("0–899", Tier.LT5.range());
        assertTrue(Tier.HT1.isAbove(Tier.LT1));
    }

    @Test
    void kFactorsFollowPlacementAndTier() {
        assertEquals(64, calc.kFactor(1000, 0));
        assertEquals(64, calc.kFactor(1700, 4));
        assertEquals(32, calc.kFactor(1000, 5));
        assertEquals(32, calc.kFactor(1399, 50));
        assertEquals(24, calc.kFactor(1400, 5));
        assertEquals(24, calc.kFactor(1900, 99));
    }

    @Test
    void evenMatchMovesHalfTheKFactor() {
        EloCalculator.Result r = calc.apply(new Rating(1000, 10, 0, 1000), new Rating(1000, 10, 0, 1000));
        assertEquals(16, r.winnerDelta());
        assertEquals(-16, r.loserDelta());
        assertEquals(1016, r.winner().elo());
        assertEquals(984, r.loser().elo());
        assertEquals(11, r.winner().games());
    }

    @Test
    void placementUsesK64() {
        EloCalculator.Result r = calc.apply(new Rating(1000, 0, 0, 1000), new Rating(1000, 0, 0, 1000));
        assertEquals(32, r.winnerDelta());
        assertEquals(-32, r.loserDelta());
    }

    @Test
    void upsetGainsMoreThanExpectedWin() {
        int upset = calc.apply(new Rating(1000, 20, 0, 1000), new Rating(1400, 20, 0, 1400)).winnerDelta();
        int expected = calc.apply(new Rating(1400, 20, 0, 1400), new Rating(1000, 20, 0, 1000)).winnerDelta();
        assertTrue(upset > expected, upset + " vs " + expected);
        assertTrue(expected >= 1);
    }

    @Test
    void promotionGrantsAThreeLossShieldThatHoldsTheFloor() {
        EloCalculator.Result promo = calc.apply(new Rating(1195, 20, 0, 1195), new Rating(1195, 20, 0, 1195));
        assertTrue(promo.winnerPromoted());
        assertEquals(Tier.LT3, promo.winner().tier());
        assertEquals(3, promo.winner().shield());

        Rating shielded = new Rating(1205, 21, 3, 1205);
        for (int i = 0; i < 3; i++) {
            EloCalculator.Result loss = calc.apply(new Rating(1205, 30, 0, 1205), shielded);
            assertEquals(1200, loss.loser().elo(), "shield keeps the tier floor");
            assertFalse(loss.loserDemoted());
            assertTrue(loss.shieldUsed());
            shielded = loss.loser();
        }
        assertEquals(0, shielded.shield());
        EloCalculator.Result fourth = calc.apply(new Rating(1205, 30, 0, 1205), shielded);
        assertTrue(fourth.loserDemoted());
        assertTrue(fourth.loser().elo() < 1200);
    }

    @Test
    void decayOnlyAffectsTierTwoAndAboveAfterFourteenDays() {
        assertEquals(1300, EloCalculator.decayed(1300, 60, 14, 15, 1400));
        assertEquals(1600, EloCalculator.decayed(1600, 14, 14, 15, 1400));
        assertEquals(1585, EloCalculator.decayed(1600, 15, 14, 15, 1400));
        assertEquals(1400, EloCalculator.decayed(1600, 400, 14, 15, 1400));
    }

    @Test
    void matchmakingWindowWidens() {
        assertEquals(100, EloCalculator.searchRange(0, 100, 50, 5, 600));
        assertEquals(100, EloCalculator.searchRange(4_999, 100, 50, 5, 600));
        assertEquals(150, EloCalculator.searchRange(5_000, 100, 50, 5, 600));
        assertEquals(350, EloCalculator.searchRange(25_000, 100, 50, 5, 600));
        assertEquals(600, EloCalculator.searchRange(3_600_000, 100, 50, 5, 600));
    }
}
