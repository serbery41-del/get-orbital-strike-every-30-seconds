package com.apexpvp.hook;

import com.apexpvp.ApexPlayer;
import com.apexpvp.ApexPvP;
import com.apexpvp.kit.Kit;
import com.apexpvp.rank.Tier;
import com.apexpvp.storage.KitRating;
import com.apexpvp.storage.LeaderboardEntry;
import com.apexpvp.storage.LeaderboardService;
import com.apexpvp.storage.ProfileData;
import java.util.List;
import java.util.Locale;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;

/**
 * PlaceholderAPI soft hook: {@code %apexpvp_<key>%}. Reads in-memory data only.
 * <ul>
 *   <li>elo_&lt;kit&gt;, tier_&lt;kit&gt;, games_&lt;kit&gt;, global_elo, global_tier</li>
 *   <li>wins, losses, kills, deaths, kdr, streak, best_streak, matches</li>
 *   <li>state, in_match, queue_kit, opponent, fighting, queued, online_matches</li>
 *   <li>top_&lt;kit|wins&gt;_&lt;n&gt;_name, top_&lt;kit|wins&gt;_&lt;n&gt;_value</li>
 * </ul>
 */
public final class ApexExpansion extends PlaceholderExpansion {
    private final ApexPvP plugin;

    public ApexExpansion(ApexPvP plugin) { this.plugin = plugin; }

    @Override public String getIdentifier() { return "apexpvp"; }
    @Override public String getAuthor() { return "ApexPvP"; }
    @Override public String getVersion() { return plugin.getPluginMeta().getVersion(); }
    @Override public boolean persist() { return true; }

    @Override
    public String onRequest(OfflinePlayer player, String params) {
        String key = params.toLowerCase(Locale.ROOT);
        int def = plugin.cfg().defaultElo;
        switch (key) {
            case "fighting": return String.valueOf(plugin.matches().playersInMatches());
            case "queued": return String.valueOf(plugin.queues().total());
            case "online_matches": return String.valueOf(plugin.matches().active().size());
            default: break;
        }
        if (key.startsWith("top_")) return top(key.substring(4));
        if (player == null) return "";
        ApexPlayer ap = plugin.profiles().get(player.getUniqueId());
        if (ap == null) return "";
        ProfileData d = ap.profile();
        switch (key) {
            case "global_elo": return String.valueOf(d.globalElo(def));
            case "global_tier": return Tier.of(d.globalElo(def)).label;
            case "wins": return String.valueOf(d.wins);
            case "losses": return String.valueOf(d.losses);
            case "kills": return String.valueOf(d.kills);
            case "deaths": return String.valueOf(d.deaths);
            case "kdr": return String.format(Locale.ROOT, "%.2f", d.kdr());
            case "streak": return String.valueOf(d.streak);
            case "best_streak": return String.valueOf(d.bestStreak);
            case "matches": return String.valueOf(d.matches);
            case "state": return ap.state().name().toLowerCase(Locale.ROOT);
            case "in_match": return String.valueOf(ap.inMatch());
            case "queue_kit": return ap.queueEntry() == null ? "" : ap.queueEntry().kit.id;
            case "opponent": {
                if (!ap.inMatch() || !ap.match().isOneVsOne()) return "";
                return ap.match().opponentOf(ap.participant()).name;
            }
            default: break;
        }
        int us = key.indexOf('_');
        if (us > 0) {
            String what = key.substring(0, us);
            Kit kit = plugin.kits().get(key.substring(us + 1));
            if (kit != null) {
                KitRating r = d.ratings.get(kit.id);
                int elo = r == null ? def : r.elo;
                return switch (what) {
                    case "elo" -> String.valueOf(elo);
                    case "tier" -> Tier.of(elo).label;
                    case "games" -> String.valueOf(r == null ? 0 : r.games);
                    case "peak" -> String.valueOf(r == null ? def : r.peak);
                    default -> null;
                };
            }
        }
        return null;
    }

    /** {@code <kit|wins>_<n>_<name|value>} from the leaderboard cache. */
    private String top(String rest) {
        String[] parts = rest.split("_");
        if (parts.length < 3) return null;
        String field = parts[parts.length - 1];
        int n;
        try { n = Integer.parseInt(parts[parts.length - 2]); } catch (NumberFormatException e) { return null; }
        String board = String.join("_", java.util.Arrays.copyOfRange(parts, 0, parts.length - 2));
        String cacheKey;
        if (board.equals("wins")) cacheKey = LeaderboardService.WINS;
        else {
            Kit k = plugin.kits().get(board);
            if (k == null) return null;
            cacheKey = k.id;
        }
        List<LeaderboardEntry> rows = plugin.leaderboards().cached(cacheKey);
        if (n < 1 || n > rows.size()) return field.equals("name") ? "-" : "0";
        LeaderboardEntry e = rows.get(n - 1);
        return field.equals("name") ? e.name() : String.valueOf(e.value());
    }
}
