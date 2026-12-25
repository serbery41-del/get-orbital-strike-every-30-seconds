package dev.arena.homebase.core;

import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.*;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/** Text helpers and the panel colour palette. */
public final class Ui {
    private Ui() {}
    public static final MiniMessage MM = MiniMessage.miniMessage();
    public static final TextColor GREY = TextColor.color(0x9CA3AF), DIM = TextColor.color(0x6B7280), WHITE = TextColor.color(0xF3F4F6),
        ON = TextColor.color(0x4ADE80), OFF = TextColor.color(0x9CA3AF), SOON = TextColor.color(0x6B7280), WARN = TextColor.color(0xFBBF24), BAD = TextColor.color(0xF87171);

    public static final Map<String, TextColor> ACCENTS = new LinkedHashMap<>();
    static {
        ACCENTS.put("purple", TextColor.color(0xA855F7)); ACCENTS.put("blue", TextColor.color(0x60A5FA));
        ACCENTS.put("aqua", TextColor.color(0x22D3EE)); ACCENTS.put("green", TextColor.color(0x4ADE80));
        ACCENTS.put("gold", TextColor.color(0xFBBF24)); ACCENTS.put("red", TextColor.color(0xF87171)); ACCENTS.put("pink", TextColor.color(0xF472B6));
    }

    /** Mode-themed colours for SMP pages. */
    public static TextColor mode(String id) {
        return switch (id) {
            case "strength" -> TextColor.color(0xEF4444);
            case "bliss" -> TextColor.color(0xE879F9);
            case "unstable" -> TextColor.color(0x7C3AED);
            case "glitch" -> TextColor.color(0x22D3EE);
            case "infuse" -> TextColor.color(0xF59E0B);
            case "lifesteal" -> TextColor.color(0xDC2626);
            case "ranked" -> TextColor.color(0xFACC15);
            case "trim" -> TextColor.color(0x38BDF8);
            case "level" -> TextColor.color(0x84CC16);
            default -> TextColor.color(0xA855F7);
        };
    }

    public static Component t(String s, TextColor c) { return Component.text(s, c); }
    public static Component mm(String s, TagResolver... r) {
        try { return MM.deserialize(s == null ? "" : s, r); } catch (Exception e) { return Component.text(s == null ? "" : s); }
    }
    public static Component mm(String s, Map<String, String> vars) {
        List<TagResolver> rs = new ArrayList<>();
        vars.forEach((k, v) -> rs.add(Placeholder.unparsed(k, v)));
        return mm(s, rs.toArray(TagResolver[]::new));
    }
    public static void ok(CommandSender s, String msg) { s.sendMessage(Component.text(msg, ON)); }
    public static void info(CommandSender s, String msg) { s.sendMessage(Component.text(msg, GREY)); }
    public static void err(CommandSender s, String msg) { s.sendMessage(Component.text(msg, BAD)); }
    public static Player player(CommandSender s) {
        if (s instanceof Player p) return p;
        throw new IllegalStateException("Only players can do that.");
    }
    public static Player online(String name) {
        Player p = Bukkit.getPlayerExact(name);
        if (p == null) throw new IllegalArgumentException(name + " isn't online.");
        return p;
    }
    public static String tps() { return String.format(Locale.ROOT, "%.1f", Math.min(20.0, Bukkit.getTPS()[0])); }
    public static void staff(Component msg) {
        for (Player p : Bukkit.getOnlinePlayers()) if (p.hasPermission("homebase.staff")) p.sendMessage(msg);
        Bukkit.getConsoleSender().sendMessage(msg);
    }
}
