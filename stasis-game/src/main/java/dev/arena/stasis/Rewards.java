package dev.arena.stasis;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.io.File;
import java.io.IOException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.logging.Logger;
import java.util.stream.Collectors;

/**
 * Winner's reward: after every won game the winner gets a native dialog with {@value #CHOICES} different items
 * drawn from the reward pool (40 by default) and picks one. The pick is an advantage for the NEXT game only: it is
 * added to the winner's starting kit when the next game starts and disappears with the kit when that game ends.
 * It never reaches the real (survival) inventory. An offer that is still unpicked when the next game starts expires.
 * Open offers and saved picks live in rewards.yml, so they survive restarts and crashes.
 */
public final class Rewards {
    public static final int CHOICES = 3;

    public enum Result { SAVED, NO_OFFER, BAD_CHOICE }

    public record Offer(String name, List<ItemSpec> options, UUID token) {}

    private final StasisPlugin plugin;
    private final Logger log;
    private final File file;
    private final Random random = new Random(new SecureRandom().nextLong());
    private List<ItemSpec> pool = List.of();
    private final Map<UUID, Offer> offers = new LinkedHashMap<>();
    /** Picked rewards waiting for the player's next game (one each). */
    private final Map<UUID, ItemSpec> nextGame = new LinkedHashMap<>();

    Rewards(StasisPlugin plugin) {
        this.plugin = plugin;
        this.log = plugin.getLogger();
        this.file = new File(plugin.getDataFolder(), "rewards.yml");
    }

    void setPool(List<ItemSpec> pool) {
        this.pool = List.copyOf(pool);
    }

    int poolSize() {
        return pool.size();
    }

    /** {@code n} different indices from {@code [0, size)}, uniformly at random. Pure, unit tested. */
    public static List<Integer> pickDistinct(int size, int n, Random random) {
        List<Integer> all = new ArrayList<>(size);
        for (int i = 0; i < size; i++) all.add(i);
        Collections.shuffle(all, random);
        return List.copyOf(all.subList(0, Math.max(0, Math.min(n, size))));
    }

    // ------------------------------------------------------------------ offering

    /** Called once per won game. */
    void offer(UUID id, String name) {
        if (pool.isEmpty()) {
            log.warning("reward-items is empty: no winner's reward offered");
            return;
        }
        List<ItemSpec> options = pickDistinct(pool.size(), CHOICES, random).stream().map(pool::get).toList();
        offers.put(id, new Offer(name, options, UUID.randomUUID()));
        save();
        log.info("STASIS_REWARD_OFFER " + name + " pool=" + pool.size() + " options="
                + options.stream().map(ItemSpec::format).collect(Collectors.joining("|")));
        Player p = Bukkit.getPlayer(id);
        if (p != null && p.isOnline()) {
            remind(p);
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (p.isOnline()) open(p);
            }, 40L);
        }
    }

    boolean hasOffer(UUID id) {
        return offers.containsKey(id);
    }

    private void remind(Player p) {
        p.sendMessage(Game.msg("You won! Pick your reward: ", NamedTextColor.GOLD)
                .append(Component.text("[open reward menu]", NamedTextColor.YELLOW, TextDecoration.BOLD)
                        .clickEvent(ClickEvent.runCommand("/stasis reward")))
                .append(Component.text(" (or /stasis reward 1, 2 or 3)", NamedTextColor.GRAY)));
    }

    /** Shows the reward dialog. A newly opened dialog makes the buttons of any older one stop working. */
    boolean open(Player p) {
        UUID id = p.getUniqueId();
        Offer o = offers.get(id);
        if (o == null) return false;
        UUID token = UUID.randomUUID();
        offers.put(id, new Offer(o.name(), o.options(), token));

        List<DialogBody> body = new ArrayList<>();
        body.add(DialogBody.plainMessage(Component.text("You won the stasis game! Pick ONE of these 3 rewards.\n"
                + "It's a bonus for your NEXT game only: it's added to your starting kit there, then it's gone.", NamedTextColor.WHITE), 320));
        List<ActionButton> buttons = new ArrayList<>();
        for (int i = 0; i < o.options().size(); i++) {
            ItemSpec spec = o.options().get(i);
            int index = i;
            String label = (i + 1) + ". " + spec.displayName();
            ItemStack stack = Kits.toItem(spec, log);
            if (stack != null) {
                body.add(DialogBody.item(stack)
                        .description(DialogBody.plainMessage(Component.text(label + (spec.enchantSummary().isEmpty() ? "" : "  -  " + spec.enchantSummary()), NamedTextColor.GOLD), 280))
                        .showDecorations(true).showTooltip(true).width(16).height(16).build());
            }
            DialogAction action = DialogAction.customClick((response, audience) -> {
                if (!(audience instanceof Player clicked) || !clicked.getUniqueId().equals(id) || !plugin.isEnabled()) return;
                Bukkit.getScheduler().runTask(plugin, () -> {
                    Offer current = offers.get(id);
                    if (current == null || !current.token().equals(token)) return; // stale dialog or already chosen
                    choose(id, index);
                });
            }, ClickCallback.Options.builder().uses(1).lifetime(Duration.ofHours(2)).build());
            String tip = spec.enchantSummary().isEmpty() ? "Take " + spec.displayName() : spec.enchantSummary();
            buttons.add(ActionButton.create(Component.text(label, NamedTextColor.GOLD), Component.text(tip), 240, action));
        }
        p.showDialog(Dialog.create(factory -> factory.empty()
                .base(DialogBase.builder(Component.text("Winner's reward", NamedTextColor.GOLD, TextDecoration.BOLD))
                        .canCloseWithEscape(true).pause(false).afterAction(DialogBase.DialogAfterAction.CLOSE).body(body).build())
                .type(DialogType.multiAction(buttons).columns(1).build())));
        log.info("STASIS_REWARD_DIALOG " + p.getName());
        return true;
    }

    // ------------------------------------------------------------------ choosing + delivery

    /** @param index 0-based option */
    Result choose(UUID id, int index) {
        Offer o = offers.get(id);
        if (o == null) return Result.NO_OFFER;
        if (index < 0 || index >= o.options().size()) return Result.BAD_CHOICE;
        offers.remove(id);
        ItemSpec spec = o.options().get(index);
        nextGame.put(id, spec);
        save();
        log.info("STASIS_REWARD_CHOSEN " + o.name() + " " + spec.format() + " nextGameOnly=true");
        Player p = Bukkit.getPlayer(id);
        if (p != null && p.isOnline()) {
            p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.8f, 1.2f);
            p.sendMessage(Game.msg("You picked " + spec.displayName() + ". It's added to your kit in your next stasis game (that game only).", NamedTextColor.GOLD));
        }
        return Result.SAVED;
    }

    /** The reward this player picked for their next game, if any. */
    ItemSpec pendingBonus(UUID id) {
        return nextGame.get(id);
    }

    /**
     * Called when a game starts with this player in it: returns (and uses up) their picked bonus, and expires an
     * offer they never picked, so a win only ever helps in the very next game.
     */
    ItemSpec takeForGame(UUID id, String name) {
        boolean changed = false;
        if (offers.remove(id) != null) {
            changed = true;
            log.info("STASIS_REWARD_EXPIRED " + name);
            Player p = Bukkit.getPlayer(id);
            if (p != null) p.sendMessage(Game.msg("Your unpicked winner's reward expired (it only counts for the next game).", NamedTextColor.GRAY));
        }
        ItemSpec spec = nextGame.remove(id);
        if (spec != null) changed = true;
        if (changed) save();
        return spec;
    }

    void onJoin(Player p) {
        if (offers.containsKey(p.getUniqueId())) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (p.isOnline() && offers.containsKey(p.getUniqueId())) remind(p);
            }, 60L);
        }
    }

    // ------------------------------------------------------------------ persistence

    void load() {
        offers.clear();
        nextGame.clear();
        if (!file.exists()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection os = y.getConfigurationSection("offers");
        if (os != null) for (String key : os.getKeys(false)) {
            try {
                List<ItemSpec> options = os.getStringList(key + ".options").stream().map(ItemSpec::parse).toList();
                if (!options.isEmpty()) offers.put(UUID.fromString(key), new Offer(os.getString(key + ".name", "?"), options, UUID.randomUUID()));
            } catch (IllegalArgumentException ex) {
                log.warning("rewards.yml: bad offer for " + key + ": " + ex.getMessage());
            }
        }
        ConfigurationSection ng = y.getConfigurationSection("next-game");
        if (ng != null) for (String key : ng.getKeys(false)) {
            try {
                String line = ng.getString(key);
                if (line != null) nextGame.put(UUID.fromString(key), ItemSpec.parse(line));
            } catch (IllegalArgumentException ex) {
                log.warning("rewards.yml: bad next-game reward for " + key + ": " + ex.getMessage());
            }
        }
        if (!offers.isEmpty() || !nextGame.isEmpty())
            log.info("Loaded " + offers.size() + " open reward offer(s) and " + nextGame.size() + " reward(s) waiting for the next game.");
    }

    void save() {
        YamlConfiguration y = new YamlConfiguration();
        for (Map.Entry<UUID, Offer> e : offers.entrySet()) {
            y.set("offers." + e.getKey() + ".name", e.getValue().name());
            y.set("offers." + e.getKey() + ".options", e.getValue().options().stream().map(ItemSpec::format).toList());
        }
        for (Map.Entry<UUID, ItemSpec> e : nextGame.entrySet())
            y.set("next-game." + e.getKey(), e.getValue().format());
        try {
            if (offers.isEmpty() && nextGame.isEmpty()) {
                if (file.exists() && !file.delete()) log.warning("Could not delete " + file);
                return;
            }
            plugin.getDataFolder().mkdirs();
            y.save(file);
        } catch (IOException ex) {
            log.warning("Could not save rewards.yml: " + ex);
        }
    }
}
