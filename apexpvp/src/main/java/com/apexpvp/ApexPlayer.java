package com.apexpvp;

import com.apexpvp.config.PlayerSettings;
import com.apexpvp.display.PlayerBoard;
import com.apexpvp.duel.Party;
import com.apexpvp.match.Match;
import com.apexpvp.match.Participant;
import com.apexpvp.queue.QueueEntry;
import com.apexpvp.storage.ProfileData;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

/** Online session: profile, settings, state and references into the match/queue/party systems. */
public final class ApexPlayer {
    private final UUID uuid;
    private final ProfileData profile;
    private final PlayerSettings settings;
    private PlayerState state = PlayerState.LOBBY;
    private Match match;
    private Participant participant;
    private Match spectating;
    private QueueEntry queueEntry;
    private Party party;
    private PlayerBoard board;
    private String editingKit;
    /** Last kit the player queued or fought with, used for the lobby sidebar and placeholders. */
    public String lastKit;
    /** Preferred bundled map (by map id / arena name) for queues, duels and practice; null = random. */
    public String preferredMap;
    /** Rematch offer: opponent and settings of the last finished 1v1. */
    public UUID rematchOpponent;
    public String rematchKit, rematchFormat;
    public long rematchUntil;
    public boolean rematchRanked;
    public long lastMatchId;
    /** Practice menu -> kit editor round-trip: kit/difficulty to preselect when the editor closes (null = plain lobby return). */
    public String practiceEditKit;
    public String practiceEditDifficulty;
    /** Display dirty flags: set by events, consumed by the scoreboard/tablist tasks (no work in the event itself). */
    public boolean hpDirty = true, sidebarDirty = true, tabDirty = true;
    public long lastActionBar, lastRightClickTick;
    /** Last tick the sidebar was rebuilt by an event-driven refresh (same-tick hits coalesce into one rebuild). */
    public long lastRefreshTick = -1;
    public boolean buildMode;

    public ApexPlayer(UUID uuid, ProfileData profile, PlayerSettings settings) {
        this.uuid = uuid;
        this.profile = profile;
        this.settings = settings;
    }

    public UUID uuid() { return uuid; }
    public Player player() { return Bukkit.getPlayer(uuid); }
    public String name() { return profile.name; }
    public ProfileData profile() { return profile; }
    public PlayerSettings settings() { return settings; }
    public PlayerState state() { return state; }
    public void state(PlayerState s) { state = s; }
    public Match match() { return match; }
    public Participant participant() { return participant; }
    public void match(Match m, Participant p) { match = m; participant = p; }
    public Match spectating() { return spectating; }
    public void spectating(Match m) { spectating = m; }
    public QueueEntry queueEntry() { return queueEntry; }
    public void queueEntry(QueueEntry e) { queueEntry = e; }
    public Party party() { return party; }
    public void party(Party p) { party = p; }
    public PlayerBoard board() { return board; }
    public void board(PlayerBoard b) { board = b; }
    public String editingKit() { return editingKit; }
    public void editingKit(String k) { editingKit = k; }

    public boolean inMatch() { return match != null && participant != null; }
    public boolean isBusy() { return state != PlayerState.LOBBY; }
}
