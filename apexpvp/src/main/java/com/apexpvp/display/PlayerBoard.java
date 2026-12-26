package com.apexpvp.display;

import com.apexpvp.config.Messages;
import io.papermc.paper.scoreboard.numbers.NumberFormat;
import java.util.*;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.scoreboard.*;

/**
 * One player's private scoreboard: the sidebar, the below-name health indicator objective (spec section 4: "❤ 14.5" under
 * names, visible only to players who enable it) and the tab-list hearts. Lines are only re-sent when their text changes.
 */
public final class PlayerBoard {
    private static final int MAX_LINES = 15;
    private static final String[] ENTRIES = new String[MAX_LINES];
    static { for (int i = 0; i < MAX_LINES; i++) ENTRIES[i] = "apex-line-" + i; }

    private final Scoreboard board;
    private final Objective sidebar;
    private Objective belowName;
    private Objective tab;
    private final String[] lastLines = new String[MAX_LINES];
    private int lineCount;
    private String lastTitle;
    /** Last rendered half-heart value per tracked entity, so unchanged scores are skipped. */
    private final Map<String, Integer> lastHealth = new HashMap<>();

    public PlayerBoard(Player owner) {
        board = Bukkit.getScoreboardManager().getNewScoreboard();
        sidebar = board.registerNewObjective("apex_side", Criteria.DUMMY, Component.empty());
        sidebar.numberFormat(NumberFormat.blank());
        owner.setScoreboard(board);
    }

    public Scoreboard scoreboard() { return board; }

    public void showSidebar(boolean show) {
        if (show) { if (sidebar.getDisplaySlot() != DisplaySlot.SIDEBAR) sidebar.setDisplaySlot(DisplaySlot.SIDEBAR); }
        else if (sidebar.getDisplaySlot() == DisplaySlot.SIDEBAR) sidebar.setDisplaySlot(null);
    }

    public void title(String mini) {
        if (mini.equals(lastTitle)) return;
        lastTitle = mini;
        sidebar.displayName(Messages.mm(mini));
    }

    /** Sets the sidebar lines (MiniMessage); unchanged lines cost one string comparison. */
    public void lines(List<String> lines) {
        int n = Math.min(MAX_LINES, lines.size());
        for (int i = 0; i < n; i++) {
            String text = lines.get(i);
            if (text.equals(lastLines[i])) continue;
            lastLines[i] = text;
            Score s = sidebar.getScore(ENTRIES[i]);
            s.customName(Messages.mm(text.isEmpty() ? " " : text));
            s.setScore(MAX_LINES - i);
        }
        for (int i = n; i < lineCount; i++) {
            board.resetScores(ENTRIES[i]);
            lastLines[i] = null;
        }
        lineCount = n;
    }

    // ------------------------------------------------------------- health indicators

    public void healthIndicators(boolean on) {
        if (on && belowName == null) {
            belowName = board.registerNewObjective("apex_hp", Criteria.DUMMY, Component.empty());
            belowName.setDisplaySlot(DisplaySlot.BELOW_NAME);
        } else if (!on && belowName != null) {
            belowName.unregister();
            belowName = null;
            lastHealth.clear();
        }
    }

    public boolean healthIndicatorsOn() { return belowName != null; }

    /** Updates the indicator under {@code target}'s name. {@code halfHearts} is health+absorption rounded to 0.5 hearts. */
    public void health(Player target, int halfHearts, Component rendered) {
        if (belowName == null) return;
        String entry = target.getName();
        Integer old = lastHealth.get(entry);
        if (old != null && old == halfHearts) return;
        lastHealth.put(entry, halfHearts);
        Score s = belowName.getScore(entry);
        s.setScore(halfHearts);
        s.numberFormat(NumberFormat.fixed(rendered));
    }

    public void forgetHealth(String entry) {
        if (lastHealth.remove(entry) != null && belowName != null) belowName.getScore(entry).resetScore();
    }

    /** Drops indicator entries for players that are no longer relevant to this viewer. */
    public void retainHealth(Set<String> keep) {
        if (lastHealth.isEmpty()) return;
        for (Iterator<String> it = lastHealth.keySet().iterator(); it.hasNext(); ) {
            String e = it.next();
            if (!keep.contains(e)) {
                it.remove();
                if (belowName != null) belowName.getScore(e).resetScore();
            }
        }
    }

    // ------------------------------------------------------------- tab hearts

    public void tabHealth(boolean on) {
        if (on && tab == null) {
            tab = board.registerNewObjective("apex_tab", Criteria.HEALTH, Component.text("HP"), RenderType.HEARTS);
            tab.setDisplaySlot(DisplaySlot.PLAYER_LIST);
        } else if (!on && tab != null) {
            tab.unregister();
            tab = null;
        }
    }

    public void dispose(Player owner) {
        if (owner != null && owner.isOnline() && owner.getScoreboard() == board) owner.setScoreboard(Bukkit.getScoreboardManager().getMainScoreboard());
        lastHealth.clear();
    }
}
