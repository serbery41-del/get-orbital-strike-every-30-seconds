package com.apexpvp.schematic;

import com.apexpvp.ApexPvP;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.*;
import java.util.concurrent.*;
import java.util.logging.Level;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * Schematic library (plugins/ApexPvP/schematics), catalog sources (schematic-sources.yml), downloads and scoring.
 * All file and network work runs on a dedicated background thread; callers get futures.
 */
public final class SchematicService {
    public static final List<String> EXTENSIONS = List.of(".schem", ".schematic", ".litematic");

    /** A parsed and scored schematic. */
    public record Loaded(String name, String file, BlockGrid grid, QualityScorer.Report report, List<String> suggestedTags, String sha256) {}

    private record Source(String id, String url, boolean enabled) {}

    private final ApexPvP plugin;
    private final File dir, incoming, cache;
    private final ExecutorService executor;
    private final Map<String, Loaded> loadedCache = new ConcurrentHashMap<>();
    private final List<Source> sources = new ArrayList<>();
    private volatile List<CatalogEntry> catalog = List.of();
    private volatile long catalogFetched;
    private long catalogTtlMillis = 600_000;
    private QualityScorer scorer = QualityScorer.defaults();
    private SchematicDownloader downloader;
    private int maxSearchResults = 8;

    public SchematicService(ApexPvP plugin) {
        this.plugin = plugin;
        dir = new File(plugin.getDataFolder(), "schematics");
        incoming = new File(dir, "incoming");
        cache = new File(dir, "cache");
        executor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "ApexPvP-Schematics");
            t.setDaemon(true);
            return t;
        });
    }

    public void load() {
        incoming.mkdirs();
        cache.mkdirs();
        YamlConfiguration q = YamlConfiguration.loadConfiguration(new File(plugin.getDataFolder(), "arena-quality.yml"));
        QualityScorer.Settings d = QualityScorer.Settings.defaults();
        scorer = new QualityScorer(new QualityScorer.Settings(
            q.getDouble("symmetry.floor", d.symmetryFloor()),
            q.getInt("footprint.min-side", d.minSide()), q.getInt("footprint.max-side", d.maxSide()), q.getInt("footprint.max-height", d.maxHeight()),
            q.getDouble("footprint.min-aspect", d.minAspect()),
            q.getDouble("line-of-sight.cover-min", d.coverMin()), q.getDouble("line-of-sight.cover-max", d.coverMax()), q.getDouble("line-of-sight.cover-zero", d.coverZero()),
            q.getInt("palette.min-types", d.paletteMin()), q.getInt("palette.max-types", d.paletteMax()), q.getDouble("palette.dominance-ok", d.dominanceOk()),
            q.getInt("performance.max-block-entities", d.maxTiles()), q.getInt("performance.max-entities", d.maxEntities()),
            q.getInt("performance.max-redstone", d.maxRedstone()), q.getInt("performance.max-blocks", d.maxBlocks()),
            q.getDouble("performance.max-liquid-share", d.maxLiquidShare())));
        YamlConfiguration src = YamlConfiguration.loadConfiguration(new File(plugin.getDataFolder(), "schematic-sources.yml"));
        sources.clear();
        ConfigurationSection s = src.getConfigurationSection("sources");
        if (s != null) for (String id : s.getKeys(false)) {
            ConfigurationSection e = s.getConfigurationSection(id);
            if (e == null || !"INDEX".equalsIgnoreCase(e.getString("type", "INDEX"))) continue;
            sources.add(new Source(id, e.getString("url", ""), e.getBoolean("enabled", true)));
        }
        catalogTtlMillis = Math.max(60, src.getInt("cache-minutes", 10) * 60L) * 1000L;
        maxSearchResults = Math.max(1, Math.min(12, src.getInt("max-search-results", 8)));
        downloader = new SchematicDownloader(plugin.cfg().allowedHosts, plugin.cfg().maxDownloadBytes, plugin.cfg().connectTimeout, plugin.cfg().readTimeout, plugin.cfg().retries);
        catalogFetched = 0;
        loadedCache.clear();
    }

    public QualityScorer scorer() { return scorer; }
    public File directory() { return dir; }
    public File incomingDirectory() { return incoming; }
    public int maxSearchResults() { return maxSearchResults; }

    private <T> CompletableFuture<T> async(Callable<T> c) {
        CompletableFuture<T> f = new CompletableFuture<>();
        try {
            executor.execute(() -> {
                try { f.complete(c.call()); } catch (Throwable t) { f.completeExceptionally(t); }
            });
        } catch (RejectedExecutionException e) {
            f.completeExceptionally(e);
        }
        return f;
    }

    public static String safeName(String name) {
        String n = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_\\-]", "_");
        if (n.isBlank() || n.length() > 48) throw new IllegalArgumentException("Name must be 1-48 characters of a-z, 0-9, _ or -");
        return n;
    }

    public List<String> names() {
        List<String> out = new ArrayList<>();
        File[] files = dir.listFiles();
        if (files != null) for (File f : files) {
            if (!f.isFile()) continue;
            for (String ext : EXTENSIONS) if (f.getName().toLowerCase(Locale.ROOT).endsWith(ext)) out.add(f.getName().substring(0, f.getName().length() - ext.length()));
        }
        Collections.sort(out);
        return out;
    }

    public List<String> incomingFiles() {
        List<String> out = new ArrayList<>();
        File[] files = incoming.listFiles();
        if (files != null) for (File f : files) if (f.isFile() && EXTENSIONS.stream().anyMatch(e -> f.getName().toLowerCase(Locale.ROOT).endsWith(e))) out.add(f.getName());
        Collections.sort(out);
        return out;
    }

    private File find(String name) {
        for (String ext : EXTENSIONS) {
            File f = new File(dir, name + ext);
            if (f.isFile()) return f;
        }
        return null;
    }

    /** Loads a library schematic, or {@code builtin:<TAG>} for a procedural design. */
    public CompletableFuture<Loaded> load(String name) {
        return async(() -> loadNow(name));
    }

    private Loaded loadNow(String name) throws IOException {
        if (name.toLowerCase(Locale.ROOT).startsWith("builtin:")) {
            String tag = name.substring(8).toUpperCase(Locale.ROOT);
            BlockGrid g = FallbackArenaGenerator.generate(tag);
            QualityScorer.Report r = scorer.score(g);
            return new Loaded("builtin:" + tag, "(procedural)", g, r, List.of(tag), "");
        }
        String n = safeName(name);
        File f = find(n);
        if (f == null) throw new IOException("No schematic called " + n + " in " + dir.getName() + "/");
        String key = f.getAbsolutePath() + ":" + f.lastModified() + ":" + f.length();
        Loaded cached = loadedCache.get(key);
        if (cached != null) return cached;
        byte[] data = Files.readAllBytes(f.toPath());
        Loaded l = parseAndScore(n, f.getName(), data);
        loadedCache.put(key, l);
        return l;
    }

    /** Loads a bundled template (resources/templates/&lt;name&gt;.litematic), or null if none is bundled. */
    private Loaded loadBundledNow(String name) throws IOException {
        String base = name.toLowerCase(Locale.ROOT).replace(".litematic", "");
        try (InputStream in = SchematicService.class.getResourceAsStream("/templates/" + base + ".litematic")) {
            if (in == null) return null;
            return parseAndScore(name, base + ".litematic", in.readAllBytes());
        }
    }

    /** Loads a bundled template asynchronously (see {@link #load}). */
    public CompletableFuture<Loaded> loadBundled(String name) {
        return async(() -> loadBundledNow(name));
    }

    private Loaded parseAndScore(String name, String fileName, byte[] data) throws IOException {
        BlockGrid g;
        try { g = SchematicParser.read(fileName, data); }
        catch (IOException e) { throw e; }
        catch (RuntimeException e) { throw new IOException("Not a valid schematic: " + e.getMessage()); }
        QualityScorer.Report r = scorer.score(g);
        return new Loaded(name, fileName, g, r, TagSuggester.suggest(g), SchematicDownloader.sha256(data));
    }

    /** Validates a file from schematics/incoming/ and moves it into the library. */
    public CompletableFuture<Loaded> importFile(String fileName) {
        return async(() -> {
            File src = new File(incoming, new File(fileName).getName());
            if (!src.isFile()) throw new IOException("No file " + src.getName() + " in schematics/incoming/");
            if (src.length() > plugin.cfg().maxDownloadBytes) throw new IOException("File is larger than schematics.max-download-bytes");
            String ext = EXTENSIONS.stream().filter(e -> src.getName().toLowerCase(Locale.ROOT).endsWith(e)).findFirst()
                .orElseThrow(() -> new IOException("Unsupported file type (use .schem, .schematic or .litematic)"));
            String name = safeName(src.getName().substring(0, src.getName().length() - ext.length()));
            byte[] data = Files.readAllBytes(src.toPath());
            Loaded l = parseAndScore(name, name + ext, data);
            if (find(name) != null) throw new IOException("A schematic called " + name + " already exists");
            Files.move(src.toPath(), new File(dir, name + ext).toPath(), StandardCopyOption.REPLACE_EXISTING);
            return l;
        });
    }

    /** Downloads by URL or catalog id, validates it parses, then saves it as {@code name}. */
    public CompletableFuture<Loaded> fetch(String urlOrId, String name) {
        return async(() -> {
            String n = safeName(name);
            if (find(n) != null) throw new IOException("A schematic called " + n + " already exists");
            String url = urlOrId, sha = null;
            if (!urlOrId.toLowerCase(Locale.ROOT).startsWith("https://")) {
                CatalogEntry e = catalogNow().stream().filter(c -> c.id().equalsIgnoreCase(urlOrId)).findFirst()
                    .orElseThrow(() -> new IOException("No catalog entry with id " + urlOrId + " (and it is not an https:// URL)"));
                url = e.url();
                sha = e.sha256();
            }
            SchematicDownloader.Result res = downloader.download(url, sha);
            String ext = extensionFor(res.finalUrl(), res.data());
            Loaded l = parseAndScore(n, n + ext, res.data());
            Files.write(new File(dir, n + ext).toPath(), res.data());
            return l;
        });
    }

    private static String extensionFor(String url, byte[] data) {
        String path = url.toLowerCase(Locale.ROOT);
        int q = path.indexOf('?');
        if (q >= 0) path = path.substring(0, q);
        for (String e : EXTENSIONS) if (path.endsWith(e)) return e;
        try {
            Map<String, Object> root = Nbt.read(new java.io.ByteArrayInputStream(data));
            if (root.containsKey("Regions")) return ".litematic";
            if (root.get("Blocks") instanceof byte[]) return ".schematic";
        } catch (IOException ignored) {
            // parse step will report the real error
        }
        return ".schem";
    }

    private List<CatalogEntry> catalogNow() {
        if (System.currentTimeMillis() - catalogFetched < catalogTtlMillis && !catalog.isEmpty()) return catalog;
        List<CatalogEntry> all = new ArrayList<>();
        for (String tag : FallbackArenaGenerator.TAGS) {
            all.add(new CatalogEntry("builtin:" + tag, "Apex procedural " + tag.toLowerCase(Locale.ROOT).replace('_', ' '), "", "", List.of(tag), "ApexPvP", "bundled", "builtin"));
        }
        for (Source s : sources) {
            if (!s.enabled() || s.url().isBlank()) continue;
            try {
                SchematicDownloader.Result r = downloader.download(s.url(), null);
                all.addAll(parseIndex(s.id(), new String(r.data(), StandardCharsets.UTF_8)));
            } catch (IOException | RuntimeException e) {
                plugin.getLogger().log(Level.WARNING, "Catalog source " + s.id() + " unavailable: " + e.getMessage());
            }
        }
        catalog = List.copyOf(all);
        catalogFetched = System.currentTimeMillis();
        return catalog;
    }

    /** Parses an index document: {"schematics":[{"id","name","url","sha256","tags":[],"author","license"}]}. */
    public static List<CatalogEntry> parseIndex(String sourceId, String json) {
        List<CatalogEntry> out = new ArrayList<>();
        JsonElement root = JsonParser.parseString(json);
        JsonArray arr = root.isJsonArray() ? root.getAsJsonArray() : root.getAsJsonObject().getAsJsonArray("schematics");
        if (arr == null) return out;
        for (JsonElement el : arr) {
            if (!el.isJsonObject()) continue;
            JsonObject o = el.getAsJsonObject();
            if (!o.has("id") || !o.has("url")) continue;
            List<String> tags = new ArrayList<>();
            if (o.has("tags")) for (JsonElement t : o.getAsJsonArray("tags")) tags.add(t.getAsString().toUpperCase(Locale.ROOT));
            out.add(new CatalogEntry(o.get("id").getAsString(), str(o, "name", o.get("id").getAsString()), o.get("url").getAsString(), str(o, "sha256", ""),
                tags, str(o, "author", "?"), str(o, "license", "?"), sourceId));
        }
        return out;
    }

    private static String str(JsonObject o, String k, String def) { return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString() : def; }

    /** A search hit, scored after a cached download so the browser can show real numbers. */
    public record Hit(CatalogEntry entry, Loaded loaded, String error) {}

    public CompletableFuture<List<Hit>> search(String query, String tag) {
        return async(() -> {
            List<Hit> hits = new ArrayList<>();
            for (CatalogEntry e : catalogNow()) {
                if (!e.matches(query, tag)) continue;
                if (hits.size() >= maxSearchResults) break;
                try {
                    if (e.id().startsWith("builtin:")) { hits.add(new Hit(e, loadNow(e.id()), null)); continue; }
                    File cached = new File(cache, SchematicDownloader.sha256((e.source() + "/" + e.id()).getBytes(StandardCharsets.UTF_8)).substring(0, 24) + ".bin");
                    byte[] data;
                    if (cached.isFile() && (e.sha256().isBlank() || SchematicDownloader.sha256(Files.readAllBytes(cached.toPath())).equalsIgnoreCase(e.sha256()))) {
                        data = Files.readAllBytes(cached.toPath());
                    } else {
                        data = downloader.download(e.url(), e.sha256()).data();
                        Files.write(cached.toPath(), data);
                    }
                    String ext = extensionFor(e.url(), data);
                    hits.add(new Hit(e, parseAndScore(e.id(), e.id() + ext, data), null));
                } catch (IOException | RuntimeException ex) {
                    hits.add(new Hit(e, null, ex.getMessage()));
                }
            }
            return hits;
        });
    }

    public CompletableFuture<List<Loaded>> loadAll() {
        return async(() -> {
            List<Loaded> out = new ArrayList<>();
            for (String n : names()) {
                try { out.add(loadNow(n)); } catch (IOException | RuntimeException e) { plugin.getLogger().warning("Schematic " + n + ": " + e.getMessage()); }
            }
            return out;
        });
    }

    public void shutdown() {
        executor.shutdownNow();
    }
}
