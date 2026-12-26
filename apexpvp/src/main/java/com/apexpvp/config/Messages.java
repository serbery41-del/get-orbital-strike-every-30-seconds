package com.apexpvp.config;

import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

/** messages.yml, rendered with MiniMessage. Missing keys fall back to the bundled defaults. */
public final class Messages {
    public static final MiniMessage MM = MiniMessage.miniMessage();
    private final Map<String, String> raw = new HashMap<>();
    private String prefix = "";

    public void load(JavaPlugin plugin) {
        raw.clear();
        File f = new File(plugin.getDataFolder(), "messages.yml");
        YamlConfiguration user = YamlConfiguration.loadConfiguration(f);
        var res = plugin.getResource("messages.yml");
        if (res != null) {
            YamlConfiguration def = YamlConfiguration.loadConfiguration(new InputStreamReader(res, StandardCharsets.UTF_8));
            for (String k : def.getKeys(true)) if (def.isString(k)) raw.put(k, def.getString(k));
        }
        for (String k : user.getKeys(true)) if (user.isString(k)) raw.put(k, user.getString(k));
        prefix = raw.getOrDefault("prefix", "");
    }

    public boolean has(String key) { return raw.containsKey(key); }

    public String raw(String key) { return raw.getOrDefault(key, "<red>missing message: " + key); }

    public Component get(String key, TagResolver... tags) {
        return MM.deserialize(raw(key), TagResolver.resolver(TagResolver.resolver(tags), Placeholder.parsed("prefix", prefix)));
    }

    public void send(Audience to, String key, TagResolver... tags) {
        String r = raw(key);
        if (r.isEmpty()) return;
        to.sendMessage(get(key, tags));
    }

    public static TagResolver p(String key, Object value) { return Placeholder.unparsed(key, String.valueOf(value)); }
    public static TagResolver c(String key, Component value) { return Placeholder.component(key, value); }
    public static TagResolver mini(String key, String miniValue) { return Placeholder.parsed(key, miniValue); }

    public static Component mm(String s, TagResolver... tags) { return MM.deserialize(s, tags); }
}
