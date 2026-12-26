package com.apexpvp.storage;

import java.util.UUID;

/** One leaderboard row. {@code value} is Elo for kit boards and wins for the global board. */
public record LeaderboardEntry(UUID uuid, String name, int value, int wins, int losses) {}
