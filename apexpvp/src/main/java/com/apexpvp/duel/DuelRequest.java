package com.apexpvp.duel;

import com.apexpvp.kit.Kit;
import com.apexpvp.match.MatchFormat;
import java.util.UUID;

/** A pending /duel challenge. {@code partyDuel} means leader-to-leader party vs party. */
public record DuelRequest(UUID sender, String senderName, UUID target, Kit kit, MatchFormat format, String arena, boolean partyDuel, long expiresAt) {
    public boolean expired() { return System.currentTimeMillis() > expiresAt; }
}
