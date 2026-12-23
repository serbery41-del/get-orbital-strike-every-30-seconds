package dev.arena.homebase.fabric;

import java.util.*;

/** Run-later tasks on the server thread. */
final class Scheduler {
    private record Task(long at, long order, Runnable run) {}
    private final PriorityQueue<Task> queue = new PriorityQueue<>(Comparator.<Task>comparingLong(Task::at).thenComparingLong(Task::order));
    private long now, order;

    void later(long ticks, Runnable run) { queue.add(new Task(now + Math.max(1, ticks), order++, run)); }

    void tick() {
        now++;
        while (!queue.isEmpty() && queue.peek().at <= now) {
            Runnable r = queue.poll().run;
            try { r.run(); }
            catch (Exception e) { HomebaseFabric.LOG.warn("Scheduled task failed", e); }
        }
    }

    void clear() { queue.clear(); }
}
