package dev.arena.homebase.bots;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;

/**
 * NULL names in the three styles the Unstable Universe wiki describes: soldiers are scrambled letters and numbers,
 * generals mix underscores with them (like _x_6_00), commanders are mostly underscores (like ____X____).
 * Clown soldiers use normal Minecraft-style player names (optionally overridden by plugins/Homebase/clown_names.txt
 * or a VexBot name list loaded at runtime). Every name is a legal player name (3-16 of A-Z, a-z, 0-9, _).
 */
public final class Names {
    private Names() {}
    private static final String ALNUM = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
    private static final String[] CLOWN_COMMANDERS = {"4Blaze", "EmberRat", "TorrinTheTitan"};
    private static final String[] DEFAULT_NORMAL_NAMES = {
        "Kaelen", "Milo_V", "TobyPlays", "AsherMC", "Rylan_", "NikoByte", "Jaxon77", "CallumB",
        "EzraCraft", "Finnley", "GraysonP", "HudsonW", "Isaac_K", "JulianR", "Kieran_", "LandonM",
        "MasonT", "NolanS", "Owen_G", "ParkerD", "Quinn_H", "RowanJ", "SawyerL", "Theo_N",
        "WyattC", "ZanderF", "Bram_12", "CalebR", "DeclanV", "Eliot_B", "FelixK", "GavinM",
        "Henry_W", "IvanS", "Jonah_P", "Kai_24", "LucasD", "MateoG", "Noah_T", "OliverH",
        "PeytonJ", "Reid_L", "Sam_99", "TristanC", "VictorF", "WestonB", "XanderR", "YusufK",
        "AdrianM", "Blake_W", "CarterS", "DylanP", "Ethan_T", "GrantD", "HayesG", "Jude_H",
        "KobeJ", "Levi_L", "MicahC", "NashF", "OrionB", "PrestonR", "RomanK", "Seth_M",
        "TylerW", "VanceS", "WesleyP", "Zane_T", "ArloD", "BennettG", "CorbinH", "DanteJ",
        "EmmettL", "FordC", "GriffinF", "HoldenB", "JasperR", "KnoxK", "Liam_M", "MilesW",
        "NicoS", "OttoP", "PierceT", "QuincyD", "RyderG", "SilasH", "TateJ", "UrielL",
        "VaughnC", "WadeF", "XavierB", "ZekeR", "AldenK", "BradyM", "Cole_W", "DevonS",
        "EliasP", "FosterT", "GageD", "HunterG", "JaceH", "KellanJ", "Leo_L", "MarcusC"
    };
    private static volatile String[] customPool = new String[0];

    /** Loads optional custom player names (one legal MC username per line) from disk. */
    public static int loadCustomPool(File file) {
        if (file == null || !file.isFile()) return 0;
        try {
            List<String> loaded = new ArrayList<>();
            for (String raw : Files.readAllLines(file.toPath(), StandardCharsets.UTF_8)) {
                String line = raw.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                String clean = line.replaceAll("[^A-Za-z0-9_]", "");
                if (clean.length() >= 3 && clean.length() <= 16) loaded.add(clean);
            }
            if (!loaded.isEmpty()) customPool = loaded.toArray(new String[0]);
            return loaded.size();
        } catch (Exception ignored) {
            return 0;
        }
    }

    /** Sets an external name pool (for example, loaded dynamically when VexBot is installed). */
    public static void setCustomPool(List<String> names) {
        if (names == null || names.isEmpty()) return;
        List<String> valid = new ArrayList<>();
        for (String raw : names) {
            if (raw == null) continue;
            String clean = raw.replaceAll("[^A-Za-z0-9_]", "");
            if (clean.length() >= 3 && clean.length() <= 16) valid.add(clean);
        }
        if (!valid.isEmpty()) customPool = valid.toArray(new String[0]);
    }

    public static String normalName() { return normalName(-1); }
    public static String normalName(int index) {
        String[] pool = customPool.length > 0 ? customPool : DEFAULT_NORMAL_NAMES;
        if (index >= 0) return pool[Math.floorMod(index, pool.length)];
        return pool[ThreadLocalRandom.current().nextInt(pool.length)];
    }

    public static String clownSoldier(int index) {
        return index == 0 ? clownCommander() : normalName(index - 1);
    }

    public enum NullRank { SOLDIER, GENERAL, COMMANDER }

    /**
     * Classifies a Null name into its lore/kit rank:
     * - COMMANDER: all/mostly underscores (like "________", "____X____", "null_________")
     * - GENERAL: contains at least one underscore (like "_x_6_00")
     * - SOLDIER: scrambled letters/numbers with no underscores (like "a7K2m9Xp")
     */
    public static NullRank nullRank(String name) {
        if (name == null || name.isEmpty()) return NullRank.SOLDIER;
        int underscores = 0;
        for (int i = 0; i < name.length(); i++) if (name.charAt(i) == '_') underscores++;
        if (underscores == 0) return NullRank.SOLDIER;
        if (underscores >= 4 && underscores * 10 >= name.length() * 6) return NullRank.COMMANDER;
        return NullRank.GENERAL;
    }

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
