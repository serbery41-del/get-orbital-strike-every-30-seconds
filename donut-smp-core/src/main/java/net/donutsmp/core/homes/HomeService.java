package net.donutsmp.core.homes;

import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.input.SingleOptionDialogInput;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import net.donutsmp.core.DonutSMPCore;
import net.donutsmp.core.config.Messages;
import net.donutsmp.core.dialogue.Dialogs;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.permissions.PermissionAttachmentInfo;

/**
 * Homes (dialogue list + teleport/delete), TPA requests with accept/deny dialogues and stand-still
 * warmups, /spawn, and /rtp with asynchronous safe-location search (dimension choice dialogue).
 */
public final class HomeService implements Listener {
    public record Home(long id, String name, String world, double x, double y, double z, float yaw, float pitch) {
        public Location location() {
            World w = Bukkit.getWorld(world);
            if (w == null) w = Bukkit.getWorlds().isEmpty() ? null : Bukkit.getWorlds().get(0);
            return w == null ? null : new Location(w, x, y, z, yaw, pitch);
        }
    }

    private record TpaRequest(UUID from, boolean here, long expiresAt) {}
    private record PendingTeleport(Location from, long executeAtMs) {}

    private final DonutSMPCore plugin;
    private final Map<UUID, TpaRequest> pendingTpa = new ConcurrentHashMap<>();
    private final Map<UUID, PendingTeleport> pendingTeleports = new ConcurrentHashMap<>();

    public HomeService(DonutSMPCore plugin) {
        this.plugin = plugin;
    }

    // ---------------------------------------------------------------- DB (blocking)

    private List<Home> listHomes(UUID owner) {
        try {
            return plugin.db().tx(c -> {
                List<Home> out = new ArrayList<>();
                try (PreparedStatement ps = c.prepareStatement("SELECT * FROM homes WHERE owner_uuid = ? ORDER BY name")) {
                    ps.setString(1, owner.toString());
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) out.add(new Home(rs.getLong("id"), rs.getString("name"), rs.getString("world"),
                            rs.getDouble("x"), rs.getDouble("y"), rs.getDouble("z"), rs.getFloat("yaw"), rs.getFloat("pitch")));
                    }
                }
                return out;
            });
        } catch (SQLException e) {
            plugin.getLogger().warning("Home list failed: " + e.getMessage());
            return List.of();
        }
    }

    private Home getHome(UUID owner, String name) {
        for (Home h : listHomes(owner)) if (h.name().equalsIgnoreCase(name)) return h;
        return null;
    }

    private void upsertHome(UUID owner, String name, Location loc) throws SQLException {
        plugin.db().tx(c -> {
            try (PreparedStatement del = c.prepareStatement("DELETE FROM homes WHERE owner_uuid = ? AND LOWER(name) = LOWER(?)")) {
                del.setString(1, owner.toString());
                del.setString(2, name);
                del.executeUpdate();
            }
            try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO homes (owner_uuid, name, world, x, y, z, yaw, pitch, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
                ps.setString(1, owner.toString());
                ps.setString(2, name);
                ps.setString(3, loc.getWorld().getName());
                ps.setDouble(4, loc.getX());
                ps.setDouble(5, loc.getY());
                ps.setDouble(6, loc.getZ());
                ps.setFloat(7, loc.getYaw());
                ps.setFloat(8, loc.getPitch());
                ps.setLong(9, System.currentTimeMillis());
                ps.executeUpdate();
            }
            return null;
        });
    }

    private boolean deleteHome(UUID owner, String name) {
        try {
            return plugin.db().tx(c -> {
                try (PreparedStatement ps = c.prepareStatement("DELETE FROM homes WHERE owner_uuid = ? AND LOWER(name) = LOWER(?)")) {
                    ps.setString(1, owner.toString());
                    ps.setString(2, name);
                    return ps.executeUpdate() > 0;
                }
            });
        } catch (SQLException e) {
            plugin.getLogger().warning("Home delete failed: " + e.getMessage());
            return false;
        }
    }

    public int homeLimit(Player p) {
        int limit = plugin.cfg().homesDefaultLimit;
        for (PermissionAttachmentInfo perm : p.getEffectivePermissions()) {
            String node = perm.getPermission().toLowerCase(Locale.ROOT);
            if (node.startsWith("donutsmp.homes.")) {
                try {
                    limit = Math.max(limit, Integer.parseInt(node.substring("donutsmp.homes.".length())));
                } catch (NumberFormatException ignored) {}
            }
        }
        return limit;
    }

    // ---------------------------------------------------------------- homes

    public void setHomeCommand(Player p, String[] args) {
        String name = args.length >= 1 ? args[0] : "home";
        if (name.length() > 24) {
            Messages.send(p, "<" + Messages.RED + ">Home names are limited to 24 characters.</" + Messages.RED + ">");
            return;
        }
        Location loc = p.getLocation().clone();
        plugin.async(() -> {
            List<Home> homes = listHomes(p.getUniqueId());
            boolean exists = homes.stream().anyMatch(h -> h.name().equalsIgnoreCase(name));
            int limit = homeLimit(p);
            if (!exists && homes.size() >= limit) {
                plugin.onPlayer(p, () -> Messages.send(p, "<" + Messages.RED + ">Home limit reached (" + limit + "). Delete one with /delhome first.</" + Messages.RED + ">"));
                return;
            }
            try {
                upsertHome(p.getUniqueId(), name, loc);
                plugin.onPlayer(p, () -> {
                    if (!p.isOnline()) return;
                    p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.5f, 1.4f);
                    Messages.send(p, "<" + Messages.GREEN + ">Home <white>" + name + "</white> set here.</" + Messages.GREEN + ">");
                });
            } catch (SQLException e) {
                plugin.getLogger().warning("sethome failed: " + e.getMessage());
                plugin.onPlayer(p, () -> Messages.send(p, "<" + Messages.RED + ">Could not save that home.</" + Messages.RED + ">"));
            }
        });
    }

    public void homeCommand(Player p, String[] args) {
        if (args.length >= 1) {
            plugin.async(() -> {
                Home home = getHome(p.getUniqueId(), args[0]);
                plugin.onPlayer(p, () -> {
                    if (!p.isOnline()) return;
                    if (home == null) {
                        plugin.dialogues().error(p, "No home named " + args[0] + ".");
                        return;
                    }
                    teleportTo(p, home.location(), "home <white>" + home.name() + "</white>");
                });
            });
            return;
        }
        openHomes(p);
    }

    public void delHomeCommand(Player p, String[] args) {
        if (args.length < 1) {
            Messages.send(p, "<" + Messages.RED + ">Usage: /delhome <name></" + Messages.RED + ">");
            return;
        }
        plugin.async(() -> {
            boolean ok = deleteHome(p.getUniqueId(), args[0]);
            plugin.onPlayer(p, () -> Messages.send(p, ok
                ? "<" + Messages.GREEN + ">Deleted home <white>" + args[0] + "</white>.</" + Messages.GREEN + ">"
                : "<" + Messages.RED + ">No home named " + args[0] + ".</" + Messages.RED + ">"));
        });
    }

    public void teleportTo(Player p, Location dest, String label) {
        if (dest == null || dest.getWorld() == null) {
            plugin.dialogues().error(p, "That destination's world is unavailable.");
            return;
        }
        if (plugin.combat().isTagged(p.getUniqueId())) {
            plugin.dialogues().error(p, "You can't teleport while combat tagged.");
            return;
        }
        p.teleport(dest);
        p.playSound(p.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 0.5f, 1.2f);
        Messages.actionBar(p, "<gray>Teleported to " + label + "</gray>");
    }

    public void openHomes(Player p) {
        plugin.async(() -> {
            List<Home> homes = listHomes(p.getUniqueId());
            plugin.onPlayer(p, () -> {
                if (!p.isOnline()) return;
                Dialogs d = plugin.dialogues().dialogs();
                int limit = homeLimit(p);
                List<DialogBody> body = List.of(Dialogs.text("<gray>" + homes.size() + "/" + limit + " homes · click to teleport</gray>"));
                List<DialogInput> inputs = List.of(DialogInput.text("name", Messages.mm("<gray>New home name</gray>"))
                    .width(Dialogs.WIDE).maxLength(24).initial("home").build());
                UUID token = plugin.dialogues().freshToken(p.getUniqueId());
                List<ActionButton> buttons = new ArrayList<>();
                for (Home home : homes) {
                    buttons.add(d.button(p, Messages.mm("<white>" + home.name() + "</white> <dark_gray>(" + home.world() + ")</dark_gray>"),
                        Messages.mm("<gray>Teleport</gray>"), Dialogs.W, (pl, v) -> {
                            if (plugin.combat().isTagged(pl.getUniqueId())) { plugin.dialogues().error(pl, "You can't teleport while combat tagged."); return; }
                            pl.closeDialog();
                            teleportTo(pl, home.location(), "home <white>" + home.name() + "</white>");
                        }));
                    buttons.add(d.button(p, Messages.mm("<" + Messages.RED + ">Delete</" + Messages.RED + ">"), null, Dialogs.W, (pl, v) -> {
                        if (!plugin.dialogues().consume(pl.getUniqueId(), token)) { plugin.dialogues().error(pl, "This dialog has expired."); return; }
                        plugin.async(() -> {
                            deleteHome(pl.getUniqueId(), home.name());
                            plugin.onPlayer(pl, () -> openHomes(pl));
                        });
                    }));
                }
                buttons.add(d.button(p, Messages.mm("<" + Messages.GREEN + "><bold>Set home here</bold></" + Messages.GREEN + ">"),
                    Messages.mm("<gray>Uses the name above</gray>"), Dialogs.W, (pl, v) -> {
                        String name = v.getText("name") == null || v.getText("name").isBlank() ? "home" : v.getText("name").trim();
                        pl.closeDialog();
                        setHomeCommand(pl, new String[]{name});
                    }));
                var dialog = d.multi(Messages.mm("<" + Messages.PINK + "><bold>Homes</bold></" + Messages.PINK + ">"), body, inputs, buttons, 2, d.close(p));
                plugin.dialogues().open(p, dialog);
            });
        });
    }

    // ---------------------------------------------------------------- spawn + tpa

    public void spawnCommand(Player p) {
        World overworld = Bukkit.getWorlds().stream().filter(w -> w.getEnvironment() == World.Environment.NORMAL).findFirst().orElse(null);
        if (overworld == null && !Bukkit.getWorlds().isEmpty()) overworld = Bukkit.getWorlds().get(0);
        if (overworld == null) return;
        teleportTo(p, overworld.getSpawnLocation(), "spawn");
    }

    public void tpaCommand(Player p, String targetName, boolean here) {
        Player target = Bukkit.getPlayerExact(targetName);
        if (target == null || !target.isOnline()) {
            Messages.send(p, "<" + Messages.RED + ">Player not found (must be online): " + targetName + "</" + Messages.RED + ">");
            return;
        }
        if (target.equals(p)) {
            Messages.send(p, "<" + Messages.RED + ">You can't teleport to yourself.</" + Messages.RED + ">");
            return;
        }
        if (plugin.combat().isTagged(p.getUniqueId())) {
            Messages.send(p, "<" + Messages.RED + ">You can't teleport while combat tagged.</" + Messages.RED + ">");
            return;
        }
        pendingTpa.put(target.getUniqueId(), new TpaRequest(p.getUniqueId(), here, System.currentTimeMillis() + 30000));
        Messages.send(p, "<gray>Teleport request sent to <white>" + target.getName() + "</white> (expires in 30s).</gray>");
        openTpaPrompt(target, p, here);
    }

    private void openTpaPrompt(Player target, Player from, boolean here) {
        Dialogs d = plugin.dialogues().dialogs();
        UUID token = plugin.dialogues().freshToken(target.getUniqueId());
        String what = here ? "<white>" + from.getName() + "</white><gray> wants you to teleport to them.</gray>"
            : "<white>" + from.getName() + "</white><gray> wants to teleport to you.</gray>";
        List<ActionButton> buttons = List.of(
            d.button(target, Messages.mm("<" + Messages.GREEN + "><bold>Accept</bold></" + Messages.GREEN + ">"), null, Dialogs.W, (pl, v) -> {
                if (!plugin.dialogues().consume(pl.getUniqueId(), token)) { plugin.dialogues().error(pl, "This request has expired."); return; }
                acceptTpa(pl, from, here);
            }),
            d.button(target, Messages.mm("<" + Messages.RED + ">Deny</" + Messages.RED + ">"), null, Dialogs.W, (pl, v) -> {
                if (!plugin.dialogues().consume(pl.getUniqueId(), token)) { plugin.dialogues().error(pl, "This request has expired."); return; }
                pendingTpa.remove(pl.getUniqueId());
                pl.closeDialog();
                Messages.send(pl, "<gray>Teleport request denied.</gray>");
                if (from.isOnline()) Messages.send(from, "<" + Messages.RED + pl.getName() + " denied your teleport request.</" + Messages.RED + ">");
            }));
        var dialog = d.multi(Messages.mm("<" + Messages.PINK + "><bold>Teleport request</bold></" + Messages.PINK + ">"),
            List.of(Dialogs.text(what + "\n<gray>Accepting starts a 1-second stand-still warmup.</gray>")),
            List.<DialogInput>of(), buttons, 2, d.close(target));
        plugin.dialogues().open(target, dialog);
        Messages.send(target, "<" + Messages.CYAN + ">" + from.getName() + " sent a teleport request — use the dialog (or /tpa accept not supported; dialog only).</" + Messages.CYAN + ">");
    }

    private void acceptTpa(Player target, Player from, boolean here) {
        TpaRequest req = pendingTpa.remove(target.getUniqueId());
        if (req == null || System.currentTimeMillis() > req.expiresAt()) {
            plugin.dialogues().error(target, "That request has expired.");
            return;
        }
        Player mover = here ? target : from;
        Player anchor = here ? from : target;
        if (!mover.isOnline() || !anchor.isOnline()) return;
        if (plugin.combat().isTagged(mover.getUniqueId())) {
            plugin.dialogues().error(mover, "You can't teleport while combat tagged.");
            return;
        }
        target.closeDialog();
        pendingTeleports.put(mover.getUniqueId(), new PendingTeleport(mover.getLocation().clone(), System.currentTimeMillis() + 1000));
        Messages.actionBar(mover, "<gray>Teleporting in 1s — don't move…</gray>");
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            PendingTeleport pending = pendingTeleports.remove(mover.getUniqueId());
            if (pending == null || !mover.isOnline() || !anchor.isOnline()) return;
            mover.teleport(anchor.getLocation());
            mover.playSound(mover.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 0.5f, 1.2f);
            Messages.actionBar(mover, "<gray>Teleported.</gray>");
            Messages.actionBar(anchor, "<gray>" + mover.getName() + " arrived.</gray>");
        }, 20L);
    }

    @EventHandler
    public void onMove(PlayerMoveEvent e) {
        PendingTeleport pending = pendingTeleports.get(e.getPlayer().getUniqueId());
        if (pending == null) return;
        if (e.getTo().distanceSquared(pending.from()) > 1.0) {
            pendingTeleports.remove(e.getPlayer().getUniqueId());
            Messages.actionBar(e.getPlayer(), "<" + Messages.RED + ">Teleport cancelled — you moved.</" + Messages.RED + ">");
        }
    }

    public void startTasks() {
        Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            long now = System.currentTimeMillis();
            pendingTpa.entrySet().removeIf(en -> en.getValue().expiresAt() < now);
        }, 200L, 200L);
    }

    // ---------------------------------------------------------------- rtp

    public void openRtp(Player p) {
        Dialogs d = plugin.dialogues().dialogs();
        List<SingleOptionDialogInput.OptionEntry> dims = List.of(
            SingleOptionDialogInput.OptionEntry.create("overworld", Messages.mm("<white>Overworld</white>"), true),
            SingleOptionDialogInput.OptionEntry.create("nether", Messages.mm("<white>Nether</white>"), false),
            SingleOptionDialogInput.OptionEntry.create("end", Messages.mm("<white>The End</white>"), false));
        UUID token = plugin.dialogues().freshToken(p.getUniqueId());
        List<ActionButton> buttons = List.of(d.button(p, Messages.mm("<" + Messages.GREEN + "><bold>Random teleport</bold></" + Messages.GREEN + ">"),
            Messages.mm("<gray>Safe-location search runs asynchronously</gray>"), Dialogs.W, (pl, v) -> {
                if (!plugin.dialogues().consume(pl.getUniqueId(), token)) { plugin.dialogues().error(pl, "This dialog has expired."); return; }
                String dim = v.getText("dimension") == null ? "overworld" : v.getText("dimension");
                pl.closeDialog();
                doRtp(pl, dim);
            }));
        var dialog = d.multi(Messages.mm("<" + Messages.PINK + "><bold>Random Teleport</bold></" + Messages.PINK + ">"),
            List.of(Dialogs.text("<gray>Pick a dimension — we'll find a safe spot " + plugin.cfg().rtpMinRadius + "–" + plugin.cfg().rtpMaxRadius + " blocks out.</gray>")),
            List.of(DialogInput.singleOption("dimension", Messages.mm("<gray>Dimension</gray>"), dims).width(Dialogs.WIDE).build()),
            buttons, 1, d.close(p));
        plugin.dialogues().open(p, dialog);
    }

    private World worldFor(String dimension) {
        return switch (dimension.toLowerCase(Locale.ROOT)) {
            case "nether" -> Bukkit.getWorlds().stream().filter(w -> w.getEnvironment() == World.Environment.NETHER).findFirst().orElse(null);
            case "end" -> Bukkit.getWorlds().stream().filter(w -> w.getEnvironment() == World.Environment.THE_END).findFirst().orElse(null);
            default -> Bukkit.getWorlds().stream().filter(w -> w.getEnvironment() == World.Environment.NORMAL).findFirst()
                .orElse(Bukkit.getWorlds().isEmpty() ? null : Bukkit.getWorlds().get(0));
        };
    }

    public void doRtp(Player p, String dimension) {
        if (plugin.combat().isTagged(p.getUniqueId())) {
            Messages.send(p, "<" + Messages.RED + ">You can't teleport while combat tagged.</" + Messages.RED + ">");
            return;
        }
        World world = worldFor(dimension);
        if (world == null) {
            Messages.send(p, "<" + Messages.RED + ">That dimension isn't loaded on this server.</" + Messages.RED + ">");
            return;
        }
        Messages.actionBar(p, "<gray>Searching for a safe location…</gray>");
        attemptRtp(p, world, 0);
    }

    private void attemptRtp(Player p, World world, int attempt) {
        if (!p.isOnline()) return;
        if (attempt >= 8) {
            Messages.send(p, "<" + Messages.RED + ">Couldn't find a safe location nearby — try again.</" + Messages.RED + ">");
            return;
        }
        double angle = Math.random() * Math.PI * 2;
        int radius = plugin.cfg().rtpMinRadius + (int) (Math.random() * Math.max(1, plugin.cfg().rtpMaxRadius - plugin.cfg().rtpMinRadius));
        int x = (int) (Math.cos(angle) * radius);
        int z = (int) (Math.sin(angle) * radius);
        world.getChunkAtAsync(x >> 4, z >> 4).thenAccept(chunk -> {
            Location safe = findSafe(world, x, z);
            plugin.onPlayer(p, () -> {
                if (!p.isOnline()) return;
                if (safe == null) {
                    attemptRtp(p, world, attempt + 1);
                    return;
                }
                teleportTo(p, safe, "random wilderness");
            });
        });
    }

    private Location findSafe(World world, int x, int z) {
        int y = world.getHighestBlockYAt(x, z);
        for (int ty = y; ty > y - 48 && ty > 2; ty--) {
            var ground = world.getBlockAt(x, ty, z);
            var feet = world.getBlockAt(x, ty + 1, z);
            var head = world.getBlockAt(x, ty + 2, z);
            Material g = ground.getType();
            if (!g.isSolid() || g == Material.LAVA || g == Material.FIRE || g == Material.MAGMA_BLOCK || g == Material.CACTUS) continue;
            if (!feet.getType().isAir() && feet.getType() != Material.SNOW) continue;
            if (!head.getType().isAir()) continue;
            if (feet.getType() == Material.WATER || feet.getType() == Material.LAVA) continue;
            try {
                String biomeKey = world.getBiome(x, ty, z).key().getKey();
                if (biomeKey.contains("ocean") || biomeKey.contains("river") || biomeKey.contains("lake")) continue;
            } catch (Throwable ignored) {}
            return new Location(world, x + 0.5, ty + 1.0, z + 0.5);
        }
        return null;
    }

    @SuppressWarnings("unused")
    private static Iterator<?> unusedIter() { return null; }

    @SuppressWarnings("unused")
    private static Consumer<?> unusedConsumer() { return null; }
}
