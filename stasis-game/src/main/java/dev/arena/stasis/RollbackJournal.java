package dev.arena.stasis;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Remembers the ORIGINAL value of every key the first time it changes during a game.
 * Later changes to the same key are ignored, so restoring puts things back exactly as they
 * were before the game, no matter how many times a block was changed in between.
 */
public final class RollbackJournal<K, V> {
    private final Map<K, V> originals = new LinkedHashMap<>();

    /** Records the value only if this key has not been seen yet. Returns true if it was recorded. */
    public boolean recordIfAbsent(K key, Supplier<V> original) {
        if (originals.containsKey(key)) return false;
        originals.put(key, original.get());
        return true;
    }

    public boolean contains(K key) { return originals.containsKey(key); }
    public int size() { return originals.size(); }
    public Collection<Map.Entry<K, V>> entries() { return originals.entrySet(); }
    public void clear() { originals.clear(); }
}
