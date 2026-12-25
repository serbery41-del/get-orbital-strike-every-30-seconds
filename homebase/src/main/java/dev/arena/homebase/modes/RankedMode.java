package dev.arena.homebase.modes;

import dev.arena.homebase.core.Ui;
import java.util.*;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

/** Ranked SMP: Elo from PvP kills with rank tiers. Elo always updates (the snowball guard is about loot, not rating). */
public final class RankedMode extends Mode {
    public static String rank(int elo) {
        if (elo < 900) return "Bronze";
        if (elo < 1100) return "Silver";
        if (elo < 1300) return "Gold";
        if (elo < 1500) return "Platinum";
        if (elo < 1700) return "Diamond";
        return "Netherite";
    }

    @Override protected void onStart() {
        sub("ranked", (s, a) -> {
            List<Map.Entry<String, Integer>> all = new ArrayList<>();
            for (String id : hb.store.keys("players")) {
                int e = hb.store.getInt("players." + id + ".ranked.elo", -1);
                if (e < 0) continue;
                OfflinePlayer o = Bukkit.getOfflinePlayer(UUID.fromString(id));
                all.add(Map.entry(o.getName() == null ? id.substring(0, 8) : o.getName(), e));
            }
            all.sort((x, y) -> y.getValue() - x.getValue());
            Ui.info(s, "Top Elo:");
            for (int k = 0; k < Math.min(10, all.size()); k++) Ui.info(s, (k + 1) + ". " + all.get(k).getKey() + " " + all.get(k).getValue() + " (" + rank(all.get(k).getValue()) + ")");
        });
    }

    public int elo(Player p) { return pint(p, "elo", i("start")); }
    @Override public void kill(Player k, Player v, boolean rewarded) {
        int[] r = Stacking.elo(elo(k), elo(v), i("k"));
        int gain = r[0] - elo(k);
        pset(k, "elo", r[0]); pset(v, "elo", r[1]);
        k.sendActionBar(Component.text("+" + gain + " Elo (" + r[0] + ", " + rank(r[0]) + ")", Ui.mode("ranked")));
        v.sendMessage(Component.text("-" + gain + " Elo (" + r[1] + ", " + rank(r[1]) + ")", Ui.mode("ranked")));
    }
    @Override public double power(Player p) { return (elo(p) - i("start")) / 200.0; }
    @Override public String suffix(Player p) { return b("tab") ? rank(elo(p)) : null; }
    @Override public List<String> state(Player p) { return List.of("Elo: " + elo(p) + " (" + rank(elo(p)) + ")"); }
    @Override public String rules() {
        return "Ranked: everyone starts at " + i("start") + " Elo. Beating a higher-rated player earns more. Ranks: Bronze <900, Silver <1100, Gold <1300, Platinum <1500, Diamond <1700, Netherite 1700+.";
    }
}
