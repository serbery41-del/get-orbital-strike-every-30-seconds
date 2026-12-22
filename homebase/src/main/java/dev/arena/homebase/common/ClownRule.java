package dev.arena.homebase.common;

/** Who the clown army leaves alone: anyone invisible, or anyone dressed in the clown trims. Shared by both editions. */
public final class ClownRule {
    private ClownRule() {}
    /** One armour piece counts when its trim is redstone with the Flow or Silence pattern (the clownsoldier kit and the clown bots). */
    public static boolean piece(boolean redstone, boolean flow, boolean silence) { return redstone && (flow || silence); }
    /** All four armour pieces must carry the clown trim; anything less is not a clown. */
    public static boolean spares(boolean invisible, int clownPieces) { return invisible || clownPieces >= 4; }
}
