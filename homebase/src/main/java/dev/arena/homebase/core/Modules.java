package dev.arena.homebase.core;

import dev.arena.homebase.HomebasePlugin;
import java.util.*;

/** Starts and stops feature modules. Only enabled modules exist as objects; the rest cost nothing. */
public final class Modules {
    private final HomebasePlugin hb;
    private final Map<String, Mod> running = new LinkedHashMap<>();
    public Modules(HomebasePlugin hb) { this.hb = hb; }

    public void startAll() { for (Feature f : hb.registry.all()) if (hb.settings.enabled(f)) start(f); }
    public void stopAll() { for (String id : new ArrayList<>(running.keySet())) stop(id); }

    public boolean running(String id) { return running.containsKey(id); }
    @SuppressWarnings("unchecked")
    public <T extends Mod> T get(String id, Class<T> type) { Mod m = running.get(id); return type.isInstance(m) ? (T) m : null; }
    public int count() { return running.size(); }

    public void start(Feature f) {
        if (!f.implemented() || running.containsKey(f.id)) return;
        Mod m = f.create();
        m.init(hb, f);
        try { m.start(); running.put(f.id, m); }
        catch (Exception e) {
            hb.getLogger().warning("Feature " + f.id + " failed to start: " + e);
            try { m.stop(); } catch (Exception ignored) {}
        }
        hb.onModulesChanged();
    }

    public void stop(String id) {
        Mod m = running.remove(id);
        if (m == null) return;
        try { m.stop(); } catch (Exception e) { hb.getLogger().warning("Feature " + id + " failed to stop cleanly: " + e); }
        hb.onModulesChanged();
    }

    /** Applies the config value: starts, stops or restarts (to pick up new settings). */
    public void apply(Feature f) {
        stop(f.id);
        if (hb.settings.enabled(f)) start(f);
    }
}
