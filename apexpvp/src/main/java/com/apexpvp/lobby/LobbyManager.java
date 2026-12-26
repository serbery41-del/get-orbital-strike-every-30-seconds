package com.apexpvp.lobby;

import com.apexpvp.ApexPlayer;
import com.apexpvp.ApexPvP;
import com.apexpvp.PlayerState;
import com.apexpvp.config.ApexConfig;
import com.apexpvp.config.Messages;
import com.apexpvp.config.Visibility;
import com.apexpvp.kit.KitLayoutService;
import com.apexpvp.match.Match;
import com.apexpvp.match.Participant;
import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;

/**
 * Lobby state (spec section 11): spawn, adventure mode, the PDC-locked hotbar and per-player visibility
 * (ALL / PARTY_ONLY / NONE).
 */
public final class LobbyManager {
    public static final String RANKED = "ranked", CASUAL = "casual", SPECTATE = "spectate", EDITOR = "editor", PARTY = "party",
        PROFILE = "profile", SETTINGS = "settings", LEAVE_QUEUE = "leave-queue", LEAVE_SPECTATE = "leave-spectate", PRACTICE = "practice";

    private final ApexPvP plugin;
    private final NamespacedKey itemKey;
    private final Map<String, ItemStack> templates = new HashMap<>();

    public LobbyManager(ApexPvP plugin) {
        this.plugin = plugin;
        this.itemKey = new NamespacedKey(plugin, "lobby_item");
    }

    public NamespacedKey itemKey() { return itemKey; }

    public void buildItems() {
        templates.clear();
        templates.put(RANKED, item(Material.COMPASS, "lobby.item-ranked", RANKED));
        templates.put(CASUAL, item(Material.IRON_SWORD, "lobby.item-casual", CASUAL));
        templates.put(SPECTATE, item(Material.SPYGLASS, "lobby.item-spectate", SPECTATE));
        templates.put(PRACTICE, item(Material.TARGET, "lobby.item-practice", PRACTICE));
        templates.put(EDITOR, item(Material.BOOK, "lobby.item-editor", EDITOR));
        templates.put(PARTY, item(Material.NAME_TAG, "lobby.item-party", PARTY));
        templates.put(SETTINGS, item(Material.COMPARATOR, "lobby.item-settings", SETTINGS));
        templates.put(LEAVE_QUEUE, item(Material.RED_DYE, "lobby.item-leave-queue", LEAVE_QUEUE));
        templates.put(LEAVE_SPECTATE, item(Material.RED_DYE, "lobby.item-leave-spectate", LEAVE_SPECTATE));
    }

    private ItemStack item(Material m, String key, String action) {
        ItemStack it = ItemStack.of(m);
        it.editMeta(meta -> {
            meta.displayName(plugin.messages().get(key).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE));
            String loreKey = key + "-lore";
            if (plugin.messages().has(loreKey)) {
                meta.lore(List.of(plugin.messages().get(loreKey).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE)));
            }
            meta.addItemFlags(ItemFlag.values());
            meta.setUnbreakable(true);
            meta.getPersistentDataContainer().set(itemKey, PersistentDataType.STRING, action);
        });
        return it;
    }

    public String action(ItemStack it) {
        if (it == null || it.isEmpty() || !it.hasItemMeta()) return null;
        return it.getItemMeta().getPersistentDataContainer().get(itemKey, PersistentDataType.STRING);
    }

    public Location spawn() {
        Location l = ApexConfig.parseLocation(plugin.cfg().lobbySpawnRaw);
        if (l != null) return l;
        World w = Bukkit.getWorlds().get(0);
        return w.getSpawnLocation().add(0.5, 0, 0.5);
    }

    public void setSpawn(Location l) {
        plugin.getConfig().set("lobby.spawn", ApexConfig.serialize(l));
        plugin.saveConfig();
        plugin.reloadSettings();
    }

    /** Puts a player into the lobby: clean state, spawn, hotbar, visibility. */
    public void send(Player p, ApexPlayer ap) {
        if (ap == null) return;
        if (ap.state() == PlayerState.EDITING) plugin.editor().abort(p, ap);
        if (ap.spectating() != null) {
            Match m = ap.spectating();
            m.spectators.remove(ap.uuid());
            ap.spectating(null);
        }
        if (ap.state() != PlayerState.QUEUED) ap.state(PlayerState.LOBBY);
        p.closeInventory();
        p.setGameMode(plugin.cfg().lobbyAdventure ? GameMode.ADVENTURE : GameMode.SURVIVAL);
        p.setInvulnerable(false);
        p.setFlying(false);
        p.setAllowFlight(p.hasPermission("apexpvp.lobby.fly"));
        p.getInventory().clear();
        p.setItemOnCursor(null);
        for (PotionEffect e : p.getActivePotionEffects()) p.removePotionEffect(e.getType());
        KitLayoutService.resetVitals(p);
        p.teleport(spawn());
        if (ap.state() == PlayerState.QUEUED) giveQueueItems(p, ap); else giveLobbyItems(p, ap);
        ap.sidebarDirty = true;
        ap.hpDirty = true;
        refreshVisibility();
    }

    public void giveLobbyItems(Player p, ApexPlayer ap) {
        if (templates.isEmpty()) buildItems();
        var inv = p.getInventory();
        inv.clear();
        inv.setItem(0, templates.get(RANKED).clone());
        inv.setItem(1, templates.get(CASUAL).clone());
        inv.setItem(2, templates.get(SPECTATE).clone());
        inv.setItem(3, templates.get(PRACTICE).clone());
        inv.setItem(4, templates.get(EDITOR).clone());
        inv.setItem(6, templates.get(PARTY).clone());
        inv.setItem(7, head(p));
        inv.setItem(8, templates.get(SETTINGS).clone());
        inv.setHeldItemSlot(0);
    }

    public void giveQueueItems(Player p, ApexPlayer ap) {
        if (templates.isEmpty()) buildItems();
        var inv = p.getInventory();
        inv.clear();
        inv.setItem(7, head(p));
        inv.setItem(8, templates.get(LEAVE_QUEUE).clone());
        inv.setHeldItemSlot(8);
    }

    public void giveSpectatorItems(Player p) {
        if (templates.isEmpty()) buildItems();
        p.getInventory().setItem(8, templates.get(LEAVE_SPECTATE).clone());
    }

    private ItemStack head(Player p) {
        ItemStack it = ItemStack.of(Material.PLAYER_HEAD);
        it.editMeta(SkullMeta.class, meta -> {
            meta.setOwningPlayer(p);
            meta.displayName(plugin.messages().get("lobby.item-profile").decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE));
            meta.getPersistentDataContainer().set(itemKey, PersistentDataType.STRING, PROFILE);
        });
        return it;
    }

    // ------------------------------------------------------------------ visibility

    private boolean inLobby(ApexPlayer ap) {
        return !ap.inMatch() && ap.spectating() == null && ap.state() != PlayerState.MATCH;
    }

    /** Recomputes who sees whom. Only runs on state changes (join, quit, party, settings, match start/end). */
    public void refreshVisibility() {
        Collection<ApexPlayer> all = new ArrayList<>(plugin.profiles().online());
        for (ApexPlayer viewer : all) {
            Player vp = viewer.player();
            if (vp == null) continue;
            for (ApexPlayer target : all) {
                if (target == viewer) continue;
                Player tp = target.player();
                if (tp == null) continue;
                boolean show = shouldSee(viewer, target);
                if (show) { if (!vp.canSee(tp)) vp.showPlayer(plugin, tp); }
                else if (vp.canSee(tp)) vp.hidePlayer(plugin, tp);
            }
        }
    }

    private boolean shouldSee(ApexPlayer viewer, ApexPlayer target) {
        if (viewer.inMatch()) {
            Match m = viewer.match();
            if (target.inMatch() && target.match() == m) return true;
            return false; // spectators and outsiders stay hidden from fighters
        }
        if (viewer.spectating() != null) {
            Match m = viewer.spectating();
            return target.inMatch() && target.match() == m || target.spectating() == m;
        }
        if (!inLobby(target)) return false;
        if (viewer.player().hasPermission("apexpvp.admin") && viewer.buildMode) return true;
        Visibility v = viewer.settings().lobbyVisibility;
        return switch (v) {
            case ALL -> true;
            case NONE -> false;
            case PARTY_ONLY -> viewer.party() != null && viewer.party().contains(target.uuid());
        };
    }

    public void refreshVisibilityForMatch(Match m) { refreshVisibility(); }

    /** Launch pad: pressure plate on top of the configured base block. */
    public void launch(Player p) {
        org.bukkit.util.Vector v = p.getLocation().getDirection().setY(0);
        if (v.lengthSquared() < 1e-4) v = new org.bukkit.util.Vector(0, 0, 1);
        v.normalize().multiply(plugin.cfg().launchPower).setY(plugin.cfg().launchHeight);
        p.setVelocity(v);
        ApexPlayer ap = plugin.profiles().get(p.getUniqueId());
        if (ap == null || ap.settings().sounds) p.playSound(p.getLocation(), Sound.ENTITY_BAT_TAKEOFF, 0.6f, 1.2f);
        p.spawnParticle(Particle.CLOUD, p.getLocation(), 12, 0.3, 0.1, 0.3, 0.02);
    }

    public static Component noItalic(Component c) { return c.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE); }

    public void messageFor(Player p, String key) { plugin.messages().send(p, key, Messages.p("player", p.getName())); }
}
