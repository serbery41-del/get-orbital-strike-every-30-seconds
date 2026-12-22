package dev.arena.homebase.modules;

import dev.arena.homebase.core.*;
import io.papermc.paper.event.player.AsyncChatEvent;
import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.*;
import org.bukkit.block.*;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.*;
import org.bukkit.event.server.ServerListPingEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.persistence.PersistentDataType;

/** Player features. */
public final class PlayerMods {
    private PlayerMods() {}

    public static class Homes extends Mod {
        @Override protected void onStart() {
            command("sethome", null, (s, a) -> {
                Player p = Ui.player(s);
                String name = a.length > 0 ? a[0].toLowerCase(Locale.ROOT) : "home";
                if (!name.matches("[a-z0-9_-]{1,16}")) throw new IllegalArgumentException("Home names: letters, numbers, - and _ (max 16)");
                Set<String> homes = hb.store.keys(hb.store.p(p.getUniqueId(), "homes"));
                if (!homes.contains(name) && homes.size() >= i("max") && !exempt(p)) throw new IllegalStateException("You already have " + i("max") + " homes. /delhome one first.");
                hb.store.set(hb.store.p(p.getUniqueId(), "homes." + name), p.getLocation());
                Ui.ok(p, "Home '" + name + "' set.");
            });
            command("home", null, (s, a) -> {
                Player p = Ui.player(s);
                String name = a.length > 0 ? a[0].toLowerCase(Locale.ROOT) : "home";
                Object o = hb.store.get(hb.store.p(p.getUniqueId(), "homes." + name));
                if (!(o instanceof Location l) || l.getWorld() == null) throw new IllegalArgumentException("No home called '" + name + "'. /homes");
                if (hb.tags.tagged(p.getUniqueId())) throw new IllegalStateException("Not while in combat.");
                p.teleportAsync(l);
            });
            command("delhome", null, (s, a) -> {
                Player p = Ui.player(s);
                String name = a.length > 0 ? a[0].toLowerCase(Locale.ROOT) : "home";
                hb.store.set(hb.store.p(p.getUniqueId(), "homes." + name), null);
                Ui.ok(p, "Deleted home '" + name + "'.");
            });
            command("homes", null, (s, a) -> {
                Player p = Ui.player(s);
                Set<String> homes = hb.store.keys(hb.store.p(p.getUniqueId(), "homes"));
                Ui.info(p, "Homes (" + homes.size() + "/" + i("max") + "): " + (homes.isEmpty() ? "none" : String.join(", ", homes)));
            });
        }
    }

    public static class Spawn extends Mod {
        @Override protected void onStart() {
            command("spawn", null, (s, a) -> {
                Player p = Ui.player(s);
                if (hb.tags.tagged(p.getUniqueId())) throw new IllegalStateException("Not while in combat.");
                Object o = hb.store.get("server.spawn");
                p.teleportAsync(o instanceof Location l && l.getWorld() != null ? l : Bukkit.getWorlds().get(0).getSpawnLocation());
            });
            command("setspawn", "homebase.admin", (s, a) -> {
                Player p = Ui.player(s);
                hb.store.set("server.spawn", p.getLocation());
                p.getWorld().setSpawnLocation(p.getLocation());
                Ui.ok(p, "Spawn set here.");
            });
        }
        @EventHandler
        public void respawn(PlayerRespawnEvent e) {
            if (e.isBedSpawn() || e.isAnchorSpawn()) return;
            if (hb.store.get("server.spawn") instanceof Location l && l.getWorld() != null) e.setRespawnLocation(l);
        }
    }

    public static class Tpa extends Mod {
        private record Req(UUID from, long expires) {}
        private final Map<UUID, Req> pending = new HashMap<>();
        @Override protected void onStart() {
            command("tpa", null, (s, a) -> {
                Player p = Ui.player(s);
                if (a.length < 1) throw new IllegalArgumentException("/tpa <player>");
                Player t = Ui.online(a[0]);
                if (t.equals(p)) throw new IllegalArgumentException("That's you.");
                pending.put(t.getUniqueId(), new Req(p.getUniqueId(), System.currentTimeMillis() + i("timeout") * 1000L));
                Ui.ok(p, "Request sent to " + t.getName() + ".");
                t.sendMessage(Component.text(p.getName() + " wants to teleport to you. /tpaccept or /tpdeny (" + i("timeout") + "s)", Ui.WARN));
            });
            command("tpaccept", null, (s, a) -> {
                Player t = Ui.player(s);
                Req r = pending.remove(t.getUniqueId());
                Player from = r == null ? null : Bukkit.getPlayer(r.from());
                if (r == null || r.expires() < System.currentTimeMillis() || from == null) throw new IllegalStateException("No pending request.");
                if (hb.tags.tagged(from.getUniqueId())) throw new IllegalStateException(from.getName() + " is in combat.");
                from.teleportAsync(t.getLocation());
                Ui.ok(t, "Accepted.");
            });
            command("tpdeny", null, (s, a) -> {
                Player t = Ui.player(s);
                Req r = pending.remove(t.getUniqueId());
                if (r == null) throw new IllegalStateException("No pending request.");
                Player from = Bukkit.getPlayer(r.from());
                if (from != null) Ui.err(from, t.getName() + " denied your request.");
                Ui.ok(t, "Denied.");
            });
        }
    }

    public static class Back extends Mod {
        @EventHandler public void death(PlayerDeathEvent e) { hb.store.set(hb.store.p(e.getEntity().getUniqueId(), "back"), e.getEntity().getLocation()); }
        @Override protected void onStart() {
            command("back", null, (s, a) -> {
                Player p = Ui.player(s);
                if (!(hb.store.get(hb.store.p(p.getUniqueId(), "back")) instanceof Location l) || l.getWorld() == null) throw new IllegalStateException("Nowhere to go back to.");
                if (hb.tags.tagged(p.getUniqueId())) throw new IllegalStateException("Not while in combat.");
                p.teleportAsync(l);
            });
        }
    }

    /** Mutual trust = allies: trusted pairs can't damage each other. */
    public static class Trust extends Mod {
        private List<String> list(UUID id) { return hb.store.getList(hb.store.p(id, "trust")); }
        private boolean trusts(UUID a, UUID b) { return list(a).contains(b.toString()); }
        @Override protected void onStart() {
            command("trust", null, (s, a) -> {
                Player p = Ui.player(s);
                if (a.length < 1) { Ui.info(p, "Trusted: " + hb.panel.lookupLines(p).get(1)); return; }
                OfflinePlayer t = dev.arena.homebase.core.Platform.cached(a[0]);
                if (t == null) throw new IllegalArgumentException(a[0] + " has never joined.");
                List<String> l = list(p.getUniqueId());
                if (!l.contains(t.getUniqueId().toString())) l.add(t.getUniqueId().toString());
                hb.store.set(hb.store.p(p.getUniqueId(), "trust"), l);
                Ui.ok(p, "You trust " + t.getName() + ". If they trust you back, you can't hurt each other.");
            });
            command("untrust", null, (s, a) -> {
                Player p = Ui.player(s);
                if (a.length < 1) throw new IllegalArgumentException("/untrust <player>");
                OfflinePlayer t = dev.arena.homebase.core.Platform.cached(a[0]);
                if (t == null) throw new IllegalArgumentException(a[0] + " has never joined.");
                List<String> l = list(p.getUniqueId());
                l.remove(t.getUniqueId().toString());
                hb.store.set(hb.store.p(p.getUniqueId(), "trust"), l);
                Ui.ok(p, "You no longer trust " + t.getName() + ".");
            });
        }
        @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
        public void hit(EntityDamageByEntityEvent e) {
            Player a = Inv.attacker(e.getDamager());
            if (a != null && e.getEntity() instanceof Player v && !a.equals(v) && trusts(a.getUniqueId(), v.getUniqueId()) && trusts(v.getUniqueId(), a.getUniqueId()))
                e.setCancelled(true);
        }
    }

    public static class Nicknames extends Mod {
        @Override protected void onStart() {
            command("nick", null, (s, a) -> {
                Player p = Ui.player(s);
                if (a.length < 1) throw new IllegalArgumentException("/nick <name|off>");
                if (a[0].equalsIgnoreCase("off")) hb.store.set(hb.store.p(p.getUniqueId(), "nick"), null);
                else {
                    String n = a[0];
                    if (!n.matches("[A-Za-z0-9_]{3," + i("max_length") + "}")) throw new IllegalArgumentException("Nicknames: 3-" + i("max_length") + " letters, numbers or _");
                    for (Player o : Bukkit.getOnlinePlayers()) if (!o.equals(p) && o.getName().equalsIgnoreCase(n)) throw new IllegalArgumentException("That's someone's real name.");
                    hb.store.set(hb.store.p(p.getUniqueId(), "nick"), n);
                }
                hb.refreshName(p);
                Ui.ok(p, "Nickname updated.");
            });
            for (Player p : Bukkit.getOnlinePlayers()) hb.refreshName(p);
        }
        @Override protected void onStop() { Bukkit.getScheduler().runTask(hb, () -> { for (Player p : Bukkit.getOnlinePlayers()) hb.refreshName(p); }); }
        @EventHandler public void join(PlayerJoinEvent e) { hb.refreshName(e.getPlayer()); }
    }

    /** Puts drops into a locked chest (double chest if needed). Owner-only until unlock time passes. */
    public static class DeathChests extends Mod {
        private NamespacedKey owner, time;
        @Override protected void onStart() { owner = new NamespacedKey(hb, "dc_owner"); time = new NamespacedKey(hb, "dc_time"); }
        @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
        public void death(PlayerDeathEvent e) {
            if (e.getKeepInventory() || e.getDrops().isEmpty()) return;
            Player p = e.getEntity();
            Block b = p.getLocation().getBlock();
            for (int up = 0; up < 6 && !(b.getType().isAir() || b.isReplaceable()); up++) b = b.getRelative(BlockFace.UP);
            if (!(b.getType().isAir() || b.isReplaceable()) || b.getY() >= dev.arena.homebase.core.Platform.maxY(b.getWorld()) - 1 || b.getY() < b.getWorld().getMinHeight()) return;
            List<ItemStack> drops = new ArrayList<>(e.getDrops());
            List<Block> chests = new ArrayList<>(List.of(b));
            Block second = b.getRelative(BlockFace.EAST);
            if (drops.size() > 27 && (second.getType().isAir() || second.isReplaceable())) chests.add(second);
            List<ItemStack> left = new ArrayList<>();
            int idx = 0;
            for (Block cb : chests) {
                cb.setType(Material.CHEST, false);
                if (!(cb.getState() instanceof Chest chest)) continue;
                chest.getPersistentDataContainer().set(owner, PersistentDataType.STRING, p.getUniqueId().toString());
                chest.getPersistentDataContainer().set(time, PersistentDataType.LONG, System.currentTimeMillis());
                chest.customName(Component.text(p.getName() + "'s death chest"));
                chest.update(true, false);
                Chest live = (Chest) cb.getState();
                for (int slot = 0; slot < 27 && idx < drops.size(); slot++) live.getBlockInventory().setItem(slot, drops.get(idx++));
            }
            while (idx < drops.size()) left.add(drops.get(idx++));
            e.getDrops().clear();
            e.getDrops().addAll(left);
            p.sendMessage(Component.text("Your items are in a death chest at " + b.getX() + ", " + b.getY() + ", " + b.getZ() + ".", Ui.WARN));
        }
        private boolean allowed(Player p, Block b) {
            if (!(b.getState() instanceof Chest c)) return true;
            String o = c.getPersistentDataContainer().get(owner, PersistentDataType.STRING);
            if (o == null || o.equals(p.getUniqueId().toString()) || p.hasPermission("homebase.staff")) return true;
            Long t = c.getPersistentDataContainer().get(time, PersistentDataType.LONG);
            return t != null && System.currentTimeMillis() - t > i("unlock_minutes") * 60_000L;
        }
        @EventHandler(ignoreCancelled = true)
        public void open(PlayerInteractEvent e) {
            if (e.getClickedBlock() != null && e.getClickedBlock().getType() == Material.CHEST && !allowed(e.getPlayer(), e.getClickedBlock())) {
                e.setCancelled(true);
                e.getPlayer().sendActionBar(Component.text("That death chest is locked for now", Ui.BAD));
            }
        }
        @EventHandler(ignoreCancelled = true)
        public void brk(BlockBreakEvent e) { if (e.getBlock().getType() == Material.CHEST && !allowed(e.getPlayer(), e.getBlock())) e.setCancelled(true); }
        @EventHandler(ignoreCancelled = true)
        public void boom(EntityExplodeEvent e) {
            e.blockList().removeIf(b -> b.getType() == Material.CHEST && b.getState() instanceof Chest c && c.getPersistentDataContainer().has(owner, PersistentDataType.STRING));
        }
    }

    public static class TabList extends Mod {
        @Override protected void onStart() {
            every(40, () -> {
                for (Player p : Bukkit.getOnlinePlayers()) {
                    Map<String, String> v = Map.of("tps", Ui.tps(), "online", String.valueOf(Bukkit.getOnlinePlayers().size()), "ping", String.valueOf(p.getPing()), "player", p.getName());
                    p.sendPlayerListHeaderAndFooter(Ui.mm(s("header"), v), Ui.mm(s("footer"), v));
                }
            });
        }
        @Override protected void onStop() { for (Player p : Bukkit.getOnlinePlayers()) p.sendPlayerListHeaderAndFooter(Component.empty(), Component.empty()); }
    }

    public static class JoinQuit extends Mod {
        private final boolean join;
        public JoinQuit(boolean join) { this.join = join; }
        @EventHandler(priority = EventPriority.HIGH)
        public void j(PlayerJoinEvent e) { if (join && e.joinMessage() != null) e.joinMessage(Ui.mm(s("text"), Map.of("player", e.getPlayer().getName()))); }
        @EventHandler(priority = EventPriority.HIGH)
        public void q(PlayerQuitEvent e) { if (!join && e.quitMessage() != null) e.quitMessage(Ui.mm(s("text"), Map.of("player", e.getPlayer().getName()))); }
    }

    public static class Motd extends Mod {
        @EventHandler
        public void ping(ServerListPingEvent e) { e.motd(Ui.mm(s("line1")).append(Component.newline()).append(Ui.mm(s("line2")))); }
    }

    public static class FirstJoinKit extends Mod {
        @EventHandler
        public void join(PlayerJoinEvent e) {
            if (e.getPlayer().hasPlayedBefore()) return;
            pairs("items").forEach((k, v) -> {
                Material m = Material.matchMaterial(k);
                if (m != null && m.isItem() && !hb.bans.banned(m)) e.getPlayer().getInventory().addItem(new ItemStack(m, Math.max(1, Math.min(v, m.getMaxStackSize() * 4))));
            });
        }
    }

    public static class KeepXp extends Mod {
        @EventHandler(priority = EventPriority.HIGH)
        public void death(PlayerDeathEvent e) { e.setKeepLevel(true); e.setDroppedExp(0); }
    }

    public static class HideDeaths extends Mod {
        @EventHandler(priority = EventPriority.HIGH)
        public void death(PlayerDeathEvent e) { e.deathMessage(null); }
    }

    public static class PlayerHeads extends Mod {
        @EventHandler
        public void death(PlayerDeathEvent e) {
            Player v = e.getEntity();
            if (v.getKiller() == null || v.getKiller().equals(v)) return;
            ItemStack head = new ItemStack(Material.PLAYER_HEAD);
            SkullMeta m = (SkullMeta) head.getItemMeta();
            m.setOwningPlayer(v);
            head.setItemMeta(m);
            e.getDrops().add(head);
        }
    }

    public static class SleepPercent extends Mod {
        @Override protected void onStart() {
            GameRule<Integer> r = Gr.find(Integer.class, "playersSleepingPercentage", "players_sleeping_percentage", "minecraft:players_sleeping_percentage");
            if (r == null) { hb.getLogger().warning("Sleep percentage: gamerule not found on this server version"); return; }
            for (World w : Bukkit.getWorlds()) w.setGameRule(r, i("percent"));
        }
    }

    public static class ChatFormat extends Mod {
        @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
        public void chat(AsyncChatEvent e) {
            String fmt = s("format");
            e.renderer((source, displayName, message, viewer) -> Ui.mm(fmt, Placeholder.component("name", displayName), Placeholder.component("message", message)));
        }
    }

    public static class Playtime extends Mod {
        @Override protected void onStart() {
            command("playtime", null, (s, a) -> {
                Player t = a.length > 0 ? Ui.online(a[0]) : Ui.player(s);
                long ticks = t.getStatistic(Statistic.PLAY_ONE_MINUTE);
                Ui.info(s, t.getName() + " has played " + Parse.human(ticks * 50L));
            });
        }
    }

    public static class CoordsHud extends Mod {
        private final Set<UUID> on = new HashSet<>();
        @Override protected void onStart() {
            command("coords", null, (s, a) -> {
                Player p = Ui.player(s);
                if (!on.remove(p.getUniqueId())) on.add(p.getUniqueId());
                Ui.ok(p, "Coordinates HUD " + (on.contains(p.getUniqueId()) ? "on" : "off"));
            });
            every(10, () -> {
                for (UUID id : on) {
                    Player p = Bukkit.getPlayer(id);
                    if (p == null) continue;
                    Location l = p.getLocation();
                    p.sendActionBar(Component.text(String.format(Locale.ROOT, "XYZ %d %d %d · %s", l.getBlockX(), l.getBlockY(), l.getBlockZ(), facing(l.getYaw())), Ui.GREY));
                }
            });
        }
        private static String facing(float yaw) {
            String[] d = {"S", "SW", "W", "NW", "N", "NE", "E", "SE"};
            return d[Math.floorMod(Math.round(yaw / 45f), 8)];
        }
    }

    static String plain(Component c) { return PlainTextComponentSerializer.plainText().serialize(c); }
}
