package net.donutsmp.core.dialogue;

import io.papermc.paper.dialog.Dialog;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.donutsmp.core.DonutSMPCore;
import net.donutsmp.core.config.Messages;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.Sound;
import org.bukkit.entity.Player;

/**
 * Dialogue session state: single-use idempotency tokens for mutating buttons, client capability
 * detection (Paper Dialog API vs. Bedrock/Geyser fallback chat), and shared UI feedback helpers.
 * Navigation "back stacks" are explicit: every screen builder receives a back action from its caller,
 * so closing/returning always lands on the exact parent screen (filters and pages included).
 */
public final class DialogueManager {
    private final DonutSMPCore plugin;
    private final Dialogs dialogs;
    private final Map<UUID, UUID> tokens = new ConcurrentHashMap<>();
    private final Map<UUID, Long> tokenIssuedAt = new ConcurrentHashMap<>();
    private final Map<UUID, Boolean> bedrockCache = new ConcurrentHashMap<>();
    private static final long TOKEN_TTL_MS = 10 * 60 * 1000L;

    public DialogueManager(DonutSMPCore plugin) {
        this.plugin = plugin;
        this.dialogs = new Dialogs(plugin);
    }

    public Dialogs dialogs() { return dialogs; }

    /** Issues a fresh single-use token for a player, invalidating any outstanding mutating dialog. */
    public UUID freshToken(UUID player) {
        UUID token = UUID.randomUUID();
        tokens.put(player, token);
        tokenIssuedAt.put(player, System.currentTimeMillis());
        return token;
    }

    /** True exactly once per issued token; duplicate/double-clicks and stale dialogs are rejected. */
    public boolean consume(UUID player, UUID token) {
        if (token == null) return false;
        Long issued = tokenIssuedAt.get(player);
        if (issued == null || System.currentTimeMillis() - issued > TOKEN_TTL_MS) {
            tokens.remove(player);
            tokenIssuedAt.remove(player);
            return false;
        }
        UUID current = tokens.remove(player);
        tokenIssuedAt.remove(player);
        return token.equals(current);
    }

    public boolean hasToken(UUID player) { return tokens.containsKey(player); }

    /** Opens a dialog on Java clients; Bedrock (Floodgate) clients get the clickable chat fallback instead. */
    public void open(Player p, Dialog dialog) {
        if (isBedrock(p)) {
            fallback(p);
            return;
        }
        p.showDialog(dialog);
    }

    /** True when the player is a Bedrock client detected through the Floodgate API (optional dependency). */
    public boolean isBedrock(Player p) {
        return bedrockCache.computeIfAbsent(p.getUniqueId(), id -> floodgatePlayer(id));
    }

    private static boolean floodgatePlayer(UUID id) {
        try {
            Class<?> api = Class.forName("org.geysermc.floodgate.api.FloodgateApi");
            Method getInstance = api.getMethod("getInstance");
            Object instance = getInstance.invoke(null);
            Method isFloodgate = api.getMethod("isFloodgatePlayer", UUID.class);
            Object result = isFloodgate.invoke(instance, id);
            return Boolean.TRUE.equals(result);
        } catch (Throwable t) {
            return false; // Floodgate absent or API mismatch: assume a dialog-capable Java client
        }
    }

    /** Chat/book fallback for clients without native dialogs: clickable shortcuts to the command entry points. */
    public void fallback(Player p) {
        Messages.send(p, "<" + Messages.PINK + "><bold>DonutSMP menus</bold></" + Messages.PINK + "> <gray>(chat fallback for your client)</gray>");
        String[][] links = {
            {"Shop", "/shop"}, {"Sell", "/sell"}, {"Auction House", "/ah"}, {"Buy Orders", "/order"},
            {"Shard Shop", "/shardshop"}, {"Claim Vault", "/claim"}, {"Bounties", "/bounty"},
            {"Duel", "/duel"}, {"Team", "/team"}, {"Homes", "/home"}, {"Leaderboards", "/leaderboards"},
            {"Balance", "/bal"}, {"Pay", "/pay"}, {"Profile", "/profile"}
        };
        List<Component> row = new ArrayList<>();
        for (String[] link : links) {
            row.add(Messages.mm("<click:run_command:'" + link[1] + "'><" + Messages.CYAN + ">" + link[0] + "</" + Messages.CYAN + "</click> <gray>·</gray> "));
        }
        Component line = Component.empty();
        for (Component c : row) line = line.append(c);
        p.sendMessage(line);
        // ClickEvent import used by the click tags above via MiniMessage; keep a direct reference for clarity.
        ClickEvent.runCommand("/bal");
    }

    // ---------------------------------------------------------------- feedback

    public void success(Player p) {
        p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.6f, 1.2f);
    }

    public void confirm(Player p) {
        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.5f, 1.4f);
    }

    public void error(Player p, String reason) {
        p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.7f, 1.0f);
        Messages.actionBar(p, "<" + Messages.RED + ">" + reason + "</" + Messages.RED + ">");
    }

    public void toast(Player p, String mini) {
        Messages.actionBar(p, mini);
        confirm(p);
    }
}
