package dev.arena.homebase.bots;

import dev.arena.homebase.HomebasePlugin;
import dev.arena.homebase.common.PlayStyle;
import dev.arena.homebase.core.Ui;
import dev.arena.homebase.modes.SmpItems;
import dev.arena.homebase.modes.UnstableMode;
import java.util.*;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

/**
 * Bots that fight like you: /bot watch records how a player fights, /bot confirm turns it loose, and
 * /homebase null watch does the same with five Null who then guard you. Also the training dummy, saved
 * playstyles, formations and attack orders.
 */
public final class Mirrors implements Listener {
    public static final int NULL_SQUAD = 5;
    private static final Set<String> COMMANDS = Set.of("watch", "confirm", "cancel", "style", "save", "load", "styles", "forget",
        "rematch", "record", "dummy", "formation", "attack", "mimic");
    private static final int MAX_FRAMES = 6000;

    /** One thing being shown: statistical habits + exact tick-by-tick movement frames. */
    private static final class Lesson {
        final PlayStyle.Recorder seen = new PlayStyle.Recorder();
        final List<Bot> bots = new ArrayList<>();
        final List<Mimic.Frame> frames = new ArrayList<>();
        final Set<UUID> swungThisTick = new HashSet<>();
        Location origin;
        Location last;
        boolean wasGround = true;
        LivingEntity opponent;
    }

    /** Live shadow mirror: mirrors a player's exact movement every single tick at a clean spacing offset. */
    private static final class LiveLink {
        final Bot bot;
        Location playerOrigin;
        Location botOrigin;
        final double offsetSide, offsetFwd;
        LiveLink(Bot bot, Location playerOrigin, Location botOrigin, double offsetSide, double offsetFwd) {
            this.bot = bot; this.playerOrigin = playerOrigin; this.botOrigin = botOrigin;
            this.offsetSide = offsetSide; this.offsetFwd = offsetFwd;
        }
    }

    private final HomebasePlugin hb;
    /** Lessons by player; duel is /bot watch, squad is /homebase null watch. */
    private final Map<UUID, Lesson> duel = new HashMap<>(), squad = new HashMap<>();
    /** Confirmed mirrors: they attack their player, or protect them while they carry a Totem of Null. */
    private final Map<UUID, Bot> rivals = new HashMap<>();
    /** Live exact-movement mirrors shadowing their creator every tick. */
    private final Map<UUID, LiveLink> live = new HashMap<>();
    private final Set<UUID> liveSwing = new HashSet<>();
    /** Training dummies: damage, hits and the first hit of the current combo. */
    private final Map<UUID, double[]> dummies = new HashMap<>();
    private BukkitTask task;
    private long tick;

    public Mirrors(HomebasePlugin hb) { this.hb = hb; }

    public void start() {
        Bukkit.getPluginManager().registerEvents(this, hb);
        task = Bukkit.getScheduler().runTaskTimer(hb, this::tick, 1L, 1L);
    }

    public void stop() {
        HandlerList.unregisterAll(this);
        if (task != null) task.cancel();
        duel.clear(); squad.clear(); rivals.clear(); live.clear(); liveSwing.clear(); dummies.clear();
    }

    public static boolean handles(String sub) { return COMMANDS.contains(sub); }

    // ---------------- making mirrors ----------------

    public static Mimic.Kit kitOf(Player p) {
        ItemStack[] slots = new ItemStack[41];
        ItemStack[] have = p.getInventory().getContents();
        for (int n = 0; n < Math.min(41, have.length); n++) slots[n] = have[n] == null || have[n].getType().isAir() ? null : have[n].clone();
        var health = p.getAttribute(Attribute.MAX_HEALTH);
        return new Mimic.Kit(slots, p.getInventory().getHeldItemSlot(), health == null ? 20 : health.getBaseValue());
    }

    private static void wear(EntityEquipment eq, Mimic.Kit k) {
        eq.setBoots(k.slots()[36]);
        eq.setLeggings(k.slots()[37]);
        eq.setChestplate(k.slots()[38]);
        eq.setHelmet(k.slots()[39]);
        eq.setItemInOffHand(k.slots()[40]);
        eq.setItemInMainHand(k.holding());
    }

    /** A bot wearing exactly the kit, with its health and its totems. */
    public Bot spawn(Location at, Bot.Arch arch, Mimic.Kit kit, PlayStyle.Profile profile, UUID creator, UUID owner, String team, String name, boolean learning) {
        Bot b = hb.bots.spawn(at, arch, Bot.Tier.HARD, team, owner, name);
        b.mimic = new Mimic(kit.copy(), profile, creator, learning);
        wear(b.body.getEquipment(), b.mimic.kit);
        var health = b.body.getAttribute(Attribute.MAX_HEALTH);
        if (health != null) health.setBaseValue(Math.max(20, kit.maxHealth()));
        b.body.setHealth(Math.max(20, kit.maxHealth()));
        b.totems = kit.count(Material.TOTEM_OF_UNDYING);
        return b;
    }

    /** Lesson over: the bot now fights for real. */
    public static void graduate(Bot b, PlayStyle.Profile profile) {
        b.mimic.learning = false;
        b.mimic.profile = profile;
        b.mimic.refill();
        b.target = null;
        b.totems = b.mimic.kit.count(Material.TOTEM_OF_UNDYING);
        b.body.setHealth(b.body.getAttribute(Attribute.MAX_HEALTH).getValue());
    }

    private static boolean hasNullTotem(Player p) {
        for (ItemStack i : p.getInventory().getContents()) if (UnstableMode.isTotem(i)) return true;
        return false;
    }

    private static Location front(Player p, double distance) {
        Vector d = p.getLocation().getDirection().setY(0);
        if (d.lengthSquared() < 1e-4) d = new Vector(0, 0, 1);
        Location l = p.getLocation().add(d.normalize().multiply(distance));
        l.setY(BotMods.standY(l, p.getLocation().getY()));
        return l;
    }

    // ---------------- commands ----------------

    /** /bot watch, confirm, ... */
    public void command(CommandSender s, String[] a) {
        Player p = Ui.player(s);
        UUID id = p.getUniqueId();
        String sub = a[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "watch" -> {
                drop(duel.remove(id));
                Bot old = rivals.remove(id);
                if (old != null) hb.bots.remove(old);
                Lesson lesson = new Lesson();
                lesson.origin = p.getLocation().clone();
                Bot b = spawn(front(p, 5), Bot.Arch.STACKED, kitOf(p), PlayStyle.Profile.normal(), id, null, null, p.getName(), true);
                lesson.bots.add(b);
                duel.put(id, lesson);
                Ui.ok(s, "Recording your EXACT movement every tick! Move/jump/sneak/swing/block however you want, then /bot confirm.");
            }
            case "confirm" -> {
                Lesson lesson = duel.remove(id);
                if (lesson == null || lesson.bots.isEmpty() || !lesson.bots.get(0).body.isValid()) throw new IllegalStateException("Nothing to confirm. /bot watch first.");
                Bot b = lesson.bots.get(0);
                PlayStyle.Profile profile = lesson.seen.profile();
                graduate(b, profile);
                b.mimic.frames = new ArrayList<>(lesson.frames);
                b.mimic.playIndex = 0;
                b.mimic.replayAnchor = b.body.getLocation().clone();
                remember(id, b.mimic.kit, profile);
                challenge(p, b);
                Ui.ok(s, "Replaying " + lesson.frames.size() + " exact movement frames!");
                if (profile.hits() < 5) Ui.info(s, "I only saw " + profile.hits() + " hits, so combat fills the gaps with an average fighter.");
                profile.describe().forEach(line -> Ui.info(s, line));
            }
            case "mimic" -> {
                startLiveMirror(p, a.length > 1 && a[1].equalsIgnoreCase("null") ? Bot.Arch.NULL : Bot.Arch.STACKED);
                Ui.ok(s, "Live Mirror active — it copies your exact movement every single tick! /bot cancel to stop.");
            }
            case "cancel" -> {
                Lesson lesson = duel.remove(id);
                Bot rival = rivals.remove(id);
                LiveLink link = live.remove(id);
                if (lesson == null && rival == null && link == null) throw new IllegalStateException("No mirror to cancel.");
                drop(lesson);
                if (rival != null) hb.bots.remove(rival);
                if (link != null) hb.bots.remove(link.bot);
                Ui.ok(s, "Mirror removed.");
            }
            case "style" -> saved("mirror_last." + id, "You haven't recorded a playstyle yet. /bot watch.").profile.describe().forEach(line -> Ui.info(s, line));
            case "rematch" -> {
                Saved last = saved("mirror_last." + id, "No mirror to fight again. /bot watch first.");
                Bot old = rivals.remove(id);
                if (old != null) hb.bots.remove(old);
                Bot b = spawn(front(p, 6), Bot.Arch.STACKED, last.kit, last.profile, id, null, null, p.getName() + "'s Mirror", false);
                challenge(p, b);
            }
            case "record" -> Ui.info(s, "Against your mirrors: " + hb.store.getInt("mirror_record." + id + ".wins", 0) + " won · " + hb.store.getInt("mirror_record." + id + ".losses", 0) + " lost");
            case "save" -> {
                String name = name(a);
                Saved last = saved("mirror_last." + id, "Record a playstyle first: /bot watch, then /bot confirm.");
                if (hb.store.get("playstyles." + name + ".by") != null && !id.toString().equals(hb.store.getString("playstyles." + name + ".by")) && !p.isOp())
                    throw new IllegalStateException("Somebody else saved a style called " + name + ".");
                write("playstyles." + name, last.kit, last.profile);
                hb.store.set("playstyles." + name + ".by", id.toString());
                Ui.ok(s, "Saved as " + name + ". Anyone allowed to use /bot can fight it with /bot load " + name + ".");
            }
            case "load" -> {
                String name = name(a);
                Saved style = saved("playstyles." + name, "No saved style called " + name + ". /bot styles lists them.");
                Bot old = rivals.remove(id);
                if (old != null) hb.bots.remove(old);
                Bot b = spawn(front(p, 6), Bot.Arch.STACKED, style.kit, style.profile, id, null, null, name, false);
                challenge(p, b);
            }
            case "styles" -> Ui.info(s, hb.store.keys("playstyles").isEmpty() ? "No saved styles yet. /bot save <name>." : "Saved styles: " + String.join(", ", hb.store.keys("playstyles")));
            case "forget" -> {
                String name = name(a);
                String by = hb.store.getString("playstyles." + name + ".by");
                if (by == null) throw new IllegalArgumentException("No saved style called " + name + ".");
                if (!by.equals(id.toString()) && !p.isOp()) throw new IllegalStateException("Only whoever saved it (or an operator) can delete it.");
                hb.store.set("playstyles." + name, null);
                Ui.ok(s, "Deleted " + name + ".");
            }
            case "dummy" -> {
                if (a.length > 1 && a[1].equalsIgnoreCase("remove")) {
                    int n = 0;
                    for (Bot b : new ArrayList<>(hb.bots.all())) if (b.dummy && id.equals(b.mimicOwner)) { dummies.remove(b.body.getUniqueId()); hb.bots.remove(b); n++; }
                    Ui.ok(s, "Removed " + n + " dummy bot(s).");
                    return;
                }
                dummy(front(p, 3), p);
                Ui.ok(s, "Training dummy placed, in a copy of your armour. Hit it to see damage per hit and per second. /bot dummy remove");
            }
            case "formation" -> {
                String shape = a.length > 1 ? a[1].toLowerCase(Locale.ROOT) : "";
                if (!List.of("circle", "line", "wall", "wedge", "off").contains(shape)) throw new IllegalArgumentException("/bot formation <circle|line|wall|wedge|off>");
                List<Bot> mine = guards(p);
                for (int n = 0; n < mine.size(); n++) {
                    Bot b = mine.get(n);
                    b.slot = shape.equals("off") ? null : PlayStyle.formation(shape, n, mine.size());
                    b.follow = true; b.guard = true; b.stay = false; b.walkTo = null; b.target = null;
                }
                Ui.ok(s, mine.size() + " bot(s) " + (shape.equals("off") ? "following loosely." : "in a " + shape + " around you."));
            }
            case "attack" -> {
                LivingEntity victim = a.length > 1 ? Bukkit.getPlayerExact(a[1]) : lookingAt(p);
                if (victim == null) throw new IllegalArgumentException("Look at a target, or /bot attack <player>.");
                if (victim.equals(p)) throw new IllegalArgumentException("Your bots won't attack you on command.");
                int n = order(p, victim);
                Ui.ok(s, n + " bot(s) attacking " + victim.getName() + ".");
            }
            default -> {}
        }
    }

    /** /homebase null watch | stop */
    public void nullCommand(CommandSender s, String[] a) {
        Player p = Ui.player(s);
        UUID id = p.getUniqueId();
        String what = a.length == 0 ? "" : a[0].toLowerCase(Locale.ROOT);
        switch (what) {
            case "watch" -> {
                drop(squad.remove(id));
                // A new squad replaces the previous one.
                for (Bot b : new ArrayList<>(hb.bots.all())) if (b.arch == Bot.Arch.NULL && b.mimic != null && id.equals(b.mimic.creator)) hb.bots.remove(b);
                Lesson lesson = new Lesson();
                lesson.origin = p.getLocation().clone();
                Mimic.Kit kit = kitOf(p);
                try {
                    for (int n = 0; n < NULL_SQUAD; n++) {
                        double ang = n * Math.PI * 2.0 / NULL_SQUAD;
                        Location at = p.getLocation().add(Math.cos(ang) * 6.5, 0, Math.sin(ang) * 6.5);
                        at.setY(BotMods.standY(at, p.getLocation().getY()));
                        lesson.bots.add(spawn(at, Bot.Arch.NULL, kit, PlayStyle.Profile.normal(), id, id, "null-" + p.getName(), Names.nullName(), true));
                    }
                } catch (IllegalStateException full) { drop(lesson); throw full; }
                squad.put(id, lesson);
                Ui.ok(s, NULL_SQUAD + " Null are recording your EXACT movement every tick! Move around, then /homebase null stop.");
            }
            case "stop" -> {
                Lesson lesson = squad.remove(id);
                if (lesson == null) throw new IllegalStateException("The Null aren't watching. /homebase null watch first.");
                PlayStyle.Profile profile = lesson.seen.profile();
                lesson.bots.removeIf(b -> !b.body.isValid());
                for (int n = 0; n < lesson.bots.size(); n++) {
                    Bot b = lesson.bots.get(n);
                    graduate(b, profile);
                    b.mimic.frames = new ArrayList<>(lesson.frames);
                    b.mimic.playIndex = 0;
                    b.mimic.replayAnchor = b.body.getLocation().clone();
                    b.follow = true; b.guard = true;
                    b.slot = PlayStyle.formation("circle", n, lesson.bots.size());
                }
                if (!lesson.bots.isEmpty()) remember(id, lesson.bots.get(0).mimic.kit, profile);
                Ui.ok(s, lesson.bots.size() + " Null now replay your " + lesson.frames.size() + " EXACT movement frames and protect you!");
                profile.describe().forEach(line -> Ui.info(s, line));
            }
            case "mimic" -> {
                startLiveMirror(p, Bot.Arch.NULL);
                Ui.ok(s, "Live Null Mirror active — copies your exact movement every single tick! /bot cancel to stop.");
            }
            default -> Ui.info(s, "/homebase null watch · /homebase null stop · /homebase null mimic");
        }
    }

    /** Sends the player's bots at a victim, whatever they were doing. */
    public int order(Player p, LivingEntity victim) {
        List<Bot> mine = guards(p);
        if (mine.isEmpty()) throw new IllegalStateException("You have no bots. /bot spawn then /bot follow.");
        int n = 0;
        for (Bot b : mine) if (b.body != victim && b.body.getWorld().equals(victim.getWorld())) { b.target = victim; b.provoker = victim.getUniqueId(); b.walkTo = null; b.stay = false; n++; }
        return n;
    }

    private List<Bot> guards(Player p) {
        List<Bot> l = new ArrayList<>();
        for (Bot b : hb.bots.all())
            if (p.getUniqueId().equals(b.owner) && !b.dummy && (b.mimic == null || !b.mimic.learning) && b.body.isValid()) l.add(b);
        return l;
    }

    /** The living thing closest to the crosshair, up to 48 blocks away. */
    private static LivingEntity lookingAt(Player p) {
        Vector eye = p.getEyeLocation().toVector(), look = p.getEyeLocation().getDirection();
        LivingEntity best = null;
        double bestDot = 0.985;
        for (Entity e : p.getNearbyEntities(48, 48, 48)) {
            if (!(e instanceof LivingEntity le) || e instanceof ArmorStand || !p.hasLineOfSight(e)) continue;
            Vector to = e.getLocation().add(0, e.getHeight() / 2, 0).toVector().subtract(eye);
            if (to.length() > 48 || to.lengthSquared() < 1e-4) continue;
            double dot = to.normalize().dot(look);
            if (dot > bestDot) { bestDot = dot; best = le; }
        }
        return best;
    }

    private static String name(String[] a) {
        if (a.length < 2 || !a[1].matches("[A-Za-z0-9_-]{1,24}")) throw new IllegalArgumentException("Give the style a name: letters, numbers, - and _.");
        return a[1].toLowerCase(Locale.ROOT);
    }

    /** Turns a finished mirror on its player, unless the player carries a Totem of Null. */
    private void challenge(Player p, Bot b) {
        rivals.put(p.getUniqueId(), b);
        allegiance(p, b, true);
    }

    private void allegiance(Player p, Bot b, boolean announce) {
        boolean friend = hasNullTotem(p);
        boolean was = p.getUniqueId().equals(b.owner);
        if (friend && (announce || !was)) {
            b.owner = p.getUniqueId();
            b.follow = true; b.guard = true; b.target = null; b.walkTo = null;
            Ui.ok(p, "Your Totem of Null holds it back: your mirror protects you.");
        } else if (!friend) {
            if (announce || was) Ui.err(p, "Your mirror is coming for you. A Totem of Null would stop it; /bot cancel removes it.");
            b.owner = null; b.follow = false; b.guard = false; b.slot = null;
            if (p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR || !p.getWorld().equals(b.body.getWorld())) return;
            if (p.getLocation().distanceSquared(b.body.getLocation()) > 40 * 40) b.walkTo = p.getLocation();
            else { b.walkTo = null; b.target = p; b.provoker = p.getUniqueId(); }
        }
    }

    public Bot dummy(Location at, Player p) {
        Bot b = hb.bots.spawn(at, Bot.Arch.STACKED, Bot.Tier.NORMAL, null, null, "Training Dummy");
        b.dummy = true;
        b.totems = 0;
        b.body.setImmovable(true);
        if (p != null) {
            b.mimicOwner = p.getUniqueId();
            Mimic.Kit k = kitOf(p);
            EntityEquipment eq = b.body.getEquipment();
            eq.clear();
            eq.setBoots(k.slots()[36]); eq.setLeggings(k.slots()[37]); eq.setChestplate(k.slots()[38]); eq.setHelmet(k.slots()[39]);
        }
        return b;
    }

    // ---------------- saved playstyles ----------------

    private record Saved(Mimic.Kit kit, PlayStyle.Profile profile) {}

    private void write(String path, Mimic.Kit kit, PlayStyle.Profile profile) {
        hb.store.set(path + ".kit", Arrays.asList(kit.copy().slots()));
        hb.store.set(path + ".held", kit.held());
        hb.store.set(path + ".health", kit.maxHealth());
        profile.toMap().forEach((k, v) -> hb.store.set(path + ".style." + k, v));
    }

    private void remember(UUID id, Mimic.Kit kit, PlayStyle.Profile profile) { write("mirror_last." + id, kit, profile); }

    private Saved saved(String path, String missing) {
        ConfigurationSection style = hb.store.section(path + ".style");
        if (!(hb.store.get(path + ".kit") instanceof List<?> list) || style == null) throw new IllegalStateException(missing);
        ItemStack[] slots = new ItemStack[41];
        for (int n = 0; n < Math.min(41, list.size()); n++) if (list.get(n) instanceof ItemStack i) slots[n] = i.clone();
        return new Saved(new Mimic.Kit(slots, Math.max(0, Math.min(8, hb.store.getInt(path + ".held", 0))), hb.store.getDouble(path + ".health", 20)),
            PlayStyle.Profile.fromMap(style.getValues(false)));
    }

    // ---------------- watching ----------------

    /** Spawns a bot that shadows your EXACT movement live every single tick (position delta, yaw, pitch, sneak, sprint, swing, block). */
    public Bot startLiveMirror(Player p, Bot.Arch arch) {
        UUID id = p.getUniqueId();
        LiveLink old = live.remove(id);
        if (old != null) hb.bots.remove(old.bot);
        Location at = front(p, 5.5);
        Bot b = spawn(at, arch, kitOf(p), PlayStyle.Profile.normal(), id, id,
            arch == Bot.Arch.NULL ? "null-" + p.getName() : null,
            arch == Bot.Arch.NULL ? Names.nullName() : p.getName(), true);
        b.mimic.liveMirror = true;
        b.follow = false;
        b.guard = false;
        live.put(id, new LiveLink(b, p.getLocation().clone(), at.clone(), 0, 5.5));
        return b;
    }

    private void tick() {
        tick++;
        watch(duel);
        watch(squad);
        replayFrames();
        stepLiveMirrors();
        if (tick % 20 != 0) return;
        for (Iterator<Map.Entry<UUID, Bot>> it = rivals.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<UUID, Bot> e = it.next();
            Player p = Bukkit.getPlayer(e.getKey());
            if (!e.getValue().body.isValid() || p == null) { it.remove(); continue; }
            allegiance(p, e.getValue(), false);
        }
    }

    private void watch(Map<UUID, Lesson> lessons) {
        for (Map.Entry<UUID, Lesson> e : lessons.entrySet()) {
            Player p = Bukkit.getPlayer(e.getKey());
            Lesson l = e.getValue();
            if (p == null) continue;
            LivingEntity o = l.opponent;
            if (o == null || !o.isValid() || !o.getWorld().equals(p.getWorld()) || o.getLocation().distanceSquared(p.getLocation()) > 20 * 20) {
                o = null;
                double best = 20 * 20;
                for (Bot b : l.bots) if (b.body.isValid() && b.body.getWorld().equals(p.getWorld()) && b.body.getLocation().distanceSquared(p.getLocation()) < best) {
                    best = b.body.getLocation().distanceSquared(p.getLocation());
                    o = b.body;
                }
            }
            Location now = p.getLocation();
            double lateral = 0, distance = -1;
            boolean jumped = false;
            if (o != null) {
                Vector to = o.getLocation().toVector().subtract(now.toVector()).setY(0);
                distance = to.length();
                if (l.last != null && l.last.getWorld().equals(now.getWorld()) && distance > 0.01) {
                    Vector moved = now.toVector().subtract(l.last.toVector());
                    // Positive is to the player's right of the opponent; big jumps are teleports, not footwork.
                    if (moved.lengthSquared() < 4) {
                        lateral = (moved.getX() * -to.getZ() + moved.getZ() * to.getX()) / distance;
                        jumped = l.wasGround && moved.getY() > 0.3;
                    }
                }
            }
            l.seen.tick(tick, distance, lateral, jumped, p.isBlocking());
            // Record exact tick-by-tick movement frame (relative to origin so replays work anywhere).
            if (l.origin == null || !l.origin.getWorld().equals(now.getWorld())) l.origin = now.clone();
            if (l.frames.size() < MAX_FRAMES) {
                double rx = now.getX() - l.origin.getX();
                double ry = now.getY() - l.origin.getY();
                double rz = now.getZ() - l.origin.getZ();
                boolean swung = l.swungThisTick.remove(p.getUniqueId());
                Mimic.Frame f = new Mimic.Frame(rx, ry, rz, now.getYaw(), now.getPitch(),
                    p.isSneaking(), p.isSprinting(), jumped, swung, p.isBlocking(), p.getInventory().getHeldItemSlot());
                l.frames.add(f);
                // Live preview while recording: every watching bot mirrors the player's EXACT movement immediately!
                for (Bot b : l.bots) {
                    if (!b.body.isValid()) continue;
                    if (b.mimic != null && b.mimic.replayAnchor == null) b.mimic.replayAnchor = b.body.getLocation().clone();
                    Location anchor = b.mimic != null && b.mimic.replayAnchor != null ? b.mimic.replayAnchor : b.body.getLocation();
                    if (anchor.getWorld().equals(now.getWorld())) {
                        applyFrame(b, anchor, f);
                    }
                }
            }
            l.last = now;
            l.wasGround = p.isOnGround();
        }
    }

    private void applyFrame(Bot b, Location anchor, Mimic.Frame f) {
        Mannequin m = b.body;
        Location target = new Location(anchor.getWorld(), anchor.getX() + f.rx(), anchor.getY() + f.ry(), anchor.getZ() + f.rz(), f.yaw(), f.pitch());
        m.teleport(target);
        m.setRotation(f.yaw(), f.pitch());
        m.setSneaking(f.sneaking());
        if (f.swinging()) m.swingMainHand();
        if (f.blocking()) {
            if (!b.blocking() && m.getEquipment().getItemInOffHand().getType() == Material.SHIELD) {
                m.startUsingItem(org.bukkit.inventory.EquipmentSlot.OFF_HAND);
                b.blockTicks = 4;
            }
        } else if (b.blockTicks > 0 && b.blockTicks <= 4) {
            m.clearActiveItem();
            b.blockTicks = 0;
        }
        if (b.mimic != null && f.slot() >= 0 && f.slot() < 9) {
            ItemStack item = b.mimic.kit.slots()[f.slot()];
            ItemStack cur = m.getEquipment().getItemInMainHand();
            Material want = item == null ? Material.AIR : item.getType();
            if (cur.getType() != want) m.getEquipment().setItemInMainHand(item == null ? null : item.clone());
        }
    }

    private void replayFrames() {
        for (Bot b : hb.bots.all()) {
            if (b.mimic == null || b.mimic.liveMirror || b.mimic.learning || b.mimic.frames.isEmpty()) continue;
            if (b.target != null || !b.body.isValid() || b.mimic.replayAnchor == null) continue;
            if (!b.mimic.replayAnchor.getWorld().equals(b.body.getWorld())) continue;
            Mimic.Frame f = b.mimic.frames.get(b.mimic.playIndex);
            applyFrame(b, b.mimic.replayAnchor, f);
            b.mimic.playIndex = (b.mimic.playIndex + 1) % b.mimic.frames.size();
        }
    }

    private void stepLiveMirrors() {
        for (Iterator<Map.Entry<UUID, LiveLink>> it = live.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<UUID, LiveLink> e = it.next();
            Player p = Bukkit.getPlayer(e.getKey());
            LiveLink link = e.getValue();
            if (p == null || !p.isOnline() || !link.bot.body.isValid()) {
                if (link.bot.body.isValid()) hb.bots.remove(link.bot);
                it.remove();
                continue;
            }
            Location now = p.getLocation();
            if (!now.getWorld().equals(link.playerOrigin.getWorld())) {
                link.playerOrigin = now.clone();
                link.botOrigin = front(p, 5.5);
            }
            double rx = now.getX() - link.playerOrigin.getX();
            double ry = now.getY() - link.playerOrigin.getY();
            double rz = now.getZ() - link.playerOrigin.getZ();
            boolean swung = liveSwing.remove(e.getKey());
            Mimic.Frame f = new Mimic.Frame(rx, ry, rz, now.getYaw(), now.getPitch(),
                p.isSneaking(), p.isSprinting(), false, swung, p.isBlocking(), p.getInventory().getHeldItemSlot());
            applyFrame(link.bot, link.botOrigin, f);
        }
    }

    @EventHandler
    public void animate(PlayerAnimationEvent e) {
        if (e.getAnimationType() != PlayerAnimationType.ARM_SWING) return;
        UUID id = e.getPlayer().getUniqueId();
        Lesson a = duel.get(id); if (a != null) a.swungThisTick.add(id);
        Lesson b = squad.get(id); if (b != null) b.swungThisTick.add(id);
        if (live.containsKey(id)) liveSwing.add(id);
    }

    private List<Lesson> lessons(Entity p) {
        List<Lesson> l = new ArrayList<>(2);
        Lesson a = duel.get(p.getUniqueId()), b = squad.get(p.getUniqueId());
        if (a != null) l.add(a);
        if (b != null) l.add(b);
        return l;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void hit(EntityDamageByEntityEvent e) {
        if (!(e.getDamager() instanceof Player p) || !(e.getEntity() instanceof LivingEntity victim)) return;
        if (e.getCause() != EntityDamageEvent.DamageCause.ENTITY_ATTACK) return;
        for (Lesson l : lessons(p)) {
            l.opponent = victim;
            boolean crit = p.getFallDistance() > 0 && !p.isOnGround() && !p.isSprinting();
            l.seen.hit(tick, p.getLocation().distance(victim.getLocation()), crit, p.isSprinting(), p.getInventory().getItemInMainHand().getType().name());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void ate(PlayerItemConsumeEvent e) {
        if (!e.getItem().getType().name().endsWith("GOLDEN_APPLE")) return;
        for (Lesson l : lessons(e.getPlayer())) l.seen.ate(e.getPlayer().getHealth());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void thrown(ProjectileLaunchEvent e) {
        if (!(e.getEntity().getShooter() instanceof Player p)) return;
        boolean pearl = e.getEntity() instanceof EnderPearl, wind = e.getEntity().getType().name().contains("WIND_CHARGE");
        if (!pearl && !wind) return;
        for (Lesson l : lessons(p)) {
            if (wind) l.seen.wind();
            else if (l.opponent != null && l.opponent.isValid() && l.opponent.getWorld().equals(p.getWorld())) l.seen.pearl(p.getLocation().distance(l.opponent.getLocation()));
        }
    }

    /** Bots that are still learning can be hit as much as you like; your own guards can't be hit by you. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void protect(EntityDamageEvent e) {
        Bot b = hb.bots.get(e.getEntity());
        if (b == null) return;
        if (b.mimic != null && b.mimic.learning) { e.setDamage(0); return; }
        if (e instanceof EntityDamageByEntityEvent by && by.getDamager() instanceof Player p && p.getUniqueId().equals(b.owner)
                && (b.mimic != null || e.getCause() == EntityDamageEvent.DamageCause.ENTITY_SWEEP_ATTACK)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void dummyHit(EntityDamageEvent e) {
        Bot b = hb.bots.get(e.getEntity());
        if (b == null || !b.dummy) return;
        double damage = e.getFinalDamage();
        e.setDamage(0);
        if (!(e instanceof EntityDamageByEntityEvent by)) return;
        Entity src = by.getDamager() instanceof Projectile pr && pr.getShooter() instanceof Entity sh ? sh : by.getDamager();
        if (!(src instanceof Player p)) return;
        long now = System.currentTimeMillis();
        // {total damage, hits, first hit, last hit}; three seconds without a hit starts a new combo.
        double[] d = dummies.get(b.body.getUniqueId());
        if (d == null || now - d[3] > 3000) dummies.put(b.body.getUniqueId(), d = new double[]{0, 0, now, now});
        d[0] += damage; d[1]++; d[3] = now;
        double seconds = Math.max(1, (d[3] - d[2]) / 1000);
        p.sendActionBar(net.kyori.adventure.text.Component.text(String.format(Locale.ROOT, "%.1f damage · %d hits · %.1f total · %.1f a second", damage, (int) d[1], d[0], d[0] / seconds), Ui.WHITE));
    }

    @EventHandler
    public void death(EntityDeathEvent e) {
        for (Iterator<Map.Entry<UUID, Bot>> it = rivals.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<UUID, Bot> r = it.next();
            if (!r.getValue().body.getUniqueId().equals(e.getEntity().getUniqueId())) continue;
            Player p = Bukkit.getPlayer(r.getKey());
            if (p != null && !p.getUniqueId().equals(r.getValue().owner)) {
                score(r.getKey(), "wins");
                Ui.ok(p, "You beat your mirror. /bot rematch to go again.");
            }
            it.remove();
        }
    }

    @EventHandler
    public void playerDeath(PlayerDeathEvent e) {
        UUID id = e.getEntity().getUniqueId();
        Bot r = rivals.get(id);
        if (r == null || id.equals(r.owner) || r.target != e.getEntity()) return;
        score(id, "losses");
        rivals.remove(id);
        hb.bots.remove(r);
        Ui.info(e.getEntity(), "Your mirror won this one. /bot rematch to go again.");
    }

    private void score(UUID id, String key) { hb.store.set("mirror_record." + id + "." + key, hb.store.getInt("mirror_record." + id + "." + key, 0) + 1); }

    /** The Null Horn also calls a mirrored squad. */
    @EventHandler
    public void horn(PlayerInteractEvent e) {
        if (!e.getAction().isRightClick() || e.getItem() == null || !"unstable_null_horn".equals(SmpItems.tag(e.getItem()))) return;
        Player p = e.getPlayer();
        for (Bot b : guards(p)) if (b.mimic != null) {
            b.body.teleport(front(p, 2));
            b.follow = true; b.guard = true; b.stay = false; b.walkTo = null; b.target = null;
        }
    }

    @EventHandler
    public void quit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        duel.remove(id); squad.remove(id); rivals.remove(id); live.remove(id); liveSwing.remove(id);
        for (Bot b : new ArrayList<>(hb.bots.all())) if (b.mimic != null && id.equals(b.mimic.creator) || id.equals(b.mimicOwner)) hb.bots.remove(b);
    }

    private void drop(Lesson lesson) {
        if (lesson != null) for (Bot b : lesson.bots) hb.bots.remove(b);
    }
}
