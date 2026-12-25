package com.apexpvp.util;

import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

/**
 * Runs tick-sliced work (arena resets, schematic pastes) on the main thread. Each job does a bounded amount of work
 * per tick; the runner also stops early if this tick has already spent its time budget.
 */
public final class TickJobs implements Runnable {
    public interface Job {
        /** Do at most one tick's worth of work. Return true when finished. */
        boolean step();
        default void done() {}
        default void cancelled() {}
        String describe();
    }

    private final Plugin plugin;
    private final List<Job> jobs = new ArrayList<>();
    private final long tickBudgetNanos;
    private BukkitTask task;

    public TickJobs(Plugin plugin, long tickBudgetMillis) {
        this.plugin = plugin;
        this.tickBudgetNanos = tickBudgetMillis * 1_000_000L;
    }

    public void start() { if (task == null) task = plugin.getServer().getScheduler().runTaskTimer(plugin, this, 1L, 1L); }

    public void add(Job job) { jobs.add(job); if (task == null) start(); }

    public int size() { return jobs.size(); }

    public List<String> describe() {
        List<String> out = new ArrayList<>();
        for (Job j : jobs) out.add(j.describe());
        return out;
    }

    @Override
    public void run() {
        if (jobs.isEmpty()) return;
        long start = System.nanoTime();
        for (int i = 0; i < jobs.size(); i++) {
            Job j = jobs.get(i);
            boolean finished;
            try {
                finished = j.step();
            } catch (RuntimeException e) {
                plugin.getLogger().log(Level.SEVERE, "Tick job failed: " + j.describe(), e);
                jobs.remove(i--);
                j.cancelled();
                continue;
            }
            if (finished) {
                jobs.remove(i--);
                try { j.done(); } catch (RuntimeException e) { plugin.getLogger().log(Level.SEVERE, "Tick job callback failed: " + j.describe(), e); }
            }
            if (System.nanoTime() - start > tickBudgetNanos) break;
        }
        if (jobs.isEmpty() && task != null) { task.cancel(); task = null; }
    }

    public void shutdown() {
        if (task != null) task.cancel();
        task = null;
        for (Job j : jobs) { try { j.cancelled(); } catch (RuntimeException ignored) { /* shutting down */ } }
        jobs.clear();
    }
}
