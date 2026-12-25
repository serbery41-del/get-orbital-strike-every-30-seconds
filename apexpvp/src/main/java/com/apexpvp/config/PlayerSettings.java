package com.apexpvp.config;

import java.util.*;

/**
 * Per-player toggles (spec section 4). Each starts from the server default and is stored as a compact
 * {@code key=value;key=value} string so new settings never need a schema migration.
 */
public final class PlayerSettings {
    public boolean healthIndicators, actionBar, damageNumbers, tablistHp, fastCrystal, sidebar, duelRequests, partyInvites,
        privateMessages, sounds, killEffects, autoRematchPrompt;
    public Visibility lobbyVisibility;
    /** Maximum opponent ping in ms for matchmaking, 0 = unlimited. */
    public int maxPing;
    private boolean dirty;

    public PlayerSettings(PlayerSettings defaults) {
        copyFrom(defaults);
    }

    public PlayerSettings() {
        healthIndicators = actionBar = damageNumbers = tablistHp = fastCrystal = sidebar = duelRequests = partyInvites = true;
        privateMessages = sounds = killEffects = autoRematchPrompt = true;
        lobbyVisibility = Visibility.ALL;
        maxPing = 0;
    }

    public void copyFrom(PlayerSettings o) {
        healthIndicators = o.healthIndicators; actionBar = o.actionBar; damageNumbers = o.damageNumbers; tablistHp = o.tablistHp;
        fastCrystal = o.fastCrystal; sidebar = o.sidebar; duelRequests = o.duelRequests; partyInvites = o.partyInvites;
        privateMessages = o.privateMessages; sounds = o.sounds; killEffects = o.killEffects; autoRematchPrompt = o.autoRematchPrompt;
        lobbyVisibility = o.lobbyVisibility; maxPing = o.maxPing;
    }

    public boolean isDirty() { return dirty; }
    public void markDirty() { dirty = true; }
    public void clean() { dirty = false; }

    public static int clampPing(int ms) {
        if (ms <= 0 || ms > 300) return 0;
        return Math.max(50, ms);
    }

    public String serialize() {
        StringJoiner j = new StringJoiner(";");
        j.add("hi=" + healthIndicators).add("ab=" + actionBar).add("dn=" + damageNumbers).add("th=" + tablistHp).add("fc=" + fastCrystal)
            .add("sb=" + sidebar).add("dr=" + duelRequests).add("pi=" + partyInvites).add("pm=" + privateMessages).add("so=" + sounds)
            .add("ke=" + killEffects).add("ar=" + autoRematchPrompt).add("lv=" + lobbyVisibility.name()).add("mp=" + maxPing);
        return j.toString();
    }

    public static PlayerSettings parse(String raw, PlayerSettings defaults) {
        PlayerSettings s = new PlayerSettings(defaults);
        if (raw == null || raw.isBlank()) return s;
        for (String part : raw.split(";")) {
            int eq = part.indexOf('=');
            if (eq <= 0) continue;
            String k = part.substring(0, eq), v = part.substring(eq + 1);
            boolean b = Boolean.parseBoolean(v);
            switch (k) {
                case "hi" -> s.healthIndicators = b;
                case "ab" -> s.actionBar = b;
                case "dn" -> s.damageNumbers = b;
                case "th" -> s.tablistHp = b;
                case "fc" -> s.fastCrystal = b;
                case "sb" -> s.sidebar = b;
                case "dr" -> s.duelRequests = b;
                case "pi" -> s.partyInvites = b;
                case "pm" -> s.privateMessages = b;
                case "so" -> s.sounds = b;
                case "ke" -> s.killEffects = b;
                case "ar" -> s.autoRematchPrompt = b;
                case "lv" -> s.lobbyVisibility = Visibility.parse(v, defaults.lobbyVisibility);
                case "mp" -> { try { s.maxPing = clampPing(Integer.parseInt(v)); } catch (NumberFormatException ignored) {} }
                default -> {}
            }
        }
        return s;
    }

    public String pingLabel() { return maxPing == 0 ? "Unlimited" : maxPing + " ms"; }
}
