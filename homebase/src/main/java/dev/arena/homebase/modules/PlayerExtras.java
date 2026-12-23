package dev.arena.homebase.modules;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.destroystokyo.paper.profile.ProfileProperty;
import dev.arena.homebase.core.*;
import io.papermc.paper.event.player.AsyncChatEvent;
import io.papermc.paper.scoreboard.numbers.NumberFormat;
import java.util.*;
import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.block.*;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.type.Slab;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.BookMeta;
import org.bukkit.scoreboard.*;

/** Player features added in 1.1 (the former "Coming soon" entries plus Trash, Portable crafting and Death coordinates). */
public final class PlayerExtras {
    private PlayerExtras() {}

    /** Nicknames (from /nick) floating above heads; the real name tag is hidden with a scoreboard team. */
    public static class OverheadNicks extends Mod {
        private final Map<UUID, TextDisplay> tags = new HashMap<>();
        private Team hide() {
            Scoreboard sb = Bukkit.getScoreboardManager().getMainScoreboard();
            Team t = sb.getTeam("hb_nicks");
            if (t == null) { t = sb.registerNewTeam("hb_nicks"); t.setOption(Team.Option.NAME_TAG_VISIBILITY, Team.OptionStatus.NEVER); }
            return t;
        }
        private void update(Player p) {
            remove(p);
            String nick = hb.store.getString(hb.store.p(p.getUniqueId(), "nick"));
            if (nick == null || nick.isBlank() || p.getGameMode() == GameMode.SPECTATOR) { hide().removeEntry(p.getName()); return; }
            hide().addEntry(p.getName());
            TextDisplay d = dev.arena.homebase.core.Platform.spawn(p.getLocation(), TextDisplay.class, t -> {
                t.text(Ui.mm(s("format"), Map.of("nick", nick, "name", p.getName())));
                t.setBillboard(Display.Billboard.CENTER);
                t.setPersistent(false);
                t.setSeeThrough(false);
                t.setDefaultBackground(false);
                t.setTransformation(new org.bukkit.util.Transformation(new org.joml.Vector3f(0, 0.35f, 0), new org.joml.Quaternionf(), new org.joml.Vector3f(1, 1, 1), new org.joml.Quaternionf()));
            });
            p.addPassenger(d);
            p.hideEntity(hb, d);
            tags.put(p.getUniqueId(), d);
        }
        private void remove(Player p) { TextDisplay d = tags.remove(p.getUniqueId()); if (d != null && d.isValid()) d.remove(); }
        @Override protected void onStart() { for (Player p : Bukkit.getOnlinePlayers()) update(p); every(100, () -> { for (Player p : Bukkit.getOnlinePlayers()) { TextDisplay d = tags.get(p.getUniqueId()); if (d == null || !d.isValid() || !p.getPassengers().contains(d)) update(p); } }); }
        @Override protected void onStop() { for (TextDisplay d : tags.values()) if (d.isValid()) d.remove(); tags.clear(); Team t = Bukkit.getScoreboardManager().getMainScoreboard().getTeam("hb_nicks"); if (t != null) t.unregister(); }
        @EventHandler public void join(PlayerJoinEvent e) { later(5, () -> update(e.getPlayer())); }
        @EventHandler public void quit(PlayerQuitEvent e) { remove(e.getPlayer()); }
        @EventHandler public void world(PlayerChangedWorldEvent e) { later(2, () -> update(e.getPlayer())); }
        @EventHandler public void respawn(PlayerRespawnEvent e) { later(2, () -> update(e.getPlayer())); }
        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void cmd(PlayerCommandPreprocessEvent e) { if (e.getMessage().toLowerCase(Locale.ROOT).startsWith("/nick")) later(2, () -> update(e.getPlayer())); }
    }

    /** /skin <player> copies the skin of a player who is online (or one you used before); /skin reset. */
    public static class Skin extends Mod {
        @Override protected void onStart() {
            command("skin", null, (s, a) -> {
                Player p = Ui.player(s);
                if (a.length < 1) throw new IllegalArgumentException("/skin <online player> | /skin reset");
                if (a[0].equalsIgnoreCase("reset")) {
                    hb.store.set(hb.store.p(p.getUniqueId(), "skin"), null);
                    hb.store.set(hb.store.p(p.getUniqueId(), "skin_sig"), null);
                    Ui.ok(p, "Skin reset. Rejoin to see your own skin again.");
                    return;
                }
                Player from = Bukkit.getPlayerExact(a[0]);
                ProfileProperty tex = from == null ? null : textures(from.getPlayerProfile());
                if (tex == null && b("mojang_lookup")) {
                    PlayerProfile prof = Bukkit.createProfile(a[0]);
                    prof.update().thenAccept(done -> Bukkit.getScheduler().runTask(hb, () -> {
                        ProfileProperty t = textures(done);
                        if (t == null || !p.isOnline()) { if (p.isOnline()) Ui.err(p, "No skin found for " + a[0]); return; }
                        apply(p, t);
                    }));
                    Ui.info(p, "Looking up " + a[0] + "'s skin...");
                    return;
                }
                if (tex == null) throw new IllegalArgumentException(a[0] + " has to be online so their skin can be copied.");
                apply(p, tex);
            });
        }
        static ProfileProperty textures(PlayerProfile prof) {
            if (prof == null) return null;
            for (ProfileProperty pp : prof.getProperties()) if (pp.getName().equals("textures")) return pp;
            return null;
        }
        private void apply(Player p, ProfileProperty tex) {
            PlayerProfile prof = p.getPlayerProfile();
            prof.removeProperty("textures");
            prof.setProperty(new ProfileProperty("textures", tex.getValue(), tex.getSignature()));
            p.setPlayerProfile(prof);
            hb.store.set(hb.store.p(p.getUniqueId(), "skin"), tex.getValue());
            hb.store.set(hb.store.p(p.getUniqueId(), "skin_sig"), tex.getSignature());
            Ui.ok(p, "Skin changed.");
        }
        @EventHandler
        public void join(PlayerJoinEvent e) {
            Player p = e.getPlayer();
            String v = hb.store.getString(hb.store.p(p.getUniqueId(), "skin"));
            if (v == null) return;
            String sig = hb.store.getString(hb.store.p(p.getUniqueId(), "skin_sig"));
            later(2, () -> { if (p.isOnline()) { PlayerProfile prof = p.getPlayerProfile(); prof.setProperty(new ProfileProperty("textures", v, sig)); p.setPlayerProfile(prof); } });
        }
    }

    /** /teams create|invite|join|leave|chat|sethome|home|list: team chat, team homes and no friendly fire. */
    public static class Teams extends Mod {
        private final Map<UUID, String> invites = new HashMap<>();
        private final Set<UUID> chatting = new HashSet<>();
        private String team(UUID id) { return hb.store.getString(hb.store.p(id, "team")); }
        private List<String> members(String t) { return hb.store.getList("teams." + t + ".members"); }
        @Override protected void onStart() {
            command("teams", null, (s, a) -> {
                Player p = Ui.player(s);
                String sub = a.length == 0 ? "info" : a[0].toLowerCase(Locale.ROOT);
                String mine = team(p.getUniqueId());
                switch (sub) {
                    case "create" -> {
                        if (a.length < 2) throw new IllegalArgumentException("/teams create <name>");
                        if (mine != null) throw new IllegalStateException("Leave your team first.");
                        String t = a[1].toLowerCase(Locale.ROOT);
                        if (!t.matches("[a-z0-9_]{2,16}")) throw new IllegalArgumentException("Team names: 2-16 letters, numbers or _");
                        if (hb.store.get("teams." + t + ".owner") != null) throw new IllegalArgumentException("That team exists.");
                        hb.store.set("teams." + t + ".owner", p.getUniqueId().toString());
                        hb.store.set("teams." + t + ".members", new ArrayList<>(List.of(p.getUniqueId().toString())));
                        hb.store.set(hb.store.p(p.getUniqueId(), "team"), t);
                        Ui.ok(p, "Created team " + t + ". /teams invite <player>");
                    }
                    case "invite" -> {
                        if (mine == null || a.length < 2) throw new IllegalArgumentException("/teams invite <player> (you need a team)");
                        if (members(mine).size() >= i("max_size")) throw new IllegalStateException("Your team is full (" + i("max_size") + ").");
                        Player t = Ui.online(a[1]);
                        invites.put(t.getUniqueId(), mine);
                        t.sendMessage(Component.text(p.getName() + " invited you to team " + mine + ". /teams join " + mine, Ui.WARN));
                        Ui.ok(p, "Invited " + t.getName());
                    }
                    case "join" -> {
                        String t = a.length > 1 ? a[1].toLowerCase(Locale.ROOT) : invites.get(p.getUniqueId());
                        if (t == null || !t.equals(invites.get(p.getUniqueId()))) throw new IllegalStateException("You weren't invited to that team.");
                        if (mine != null) throw new IllegalStateException("Leave your team first.");
                        List<String> m = members(t); m.add(p.getUniqueId().toString());
                        hb.store.set("teams." + t + ".members", m);
                        hb.store.set(hb.store.p(p.getUniqueId(), "team"), t);
                        invites.remove(p.getUniqueId());
                        say(t, p.getName() + " joined the team.");
                    }
                    case "leave" -> {
                        if (mine == null) throw new IllegalStateException("You're not in a team.");
                        List<String> m = members(mine); m.remove(p.getUniqueId().toString());
                        hb.store.set(hb.store.p(p.getUniqueId(), "team"), null);
                        if (m.isEmpty()) hb.store.set("teams." + mine, null); else hb.store.set("teams." + mine + ".members", m);
                        Ui.ok(p, "You left " + mine + ".");
                    }
                    case "chat", "c" -> {
                        if (mine == null) throw new IllegalStateException("You're not in a team.");
                        if (a.length > 1) say(mine, p.getName() + ": " + String.join(" ", Arrays.copyOfRange(a, 1, a.length)));
                        else { if (!chatting.remove(p.getUniqueId())) chatting.add(p.getUniqueId()); Ui.ok(p, "Team chat " + (chatting.contains(p.getUniqueId()) ? "on" : "off")); }
                    }
                    case "sethome" -> { if (mine == null) throw new IllegalStateException("You're not in a team."); hb.store.set("teams." + mine + ".home", p.getLocation()); say(mine, p.getName() + " set the team home."); }
                    case "home" -> {
                        if (mine == null || !(hb.store.get("teams." + mine + ".home") instanceof Location l) || l.getWorld() == null) throw new IllegalStateException("No team home.");
                        if (hb.tags.tagged(p.getUniqueId())) throw new IllegalStateException("Not while in combat.");
                        p.teleportAsync(l);
                    }
                    case "list" -> Ui.info(p, "Teams: " + (hb.store.keys("teams").isEmpty() ? "none" : String.join(", ", hb.store.keys("teams"))));
                    default -> {
                        if (mine == null) { Ui.info(p, "/teams create <name> · join · list"); return; }
                        List<String> names = new ArrayList<>();
                        for (String id : members(mine)) { String n = Bukkit.getOfflinePlayer(UUID.fromString(id)).getName(); names.add(n == null ? "?" : n); }
                        Ui.info(p, "Team " + mine + ": " + String.join(", ", names) + " · /teams invite|leave|chat|sethome|home");
                    }
                }
            });
        }
        private void say(String t, String msg) {
            for (String id : members(t)) { Player m = Bukkit.getPlayer(UUID.fromString(id)); if (m != null) m.sendMessage(Component.text("[" + t + "] " + msg, Ui.ACCENTS.get("aqua"))); }
        }
        @EventHandler(ignoreCancelled = true, priority = EventPriority.LOWEST)
        public void chat(AsyncChatEvent e) {
            if (!chatting.contains(e.getPlayer().getUniqueId())) return;
            String t = team(e.getPlayer().getUniqueId());
            if (t == null) return;
            e.setCancelled(true);
            String msg = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(e.message());
            Bukkit.getScheduler().runTask(hb, () -> say(t, e.getPlayer().getName() + ": " + msg));
        }
        @EventHandler(ignoreCancelled = true)
        public void ff(EntityDamageByEntityEvent e) {
            if (b("friendly_fire") || !(e.getEntity() instanceof Player v)) return;
            Entity src = e.getDamager() instanceof Projectile pr && pr.getShooter() instanceof Entity sh ? sh : e.getDamager();
            if (!(src instanceof Player a) || a.equals(v)) return;
            String ta = team(a.getUniqueId());
            if (ta != null && ta.equals(team(v.getUniqueId()))) e.setCancelled(true);
        }
    }

    /** Marks players AFK after a while without moving (shown in tab), optional kick; /afk to set it yourself. */
    public static class Afk extends Mod {
        private final Map<UUID, Long> last = new HashMap<>();
        private final Set<UUID> afk = new HashSet<>();
        private void active(Player p) {
            last.put(p.getUniqueId(), System.currentTimeMillis());
            if (afk.remove(p.getUniqueId())) { mark(p, false); }
        }
        private void mark(Player p, boolean on) {
            hb.refreshName(p);
            if (on) p.playerListName((p.playerListName() == null ? Component.text(p.getName()) : p.playerListName()).append(Component.text(" AFK", Ui.DIM)));
            if (b("announce")) Bukkit.getServer().sendMessage(Component.text(p.getName() + (on ? " is now AFK" : " is back"), Ui.GREY));
        }
        @Override protected void onStart() {
            command("afk", null, (s, a) -> { Player p = Ui.player(s); if (afk.add(p.getUniqueId())) mark(p, true); else active(p); });
            every(100, () -> {
                long now = System.currentTimeMillis();
                for (Player p : Bukkit.getOnlinePlayers()) {
                    long idle = now - last.computeIfAbsent(p.getUniqueId(), k -> now);
                    if (!afk.contains(p.getUniqueId()) && idle > i("minutes") * 60_000L) { afk.add(p.getUniqueId()); mark(p, true); }
                    if (i("kick_minutes") > 0 && idle > i("kick_minutes") * 60_000L && !exempt(p)) p.kick(Component.text("Kicked for being AFK too long."));
                }
            });
        }
        @Override protected void onStop() { for (UUID id : afk) { Player p = Bukkit.getPlayer(id); if (p != null) hb.refreshName(p); } afk.clear(); }
        public boolean isAfk(UUID id) { return afk.contains(id); }
        @EventHandler(ignoreCancelled = true)
        public void move(PlayerMoveEvent e) { if (e.hasChangedBlock() || e.getFrom().getYaw() != e.getTo().getYaw()) active(e.getPlayer()); }
        @EventHandler public void chat(AsyncChatEvent e) { Player p = e.getPlayer(); Bukkit.getScheduler().runTask(hb, () -> active(p)); }
        @EventHandler public void quit(PlayerQuitEvent e) { last.remove(e.getPlayer().getUniqueId()); afk.remove(e.getPlayer().getUniqueId()); }
    }

    /** Right-click stairs or slabs with an empty hand (or /sit) to sit down. */
    public static class Sit extends Mod {
        private final Map<UUID, ArmorStand> seats = new HashMap<>();
        private void sit(Player p, Location at) {
            stand(p);
            ArmorStand a = dev.arena.homebase.core.Platform.spawn(at, ArmorStand.class, s -> { s.setInvisible(true); s.setMarker(true); s.setGravity(false); s.setInvulnerable(true); s.setPersistent(false); s.setSmall(true); });
            a.addPassenger(p);
            seats.put(p.getUniqueId(), a);
        }
        private void stand(Player p) { ArmorStand a = seats.remove(p.getUniqueId()); if (a != null && a.isValid()) { a.eject(); a.remove(); } }
        @Override protected void onStart() {
            command("sit", null, (s, a) -> {
                Player p = Ui.player(s);
                if (!p.isOnGround()) throw new IllegalStateException("Stand on the ground first.");
                sit(p, p.getLocation().add(0, -0.45, 0));
            });
        }
        @Override protected void onStop() { for (ArmorStand a : seats.values()) if (a.isValid()) { a.eject(); a.remove(); } seats.clear(); }
        @EventHandler(ignoreCancelled = true)
        public void click(PlayerInteractEvent e) {
            if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getHand() != EquipmentSlot.HAND || e.getClickedBlock() == null || e.getPlayer().isSneaking()) return;
            if (!e.getPlayer().getInventory().getItemInMainHand().getType().isAir()) return;
            Block b = e.getClickedBlock();
            boolean stairs = b.getBlockData() instanceof Stairs st && st.getHalf() == Bisected.Half.BOTTOM;
            boolean slab = b.getBlockData() instanceof Slab sl && sl.getType() == Slab.Type.BOTTOM;
            if (!stairs && !slab) return;
            if (b.getRelative(0, 1, 0).getType().isSolid() || e.getPlayer().getLocation().distanceSquared(b.getLocation().add(0.5, 0.5, 0.5)) > 9) return;
            e.setCancelled(true);
            sit(e.getPlayer(), b.getLocation().add(0.5, 0.05, 0.5));
        }
        @EventHandler public void dismount(EntityDismountEvent e) { if (e.getEntity() instanceof Player p && seats.containsKey(p.getUniqueId())) later(1, () -> stand(p)); }
        @EventHandler public void quit(PlayerQuitEvent e) { stand(e.getPlayer()); }
        @EventHandler public void brk(BlockBreakEvent e) { for (Map.Entry<UUID, ArmorStand> s : new ArrayList<>(seats.entrySet())) if (s.getValue().getLocation().getBlock().equals(e.getBlock())) { Player p = Bukkit.getPlayer(s.getKey()); if (p != null) stand(p); } }
    }

    /** A sidebar with live lines (MiniMessage; placeholders <player> <online> <tps> <ping> <kills> <deaths> <world>). */
    public static class Sidebar extends Mod {
        private final Map<UUID, Scoreboard> boards = new HashMap<>();
        private void draw(Player p) {
            Scoreboard sb = boards.computeIfAbsent(p.getUniqueId(), k -> {
                Scoreboard n = Bukkit.getScoreboardManager().getNewScoreboard();
                Objective o = n.registerNewObjective("hb_side", Criteria.DUMMY, Ui.mm(s("title")));
                o.setDisplaySlot(DisplaySlot.SIDEBAR);
                o.numberFormat(NumberFormat.blank());
                return n;
            });
            if (p.getScoreboard() != sb) {
                if (p.getScoreboard() != Bukkit.getScoreboardManager().getMainScoreboard() && !boards.containsValue(p.getScoreboard())) return;
                p.setScoreboard(sb);
            }
            Objective o = sb.getObjective("hb_side");
            if (o == null) return;
            o.displayName(Ui.mm(s("title")));
            List<String> lines = new ArrayList<>(); for (String ln : s("lines").split("\\|")) lines.add(ln.trim());
            Map<String, String> vars = Map.of("player", p.getName(), "online", String.valueOf(Bukkit.getOnlinePlayers().size()), "tps", Ui.tps(), "ping", String.valueOf(p.getPing()),
                "kills", String.valueOf(p.getStatistic(Statistic.PLAYER_KILLS)), "deaths", String.valueOf(p.getStatistic(Statistic.DEATHS)), "world", p.getWorld().getName());
            for (String entry : new ArrayList<>(sb.getEntries())) if (entry.startsWith("hb")) sb.resetScores(entry);
            for (int n = 0; n < Math.min(15, lines.size()); n++) {
                Score sc = o.getScore("hb" + n);
                sc.setScore(lines.size() - n);
                sc.customName(Ui.mm(lines.get(n), vars));
            }
        }
        @Override protected void onStart() { every(40, () -> { for (Player p : Bukkit.getOnlinePlayers()) draw(p); }); }
        @Override protected void onStop() {
            for (Player p : Bukkit.getOnlinePlayers()) if (boards.get(p.getUniqueId()) == p.getScoreboard()) p.setScoreboard(Bukkit.getScoreboardManager().getMainScoreboard());
            boards.clear();
        }
        @EventHandler public void quit(PlayerQuitEvent e) { boards.remove(e.getPlayer().getUniqueId()); }
    }

    /** A written book with your server's info, given on first join (and with /welcome). */
    public static class WelcomeBook extends Mod {
        ItemStack book() {
            ItemStack b = new ItemStack(Material.WRITTEN_BOOK);
            BookMeta m = (BookMeta) b.getItemMeta();
            m.title(Component.text(s("title")));
            m.author(Component.text(s("author")));
            List<Component> pages = new ArrayList<>();
            for (String page : s("pages").split("\\|")) pages.add(Ui.mm(page.trim()));
            m.pages(pages);
            b.setItemMeta(m);
            return b;
        }
        @EventHandler
        public void join(PlayerJoinEvent e) { if (!e.getPlayer().hasPlayedBefore() || b("every_join")) later(20, () -> { if (e.getPlayer().isOnline()) e.getPlayer().getInventory().addItem(book()); }); }
    }

    /** Chest shops: look at your chest and /shop sell <price item> <price amount> <amount>; others right-click to buy. */
    public static class PlayerShops extends Mod {
        private String key(Block b) { return "shops." + b.getWorld().getName() + "_" + b.getX() + "_" + b.getY() + "_" + b.getZ(); }
        @Override protected void onStart() {
            command("shop", null, (s, a) -> {
                Player p = Ui.player(s);
                Block b = p.getTargetBlockExact(5);
                if (b == null || !(b.getState() instanceof Chest)) throw new IllegalArgumentException("Look at your chest.");
                String sub = a.length == 0 ? "info" : a[0].toLowerCase(Locale.ROOT);
                switch (sub) {
                    case "sell" -> {
                        if (a.length < 4) throw new IllegalArgumentException("/shop sell <price item> <price amount> <amount per sale> (hold the item you sell)");
                        ItemStack goods = p.getInventory().getItemInMainHand();
                        if (goods.getType().isAir()) throw new IllegalArgumentException("Hold the item you want to sell.");
                        Material price = Material.matchMaterial(a[1]);
                        if (price == null) throw new IllegalArgumentException("Unknown item " + a[1]);
                        if (hb.store.keys("shops").stream().filter(k -> p.getUniqueId().toString().equals(hb.store.getString("shops." + k + ".owner"))).count() >= i("max_shops") && !exempt(p))
                            throw new IllegalStateException("You already have " + i("max_shops") + " shops.");
                        String k = key(b);
                        hb.store.set(k + ".owner", p.getUniqueId().toString());
                        hb.store.set(k + ".goods", goods.getType().name());
                        hb.store.set(k + ".amount", Math.max(1, Math.min(64, Integer.parseInt(a[3]))));
                        hb.store.set(k + ".price", price.name());
                        hb.store.set(k + ".cost", Math.max(1, Math.min(64, Integer.parseInt(a[2]))));
                        Ui.ok(p, "Shop made: " + a[3] + " " + goods.getType().name().toLowerCase(Locale.ROOT) + " for " + a[2] + " " + price.name().toLowerCase(Locale.ROOT) + ". Keep the chest stocked.");
                    }
                    case "remove" -> {
                        String owner = hb.store.getString(key(b) + ".owner");
                        if (owner == null) throw new IllegalArgumentException("That chest isn't a shop.");
                        if (!owner.equals(p.getUniqueId().toString()) && !exempt(p)) throw new IllegalStateException("Not your shop.");
                        hb.store.set(key(b), null);
                        Ui.ok(p, "Shop removed.");
                    }
                    default -> Ui.info(p, describe(b));
                }
            });
        }
        private String describe(Block b) {
            String k = key(b);
            if (hb.store.getString(k + ".owner") == null) return "Not a shop. /shop sell <price item> <price amount> <amount>";
            String owner = Bukkit.getOfflinePlayer(UUID.fromString(hb.store.getString(k + ".owner"))).getName();
            return owner + "'s shop: " + hb.store.getInt(k + ".amount", 1) + " " + hb.store.getString(k + ".goods").toLowerCase(Locale.ROOT) + " for " + hb.store.getInt(k + ".cost", 1) + " " + hb.store.getString(k + ".price").toLowerCase(Locale.ROOT);
        }
        @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
        public void open(PlayerInteractEvent e) {
            if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getClickedBlock() == null || !(e.getClickedBlock().getState() instanceof Chest chest)) return;
            String k = key(e.getClickedBlock());
            String owner = hb.store.getString(k + ".owner");
            Player p = e.getPlayer();
            if (owner == null || owner.equals(p.getUniqueId().toString()) || e.getHand() != EquipmentSlot.HAND) return;
            e.setCancelled(true);
            Material goods = Material.matchMaterial(hb.store.getString(k + ".goods")), price = Material.matchMaterial(hb.store.getString(k + ".price"));
            int amount = hb.store.getInt(k + ".amount", 1), cost = hb.store.getInt(k + ".cost", 1);
            if (goods == null || price == null) return;
            if (!p.isSneaking()) { Ui.info(p, describe(e.getClickedBlock()) + " · sneak + right-click to buy"); return; }
            Inventory stock = chest.getInventory();
            if (!stock.containsAtLeast(new ItemStack(goods), amount)) { Ui.err(p, "Out of stock."); return; }
            if (!p.getInventory().containsAtLeast(new ItemStack(price), cost)) { Ui.err(p, "You need " + cost + " " + price.name().toLowerCase(Locale.ROOT) + "."); return; }
            if (stock.firstEmpty() < 0) { Ui.err(p, "The shop chest is full."); return; }
            p.getInventory().removeItem(new ItemStack(price, cost));
            stock.addItem(new ItemStack(price, cost));
            stock.removeItem(new ItemStack(goods, amount));
            p.getInventory().addItem(new ItemStack(goods, amount)).values().forEach(l -> p.getWorld().dropItem(p.getLocation(), l));
            Ui.ok(p, "Bought " + amount + " " + goods.name().toLowerCase(Locale.ROOT) + ".");
        }
        @EventHandler(ignoreCancelled = true)
        public void brk(BlockBreakEvent e) {
            String owner = hb.store.getString(key(e.getBlock()) + ".owner");
            if (owner == null) return;
            if (!owner.equals(e.getPlayer().getUniqueId().toString()) && !exempt(e.getPlayer())) { e.setCancelled(true); return; }
            hb.store.set(key(e.getBlock()), null);
        }
        @EventHandler(ignoreCancelled = true) public void boom(EntityExplodeEvent e) { e.blockList().removeIf(b -> hb.store.getString(key(b) + ".owner") != null); }
    }

    /** /pv [number]: extra private storage pages saved by Homebase. */
    public static class PrivateVaults extends Mod {
        private static final class Vault implements InventoryHolder {
            final UUID owner; final int n; Inventory inv;
            Vault(UUID owner, int n) { this.owner = owner; this.n = n; }
            @Override public Inventory getInventory() { return inv; }
        }
        @Override protected void onStart() {
            command("pv", null, (s, a) -> {
                Player p = Ui.player(s);
                int n = a.length > 0 ? Integer.parseInt(a[0]) : 1;
                UUID owner = p.getUniqueId();
                if (a.length > 1 && p.hasPermission("homebase.staff")) { OfflinePlayer t = dev.arena.homebase.core.Platform.cached(a[1]); if (t != null) owner = t.getUniqueId(); }
                if (n < 1 || n > i("vaults")) throw new IllegalArgumentException("Vaults: 1-" + i("vaults"));
                if (hb.tags.tagged(p.getUniqueId()) && !exempt(p)) throw new IllegalStateException("Not while in combat.");
                Vault v = new Vault(owner, n);
                Inventory inv = dev.arena.homebase.core.Platform.inventory(v, i("rows") * 9, Component.text("Vault " + n));
                v.inv = inv;
                Object raw = hb.store.get(hb.store.p(owner, "vault." + n));
                if (raw instanceof List<?> l) for (int k = 0; k < Math.min(inv.getSize(), l.size()); k++) if (l.get(k) instanceof ItemStack it) inv.setItem(k, it);
                p.openInventory(inv);
            });
        }
        @EventHandler
        public void close(InventoryCloseEvent e) {
            if (e.getInventory().getHolder() instanceof Vault v) hb.store.set(hb.store.p(v.owner, "vault." + v.n), Arrays.asList(e.getInventory().getContents()));
        }
    }

    /** /trash opens a bin; whatever you leave inside is deleted when you close it. */
    public static class Trash extends Mod {
        private static final class Bin implements InventoryHolder { Inventory inv; @Override public Inventory getInventory() { return inv; } }
        @Override protected void onStart() {
            command("trash", null, (s, a) -> {
                Player p = Ui.player(s);
                Bin b = new Bin();
                b.inv = dev.arena.homebase.core.Platform.inventory(b, 36, Component.text("Trash: items here are deleted"));
                p.openInventory(b.inv);
            });
        }
        @EventHandler public void close(InventoryCloseEvent e) { if (e.getInventory().getHolder() instanceof Bin) e.getInventory().clear(); }
    }

    /** /craft, /anvil, /stonecutter, /smithing and /enderchest without the block. */
    public static class PortableCrafting extends Mod {
        @Override protected void onStart() {
            command("craft", null, (s, a) -> Ui.player(s).openWorkbench(null, true));
            command("anvil", null, (s, a) -> { if (!b("anvil")) throw new IllegalStateException("Portable anvils are off."); Ui.player(s).openAnvil(null, true); });
            command("stonecutter", null, (s, a) -> Ui.player(s).openStonecutter(null, true));
            command("smithing", null, (s, a) -> Ui.player(s).openSmithingTable(null, true));
            command("enderchest", null, (s, a) -> { if (!b("enderchest")) throw new IllegalStateException("Portable ender chests are off."); Player p = Ui.player(s); p.openInventory(p.getEnderChest()); });
        }
    }

    /** Tells players where they died (only them, or their team too). */
    public static class DeathCoords extends Mod {
        @EventHandler(priority = EventPriority.MONITOR)
        public void death(PlayerDeathEvent e) {
            Player p = e.getEntity();
            Location l = p.getLocation();
            String where = "You died at " + l.getBlockX() + ", " + l.getBlockY() + ", " + l.getBlockZ() + " in " + l.getWorld().getName();
            later(1, () -> { if (p.isOnline()) p.sendMessage(Component.text(where, Ui.WARN)); });
        }
    }

    /** /bounty <player> <amount>: put diamonds (or the set currency) on someone's head; whoever kills them collects it. */
    public static class Bounties extends Mod {
        private Material currency() { Material m = Material.matchMaterial(s("currency")); return m == null ? Material.DIAMOND : m; }
        @Override protected void onStart() {
            command("bounty", null, (s, a) -> {
                Player p = Ui.player(s);
                if (a.length == 0 || a[0].equalsIgnoreCase("list")) {
                    List<String> lines = new ArrayList<>();
                    for (String id : hb.store.keys("bounties")) { String n = Bukkit.getOfflinePlayer(UUID.fromString(id)).getName(); lines.add((n == null ? "?" : n) + " " + hb.store.getInt("bounties." + id, 0)); }
                    Ui.info(p, "Bounties (" + currency().name().toLowerCase(Locale.ROOT) + "): " + (lines.isEmpty() ? "none" : String.join(" · ", lines)) + " · /bounty <player> <amount>");
                    return;
                }
                if (a.length < 2) throw new IllegalArgumentException("/bounty <player> <amount>");
                Player t = Ui.online(a[0]);
                if (t.equals(p)) throw new IllegalArgumentException("Not on yourself.");
                int n = Integer.parseInt(a[1]);
                if (n < i("min")) throw new IllegalArgumentException("Smallest bounty is " + i("min") + ".");
                if (!p.getInventory().containsAtLeast(new ItemStack(currency()), n)) throw new IllegalStateException("You need " + n + " " + currency().name().toLowerCase(Locale.ROOT) + ".");
                for (int left = n; left > 0; left -= currency().getMaxStackSize()) p.getInventory().removeItem(new ItemStack(currency(), Math.min(left, currency().getMaxStackSize())));
                int total = hb.store.getInt("bounties." + t.getUniqueId(), 0) + n;
                hb.store.set("bounties." + t.getUniqueId(), total);
                Bukkit.getServer().sendMessage(Component.text("☠ " + p.getName() + " put " + n + " " + currency().name().toLowerCase(Locale.ROOT) + " on " + t.getName() + "'s head (total " + total + ")", Ui.WARN));
            });
        }
        @EventHandler(priority = EventPriority.MONITOR)
        public void death(PlayerDeathEvent e) {
            Player v = e.getEntity(), k = v.getKiller();
            int n = hb.store.getInt("bounties." + v.getUniqueId(), 0);
            if (n <= 0 || k == null || k.equals(v)) return;
            hb.store.set("bounties." + v.getUniqueId(), null);
            int left = n;
            while (left > 0) { int stack = Math.min(left, currency().getMaxStackSize()); k.getInventory().addItem(new ItemStack(currency(), stack)).values().forEach(l -> k.getWorld().dropItem(k.getLocation(), l)); left -= stack; }
            Bukkit.getServer().sendMessage(Component.text("☠ " + k.getName() + " collected the " + n + " " + currency().name().toLowerCase(Locale.ROOT) + " bounty on " + v.getName(), Ui.WARN));
        }
    }
}
