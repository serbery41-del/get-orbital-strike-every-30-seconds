package dev.arena.homebase.modes;

import dev.arena.homebase.core.Parse;
import dev.arena.homebase.core.Ui;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.potion.*;

/** Glitch SMP (original Homebase design): every few minutes a random harmless-but-chaotic glitch hits everyone. */
public final class GlitchMode extends Mode {
    public static final List<String> ALL = List.of("levitate", "shuffle", "phase", "nausea", "timeskip", "swap", "gravity");
    private String last = "none";

    @Override protected void onStart() {
        long period = 20L * 60 * Math.max(1, i("minutes"));
        every(period, this::glitch);
        sub("glitch", (s, a) -> { String g = glitch(a.length > 0 ? a[0] : null); Ui.ok(s, "Triggered glitch: " + g); });
    }

    public List<String> events() { List<String> l = new ArrayList<>(); for (String e : Parse.list(s("events"))) if (ALL.contains(e)) l.add(e); return l; }

    private void glitch() { glitch(null); }

    private String glitch(String forced) {
        List<String> ev = events();
        if (ev.isEmpty()) return "none";
        String g = forced != null && ALL.contains(forced.toLowerCase(Locale.ROOT)) ? forced.toLowerCase(Locale.ROOT) : ev.get(ThreadLocalRandom.current().nextInt(ev.size()));
        last = g;
        List<Player> players = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) if (p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE) players.add(p);
        for (Player p : players) p.showTitle(Title.title(Component.text("GLITCH", Ui.mode("glitch")), Component.text(label(g), Ui.GREY)));
        switch (g) {
            case "levitate" -> players.forEach(p -> p.addPotionEffect(new PotionEffect(PotionEffectType.LEVITATION, 60, 0)));
            case "nausea" -> players.forEach(p -> p.addPotionEffect(new PotionEffect(PotionEffectType.NAUSEA, 200, 0)));
            case "gravity" -> players.forEach(p -> { p.addPotionEffect(new PotionEffect(PotionEffectType.JUMP_BOOST, 400, 3)); p.addPotionEffect(new PotionEffect(PotionEffectType.SLOW_FALLING, 400, 0)); });
            case "shuffle" -> players.forEach(GlitchMode::shuffleHotbar);
            case "phase" -> players.forEach(GlitchMode::phase);
            case "timeskip" -> { for (World w : Bukkit.getWorlds()) if (w.getEnvironment() == World.Environment.NORMAL) w.setTime(w.getTime() + 6000); }
            case "swap" -> {
                if (players.size() >= 2) {
                    List<Location> locs = new ArrayList<>(); for (Player p : players) locs.add(p.getLocation());
                    Collections.rotate(locs, 1);
                    for (int k = 0; k < players.size(); k++) players.get(k).teleportAsync(locs.get(k));
                }
            }
            default -> {}
        }
        return g;
    }

    static String label(String g) {
        return switch (g) {
            case "levitate" -> "Up you go"; case "shuffle" -> "Your hotbar got shuffled"; case "phase" -> "You phased a few blocks";
            case "nausea" -> "Reality wobbles"; case "timeskip" -> "Time skipped ahead"; case "swap" -> "Everyone swapped places"; case "gravity" -> "Low gravity";
            default -> g;
        };
    }

    static void shuffleHotbar(Player p) {
        PlayerInventory inv = p.getInventory();
        List<ItemStack> bar = new ArrayList<>();
        for (int k = 0; k < 9; k++) bar.add(inv.getItem(k));
        Collections.shuffle(bar);
        for (int k = 0; k < 9; k++) inv.setItem(k, bar.get(k));
    }

    /** Short random teleport to a safe spot inside the world border. */
    static void phase(Player p) {
        Location base = p.getLocation();
        for (int attempt = 0; attempt < 8; attempt++) {
            Location l = base.clone().add(ThreadLocalRandom.current().nextInt(-8, 9), 0, ThreadLocalRandom.current().nextInt(-8, 9));
            if (!p.getWorld().getWorldBorder().isInside(l)) continue;
            int y = p.getWorld().getHighestBlockYAt(l);
            if (Math.abs(y - base.getY()) > 10 || !l.getWorld().getBlockAt(l.getBlockX(), y, l.getBlockZ()).getType().isSolid()) continue;
            l.setY(y + 1);
            p.teleportAsync(l);
            return;
        }
    }

    @Override public List<String> state(Player p) { return List.of("Last glitch: " + last); }
    @Override public String rules() {
        return "Glitch: about every " + i("minutes") + " minutes a random glitch hits everyone in survival: " + String.join(", ", events()) + ". Glitches never deal damage directly and phase teleports stay short and inside the border.";
    }
}
