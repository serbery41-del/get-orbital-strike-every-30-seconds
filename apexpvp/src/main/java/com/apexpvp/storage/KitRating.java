package com.apexpvp.storage;

import com.apexpvp.rank.EloCalculator;
import com.apexpvp.rank.Tier;

/** Mutable per-kit rating owned by the main thread; copied before it is handed to the database thread. */
public final class KitRating {
    public final String kitId;
    public int elo, games, wins, losses, shield, peak;
    public long lastPlayed, lastDecay;

    public KitRating(String kitId, int elo) {
        this.kitId = kitId;
        this.elo = elo;
        this.peak = elo;
    }

    public KitRating copy() {
        KitRating k = new KitRating(kitId, elo);
        k.games = games; k.wins = wins; k.losses = losses; k.shield = shield; k.peak = peak; k.lastPlayed = lastPlayed; k.lastDecay = lastDecay;
        return k;
    }

    public Tier tier() { return Tier.of(elo); }
    public EloCalculator.Rating rating() { return new EloCalculator.Rating(elo, games, shield, peak); }

    public void apply(EloCalculator.Rating r) {
        elo = r.elo(); games = r.games(); shield = r.shield(); peak = r.peak();
    }
}
