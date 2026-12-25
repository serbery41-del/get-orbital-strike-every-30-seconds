package net.donutsmp.core;

import java.util.Locale;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import net.donutsmp.core.config.Messages;
import net.donutsmp.core.economy.EconomyService;
import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.NotNull;

/** PlaceholderAPI expansion: {@code %donutsmp_balance%}, {@code %donutsmp_balance_formatted%}, {@code %donutsmp_shards%}, {@code %donutsmp_kills%}, {@code %donutsmp_deaths%}, {@code %donutsmp_killstreak%}, {@code %donutsmp_team%}, {@code %donutsmp_combat_timer%}. */
public final class DonutPlaceholders extends PlaceholderExpansion {
    private final DonutSMPCore plugin;

    public DonutPlaceholders(DonutSMPCore plugin) {
        this.plugin = plugin;
    }

    @Override
    public @NotNull String getIdentifier() {
        return "donutsmp";
    }

    @Override
    public @NotNull String getAuthor() {
        return "DonutSMP Team";
    }

    @Override
    public @NotNull String getVersion() {
        return plugin.getPluginMeta().getVersion();
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public String onRequest(OfflinePlayer player, @NotNull String params) {
        if (player == null) return "";
        EconomyService.Account account = plugin.economy().account(player.getUniqueId());
        String key = params.toLowerCase(Locale.ROOT);
        return switch (key) {
            case "balance" -> account == null ? "0.00"
                : String.format(Locale.ROOT, "%.2f", account.balanceCents / 100.0);
            case "balance_formatted" -> account == null ? "$0" : Messages.moneyCompact(account.balanceCents);
            case "balance_full" -> account == null ? "$0.00" : Messages.money(account.balanceCents);
            case "shards" -> account == null ? "0" : String.valueOf(account.shards);
            case "kills" -> account == null ? "0" : String.valueOf(account.kills);
            case "deaths" -> account == null ? "0" : String.valueOf(account.deaths);
            case "killstreak" -> account == null ? "0" : String.valueOf(account.streak);
            case "best_killstreak" -> account == null ? "0" : String.valueOf(account.bestStreak);
            case "crystal_kills" -> account == null ? "0" : String.valueOf(account.crystalKills);
            case "elo" -> account == null ? String.valueOf(plugin.cfg().duelDefaultElo) : String.valueOf(account.elo);
            case "kd" -> account == null ? "0.00"
                : String.format(Locale.ROOT, "%.2f", account.deaths == 0 ? (double) account.kills : (double) account.kills / account.deaths);
            case "team" -> plugin.teams().teamNameOf(player.getUniqueId());
            case "combat_timer" -> String.valueOf(plugin.combat().tagRemainingSeconds(player.getUniqueId()));
            case "combat" -> plugin.combat().isTagged(player.getUniqueId()) ? "yes" : "no";
            default -> null;
        };
    }
}
