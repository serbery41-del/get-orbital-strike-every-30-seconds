package com.nullarena;

import java.security.SecureRandom;

/** NULL-inspired Minecraft usernames. Identity is always verified independently of the name. */
final class GuardNames {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String ALPHANUMERIC = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
    private static final String LETTERS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz";
    private GuardNames() { }

    private static String random(String alphabet, int size) {
        StringBuilder text = new StringBuilder(size);
        for (int i = 0; i < size; i++) text.append(alphabet.charAt(RANDOM.nextInt(alphabet.length())));
        return text.toString();
    }

    static String candidate(NullEquipment.Rank rank, int attempt) {
        if (rank == NullEquipment.Rank.COMMANDER) {
            if (attempt == 0) return "_________";
            if (attempt <= 4) return "____" + "ZYXW".charAt(attempt - 1) + "____";
        }
        if (rank == NullEquipment.Rank.GENERAL && attempt < 4) {
            return "____" + "DCBA".charAt(attempt) + "____";
        }
        int style = RANDOM.nextInt(4);
        if (style == 0) {
            return "_" + random(LETTERS, 1) + "_" + RANDOM.nextInt(10)
                + "_" + RANDOM.nextInt(10) + RANDOM.nextInt(10) + "_" + random(ALPHANUMERIC, 4);
        }
        if (style == 1) {
            return "__" + random(LETTERS, 1) + "_" + RANDOM.nextInt(10)
                + random(LETTERS, 2) + "_" + random(LETTERS, 1) + "_";
        }
        if (style == 2) return random(ALPHANUMERIC, 10);
        return random(ALPHANUMERIC, 12);
    }

    static boolean validJournalName(String name) {
        return name.matches("(?:NG[0-9a-f]{12}|NULL_[CGS]_[0-9a-f]{8}|_{9}|_{4}[A-DW-Z]_{4}"
            + "|_[A-Za-z]_[0-9]_[0-9]{2}_[A-Za-z0-9]{4}|__[A-Za-z]_[0-9][A-Za-z]{2}_[A-Za-z]_"
            + "|[A-Za-z0-9]{10,15})");
    }
}
