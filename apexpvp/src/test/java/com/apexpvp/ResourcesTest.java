package com.apexpvp;

import static org.junit.jupiter.api.Assertions.*;

import java.io.InputStream;
import java.util.*;
import java.util.regex.Pattern;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

class ResourcesTest {
    @SuppressWarnings("unchecked")
    private static Map<String, Object> yaml(String name) throws Exception {
        try (InputStream in = ResourcesTest.class.getClassLoader().getResourceAsStream(name)) {
            assertNotNull(in, name + " is bundled");
            return (Map<String, Object>) new Yaml().load(in);
        }
    }

    private static final Map<String, List<String>> CATEGORIES = Map.of(
        "CLASSIC", List.of("sword", "axe", "bow", "crossbow", "shield", "sumo", "boxing", "iron", "combo", "archer"),
        "AERIAL", List.of("spear-mace", "mace", "spear", "mace-only", "elytra-mace", "elytra-pot", "wemmbu", "flame", "prison-break"),
        "EXPLOSIVE", List.of("cart", "cart-mace", "crystal", "anchor", "tnt"),
        "POTION_SMP", List.of("pot", "uhc", "uhc-shieldless", "gapple", "hcf", "smp", "diasmp", "moneysmp", "lifesteal", "forest", "mole", "debuff", "nethop", "custom_smp", "ranked_smp"),
        "HYBRID", List.of("ocean", "law-hq", "law-raid", "null-army", "commander", "parrot-army", "mafia", "crystal-mace", "chaos", "spear-clip", "unstable"));
    private static final Set<String> TAGS = Set.of("FLAT", "FLAT_BEDROCK", "SUMO", "MACE", "MACE_SKY", "UHC", "SMP", "CRYSTAL", "MOLE", "TERRAIN");
    /** Pure-duel kits that carry no building blocks by design (pot metas) or no items at all (sumo/boxing). */
    private static final Set<String> NO_BUILD_BLOCKS = Set.of("sumo", "boxing", "pot", "debuff", "nethop", "hcf", "elytra-pot");
    private static final Pattern NUM = Pattern.compile("\\d+");

    @Test
    @SuppressWarnings("unchecked")
    void kitsYmlDefinesAllKits() throws Exception {
        Map<String, Object> kits = (Map<String, Object>) yaml("kits.yml").get("kits");
        assertEquals(50, kits.size());
        assertEquals(50, CATEGORIES.values().stream().mapToInt(List::size).sum(), "every kit is categorised");
        for (Map.Entry<String, List<String>> cat : CATEGORIES.entrySet()) {
            for (String id : cat.getValue()) {
                Map<String, Object> k = (Map<String, Object>) kits.get(id);
                assertNotNull(k, "kit " + id);
                assertEquals(cat.getKey(), k.get("category"), id);
                assertNotNull(Material.matchMaterial((String) k.get("icon")), id + " icon");
                List<String> tags = (List<String>) k.get("arena-tags");
                assertFalse(tags.isEmpty(), id);
                for (String t : tags) assertTrue(TAGS.contains(t), id + " tag " + t);
                Set<Integer> used = new HashSet<>();
                List<String> itemLines = (List<String>) k.getOrDefault("items", List.of());
                for (String line : itemLines) checkItem(id, line, used);
                Map<String, Object> kitRules = (Map<String, Object>) k.get("rules");
                assertNotNull(kitRules, id + " rules");
                if (!Set.of("sumo", "boxing").contains(id)) assertEquals(Boolean.TRUE, kitRules.get("build"), id + " allows building");
                List<String> allItemLines = new ArrayList<>(itemLines);
                if (k.get("offhand") != null) allItemLines.add("offhand " + k.get("offhand"));
                if (!NO_BUILD_BLOCKS.contains(id)) assertTrue(allItemLines.stream().anyMatch(l -> l.contains("cobblestone") || l.contains("obsidian")
                    || l.contains("deepslate") || l.contains("sandstone") || l.contains("netherrack")
                    || l.contains("end_stone") || l.contains("blackstone") || l.contains("bricks")), id + " has building blocks");
                if (k.get("offhand") != null) checkItem(id, "offhand " + k.get("offhand"), used);
            }
        }
        for (String id : List.of("uhc")) {
            Map<String, Object> rules = (Map<String, Object>) ((Map<String, Object>) kits.get(id)).get("rules");
            assertEquals(Boolean.FALSE, rules.get("natural-regen"), id + " has no natural regen");
        }
        for (String id : List.of("mace", "crystal", "anchor", "cart", "spear-mace", "elytra-mace", "spear", "mace-only", "crystal-mace", "cart-mace", "chaos", "spear-clip", "custom_smp")) {
            Map<String, Object> gear = (Map<String, Object>) ((Map<String, Object>) kits.get(id)).get("gear");
            assertEquals("NETHERITE", gear.get("material"), id);
            assertEquals(4, gear.get("protection"), id);
        }
        // Blast meta: Blast Protection IV leggings with Protection IV boots; crystal-core kits stay on flat bedrock.
        for (String id : List.of("crystal", "anchor", "cart", "cart-mace", "crystal-mace", "chaos", "custom_smp")) {
            Map<String, Object> gear = (Map<String, Object>) ((Map<String, Object>) kits.get(id)).get("gear");
            assertEquals(Boolean.TRUE, gear.get("blast-leggings"), id + " blast leggings");
            assertNotEquals(Boolean.TRUE, gear.get("blast-boots"), id + " protection boots, not blast");
        }
        for (String id : List.of("crystal", "anchor", "crystal-mace")) {
            assertEquals(List.of("FLAT_BEDROCK"), ((Map<String, Object>) kits.get(id)).get("arena-tags"), id + " flat-bedrock arenas");
        }
    }

    @Test
    void bundledTemplatesParse() throws Exception {
        assertEquals(46, com.apexpvp.schematic.BundledMaps.MAPS.size());
        for (var e : com.apexpvp.schematic.BundledMaps.MAPS) {
            try (InputStream in = ResourcesTest.class.getClassLoader().getResourceAsStream("templates/" + e.mapId() + ".litematic")) {
                assertNotNull(in, e.mapId() + " template is bundled");
                byte[] data = in.readAllBytes();
                assertTrue(data.length > 64, e.mapId() + " template size");
                var grid = com.apexpvp.schematic.SchematicParser.read(e.mapId() + ".litematic", data);
                assertTrue(grid.blocks() > 100, e.mapId() + " has non-air blocks");
                assertTrue(grid.sizeX >= 32 && grid.sizeZ >= 32, e.mapId() + " footprint");
            }
        }
    }

    private static void checkItem(String kit, String line, Set<Integer> used) {
        String[] t = line.trim().split("\\s+");
        assertTrue(t.length >= 2, kit + ": " + line);
        if (NUM.matcher(t[0]).matches()) {
            int slot = Integer.parseInt(t[0]);
            assertTrue(slot >= 0 && slot <= 35, kit + ": " + line);
            assertTrue(used.add(slot), kit + ": duplicate slot " + slot);
        } else {
            assertTrue(Set.of("helmet", "chestplate", "leggings", "boots", "offhand").contains(t[0]), kit + ": " + line);
        }
        boolean any = false;
        for (String alt : t[1].split("\\|")) any |= Material.matchMaterial(alt) != null;
        assertTrue(any, kit + ": unknown material in " + line);
        for (int i = 2; i < t.length; i++) {
            String tok = t[i];
            assertTrue(tok.matches("x\\d+") || tok.equals("unbreakable") || tok.matches("[a-z_]+:\\S+") || tok.matches("box=[a-z0-9_;~*+:.|]+"), kit + ": bad token " + tok);
            if (tok.matches("x\\d+")) assertTrue(Integer.parseInt(tok.substring(1)) <= 64, kit + ": " + tok);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void pluginYmlRegistersEveryCommand() throws Exception {
        Map<String, Object> p = yaml("plugin.yml");
        assertEquals("com.apexpvp.ApexPvP", p.get("main"));
        assertEquals("1.21.11", p.get("api-version"));
        assertTrue(((List<String>) p.get("softdepend")).contains("PlaceholderAPI"));
        Map<String, Object> cmds = (Map<String, Object>) p.get("commands");
        Map<String, List<String>> expected = new LinkedHashMap<>();
        for (String c : List.of("duel", "accept", "decline", "leave", "kiteditor", "queue", "ping", "rematch", "inv", "settings", "fastcrystal", "map", "apexpvp")) expected.put(c, List.of());
        expected.put("party", List.of("p"));
        expected.put("spectate", List.of("spec"));
        expected.put("hub", List.of("lobby"));
        expected.put("profile", List.of("stats", "tier"));
        expected.put("leaderboard", List.of("lb", "top"));
        expected.put("kiteditor", List.of("editkit"));
        expected.put("healthindicators", List.of("hi"));
        expected.put("practice", List.of("train"));
        assertEquals(expected.keySet(), cmds.keySet());
        for (Map.Entry<String, List<String>> e : expected.entrySet()) {
            Map<String, Object> c = (Map<String, Object>) cmds.get(e.getKey());
            List<String> aliases = (List<String>) c.getOrDefault("aliases", List.of());
            assertEquals(e.getValue(), aliases, e.getKey());
            assertNotNull(c.get("description"), e.getKey());
        }
        assertEquals("apexpvp.admin", ((Map<String, Object>) cmds.get("apexpvp")).get("permission"));
        assertNotNull(((Map<String, Object>) p.get("permissions")).get("apexpvp.admin"));
        Class.forName("com.apexpvp.ApexPvP", false, getClass().getClassLoader());
    }

    @Test
    @SuppressWarnings("unchecked")
    void configsParseAndHaveCoreKeys() throws Exception {
        Map<String, Object> cfg = yaml("config.yml");
        Map<String, Object> fc = (Map<String, Object>) cfg.get("fast-crystal");
        for (String k : List.of("enabled", "player-toggleable", "min-break-ticks", "instant-obsidian-place", "clear-phantom-crystals")) assertTrue(fc.containsKey(k), k);
        assertEquals(0, fc.get("min-break-ticks"));
        assertEquals(500, ((Map<String, Object>) cfg.get("reset")).get("blocks-per-tick"));
        assertEquals(70, ((Map<String, Object>) cfg.get("schematics")).get("min-quality-score"));
        assertEquals("SQLITE", ((Map<String, Object>) cfg.get("storage")).get("type"));
        assertNotNull(yaml("messages.yml").get("prefix"));
        assertNotNull(yaml("arena-quality.yml").get("performance"));
        assertNotNull(yaml("schematic-sources.yml").get("sources"));
    }
}
