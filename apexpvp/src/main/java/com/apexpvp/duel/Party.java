package com.apexpvp.duel;

import java.util.*;

/** A group of players led by one of them. Pending invites expire after {@code party.invite-seconds}. */
public final class Party {
    private static int nextId = 1;
    public final int id = nextId++;
    private UUID leader;
    private final LinkedHashSet<UUID> members = new LinkedHashSet<>();
    private final Map<UUID, Long> invites = new HashMap<>();
    public boolean open;

    public Party(UUID leader) {
        this.leader = leader;
        members.add(leader);
    }

    public UUID leader() { return leader; }
    public void leader(UUID u) { if (members.contains(u)) leader = u; }
    public boolean isLeader(UUID u) { return leader.equals(u); }
    public Set<UUID> members() { return Collections.unmodifiableSet(members); }
    public int size() { return members.size(); }
    public boolean contains(UUID u) { return members.contains(u); }
    public void add(UUID u) { members.add(u); invites.remove(u); }

    /** Removes a member; returns true if the party should be disbanded (it became empty). */
    public boolean remove(UUID u) {
        members.remove(u);
        if (members.isEmpty()) return true;
        if (leader.equals(u)) leader = members.iterator().next();
        return false;
    }

    public void invite(UUID u, long expiresAt) { invites.put(u, expiresAt); }
    public boolean invited(UUID u) {
        Long t = invites.get(u);
        if (t == null) return false;
        if (t < System.currentTimeMillis()) { invites.remove(u); return false; }
        return true;
    }
    public void uninvite(UUID u) { invites.remove(u); }
    public void purgeInvites() { long now = System.currentTimeMillis(); invites.values().removeIf(t -> t < now); }
}
