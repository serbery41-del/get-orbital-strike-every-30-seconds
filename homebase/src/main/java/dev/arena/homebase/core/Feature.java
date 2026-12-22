package dev.arena.homebase.core;

import java.util.List;
import java.util.function.Supplier;

/** One switchable entry in the panel. Implemented features carry a module factory; Coming soon entries carry none. */
public final class Feature {
    public enum Cat {
        COMBAT("Combat", "⚔", "IRON_SWORD"), ITEMS("Items", "✦", "DIAMOND"), WORLD("World", "⛰", "GRASS_BLOCK"), PLAYERS("Players", "☺", "NAME_TAG"),
        STAFF("Staff", "⚑", "SPYGLASS"), PLUGINS("Plugins", "⚙", "COMPARATOR"), KITS("Kits", "▣", "BUNDLE"), BOSSES("Bosses", "☠", "NETHER_STAR");
        /** label, fallback glyph and the item whose picture is shown in the sidebar */
        public final String label, icon, material;
        Cat(String label, String icon, String material) { this.label = label; this.icon = icon; this.material = material; }
    }

    public enum Kind { BOOL, INT, CHOICE, TEXT }

    public record Setting(String key, String label, Kind kind, Object def, int min, int max, List<String> options) {
        public static Setting bool(String key, String label, boolean def) { return new Setting(key, label, Kind.BOOL, def, 0, 1, List.of()); }
        public static Setting num(String key, String label, int def, int min, int max) { return new Setting(key, label, Kind.INT, def, min, max, List.of()); }
        public static Setting choice(String key, String label, String def, String... options) { return new Setting(key, label, Kind.CHOICE, def, 0, 0, List.of(options)); }
        public static Setting text(String key, String label, String def) { return new Setting(key, label, Kind.TEXT, def, 0, 0, List.of()); }
    }

    public final String id, name, description, icon;
    public final Cat cat;
    public final boolean defaultOn;
    public final List<Setting> settings;
    private final Supplier<? extends Mod> factory;

    public Feature(Cat cat, String id, String name, String description, String icon, boolean defaultOn,
                   Supplier<? extends Mod> factory, List<Setting> settings) {
        this.cat = cat; this.id = id; this.name = name; this.description = description; this.icon = icon;
        this.defaultOn = defaultOn && factory != null; this.factory = factory; this.settings = List.copyOf(settings);
    }

    /** True only when real code exists for this entry. */
    public boolean implemented() { return factory != null; }
    public boolean locked() { return cat == Cat.BOSSES && !implemented(); }
    public Mod create() { return factory == null ? null : factory.get(); }
    public Setting setting(String key) { for (Setting s : settings) if (s.key().equals(key)) return s; return null; }
}
