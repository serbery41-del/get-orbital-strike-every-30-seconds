package dev.arena.homebase.core;

import dev.arena.homebase.HomebasePlugin;
import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.command.*;
import org.bukkit.entity.Player;

/** Single dispatcher for every plugin.yml command. Modules attach handlers only while switched on. */
public final class Commands implements CommandExecutor, TabCompleter {
    @FunctionalInterface public interface Handler { void run(CommandSender sender, String[] args) throws Exception; }
    private record Entry(String perm, Handler handler) {}

    private final HomebasePlugin hb;
    private final Map<String, Entry> handlers = new HashMap<>();
    private final Map<String, Handler> subs = new TreeMap<>();
    private final Map<String, String> owners = new HashMap<>();

    public Commands(HomebasePlugin hb) { this.hb = hb; }

    public void bindAll() {
        for (String name : hb.getDescription().getCommands().keySet()) {
            PluginCommand c = hb.getCommand(name);
            if (c != null) { c.setExecutor(this); c.setTabCompleter(this); }
        }
    }

    public void register(String name, String perm, Handler h) { handlers.put(name.toLowerCase(Locale.ROOT), new Entry(perm, h)); }
    public void unregister(String name) { handlers.remove(name.toLowerCase(Locale.ROOT)); }
    public void registerSub(String name, Handler h) { subs.put(name.toLowerCase(Locale.ROOT), h); }
    public void unregisterSub(String name) { subs.remove(name.toLowerCase(Locale.ROOT)); }
    public Set<String> subNames() { return subs.keySet(); }
    public Handler sub(String name) { return subs.get(name.toLowerCase(Locale.ROOT)); }
    /** Which feature a command belongs to, for "this feature is off" hints. */
    public void owner(String command, String featureName) { owners.put(command, featureName); }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String name = command.getName().toLowerCase(Locale.ROOT);
        Entry e = handlers.get(name);
        if (e == null) {
            String owner = owners.get(name);
            sender.sendMessage(Component.text(owner == null ? "That command isn't available right now." : "That feature (" + owner + ") is turned off.", NamedTextColor.RED));
            return true;
        }
        if (e.perm != null && !sender.hasPermission(e.perm)) {
            sender.sendMessage(Component.text("You don't have permission to do that.", NamedTextColor.RED));
            return true;
        }
        try { e.handler.run(sender, args); }
        catch (IllegalArgumentException | IllegalStateException ex) { sender.sendMessage(Component.text(ex.getMessage() == null ? "Invalid input." : ex.getMessage(), NamedTextColor.RED)); }
        catch (Exception ex) {
            hb.getLogger().warning("Command /" + name + " failed: " + ex);
            sender.sendMessage(Component.text("Something went wrong; details are in the server log.", NamedTextColor.RED));
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        String name = command.getName().toLowerCase(Locale.ROOT);
        String last = args.length == 0 ? "" : args[args.length - 1].toLowerCase(Locale.ROOT);
        List<String> options = new ArrayList<>();
        if (name.equals("homebase") && args.length == 1 && sender.hasPermission("homebase.admin")) {
            options.addAll(List.of("status", "reload", "help", "selftest", "rollback", "backup", "features", "toggle", "lag", "give"));
            options.addAll(subs.keySet());
        } else if (name.equals("bot") && args.length == 1) {
            options.addAll(List.of("spawn", "army", "walk", "follow", "stay", "list", "remove", "trader"));
        } else if (name.equals("bot") && args.length == 2 && (args[0].equalsIgnoreCase("spawn") || args[0].equalsIgnoreCase("army"))) {
            options.addAll(List.of("stacked", "archer", "mace", "spear", "slayer", "null"));
        } else if (name.equals("kit") && args.length == 1) {
            options.add("rules");
            if (sender.hasPermission("homebase.admin")) options.addAll(List.of("save", "give", "list", "delete"));
        } else {
            for (Player p : Bukkit.getOnlinePlayers()) options.add(p.getName());
        }
        options.removeIf(o -> !o.toLowerCase(Locale.ROOT).startsWith(last));
        return options;
    }
}
