package net.donutsmp.core.stats;

import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.donutsmp.core.DonutSMPCore;
import net.donutsmp.core.config.Messages;
import net.donutsmp.core.dialogue.Dialogs;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

/** Leaderboards (balance, kills, shards, ELO, deaths, crystal kills, playtime) and player profiles. */
public final class LeaderboardService {
    public enum Board {
        BALANCE("Richest players", "money_balance", true),
        KILLS("Most kills", "kills", false),
        SHARDS("Shard hoarders", "shards", false),
        ELO("Top duelists (ELO)", "elo", false),
        DEATHS("Most deaths", "deaths", false),
        CRYSTAL("Crystal killers", "crystal_kills", false),
        PLAYTIME("Most playtime", "total_play_seconds", false);

        public final String title;
        public final String column;
        public final boolean money;

        Board(String title, String column, boolean money) {
            this.title = title;
            this.column = column;
            this.money = money;
        }
    }

    private record Row(String name, long value, long secondary) {}

    private final DonutSMPCore plugin;

    public LeaderboardService(DonutSMPCore plugin) {
        this.plugin = plugin;
    }

    private List<Row> top(Board board) {
        String order = board == Board.BALANCE ? "money_balance DESC" : board.column + " DESC, kills DESC";
        try {
            return plugin.db().tx(c -> {
                List<Row> out = new ArrayList<>();
                try (PreparedStatement ps = c.prepareStatement(
                    "SELECT username, " + board.column + " AS v, kills FROM players ORDER BY " + order + " LIMIT 15")) {
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) out.add(new Row(rs.getString(1), rs.getLong(2), rs.getLong(3)));
                    }
                }
                return out;
            });
        } catch (SQLException e) {
            plugin.getLogger().warning("Leaderboard query failed: " + e.getMessage());
            return List.of();
        }
    }

    private int rankOf(UUID uuid, Board board) {
        try {
            Integer rank = plugin.db().tx(c -> {
                long mine;
                try (PreparedStatement ps = c.prepareStatement("SELECT " + board.column + " FROM players WHERE uuid = ?")) {
                    ps.setString(1, uuid.toString());
                    try (ResultSet rs = ps.executeQuery()) { if (!rs.next()) return null; mine = rs.getLong(1); }
                }
                try (PreparedStatement ps = c.prepareStatement("SELECT COUNT(*) FROM players WHERE " + board.column + " > ?")) {
                    ps.setLong(1, mine);
                    try (ResultSet rs = ps.executeQuery()) { return rs.next() ? rs.getInt(1) + 1 : 1; }
                }
            });
            return rank == null ? -1 : rank;
        } catch (SQLException e) {
            return -1;
        }
    }

    private static String format(Board board, long value) {
        return switch (board) {
            case BALANCE -> Messages.moneyCompact(value);
            case PLAYTIME -> {
                long hours = value / 3600;
                long minutes = (value % 3600) / 60;
                yield hours > 0 ? hours + "h " + minutes + "m" : minutes + "m";
            }
            case ELO -> value + " ELO";
            default -> String.valueOf(value);
        };
    }

    public void open(Player p, Board board) {
        plugin.async(() -> {
            List<Row> rows = top(board);
            int myRank = rankOf(p.getUniqueId(), board);
            plugin.onPlayer(p, () -> {
                if (!p.isOnline()) return;
                Dialogs d = plugin.dialogues().dialogs();
                List<DialogBody> body = new ArrayList<>();
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < rows.size(); i++) {
                    Row r = rows.get(i);
                    String medal = switch (i) {
                        case 0 -> "<gold>🥇</gold> ";
                        case 1 -> "<#C0C0C0>🥈</#C0C0C0> ";
                        case 2 -> "<#CD7F32>🥉</#CD7F32> ";
                        default -> "<gray>" + (i + 1) + ".</gray> ";
                    };
                    sb.append(medal).append("<white>").append(r.name()).append("</white>");
                    if (board != Board.KILLS) sb.append(" <gray>(").append(r.secondary()).append(" kills)</gray>");
                    sb.append(" — <").append(Messages.PINK).append(">").append(format(board, r.value())).append("</").append(Messages.PINK).append(">\n");
                }
                if (rows.isEmpty()) sb.append("<gray>No players on the board yet.</gray>");
                if (myRank > 0) sb.append("\n<gray>Your rank:</gray> <white>#").append(myRank).append("</white>");
                body.add(Dialogs.text(sb.toString()));
                List<ActionButton> buttons = new ArrayList<>();
                for (Board b : Board.values()) {
                    if (b == board) continue;
                    buttons.add(d.button(p, Messages.mm("<gray>" + b.title + "</gray>"), null, Dialogs.W, (pl, v) -> open(pl, b)));
                }
                var dialog = d.multi(Messages.mm("<" + Messages.PINK + "><bold>🏆 " + board.title + "</bold></" + Messages.PINK + ">"), body,
                    List.of(), buttons, 1, d.close(p));
                plugin.dialogues().open(p, dialog);
            });
        });
    }

    public void openProfile(Player viewer, UUID target) {
        plugin.async(() -> {
            var account = plugin.economy().account(target);
            String teamName = plugin.teams().inTeam(target) ? "Team #" + plugin.teams().teamOf(target) : "None";
            Player online = Bukkit.getPlayer(target);
            plugin.onPlayer(viewer, () -> {
                if (!viewer.isOnline() || account == null) return;
                Dialogs d = plugin.dialogues().dialogs();
                double kd = account.deaths == 0 ? account.kills : (double) account.kills / account.deaths;
                StringBuilder sb = new StringBuilder();
                sb.append("<white><bold>").append(account.username).append("</bold></white>");
                if (online != null && online.isOnline()) sb.append(" <green>● online</green>");
                sb.append("\n<gray>Balance</gray> <").append(Messages.GREEN).append(">").append(Messages.money(account.balanceCents)).append("</").append(Messages.GREEN).append(">")
                    .append(" <gray>· Shards</gray> <").append(Messages.PURPLE).append(">").append(account.shards).append("</").append(Messages.PURPLE).append(">\n")
                    .append("<gray>Kills</gray> <white>").append(account.kills).append("</white> <gray>· Deaths</gray> <white>").append(account.deaths).append("</white>")
                    .append(" <gray>· K/D</gray> <white>").append(String.format("%.2f", kd)).append("</white>\n")
                    .append("<gray>Streak</gray> <white>").append(account.killstreak).append("</white> <gray>(best ").append(account.bestStreak).append(")</gray>")
                    .append(" <gray>· Crystal kills</gray> <white>").append(account.crystalKills).append("</white>\n")
                    .append("<gray>ELO</gray> <white>").append(account.elo).append("</white> <gray>· Team</gray> <white>").append(teamName).append("</white>");
                if (target.equals(viewer.getUniqueId())) {
                    sb.append("\n<gray>Playtime</gray> <white>").append(format(Board.PLAYTIME, account.totalPlaySeconds)).append("</white>");
                }
                List<DialogBody> body = List.of(Dialogs.text(sb.toString()));
                List<ActionButton> buttons = new ArrayList<>();
                if (online != null && online.isOnline() && !target.equals(viewer.getUniqueId())) {
                    buttons.add(d.button(viewer, Messages.mm("<" + Messages.PINK + ">Challenge to a duel</" + Messages.PINK + ">"), null, Dialogs.W,
                        (pl, v) -> plugin.duels().openChallenge(pl, account.name, null)));
                    buttons.add(d.button(viewer, Messages.mm("<white>Send money (/pay)</white>"), null, Dialogs.W,
                        (pl, v) -> plugin.economy().openPayDialog(pl, null, account.name, "", false)));
                    buttons.add(d.button(viewer, Messages.mm("<white>Send trade request</white>"), null, Dialogs.W,
                        (pl, v) -> plugin.homes().tpaCommand(pl, account.name, false)));
                }
                buttons.add(d.button(viewer, Messages.mm("<gray>Leaderboards</gray>"), null, Dialogs.W,
                    (pl, v) -> plugin.leaderboards().open(pl, Board.BALANCE)));
                var dialog = d.multi(Messages.mm("<" + Messages.PINK + "><bold>Profile</bold></" + Messages.PINK + ">"), body,
                    List.of(), buttons, 1, d.close(viewer));
                plugin.dialogues().open(viewer, dialog);
            });
        });
    }

    public void command(Player p, Board board) {
        open(p, board);
    }

    public void profileCommand(Player p, String nameArg) {
        if (nameArg == null || nameArg.isBlank()) {
            openProfile(p, p.getUniqueId());
            return;
        }
        plugin.async(() -> {
            UUID id = plugin.economy().findUuidByName(nameArg);
            plugin.onPlayer(p, () -> {
                if (id == null) {
                    plugin.dialogues().error(p, "Player not found: " + nameArg);
                    return;
                }
                openProfile(p, id);
            });
        });
    }
}
