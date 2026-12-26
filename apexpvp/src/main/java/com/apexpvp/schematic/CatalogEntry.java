package com.apexpvp.schematic;

import java.util.List;

/** One downloadable schematic listed by a catalog source. */
public record CatalogEntry(String id, String name, String url, String sha256, List<String> tags, String author, String license, String source) {
    public boolean matches(String query, String tag) {
        if (tag != null && tags.stream().noneMatch(t -> t.equalsIgnoreCase(tag))) return false;
        if (query == null || query.isBlank()) return true;
        String q = query.toLowerCase(java.util.Locale.ROOT);
        return id.toLowerCase(java.util.Locale.ROOT).contains(q) || name.toLowerCase(java.util.Locale.ROOT).contains(q)
            || author.toLowerCase(java.util.Locale.ROOT).contains(q) || tags.stream().anyMatch(t -> t.toLowerCase(java.util.Locale.ROOT).contains(q));
    }
}
