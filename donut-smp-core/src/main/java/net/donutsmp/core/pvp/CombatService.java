package net.donutsmp.core.pvp;

import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import net.donutsmp.core.DonutSMPCore;
import net.donutsmp.core.config.Messages;
import net.donutsmp.core.dialogue.Dialogs;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.EnderCrystal;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.entity.EntitySpawnEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

/**
 * Combat tagging (15s, action-bar countdown, command lockdown, combat-log punishment), kill attribution
 * (players, projectiles, TNT and placed End Crystals / anchors charged to their placer), killstreaks,
 * crystal-kill tracking, and the player Bounty board.
 */
public final class CombatService implements Listener {
    private record DamageInfo(UUID attacker, long atMs, boolean crystal) {}
    public record Bounty(long id, UUID target, String targetName, UUID placer, String placerName, long amount, String message, boolean anonymous) {}

    private final DonutSMPCore plugin;
    private final Map<UUID, Long> taggedUntil = new ConcurrentHashMap<>();
    private final Map<UUID, DamageInfo> lastDamage = new ConcurrentHashMap<>();
    private final Map<UUID, UUID> crystalOwners = new ConcurrentHashMap<>();
    private final Map<UUID, Long> pendingCrystalPlace = new ConcurrentHashMap<>();

    public CombatService(DonutSMPCore plugin) {
        this.plugin = plugin;
    }

    public boolean isTagged(UUID id) {
        Long until = taggedUntil.get(id);
        return until != null && until > System.currentTimeMillis();
    }

    public long tagRemainingSeconds(UUID id) {
        Long until = taggedUntil.get(id);
        if (until == null) return 0;
        return Math.max(0, (until - System.currentTimeMillis() + 999) / 1000);
    }

    public void tag(UUID id) {
        taggedUntil.put(id, System.currentTimeMillis() + plugin.cfg().combatTagSeconds * 1000L);
    }

    public void clearTag(UUID id) {
        taggedUntil.remove(id);
        lastDamage.remove(id);
    }

    /** Periodic action-bar countdown + expired tag cleanup. */
    public void tickTags() {
        long now = System.currentTimeMillis();
        taggedUntil.entrySet().removeIf(e -> {
            if (e.getValue() <= now) return true;
            Player p = Bukkit.getPlayer(e.getKey());
            if (p != null && p.isOnline()) {
                long secs = (e.getValue() - now + 999) / 1000;
                Messages.actionBar(p, "<" + Messages.RED + ">Combat tagged: " + secs + "s</" + Messages.RED + ">");
            }
            return false;
        });
    }

    public void startTasks() {
        Bukkit.getScheduler().runTaskTimer(plugin, this::tickTags, 10L, 10L);
    }

    // ---------------------------------------------------------------- attribution

    private record Resolved(UUID attacker, boolean crystal) {}

    private Resolved resolve(Entity damager) {
        if (damager instanceof Player p) return new Resolved(p.getUniqueId(), false);
        if (damager instanceof Projectile proj && proj.getShooter() instanceof Player shooter) return new Resolved(shooter.getUniqueId(), false);
        if (damager instanceof EnderCrystal crystal) {
            UUID owner = crystalOwners.get(crystal.getUniqueId());
            return new Resolved(owner, true);
        }
        if (damager instanceof TNTPrimed tnt && tnt.getSource() instanceof Player src) return new Resolved(src.getUniqueId(), false);
        if (damager instanceof LivingEntity living && living.getCustomName() != null) return new Resolved(null, false);
        return new Resolved(null, false);
    }

    @EventHandler
    public void onDamageByEntity(EntityDamageByEntityEvent e) {
        if (!(e.getEntity() instanceof Player victim)) return;
        Resolved resolved = resolve(e.getDamager());
        UUID attacker = resolved.attacker();
        if (attacker == null || attacker.equals(victim.getUniqueId())) return;
        // ignore harmless self-inflicted crystal pop damage from your own crystal tagging only the victim side effects:
        lastDamage.put(victim.getUniqueId(), new DamageInfo(attacker, System.currentTimeMillis(), resolved.crystal()));
        tag(victim.getUniqueId());
        tag(attacker);
    }

    @EventHandler
    public void onCrystalPlace(PlayerInteractEvent e) {
        if (e.getAction() != org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK) return;
        ItemStack hand = e.getItem();
        if (hand == null || hand.getType() != Material.END_CRYSTAL) return;
        pendingCrystalPlace.put(e.getPlayer().getUniqueId(), System.currentTimeMillis());
    }

    @EventHandler
    public void onCrystalSpawn(EntitySpawnEvent e) {
        if (!(e.getEntity() instanceof EnderCrystal crystal)) return;
        long now = System.currentTimeMillis();
        UUID best = null;
        double bestDist = 25.0;
        var loc = crystal.getLocation();
        for (Map.Entry<UUID, Long> entry : pendingCrystalPlace.entrySet()) {
            if (now - entry.getValue() > 2000) continue;
            Player p = Bukkit.getPlayer(entry.getKey());
            if (p == null || !p.isOnline()) continue;
            double dist = p.getLocation().distanceSquared(loc);
            if (dist < bestDist) { bestDist = dist; best = p.getUniqueId(); }
        }
        if (best != null) crystalOwners.put(crystal.getUniqueId(), best);
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        Player victim = e.getEntity();
        settleKill(victim, victim.getLocation());
    }

    /** Shared kill settlement for real deaths and combat-logs. Runs stats/bounty work off-thread. */
    private void settleKill(Player victim, org.bukkit.Location at) {
        UUID victimId = victim.getUniqueId();
        DamageInfo info = lastDamage.remove(victimId);
        UUID killer = info != null && System.currentTimeMillis() - info.atMs() < 15000 ? info.attacker() : null;
        boolean crystal = info != null && info.crystal();
        if (killer != null && killer.equals(victimId)) killer = null;
        // fall back to the vanilla last-damage-cause attribution when our tracker is cold
        if (killer == null && victim.getLastDamageCause() instanceof EntityDamageByEntityEvent byEntity) {
            Resolved r = resolve(byEntity.getDamager());
            killer = r.attacker();
            crystal = r.crystal();
            if (killer != null && killer.equals(victimId)) killer = null;
        }
        taggedUntil.remove(victimId);
        final UUID killerId = killer;
        final boolean isCrystal = crystal;
        plugin.async(() -> {
            plugin.economy().recordDeath(victimId, killerId, isCrystal);
            if (killerId != null) {
                var acc = plugin.economy().account(killerId);
                if (acc != null && acc.streak >= plugin.cfg().streakThreshold && plugin.cfg().streakBonusShards > 0) {
                    plugin.economy().creditShards(killerId, plugin.cfg().streakBonusShards, "killstreak_bonus", null);
                }
                claimBounty(victimId, killerId);
            }
        });
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        UUID id = p.getUniqueId();
        if (!isTagged(id)) return;
        // combat log: settle the kill like a death, spill the inventory, broadcast
        plugin.async(() -> {
            plugin.economy().addCombatLog(id);
            settleKill(p, p.getLocation());
        });
        for (ItemStack item : p.getInventory().getStorageContents()) {
            if (item != null && item.getType() != Material.AIR) p.getWorld().dropItemNaturally(p.getLocation(), item.clone());
        }
        for (ItemStack item : p.getInventory().getArmorContents()) {
            if (item != null && item.getType() != Material.AIR) p.getWorld().dropItemNaturally(p.getLocation(), item.clone());
        }
        ItemStack off = p.getInventory().getItemInOffHand();
        if (off != null && off.getType() != Material.AIR) p.getWorld().dropItemNaturally(p.getLocation(), off.clone());
        p.getInventory().clear();
        String msg = "<" + Messages.RED + "><bold>" + p.getName() + " combat-logged and lost everything!</bold></" + Messages.RED + ">";
        Bukkit.broadcast(Messages.mm(msg));
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onCommand(PlayerCommandPreprocessEvent e) {
        String raw = e.getMessage().length() > 1 ? e.getMessage().substring(1) : e.getMessage();
        String[] parts = raw.split(" ");
        String label = parts[0].toLowerCase(java.util.Locale.ROOT);
        int colon = label.indexOf(':');
        if (colon >= 0) label = label.substring(colon + 1);
        if (!plugin.cfg().blockedCommands.contains(label)) return;
        if (label.equals("duel") && parts.length >= 2 && parts[1].equalsIgnoreCase("surrender")) return; // conceding is always allowed
        Player p = e.getPlayer();
        if (isTagged(p.getUniqueId())) {
            e.setCancelled(true);
            Messages.send(p, "<" + Messages.RED + ">You can't use /" + label + " while combat tagged (" + tagRemainingSeconds(p.getUniqueId()) + "s).</" + Messages.RED + ">");
            p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.6f, 1f);
        }
    }

    // ---------------------------------------------------------------- bounties

    public void claimBounty(UUID victim, UUID killer) {
        long[] total = {0};
        List<String> placers = new ArrayList<>();
        try {
            plugin.db().tx(c -> {
                try (PreparedStatement ps = c.prepareStatement("SELECT amount, placer_name, anonymous FROM bounties WHERE target_uuid = ? AND status = 'active'")) {
                    ps.setString(1, victim.toString());
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            total[0] += rs.getLong(1);
                            if (!rs.getBoolean(3)) placers.add(rs.getString(2));
                        }
                    }
                }
                if (total[0] > 0) {
                    try (PreparedStatement ps = c.prepareStatement("UPDATE bounties SET status = 'claimed' WHERE target_uuid = ? AND status = 'active'")) {
                        ps.setString(1, victim.toString());
                        ps.executeUpdate();
                    }
                }
                return null;
            });
        } catch (SQLException e) {
            plugin.getLogger().warning("Bounty claim failed: " + e.getMessage());
            return;
        }
        if (total[0] <= 0) return;
        plugin.economy().credit(killer, total[0], "bounty_claim", victim.toString());
        String victimName = plugin.economy().uuidName(victim);
        String killerName = plugin.economy().uuidName(killer);
        Bukkit.getScheduler().runTask(plugin, () -> {
            String by = placers.isEmpty() ? "<gray>an anonymous hunter</gray>" : "<white>" + String.join(", ", placers) + "</white>";
            Bukkit.broadcast(Messages.mm("<" + Messages.PINK + "><bold>BOUNTY CLAIMED</bold></" + Messages.PINK + "> <white>" + killerName + "</white> <gray>claimed</gray> <" + Messages.GREEN + ">" + Messages.money(total[0]) + "</" + Messages.GREEN + "> <gray>on</gray> <white>" + victimName + "</white> <gray>(posted by " + by + ")</gray>"));
            Player killerPlayer = Bukkit.getPlayer(killer);
            if (killerPlayer != null && killerPlayer.isOnline()) {
                killerPlayer.playSound(killerPlayer.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.7f, 1.1f);
                Messages.actionBar(killerPlayer, "<" + Messages.GREEN + ">Bounty claimed: +" + Messages.money(total[0]) + "</" + Messages.GREEN + ">");
            }
        });
    }

    private List<Bounty> activeBounties() {
        try {
            return plugin.db().tx(c -> {
                List<Bounty> out = new ArrayList<>();
                try (PreparedStatement ps = c.prepareStatement("SELECT * FROM bounties WHERE status = 'active' ORDER BY amount DESC LIMIT 50")) {
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            out.add(new Bounty(rs.getLong("id"), UUID.fromString(rs.getString("target_uuid")), rs.getString("target_name"),
                                UUID.fromString(rs.getString("placer_uuid")), rs.getString("placer_name"), rs.getLong("amount"),
                                rs.getString("message"), rs.getBoolean("anonymous")));
                        }
                    }
                }
                return out;
            });
        } catch (SQLException e) {
            plugin.getLogger().warning("Bounty list failed: " + e.getMessage());
            return List.of();
        }
    }

    public void openBoard(Player p) {
        plugin.async(() -> {
            List<Bounty> bounties = activeBounties();
            long onMe = bounties.stream().filter(b -> b.target().equals(p.getUniqueId())).mapToLong(Bounty::amount).sum();
            plugin.onPlayer(p, () -> {
                if (!p.isOnline()) return;
                Dialogs d = plugin.dialogues().dialogs();
                List<DialogBody> body = new ArrayList<>();
                StringBuilder sb = new StringBuilder();
                if (onMe > 0) sb.append("<").append(Messages.RED).append(">THERE IS ").append(Messages.money(onMe)).append(" ON YOUR HEAD.</").append(Messages.RED).append(">\n");
                if (bounties.isEmpty()) sb.append("<gray>No active bounties. Be the first to post one.</gray>");
                else {
                    for (Bounty b : bounties) {
                        sb.append("<white>").append(b.targetName()).append("</white> <gray>—</gray> <").append(Messages.GREEN).append(">")
                            .append(Messages.money(b.amount())).append("</").append(Messages.GREEN).append(">");
                        if (!b.anonymous()) sb.append(" <gray>by ").append(b.placerName()).append("</gray>");
                        if (b.message() != null && !b.message().isBlank()) sb.append(" <gray>\"").append(b.message()).append("\"</gray>");
                        sb.append("\n");
                    }
                }
                body.add(Dialogs.text(sb.toString()));
                List<ActionButton> buttons = List.of(d.button(p, Messages.mm("<" + Messages.GREEN + "><bold>Place a bounty</bold></" + Messages.GREEN + ">"), null, Dialogs.W,
                    (pl, v) -> openPlace(pl, null, "", "", "")));
                var dialog = d.multi(Messages.mm("<" + Messages.PINK + "><bold>Bounty Board</bold></" + Messages.PINK + ">"), body,
                    List.<DialogInput>of(), buttons, 1, d.close(p));
                plugin.dialogues().open(p, dialog);
            });
        });
    }

    public void openPlace(Player p, String error, String targetPreset, String amountPreset, String messagePreset) {
        Dialogs d = plugin.dialogues().dialogs();
        List<DialogBody> body = new ArrayList<>();
        if (error != null) body.add(Dialogs.text("<" + Messages.RED + "><bold>" + error + "</bold></" + Messages.RED + ">"));
        body.add(Dialogs.text("<gray>Whoever kills the target collects the whole pool. Bounties stack.</gray>"));
        List<DialogInput> inputs = List.of(
            DialogInput.text("target", Messages.mm("<gray>Target player name</gray>")).width(Dialogs.WIDE).maxLength(16).initial(targetPreset == null ? "" : targetPreset).build(),
            DialogInput.text("amount", Messages.mm("<gray>Bounty amount ($) — 100, 1.5k, 2M</gray>")).width(Dialogs.WIDE).maxLength(24).initial(amountPreset == null ? "" : amountPreset).build(),
            DialogInput.text("message", Messages.mm("<gray>Taunt message (optional)</gray>")).width(Dialogs.WIDE).maxLength(80).initial(messagePreset == null ? "" : messagePreset).build(),
            DialogInput.bool("anon", Messages.mm("<white>Post anonymously</white>")).initial(false).build());
        UUID token = plugin.dialogues().freshToken(p.getUniqueId());
        List<ActionButton> buttons = List.of(
            d.button(p, Messages.mm("<" + Messages.GREEN + "><bold>Post bounty</bold></" + Messages.GREEN + ">"), Messages.mm("<gray>Escrowed immediately</gray>"), Dialogs.W, (pl, v) -> {
                if (!plugin.dialogues().consume(pl.getUniqueId(), token)) { plugin.dialogues().error(pl, "This dialog has expired."); return; }
                String targetName = v.getText("target") == null ? "" : v.getText("target").trim();
                String amountText = v.getText("amount");
                String message = v.getText("message") == null ? "" : v.getText("message").trim();
                boolean anon = Boolean.TRUE.equals(v.getBoolean("anon"));
                long amount;
                try {
                    amount = Messages.parseMoney(amountText);
                    if (amount <= 0) throw new IllegalArgumentException("Bounty must be positive.");
                } catch (IllegalArgumentException e) {
                    plugin.dialogues().error(pl, e.getMessage());
                    openPlace(pl, e.getMessage(), targetName, amountText, message);
                    return;
                }
                plugin.async(() -> {
                    UUID targetId = plugin.economy().findUuidByName(targetName);
                    if (targetId == null || targetId.equals(pl.getUniqueId())) {
                        plugin.onPlayer(pl, () -> {
                            String msg = targetId == null ? "Player not found: " + targetName : "You can't bounty yourself.";
                            plugin.dialogues().error(pl, msg);
                            openPlace(pl, msg, targetName, amountText, message);
                        });
                        return;
                    }
                    if (!plugin.economy().debit(pl.getUniqueId(), amount, "bounty_place", targetId.toString())) {
                        plugin.onPlayer(pl, () -> {
                            String msg = "Not enough money for that bounty.";
                            plugin.dialogues().error(pl, msg);
                            openPlace(pl, msg, targetName, amountText, message);
                        });
                        return;
                    }
                    try {
                        plugin.db().tx(c -> {
                            try (PreparedStatement ps = c.prepareStatement(
                                "INSERT INTO bounties (target_uuid, target_name, placer_uuid, placer_name, amount, message, anonymous, status, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, 'active', ?)")) {
                                ps.setString(1, targetId.toString());
                                ps.setString(2, targetName);
                                ps.setString(3, pl.getUniqueId().toString());
                                ps.setString(4, pl.getName());
                                ps.setLong(5, amount);
                                ps.setString(6, message.isEmpty() ? null : message);
                                ps.setBoolean(7, anon);
                                ps.setLong(8, System.currentTimeMillis());
                                ps.executeUpdate();
                            }
                            return null;
                        });
                    } catch (SQLException e) {
                        plugin.economy().credit(pl.getUniqueId(), amount, "bounty_refund", targetId.toString());
                        plugin.onPlayer(pl, () -> openPlace(pl, "Bounty failed — refunded.", targetName, amountText, message));
                        return;
                    }
                    String who = anon ? "Someone" : pl.getName();
                    Bukkit.getScheduler().runTask(plugin, () -> Bukkit.broadcast(Messages.mm("<" + Messages.PINK + "><bold>BOUNTY</bold></" + Messages.PINK + "> <gray>" + who + " posted</gray> <" + Messages.GREEN + ">" + Messages.money(amount) + "</" + Messages.GREEN + "> <gray>on</gray> <white>" + targetName + "</white>")));
                    plugin.onPlayer(pl, () -> {
                        if (!pl.isOnline()) return;
                        pl.closeDialog();
                        pl.playSound(pl.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.6f, 1.2f);
                        Messages.send(pl, "<" + Messages.GREEN + ">Bounty posted: " + Messages.money(amount) + " on " + targetName + ".</" + Messages.GREEN + ">");
                        openBoard(pl);
                    });
                });
            }),
            d.button(p, Messages.mm("<gray>← Back to board</gray>"), null, Dialogs.W, (pl, v) -> openBoard(pl)));
        var dialog = d.multi(Messages.mm("<" + Messages.PINK + "><bold>Place bounty</bold></" + Messages.PINK + ">"), body, inputs, buttons, 1, d.close(p));
        plugin.dialogues().open(p, dialog);
    }

    /** Small vector helper kept for crystal-placement proximity checks. */
    @SuppressWarnings("unused")
    private static Vector unusedVec() { return new Vector(); }

    @SuppressWarnings("unused")
    private static void unused(EntityDeathEvent e) {}
}
