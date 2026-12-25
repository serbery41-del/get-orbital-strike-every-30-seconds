package com.apexpvp.queue;

import com.apexpvp.ApexPlayer;
import com.apexpvp.kit.Kit;

/** One solo player waiting in a kit queue. */
public final class QueueEntry {
    public final ApexPlayer player;
    public final Kit kit;
    public final boolean ranked;
    public final long joinedAt = System.currentTimeMillis();
    public final int elo;
    /** Current Elo search half-width; widens over time (spec section 12). */
    public int range;

    public QueueEntry(ApexPlayer player, Kit kit, boolean ranked, int elo, int range) {
        this.player = player;
        this.kit = kit;
        this.ranked = ranked;
        this.elo = elo;
        this.range = range;
    }
}
