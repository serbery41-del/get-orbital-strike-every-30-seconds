package dev.arena.homebase.bots;

import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;

/**
 * NULL names in the three styles the Unstable Universe wiki describes: soldiers are scrambled letters and numbers,
 * generals mix underscores with them (like _x_6_00), commanders are mostly underscores (like ____X____).
 * Every name is a legal player name (3-16 of A-Z, a-z, 0-9, _), so VexBot can use it too.
 */
public final class Names {
    private Names() {}
    private static final String ALNUM = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
    private static final String[] CLOWN_COMMANDERS = {"4Blaze", "EmberRat", "TorrinTheTitan"};

    public static String nullName() { return nullName(ThreadLocalRandom.current()); }
    public static String nullName(Random r) {
        int rank = r.nextInt(10);
        StringBuilder s = new StringBuilder();
        if (rank < 5) {
            for (int n = 8 + r.nextInt(7); n > 0; n--) s.append(any(r));
        } else if (rank < 8) {
            s.append('_');
            for (int n = 8 + r.nextInt(6); n > 0; n--) s.append(r.nextInt(9) < 5 ? '_' : any(r));
            s.setCharAt(1 + r.nextInt(s.length() - 1), any(r));
        } else {
            s.append("_".repeat(3 + r.nextInt(3))).append(any(r));
            if (r.nextInt(4) == 0) s.append(any(r));
            s.append("_".repeat(3 + r.nextInt(3)));
        }
        return s.toString();
    }
    private static char any(Random r) { return ALNUM.charAt(r.nextInt(ALNUM.length())); }

    public static String clownCommander() { return CLOWN_COMMANDERS[ThreadLocalRandom.current().nextInt(CLOWN_COMMANDERS.length)]; }
}
