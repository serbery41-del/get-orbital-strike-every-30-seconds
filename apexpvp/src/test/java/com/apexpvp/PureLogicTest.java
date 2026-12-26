package com.apexpvp;

import static org.junit.jupiter.api.Assertions.*;

import com.apexpvp.config.PlayerSettings;
import com.apexpvp.config.Visibility;
import com.apexpvp.util.Packed;
import org.junit.jupiter.api.Test;

class PureLogicTest {
    @Test
    void packedRoundTripsWorldCoordinates() {
        int[][] cases = {{0, 0, 0}, {1, -64, -1}, {-30_000_000, 319, 30_000_000}, {29_999_999, -2048, -29_999_999}, {12345, 2047, -6789}};
        for (int[] c : cases) {
            long p = Packed.pack(c[0], c[1], c[2]);
            assertEquals(c[0], Packed.x(p));
            assertEquals(c[1], Packed.y(p));
            assertEquals(c[2], Packed.z(p));
        }
        assertNotEquals(Packed.pack(1, 2, 3), Packed.pack(3, 2, 1));
        assertNotEquals(Packed.slot(1, 2), Packed.slot(2, 1));
        assertNotEquals(Packed.slot(0, -1), Packed.slot(-1, 0));
    }

    @Test
    void settingsRoundTrip() {
        PlayerSettings defaults = new PlayerSettings();
        PlayerSettings s = new PlayerSettings(defaults);
        s.healthIndicators = false;
        s.fastCrystal = false;
        s.lobbyVisibility = Visibility.PARTY_ONLY;
        s.maxPing = 150;
        s.autoRematchPrompt = false;
        PlayerSettings back = PlayerSettings.parse(s.serialize(), defaults);
        assertFalse(back.healthIndicators);
        assertFalse(back.fastCrystal);
        assertFalse(back.autoRematchPrompt);
        assertTrue(back.actionBar);
        assertEquals(Visibility.PARTY_ONLY, back.lobbyVisibility);
        assertEquals(150, back.maxPing);
        assertEquals("150 ms", back.pingLabel());
        assertEquals(s.serialize(), back.serialize());
    }

    @Test
    void trimSettingsRoundTrip() {
        PlayerSettings defaults = new PlayerSettings();
        PlayerSettings s = new PlayerSettings(defaults);
        s.trimMaterial = "diamond";
        s.trimPattern = "sentry";
        PlayerSettings back = PlayerSettings.parse(s.serialize(), defaults);
        assertEquals("diamond", back.trimMaterial);
        assertEquals("sentry", back.trimPattern);
        // unset materials stay unset; namespaced keys are normalised to their path
        assertNull(PlayerSettings.parse("tm=;tp=minecraft:bolt", defaults).trimMaterial);
        assertEquals("bolt", PlayerSettings.parse("tp=minecraft:bolt", defaults).trimPattern);
        // the "Server defaults" button (copyFrom) clears trims along with every other setting
        PlayerSettings reset = new PlayerSettings(defaults);
        reset.trimMaterial = "gold";
        reset.copyFrom(defaults);
        assertNull(reset.trimMaterial);
    }

    @Test
    void settingsFallBackToServerDefaults() {
        PlayerSettings defaults = new PlayerSettings();
        defaults.sidebar = false;
        defaults.lobbyVisibility = Visibility.NONE;
        PlayerSettings s = PlayerSettings.parse("hi=false;garbage;zz=1;lv=WRONG;mp=abc", defaults);
        assertFalse(s.healthIndicators);
        assertFalse(s.sidebar);
        assertEquals(Visibility.NONE, s.lobbyVisibility);
        assertEquals(0, s.maxPing);
        assertEquals("Unlimited", s.pingLabel());
        assertFalse(PlayerSettings.parse(null, defaults).sidebar);
    }

    @Test
    void pingIsClampedToTheSliderRange() {
        assertEquals(0, PlayerSettings.clampPing(0));
        assertEquals(0, PlayerSettings.clampPing(-5));
        assertEquals(0, PlayerSettings.clampPing(301));
        assertEquals(50, PlayerSettings.clampPing(10));
        assertEquals(50, PlayerSettings.clampPing(50));
        assertEquals(300, PlayerSettings.clampPing(300));
    }
}
