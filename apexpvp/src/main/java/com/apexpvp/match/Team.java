package com.apexpvp.match;

import java.util.ArrayList;
import java.util.List;

/** A side in a match. 1v1 has two teams of one; FFA has one team per player. */
public final class Team {
    public final int index;
    public final List<Participant> members = new ArrayList<>();
    public int roundWins;

    public Team(int index) { this.index = index; }

    public boolean anyAlive() {
        for (Participant p : members) if (p.alive && !p.left) return true;
        return false;
    }

    public boolean anyConnected() {
        for (Participant p : members) if (!p.left) return true;
        return false;
    }

    public String names() {
        StringBuilder sb = new StringBuilder();
        for (Participant p : members) { if (sb.length() > 0) sb.append(", "); sb.append(p.name); }
        return sb.toString();
    }

    public double health() {
        double h = 0;
        for (Participant p : members) if (p.alive && !p.left) h += p.lastHealth;
        return h;
    }
}
