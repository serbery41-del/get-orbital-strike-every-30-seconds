package dev.arena.stasis;

import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Locale;

public final class StasisPlugin extends JavaPlugin {
    private Game game;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        game = new Game(this, readSettings(), readKits());
        getServer().getPluginManager().registerEvents(new GameListener(this), this);
        PluginCommand command = getCommand("stasis");
        if (command == null) throw new IllegalStateException("stasis command missing from plugin.yml");
        StasisCommand handler = new StasisCommand(this);
        command.setExecutor(handler);
        command.setTabCompleter(handler);
        game.recover();
        getLogger().info("STASIS_READY border=" + game.settings().borderSize() + " deathMode=" + game.settings().deathMode());
    }

    @Override
    public void onDisable() {
        if (game != null) game.shutdown();
    }

    Game game() {
        return game;
    }

    void reload() {
        reloadConfig();
        game.reconfigure(readSettings(), readKits());
    }

    Game.Settings readSettings() {
        FileConfiguration c = getConfig();
        int size = c.getInt("border-size", 400);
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
        return new Game.Settings(size, margin, Math.max(0, c.getDouble("player-spacing", 40)),
                Math.max(6, c.getDouble("chamber-spacing", 24)), mode, c.getBoolean("protect-chambers", true),
                Math.max(0, c.getDouble("pull-damage", 0)));
    }

    Kits readKits() {
        FileConfiguration c = getConfig();
        return new Kits(Kits.parsePool("extra-items", c.getStringList("extra-items"), getLogger()),
                Kits.parsePool("random-items", c.getStringList("random-items"), getLogger()),
                c.getInt("random-count", 5));
    }
}
