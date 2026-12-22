package dev.arena.homebase.fabric;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.*;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.RegistryOps;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

/** The same bundled kits as the Paper plugin, read straight from the shared JSON (slots 0-35, armour 36-39, offhand 40). */
final class Kits {
    record Kit(ItemStack[] inv, int failed) {}
    private static final Map<String, Kit> CACHE = new HashMap<>();

    static final List<String> ERRORS = new ArrayList<>();

    static void clear() { CACHE.clear(); }

    private static JsonObject read(String resource) {
        try (InputStream in = Kits.class.getResourceAsStream(resource)) {
            if (in == null) return null;
            try (Reader r = new InputStreamReader(in, StandardCharsets.UTF_8)) { return JsonParser.parseReader(r).getAsJsonObject(); }
        } catch (Exception e) {
            HomebaseFabric.LOG.warn("Could not read {}: {}", resource, e.toString());
            return null;
        }
    }

    static List<String> names() {
        JsonObject index = read("/kits/index.json");
        List<String> out = new ArrayList<>();
        if (index == null) return out;
        JsonArray kits = index.getAsJsonArray("kits");
        for (JsonElement e : kits) out.add(e.getAsJsonObject().get("id").getAsString());
        return out;
    }

    static Kit load(ServerLevel level, String name) {
        if (!name.matches("[a-z0-9_\\-]{1,32}")) return null;
        Kit cached = CACHE.get(name);
        if (cached != null) return cached;
        JsonObject root = read("/kits/" + name + ".json");
        if (root == null) return null;
        // Parsed as NBT: the kit files write some booleans as 1, which only NBT accepts.
        RegistryOps<Tag> ops = level.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        ItemStack[] inv = new ItemStack[41];
        int failed = 0;
        for (Map.Entry<String, JsonElement> e : root.entrySet()) {
            int slot;
            try { slot = Integer.parseInt(e.getKey()); } catch (NumberFormatException ex) { continue; }
            if (slot < 0 || slot >= inv.length || !e.getValue().isJsonObject()) continue;
            JsonObject item = e.getValue().getAsJsonObject().deepCopy();
            item.remove("vexbot:nbt");
            if (!item.has("count")) item.addProperty("count", 1);
            var parsed = ItemStack.CODEC.parse(ops, JsonOps.INSTANCE.convertTo(NbtOps.INSTANCE, item));
            ItemStack stack = parsed.result().orElse(null);
            if (stack == null) {
                failed++;
                if (ERRORS.size() < 6) ERRORS.add(name + "[" + slot + "] " + parsed.error().map(Object::toString).orElse("?"));
            } else inv[slot] = stack;
        }
        Kit kit = new Kit(inv, failed);
        CACHE.put(name, kit);
        return kit;
    }

    static String give(ServerPlayer p, String name) {
        Kit kit = load(p.level(), name.toLowerCase(Locale.ROOT));
        if (kit == null) return "No kit called " + name + ". /hb kit lists them.";
        p.getInventory().clearContent();
        for (int slot = 0; slot < kit.inv.length; slot++)
            if (kit.inv[slot] != null) p.getInventory().setItem(slot, kit.inv[slot].copy());
        return "You got the " + name + " kit" + (kit.failed > 0 ? " (" + kit.failed + " items could not be read)" : "");
    }
}
