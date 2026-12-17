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
 * /stasis reward [1|2|3]        winner: open the reward dialog, or pick directly by number (stasis.reward)
 * /stasis reward choose &lt;player&gt; &lt;1|2|3&gt;   admin/console: pick for a winner
 */
public final class StasisCommand implements CommandExecutor, TabCompleter {
    private static final List<String> SUBS = List.of("start", "end", "status", "chamber", "pull", "reload", "reward");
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
        String sub = args[0].toLowerCase(Locale.ROOT);
        if (sub.equals("reward")) {
            reward(sender, args);
            return true;
        }
        if (!sender.hasPermission("stasis.admin")) {
            sender.sendMessage(Game.msg("You don't have permission for that. Winners can use /" + label + " reward.", NamedTextColor.RED));
            return true;
        }
        switch (sub) {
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
            case OUTSIDE_BORDER -> c.ownerName + "'s chamber is outside the border.";
            case NOT_ACTIVE -> "No game running.";
        }, r == Game.PullResult.PULLED ? NamedTextColor.GREEN : NamedTextColor.RED));
    }

    private void reward(CommandSender sender, String[] args) {
        Rewards rewards = plugin.rewards();
        if (args.length >= 2 && args[1].equalsIgnoreCase("choose")) {
            if (!sender.hasPermission("stasis.admin")) {
                sender.sendMessage(Game.msg("Only admins can pick for someone else.", NamedTextColor.RED));
                return;
            }
            if (args.length < 4) {
                sender.sendMessage(Game.msg("Usage: /stasis reward choose <player> <1|2|3>", NamedTextColor.RED));
                return;
            }
            org.bukkit.OfflinePlayer target = Bukkit.getOfflinePlayerIfCached(args[2]);
            if (target == null) {
                sender.sendMessage(Game.msg("Unknown player: " + args[2], NamedTextColor.RED));
                return;
            }
            report(sender, rewards.choose(target.getUniqueId(), parseChoice(args[3])), args[2]);
            return;
        }
        if (!sender.hasPermission("stasis.reward")) {
            sender.sendMessage(Game.msg("You don't have permission for that.", NamedTextColor.RED));
            return;
        }
        if (!(sender instanceof Player p)) {
            sender.sendMessage(Game.msg("Console: /stasis reward choose <player> <1|2|3>", NamedTextColor.RED));
            return;
        }
        if (args.length >= 2) {
            report(sender, rewards.choose(p.getUniqueId(), parseChoice(args[1])), p.getName());
            return;
        }
        if (!rewards.open(p)) sender.sendMessage(Game.msg("You have no reward to pick. Win a stasis game first!", NamedTextColor.GRAY));
    }

    private static int parseChoice(String text) {
        try {
            return Integer.parseInt(text) - 1;
        } catch (NumberFormatException ex) {
            return -1;
        }
    }

    private static void report(CommandSender sender, Rewards.Result r, String who) {
        sender.sendMessage(Game.msg(switch (r) {
            case GIVEN -> "Reward given to " + who + ".";
            case DEFERRED -> "Reward picked for " + who + "; it is given when the game ends and their inventory is restored.";
            case NO_OFFER -> who + " has no reward to pick.";
            case BAD_CHOICE -> "Pick 1, 2 or 3.";
        }, r == Rewards.Result.GIVEN || r == Rewards.Result.DEFERRED ? NamedTextColor.GREEN : NamedTextColor.RED));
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
        sender.sendMessage(Game.msg("/" + label + " reward [1|2|3] - winner's reward menu | reward choose <player> <n>", NamedTextColor.YELLOW));
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            for (String s : SUBS) if ((s.equals("reward") || sender.hasPermission("stasis.admin")) && s.startsWith(args[0].toLowerCase(Locale.ROOT))) out.add(s);
        } else if (args.length == 2 && args[0].equalsIgnoreCase("reward")) {
            for (String s : List.of("1", "2", "3", "choose")) if (s.startsWith(args[1].toLowerCase(Locale.ROOT))) out.add(s);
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
