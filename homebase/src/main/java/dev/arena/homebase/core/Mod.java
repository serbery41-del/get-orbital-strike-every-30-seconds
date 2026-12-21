package dev.arena.homebase.core;

import dev.arena.homebase.HomebasePlugin;
import java.util.*;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.command.CommandSender;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.scheduler.BukkitTask;

/**
 * Base for every implemented feature. A module registers its listeners, tasks and commands only while it is
 * switched on; stop() unregisters everything, so a disabled feature costs nothing at runtime.
 */
public abstract class Mod implements Listener {
    protected HomebasePlugin hb;
    protected Feature feature;
    private final List<BukkitTask> tasks = new ArrayList<>();
    private final List<String> commands = new ArrayList<>();
    private final List<String> subs = new ArrayList<>();
    private final List<String> givers = new ArrayList<>();

    public final void init(HomebasePlugin hb, Feature feature) { this.hb = hb; this.feature = feature; }
    public final Feature feature() { return feature; }

    public final void start() {
        Bukkit.getPluginManager().registerEvents(this, hb);
        onStart();
    }

    public final void stop() {
        HandlerList.unregisterAll(this);
        for (BukkitTask t : tasks) t.cancel();
        tasks.clear();
        for (String c : commands) hb.commands.unregister(c);
        commands.clear();
        for (String s : subs) hb.commands.unregisterSub(s);
        subs.clear();
        for (String g : givers) hb.givers.remove(g);
        givers.clear();
        onStop();
    }

    protected void onStart() {}
    protected void onStop() {}

    protected final void every(long periodTicks, Runnable r) {
        tasks.add(Bukkit.getScheduler().runTaskTimer(hb, r, periodTicks, periodTicks));
    }
    protected final void later(long ticks, Runnable r) {
        if (tasks.size() > 256) tasks.removeIf(t -> t.isCancelled() || !Bukkit.getScheduler().isQueued(t.getTaskId()) && !Bukkit.getScheduler().isCurrentlyRunning(t.getTaskId()));
        tasks.add(Bukkit.getScheduler().runTaskLater(hb, r, ticks));
    }

    /** Registers a handler for a plugin.yml command while this module is on. perm null = everyone. */
    protected final void command(String name, String perm, Commands.Handler h) { hb.commands.register(name, perm, h); commands.add(name); }
    /** Registers "/homebase name ..." (admin) while this module is on. */
    protected final void sub(String name, Commands.Handler h) { hb.commands.registerSub(name, h); subs.add(name); }

    /** Adds an item to "/homebase give" while this module is on. */
    protected final void giver(String name, java.util.function.Supplier<org.bukkit.inventory.ItemStack> s) { hb.givers.put(name, s); givers.add(name); }

    protected final int i(String key) { return hb.settings.i(feature, key); }
    protected final boolean b(String key) { return hb.settings.b(feature, key); }
    protected final String s(String key) { return hb.settings.s(feature, key); }
    protected final Set<Material> mats(String key) { return Parse.materials(s(key)); }
    protected final Map<String, Integer> pairs(String key) { return Parse.pairs(s(key)); }
    protected final boolean exempt(CommandSender p) { return p.hasPermission("homebase.exempt"); }
}
