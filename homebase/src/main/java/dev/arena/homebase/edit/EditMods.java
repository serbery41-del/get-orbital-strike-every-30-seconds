package dev.arena.homebase.edit;

import dev.arena.homebase.common.Schem;
import dev.arena.homebase.common.Structures;

import dev.arena.homebase.core.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;

/** World Edit and Schematics panel switches. */
public final class EditMods {
    private EditMods() {}

    static String eta(long blocks) { return String.format(Locale.ROOT, "~%.0fs", Math.max(1, blocks / 12000.0 / 20.0)); }

    public static class WorldEdit extends Mod {
        private record Brush(Material item, String shape, String pattern, int radius) {}
        private final Map<UUID, Brush> brushes = new HashMap<>();

        @Override protected void onStart() {
            hb.edits.budget(i("max_ms"));
            command("/wand", "homebase.admin", (s, a) -> { Ui.player(s).getInventory().addItem(new org.bukkit.inventory.ItemStack(Material.WOODEN_AXE)); Ui.ok(s, "Left-click a block for pos1, right-click for pos2."); });
            command("/pos1", "homebase.admin", (s, a) -> pos(Ui.player(s), Ui.player(s).getLocation().getBlock(), true));
            command("/pos2", "homebase.admin", (s, a) -> pos(Ui.player(s), Ui.player(s).getLocation().getBlock(), false));
            command("/set", "homebase.admin", (s, a) -> {
                Player p = Ui.player(s);
                if (a.length < 1) throw new IllegalArgumentException("//set <block|50%stone,50%dirt>");
                EditQueue.Session ss = hb.edits.session(p.getUniqueId());
                Shapes.Shape sel = ss.selection();
                run(p, ss, "Set", ss.pos1.getWorld(), sel, EditQueue.pattern(String.join(",", a)));
            });
            command("/replace", "homebase.admin", (s, a) -> {
                Player p = Ui.player(s);
                if (a.length < 2) throw new IllegalArgumentException("//replace <from,from2> <to pattern>");
                Set<Material> from = Parse.materials(a[0]);
                if (from.isEmpty()) throw new IllegalArgumentException("Unknown block(s): " + a[0]);
                EditQueue.Source to = EditQueue.pattern(a[1]);
                EditQueue.Session ss = hb.edits.session(p.getUniqueId());
                Shapes.Shape sel = ss.selection();
                run(p, ss, "Replace", ss.pos1.getWorld(), sel, (x, y, z, cur) -> from.contains(cur.getType()) ? to.at(x, y, z, cur) : null);
            });
            command("/copy", "homebase.admin", (s, a) -> {
                Player p = Ui.player(s);
                EditQueue.Session ss = hb.edits.session(p.getUniqueId());
                Shapes.Cuboid r = (Shapes.Cuboid) ss.selection();
                if (r.volumeBox() > i("max_blocks")) throw new IllegalArgumentException("Selection is " + r.volumeBox() + " blocks; the limit is " + i("max_blocks") + ".");
                EditQueue.CopyJob job = new EditQueue.CopyJob(p, ss.pos1.getWorld(), r, p.getLocation());
                hb.edits.submit(job, () -> { ss.clipboard = job.result; });
                Ui.info(p, "Copying " + r.volumeBox() + " blocks (" + eta(r.volumeBox()) + "). //paste places it relative to where you stand now.");
            });
            command("/paste", "homebase.admin", (s, a) -> {
                Player p = Ui.player(s);
                EditQueue.Clipboard c = hb.edits.session(p.getUniqueId()).clipboard;
                Mod schem = hb.modules.get("schematics", Mod.class);
                int limit = c != null && !c.source.equals("copy") && schem != null ? hb.settings.i(schem.feature(), "paste_limit") : i("max_blocks");
                paste(hb, p, limit);
            });
            command("/undo", "homebase.admin", (s, a) -> {
                Player p = Ui.player(s);
                EditQueue.Undo u = hb.edits.session(p.getUniqueId()).history.pollFirst();
                if (u == null) throw new IllegalStateException("Nothing to undo.");
                hb.edits.submit(new EditQueue.UndoJob(p, u), null);
                Ui.info(p, "Undoing " + u.size + " block changes...");
            });
            for (String shape : List.of("sphere", "hsphere", "cyl", "hcyl", "pyramid", "hpyramid")) {
                command("/" + shape, "homebase.admin", (s, a) -> {
                    Player p = Ui.player(s);
                    if (a.length < 2) throw new IllegalArgumentException("//" + shape + " <pattern> <radius|size>" + (shape.contains("cyl") ? " [height]" : ""));
                    int r = Integer.parseInt(a[1]);
                    if (r < 1 || r > 200) throw new IllegalArgumentException("Radius/size must be 1-200");
                    int h = a.length > 2 ? Integer.parseInt(a[2]) : 1;
                    Block at = p.getLocation().getBlock();
                    run(p, hb.edits.session(p.getUniqueId()), shape, p.getWorld(), shape(shape, at, r, h), EditQueue.pattern(a[0]));
                });
            }
            command("/brush", "homebase.admin", (s, a) -> {
                Player p = Ui.player(s);
                Material held = p.getInventory().getItemInMainHand().getType();
                if (a.length >= 1 && a[0].equalsIgnoreCase("none")) { brushes.remove(p.getUniqueId()); Ui.ok(p, "Brush removed."); return; }
                if (a.length < 3) throw new IllegalArgumentException("//brush <sphere|cyl> <pattern> <radius>  (hold the item to bind)");
                if (held.isAir() || held == Material.WOODEN_AXE) throw new IllegalArgumentException("Hold an item (not the wand) to bind the brush to.");
                EditQueue.pattern(a[1]);
                int r = Integer.parseInt(a[2]);
                if (r < 1 || r > 20) throw new IllegalArgumentException("Brush radius must be 1-20");
                brushes.put(p.getUniqueId(), new Brush(held, a[0].toLowerCase(Locale.ROOT), a[1], r));
                Ui.ok(p, "Brush bound to " + Bans.pretty(held) + ": right-click to paint (range 200).");
            });
        }

        static Shapes.Shape shape(String shape, Block at, int r, int h) {
            return switch (shape) {
                case "sphere" -> new Shapes.Sphere(at.getX(), at.getY(), at.getZ(), r, false);
                case "hsphere" -> new Shapes.Sphere(at.getX(), at.getY(), at.getZ(), r, true);
                case "cyl" -> new Shapes.Cylinder(at.getX(), at.getY(), at.getZ(), r, h, false);
                case "hcyl" -> new Shapes.Cylinder(at.getX(), at.getY(), at.getZ(), r, h, true);
                case "pyramid" -> new Shapes.Pyramid(at.getX(), at.getY(), at.getZ(), r, false);
                default -> new Shapes.Pyramid(at.getX(), at.getY(), at.getZ(), r, true);
            };
        }

        private void pos(Player p, Block b, boolean first) {
            EditQueue.Session ss = hb.edits.session(p.getUniqueId());
            if (first) ss.pos1 = b.getLocation(); else ss.pos2 = b.getLocation();
            String size = "";
            if (ss.pos1 != null && ss.pos2 != null && ss.pos1.getWorld().equals(ss.pos2.getWorld())) size = " (" + ss.selection().volumeBox() + " blocks)";
            Ui.info(p, (first ? "Pos1" : "Pos2") + " set to " + b.getX() + ", " + b.getY() + ", " + b.getZ() + size);
        }

        private void run(Player p, EditQueue.Session ss, String what, World w, Shapes.Shape shape, EditQueue.Source src) {
            long vol = shape.volumeBox();
            if (vol > i("max_blocks")) throw new IllegalArgumentException("That's " + vol + " blocks; the limit is " + i("max_blocks") + " (World › World Edit).");
            EditQueue.ShapeJob job = new EditQueue.ShapeJob(what, p, w, shape, src);
            hb.edits.submit(job, () -> push(ss, job.undo, i("history")));
            Ui.info(p, String.format(Locale.ROOT, "%s queued: up to %,d blocks (%s at %d ms per tick).", what, vol, eta(vol), hb.edits.budgetMs()));
        }

        @EventHandler
        public void wand(PlayerInteractEvent e) {
            Player p = e.getPlayer();
            if (e.getHand() != EquipmentSlot.HAND || !p.hasPermission("homebase.admin")) return;
            Material held = p.getInventory().getItemInMainHand().getType();
            if (held == Material.WOODEN_AXE && e.getClickedBlock() != null) {
                if (e.getAction() == Action.LEFT_CLICK_BLOCK) { e.setCancelled(true); pos(p, e.getClickedBlock(), true); }
                else if (e.getAction() == Action.RIGHT_CLICK_BLOCK) { e.setCancelled(true); pos(p, e.getClickedBlock(), false); }
                return;
            }
            Brush br = brushes.get(p.getUniqueId());
            if (br != null && held == br.item() && (e.getAction() == Action.RIGHT_CLICK_AIR || e.getAction() == Action.RIGHT_CLICK_BLOCK)) {
                e.setCancelled(true);
                Block target = p.getTargetBlockExact(200);
                if (target == null) return;
                EditQueue.Session ss = hb.edits.session(p.getUniqueId());
                EditQueue.ShapeJob job = new EditQueue.ShapeJob("Brush", null, p.getWorld(), shape(br.shape().startsWith("cyl") ? "cyl" : "sphere", target, br.radius(), br.radius()), EditQueue.pattern(br.pattern()));
                hb.edits.submit(job, () -> push(ss, job.undo, i("history")));
            }
        }
    }

    static void push(EditQueue.Session ss, EditQueue.Undo u, int max) {
        if (u.size == 0) return;
        ss.history.addFirst(u);
        while (ss.history.size() > max) ss.history.removeLast();
    }

    static void paste(dev.arena.homebase.HomebasePlugin hb, Player p, int limit) {
        EditQueue.Session ss = hb.edits.session(p.getUniqueId());
        EditQueue.Clipboard c = ss.clipboard;
        if (c == null) throw new IllegalStateException("Your clipboard is empty: //copy or /schem load first.");
        if (c.blocks() > limit) throw new IllegalArgumentException("Clipboard has " + c.blocks() + " blocks; the limit is " + limit + ".");
        Block at = p.getLocation().getBlock();
        EditQueue.PasteJob job = new EditQueue.PasteJob("Paste", p, p.getWorld(), c, at.getX() + c.offX, at.getY() + c.offY, at.getZ() + c.offZ);
        hb.edits.submit(job, () -> push(ss, job.undo, 10));
        Ui.info(p, String.format(Locale.ROOT, "Pasting %,d blocks (%s) at %d ms per tick. //undo reverts it.", c.blocks(), eta(c.blocks()), hb.edits.budgetMs()));
    }

    /** Converts a parsed litematic into a clipboard (main thread: block data creation). Unknown states are skipped. */
    public static EditQueue.Clipboard clipboard(Litematic l, int[] unknownOut) {
        BlockData[] palette = new BlockData[l.palette.size()];
        int unknown = 0;
        for (int i = 0; i < palette.length; i++) {
            try { palette[i] = Bukkit.createBlockData(l.palette.get(i)); }
            catch (IllegalArgumentException e) {
                String bare = l.palette.get(i).replaceAll("\\[.*", "");
                try { palette[i] = Bukkit.createBlockData(bare); } catch (IllegalArgumentException e2) { palette[i] = null; unknown++; }
            }
        }
        if (unknownOut != null && unknownOut.length > 0) unknownOut[0] = unknown;
        return new EditQueue.Clipboard(l.sizeX, l.sizeY, l.sizeZ, 0, 0, 0, palette, l.pos, l.pal, l.name);
    }

    public static Litematic load(dev.arena.homebase.HomebasePlugin hb, String name) throws IOException {
        String file = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_\\-]", "");
        Path p = hb.getDataFolder().toPath().resolve("schematics").resolve(file + ".litematic");
        if (Files.isRegularFile(p)) try (InputStream in = Files.newInputStream(p)) { return Litematic.read(in); }
        Path sponge = p.resolveSibling(file + ".schem");
        if (Files.isRegularFile(sponge)) try (InputStream in = Files.newInputStream(sponge)) { return Schem.read(file, in); }
        if (Structures.NAMES.contains(file)) return Structures.build(file);
        InputStream res = hb.getResource("schematics/" + file + ".litematic");
        if (res == null) throw new FileNotFoundException("No schematic called " + name + ". Put .litematic files in plugins/Homebase/schematics.");
        try (res) { return Litematic.read(res); }
    }

    public static class Schematics extends Mod {
        @Override protected void onStart() {
            command("schem", "homebase.admin", this::schem);
            File dir = new File(hb.getDataFolder(), "schematics");
            if (!dir.exists()) dir.mkdirs();
        }
        private void schem(CommandSender s, String[] a) {
            String sub = a.length == 0 ? "list" : a[0].toLowerCase(Locale.ROOT);
            switch (sub) {
                case "list" -> {
                    Set<String> names = new TreeSet<>(Maps.BUILT_IN);
                    File[] files = new File(hb.getDataFolder(), "schematics").listFiles((d, n) -> n.endsWith(".litematic") || n.endsWith(".schem"));
                    if (files != null) for (File f : files) names.add(f.getName().replaceAll("\\.(litematic|schem)$", ""));
                    Ui.info(s, "Schematics: " + String.join(", ", names));
                }
                case "load" -> {
                    Player p = Ui.player(s);
                    String name = a.length > 1 ? a[1] : "null_capital";
                    Ui.info(p, "Loading " + name + " in the background...");
                    Bukkit.getScheduler().runTaskAsynchronously(hb, () -> {
                        try {
                            Litematic l = load(hb, name);
                            Bukkit.getScheduler().runTask(hb, () -> {
                                int[] unknown = {0};
                                hb.edits.session(p.getUniqueId()).clipboard = clipboard(l, unknown);
                                p.sendMessage(Component.text(String.format(Locale.ROOT, "Loaded %s by %s: %d×%d×%d, %,d blocks, %d palette states%s. Block entities (sign text, chest contents) are not restored. //paste or /schem paste puts its corner at your feet.",
                                    l.name, l.author, l.sizeX, l.sizeY, l.sizeZ, l.blocks(), l.palette.size(), unknown[0] > 0 ? ", " + unknown[0] + " unknown states skipped" : ""), Ui.ON));
                            });
                        } catch (Exception e) {
                            Bukkit.getScheduler().runTask(hb, () -> p.sendMessage(Component.text("Couldn't load " + name + ": " + e.getMessage(), Ui.BAD)));
                        }
                    });
                }
                case "paste" -> paste(hb, Ui.player(s), i("paste_limit"));
                default -> Ui.info(s, "/schem list · /schem load <name> · /schem paste");
            }
        }
    }
}
