package dev.arena.homebase.bots;

import java.util.*;
import org.bukkit.Location;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;

/** State for one bot. The body is a vanilla Mannequin (player-model entity); the AI lives in BotService. */
public final class Bot {
    public enum Arch { STACKED, ARCHER, MACE, SPEAR, SLAYER, NULL, TRADER, CLOWN }
    public enum Tier {
        EASY(0.6, 0.22, 22, 0.10), NORMAL(0.85, 0.27, 14, 0.04), HARD(1.0, 0.31, 11, 0.0);
        public final double damage, speed, aimError; public final int attackCd;
        Tier(double damage, double speed, int attackCd, double aimError) { this.damage = damage; this.speed = speed; this.attackCd = attackCd; this.aimError = aimError; }
    }

    public final Mannequin body;
    public final Arch arch;
    public final Tier tier;
    public final String team;
    public UUID owner;
    public LivingEntity target;
    /** Who attacked this bot (or its owner) first: fought even if the clown rule would spare them. */
    public UUID provoker;
    public Location walkTo;
    public boolean follow, stay;
    /** Guards (Null from a Totem of Null) only fight whoever hurts their owner or whoever the owner hits. */
    public boolean guard;
    public int age, attackCd, abilityCd, strafeDir = 1, strafeTimer, blockTicks, shieldOff, totems, gappleCd, drawTicks, lunge, critWait, critWindow;
    public boolean smashing, lungeHit;
    /** Clown cobweb and lava: ticks until the next one, and how many were used. */
    public int utilityCd, utilities;
    /** Null potion support and idle wandering when far from the leader. */
    public int potionCd, wanderTicks, sneakTicks;
    public Location wanderTo;
    public float wanderYaw;
    public long expiresAt;
    /** Set when this bot fights like a particular player. */
    public Mimic mimic;
    /** A training dummy: stands still, can't die and reports the damage it takes. */
    public boolean dummy;
    /** Who a training dummy belongs to (dummies have no owner, so nothing treats them as a follower). */
    public java.util.UUID mimicOwner;
    /** Where to stand while following, {sideways, forwards} of the owner; null means just stay close. */
    public double[] slot;

    Bot(Mannequin body, Arch arch, Tier tier, String team, UUID owner) {
        this.body = body; this.arch = arch; this.tier = tier; this.team = team; this.owner = owner;
        this.totems = arch == Arch.STACKED ? (tier == Tier.HARD ? 3 : tier == Tier.NORMAL ? 2 : 1) : arch == Arch.CLOWN ? 1 : 0;
    }

    public boolean hasShield() { return tier != Tier.EASY && (arch == Arch.MACE || arch == Arch.SPEAR || arch == Arch.STACKED || arch == Arch.CLOWN); }
    public boolean blocking() { return blockTicks > 0 && shieldOff <= 0; }
}
