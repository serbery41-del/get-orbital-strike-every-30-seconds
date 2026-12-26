package com.apexpvp.storage;

import java.util.List;

/** Summary row written once per finished match, together with every participant's updated profile. */
public record MatchRecord(String kitId, boolean ranked, String format, List<String> winners, List<String> losers, String score,
                          int eloChange, long durationMillis, long endedAt, List<ProfileData> profiles) {}
