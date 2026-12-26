package net.donutsmp.core.config;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import org.bukkit.configuration.file.FileConfiguration;

/** Typed view over config.yml. Rebuilt on reload; services always read through {@code plugin.cfg()}. */
public final class CoreConfig {
    public final String dbType;
    public final String dbHost;
    public final int dbPort;
    public final String dbName;
    public final String dbUser;
    public final String dbPass;
    public final int dbPoolSize;

    public final boolean redisEnabled;
    public final String redisHost;
    public final int redisPort;
    public final String redisPass;

    public final long startingBalanceCents;
    public final int payConfirmPercent;

    public final long shardIntervalSeconds;
    public final long shardAfkSeconds;
    public final long duelWinShardBonus;
    public final int streakThreshold;
    public final long streakBonusShards;

    public final double shopSellMultiplier;
    public final long sellAllConfirmThresholdCents;
    public final double ahFeePercent;
    public final double ahMinIncrementPercent;
    public final int orderDays;

    public final int combatTagSeconds;
    public final Set<String> blockedCommands;

    public final int homesDefaultLimit;
    public final int rtpMinRadius;
    public final int rtpMaxRadius;
    public final int duelDefaultElo;
    public final int duelKFactor;
    public final int teamMaxMembers;
    public final double teamSellBonusPercent;

    private CoreConfig(FileConfiguration c) {
        dbType = c.getString("database.type", "sqlite").toLowerCase(Locale.ROOT);
        dbHost = c.getString("database.host", "localhost");
        dbPort = c.getInt("database.port", 3306);
        dbName = c.getString("database.name", "donutsmp");
        dbUser = c.getString("database.username", "donutsmp");
        dbPass = c.getString("database.password", "");
        dbPoolSize = Math.max(1, c.getInt("database.pool-size", 10));

        redisEnabled = c.getBoolean("redis.enabled", false);
        redisHost = c.getString("redis.host", "localhost");
        redisPort = c.getInt("redis.port", 6379);
        redisPass = c.getString("redis.password", "");

        startingBalanceCents = Messages.dollarsToCents(c.getDouble("economy.starting-balance", 100.0));
        payConfirmPercent = c.getInt("economy.pay-confirm-percent", 25);

        shardIntervalSeconds = Math.max(1, c.getLong("shards.interval-seconds", 600));
        shardAfkSeconds = Math.max(1, c.getLong("shards.afk-seconds", 180));
        duelWinShardBonus = Math.max(0, c.getLong("shards.duel-win-bonus", 1));
        streakThreshold = Math.max(1, c.getInt("shards.killstreak-threshold", 5));
        streakBonusShards = Math.max(0, c.getLong("shards.killstreak-bonus", 1));

        shopSellMultiplier = c.getDouble("shop.sell-multiplier", 1.0);
        double thresholdDollars = c.getDouble("shop.sellall-confirm-threshold", 0);
        sellAllConfirmThresholdCents = thresholdDollars > 0 ? Messages.dollarsToCents(thresholdDollars) : 0;
        ahFeePercent = c.getDouble("auction-house.fee-percent", 2.0);
        ahMinIncrementPercent = c.getDouble("auction-house.min-increment-percent", 5.0);
        orderDays = Math.max(1, c.getInt("orders.default-days", 7));

        combatTagSeconds = Math.max(1, c.getInt("combat.tag-seconds", 15));
        blockedCommands = new LinkedHashSet<>();
        for (String s : c.getStringList("combat.blocked-commands")) blockedCommands.add(s.toLowerCase(Locale.ROOT).replace("/", ""));

        homesDefaultLimit = Math.max(0, c.getInt("homes.default-limit", 3));
        rtpMinRadius = Math.max(100, c.getInt("rtp.min-radius", 1000));
        rtpMaxRadius = Math.max(rtpMinRadius, c.getInt("rtp.max-radius", 10000));
        duelDefaultElo = c.getInt("duels.default-elo", 1000);
        duelKFactor = Math.max(1, c.getInt("duels.k-factor", 32));
        teamMaxMembers = Math.max(1, c.getInt("teams.max-members", 8));
        teamSellBonusPercent = c.getDouble("teams.member-sell-bonus-percent", 2.0);
    }

    public static CoreConfig load(FileConfiguration c) {
        return new CoreConfig(c);
    }

    public boolean isSqlite() { return dbType.equals("sqlite"); }
    public boolean isPostgres() { return dbType.equals("postgresql"); }
    public boolean isMysql() { return dbType.equals("mysql"); }
}
