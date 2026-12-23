package dev.arena.homebase.common;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/**
 * Finds worlds and schematics inside map packs (for example one big "all maps in one.zip"), including zips nested
 * one level down, and extracts them safely. Drop packs into the maps folder; nothing is downloaded.
 */
public final class MapPack {
    private MapPack() {}
    public enum Kind { WORLD, SCHEMATIC }

    /** One usable map. source is the zip (or loose schematic file); path is the folder or file inside the zip. */
    public record Found(String id, Kind kind, Path source, String path) {}

    private static final long MAX_EXTRACT = 20L << 30;

    public static synchronized List<Found> scan(Path dir) throws IOException {
        List<Found> out = new ArrayList<>();
        if (!Files.isDirectory(dir)) return out;
        Set<String> ids = new HashSet<>();
        List<Path> files;
        try (var s = Files.list(dir)) { files = s.filter(Files::isRegularFile).sorted().toList(); }
        Path nested = dir.resolve(".nested");
        for (Path f : files) {
            String n = f.getFileName().toString();
            if (schematic(n)) out.add(new Found(id(n, ids), Kind.SCHEMATIC, f, ""));
            else if (n.toLowerCase(Locale.ROOT).endsWith(".zip")) scanZip(f, nested, out, ids, true);
        }
        return out;
    }

    private static void scanZip(Path zip, Path nested, List<Found> out, Set<String> ids, boolean recurse) {
        String zipName = zip.getFileName().toString();
        try (ZipFile z = new ZipFile(zip.toFile())) {
            for (Enumeration<? extends ZipEntry> en = z.entries(); en.hasMoreElements(); ) {
                ZipEntry e = en.nextElement();
                if (e.isDirectory()) continue;
                String path = e.getName(), file = path.substring(path.lastIndexOf('/') + 1);
                if (path.startsWith("__MACOSX/")) continue;
                if (file.equals("level.dat")) {
                    String folder = path.substring(0, path.length() - file.length());
                    String label = folder.isEmpty() ? zipName : folder.substring(0, folder.length() - 1);
                    out.add(new Found(id(label.substring(label.lastIndexOf('/') + 1), ids), Kind.WORLD, zip, folder));
                } else if (schematic(file)) out.add(new Found(id(file, ids), Kind.SCHEMATIC, zip, path));
                else if (recurse && file.toLowerCase(Locale.ROOT).endsWith(".zip")) {
                    Files.createDirectories(nested);
                    Path inner = nested.resolve(id(zipName, new HashSet<>()) + "-" + Integer.toHexString(path.hashCode()) + ".zip");
                    if (!Files.exists(inner) || Files.size(inner) != e.getSize()) {
                        try (InputStream in = z.getInputStream(e)) { Files.copy(in, inner, StandardCopyOption.REPLACE_EXISTING); }
                    }
                    scanZip(inner, nested, out, ids, false);
                }
            }
        } catch (IOException bad) {
            // A broken zip shouldn't hide the other maps.
            System.getLogger("Homebase").log(System.Logger.Level.WARNING, "Can't read map pack " + zipName + ": " + bad.getMessage());
        }
    }

    private static boolean schematic(String n) {
        String l = n.toLowerCase(Locale.ROOT);
        return l.endsWith(".schem") || l.endsWith(".litematic");
    }

    /** A short unique id that is safe as a folder name and command argument. */
    static String id(String name, Set<String> taken) {
        String base = name.toLowerCase(Locale.ROOT).replaceAll("\\.(zip|schem|litematic)$", "").replaceAll("[^a-z0-9]+", "_").replaceAll("^_+|_+$", "");
        if (base.isEmpty()) base = "map";
        if (base.length() > 40) base = base.substring(0, 40);
        String id = base;
        for (int k = 2; !taken.add(id); k++) id = base + "_" + k;
        return id;
    }

    /** Copies one world folder out of its zip into dest (which must not exist yet). */
    public static synchronized void extractWorld(Found map, Path dest) throws IOException {
        if (map.kind() != Kind.WORLD) throw new IOException(map.id() + " is not a world");
        if (Files.exists(dest)) return;
        Path tmp = dest.resolveSibling(dest.getFileName() + ".part");
        Path root = tmp.toAbsolutePath().normalize();
        delete(tmp);
        Files.createDirectories(tmp);
        long total = 0;
        try (ZipFile z = new ZipFile(map.source().toFile())) {
            for (Enumeration<? extends ZipEntry> en = z.entries(); en.hasMoreElements(); ) {
                ZipEntry e = en.nextElement();
                if (e.isDirectory() || !e.getName().startsWith(map.path())) continue;
                String rel = e.getName().substring(map.path().length());
                // These would make the server think the copy is the same world as another one.
                if (rel.equals("uid.dat") || rel.equals("session.lock")) continue;
                Path to = root.resolve(rel).normalize();
                if (!to.startsWith(root)) throw new IOException("Unsafe path in zip: " + e.getName());
                Files.createDirectories(to.getParent());
                try (InputStream in = z.getInputStream(e)) { total += Files.copy(in, to); }
                if (total > MAX_EXTRACT) throw new IOException("World is larger than 20 GB");
            }
        } catch (IOException bad) {
            delete(tmp);
            throw bad;
        }
        Files.move(tmp, dest);
    }

    /** Bytes of a schematic, from the zip or the loose file. */
    public static byte[] schematicBytes(Found map) throws IOException {
        if (map.path().isEmpty()) return Files.readAllBytes(map.source());
        try (ZipFile z = new ZipFile(map.source().toFile())) {
            ZipEntry e = z.getEntry(map.path());
            if (e == null) throw new IOException("Missing from zip: " + map.path());
            try (InputStream in = z.getInputStream(e)) {
                byte[] b = in.readNBytes(200 << 20);
                if (in.read() >= 0) throw new IOException("Schematic is larger than 200 MB");
                return b;
            }
        }
    }

    public static String fileName(Found map) {
        return map.path().isEmpty() ? map.source().getFileName().toString() : map.path().substring(map.path().lastIndexOf('/') + 1);
    }

    private static void delete(Path p) throws IOException {
        if (!Files.exists(p)) return;
        try (var s = Files.walk(p)) { for (Path f : s.sorted(Comparator.reverseOrder()).toList()) Files.delete(f); }
    }
}
