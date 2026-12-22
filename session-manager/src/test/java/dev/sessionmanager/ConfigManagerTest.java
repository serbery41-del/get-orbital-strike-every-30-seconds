package dev.sessionmanager;

import dev.sessionmanager.config.ConfigManager;
import dev.sessionmanager.config.TokenConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

class ConfigManagerTest {
    @TempDir Path temp;
    @Test void saveLoadClearAndExportAreIndependent() throws Exception {
        var store = new ConfigManager(temp);
        var tokens = new TokenConfig("access-secret", "refresh-secret");
        store.save(tokens);
        assertEquals(tokens, store.load());
        store.exportFile(tokens);
        assertThrows(IOException.class, () -> store.exportFile(tokens));
        store.clear();
        assertFalse(store.exists());
        assertEquals(tokens, store.importFile());
    }
    @Test void invalidAndOversizedFilesAreRejectedWithoutDeletingThem() throws Exception {
        var store = new ConfigManager(temp);
        Files.createDirectories(store.file().getParent());
        Files.writeString(store.file(), "not json");
        assertThrows(IOException.class, store::load);
        assertTrue(Files.exists(store.file()));
        Files.writeString(store.file(), "x".repeat(100001));
        assertThrows(IOException.class, store::load);
        assertThrows(IOException.class, () -> store.save(new TokenConfig("", "ignored")));
    }
    @Test void rejectsHeaderInjection() {
        assertThrows(IllegalArgumentException.class, () -> new TokenConfig("x\nheader", ""));
    }
}
