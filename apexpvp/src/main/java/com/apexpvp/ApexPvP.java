package com.apexpvp;

import com.apexpvp.arena.ArenaListener;
import com.apexpvp.arena.ArenaManager;
import com.apexpvp.combat.CombatListener;
import com.apexpvp.combat.CombatTracker;
import com.apexpvp.combat.FastCrystalListener;
import com.apexpvp.command.AdminCommand;
import com.apexpvp.command.PlayerCommands;
import com.apexpvp.config.ApexConfig;
import com.apexpvp.config.Messages;
import com.apexpvp.dialog.DialogService;
import com.apexpvp.display.DisplayService;
import com.apexpvp.duel.DuelManager;
import com.apexpvp.duel.PartyManager;
import com.apexpvp.gui.EditorService;
import com.apexpvp.gui.GuiListener;
import com.apexpvp.kit.KitLayoutService;
import com.apexpvp.kit.KitRegistry;
import com.apexpvp.lobby.LobbyListener;
import com.apexpvp.lobby.LobbyManager;
import com.apexpvp.match.MatchManager;
import com.apexpvp.practice.PracticeService;
import com.apexpvp.queue.QueueManager;
import com.apexpvp.rank.RankService;
import com.apexpvp.schematic.SchematicService;
import com.apexpvp.storage.*;
import com.apexpvp.util.TickJobs;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.List;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/** ApexPvP — competitive 1.21.11 PvP practice: kits, ranked/casual queues, duels, parties and scored arenas. */
public final class ApexPvP extends JavaPlugin {
    private static final List<String> RESOURCES = List.of("messages.yml", "kits.yml", "arena-quality.yml", "schematic-sources.yml");
    private static final List<String> PLAYER_COMMANDS = List.of("duel", "accept", "decline", "party", "spectate", "leave", "hub", "profile",
        "leaderboard", "kiteditor", "queue", "ping", "rematch", "inv", "settings", "fastcrystal", "healthindicators", "practice", "map");

    private ApexConfig cfg;
    private final Messages messages = new Messages();
    private StorageProvider storage;
    private TickJobs jobs;
    private KitRegistry kits;
    private KitLayoutService layouts;
    private SchematicService schematics;
    private ArenaManager arenas;
    private ProfileService profiles;
    private RankService ranks;
    private LeaderboardService leaderboards;
    private LobbyManager lobby;
    private EditorService editor;
    private CombatTracker combat;
    private FastCrystalListener fastCrystal;
    private MatchManager matches;
    private QueueManager queues;
    private PartyManager parties;
    private DuelManager duels;
    private DisplayService display;
    private DialogService dialogs;
    private PracticeService practice;
    private boolean ready;

    /**
     * kits.yml is generated content (admin tweaks belong in kit-overrides.yml, applied on top), so a copy left in
     * the data folder by an older jar must not shadow the bundled one — that silently kept ancient kits (e.g. the
     * v1 sword kit with nothing but the sword, and no build rules). Back up the stale file and write the bundled one.
     */
    private void refreshBundledKits() {
        File file = new File(getDataFolder(), "kits.yml");
        try (InputStream in = getResource("kits.yml")) {
            if (in == null) return;
            byte[] bundled = in.readAllBytes();
            if (file.exists() && Arrays.equals(Files.readAllBytes(file.toPath()), bundled)) return;
            if (file.exists()) {
                Files.copy(file.toPath(), new File(getDataFolder(), "kits.yml.bak").toPath(), StandardCopyOption.REPLACE_EXISTING);
                getLogger().warning("Replaced outdated kits.yml with the bundled one (previous copy saved as kits.yml.bak)");
            }
            Files.write(file.toPath(), bundled);
        } catch (IOException e) {
            getLogger().warning("Could not refresh kits.yml: " + e.getMessage());
        }
    }

    @Override
    public void onEnable() {
        saveDefaultConfig();
        for (String r : RESOURCES) if (!new File(getDataFolder(), r).exists()) saveResource(r, false);
        refreshBundledKits();
        cfg = new ApexConfig(getConfig());
        messages.load(this);

        try {
            storage = createStorage();
            storage.init();
        } catch (Exception e) {
            getLogger().log(Level.SEVERE, "Could not open the " + cfg.storageType + " database; ApexPvP is disabled. Check storage settings in config.yml.", e);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        getLogger().info("Storage: " + storage.name());

        jobs = new TickJobs(this, 8);
        jobs.start();
        kits = new KitRegistry(this);
        kits.load();
        layouts = new KitLayoutService(this);
        schematics = new SchematicService(this);
        schematics.load();
        ranks = new RankService(this);
        ranks.reload();
        leaderboards = new LeaderboardService(this);
        profiles = new ProfileService(this);
        lobby = new LobbyManager(this);
        lobby.buildItems();
        editor = new EditorService(this);
        combat = new CombatTracker();
        fastCrystal = new FastCrystalListener(this);
        matches = new MatchManager(this);
        queues = new QueueManager(this);
        parties = new PartyManager(this);
        duels = new DuelManager(this);
        display = new DisplayService(this);
        dialogs = new DialogService(this);
        practice = new PracticeService(this);

        arenas = new ArenaManager(this);
        arenas.loadWorld();
        arenas.load();
        if (cfg.autoFallback) arenas.generateMissingFallbacks(msg -> getLogger().info(msg));
        if (cfg.bundledArenas) arenas.createBundledArenas();

        var pm = getServer().getPluginManager();
        pm.registerEvents(profiles, this);
        pm.registerEvents(new PlayerListener(this), this);
        pm.registerEvents(new CombatListener(this), this);
        pm.registerEvents(fastCrystal, this);
        pm.registerEvents(new ArenaListener(this), this);
        pm.registerEvents(new LobbyListener(this), this);
        pm.registerEvents(new GuiListener(), this);
        pm.registerEvents(practice, this);

        PlayerCommands pc = new PlayerCommands(this);
        for (String c : PLAYER_COMMANDS) bind(c, pc);
        bind("apexpvp", new AdminCommand(this));

        matches.start();
        practice.start();
        queues.start();
        display.start();
        getServer().getScheduler().runTaskTimer(this, () -> {
            combat.purge();
            parties.tick();
            duels.tick();
        }, 200L, 200L);

        if (pm.getPlugin("PlaceholderAPI") != null) {
            new com.apexpvp.hook.ApexExpansion(this).register();
            getLogger().info("Hooked into PlaceholderAPI (%apexpvp_...%)");
        }

        // /reload or plugin managers: adopt players who are already online.
        for (Player p : Bukkit.getOnlinePlayers()) {
            ApexPlayer ap = profiles.join(p);
            display.attach(p, ap);
            lobby.send(p, ap);
        }
        ready = true;
        getLogger().info("ApexPvP enabled: " + kits.all().size() + " kits, " + arenas.all().size() + " arenas.");
    }

    private void bind(String name, TabExecutor ex) {
        PluginCommand c = getCommand(name);
        if (c == null) { getLogger().warning("Command /" + name + " missing from plugin.yml"); return; }
        c.setExecutor(ex);
        c.setTabCompleter(ex);
    }

    private StorageProvider createStorage() {
        String type = cfg.storageType;
        if (type.equals("MYSQL") || type.equals("MARIADB")) {
            return new MySqlStorage(getLogger(), type.toLowerCase(java.util.Locale.ROOT), cfg.mysqlHost, cfg.mysqlPort, cfg.mysqlDatabase, cfg.mysqlUser, cfg.mysqlPassword,
                cfg.mysqlSsl, cfg.poolSize, cfg.storageThreads, cfg.defaultElo);
        }
        getDataFolder().mkdirs();
        return new SqliteStorage(getLogger(), new File(getDataFolder(), cfg.sqliteFile), cfg.defaultElo);
    }

    @Override
    public void onDisable() {
        if (!ready) {
            if (storage != null) storage.close();
            return;
        }
        ready = false;
        try { matches.shutdown(); } catch (RuntimeException e) { getLogger().log(Level.WARNING, "Match shutdown failed", e); }
        practice.shutdown();
        queues.shutdown();
        display.shutdown();
        jobs.shutdown();
        fastCrystal.clear();
        combat.clear();
        parties.clear();
        duels.clear();
        profiles.saveAllOnDisable();
        schematics.shutdown();
        getServer().getScheduler().cancelTasks(this);
        storage.close();
    }

    /** Re-reads config.yml only (used after /apexpvp setlobby). */
    public void reloadSettings() {
        reloadConfig();
        cfg = new ApexConfig(getConfig());
    }

    /** /apexpvp reload: config, messages, kits, schematic settings and display caches. */
    public void reloadAll() {
        reloadSettings();
        messages.load(this);
        kits.load();
        schematics.load();
        ranks.reload();
        leaderboards.invalidate();
        lobby.buildItems();
        display.reload();
    }

    public ApexConfig cfg() { return cfg; }
    public Messages messages() { return messages; }
    public StorageProvider storage() { return storage; }
    public TickJobs jobs() { return jobs; }
    public KitRegistry kits() { return kits; }
    public KitLayoutService layouts() { return layouts; }
    public SchematicService schematics() { return schematics; }
    public ArenaManager arenas() { return arenas; }
    public ProfileService profiles() { return profiles; }
    public RankService ranks() { return ranks; }
    public LeaderboardService leaderboards() { return leaderboards; }
    public LobbyManager lobby() { return lobby; }
    public EditorService editor() { return editor; }
    public CombatTracker combat() { return combat; }
    public MatchManager matches() { return matches; }
    public QueueManager queues() { return queues; }
    public PartyManager parties() { return parties; }
    public DuelManager duels() { return duels; }
    public DisplayService display() { return display; }
    public DialogService dialogs() { return dialogs; }
    public PracticeService practice() { return practice; }
}
