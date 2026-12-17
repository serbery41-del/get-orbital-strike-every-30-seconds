package dev.arena.stasis;

import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.BlockCommandSender;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerTeleportEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * /stasis start [x z] [world]   start a game (border centered on you, or on x z)
 * /stasis end                   end it and put everything back
 * /stasis status                show what is going on
 * /stasis chamber &lt;player&gt;      teleport to a player's chamber (admin peek)
 * /stasis pull &lt;player&gt;         trigger a player's chamber from anywhere (admin)
 * /stasis reload                reload config.yml (kit + settings apply to the next game)
 */
public final class StasisCommand implements CommandExecutor, TabCompleter {
    private static final List<String> SUBS = List.of("start", "end", "status", "chamber", "pull", "reload");
    private final StasisPlugin plugin;

    StasisCommand(StasisPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        Game game = plugin.game();
        if (args.length == 0) {
            help(sender, label);
            return true;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "start" -> start(sender, label, args);
            case "end", "stop" -> game.end(sender);
            case "status" -> game.status(sender);
            case "chamber" -> chamber(sender, args);
            case "pull" -> pull(sender, args);
            case "reload" -> {
                plugin.reload();
                sender.sendMessage(Game.msg("Config reloaded" + (game.active() ? " (applies to the next game)." : "."), NamedTextColor.GREEN));
            }
            default -> help(sender, label);
        }
        return true;
    }

    private void start(CommandSender sender, String label, String[] args) {
        World world;
        int x, z;
        Location here = senderLocation(sender);
        if (args.length >= 3) {
            try {
                x = parseCoord(args[1], here == null ? 0 : here.getBlockX());
                z = parseCoord(args[2], here == null ? 0 : here.getBlockZ());
            } catch (NumberFormatException ex) {
                sender.sendMessage(Game.msg("Usage: /" + label + " start [x z] [world]", NamedTextColor.RED));
                return;
            }
            if (args.length >= 4) {
                world = Bukkit.getWorld(args[3]);
                if (world == null) {
                    sender.sendMessage(Game.msg("Unknown world: " + args[3], NamedTextColor.RED));
                    return;
                }
            } else {
                world = here != null ? here.getWorld() : Bukkit.getWorlds().get(0);
            }
        } else if (here != null) {
            world = here.getWorld();
            x = here.getBlockX();
            z = here.getBlockZ();
        } else {
            world = Bukkit.getWorlds().get(0);
            Location spawn = world.getSpawnLocation();
            x = spawn.getBlockX();
            z = spawn.getBlockZ();
        }
        plugin.game().start(sender, world, x, z);
    }

    private static int parseCoord(String text, int relativeTo) {
        if (text.startsWith("~")) return relativeTo + (text.length() == 1 ? 0 : Integer.parseInt(text.substring(1)));
        return (int) Math.floor(Double.parseDouble(text));
    }

    private static Location senderLocation(CommandSender sender) {
        if (sender instanceof Entity e) return e.getLocation();
        if (sender instanceof BlockCommandSender b) return b.getBlock().getLocation();
        return null;
    }

    private void chamber(CommandSender sender, String[] args) {
        if (!(sender instanceof Player p)) {
            sender.sendMessage(Game.msg("Only players can teleport.", NamedTextColor.RED));
            return;
        }
        Chamber c = findChamber(sender, args);
        if (c == null) return;
        p.teleportAsync(c.arrival(plugin.game().world()), PlayerTeleportEvent.TeleportCause.COMMAND);
        sender.sendMessage(Game.msg("Teleported to " + c.ownerName + "'s chamber" + (c.used ? " (already used)." : "."), NamedTextColor.GRAY));
    }

    private void pull(CommandSender sender, String[] args) {
        Chamber c = findChamber(sender, args);
        if (c == null) return;
        Game.PullResult r = plugin.game().pull(c, sender.getName());
        sender.sendMessage(Game.msg(switch (r) {
            case PULLED -> "Pulled " + c.ownerName + " to their chamber.";
            case ALREADY_USED -> c.ownerName + "'s chamber was already used.";
            case OWNER_OFFLINE -> c.ownerName + " is offline.";
            case OWNER_ELIMINATED -> c.ownerName + " is already out.";
            case NOT_ACTIVE -> "No game running.";
        }, r == Game.PullResult.PULLED ? NamedTextColor.GREEN : NamedTextColor.RED));
    }

    private Chamber findChamber(CommandSender sender, String[] args) {
        Game game = plugin.game();
        if (!game.active()) {
            sender.sendMessage(Game.msg("No stasis game is running.", NamedTextColor.RED));
            return null;
        }
        if (args.length < 2) {
            sender.sendMessage(Game.msg("Which player? /stasis " + args[0] + " <player>", NamedTextColor.RED));
            return null;
        }
        UUID id = game.participantByName(args[1]);
        Chamber c = id == null ? null : game.chamberOf(id);
        if (c == null) sender.sendMessage(Game.msg(args[1] + " is not in this game.", NamedTextColor.RED));
        return c;
    }

    private static void help(CommandSender sender, String label) {
        sender.sendMessage(Game.msg("/" + label + " start [x z] [world] - start (border centered on you, or on x z)", NamedTextColor.YELLOW));
        sender.sendMessage(Game.msg("/" + label + " end - end the game and put everything back", NamedTextColor.YELLOW));
        sender.sendMessage(Game.msg("/" + label + " status | chamber <player> | pull <player> | reload", NamedTextColor.YELLOW));
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            for (String s : SUBS) if (s.startsWith(args[0].toLowerCase(Locale.ROOT))) out.add(s);
        } else if (args.length == 2 && (args[0].equalsIgnoreCase("chamber") || args[0].equalsIgnoreCase("pull"))) {
            for (String n : plugin.game().participantNames()) if (n.toLowerCase(Locale.ROOT).startsWith(args[1].toLowerCase(Locale.ROOT))) out.add(n);
        } else if (args.length == 2 && args[0].equalsIgnoreCase("start")) {
            out.add("~");
        } else if (args.length == 3 && args[0].equalsIgnoreCase("start")) {
            out.add("~");
        } else if (args.length == 4 && args[0].equalsIgnoreCase("start")) {
            for (World w : Bukkit.getWorlds()) if (w.getName().toLowerCase(Locale.ROOT).startsWith(args[3].toLowerCase(Locale.ROOT))) out.add(w.getName());
        }
        return out;
    }
}
