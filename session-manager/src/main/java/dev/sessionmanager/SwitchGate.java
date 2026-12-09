package dev.sessionmanager;

import java.util.concurrent.atomic.AtomicInteger;

/** Reject results from requests invalidated by a later edit, close, or switch. */
public final class SwitchGate {
    private final AtomicInteger revision = new AtomicInteger();
    public int begin() { return revision.incrementAndGet(); }
    public int snapshot() { return revision.get(); }
    public void invalidate() { revision.incrementAndGet(); }
    public boolean isCurrent(int ticket) { return revision.get() == ticket; }
}
