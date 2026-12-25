package net.donutsmp.core.teams;

import io.papermc.paper.event.player.AsyncChatEvent;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.donutsmp.core.DonutSMPCore;
import net.donutsmp.core.config.Messages;
import net.donutsmp.core.dialogue.Dialogs;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerJoinEvent;

/**
 * Teams/clans: dialogue-driven creation, invites, public browse, role hierarchy (OWNER/OFFICER/MEMBER),
 * shared bank (atomic with the player ledger legs), shared home, allies, friendly-fire toggle,
 * team chat, and the member sell bonus.
 */
public final class TeamService implements Listener {
    public static final class Team {
        public long id;
        public String name;
        public String tag;
        public UUID owner;
        public long bankCents;
        public boolean friendlyFire;
        public String homeWorld;
        public double homeX, homeY, homeZ;
        public float homeYaw, homePitch;
        public long createdAt;
    }

    public record Member(UUID uuid, String name, String role) {}

    private record Invite(UUID fromPlayer, long teamId, String teamName, long expiresAt) {}

    private static final int ROLE_MEMBER = 0, ROLE_OFFICER = 1, ROLE_OWNER = 2;

    private final DonutSMPCore plugin;
    private final Map<UUID, Long> memberTeam = new ConcurrentHashMap<>();
    private final Map<Long, String> teamNames = new ConcurrentHashMap<>();
    private final Map<Long, Boolean> friendlyFireCache = new ConcurrentHashMap<>();
    private final Map<UUID, List<Invite>> invites = new ConcurrentHashMap<>();

    public TeamService(DonutSMPCore plugin) {
        this.plugin = plugin;
    }

    // ---------------------------------------------------------------- DB (blocking)

    private Team row(ResultSet rs) throws SQLException {
        Team t = new Team();
        t.id = rs.getLong("id");
        t.name = rs.getString("name");
        t.tag = rs.getString("tag");
        t.owner = UUID.fromString(rs.getString("owner_uuid"));
        t.bankCents = rs.getLong("bank_balance");
        t.friendlyFire = rs.getBoolean("friendly_fire");
        t.homeWorld = rs.getString("home_world");
        t.homeX = rs.getDouble("home_x");
        t.homeY = rs.getDouble("home_y");
        t.homeZ = rs.getDouble("home_z");
        t.homeYaw = rs.getFloat("home_yaw");
        t.homePitch = rs.getFloat("home_pitch");
        t.createdAt = rs.getLong("created_at");
        teamNames.put(t.id, t.name);
        return t;
    }

    private Team fetchTeam(long teamId) {
        try {
            return plugin.db().tx(c -> {
                try (PreparedStatement ps = c.prepareStatement("SELECT * FROM teams WHERE id = ?")) {
                    ps.setLong(1, teamId);
                    try (ResultSet rs = ps.executeQuery()) { return rs.next() ? row(rs) : null; }
                }
            });
        } catch (SQLException e) {
            return null;
        }
    }

    private Team fetchByMember(UUID uuid) {
        try {
            return plugin.db().tx(c -> {
                try (PreparedStatement ps = c.prepareStatement("SELECT t.* FROM teams t JOIN team_members m ON m.team_id = t.id WHERE m.player_uuid = ?")) {
                    ps.setString(1, uuid.toString());
                    try (ResultSet rs = ps.executeQuery()) { return rs.next() ? row(rs) : null; }
                }
            });
        } catch (SQLException e) {
            plugin.getLogger().warning("Team fetch failed: " + e.getMessage());
            return null;
        }
    }

    private List<Member> members(long teamId) {
        try {
            return plugin.db().tx(c -> {
                List<Member> out = new ArrayList<>();
                try (PreparedStatement ps = c.prepareStatement(
                    "SELECT m.player_uuid, m.role, p.username FROM team_members m LEFT JOIN players p ON p.uuid = m.player_uuid WHERE m.team_id = ? ORDER BY m.joined_at")) {
                    ps.setLong(1, teamId);
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) out.add(new Member(UUID.fromString(rs.getString(1)), rs.getString(3), rs.getString(2)));
                    }
                }
                return out;
            });
        } catch (SQLException e) {
            return List.of();
        }
    }

    private String roleOf(long teamId, UUID uuid) {
        for (Member m : members(teamId)) if (m.uuid().equals(uuid)) return m.role();
        return null;
    }

    private static int roleLevel(String role) {
        if (role == null) return -1;
        return switch (role.toUpperCase(Locale.ROOT)) {
            case "OWNER" -> ROLE_OWNER;
            case "OFFICER" -> ROLE_OFFICER;
            default -> ROLE_MEMBER;
        };
    }

    private static String roleName(int level) {
        return switch (level) {
            case ROLE_OWNER -> "OWNER";
            case ROLE_OFFICER -> "OFFICER";
            default -> "MEMBER";
        };
    }

    public long teamOf(UUID uuid) {
        return memberTeam.getOrDefault(uuid, -1L);
    }

    public boolean inTeam(UUID uuid) { return memberTeam.containsKey(uuid); }

    public boolean sameTeam(UUID a, UUID b) {
        Long ta = memberTeam.get(a);
        return ta != null && ta.equals(memberTeam.get(b));
    }

    /** Team display name for placeholders/scoreboards; "None" when solo. */
    public String teamNameOf(UUID uuid) {
        Long id = memberTeam.get(uuid);
        if (id == null) return "None";
        String name = teamNames.get(id);
        if (name != null) return name;
        Team t = fetchTeam(id);
        return t == null ? "None" : t.name;
    }

    /** Shop sell multiplier bonus for team members (1.0 when solo). Cache-only, safe anywhere. */
    public double sellBonusMultiplier(Player p) {
        if (!inTeam(p.getUniqueId())) return 1.0;
        return 1.0 + plugin.cfg().teamSellBonusPercent / 100.0;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        plugin.async(() -> {
            Team t = fetchByMember(id);
            if (t != null) {
                memberTeam.put(id, t.id);
                friendlyFireCache.put(t.id, t.friendlyFire);
            }
        });
    }

    // friendly fire + team chat

    @EventHandler
    public void onDamage(EntityDamageByEntityEvent e) {
        if (!(e.getEntity() instanceof Player victim)) return;
        UUID attacker = null;
        if (e.getDamager() instanceof Player p) attacker = p.getUniqueId();
        else if (e.getDamager() instanceof Projectile proj && proj.getShooter() instanceof Player p) attacker = p.getUniqueId();
        if (attacker == null || !sameTeam(victim.getUniqueId(), attacker)) return;
        Boolean ff = friendlyFireCache.get(memberTeam.get(victim.getUniqueId()));
        if (ff != null && !ff) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onChat(AsyncChatEvent e) {
        Player p = e.getPlayer();
        if (!plugin.economy().settingBool(p.getUniqueId(), "teamchat", false)) return;
        long teamId = teamOf(p.getUniqueId());
        if (teamId < 0) return;
        e.setCancelled(true);
        Component msg = Component.empty()
            .append(Messages.mm("<dark_gray>[Team]</dark_gray> <white>" + p.getName() + "</white><gray>:</gray> "))
            .append(e.message());
        for (Player online : Bukkit.getOnlinePlayers()) {
            if (teamOf(online.getUniqueId()) == teamId) online.sendMessage(msg);
        }
    }

    // ---------------------------------------------------------------- dialogs

    public void open(Player p) {
        plugin.async(() -> {
            Team t = fetchByMember(p.getUniqueId());
            plugin.onPlayer(p, () -> {
                if (!p.isOnline()) return;
                if (t == null) openNoTeam(p, null);
                else openTeamHome(p, t, null);
            });
        });
    }

    private void openNoTeam(Player p, String error) {
        Dialogs d = plugin.dialogues().dialogs();
        List<DialogBody> body = new ArrayList<>();
        if (error != null) body.add(Dialogs.text("<" + Messages.RED + "><bold>" + error + "</bold></" + Messages.RED + ">"));
        body.add(Dialogs.text("<gray>You are not in a team. Create one, browse public teams, or check your invites.</gray>"));
        List<DialogInput> inputs = List.of(
            DialogInput.text("name", Messages.mm("<gray>Team name (3–16 chars)</gray>")).width(Dialogs.WIDE).maxLength(16).build(),
            DialogInput.text("tag", Messages.mm("<gray>Tag (up to 5 chars)</gray>")).width(Dialogs.WIDE).maxLength(5).build());
        UUID token = plugin.dialogues().freshToken(p.getUniqueId());
        List<ActionButton> buttons = new ArrayList<>();
        buttons.add(d.button(p, Messages.mm("<" + Messages.PINK + "><bold>Create team</bold></" + Messages.PINK + ">"), null, Dialogs.W, (pl, v) -> {
            if (!plugin.dialogues().consume(pl.getUniqueId(), token)) { plugin.dialogues().error(pl, "This dialog has expired."); return; }
            String name = v.getText("name") == null ? "" : v.getText("name").trim();
            String tag = v.getText("tag") == null ? "" : v.getText("tag").trim().toUpperCase(Locale.ROOT);
            if (!name.matches("[A-Za-z0-9_]{3,16}")) {
                plugin.dialogues().error(pl, "Team names are 3–16 letters/digits/underscores.");
                openNoTeam(pl, "Invalid team name.");
                return;
            }
            if (tag.length() > 5) {
                plugin.dialogues().error(pl, "Tag is too long.");
                openNoTeam(pl, "Tag is too long (max 5).");
                return;
            }
            plugin.async(() -> {
                try {
                    long teamId = plugin.db().tx(c -> {
                        long id;
                        try (PreparedStatement ps = c.prepareStatement("INSERT INTO teams (name, tag, owner_uuid, bank_balance, friendly_fire, home_world, home_x, home_y, home_z, home_yaw, home_pitch, created_at) VALUES (?, ?, ?, 0, 0, NULL, 0, 0, 0, 0, 0, ?)", PreparedStatement.RETURN_GENERATED_KEYS)) {
                            ps.setString(1, name);
                            ps.setString(2, tag.isEmpty() ? null : tag);
                            ps.setString(3, pl.getUniqueId().toString());
                            ps.setLong(4, System.currentTimeMillis());
                            ps.executeUpdate();
                            try (ResultSet keys = ps.getGeneratedKeys()) {
                                if (!keys.next()) throw new SQLException("no team id");
                                id = keys.getLong(1);
                            }
                        }
                        try (PreparedStatement ps = c.prepareStatement("INSERT INTO team_members (team_id, player_uuid, role, joined_at) VALUES (?, ?, 'OWNER', ?)")) {
                            ps.setLong(1, id);
                            ps.setString(2, pl.getUniqueId().toString());
                            ps.setLong(3, System.currentTimeMillis());
                            ps.executeUpdate();
                        }
                        return id;
                    });
                    memberTeam.put(pl.getUniqueId(), teamId);
                    plugin.onPlayer(pl, () -> {
                        if (!pl.isOnline()) return;
                        pl.playSound(pl.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.6f, 1.2f);
                        Messages.send(pl, "<" + Messages.GREEN + ">Team <white>" + name + "</white> created.</" + Messages.GREEN + ">");
                        open(pl);
                    });
                } catch (SQLException e) {
                    plugin.onPlayer(pl, () -> openNoTeam(pl, "That team name is taken."));
                }
            });
        }));
        buttons.add(d.button(p, Messages.mm("<white>Browse public teams</white>"), null, Dialogs.W, (pl, v) -> openBrowse(pl, null)));
        buttons.add(d.button(p, Messages.mm("<white>View invites</white>"), null, Dialogs.W, (pl, v) -> openInvites(pl, null)));
        var dialog = d.multi(Messages.mm("<" + Messages.PINK + "><bold>Teams</bold></" + Messages.PINK + ">"), body, inputs, buttons, 1, d.close(p));
        plugin.dialogues().open(p, dialog);
    }

    private void openBrowse(Player p, String error) {
        plugin.async(() -> {
            List<Team> teams;
            try {
                teams = plugin.db().tx(c -> {
                    List<Team> out = new ArrayList<>();
                    try (PreparedStatement ps = c.prepareStatement("SELECT * FROM teams ORDER BY created_at DESC LIMIT 30")) {
                        try (ResultSet rs = ps.executeQuery()) { while (rs.next()) out.add(row(rs)); }
                    }
                    return out;
                });
            } catch (SQLException e) {
                teams = List.of();
            }
            List<Team> teamsFinal = teams;
            plugin.onPlayer(p, () -> {
                if (!p.isOnline()) return;
                Dialogs d = plugin.dialogues().dialogs();
                List<DialogBody> body = new ArrayList<>();
                if (error != null) body.add(Dialogs.text("<" + Messages.RED + "><bold>" + error + "</bold></" + Messages.RED + ">"));
                body.add(Dialogs.text(teamsFinal.isEmpty() ? "<gray>No teams yet — be the first.</gray>" : "<gray>Click a team to join it (when below " + plugin.cfg().teamMaxMembers + " members).</gray>"));
                UUID token = plugin.dialogues().freshToken(p.getUniqueId());
                List<ActionButton> buttons = new ArrayList<>();
                for (Team t : teamsFinal) {
                    buttons.add(d.button(p, Messages.mm("<white>" + t.name + (t.tag != null ? " [" + t.tag + "]" : "") + "</white>"),
                        Messages.mm("<gray>Leader " + plugin.economy().uuidName(t.owner) + " · bank " + Messages.moneyCompact(t.bankCents) + "</gray>"),
                        Dialogs.W, (pl, v) -> {
                            if (!plugin.dialogues().consume(pl.getUniqueId(), token)) { plugin.dialogues().error(pl, "This dialog has expired."); return; }
                            joinTeam(pl, t.id);
                        }));
                }
                buttons.add(d.button(p, Messages.mm("<gray>← Back</gray>"), null, Dialogs.W, (pl, v) -> openNoTeam(pl, null)));
                var dialog = d.multi(Messages.mm("<" + Messages.PINK + "><bold>Public teams</bold></" + Messages.PINK + ">"), body,
                    List.<DialogInput>of(), buttons, 1, d.close(p));
                plugin.dialogues().open(p, dialog);
            });
        });
    }

    private void joinTeam(Player p, long teamId) {
        plugin.async(() -> {
            try {
                boolean ok = plugin.db().tx(c -> {
                    try (PreparedStatement ps = c.prepareStatement("SELECT COUNT(*) FROM team_members WHERE player_uuid = ?")) {
                        ps.setString(1, p.getUniqueId().toString());
                        try (ResultSet rs = ps.executeQuery()) { if (rs.next() && rs.getInt(1) > 0) return false; }
                    }
                    int count;
                    try (PreparedStatement ps = c.prepareStatement("SELECT COUNT(*) FROM team_members WHERE team_id = ?")) {
                        ps.setLong(1, teamId);
                        try (ResultSet rs = ps.executeQuery()) { count = rs.next() ? rs.getInt(1) : 0; }
                    }
                    if (count >= plugin.cfg().teamMaxMembers) return false;
                    try (PreparedStatement ps = c.prepareStatement("INSERT INTO team_members (team_id, player_uuid, role, joined_at) VALUES (?, ?, 'MEMBER', ?)")) {
                        ps.setLong(1, teamId);
                        ps.setString(2, p.getUniqueId().toString());
                        ps.setLong(3, System.currentTimeMillis());
                        ps.executeUpdate();
                    }
                    return true;
                });
                plugin.onPlayer(p, () -> {
                    if (!p.isOnline()) return;
                    if (ok) {
                        memberTeam.put(p.getUniqueId(), teamId);
                        invites.remove(p.getUniqueId());
                        Team t = fetchTeam(teamId);
                        Messages.send(p, "<" + Messages.GREEN + ">Welcome to <white>" + (t == null ? "the team" : t.name) + "</white>.</" + Messages.GREEN + ">");
                        open(plRef(p));
                    } else {
                        plugin.dialogues().error(p, "You are already in a team, or that team is full.");
                        openBrowse(p, "Could not join that team.");
                    }
                });
            } catch (SQLException e) {
                plugin.onPlayer(p, () -> openBrowse(p, "Join failed."));
            }
        });
    }

    private Player plRef(Player p) { return p; }

    private void openInvites(Player p, String error) {
        Dialogs d = plugin.dialogues().dialogs();
        List<Invite> mine = invites.getOrDefault(p.getUniqueId(), List.of());
        List<DialogBody> body = new ArrayList<>();
        if (error != null) body.add(Dialogs.text("<" + Messages.RED + "><bold>" + error + "</bold></" + Messages.RED + ">"));
        body.add(Dialogs.text(mine.isEmpty() ? "<gray>No pending invites.</gray>" : "<gray>Team invites — click Accept to join.</gray>"));
        List<ActionButton> buttons = new ArrayList<>();
        for (Invite inv : mine) {
            buttons.add(d.button(p, Messages.mm("<white>" + inv.teamName() + "</white> <gray>from " + inv.fromPlayer() + "</gray>"),
                Messages.mm("<green>Accept invite</green>"), Dialogs.W, (pl, v) -> joinTeam(pl, inv.teamId())));
            buttons.add(d.button(p, Messages.mm("<" + Messages.RED + ">Decline</" + Messages.RED + ">"), null, Dialogs.W, (pl, v) -> {
                invites.getOrDefault(pl.getUniqueId(), new ArrayList<>()).remove(inv);
                openInvites(pl, null);
            }));
        }
        buttons.add(d.button(p, Messages.mm("<gray>← Back</gray>"), null, Dialogs.W, (pl, v) -> openNoTeam(pl, null)));
        var dialog = d.multi(Messages.mm("<" + Messages.PINK + "><bold>Team invites</bold></" + Messages.PINK + ">"), body,
            List.<DialogInput>of(), buttons, 1, d.close(p));
        plugin.dialogues().open(p, dialog);
    }

    private void openTeamHome(Player p, Team t, String error) {
        plugin.async(() -> {
            List<Member> members = members(t.id);
            plugin.onPlayer(p, () -> {
                if (!p.isOnline()) return;
                Dialogs d = plugin.dialogues().dialogs();
                String myRole = roleOf(t.id, p.getUniqueId());
                int myLevel = roleLevel(myRole);
                List<DialogBody> body = new ArrayList<>();
                if (error != null) body.add(Dialogs.text("<" + Messages.RED + "><bold>" + error + "</bold></" + Messages.RED + ">"));
                StringBuilder sb = new StringBuilder();
                sb.append("<white><bold>").append(t.name).append("</bold></white>");
                if (t.tag != null) sb.append(" <dark_gray>[").append(t.tag).append("]</dark_gray>");
                sb.append("\n<gray>Leader</gray> <white>").append(plugin.economy().uuidName(t.owner)).append("</white>")
                    .append(" <gray>· Bank</gray> <").append(Messages.GREEN).append(">").append(Messages.money(t.bankCents)).append("</").append(Messages.GREEN).append(">\n");
                for (Member m : members) {
                    Player online = Bukkit.getPlayer(m.uuid());
                    sb.append(online != null && online.isOnline() ? "<green>●</green> " : "<dark_gray>●</dark_gray> ")
                        .append("<white>").append(m.name() == null ? m.uuid().toString().substring(0, 8) : m.name()).append("</white> <gray>(").append(m.role()).append(")</gray>\n");
                }
                body.add(Dialogs.text(sb.toString()));
                UUID token = plugin.dialogues().freshToken(p.getUniqueId());
                List<ActionButton> buttons = new ArrayList<>();
                if (t.homeWorld != null) {
                    buttons.add(d.button(p, Messages.mm("<white>Team home</white>"), Messages.mm("<gray>Teleport to the shared home</gray>"), Dialogs.W, (pl, v) -> {
                        if (plugin.combat().isTagged(pl.getUniqueId())) { plugin.dialogues().error(pl, "You can't teleport while combat tagged."); return; }
                        World w = Bukkit.getWorld(t.homeWorld);
                        if (w == null) { plugin.dialogues().error(pl, "Team home world unavailable."); return; }
                        pl.closeDialog();
                        pl.teleport(new Location(w, t.homeX, t.homeY, t.homeZ, t.homeYaw, t.homePitch));
                        pl.playSound(pl.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 0.5f, 1.2f);
                    }));
                }
                buttons.add(d.button(p, Messages.mm("<white>Set team home here</white>"), null, Dialogs.W, (pl, v) -> {
                    plugin.async(() -> {
                        try {
                            Location loc = pl.getLocation();
                            plugin.db().tx(c -> {
                                try (PreparedStatement ps = c.prepareStatement("UPDATE teams SET home_world = ?, home_x = ?, home_y = ?, home_z = ?, home_yaw = ?, home_pitch = ? WHERE id = ?")) {
                                    ps.setString(1, loc.getWorld().getName());
                                    ps.setDouble(2, loc.getX()); ps.setDouble(3, loc.getY()); ps.setDouble(4, loc.getZ());
                                    ps.setFloat(5, loc.getYaw()); ps.setFloat(6, loc.getPitch());
                                    ps.setLong(7, t.id);
                                    ps.executeUpdate();
                                }
                                return null;
                            });
                            plugin.onPlayer(pl, () -> {
                                Messages.send(pl, "<" + Messages.GREEN + ">Team home updated.</" + Messages.GREEN + ">");
                                open(pl);
                            });
                        } catch (SQLException e) {
                            plugin.onPlayer(pl, () -> plugin.dialogues().error(pl, "Could not set team home."));
                        }
                    });
                }));
                buttons.add(d.button(p, Messages.mm("<white>Members & roles</white>"), null, Dialogs.W, (pl, v) -> openMembers(pl, t, myLevel, null)));
                buttons.add(d.button(p, Messages.mm("<white>Team bank</white>"), Messages.mm("<gray>Shared funds</gray>"), Dialogs.W, (pl, v) -> openBank(pl, t, myLevel, null)));
                buttons.add(d.button(p, Messages.mm("<white>Allies</white>"), null, Dialogs.W, (pl, v) -> openAllies(pl, t, null)));
                buttons.add(d.button(p, Messages.mm("<white>Friendly fire: " + (t.friendlyFire ? "<green>ON</green>" : "<red>OFF</red>") + "</white>"),
                    Messages.mm("<gray>Toggle damage between teammates</gray>"), Dialogs.W, (pl, v) -> {
                        if (!plugin.dialogues().consume(pl.getUniqueId(), token)) { plugin.dialogues().error(pl, "This dialog has expired."); return; }
                        plugin.async(() -> {
                            try {
                                plugin.db().tx(c -> {
                                    try (PreparedStatement ps = c.prepareStatement("UPDATE teams SET friendly_fire = ? WHERE id = ?")) {
                                        ps.setBoolean(1, !t.friendlyFire);
                                        ps.setLong(2, t.id);
                                        ps.executeUpdate();
                                    }
                                    return null;
                                });
                                plugin.onPlayer(pl, () -> open(pl));
                            } catch (SQLException e) {
                                plugin.onPlayer(pl, () -> plugin.dialogues().error(pl, "Toggle failed."));
                            }
                        });
                    }));
                boolean teamChat = plugin.economy().settingBool(p.getUniqueId(), "teamchat", false);
                buttons.add(d.button(p, Messages.mm("<white>Team chat: " + (teamChat ? "<green>ON</green>" : "<red>OFF</red>") + "</white>"),
                    Messages.mm("<gray>When ON, your chat goes to the team only</gray>"), Dialogs.W, (pl, v) -> {
                        plugin.economy().setSettingBool(pl.getUniqueId(), "teamchat", !teamChat);
                        open(pl);
                    }));
                buttons.add(d.button(p, Messages.mm("<" + Messages.RED + ">Leave team</" + Messages.RED + ">"), null, Dialogs.W, (pl, v) -> confirmLeave(pl, t)));
                if (myLevel >= ROLE_OWNER) {
                    buttons.add(d.button(p, Messages.mm("<" + Messages.RED + "><bold>Disband team</bold></" + Messages.RED + ">"), null, Dialogs.W, (pl, v) -> confirmDisband(pl, t)));
                }
                var dialog = d.multi(Messages.mm("<" + Messages.PINK + "><bold>" + t.name + "</bold></" + Messages.PINK + ">"), body,
                    List.<DialogInput>of(), buttons, 1, d.close(p));
                plugin.dialogues().open(p, dialog);
            });
        });
    }

    private void openMembers(Player p, Team t, int myLevel, String error) {
        plugin.async(() -> {
            List<Member> members = members(t.id);
            plugin.onPlayer(p, () -> {
                if (!p.isOnline()) return;
                Dialogs d = plugin.dialogues().dialogs();
                List<DialogBody> body = new ArrayList<>();
                if (error != null) body.add(Dialogs.text("<" + Messages.RED + "><bold>" + error + "</bold></" + Messages.RED + ">"));
                body.add(Dialogs.text("<gray>Invite by name below, or manage roles here. Officers can kick members; only the owner transfers leadership.</gray>"));
                List<DialogInput> inputs = List.of(DialogInput.text("invitee", Messages.mm("<gray>Player name to invite</gray>"))
                    .width(Dialogs.WIDE).maxLength(16).build());
                UUID token = plugin.dialogues().freshToken(p.getUniqueId());
                List<ActionButton> buttons = new ArrayList<>();
                buttons.add(d.button(p, Messages.mm("<white>Send invite</white>"), null, Dialogs.W, (pl, v) -> {
                    String name = v.getText("invitee") == null ? "" : v.getText("invitee").trim();
                    if (name.isEmpty()) { plugin.dialogues().error(pl, "Enter a player name."); return; }
                    plugin.async(() -> {
                        UUID targetId = plugin.economy().findUuidByName(name);
                        plugin.onPlayer(pl, () -> {
                            if (targetId == null || inTeam(targetId)) {
                                plugin.dialogues().error(pl, "Player not found or already in a team.");
                                return;
                            }
                            invites.computeIfAbsent(targetId, k -> new ArrayList<>()).add(new Invite(pl.getUniqueId(), t.id, t.name, System.currentTimeMillis() + 300_000));
                            Player target = Bukkit.getPlayer(targetId);
                            if (target != null && target.isOnline()) {
                                Messages.send(target, "<" + Messages.PINK + "><bold>" + t.name + "</bold></" + Messages.PINK + "> <gray>invited you to join — check /team invites.</gray>");
                                target.playSound(target.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.5f, 1.3f);
                            }
                            Messages.send(pl, "<gray>Invite sent to <white>" + name + "</white>.</gray>");
                            openMembers(pl, t, myLevel, null);
                        });
                    });
                }));
                for (Member m : members) {
                    int level = roleLevel(m.role());
                    boolean canManage = myLevel == ROLE_OWNER ? !m.uuid().equals(p.getUniqueId())
                        : myLevel == ROLE_OFFICER && level == ROLE_MEMBER;
                    if (!canManage) continue;
                    if (level < ROLE_OFFICER) {
                        buttons.add(d.button(p, Messages.mm("<white>Promote " + displayName(m) + " → Officer</white>"), null, Dialogs.W, (pl, v) -> {
                            if (!plugin.dialogues().consume(pl.getUniqueId(), token)) { plugin.dialogues().error(pl, "Expired."); return; }
                            setRole(pl, t, m, "OFFICER");
                        }));
                    } else if (level == ROLE_OFFICER && myLevel == ROLE_OWNER) {
                        buttons.add(d.button(p, Messages.mm("<white>Demote " + displayName(m) + " → Member</white>"), null, Dialogs.W, (pl, v) -> {
                            if (!plugin.dialogues().consume(pl.getUniqueId(), token)) { plugin.dialogues().error(pl, "Expired."); return; }
                            setRole(pl, t, m, "MEMBER");
                        }));
                    }
                    if (myLevel == ROLE_OWNER && level != ROLE_OWNER) {
                        buttons.add(d.button(p, Messages.mm("<white>Transfer leadership → " + displayName(m) + "</white>"), null, Dialogs.W, (pl, v) -> {
                            if (!plugin.dialogues().consume(pl.getUniqueId(), token)) { plugin.dialogues().error(pl, "Expired."); return; }
                            transferOwnership(pl, t, m);
                        }));
                    }
                    buttons.add(d.button(p, Messages.mm("<" + Messages.RED + ">Kick " + displayName(m) + "</" + Messages.RED + ">"), null, Dialogs.W, (pl, v) -> {
                        if (!plugin.dialogues().consume(pl.getUniqueId(), token)) { plugin.dialogues().error(pl, "Expired."); return; }
                        kickMember(pl, t, m);
                    }));
                }
                buttons.add(d.button(p, Messages.mm("<gray>← Team</gray>"), null, Dialogs.W, (pl, v) -> open(pl)));
                var dialog = d.multi(Messages.mm("<" + Messages.PINK + "><bold>Members</bold></" + Messages.PINK + ">"), body, inputs, buttons, 1, d.close(p));
                plugin.dialogues().open(p, dialog);
            });
        });
    }

    private String displayName(Member m) {
        return m.name() == null ? m.uuid().toString().substring(0, 8) : m.name();
    }

    private void setRole(Player actor, Team t, Member target, String role) {
        plugin.async(() -> {
            try {
                plugin.db().tx(c -> {
                    try (PreparedStatement ps = c.prepareStatement("UPDATE team_members SET role = ? WHERE team_id = ? AND player_uuid = ?")) {
                        ps.setString(1, role);
                        ps.setLong(2, t.id);
                        ps.setString(3, target.uuid().toString());
                        ps.executeUpdate();
                    }
                    return null;
                });
                plugin.onPlayer(actor, () -> open(actor));
            } catch (SQLException e) {
                plugin.onPlayer(actor, () -> plugin.dialogues().error(actor, "Role change failed."));
            }
        });
    }

    private void transferOwnership(Player actor, Team t, Member target) {
        plugin.async(() -> {
            try {
                plugin.db().tx(c -> {
                    try (PreparedStatement ps = c.prepareStatement("UPDATE team_members SET role = 'OFFICER' WHERE team_id = ? AND player_uuid = ?")) {
                        ps.setLong(1, t.id);
                        ps.setString(2, actor.getUniqueId().toString());
                        ps.executeUpdate();
                    }
                    try (PreparedStatement ps = c.prepareStatement("UPDATE team_members SET role = 'OWNER' WHERE team_id = ? AND player_uuid = ?")) {
                        ps.setLong(1, t.id);
                        ps.setString(2, target.uuid().toString());
                        ps.executeUpdate();
                    }
                    try (PreparedStatement ps = c.prepareStatement("UPDATE teams SET owner_uuid = ? WHERE id = ?")) {
                        ps.setString(1, target.uuid().toString());
                        ps.setLong(2, t.id);
                        ps.executeUpdate();
                    }
                    return null;
                });
                plugin.onPlayer(actor, () -> {
                    if (!actor.isOnline()) return;
                    Messages.send(actor, "<gray>Leadership transferred to <white>" + displayName(target) + "</white>.</gray>");
                    open(actor);
                });
            } catch (SQLException e) {
                plugin.onPlayer(actor, () -> plugin.dialogues().error(actor, "Transfer failed."));
            }
        });
    }

    private void kickMember(Player actor, Team t, Member target) {
        plugin.async(() -> {
            try {
                plugin.db().tx(c -> {
                    try (PreparedStatement ps = c.prepareStatement("DELETE FROM team_members WHERE team_id = ? AND player_uuid = ?")) {
                        ps.setLong(1, t.id);
                        ps.setString(2, target.uuid().toString());
                        ps.executeUpdate();
                    }
                    return null;
                });
                memberTeam.remove(target.uuid());
                Player online = Bukkit.getPlayer(target.uuid());
                if (online != null && online.isOnline()) {
                    plugin.onPlayer(online, () -> Messages.send(online, "<" + Messages.RED + ">You were kicked from <white>" + t.name + "</white>.</" + Messages.RED + ">"));
                }
                plugin.onPlayer(actor, () -> open(actor));
            } catch (SQLException e) {
                plugin.onPlayer(actor, () -> plugin.dialogues().error(actor, "Kick failed."));
            }
        });
    }

    private void openBank(Player p, Team t, int myLevel, String error) {
        plugin.async(() -> {
            Team fresh = fetchTeam(t.id);
            plugin.onPlayer(p, () -> {
                if (!p.isOnline() || fresh == null) return;
                Dialogs d = plugin.dialogues().dialogs();
                var me = plugin.economy().account(p.getUniqueId());
                List<DialogBody> body = new ArrayList<>();
                if (error != null) body.add(Dialogs.text("<" + Messages.RED + "><bold>" + error + "</bold></" + Messages.RED + ">"));
                body.add(Dialogs.text("<gray>Team bank</gray> <" + Messages.GREEN + ">" + Messages.money(fresh.bankCents) + "</" + Messages.GREEN + ">"
                    + " <gray>· Your balance</gray> <white>" + Messages.money(me == null ? 0 : me.balanceCents) + "</white>"));
                List<DialogInput> inputs = List.of(DialogInput.text("amount", Messages.mm("<gray>Amount ($) — 250, 1.5k, 2M</gray>"))
                    .width(Dialogs.WIDE).maxLength(24).build());
                UUID token = plugin.dialogues().freshToken(p.getUniqueId());
                List<ActionButton> buttons = new ArrayList<>();
                buttons.add(d.button(p, Messages.mm("<" + Messages.GREEN + "><bold>Deposit</bold></" + Messages.GREEN + ">"), null, Dialogs.W, (pl, v) -> {
                    if (!plugin.dialogues().consume(pl.getUniqueId(), token)) { plugin.dialogues().error(pl, "Expired."); return; }
                    long amount;
                    try { amount = Messages.parseMoney(v.getText("amount")); if (amount <= 0) throw new IllegalArgumentException("Amount must be positive."); }
                    catch (IllegalArgumentException e) { plugin.dialogues().error(pl, e.getMessage()); openBank(pl, fresh, myLevel, e.getMessage()); return; }
                    plugin.async(() -> {
                        if (!plugin.economy().debit(pl.getUniqueId(), amount, "team_bank_deposit", fresh.name)) {
                            plugin.onPlayer(pl, () -> openBank(pl, fresh, myLevel, "Not enough money."));
                            return;
                        }
                        try {
                            plugin.db().tx(c -> {
                                try (PreparedStatement ps = c.prepareStatement("UPDATE teams SET bank_balance = bank_balance + ? WHERE id = ?")) {
                                    ps.setLong(1, amount);
                                    ps.setLong(2, fresh.id);
                                    ps.executeUpdate();
                                }
                                return null;
                            });
                            plugin.onPlayer(pl, () -> openBank(pl, fresh, myLevel, null));
                        } catch (SQLException e) {
                            plugin.economy().credit(pl.getUniqueId(), amount, "team_bank_deposit_refund", fresh.name);
                            plugin.onPlayer(pl, () -> openBank(pl, fresh, myLevel, "Deposit failed — refunded."));
                        }
                    });
                }));
                if (myLevel >= ROLE_OFFICER) {
                    buttons.add(d.button(p, Messages.mm("<white>Withdraw (officer+)</white>"), null, Dialogs.W, (pl, v) -> {
                        if (!plugin.dialogues().consume(pl.getUniqueId(), token)) { plugin.dialogues().error(pl, "Expired."); return; }
                        long amount;
                        try { amount = Messages.parseMoney(v.getText("amount")); if (amount <= 0) throw new IllegalArgumentException("Amount must be positive."); }
                        catch (IllegalArgumentException e) { plugin.dialogues().error(pl, e.getMessage()); openBank(pl, fresh, myLevel, e.getMessage()); return; }
                        plugin.async(() -> {
                            boolean taken;
                            try {
                                taken = plugin.db().tx(c -> {
                                    try (PreparedStatement ps = c.prepareStatement("UPDATE teams SET bank_balance = bank_balance - ? WHERE id = ? AND bank_balance >= ?")) {
                                        ps.setLong(1, amount);
                                        ps.setLong(2, fresh.id);
                                        ps.setLong(3, amount);
                                        return ps.executeUpdate() == 1;
                                    }
                                });
                            } catch (SQLException e) {
                                taken = false;
                            }
                            if (!taken) {
                                plugin.onPlayer(pl, () -> openBank(pl, fresh, myLevel, "The team bank can't cover that."));
                                return;
                            }
                            if (!plugin.economy().credit(pl.getUniqueId(), amount, "team_bank_withdraw", fresh.name)) {
                                plugin.async(() -> {
                                    try {
                                        plugin.db().tx(c -> {
                                            try (PreparedStatement ps = c.prepareStatement("UPDATE teams SET bank_balance = bank_balance + ? WHERE id = ?")) {
                                                ps.setLong(1, amount);
                                                ps.setLong(2, fresh.id);
                                                ps.executeUpdate();
                                            }
                                            return null;
                                        });
                                    } catch (SQLException ignored) {}
                                });
                            }
                            plugin.onPlayer(pl, () -> openBank(pl, fresh, myLevel, null));
                        });
                    }));
                }
                buttons.add(d.button(p, Messages.mm("<gray>← Team</gray>"), null, Dialogs.W, (pl, v) -> open(pl)));
                var dialog = d.multi(Messages.mm("<" + Messages.PINK + "><bold>Team bank</bold></" + Messages.PINK + ">"), body, inputs, buttons, 1, d.close(p));
                plugin.dialogues().open(p, dialog);
            });
        });
    }

    private void openAllies(Player p, Team t, String error) {
        plugin.async(() -> {
            List<Team> allies = new ArrayList<>();
            try {
                allies = plugin.db().tx(c -> {
                    List<Team> out = new ArrayList<>();
                    try (PreparedStatement ps = c.prepareStatement("SELECT t.* FROM teams t JOIN team_allies a ON a.ally_team_id = t.id WHERE a.team_id = ?")) {
                        ps.setLong(1, t.id);
                        try (ResultSet rs = ps.executeQuery()) { while (rs.next()) out.add(row(rs)); }
                    }
                    return out;
                });
            } catch (SQLException ignored) {}
            List<Team> alliesFinal = allies;
            plugin.onPlayer(p, () -> {
                if (!p.isOnline()) return;
                Dialogs d = plugin.dialogues().dialogs();
                List<DialogBody> body = new ArrayList<>();
                if (error != null) body.add(Dialogs.text("<" + Messages.RED + "><bold>" + error + "</bold></" + Messages.RED + ">"));
                body.add(Dialogs.text(alliesFinal.isEmpty() ? "<gray>No allies yet.</gray>" : "<gray>Allied teams (informational — friendly fire still follows your own toggle).</gray>"));
                List<DialogInput> inputs = List.of(DialogInput.text("ally", Messages.mm("<gray>Team name to ally with</gray>"))
                    .width(Dialogs.WIDE).maxLength(16).build());
                UUID token = plugin.dialogues().freshToken(p.getUniqueId());
                List<ActionButton> buttons = new ArrayList<>();
                buttons.add(d.button(p, Messages.mm("<white>Propose alliance</white>"), null, Dialogs.W, (pl, v) -> {
                    if (!plugin.dialogues().consume(pl.getUniqueId(), token)) { plugin.dialogues().error(pl, "Expired."); return; }
                    String name = v.getText("ally") == null ? "" : v.getText("ally").trim();
                    plugin.async(() -> {
                        try {
                            boolean ok = plugin.db().tx(c -> {
                                long allyId = -1;
                                try (PreparedStatement ps = c.prepareStatement("SELECT id FROM teams WHERE LOWER(name) = LOWER(?)")) {
                                    ps.setString(1, name);
                                    try (ResultSet rs = ps.executeQuery()) { if (rs.next()) allyId = rs.getLong(1); }
                                }
                                if (allyId < 0 || allyId == t.id) return false;
                                try (PreparedStatement ps = c.prepareStatement("INSERT INTO team_allies (team_id, ally_team_id) VALUES (?, ?)")) {
                                    ps.setLong(1, t.id); ps.setLong(2, allyId);
                                    ps.executeUpdate();
                                }
                                try (PreparedStatement ps = c.prepareStatement("INSERT INTO team_allies (team_id, ally_team_id) VALUES (?, ?)")) {
                                    ps.setLong(1, allyId); ps.setLong(2, t.id);
                                    ps.executeUpdate();
                                }
                                return true;
                            });
                            plugin.onPlayer(pl, () -> openAllies(pl, t, ok ? null : "Team not found."));
                        } catch (SQLException e) {
                            plugin.onPlayer(pl, () -> openAllies(pl, t, "Alliance failed (already allied?)."));
                        }
                    });
                }));
                for (Team ally : alliesFinal) {
                    buttons.add(d.button(p, Messages.mm("<white>" + ally.name + "</white>"), Messages.mm("<gray>Click to remove alliance</gray>"), Dialogs.W, (pl, v) -> {
                        plugin.async(() -> {
                            try {
                                plugin.db().tx(c -> {
                                    try (PreparedStatement ps = c.prepareStatement("DELETE FROM team_allies WHERE (team_id = ? AND ally_team_id = ?) OR (team_id = ? AND ally_team_id = ?)")) {
                                        ps.setLong(1, t.id); ps.setLong(2, ally.id); ps.setLong(3, ally.id); ps.setLong(4, t.id);
                                        ps.executeUpdate();
                                    }
                                    return null;
                                });
                            } catch (SQLException ignored) {}
                            plugin.onPlayer(pl, () -> openAllies(pl, t, null));
                        });
                    }));
                }
                buttons.add(d.button(p, Messages.mm("<gray>← Team</gray>"), null, Dialogs.W, (pl, v) -> open(pl)));
                var dialog = d.multi(Messages.mm("<" + Messages.PINK + "><bold>Allies</bold></" + Messages.PINK + ">"), body, inputs, buttons, 1, d.close(p));
                plugin.dialogues().open(p, dialog);
            });
        });
    }

    private void confirmLeave(Player p, Team t) {
        Dialogs d = plugin.dialogues().dialogs();
        UUID token = plugin.dialogues().freshToken(p.getUniqueId());
        List<ActionButton> buttons = List.of(
            d.button(p, Messages.mm("<" + Messages.RED + "><bold>Yes, leave " + t.name + "</bold></" + Messages.RED + ">"), null, Dialogs.W, (pl, v) -> {
                if (!plugin.dialogues().consume(pl.getUniqueId(), token)) { plugin.dialogues().error(pl, "Expired."); return; }
                plugin.async(() -> leaveTeam(pl, t));
            }),
            d.button(p, Messages.mm("<gray>Stay</gray>"), null, Dialogs.W, (pl, v) -> open(pl)));
        var dialog = d.multi(Messages.mm("<" + Messages.RED + "><bold>Leave team?</bold></" + Messages.RED + ">"),
            List.of(Dialogs.text("<gray>You will lose access to the team bank, home and chat.</gray>")),
            List.<DialogInput>of(), buttons, 1, d.close(p));
        plugin.dialogues().open(p, dialog);
    }

    private void leaveTeam(Player p, Team t) {
        try {
            List<Member> members = members(t.id);
            boolean owner = t.owner.equals(p.getUniqueId());
            if (owner && members.size() > 1) {
                plugin.onPlayer(p, () -> plugin.dialogues().error(p, "Transfer ownership before leaving."));
                return;
            }
            plugin.db().tx(c -> {
                try (PreparedStatement ps = c.prepareStatement("DELETE FROM team_members WHERE team_id = ? AND player_uuid = ?")) {
                    ps.setLong(1, t.id);
                    ps.setString(2, p.getUniqueId().toString());
                    ps.executeUpdate();
                }
                if (owner) {
                    try (PreparedStatement ps = c.prepareStatement("DELETE FROM team_allies WHERE team_id = ? OR ally_team_id = ?")) {
                        ps.setLong(1, t.id); ps.setLong(2, t.id);
                        ps.executeUpdate();
                    }
                    try (PreparedStatement ps = c.prepareStatement("DELETE FROM teams WHERE id = ?")) {
                        ps.setLong(1, t.id);
                        ps.executeUpdate();
                    }
                }
                return null;
            });
            memberTeam.remove(p.getUniqueId());
            plugin.onPlayer(p, () -> {
                if (!p.isOnline()) return;
                p.closeDialog();
                Messages.send(p, "<gray>You left <white>" + t.name + "</white>.</gray>");
            });
        } catch (SQLException e) {
            plugin.getLogger().warning("Leave team failed: " + e.getMessage());
        }
    }

    private void confirmDisband(Player p, Team t) {
        Dialogs d = plugin.dialogues().dialogs();
        UUID token = plugin.dialogues().freshToken(p.getUniqueId());
        List<ActionButton> buttons = List.of(
            d.button(p, Messages.mm("<" + Messages.RED + "><bold>Disband forever</bold></" + Messages.RED + ">"), Messages.mm("<gray>Bank funds are lost — withdraw them first</gray>"), Dialogs.W, (pl, v) -> {
                if (!plugin.dialogues().consume(pl.getUniqueId(), token)) { plugin.dialogues().error(pl, "Expired."); return; }
                plugin.async(() -> {
                    List<Member> members = members(t.id);
                    try {
                        plugin.db().tx(c -> {
                            try (PreparedStatement ps = c.prepareStatement("DELETE FROM team_allies WHERE team_id = ? OR ally_team_id = ?")) {
                                ps.setLong(1, t.id); ps.setLong(2, t.id);
                                ps.executeUpdate();
                            }
                            try (PreparedStatement ps = c.prepareStatement("DELETE FROM team_members WHERE team_id = ?")) {
                                ps.setLong(1, t.id);
                                ps.executeUpdate();
                            }
                            try (PreparedStatement ps = c.prepareStatement("DELETE FROM teams WHERE id = ?")) {
                                ps.setLong(1, t.id);
                                ps.executeUpdate();
                            }
                            return null;
                        });
                    } catch (SQLException e) {
                        plugin.getLogger().warning("Disband failed: " + e.getMessage());
                    }
                    for (Member m : members) memberTeam.remove(m.uuid());
                    plugin.onPlayer(pl, () -> {
                        if (!pl.isOnline()) return;
                        pl.closeDialog();
                        Messages.send(pl, "<" + Messages.RED + ">Team disbanded.</" + Messages.RED + ">");
                    });
                });
            }),
            d.button(p, Messages.mm("<gray>Cancel</gray>"), null, Dialogs.W, (pl, v) -> open(pl)));
        var dialog = d.multi(Messages.mm("<" + Messages.RED + "><bold>Disband " + t.name + "?</bold></" + Messages.RED + ">"),
            List.of(Dialogs.text("<gray>This permanently deletes the team, roster, allies and shared home. The bank balance is lost.</gray>")),
            List.<DialogInput>of(), buttons, 1, d.close(p));
        plugin.dialogues().open(p, dialog);
    }

    public void command(Player p) {
        open(p);
    }

    @SuppressWarnings("unused")
    private Set<?> unusedSet() { return Set.of(); }
}
