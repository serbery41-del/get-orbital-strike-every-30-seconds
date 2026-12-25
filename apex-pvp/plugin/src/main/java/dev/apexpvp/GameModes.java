package dev.apexpvp;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Minimal parser for the generated gamemodes.yml / maps.yml shipped in the
 * jar. Extracts per-gamemode display name, map id and balance caps (used by
 * custom-kit validation), plus per-map spawn offsets for /apexpvp map.
 */
public final class GameModes {

    public record Mode(String id, String display, String mapId,
                       int totemCap, int gapCap, int pearlCap, int windCap) {
    }

    private final Map<String, Mode> modes = new LinkedHashMap<>();
    private final Map<String, int[]> spawns = new LinkedHashMap<>(); // mapId -> spawn_a [x,y,z]
    private final Map<String, int[]> spawnsB = new LinkedHashMap<>(); // mapId -> spawn_b [x,y,z]

    public static GameModes load(InputStream gamemodesYml, InputStream mapsYml) {
        GameModes gm = new GameModes();
        if (gamemodesYml != null) {
            gm.parseGamemodes(gamemodesYml);
        }
        if (mapsYml != null) {
            gm.parseMaps(mapsYml);
        }
        return gm;
    }

    private void parseGamemodes(InputStream in) {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            String id = null;
            String display = null;
            String map = null;
            int totem = 2, gap = 64, pearl = 32, wind = 64;
            while ((line = r.readLine()) != null) {
                String trimmed = line.trim();
                if (line.startsWith("  ") && !line.startsWith("    ") && trimmed.endsWith(":")
                        && !trimmed.contains(" ")) {
                    if (id != null) {
                        modes.put(id, new Mode(id, display != null ? display : id, map, totem, gap, pearl, wind));
                    }
                    id = trimmed.substring(0, trimmed.length() - 1);
                    display = null;
                    map = null;
                    totem = 2; gap = 64; pearl = 32; wind = 64;
                } else if (id != null && trimmed.startsWith("display:")) {
                    display = unquote(trimmed.substring("display:".length()).trim());
                } else if (id != null && trimmed.startsWith("map:")) {
                    map = trimmed.substring("map:".length()).trim();
                } else if (id != null && trimmed.startsWith("totem_cap:")) {
                    totem = parseInt(trimmed.substring("totem_cap:".length()), totem);
                } else if (id != null && trimmed.startsWith("golden_apple_cap:")) {
                    gap = parseInt(trimmed.substring("golden_apple_cap:".length()), gap);
                } else if (id != null && trimmed.startsWith("ender_pearl_cap:")) {
                    pearl = parseInt(trimmed.substring("ender_pearl_cap:".length()), pearl);
                } else if (id != null && trimmed.startsWith("wind_charge_cap:")) {
                    wind = parseInt(trimmed.substring("wind_charge_cap:".length()), wind);
                }
            }
            if (id != null) {
                modes.put(id, new Mode(id, display != null ? display : id, map, totem, gap, pearl, wind));
            }
        } catch (IOException ignored) {
            // bundled resources are generated with the jar; empty is acceptable
        }
    }

    private void parseMaps(InputStream in) {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            String mapId = null;
            while ((line = r.readLine()) != null) {
                String trimmed = line.trim();
                if (line.startsWith("  ") && !line.startsWith("    ") && trimmed.endsWith(":")
                        && !trimmed.contains(" ")) {
                    mapId = trimmed.substring(0, trimmed.length() - 1);
                } else if (mapId != null && (trimmed.startsWith("spawn_a:") || trimmed.startsWith("spawn_b:"))) {
                    boolean isB = trimmed.startsWith("spawn_b:");
                    String v = unquote(trimmed.substring("spawn_a:".length()).trim());
                    String[] parts = v.replace("~", "").trim().split("\\s+");
                    if (parts.length == 3) {
                        try {
                            (isB ? spawnsB : spawns).put(mapId, new int[]{
                                    Integer.parseInt(parts[0]),
                                    Integer.parseInt(parts[1]),
                                    Integer.parseInt(parts[2])});
                        } catch (NumberFormatException ignored) {
                            // keep map without a parsed spawn
                        }
                    }
                }
            }
        } catch (IOException ignored) {
            // as above
        }
    }

    public Mode mode(String id) {
        return id == null ? null : modes.get(id);
    }

    public Set<String> modeIds() {
        return modes.keySet();
    }

    /** Modes in gamemodes.yml order (menu layout). */
    public List<Mode> modesInOrder() {
        return new ArrayList<>(modes.values());
    }

    public Set<String> mapIds() {
        return spawns.keySet();
    }

    public boolean isMapId(String arg) {
        return arg != null && spawns.containsKey(arg);
    }

    /** Gamemode id whose arena this is, or null. */
    public String modeForMap(String mapId) {
        for (Mode m : modes.values()) {
            if (mapId != null && mapId.equals(m.mapId())) {
                return m.id();
            }
        }
        return null;
    }

    /** Accepts a gamemode id or a map id; returns the map id (or null). */
    public String resolveMapId(String arg) {
        if (arg == null) {
            return null;
        }
        Mode m = modes.get(arg);
        if (m != null && m.mapId() != null) {
            return m.mapId();
        }
        if (spawns.containsKey(arg)) {
            return arg;
        }
        // fall back to mode whose map matches, or pattern guess <mode>_arena
        return modes.containsKey(arg) ? arg.replace('-', '_') + "_arena" : null;
    }

    public int[] spawnA(String mapId) {
        return mapId == null ? null : spawns.get(mapId);
    }

    public int[] spawnB(String mapId) {
        return mapId == null ? null : spawnsB.get(mapId);
    }

    private static String unquote(String v) {
        if (v.length() >= 2 && v.startsWith("\"") && v.endsWith("\"")) {
            return v.substring(1, v.length() - 1);
        }
        return v;
    }

    private static int parseInt(String v, int fallback) {
        try {
            return Integer.parseInt(v.trim());
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }
}
