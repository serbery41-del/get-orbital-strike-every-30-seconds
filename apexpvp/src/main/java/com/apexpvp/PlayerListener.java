package com.apexpvp;

import com.apexpvp.config.Messages;
import java.util.Locale;
import java.util.Set;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;

/** Session lifecycle: join (profile already loaded async), quit (everything released), and the PM toggle. */
public final class PlayerListener implements Listener {
    private static final Set<String> PM_COMMANDS = Set.of("msg", "tell", "w", "whisper", "m", "pm", "message", "minecraft:msg", "minecraft:tell", "minecraft:w");
    private final ApexPvP plugin;

    public PlayerListener(ApexPvP plugin) { this.plugin = plugin; }

    @EventHandler(priority = EventPriority.LOW)
    public void join(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        ApexPlayer ap = plugin.profiles().join(p);
        plugin.display().attach(p, ap);
        plugin.lobby().send(p, ap);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void quit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        ApexPlayer ap = plugin.profiles().get(p.getUniqueId());
        if (ap == null) return;
        plugin.practice().stop(ap, false);
        if (ap.inMatch()) plugin.matches().leave(ap, true);
        if (ap.spectating() != null) plugin.matches().removeSpectator(ap, false);
        plugin.queues().leave(ap, false);
        plugin.parties().quit(ap);
        plugin.duels().clearRequests(ap.uuid());
        plugin.editor().abort(p, ap);
        plugin.display().detach(p, ap);
        plugin.combat().forgetPlayer(ap.uuid());
        plugin.matches().forget(ap.uuid());
        plugin.profiles().quit(ap, plugin.profiles().isRetained(ap.uuid()));
        Bukkit.getScheduler().runTask(plugin, () -> plugin.lobby().refreshVisibility());
    }

    /** Safety net: if anyone dies for real (e.g. /kill), respawn them in the lobby. */
    @EventHandler(priority = EventPriority.HIGH)
    public void respawn(PlayerRespawnEvent e) {
        ApexPlayer ap = plugin.profiles().get(e.getPlayer().getUniqueId());
        if (ap == null || ap.inMatch()) return;
        e.setRespawnLocation(plugin.lobby().spawn());
        Bukkit.getScheduler().runTask(plugin, () -> { if (e.getPlayer().isOnline()) plugin.lobby().send(e.getPlayer(), ap); });
    }

    /** Honours the "private messages" setting for vanilla and common /msg commands. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void pm(PlayerCommandPreprocessEvent e) {
        String msg = e.getMessage();
        int space = msg.indexOf(' ');
        if (space < 2) return;
        String cmd = msg.substring(1, space).toLowerCase(Locale.ROOT);
        if (!PM_COMMANDS.contains(cmd)) return;
        String rest = msg.substring(space + 1).trim();
        int sp2 = rest.indexOf(' ');
        String targetName = sp2 < 0 ? rest : rest.substring(0, sp2);
        Player t = Bukkit.getPlayerExact(targetName);
        if (t == null || t.equals(e.getPlayer()) || e.getPlayer().hasPermission("apexpvp.admin")) return;
        ApexPlayer ta = plugin.profiles().get(t.getUniqueId());
        if (ta != null && !ta.settings().privateMessages) {
            e.setCancelled(true);
            plugin.messages().send(e.getPlayer(), "general.pms-disabled", Messages.p("player", t.getName()));
        }
    }
}
