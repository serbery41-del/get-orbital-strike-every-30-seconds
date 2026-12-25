package dev.arena.homebase.modes;

import dev.arena.homebase.core.Bans;
import dev.arena.homebase.core.Mod;
import org.bukkit.Material;
import java.util.*;
import java.util.UUID;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffectType;

/** An SMP mode. The Resolver combines every running mode's contributions so stacked modes don't multiply out of control. */
public abstract class Mode extends Mod implements Bans.Source {
    public interface Effects { void want(PotionEffectType type, int amplifier); }

    /** Multiplicative damage contribution for hits dealt by this player (1.0 = none). */
    public double damage(Player attacker) { return 1.0; }
    /** Effects this mode wants on the player right now (refreshed every second). */
    public void effects(Player p, Effects sink) {}
    /** Extra max health in half-hearts (can be negative). */
    public double health(Player p) { return 0; }
    /** True if this mode owns the base heart count (Lifesteal). */
    public boolean ownsHealth() { return false; }
    /** Rough "how far ahead" score used by the snowball guard. */
    public double power(Player p) { return 0; }
    /** PvP kill rewards/penalties; rewarded=false when the snowball guard suppressed rewards. */
    public void kill(Player killer, Player victim, boolean rewarded) {}
    /** Any death (killer may be null). Called after kill(). */
    public void death(Player victim, Player killer) {}
    /** Short tag shown after the name in tab, or null. */
    public String suffix(Player p) { return null; }
    /** Player-facing state lines for Look up. */
    public List<String> state(Player p) { return List.of(); }
    /** Player-facing one-paragraph explanation for /kit rules. */
    public abstract String rules();
    /** Called once for brand-new players. */
    public void starter(Player p) {}

    /** Items banned while this mode is on (the "bans" setting). Shown on the player Bans page. */
    @Override public Map<Material, String> bans() {
        Map<Material, String> m = new EnumMap<>(Material.class);
        for (Material x : mats("bans")) m.put(x, "Banned in " + feature().name);
        return m;
    }

    /** Persistent per-player number stored under players.<uuid>.<mode>.<key>. */
    protected final int pint(Player p, String key, int def) { return hb.store.getInt(hb.store.p(p.getUniqueId(), feature().id + "." + key), def); }
    protected final void pset(Player p, String key, Object v) { hb.store.set(hb.store.p(p.getUniqueId(), feature().id + "." + key), v); }
    protected final String pstr(Player p, String key) { return hb.store.getString(hb.store.p(p.getUniqueId(), feature().id + "." + key)); }

    /** Victims of a kill the snowball guard blocked: they don't lose anything either (no farming alts for hearts). */
    protected final Set<UUID> spared = new HashSet<>();
    protected final boolean wasSpared(Player v) { return spared.remove(v.getUniqueId()); }

    private final Map<String, Long> cooldowns = new HashMap<>();
    /** Returns remaining seconds if on cooldown, otherwise starts the cooldown and returns 0. */
    protected final long cooldown(Player p, String what, int seconds) {
        String k = p.getUniqueId() + ":" + what;
        long now = System.currentTimeMillis(), until = cooldowns.getOrDefault(k, 0L);
        if (until > now) return (until - now + 999) / 1000;
        cooldowns.put(k, now + seconds * 1000L);
        return 0;
    }
    protected final long cooldownLeft(Player p, String what) {
        long left = cooldowns.getOrDefault(p.getUniqueId() + ":" + what, 0L) - System.currentTimeMillis();
        return left > 0 ? (left + 999) / 1000 : 0;
    }
}
