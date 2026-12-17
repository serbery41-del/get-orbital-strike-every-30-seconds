package dev.arena.stasis;

import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Locale;

public final class StasisPlugin extends JavaPlugin {
    private Game game;
    private Rewards rewards;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        rewards = new Rewards(this);
        rewards.setPool(readRewardPool());
        rewards.load();
        game = new Game(this, readSettings(), readKits());
        getServer().getPluginManager().registerEvents(new GameListener(this), this);
        PluginCommand command = getCommand("stasis");
        if (command == null) throw new IllegalStateException("stasis command missing from plugin.yml");
        StasisCommand handler = new StasisCommand(this);
        command.setExecutor(handler);
        command.setTabCompleter(handler);
        game.recover();
        getLogger().info("STASIS_READY border=" + game.settings().borderSize() + " deathMode=" + game.settings().deathMode()
                + " randomCount=" + getConfig().getInt("random-count", 12) + " rewards=" + rewards.poolSize()
                + " shrinkDelay=" + game.settings().shrinkDelaySeconds() + "s");
    }

    @Override
    public void onDisable() {
        if (game != null) game.shutdown();
        if (rewards != null) rewards.save();
    }

    Game game() {
        return game;
    }

    Rewards rewards() {
        return rewards;
    }

    void reload() {
        reloadConfig();
        game.reconfigure(readSettings(), readKits());
        rewards.setPool(readRewardPool());
    }

    Game.Settings readSettings() {
        FileConfiguration c = getConfig();
        int size = c.getInt("border-size", 700);
        if (size < 32) {
            getLogger().warning("border-size " + size + " is too small; using 32");
            size = 32;
        }
        if (size > 10000) {
            getLogger().warning("border-size " + size + " is too big; using 10000");
            size = 10000;
        }
        if (size % 2 != 0) size++;
        int margin = Math.max(0, Math.min(c.getInt("edge-margin", 12), size / 2 - 8));
        Game.DeathMode mode;
        try {
            mode = Game.DeathMode.valueOf(c.getString("on-death", "spectate").toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            getLogger().warning("on-death must be 'spectate' or 'respawn'; using spectate");
            mode = Game.DeathMode.SPECTATE;
        }
        int delay = Math.max(0, c.getInt("border-shrink.delay-seconds", 300));
        int finalSize = Math.max(16, Math.min(c.getInt("border-shrink.final-size", 100), size));
        int shrinkSeconds = Math.max(1, c.getInt("border-shrink.shrink-seconds", 300));
        if (!c.getBoolean("border-shrink.enabled", true)) delay = 0;
        return new Game.Settings(size, margin, Math.max(0, c.getDouble("player-spacing", 60)),
                Math.max(6, c.getDouble("chamber-spacing", 30)), mode, c.getBoolean("protect-chambers", true),
                Math.max(0, c.getDouble("pull-damage", 0)), Math.max(0, Math.min(c.getDouble("chamber-owner-distance", 150), size * 0.6)),
                delay, finalSize, shrinkSeconds);
    }

    Kits readKits() {
        FileConfiguration c = getConfig();
        return new Kits(Kits.parsePool("extra-items", c.getStringList("extra-items"), getLogger()),
                Kits.parsePool("random-items", c.getStringList("random-items"), getLogger()),
                c.getInt("random-count", 12),
                new Kits.ArmorRules(c.getInt("armor.min-protection", 2), c.getInt("armor.max-protection", 3),
                        c.getInt("armor.netherite-pieces", 1), c.getDouble("armor.netherite-chance", 0.2)));
    }

    java.util.List<ItemSpec> readRewardPool() {
        java.util.List<ItemSpec> pool = Kits.parsePool("reward-items", getConfig().getStringList("reward-items"), getLogger());
        if (pool.size() < Rewards.CHOICES) getLogger().warning("reward-items has only " + pool.size() + " valid item(s); winners need at least " + Rewards.CHOICES + " to choose from");
        return pool;
    }
}
