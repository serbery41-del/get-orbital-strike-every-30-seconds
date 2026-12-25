package com.apexpvp.rank;

import com.apexpvp.ApexPlayer;
import com.apexpvp.ApexPvP;
import com.apexpvp.config.ApexConfig;
import com.apexpvp.config.Messages;
import com.apexpvp.storage.KitRating;
import java.util.concurrent.TimeUnit;

/** Owns the configured EloCalculator and applies inactivity decay when a player joins (spec section 12). */
public final class RankService {
    private final ApexPvP plugin;
    private EloCalculator calculator = EloCalculator.defaults();

    public RankService(ApexPvP plugin) { this.plugin = plugin; }

    public void reload() {
        ApexConfig c = plugin.cfg();
        calculator = new EloCalculator(c.placementMatches, c.kPlacement, c.kLow, c.kHigh, c.shieldLosses);
    }

    public EloCalculator calculator() { return calculator; }

    /** Decays every tier-2+ kit rating that has been idle past the grace period; at most once per day per kit. */
    public void applyDecay(ApexPlayer ap) {
        ApexConfig c = plugin.cfg();
        if (!c.decayEnabled) return;
        long now = System.currentTimeMillis();
        int totalLost = 0;
        for (KitRating r : ap.profile().ratings.values()) {
            if (r.lastPlayed <= 0) continue;
            long day = TimeUnit.DAYS.toMillis(1);
            long start = Math.max(r.lastPlayed + c.decayGraceDays * day, r.lastDecay);
            if (now <= start) continue;
            long days = (now - start) / day;
            if (days < 1) continue;
            // Only the days not yet charged: decayed() subtracts (idle - grace) * perDay.
            int target = EloCalculator.decayed(r.elo, c.decayGraceDays + days, c.decayGraceDays, c.decayPerDay, c.decayFloor);
            r.lastDecay = start + days * day;
            if (target < r.elo) {
                totalLost += r.elo - target;
                r.elo = target;
            }
        }
        if (totalLost > 0) {
            var p = ap.player();
            if (p != null) plugin.messages().send(p, "rank.decayed", Messages.p("amount", totalLost), Messages.p("days", c.decayGraceDays));
            plugin.storage().saveProfile(ap.profile().snapshot());
        }
    }
}
