package com.apexpvp.rank;

/**
 * Pure Elo maths (spec section 12): 5 placement matches at K=64, then K=32 in tiers 3–5 and K=24 in tiers 1–2.
 * After a promotion a player gets a 3-loss shield that stops them dropping below the new tier's floor.
 */
public final class EloCalculator {
    public static final int DEFAULT_ELO = 1000;
    public static final int PLACEMENT_MATCHES = 5;

    private final int placementMatches, kPlacement, kLow, kHigh, shieldLosses;

    public EloCalculator(int placementMatches, int kPlacement, int kLow, int kHigh, int shieldLosses) {
        this.placementMatches = placementMatches;
        this.kPlacement = kPlacement;
        this.kLow = kLow;
        this.kHigh = kHigh;
        this.shieldLosses = shieldLosses;
    }

    public static EloCalculator defaults() { return new EloCalculator(PLACEMENT_MATCHES, 64, 32, 24, 3); }

    public static double expected(int rating, int opponent) {
        return 1.0 / (1.0 + Math.pow(10.0, (opponent - rating) / 400.0));
    }

    public int kFactor(int elo, int gamesPlayed) {
        if (gamesPlayed < placementMatches) return kPlacement;
        return Tier.of(elo).number <= 2 ? kHigh : kLow;
    }

    /** Immutable rating state for one player in one kit. */
    public record Rating(int elo, int games, int shield, int peak) {
        public Tier tier() { return Tier.of(elo); }
        public boolean placed(int placementMatches) { return games >= placementMatches; }
    }

    public record Result(Rating winner, Rating loser, int winnerDelta, int loserDelta, boolean winnerPromoted, boolean loserDemoted, boolean shieldUsed) {}

    /** One match = one rating change, regardless of BO1/BO3/BO5. */
    public Result apply(Rating winner, Rating loser) {
        int kw = kFactor(winner.elo, winner.games), kl = kFactor(loser.elo, loser.games);
        int gain = (int) Math.round(kw * (1.0 - expected(winner.elo, loser.elo)));
        int loss = (int) Math.round(kl * (0.0 - expected(loser.elo, winner.elo)));
        gain = Math.max(1, gain);
        loss = Math.min(-1, loss);

        int newWinnerElo = winner.elo + gain;
        Tier wBefore = Tier.of(winner.elo), wAfter = Tier.of(newWinnerElo);
        boolean promoted = wAfter.isAbove(wBefore) && winner.games + 1 >= placementMatches;
        int winnerShield = promoted ? shieldLosses : winner.shield;

        int newLoserElo = Math.max(0, loser.elo + loss);
        Tier lBefore = Tier.of(loser.elo);
        boolean shieldUsed = false;
        int loserShield = loser.shield;
        if (loserShield > 0) {
            if (newLoserElo < lBefore.floor) { newLoserElo = lBefore.floor; shieldUsed = true; }
            loserShield--;
        }
        boolean demoted = lBefore.isAbove(Tier.of(newLoserElo));
        Rating w = new Rating(newWinnerElo, winner.games + 1, winnerShield, Math.max(winner.peak, newWinnerElo));
        Rating l = new Rating(newLoserElo, loser.games + 1, loserShield, loser.peak);
        return new Result(w, l, newWinnerElo - winner.elo, newLoserElo - loser.elo, promoted, demoted, shieldUsed);
    }

    /**
     * Inactivity decay for tier 2 and above: after {@code graceDays} idle days, lose {@code perDay} Elo for every
     * further idle day, never below {@code floor}.
     */
    public static int decayed(int elo, long idleDays, int graceDays, int perDay, int floor) {
        if (Tier.of(elo).number > 2 || idleDays <= graceDays) return elo;
        long drop = (idleDays - graceDays) * (long) perDay;
        return (int) Math.max(Math.min(elo, floor), elo - drop);
    }

    /** Matchmaking window (spec section 12): starts at ±start, widens by step every stepSeconds, capped at max. */
    public static int searchRange(long waitedMillis, int start, int step, int stepSeconds, int max) {
        long steps = Math.max(0, waitedMillis) / (stepSeconds * 1000L);
        return (int) Math.min(max, start + steps * step);
    }
}
