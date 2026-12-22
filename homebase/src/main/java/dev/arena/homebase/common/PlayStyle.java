package dev.arena.homebase.common;

import java.util.*;

/** How somebody fights, boiled down to habits a bot can repeat. Plain Java so it can be unit tested. */
public final class PlayStyle {
    private PlayStyle() {}

    /**
     * reach: how far away they usually land hits. attackTicks: ticks between swings. critRate/sprintRate: share of
     * hits. preferred: usual distance to the opponent. strafe: share of time moving sideways; strafeSwitch: ticks
     * before changing side. jumpRate: jumps per second. blockRate: share of time behind the shield. healAt: health at
     * which they eat. pearlAt: distance they pearl from (0 = never). windRate: wind charges per minute.
     */
    public record Profile(double reach, int attackTicks, double critRate, double sprintRate, double preferred, double strafe,
                          int strafeSwitch, double jumpRate, double blockRate, double healAt, double pearlAt, double windRate,
                          String weapon, int hits) {
        public static Profile normal() { return new Profile(3.0, 12, 0.25, 0.5, 2.8, 0.4, 14, 0.2, 0.05, 10, 0, 0, "", 0); }

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("reach", reach); m.put("attack_ticks", attackTicks); m.put("crit", critRate); m.put("sprint", sprintRate);
            m.put("preferred", preferred); m.put("strafe", strafe); m.put("strafe_switch", strafeSwitch); m.put("jump", jumpRate);
            m.put("block", blockRate); m.put("heal_at", healAt); m.put("pearl_at", pearlAt); m.put("wind", windRate);
            m.put("weapon", weapon); m.put("hits", hits);
            return m;
        }
        public static Profile fromMap(Map<String, ?> m) {
            Profile d = normal();
            return new Profile(num(m, "reach", d.reach), (int) num(m, "attack_ticks", d.attackTicks), num(m, "crit", d.critRate),
                num(m, "sprint", d.sprintRate), num(m, "preferred", d.preferred), num(m, "strafe", d.strafe),
                (int) num(m, "strafe_switch", d.strafeSwitch), num(m, "jump", d.jumpRate), num(m, "block", d.blockRate),
                num(m, "heal_at", d.healAt), num(m, "pearl_at", d.pearlAt), num(m, "wind", d.windRate),
                m.get("weapon") == null ? "" : m.get("weapon").toString(), (int) num(m, "hits", 0));
        }
        private static double num(Map<String, ?> m, String k, double fallback) {
            return m.get(k) instanceof Number n ? n.doubleValue() : fallback;
        }

        /** Short lines a player can read. */
        public List<String> describe() {
            return List.of(
                String.format(Locale.ROOT, "%d hits seen, one every %.2fs, from %.1f blocks", hits, attackTicks / 20.0, reach),
                String.format(Locale.ROOT, "Crits %.0f%% · sprint hits %.0f%% · strafing %.0f%% of the time", critRate * 100, sprintRate * 100, strafe * 100),
                String.format(Locale.ROOT, "Jumps %.1f/s · shield up %.0f%% · keeps %.1f blocks away", jumpRate, blockRate * 100, preferred),
                String.format(Locale.ROOT, "Eats at %.0f health%s", healAt, pearlAt > 0 ? String.format(Locale.ROOT, " · pearls from %.0f blocks", pearlAt) : ""));
        }
    }

    /** Collects what happens while somebody shows how they fight. Times are in ticks. */
    public static final class Recorder {
        private final List<Double> reaches = new ArrayList<>(), distances = new ArrayList<>(), heals = new ArrayList<>(), pearls = new ArrayList<>();
        private final List<Integer> gaps = new ArrayList<>(), switches = new ArrayList<>();
        private final Map<String, Integer> weapons = new HashMap<>();
        private long lastHit = -1000, lastSwitch = -1;
        private int hits, crits, sprints, ticks, fighting, strafing, jumps, blocking, winds, side;

        public int hits() { return hits; }

        public void hit(long tick, double distance, boolean crit, boolean sprint, String weapon) {
            // A sweep hits several things in one tick; that is one swing.
            if (tick == lastHit) return;
            hits++;
            reaches.add(distance);
            if (tick - lastHit < 40) gaps.add((int) (tick - lastHit));
            lastHit = tick;
            if (crit) crits++;
            if (sprint) sprints++;
            if (weapon != null && !weapon.isEmpty()) weapons.merge(weapon, 1, Integer::sum);
        }

        /** One tick. distance is to the opponent (negative if none); lateral is sideways movement in blocks. */
        public void tick(long tick, double distance, double lateral, boolean jumped, boolean shield) {
            ticks++;
            if (distance < 0) return;
            fighting++;
            distances.add(distance);
            if (jumped) jumps++;
            if (shield) blocking++;
            if (Math.abs(lateral) > 0.04) {
                strafing++;
                int now = lateral > 0 ? 1 : -1;
                if (side != 0 && now != side && lastSwitch >= 0) switches.add((int) Math.min(100, tick - lastSwitch));
                if (now != side) { side = now; lastSwitch = tick; }
            }
        }

        public void ate(double health) { heals.add(health); }
        public void pearl(double distance) { if (distance > 0) pearls.add(distance); }
        public void wind() { winds++; }

        public Profile profile() {
            Profile d = Profile.normal();
            double f = Math.max(1, fighting);
            return new Profile(
                clamp(percentile(reaches, 0.75, d.reach()), 2, 3.5),
                (int) clamp(median(gaps, d.attackTicks()), 4, 30),
                hits == 0 ? d.critRate() : crits / (double) hits,
                hits == 0 ? d.sprintRate() : sprints / (double) hits,
                clamp(percentile(distances, 0.5, d.preferred()), 1.5, 6),
                fighting < 20 ? d.strafe() : strafing / f,
                (int) clamp(median(switches, d.strafeSwitch()), 4, 60),
                fighting < 20 ? d.jumpRate() : clamp(jumps * 20 / f, 0, 2),
                fighting < 20 ? d.blockRate() : blocking / f,
                clamp(percentile(heals, 0.5, d.healAt()), 4, 18),
                percentile(pearls, 0.5, 0),
                ticks < 20 ? 0 : winds * 1200.0 / ticks,
                weapons.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(""),
                hits);
        }

        private static double median(List<Integer> l, double fallback) {
            return percentile(l.stream().map(Integer::doubleValue).toList(), 0.5, fallback);
        }
        private static double percentile(List<Double> l, double q, double fallback) {
            if (l.isEmpty()) return fallback;
            List<Double> s = new ArrayList<>(l);
            Collections.sort(s);
            return s.get((int) Math.round(q * (s.size() - 1)));
        }
        private static double clamp(double v, double min, double max) { return Math.max(min, Math.min(max, v)); }
    }

    /** Where bot n of count stands around its owner: {sideways, forwards} in blocks, relative to where they look. */
    public static double[] formation(String shape, int n, int count) {
        return switch (shape) {
            case "line" -> new double[]{(n - (count - 1) / 2.0) * 2, -2};
            case "wall" -> new double[]{(n - (count - 1) / 2.0) * 1.2, 2.5};
            case "wedge" -> new double[]{(n % 2 == 0 ? 1 : -1) * ((n + 1) / 2) * 1.6, 2.5 - ((n + 1) / 2) * 1.6};
            default -> new double[]{Math.sin(n * Math.PI * 2 / Math.max(1, count)) * 3, Math.cos(n * Math.PI * 2 / Math.max(1, count)) * 3};
        };
    }
}
