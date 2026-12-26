package net.donutsmp.core;

import java.io.File;
import java.util.List;
import java.util.UUID;
import net.donutsmp.core.admin.AdminService;
import net.donutsmp.core.ah.AuctionService;
import net.donutsmp.core.config.Catalog;
import net.donutsmp.core.config.CoreConfig;
import net.donutsmp.core.config.Messages;
import net.donutsmp.core.database.Database;
import net.donutsmp.core.database.RedisBridge;
import net.donutsmp.core.dialogue.DialogueManager;
import net.donutsmp.core.duels.DuelService;
import net.donutsmp.core.economy.ClaimService;
import net.donutsmp.core.economy.EconomyService;
import net.donutsmp.core.homes.HomeService;
import net.donutsmp.core.orders.OrderService;
import net.donutsmp.core.pvp.CombatService;
import net.donutsmp.core.shop.ShardShopService;
import net.donutsmp.core.shop.ShopService;
import net.donutsmp.core.stats.LeaderboardService;
import net.donutsmp.core.teams.TeamService;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * DonutSMP-Core entry point: monolithic-modular SMP core with a dialogue-first UI layer,
 * atomic dual-currency economy (money + shards), Auction House, buy orders, duels, teams,
 * bounties, homes and leaderboards — backed by SQLite/PostgreSQL/MySQL and optional Redis pub/sub.
 */
public final class DonutSMPCore extends JavaPlugin {
    private CoreConfig cfg;
    private Database db;
    private Catalog catalog;
    private EconomyService economy;
    private ClaimService claims;
    private DialogueManager dialogues;
    private RedisBridge redis;
    private CombatService combat;
    private TeamService teams;
    private HomeService homes;
    private ShopService shop;
    private ShardShopService shardShop;
    private AuctionService auctions;
    private OrderService orders;
    private DuelService duels;
    private LeaderboardService leaderboards;
    private AdminService admin;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        cfg = CoreConfig.load(getConfig());
        saveResourceIfMissing("shop.yml");
        saveResourceIfMissing("shard-shop.yml");

        db = new Database(this, cfg);
        db.start();

        catalog = new Catalog(this);
        economy = new EconomyService(this);
        claims = new ClaimService(this);
        dialogues = new DialogueManager(this);

        redis = new RedisBridge(getLogger(), cfg);
        redis.start();

        combat = new CombatService(this);
        teams = new TeamService(this);
        homes = new HomeService(this);
        shop = new ShopService(this);
        shardShop = new ShardShopService(this);
        auctions = new AuctionService(this);
        orders = new OrderService(this);
        duels = new DuelService(this);
        leaderboards = new LeaderboardService(this);
        admin = new AdminService(this);

        var pm = Bukkit.getPluginManager();
        pm.registerEvents(economy, this);
        pm.registerEvents(combat, this);
        pm.registerEvents(teams, this);
        pm.registerEvents(homes, this);
        pm.registerEvents(duels, this);
        pm.registerEvents(admin, this);

        economy.startTasks();
        combat.startTasks();
        auctions.startTasks();
        orders.startTasks();
        homes.startTasks();
        duels.startTasks();
        duels.recoverActive();

        if (pm.getPlugin("PlaceholderAPI") != null) {
            new DonutPlaceholders(this).register();
            getLogger().info("PlaceholderAPI expansion registered (%donutsmp_*%).");
        }

        getLogger().info("DonutSMP-Core v" + getPluginMeta().getVersion() + " enabled — database: " + cfg.dbType
            + ", redis: " + (cfg.redisEnabled ? cfg.redisHost + ":" + cfg.redisPort : "off"));
    }

    @Override
    public void onDisable() {
        if (redis != null) redis.shutdown();
        if (db != null) db.shutdown();
        getLogger().info("DonutSMP-Core disabled.");
    }

    // ---------------------------------------------------------------- plumbing

    /** Runs work off the main thread (all database/economy I/O goes through here). */
    public void async(Runnable task) {
        Bukkit.getScheduler().runTaskAsynchronously(this, task);
    }

    /** Hops onto the player's own (region) thread — Folia-safe via the entity scheduler. */
    public void onPlayer(Player p, Runnable task) {
        if (p == null || !p.isOnline()) return;
        var scheduler = p.getScheduler();
        if (scheduler != null) {
            scheduler.execute(this, task, () -> {}, 1L);
            return;
        }
        if (Bukkit.isPrimaryThread()) task.run();
        else Bukkit.getScheduler().runTask(this, task);
    }

    public void saveResourceIfMissing(String name) {
        File file = new File(getDataFolder(), name);
        if (!file.exists()) saveResource(name, false);
    }

    // ---------------------------------------------------------------- service access

    public CoreConfig cfg() { return cfg; }
    public Database db() { return db; }
    public Catalog catalog() { return catalog; }
    public EconomyService economy() { return economy; }
    public ClaimService claims() { return claims; }
    public DialogueManager dialogues() { return dialogues; }
    public RedisBridge redis() { return redis; }
    public CombatService combat() { return combat; }
    public TeamService teams() { return teams; }
    public HomeService homes() { return homes; }
    public ShopService shop() { return shop; }
    public ShardShopService shardShop() { return shardShop; }
    public AuctionService auctions() { return auctions; }
    public OrderService orders() { return orders; }
    public DuelService duels() { return duels; }
    public LeaderboardService leaderboards() { return leaderboards; }
    public AdminService admin() { return admin; }

    // ---------------------------------------------------------------- commands

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String cmd = label.toLowerCase(java.util.Locale.ROOT);
        switch (cmd) {
            case "bal" -> economy.balCommand(sender, args);
            case "baltop" -> {
                if (sender instanceof Player p) leaderboards.open(p, LeaderboardService.Board.BALANCE);
                else sender.sendMessage(Messages.mm("<gray>Players only — see console for the web leaderboard.</gray>"));
            }
            case "pay" -> {
                if (sender instanceof Player p) economy.payCommand(p, args);
                else sender.sendMessage(Messages.mm("<gray>Players only.</gray>"));
            }
            case "eco" -> ecoCommand(sender, args);
            case "audit" -> {
                if (!requireAdmin(sender)) return true;
                if (sender instanceof Player p) admin.openAudit(p, null, 0);
                else sender.sendMessage(Messages.mm("<gray>Use /audit in-game for the paged ledger browser.</gray>"));
            }
            case "shop" -> { if (playerOnly(sender)) shop.openShop((Player) sender); }
            case "sell" -> { if (playerOnly(sender)) shop.openSell((Player) sender); }
            case "sellall" -> { if (playerOnly(sender)) shop.sellAllCommand((Player) sender); }
            case "worth" -> { if (playerOnly(sender)) shop.worthCommand((Player) sender); }
            case "ah" -> { if (playerOnly(sender)) auctions.command((Player) sender, args); }
            case "order" -> { if (playerOnly(sender)) orders.command((Player) sender); }
            case "claim" -> { if (playerOnly(sender)) claims.command((Player) sender); }
            case "shardshop" -> { if (playerOnly(sender)) shardShop.command((Player) sender); }
            case "bounty" -> { if (playerOnly(sender)) combat.openBoard((Player) sender); }
            case "duel" -> { if (playerOnly(sender)) duels.command((Player) sender, args); }
            case "team" -> { if (playerOnly(sender)) teams.command((Player) sender); }
            case "home" -> { if (playerOnly(sender)) homes.homeCommand((Player) sender, args); }
            case "sethome" -> { if (playerOnly(sender)) homes.setHomeCommand((Player) sender, args); }
            case "delhome" -> { if (playerOnly(sender)) homes.delHomeCommand((Player) sender, args); }
            case "tpa" -> {
                if (playerOnly(sender)) {
                    if (args.length < 1) { Messages.send((Player) sender, "<" + Messages.RED + ">Usage: /tpa <player></" + Messages.RED + ">"); return true; }
                    homes.tpaCommand((Player) sender, args[0], false);
                }
            }
            case "tpahere" -> {
                if (playerOnly(sender)) {
                    if (args.length < 1) { Messages.send((Player) sender, "<" + Messages.RED + ">Usage: /tpahere <player></" + Messages.RED + ">"); return true; }
                    homes.tpaCommand((Player) sender, args[0], true);
                }
            }
            case "spawn" -> { if (playerOnly(sender)) homes.spawnCommand((Player) sender); }
            case "rtp" -> {
                if (playerOnly(sender)) {
                    Player p = (Player) sender;
                    if (args.length == 0) homes.openRtp(p);
                    else homes.doRtp(p, args[0]);
                }
            }
            case "profile" -> {
                if (playerOnly(sender)) leaderboards.profileCommand((Player) sender, args.length > 0 ? args[0] : "");
            }
            case "leaderboards" -> {
                if (playerOnly(sender)) leaderboards.open((Player) sender, LeaderboardService.Board.BALANCE);
            }
            case "donutsmp" -> donutsmpCommand(sender, args);
            default -> sender.sendMessage(Messages.mm("<gray>Unknown DonutSMP-Core command.</gray>"));
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        return List.of();
    }

    private boolean playerOnly(CommandSender sender) {
        if (sender instanceof Player) return true;
        sender.sendMessage(Messages.mm("<" + Messages.RED + ">Players only.</" + Messages.RED + ">"));
        return false;
    }

    private boolean requireAdmin(CommandSender sender) {
        if (sender.hasPermission("donutsmp.admin") || sender.hasPermission("donutsmp.eco") || sender.isOp()) return true;
        sender.sendMessage(Messages.mm("<" + Messages.RED + ">You don't have permission for that.</" + Messages.RED + ">"));
        return false;
    }

    private void ecoCommand(CommandSender sender, String[] args) {
        if (!requireAdmin(sender)) return;
        if (args.length == 0) {
            if (sender instanceof Player p) admin.openEco(p, null);
            else sender.sendMessage(Messages.mm("<gray>Usage: /eco <give|take|set> <player> <amount> [shards]</gray>"));
            return;
        }
        if (args.length < 3) {
            sender.sendMessage(Messages.mm("<gray>Usage: /eco <give|take|set> <player> <amount> [shards]</gray>"));
            return;
        }
        String action = args[0].toLowerCase(java.util.Locale.ROOT);
        String targetName = args[1];
        long amount;
        try { amount = Messages.parseMoney(args[2]); }
        catch (IllegalArgumentException e) {
            sender.sendMessage(Messages.mm("<" + Messages.RED + ">" + e.getMessage() + "</" + Messages.RED + ">"));
            return;
        }
        if (amount < 0) {
            sender.sendMessage(Messages.mm("<" + Messages.RED + ">Amount can't be negative.</" + Messages.RED + ">"));
            return;
        }
        boolean shardsMode = args.length > 3 && args[3].equalsIgnoreCase("shards");
        async(() -> {
            UUID target = economy.findUuidByName(targetName);
            if (target == null) {
                sender.sendMessage(Messages.mm("<" + Messages.RED + ">Player not found: " + targetName + "</" + Messages.RED + ">"));
                return;
            }
            String reason = "admin_" + action;
            boolean ok;
            switch (action) {
                case "give" -> ok = shardsMode ? economy.creditShards(target, amount, reason, sender.getName())
                    : economy.credit(target, amount, reason, sender.getName());
                case "take" -> ok = shardsMode ? economy.debitShards(target, amount, reason, sender.getName())
                    : economy.debit(target, amount, reason, sender.getName());
                case "set" -> {
                    if (shardsMode) {
                        var acc = economy.account(target);
                        long current = acc == null ? 0 : acc.shards;
                        long delta = amount - current;
                        ok = delta >= 0 ? economy.creditShards(target, delta, reason, sender.getName())
                            : economy.debitShards(target, -delta, reason, sender.getName());
                    } else {
                        economy.setBalance(target, amount, reason);
                        ok = true;
                    }
                }
                default -> {
                    sender.sendMessage(Messages.mm("<gray>Usage: /eco <give|take|set> <player> <amount> [shards]</gray>"));
                    ok = false;
                }
            }
            boolean finalOk = ok;
            Bukkit.getScheduler().runTask(this, () -> {
                if (finalOk) {
                    Messages.send(sender instanceof Player p ? p : null, "<gray>Done.</gray>");
                    sender.sendMessage(Messages.mm("<" + Messages.GREEN + ">Eco " + action + " applied to " + targetName + ".</" + Messages.GREEN + ">"));
                } else {
                    sender.sendMessage(Messages.mm("<" + Messages.RED + ">Couldn't apply (insufficient funds).</" + Messages.RED + ">"));
                }
            });
        });
    }

    private void donutsmpCommand(CommandSender sender, String[] args) {
        if (!requireAdmin(sender)) return;
        String sub = args.length > 0 ? args[0].toLowerCase(java.util.Locale.ROOT) : "help";
        switch (sub) {
            case "reload" -> {
                reloadConfig();
                cfg = CoreConfig.load(getConfig());
                catalog = new Catalog(this);
                getLogger().info("DonutSMP-Core config + catalog reloaded by " + sender.getName() + " (database/redis settings need a restart).");
                sender.sendMessage(Messages.mm("<" + Messages.GREEN + ">Config reloaded. Database/Redis changes need a restart.</" + Messages.GREEN + ">"));
            }
            case "info" -> sender.sendMessage(Messages.mm(
                "<" + Messages.PINK + "><bold>DonutSMP-Core</bold></" + Messages.PINK + "> <gray>v" + getPluginMeta().getVersion()
                    + " · DB " + cfg.dbType + (db.isClosed() ? " (DOWN)" : " (up)")
                    + " · Redis " + (cfg.redisEnabled ? "on" : "off")
                    + " · Online " + Bukkit.getOnlinePlayers().size() + "</gray>"));
            case "freeze" -> {
                if (sender instanceof Player p && args.length > 1) admin.toggleFreeze(p, args[1]);
                else sender.sendMessage(Messages.mm("<gray>Usage: /donutsmp freeze <player></gray>"));
            }
            case "vanish" -> {
                if (sender instanceof Player p) admin.toggleVanish(p, args.length > 1 ? args[1] : null);
                else sender.sendMessage(Messages.mm("<gray>Players only.</gray>"));
            }
            default -> sender.sendMessage(Messages.mm(
                "<gray>DonutSMP-Core admin: <white>/donutsmp reload|info|freeze <player>|vanish [player]</white> · <white>/eco · /audit</white></gray>"));
        }
    }
}
