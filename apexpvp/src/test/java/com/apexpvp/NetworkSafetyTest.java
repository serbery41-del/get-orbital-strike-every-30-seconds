package com.apexpvp;

import static org.junit.jupiter.api.Assertions.*;

import com.apexpvp.schematic.SchematicDownloader;
import java.net.InetAddress;
import java.util.List;
import org.junit.jupiter.api.Test;

class NetworkSafetyTest {
    private static boolean pub(String literal) throws Exception {
        return SchematicDownloader.isPublic(InetAddress.getByName(literal));
    }

    @Test
    void privateAndSpecialAddressesAreBlocked() throws Exception {
        for (String a : List.of("127.0.0.1", "10.1.2.3", "172.16.0.1", "172.31.255.255", "192.168.1.1", "169.254.169.254",
                "100.64.0.1", "0.0.0.0", "224.0.0.1", "192.0.2.5", "198.18.0.1", "::1", "::", "fc00::1", "fd12:3456::1",
                "fe80::1", "::ffff:10.0.0.1", "::ffff:127.0.0.1", "2001:db8::1")) {
            assertFalse(pub(a), a + " must be blocked");
        }
    }

    @Test
    void publicAddressesAreAllowed() throws Exception {
        for (String a : List.of("8.8.8.8", "1.1.1.1", "140.82.112.3", "172.32.0.1", "2606:4700:4700::1111", "::ffff:8.8.8.8")) {
            assertTrue(pub(a), a + " must be allowed");
        }
    }

    @Test
    void hostAllowlistMatchesExactAndWildcard() {
        List<String> allowed = List.of("github.com", "*.githubusercontent.com");
        assertTrue(SchematicDownloader.hostAllowed("github.com", allowed));
        assertTrue(SchematicDownloader.hostAllowed("GitHub.com", allowed));
        assertTrue(SchematicDownloader.hostAllowed("raw.githubusercontent.com", allowed));
        assertFalse(SchematicDownloader.hostAllowed("githubusercontent.com", allowed));
        assertFalse(SchematicDownloader.hostAllowed("evilgithubusercontent.com", allowed));
        assertFalse(SchematicDownloader.hostAllowed("github.com.evil.io", allowed));
        assertFalse(SchematicDownloader.hostAllowed("api.github.com", allowed));
    }
}
