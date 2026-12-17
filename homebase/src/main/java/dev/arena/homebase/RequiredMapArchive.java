package dev.arena.homebase;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;

/**
 * User-supplied external prerequisite. Do not bundle, download or parse this
 * archive during development, library scans, or a presence check.
 * Presence is NOT proof of integrity, contents, or map-format compatibility.
 */
public final class RequiredMapArchive {
    public static final String FILE_NAME = "all maps in one.zip";
    private RequiredMapArchive() {}

    public static Path path(Path mapsDirectory) {
        return mapsDirectory.resolve(FILE_NAME);
    }

    public static boolean isReserved(Path candidate) {
        return candidate.getFileName().toString().equalsIgnoreCase(FILE_NAME);
    }

    /** Metadata-only check: never opens or reads the archive contents. */
    public static void require(Path mapsDirectory) throws IOException {
        Path file = path(mapsDirectory);
        if (Files.isSymbolicLink(file)
                || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
                || Files.size(file) == 0) {
            throw new IOException("Required external map archive is missing or empty. "
                    + "Place your own '" + FILE_NAME
                    + "' in plugins/Homebase/maps/ and restart. "
                    + "The archive is not included or automatically downloaded.");
        }
    }
}
