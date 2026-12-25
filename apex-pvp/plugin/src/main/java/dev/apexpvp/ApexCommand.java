package dev.apexpvp;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** /apexpvp kit|map|list|reload */
public final class ApexCommand implements CommandExecutor, TabCompleter {

    private final ApexPvPPlugin plugin;

    public ApexCommand(ApexPvPPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (args.length == 0) {
            help(sender);
            return true;
        }
        switch (args[0].toLowerCase()) {
            case "kit" -> kit(sender, args);
            case "map" -> map(sender, args);
            case "list" -> list(sender);
            case "lobby" -> lobby(sender, args);
            case "menu" -> menu(sender, args);
            case "reload" -> reload(sender);
            default -> help(sender);
        }
        return true;
    }

    private void kit(CommandSender sender, String[] args) {
        if (!sender.hasPermission("apexpvp.kit")) {
            sender.sendMessage("§cYou don't have permission to take kits (apexpvp.kit).");
            return;
        }
        if (args.length < 2) {
            sender.sendMessage("§cUsage: /apexpvp kit <gamemode> [player]");
            return;
        }
        String modeId = args[1].toLowerCase();
        Player target = resolveTarget(sender, args, 2);
        if (target == null) {
            return;
        }
        Map<Integer, ItemStack> kit = plugin.loadGamemodeKit(modeId);
        if (kit.isEmpty()) {
            sender.sendMessage("§cUnknown gamemode '" + modeId + "'. Try /apexpvp list.");
            return;
        }
        KitLoader.apply(target, kit);
        String display = plugin.gameModes().mode(modeId) != null
                ? plugin.gameModes().mode(modeId).display() : modeId;
        target.sendMessage("§aLoaded kit: §f" + display + " §7(" + kit.size() + " slots)");
        if (!target.equals(sender)) {
            sender.sendMessage("§aLoaded kit §f" + display + " §aon §f" + target.getName() + "§a.");
        }
    }

    private void map(CommandSender sender, String[] args) {
        if (!sender.hasPermission("apexpvp.map")) {
            sender.sendMessage("§cYou don't have permission to build maps (apexpvp.map).");
            return;
        }
        if (args.length < 2) {
            sender.sendMessage("§cUsage: /apexpvp map <gamemode|map> [player] §7- builds at the target's feet, then teleports them to spawn A.");
            return;
        }
        String mapId = plugin.gameModes().resolveMapId(args[1].toLowerCase());
        if (mapId == null) {
            sender.sendMessage("§cUnknown gamemode/map '" + args[1] + "'. Try /apexpvp list.");
            return;
        }
        Player target = resolveTarget(sender, args, 2);
        if (target == null) {
            return;
        }
        Location origin = target.getLocation();
        boolean ok = target.performCommand("function apex:build_" + mapId);
        if (!ok) {
            sender.sendMessage("§cCould not run §fapex:build_" + mapId + "§c - the ApexPvP datapack is not loaded. "
                    + "The plugin extracts it to <world>/datapacks/ApexPvP on first enable; restart the server once, then try again.");
            return;
        }
        int[] spawn = plugin.gameModes().spawnA(mapId);
        if (spawn != null) {
            target.teleport(new Location(target.getWorld(),
                    origin.getBlockX() + spawn[0] + 0.5,
                    origin.getBlockY() + spawn[1],
                    origin.getBlockZ() + spawn[2] + 0.5));
        }
        String modeId = plugin.gameModes().modeForMap(mapId);
        sender.sendMessage("§aBuilt map §f" + mapId + (modeId != null ? " §7(" + modeId + ")" : "")
                + " §aat the feet of §f" + target.getName() + "§a.");
    }

    private void lobby(CommandSender sender, String[] args) {
        if (!sender.hasPermission("apexpvp.lobby")) {
            sender.sendMessage("§cYou don't have permission to use the lobby (apexpvp.lobby).");
            return;
        }
        Player target = resolveTarget(sender, args, 1);
        if (target == null) {
            return;
        }
        Location origin = plugin.lobbyOrigin();
        if (origin == null) {
            // First visit: build the pavilion at the main world spawn (origin corner 20 blocks
            // north-west of spawn), remember it, and derive the arena origin 120 blocks south.
            Location spawn = target.getWorld().getSpawnLocation();
            origin = new Location(target.getWorld(),
                    spawn.getBlockX() - 20, spawn.getBlockY(), spawn.getBlockZ() - 20);
            target.teleport(origin.clone().add(0.5, 0, 0.5));
            boolean ok = target.performCommand("function apex:build_lobby");
            if (!ok) {
                sender.sendMessage("§cCould not run §fapex:build_lobby§c - the ApexPvP datapack is not loaded. "
                        + "The plugin extracts it on first enable; restart the server once, then /apexpvp lobby again.");
                return;
            }
            plugin.rememberLobby(origin);
            if (plugin.getConfig().getBoolean("lobby-set-world-spawn", true)) {
                origin.getWorld().setSpawnLocation(
                        origin.getBlockX() + 20, origin.getBlockY() + 2, origin.getBlockZ() + 24);
            }
            sender.sendMessage("§aLobby pavilion built at §f" + origin.getBlockX() + ", " + origin.getBlockY()
                    + ", " + origin.getBlockZ() + " §a(remembered in plugins/ApexPvP/lobby-location.txt - "
                    + "delete that file to relocate). Arenas from the menu build 120 blocks south.");
        }
        target.teleport(new Location(origin.getWorld(),
                origin.getBlockX() + 20.5, origin.getBlockY() + 2, origin.getBlockZ() + 24.5));
        target.sendMessage("§aWelcome to the §fApexPvP lobby§a!");
        if (plugin.getConfig().getBoolean("lobby-open-menu", true)) {
            target.openInventory(new LobbyMenu(plugin).getInventory());
        }
    }

    private void menu(CommandSender sender, String[] args) {
        if (!sender.hasPermission("apexpvp.kit")) {
            sender.sendMessage("§cYou don't have permission to take kits (apexpvp.kit).");
            return;
        }
        Player target = resolveTarget(sender, args, 1);
        if (target == null) {
            return;
        }
        target.openInventory(new LobbyMenu(plugin).getInventory());
    }

    private void list(CommandSender sender) {
        sender.sendMessage("§6§lApexPvP gamemodes§r §7(" + plugin.gameModes().modeIds().size() + ")");
        for (GameModes.Mode m : plugin.gameModes().modeIds().stream()
                .map(plugin.gameModes()::mode).sorted((a, b) -> a.id().compareTo(b.id())).toList()) {
            sender.sendMessage("§e" + m.id() + " §7- " + m.display()
                    + " §8| map: " + m.mapId() + " §8| totems: " + m.totemCap());
        }
        sender.sendMessage("§7Take one with §f/apexpvp kit <gamemode>§7, build one with §f/apexpvp map <gamemode>§7.");
    }

    private void reload(CommandSender sender) {
        if (!sender.hasPermission("apexpvp.reload")) {
            sender.sendMessage("§cYou don't have permission to reload (apexpvp.reload).");
            return;
        }
        plugin.reloadGameModes();
        sender.sendMessage("§aApexPvP data reloaded (" + plugin.gameModes().modeIds().size() + " gamemodes). "
                + "Kit files in plugins/ApexPvP/kits/ are read fresh on every use.");
    }

    private Player resolveTarget(CommandSender sender, String[] args, int playerArgIndex) {
        if (args.length > playerArgIndex) {
            Player target = Bukkit.getPlayerExact(args[playerArgIndex]);
            if (target == null) {
                sender.sendMessage("§cPlayer '" + args[playerArgIndex] + "' is not online.");
            }
            return target;
        }
        if (sender instanceof Player player) {
            return player;
        }
        sender.sendMessage("§cConsole must specify a player: ... <gamemode> <player>");
        return null;
    }

    private void help(CommandSender sender) {
        sender.sendMessage("§6§lApexPvP§r §7- gamemode kits & maps");
        sender.sendMessage("§e/apexpvp kit <gamemode> [player] §7- load a gamemode kit");
        sender.sendMessage("§e/apexpvp map <gamemode|map> [player] §7- build a bordered map at the target's feet + teleport to spawn");
        sender.sendMessage("§e/apexpvp lobby [player] §7- build (first time) + teleport to the lobby pavilion, opens the menu");
        sender.sendMessage("§e/apexpvp menu [player] §7- gamemode picker: click = kit + arena build at the lobby arena pad");
        sender.sendMessage("§e/apexpvp list §7- all gamemodes");
        sender.sendMessage("§e/apexkit ... §7- your custom kits (create/edit/save/load)");
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            for (String s : List.of("kit", "map", "list", "lobby", "menu", "reload", "help")) {
                if (s.startsWith(args[0].toLowerCase())) out.add(s);
            }
        } else if (args.length == 2 && (args[0].equalsIgnoreCase("kit") || args[0].equalsIgnoreCase("map"))) {
            for (String id : plugin.gameModes().modeIds()) {
                if (id.startsWith(args[1].toLowerCase())) out.add(id);
            }
            if (args[0].equalsIgnoreCase("map")) {
                for (String id : plugin.gameModes().mapIds()) {
                    if (id.startsWith(args[1].toLowerCase())) out.add(id);
                }
            }
        } else if (args.length == 2 && (args[0].equalsIgnoreCase("lobby") || args[0].equalsIgnoreCase("menu"))) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (p.getName().toLowerCase().startsWith(args[1].toLowerCase())) out.add(p.getName());
            }
        } else if (args.length == 3 && (args[0].equalsIgnoreCase("kit") || args[0].equalsIgnoreCase("map"))) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (p.getName().toLowerCase().startsWith(args[2].toLowerCase())) out.add(p.getName());
            }
        }
        return out;
    }
}
