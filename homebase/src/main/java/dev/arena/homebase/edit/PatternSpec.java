package dev.arena.homebase.edit;

import java.util.*;

/** Parses "stone", "stone,dirt" or "70%stone,30%cobblestone" into weighted block names (pure, unit tested). */
public final class PatternSpec {
    public record Part(double weight, String block) {}
    private PatternSpec() {}

    public static List<Part> parse(String raw) {
        if (raw == null || raw.isBlank()) throw new IllegalArgumentException("Give a block, e.g. stone or 50%stone,50%dirt");
        List<Part> out = new ArrayList<>();
        int depth = 0, start = 0;
        List<String> pieces = new ArrayList<>();
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '[') depth++; else if (c == ']') depth--;
            else if (c == ',' && depth == 0) { pieces.add(raw.substring(start, i)); start = i + 1; }
        }
        pieces.add(raw.substring(start));
        for (String p : pieces) {
            String t = p.trim();
            if (t.isEmpty()) continue;
            double w = 1;
            int pct = t.indexOf('%');
            if (pct > 0) {
                try { w = Double.parseDouble(t.substring(0, pct)); } catch (NumberFormatException e) { throw new IllegalArgumentException("Bad weight in " + t); }
                t = t.substring(pct + 1).trim();
            }
            if (w <= 0) throw new IllegalArgumentException("Weights must be positive");
            if (!t.contains(":")) t = "minecraft:" + t.toLowerCase(Locale.ROOT);
            out.add(new Part(w, t));
        }
        if (out.isEmpty()) throw new IllegalArgumentException("Give a block, e.g. stone");
        return out;
    }
}
