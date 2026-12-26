package com.apexpvp.storage;

import java.util.*;
import java.util.concurrent.CompletableFuture;

/**
 * Persistence boundary. Every method that touches the database runs on the storage executor and returns a future;
 * {@link #loadProfileBlocking} is the one exception and is only called from AsyncPlayerPreLoginEvent, which already
 * runs off the main thread.
 */
public interface StorageProvider {
    void init() throws Exception;

    String name();

    ProfileData loadProfileBlocking(UUID uuid, String name) throws Exception;

    CompletableFuture<ProfileData> loadProfile(UUID uuid);

    CompletableFuture<Optional<UUID>> findUuid(String name);

    CompletableFuture<Void> saveProfile(ProfileData snapshot);

    CompletableFuture<Void> saveMatch(MatchRecord record);

    CompletableFuture<Void> saveLayout(UUID uuid, String kitId, int preset, String dataOrNull);

    CompletableFuture<List<LeaderboardEntry>> topRatings(String kitId, int limit);

    CompletableFuture<List<LeaderboardEntry>> topWins(int limit);

    CompletableFuture<Integer> rankPosition(String kitId, int elo);

    void close();
}
