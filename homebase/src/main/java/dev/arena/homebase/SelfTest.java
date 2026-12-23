package dev.arena.homebase;

import dev.arena.homebase.bots.Bot;
import dev.arena.homebase.core.*;
import dev.arena.homebase.edit.*;
import dev.arena.homebase.modes.Stacking;
import java.util.*;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.command.CommandSender;

/**
 * In-game checks against the real server: registry, every switch on/off, dialogs, bans, World Edit (with the
 * 30 ms budget), the bundled schematic and bots. Prints HOMEBASE_SELFTEST lines for the smoke test to grep.
 */
public final class SelfTest {
    private final HomebasePlugin hb;
    private final CommandSender out;
    private final boolean quick;
    private final Deque<Consumer<Runnable>> steps = new ArrayDeque<>();
    private int pass, fail;

    public SelfTest(HomebasePlugin hb, CommandSender out, boolean quick) { this.hb = hb; this.out = out; this.quick = quick; }

    private void check(String name, boolean ok, String detail) {
        if (ok) pass++; else fail++;
        String line = "HOMEBASE_SELFTEST " + (ok ? "PASS " : "FAIL ") + name + (detail == null || detail.isEmpty() ? "" : " · " + detail);
        hb.getLogger().info(line);
        if (!(out instanceof org.bukkit.command.ConsoleCommandSender)) out.sendMessage(Component.text(line, ok ? Ui.ON : Ui.BAD));
    }
    /** The first frames of a failure, so a broken check can be diagnosed from the log. */
    private void trace(Throwable t) {
        StringBuilder b = new StringBuilder("HOMEBASE_TRACE " + t);
        StackTraceElement[] frames = t.getStackTrace();
        for (int i = 0; i < Math.min(25, frames.length); i++) b.append("\nHOMEBASE_TRACE  at ").append(frames[i]);
        if (t.getCause() != null) b.append("\nHOMEBASE_TRACE caused by ").append(t.getCause());
        hb.getLogger().warning(b.toString());
    }
    private void step(Consumer<Runnable> s) { steps.add(s); }
    private void next() {
        Consumer<Runnable> s = steps.poll();
        if (s == null) { finish(); return; }
        try { s.accept(() -> Bukkit.getScheduler().runTaskLater(hb, this::next, 1L)); }
        catch (Throwable t) { check("step", false, t.toString()); trace(t); Bukkit.getScheduler().runTaskLater(hb, this::next, 1L); }
    }
    private void finish() {
        String line = "HOMEBASE_SELFTEST_DONE pass=" + pass + " fail=" + fail;
        hb.getLogger().info(line);
        out.sendMessage(Component.text(line, fail == 0 ? Ui.ON : Ui.BAD));
    }

    public void start() {
        step(this::registry);
        step(this::stacking);
        step(this::dialogs);
        if (!quick) step(this::toggles);
        eventWatch();
        step(this::bans);
        step(this::edits);
        step(this::schematic);
        step(this::bots);
        step(this::mirrors);
        if (!quick) step(this::worldsAndBosses);
        step(this::events);
        out.sendMessage(Component.text("Running Homebase self-test" + (quick ? " (quick)" : "") + "...", Ui.GREY));
        next();
    }

    private final Set<String> fired = new TreeSet<>();
    private final org.bukkit.event.Listener watcher = new org.bukkit.event.Listener() {};

    /** Listens during the whole run for events that Cardboard only has through the Fabric fixes mod. */
    private void eventWatch() {
        watch(org.bukkit.event.world.ChunkLoadEvent.class, e -> { if (e.isNewChunk()) fired.add("new chunk"); });
        watch(org.bukkit.event.entity.ProjectileLaunchEvent.class, e -> fired.add("projectile"));
        watch(io.papermc.paper.event.entity.EntityKnockbackEvent.class, e -> fired.add("knockback"));
        watch(org.bukkit.event.entity.EntityExplodeEvent.class, e -> fired.add("explosion"));
    }

    private <T extends org.bukkit.event.Event> void watch(Class<T> type, Consumer<T> run) {
        Bukkit.getPluginManager().registerEvent(type, watcher, org.bukkit.event.EventPriority.MONITOR,
            (l, e) -> { if (type.isInstance(e)) run.accept(type.cast(e)); }, hb);
    }

    private void events(Runnable done) {
        // One of each is provoked here; knockback and explosions already happened in the fights and cannons.
        World w = Bukkit.getWorlds().get(0);
        int far = 2000 + java.util.concurrent.ThreadLocalRandom.current().nextInt(100000);
        w.getChunkAt(far, far);
        Location at = new Location(w, 8.5, w.getHighestBlockYAt(8, 8) + 1, 8.5);
        var shooter = dev.arena.homebase.core.Platform.spawn(at, org.bukkit.entity.ArmorStand.class, a -> a.setGravity(false));
        var arrow = shooter.launchProjectile(org.bukkit.entity.Arrow.class, new org.bukkit.util.Vector(0, 1, 0));
        Bukkit.getScheduler().runTaskLater(hb, () -> {
            arrow.remove(); shooter.remove();
            org.bukkit.event.HandlerList.unregisterAll(watcher);
            check("events", fired.containsAll(List.of("new chunk", "projectile", "knockback", "explosion")), fired.toString());
            done.run();
        }, 5L);
    }

    /** A custom world is created while the server runs, and each boss can be spawned in the main one. */
    private void worldsAndBosses(Runnable done) {
        if (!dev.arena.homebase.core.Platform.CARDBOARD) try {
            World made = dev.arena.homebase.modules.WorldMods.BrokenWorlds.create("skylands");
            made.getChunkAt(0, 0);
            check("world_create", made.getName().equals("homebase_skylands") && Bukkit.getWorld("homebase_skylands") != null, made.getName());
        } catch (Throwable t) { check("world_create", false, t.toString()); trace(t); }
        World w = Bukkit.getWorlds().get(0);
        Location at = new Location(w, 8.5, w.getHighestBlockYAt(8, 8) + 1, 8.5);
        List<String> spawned = new ArrayList<>(), failed = new ArrayList<>();
        for (var f : hb.registry.in(Feature.Cat.BOSSES)) {
            boolean was = hb.modules.running(f.id);
            try {
                hb.modules.start(f);
                var mod = hb.modules.get(f.id, dev.arena.homebase.core.Mod.class);
                if (!(mod instanceof dev.arena.homebase.modules.BossMods.Boss boss)) { failed.add(f.id + " not running"); continue; }
                var e = boss.spawn(at);
                if (e.isValid() && boss.isBoss(e)) spawned.add(f.id); else failed.add(f.id + " invalid");
                e.remove();
            } catch (Throwable t) { failed.add(f.id + " " + t); trace(t); }
            finally { if (!was) hb.modules.stop(f.id); }
        }
        check("bosses", failed.isEmpty() && !spawned.isEmpty(), "spawned " + spawned + (failed.isEmpty() ? "" : " failed " + failed));
        done.run();
    }

    private void registry(Runnable done) {
        Map<Feature.Cat, Integer> want = Map.of(Feature.Cat.COMBAT, 37, Feature.Cat.ITEMS, 19, Feature.Cat.WORLD, 40, Feature.Cat.PLAYERS, 39, Feature.Cat.STAFF, 37, Feature.Cat.PLUGINS, 9,
            Feature.Cat.KITS, 3, Feature.Cat.BOSSES, 3);
        int modules = 0;
        for (var e : want.entrySet()) modules += hb.registry.in(e.getKey()).size();
        boolean counts = want.entrySet().stream().allMatch(e -> hb.registry.in(e.getKey()).size() == e.getValue());
        check("registry_counts", counts && modules == 187 && hb.registry.size() == 187, "modules=" + modules + " total=" + hb.registry.size());
        check("all_built", hb.implementedCount() == hb.registry.size(), hb.implementedCount() + " of " + hb.registry.size() + " built");
        int[] kits = hb.kits.verifyAll();
        check("kits_load", kits[0] >= 600 && kits[3] == 0, kits[0] + " kits, " + kits[1] + " stacks, " + kits[2] + " unreadable items, " + kits[3] + " missing");
        boolean settingsOk = true;
        for (Feature f : hb.registry.all()) for (Feature.Setting st : f.settings) {
            try { if (st.kind() == Feature.Kind.INT) hb.settings.i(f, st.key()); else if (st.kind() == Feature.Kind.BOOL) hb.settings.b(f, st.key()); else hb.settings.s(f, st.key()); }
            catch (Exception ex) { settingsOk = false; check("setting " + f.id + "." + st.key(), false, ex.toString()); }
        }
        check("settings_readable", settingsOk, null);
        check("dialog_api", classExists("io.papermc.paper.dialog.Dialog"), null);
        done.run();
    }

    private void stacking(Runnable done) {
        check("stacking_damage_cap", Math.abs(Stacking.damage(List.of(1.3, 1.3, 1.3), 1.5) - 1.5) < 1e-9, null);
        check("stacking_effect_max", Stacking.effect(List.of(0, 2, 1), 2) == 1, null);
        int[] elo = Stacking.elo(1000, 1000, 32);
        check("stacking_elo", elo[0] == 1016 && elo[1] == 984, Arrays.toString(elo));
        done.run();
    }

    private void dialogs(Runnable done) {
        UUID fake = new UUID(0, 0);
        int built = 0;
        try {
            hb.panel.homeDialog(fake, null); built++;
            for (Feature.Cat c : Feature.Cat.values()) { hb.panel.categoryDialog(fake, c, null); built++; }
            for (Feature f : hb.registry.all()) { hb.panel.featureDialog(fake, f, null); built++; }
            hb.panel.featureDialog(fake, FeatureRegistry.STACKING, null); built++;
            hb.panel.gamerulesDialog(fake, null); built++;
            hb.panel.armiesDialog(fake, null); built++;
            hb.panel.mapsDialog(fake, null, 0); built++;
            hb.panel.kitsDialog(fake, null, 0, null); built++;
            for (String g : hb.kits.groups()) { hb.panel.kitsDialog(fake, g, 0, null); built++; }
            for (String k : hb.kits.names().subList(0, Math.min(12, hb.kits.names().size()))) { hb.panel.kitDialog(fake, k, null); built++; }
            check("dialogs_build", true, built + " dialogs");
        } catch (Exception e) { check("dialogs_build", false, "after " + built + ": " + e); trace(e); }
        done.run();
    }

    /** Turns every implemented feature on and off again, 4 per tick, then restores the original config. */
    private void toggles(Runnable done) {
        // These change the live world or kick players when switched on, so they are only cycled on an empty server.
        Set<String> sideEffects = Set.of("maintenance", "world_border", "border_shrink", "gamerules", "weather_lock", "sleep_percentage");
        boolean empty = Bukkit.getOnlinePlayers().isEmpty();
        List<Feature> list = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        for (Feature f : hb.registry.all()) if (f.implemented()) { if (empty || !sideEffects.contains(f.id)) list.add(f); else skipped.add(f.id); }
        Runnable restoreWorlds = snapshotWorlds();
        Map<String, Boolean> before = new HashMap<>();
        for (Feature f : list) before.put(f.id, hb.settings.enabled(f));
        List<String> broken = new ArrayList<>();
        Iterator<Feature> it = list.iterator();
        Bukkit.getScheduler().runTaskTimer(hb, task -> {
            for (int k = 0; k < 4 && it.hasNext(); k++) {
                Feature f = it.next();
                try {
                    hb.settings.setEnabled(f, true); hb.modules.apply(f);
                    boolean on = hb.modules.running(f.id);
                    hb.settings.setEnabled(f, false); hb.modules.apply(f);
                    boolean off = !hb.modules.running(f.id);
                    if (!on || !off) broken.add(f.id);
                } catch (Exception e) { broken.add(f.id + "(" + e.getClass().getSimpleName() + ")"); }
                hb.settings.setEnabled(f, before.get(f.id)); hb.modules.apply(f);
            }
            if (!it.hasNext()) {
                task.cancel();
                hb.onModulesChanged();
                restoreWorlds.run();
                check("toggle_all", broken.isEmpty(), list.size() + " features" + (skipped.isEmpty() ? "" : ", skipped while players are online: " + skipped) + (broken.isEmpty() ? "" : " broken=" + broken));
                done.run();
            }
        }, 1L, 1L);
    }

    /** Captures border, gamerules and weather of every world; the returned runnable puts them back. */
    private Runnable snapshotWorlds() {
        List<Runnable> undo = new ArrayList<>();
        for (World w : Bukkit.getWorlds()) {
            WorldBorder b = w.getWorldBorder();
            Location c = b.getCenter();
            double size = b.getSize();
            boolean storm = w.hasStorm(), thunder = w.isThundering();
            Map<GameRule<?>, String> rules = new LinkedHashMap<>();
            for (GameRule<?> r : Gr.all()) { String v = Gr.get(w, r); if (v != null && !v.isEmpty()) rules.put(r, v); }
            undo.add(() -> {
                b.setCenter(c); b.setSize(size);
                rules.forEach((r, v) -> { if (!v.equals(Gr.get(w, r))) Gr.set(w, r, v); });
                w.setStorm(storm); w.setThundering(thunder);
            });
        }
        return () -> undo.forEach(Runnable::run);
    }

    private void bans(Runnable done) {
        Feature f = hb.registry.get("banned_items");
        boolean was = hb.settings.enabled(f);
        String items = hb.settings.s(f, "items");
        hb.settings.set(f, "items", "BEDROCK");
        hb.settings.setEnabled(f, true); hb.modules.apply(f);
        boolean banned = hb.bans.banned(Material.BEDROCK);
        hb.settings.set(f, "items", items);
        hb.settings.setEnabled(f, was); hb.modules.apply(f);
        check("bans_union", banned && (was || !hb.bans.banned(Material.BEDROCK) || !items.contains("BEDROCK")), null);
        done.run();
    }

    private void edits(Runnable done) {
        World w = Bukkit.getWorlds().get(0);
        int y = dev.arena.homebase.core.Platform.maxY(w) - 40, x0 = 30_000, z0 = 30_000;
        for (int cx = (x0 - 21) >> 4; cx <= (x0 + 21) >> 4; cx++) for (int cz = (z0 - 21) >> 4; cz <= (z0 + 21) >> 4; cz++) w.addPluginChunkTicket(cx, cz, hb);
        w.getChunkAtAsync(x0 >> 4, z0 >> 4).thenAccept(ch -> {
            Shapes.Shape s = new Shapes.Sphere(x0, y, z0, 20, false);
            hb.edits.resetStats();
            EditQueue.ShapeJob job = new EditQueue.ShapeJob("SelfTest sphere", null, w, s, EditQueue.pattern("glass"));
            hb.edits.submit(job, () -> {
                boolean placed = w.getBlockAt(x0, y, z0).getType() == Material.GLASS && job.changed > 30000;
                check("worldedit_sphere", placed, job.changed + " blocks, centre " + w.getBlockAt(x0, y, z0).getType());
                hb.edits.submit(new EditQueue.UndoJob(null, job.undo), () -> {
                    check("worldedit_undo", w.getBlockAt(x0, y, z0).getType().isAir(), null);
                    w.removePluginChunkTickets(hb);
                    check("worldedit_budget", hb.edits.ticksOverCap() <= Math.max(1, hb.edits.ticks() / 100) && hb.edits.maxTickMs() <= EditQueue.HARD_CAP_MS + 5,
                        String.format(Locale.ROOT, "max %.2f ms/tick, %d of %d ticks over the %d ms cap (GC pauses count too)", hb.edits.maxTickMs(), hb.edits.ticksOverCap(), hb.edits.ticks(), EditQueue.HARD_CAP_MS));
                    done.run();
                });
            });
        });
    }

    private void schematic(Runnable done) {
        Bukkit.getScheduler().runTaskAsynchronously(hb, () -> {
            try {
                long t = System.nanoTime();
                Litematic l = EditMods.load(hb, "null_capital");
                long ms = (System.nanoTime() - t) / 1_000_000;
                Bukkit.getScheduler().runTask(hb, () -> {
                    int[] unknown = {0};
                    EditQueue.Clipboard c = EditMods.clipboard(l, unknown);
                    check("schematic_null_capital", l.blocks() > 1000 && c.blocks() == l.blocks(),
                        l.sizeX + "x" + l.sizeY + "x" + l.sizeZ + " blocks=" + l.blocks() + " palette=" + l.palette.size() + " unknown=" + unknown[0] + " parse=" + ms + "ms");
                    done.run();
                });
            } catch (Exception e) {
                Bukkit.getScheduler().runTask(hb, () -> { check("schematic_null_capital", false, e.toString()); done.run(); });
            }
        });
    }

    private void bots(Runnable done) {
        World w = Bukkit.getWorlds().get(0);
        Location at = w.getSpawnLocation().clone().add(6, 0, 6);
        at.setY(w.getHighestBlockYAt(at) + 1);
        List<Bot> spawned = new ArrayList<>();
        // Bots are temporary (non-persistent): with nobody nearby their chunk would unload and take them with it.
        for (int dx = -1; dx <= 2; dx++) for (int dz = -1; dz <= 1; dz++) w.addPluginChunkTicket((at.getBlockX() >> 4) + dx, (at.getBlockZ() >> 4) + dz, hb);
        try {
            for (Bot.Arch a : List.of(Bot.Arch.STACKED, Bot.Arch.ARCHER, Bot.Arch.MACE, Bot.Arch.SPEAR, Bot.Arch.SLAYER, Bot.Arch.CLOWN))
                spawned.add(hb.bots.spawn(at.clone().add(spawned.size() * 2, 0, 0), a, Bot.Tier.HARD, "selftest-" + (spawned.size() % 2), null, "Test " + a.name()));
        } catch (Exception e) { check("bots_spawn", false, e.toString()); }
        Bukkit.getScheduler().runTaskLater(hb, () -> {
            long alive = spawned.stream().filter(b -> b.body.isValid()).count();
            check("bots_spawn_tick", alive == spawned.size() && spawned.size() == 6, alive + "/6 alive after 60 ticks, ai " + String.format(Locale.ROOT, "%.2f", hb.bots.lastTickMs()) + " ms");
            for (Bot b : spawned) hb.bots.remove(b);
            check("bots_removed", spawned.stream().noneMatch(b -> b.body.isValid()), null);
            Runnable finish = () -> crowd(w, at, () -> extras(w, at, () -> { w.removePluginChunkTickets(hb); done.run(); }));
            if (!dev.arena.homebase.bots.VexBridge.installed()) { finish.run(); return; }
            // With VexBot: its NULL must arrive through the same call the Totem of Null uses.
            hb.vex.nulls(at, 50, null, false, names -> {
                check("vex_null", names.size() == 50, names.size() + "/50 " + names);
                hb.vex.killAll();
                Bukkit.getScheduler().runTaskLater(hb, finish, 40L);
            });
        }, 60L);
    }

    /** Mirror bots wear the kit they were shown, can't be hurt while learning, then fight with it. */
    private void mirrors(Runnable done) {
        World w = Bukkit.getWorlds().get(0);
        Location at = w.getSpawnLocation().clone().add(-24, 0, -24);
        at.setY(w.getHighestBlockYAt(at) + 1);
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) w.addPluginChunkTicket((at.getBlockX() >> 4) + dx, (at.getBlockZ() >> 4) + dz, hb);
        var mirrors = new dev.arena.homebase.bots.Mirrors(hb);
        mirrors.start();
        var chest = dev.arena.homebase.core.Platform.inventory(null, 9, Component.text("Test"));
        check("titled_inventory", chest != null && chest.getSize() == 9, null);
        float obsidian = dev.arena.homebase.core.Platform.blastResistance(Material.OBSIDIAN), dirt = dev.arena.homebase.core.Platform.blastResistance(Material.DIRT);
        check("blast_resistance", obsidian >= 1200 && dirt < 9, obsidian + " / " + dirt);
        var temp = dev.arena.homebase.core.Platform.spawn(at, org.bukkit.entity.ArmorStand.class, a -> a.setPersistent(false));
        check("temporary_entities", !temp.isPersistent(), null);
        temp.remove();
        var z = dev.arena.homebase.core.Platform.spawn(at, org.bukkit.entity.Zombie.class, m -> { m.setAI(false); m.setShouldBurnInDay(false); });
        check("zombie_sun_sensitive", !z.shouldBurnInDay(), null);
        Location clear = z.getEyeLocation().add(3, 0, 0), wall = z.getEyeLocation().add(6, 0, 0);
        org.bukkit.block.Block mid = z.getEyeLocation().add(4.5, 0, 0).getBlock();
        Material was = mid.getType();
        mid.setType(Material.STONE, false);
        boolean open = z.hasLineOfSight(clear), blocked = !z.hasLineOfSight(wall);
        mid.setType(was, false);
        check("line_of_sight_location", open && blocked, "open=" + open + " blocked=" + blocked);
        z.remove();
        at.getWorld().spawnParticle(org.bukkit.Particle.CRIT, at, 3, 0.2, 0.2, 0.2, 0.05);
        check("spawn_particle", true, null);
        org.bukkit.inventory.ItemStack[] slots = new org.bukkit.inventory.ItemStack[41];
        slots[0] = new org.bukkit.inventory.ItemStack(Material.NETHERITE_SWORD);
        slots[38] = new org.bukkit.inventory.ItemStack(Material.DIAMOND_CHESTPLATE);
        slots[40] = new org.bukkit.inventory.ItemStack(Material.TOTEM_OF_UNDYING);
        var kit = new dev.arena.homebase.bots.Mimic.Kit(slots, 0, 20);
        var profile = dev.arena.homebase.common.PlayStyle.Profile.normal();
        Bot student = mirrors.spawn(at, Bot.Arch.STACKED, kit, profile, null, null, "mirror-a", "Mirror", true);
        Bot enemy = hb.bots.spawn(at.clone().add(2, 0, 0), Bot.Arch.STACKED, Bot.Tier.EASY, "mirror-b", null, "Sparring");
        var eq = student.body.getEquipment();
        check("mirror_kit", eq.getItemInMainHand().getType() == Material.NETHERITE_SWORD && eq.getChestplate().getType() == Material.DIAMOND_CHESTPLATE && student.totems == 1,
            eq.getItemInMainHand().getType() + " totems=" + student.totems);
        Bukkit.getScheduler().runTaskLater(hb, () -> {
            student.body.damage(100, enemy.body);
            check("mirror_learning_safe", student.body.isValid() && !student.body.isDead() && student.body.getHealth() >= 19, "health " + student.body.getHealth());
            dev.arena.homebase.bots.Mirrors.graduate(student, profile);
            double before = enemy.body.getHealth();
            Bukkit.getScheduler().runTaskLater(hb, () -> {
                check("mirror_fights", !enemy.body.isValid() || enemy.body.getHealth() < before, "enemy " + before + " -> " + (enemy.body.isValid() ? enemy.body.getHealth() : 0));
                hb.bots.remove(student);
                hb.bots.remove(enemy);
                Bot dummy = mirrors.dummy(at, null);
                Bukkit.getScheduler().runTaskLater(hb, () -> {
                    dummy.body.damage(1000);
                    check("training_dummy", dummy.body.isValid() && !dummy.body.isDead(), "health " + dummy.body.getHealth());
                    hb.bots.remove(dummy);
                    mirrors.stop();
                    w.removePluginChunkTickets(hb);
                    done.run();
                }, 20L);
            }, 80L);
        }, 20L);
    }

    /** Load test: two 150-bot armies fight for 10 seconds, and the real cost is reported. */
    private void crowd(World w, Location at, Runnable done) {
        int old = hb.bots.maxBots;
        hb.bots.maxBots = 1000;
        for (int dx = -2; dx <= 3; dx++) for (int dz = -2; dz <= 3; dz++) w.addPluginChunkTicket((at.getBlockX() >> 4) + dx, (at.getBlockZ() >> 4) + dz, hb);
        List<Bot> all = new ArrayList<>();
        try {
            for (int k = 0; k < 300; k++) {
                double[] slot = dev.arena.homebase.common.ArmyType.slot(k % 150, 150);
                boolean red = k < 150;
                all.add(hb.bots.spawn(at.clone().add(slot[0], 0, red ? -slot[1] : slot[1] + 8), k % 3 == 0 ? Bot.Arch.ARCHER : Bot.Arch.STACKED,
                    Bot.Tier.NORMAL, red ? "bench-red" : "bench-blue", null, "B" + k));
            }
        } catch (Exception e) { check("bots_crowd", false, e.toString()); }
        hb.bots.resetStats();
        Bukkit.getScheduler().runTaskLater(hb, () -> {
            long alive = all.stream().filter(b -> b.body.isValid() && !b.body.isDead()).count();
            double ai = hb.bots.averageTickMs(), mspt = Bukkit.getAverageTickTime();
            long engaged = all.stream().filter(b -> b.body.isValid() && b.target != null).count();
            long hurt = all.stream().filter(b -> !b.body.isValid() || b.body.isDead() || b.body.getHealth() < b.body.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH).getValue()).count();
                check("bots_fight", engaged > alive / 2 && hurt > 10, engaged + " engaged, " + hurt + " hurt or fallen");
            check("bots_crowd", all.size() == 300 && ai < hb.bots.budgetMs + 3, String.format(Locale.ROOT, "300 bots, %d alive after 200 ticks, AI avg %.2f ms/tick, server %.1f MSPT", alive, ai, mspt));
            for (Bot b : all) hb.bots.remove(b);
            hb.bots.maxBots = old;
            // Frozen crowd benchmark (50 zero-AI mannequins + real O(1) blast kill + batched death messages)
            var fc = new dev.arena.homebase.bots.CrowdService(hb);
            fc.summon(w, at.getX(), at.getY(), at.getZ(), 50, Bot.Arch.STACKED, true, true, 14.0);
            Bukkit.getScheduler().runTaskLater(hb, () -> {
                int cnt = fc.count(), cells = fc.cells();
                double avg = fc.averageTickMs();
                int killed = fc.blast(w, at.getX(), at.getY(), at.getZ(), 24.0, "NukeTest");
                fc.flushDeaths();
                int left = fc.count(), leftCells = fc.cells(), lines = fc.emittedDeathLines();
                fc.stop();
                check("frozen_crowd", cnt == 50 && cells > 0 && avg < 2.0 && killed == 50 && left == 0 && leftCells == 0 && lines == 6,
                    String.format(Locale.ROOT, "%d frozen bots, %d cells, avg %.3f ms/tick, blast killed=%d, left=%d, lines=%d", cnt, cells, avg, killed, left, lines));
                done.run();
            }, 30L);
        }, 200L);
    }

    /** The Null kit, the clown rule and the two silent cannons, on a stone pad high above the terrain. */
    private void extras(World w, Location near, Runnable done) {
        int y = Math.min(dev.arena.homebase.core.Platform.maxY(w) - 60, near.getBlockY() + 40), x = near.getBlockX(), z = near.getBlockZ();
        for (int dx = -8; dx <= 8; dx++) for (int dz = -8; dz <= 8; dz++) w.getBlockAt(x + dx, y - 1, z + dz).setType(org.bukkit.Material.STONE, false);
        Location at = new Location(w, x + 0.5, y, z + 0.5);
        List<org.bukkit.entity.Entity> temp = new ArrayList<>();
        var cannons = new dev.arena.homebase.modes.SilentCannons(hb, (t, r) -> Bukkit.getScheduler().runTaskLater(hb, r, t), temp);
        try {
            Bot nul = hb.bots.spawn(at.clone().add(6, 0, 6), Bot.Arch.NULL, Bot.Tier.HARD, "kit", null, "N");
            var eq = nul.body.getEquipment();
            var helm = eq.getHelmet() == null ? null : (org.bukkit.inventory.meta.ArmorMeta) eq.getHelmet().getItemMeta();
            check("null_kit", helm != null && helm.getTrim() != null && helm.getTrim().getPattern() == org.bukkit.inventory.meta.trim.TrimPattern.FLOW
                && eq.getItemInMainHand().getType() == org.bukkit.Material.NETHERITE_SWORD && eq.getItemInOffHand().getType() == org.bukkit.Material.SHIELD,
                eq.getItemInMainHand().getType() + " / " + eq.getItemInOffHand().getType());
            hb.bots.remove(nul);

            Bot gen = hb.bots.spawn(at.clone().add(5, 0, 5), Bot.Arch.NULL, Bot.Tier.HARD, "kit", null, "_x_6_00");
            Bot cmd = hb.bots.spawn(at.clone().add(4, 0, 5), Bot.Arch.NULL, Bot.Tier.HARD, "kit", null, "________");
            double genHp = gen.body.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH).getValue();
            double cmdHp = cmd.body.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH).getValue();
            check("null_ranks", genHp == 70.0 && cmdHp == 80.0, "generalHp=" + genHp + " commanderHp=" + cmdHp);
            hb.bots.remove(gen);
            hb.bots.remove(cmd);

            boolean prevTab = hb.hideTabList;
            hb.hideTabList = true;
            hb.applyAllTabVisibility();
            hb.hideTabList = false;
            hb.applyAllTabVisibility();
            hb.hideTabList = prevTab;
            hb.applyAllTabVisibility();
            check("hide_tab_list", true, "toggled cleanly");

            Bot clown = hb.bots.spawn(at, Bot.Arch.CLOWN, Bot.Tier.NORMAL, "c", null, "Clown");
            Bot other = hb.bots.spawn(at.clone().add(3, 0, 0), Bot.Arch.ARCHER, Bot.Tier.NORMAL, "o", null, "Other");
            boolean visible = hb.bots.scan(clown) == other.body;
            other.body.addPotionEffect(new org.bukkit.potion.PotionEffect(org.bukkit.potion.PotionEffectType.INVISIBILITY, 1000, 0));
            boolean invisible = hb.bots.scan(clown) == null;
            other.body.removePotionEffect(org.bukkit.potion.PotionEffectType.INVISIBILITY);
            var clownKit = hb.kits.load("clownsoldier");
            if (clownKit != null) hb.kits.wear(other.body.getEquipment(), clownKit);
            boolean trimmed = hb.bots.scan(clown) == null;
            check("clown_rule", visible && invisible && trimmed, "attacks visible=" + visible + " spares invisible=" + invisible + " spares trims=" + trimmed);
            hb.bots.remove(clown);
            hb.bots.remove(other);
        } catch (Exception e) { check("clown_rule", false, e.toString()); }

        newBehaviour(w, at, cannons, () -> anvilAndCubes(w, at, cannons, temp, done));
    }

    /** Black Null skin, the clown leader's kit, cobwebs and lava, and the TNT minecart cannon. */
    private void newBehaviour(World w, Location at, dev.arena.homebase.modes.SilentCannons cannons, Runnable done) {
        int x = at.getBlockX(), y = at.getBlockY(), z = at.getBlockZ();
        Bot nul = hb.bots.spawn(at.clone().add(6, 0, 6), Bot.Arch.NULL, Bot.Tier.HARD, "skin", null, "N");
        Bot leader = hb.bots.spawn(at.clone().add(-6, 0, -6), Bot.Arch.CLOWN, Bot.Tier.NORMAL, "lead", null, "Leader");
        hb.bots.dressLeader(leader.body.getEquipment());
        var held = leader.body.getEquipment().getItemInOffHand().getType();
        check("clown_leader_kit", held == org.bukkit.Material.TOTEM_OF_UNDYING && leader.body.getEquipment().getItemInMainHand().getType() == org.bukkit.Material.NETHERITE_SWORD
            && hb.bots.spared(leader.body), leader.body.getEquipment().getItemInMainHand().getType() + " / " + held);
        hb.bots.remove(leader);
        Bukkit.getScheduler().runTaskLater(hb, () -> {
            // On Fabric the Cardboard fixes mod writes the skin and tags the bot once the entity really holds it.
            var body = dev.arena.homebase.core.Platform.CARDBOARD ? null : nul.body.getProfile().skinPatch().body();
            boolean black = dev.arena.homebase.core.Platform.CARDBOARD ? nul.body.getScoreboardTags().contains("homebase_skin_ok")
                : body != null && body.value().equals("block/black_concrete");
            Bot nullB = hb.bots.spawn(at.clone().add(2, 0, 0), Bot.Arch.NULL, Bot.Tier.HARD, "null-b", null, "NullB");
        Bot foe = hb.bots.spawn(at.clone().add(6, 0, 0), Bot.Arch.STACKED, Bot.Tier.NORMAL, "foe", null, "Foe");
        org.bukkit.entity.LivingEntity picked = hb.bots.scan(nul);
        boolean sparesNull = foe.body.equals(picked) && !nullB.body.equals(picked);
        int thrownBefore = hb.bots.nullPotionsThrown;
        hb.bots.throwPotion(nul, foe.body, org.bukkit.potion.PotionType.STRONG_HEALING);
        hb.bots.throwPotion(nul, foe.body, org.bukkit.potion.PotionType.TURTLE_MASTER);
        boolean potionsOk = hb.bots.nullPotionsThrown == thrownBefore + 2;
        check("null_rules", sparesNull && potionsOk, "sparesNull=" + sparesNull + " potions=" + potionsOk + " picked=" + (picked == null ? "null" : picked.getName()));
        hb.bots.remove(nullB); hb.bots.remove(foe);
        check("null_totem_default", dev.arena.homebase.modes.UnstableMode.NULL_GUARD == 50, "count=" + dev.arena.homebase.modes.UnstableMode.NULL_GUARD);
        check("null_black_skin", black && !nul.body.hasPotionEffect(org.bukkit.potion.PotionEffectType.INVISIBILITY), String.valueOf(dev.arena.homebase.core.Platform.CARDBOARD ? nul.body.getScoreboardTags() : body));
            hb.bots.remove(nul);
            boolean prevUtil = hb.bots.clownUtilities;
            hb.bots.clownUtilities = true;
            Bot clown = hb.bots.spawn(at, Bot.Arch.CLOWN, Bot.Tier.NORMAL, "c", null, "Clown");
            Bot victim = hb.bots.spawn(at.clone().add(3, 0, 0), Bot.Arch.STACKED, Bot.Tier.NORMAL, "v", null, "Victim");
            boolean[] seen = new boolean[2];
            var watch = Bukkit.getScheduler().runTaskTimer(hb, () -> {
                for (int dx = -7; dx <= 7; dx++) for (int dz = -7; dz <= 7; dz++) for (int dy = 0; dy < 3; dy++) {
                    var type = w.getBlockAt(x + dx, y + dy, z + dz).getType();
                    if (type == org.bukkit.Material.COBWEB) seen[0] = true;
                    if (type == org.bukkit.Material.LAVA) seen[1] = true;
                }
            }, 1L, 2L);
            Bukkit.getScheduler().runTaskLater(hb, () -> {
                watch.cancel();
                hb.bots.clownUtilities = prevUtil;
                hb.bots.removeAll();
                int left = 0;
                for (int dx = -8; dx <= 8; dx++) for (int dz = -8; dz <= 8; dz++) for (int dy = 0; dy < 3; dy++) {
                    var type = w.getBlockAt(x + dx, y + dy, z + dz).getType();
                    if (type == org.bukkit.Material.COBWEB || type == org.bukkit.Material.LAVA) left++;
                }
                check("clown_utilities", seen[0] && seen[1] && left == 0 && hb.bots.utilityBlocks() == 0, "cobweb=" + seen[0] + " lava=" + seen[1] + " left after=" + left);
                Bot target = hb.bots.spawn(at, Bot.Arch.STACKED, Bot.Tier.NORMAL, null, null, "Cart target");
                var carts = cannons.minecarts(null, at);
                boolean quiet = carts.size() == 25 && carts.stream().allMatch(org.bukkit.entity.Entity::isSilent);
                Bukkit.getScheduler().runTaskLater(hb, () -> {
                    boolean hurt = !target.body.isValid() || target.body.isDead() || target.body.getHealth() < 24 || target.totems < 2;
                    long flying = carts.stream().filter(org.bukkit.entity.Entity::isValid).count();
                    int broken = 0;
                    for (int dx = -8; dx <= 8; dx++) for (int dz = -8; dz <= 8; dz++) if (w.getBlockAt(x + dx, y - 1, z + dz).getType().isAir()) broken++;
                    check("minecart_cannon", quiet && hurt && flying == 0 && broken > 10, "silent=" + quiet + " hurt=" + hurt + " carts left=" + flying + " floor blocks broken=" + broken);
                    hb.bots.remove(target);
                    for (int dx = -8; dx <= 8; dx++) for (int dz = -8; dz <= 8; dz++) w.getBlockAt(x + dx, y - 1, z + dz).setType(org.bukkit.Material.STONE, false);
                    done.run();
                }, 100L);
            }, 160L);
        }, 10L);
    }

    private void anvilAndCubes(World w, Location at, dev.arena.homebase.modes.SilentCannons cannons, List<org.bukkit.entity.Entity> temp, Runnable done) {
        int x = at.getBlockX(), y = at.getBlockY(), z = at.getBlockZ();
        Bot target = hb.bots.spawn(at, Bot.Arch.STACKED, Bot.Tier.NORMAL, null, null, "Anvil target");
        var anvils = cannons.anvil(at);
        boolean silent = anvils.size() == 49 && anvils.stream().allMatch(org.bukkit.entity.Entity::isSilent);
        Bukkit.getScheduler().runTaskLater(hb, () -> {
            boolean hurt = !target.body.isValid() || target.body.isDead() || target.body.getHealth() < 24 || target.totems < 2;
            int placed = 0;
            for (int dx = -4; dx <= 4; dx++) for (int dz = -4; dz <= 4; dz++) for (int dy = 0; dy < 4; dy++)
                if (w.getBlockAt(x + dx, y + dy, z + dz).getType().name().endsWith("ANVIL")) placed++;
            check("anvil_cannon", silent && hurt && placed == 0, anvils.size() + " silent=" + silent + " hurt=" + hurt + " anvils left=" + placed);
            hb.bots.remove(target);
            Bot second = hb.bots.spawn(at, Bot.Arch.STACKED, Bot.Tier.NORMAL, null, null, "Cube target");
            cannons.sulfur(null, at);
            Bukkit.getScheduler().runTaskLater(hb, () -> {
                boolean wounded = !second.body.isValid() || second.body.isDead() || second.body.getHealth() < 24 || second.totems < 2;
                int broken = 0;
                for (int dx = -8; dx <= 8; dx++) for (int dz = -8; dz <= 8; dz++) if (w.getBlockAt(x + dx, y - 1, z + dz).getType().isAir()) broken++;
                check("sulfur_cannon", wounded && broken > 10 && temp.stream().noneMatch(e -> e instanceof org.bukkit.entity.BlockDisplay),
                    "target hurt=" + wounded + " floor blocks broken=" + broken);
                hb.bots.remove(second);
                for (int dx = -8; dx <= 8; dx++) for (int dz = -8; dz <= 8; dz++) w.getBlockAt(x + dx, y - 1, z + dz).setType(org.bukkit.Material.AIR, false);
                done.run();
            }, 160L);
        }, 80L);
    }

    private static boolean classExists(String n) { try { Class.forName(n); return true; } catch (ClassNotFoundException e) { return false; } }
}
