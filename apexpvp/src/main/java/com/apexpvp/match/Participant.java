package com.apexpvp.match;

import com.apexpvp.storage.ProfileData;
import java.util.UUID;

/** A fighter in a match with the stats buffered for one database flush at match end. */
public final class Participant {
    public final UUID uuid;
    public final String name;
    public final Team team;
    /** Kept even if the player disconnects so the match-end flush still updates their record. */
    public final ProfileData profile;
    public boolean alive = true, left;

    // Match totals.
    public int hits, maxCombo, kills, deaths, potsThrown, potsMissed, pearls, gapples, totems, crystals, roundsWon;
    public double damageDealt, damageTaken;
    // Per round.
    public int combo, boxingHits;
    public double lastHealth = 20;
    public UUID lastAttacker;
    public long lastAttackedAt;
    public long lastComboHitAt;
    public int eloBefore, eloAfter;

    public Participant(UUID uuid, String name, Team team, ProfileData profile) {
        this.uuid = uuid;
        this.name = name;
        this.team = team;
        this.profile = profile;
    }

    public void resetRound() {
        alive = !left;
        combo = 0;
        boxingHits = 0;
        lastAttacker = null;
        lastAttackedAt = 0;
    }

    /** Potion accuracy percent, or -1 when no potions were thrown. */
    public int potAccuracy() {
        return potsThrown == 0 ? -1 : (int) Math.round(100.0 * (potsThrown - potsMissed) / potsThrown);
    }
}
