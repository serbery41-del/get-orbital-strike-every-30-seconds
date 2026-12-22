package dev.arena.homebase.modules;

import dev.arena.homebase.core.*;
import dev.arena.homebase.kits.KitLibrary;
import dev.arena.homebase.modes.SmpItems;
import io.papermc.paper.event.entity.EntityKnockbackEvent;
import io.papermc.paper.event.player.PlayerShieldDisableEvent;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.event.world.LootGenerateEvent;
import org.bukkit.inventory.*;
import org.bukkit.inventory.view.AnvilView;

/** Combat and item features added in 1.1 (the former "Coming soon" entries plus Duels). */
public final class CombatItemExtras {
    private CombatItemExtras() {}

    // ---------------- Combat ----------------

    /** Scales the knockback players take from hits (horizontal and vertical separately). */
    public static class Knockback extends Mod {
        @EventHandler(ignoreCancelled = true)
        public void kb(EntityKnockbackEvent e) {
            if (b("players_only") && !(e.getEntity() instanceof Player)) return;
            if (e.getCause() != EntityKnockbackEvent.Cause.ENTITY_ATTACK && e.getCause() != EntityKnockbackEvent.Cause.SWEEP_ATTACK) return;
            var v = e.getKnockback().clone();
            double h = i("horizontal") / 100.0, y = i("vertical") / 100.0;
            v.setX(v.getX() * h); v.setZ(v.getZ() * h); v.setY(v.getY() * y);
            e.setKnockback(v);
        }
    }

    /** 1.8-style PvP: no attack cooldown (attack speed 1024) and optionally no sweeping hits. */
    public static class LegacyPvp extends Mod {
        private static void speed(Player p, double v) { AttributeInstance a = p.getAttribute(Attribute.ATTACK_SPEED); if (a != null) a.setBaseValue(v); }
        @Override protected void onStart() { for (Player p : Bukkit.getOnlinePlayers()) speed(p, 1024); }
        @Override protected void onStop() { for (Player p : Bukkit.getOnlinePlayers()) speed(p, 4.0); }
        @EventHandler public void join(PlayerJoinEvent e) { speed(e.getPlayer(), 1024); }
        @EventHandler(ignoreCancelled = true)
        public void sweep(EntityDamageByEntityEvent e) {
            if (b("no_sweep") && e.getCause() == EntityDamageEvent.DamageCause.ENTITY_SWEEP_ATTACK && e.getDamager() instanceof Player) e.setCancelled(true);
        }
    }

    /** How long an axe disables shields and how fast a raised shield starts blocking. */
    public static class ShieldTuning extends Mod {
        @Override protected void onStart() { for (Player p : Bukkit.getOnlinePlayers()) p.setShieldBlockingDelay(i("block_delay")); }
        @Override protected void onStop() { for (Player p : Bukkit.getOnlinePlayers()) p.setShieldBlockingDelay(5); }
        @EventHandler public void join(PlayerJoinEvent e) { e.getPlayer().setShieldBlockingDelay(i("block_delay")); }
        @EventHandler(ignoreCancelled = true) public void disable(PlayerShieldDisableEvent e) { e.setCooldown(i("axe_ticks")); }
    }

    /** /duel <player> [kit]: both fight with a kit (or their own gear); nobody loses items; everyone else can't interfere. */
    public static class Duels extends Mod {
        private record Saved(ItemStack[] inv, int level, float exp, double health, int food) {}
        private final Map<UUID, UUID> invites = new HashMap<>(), opponents = new HashMap<>();
        private final Map<UUID, String> inviteKit = new HashMap<>();
        private final Map<UUID, Long> inviteAt = new HashMap<>();
        private final Map<UUID, Saved> saved = new HashMap<>();
        private final Set<UUID> restoreOnRespawn = new HashSet<>();

        @Override protected void onStart() {
            command("duel", null, (s, a) -> {
                Player p = Ui.player(s);
                if (a.length == 0) { Ui.info(p, "/duel <player> [kit] · /duel accept · /duel deny"); return; }
                switch (a[0].toLowerCase(Locale.ROOT)) {
                    case "accept" -> accept(p);
                    case "deny" -> { UUID from = invites.remove(p.getUniqueId()); Ui.info(p, from == null ? "No duel request." : "Denied."); }
                    default -> invite(p, Ui.online(a[0]), a.length > 1 ? KitLibrary.clean(a[1]) : s("kit"));
                }
            });
        }
        @Override protected void onStop() { for (UUID id : new ArrayList<>(opponents.keySet())) { Player p = Bukkit.getPlayer(id); if (p != null) restore(p); } opponents.clear(); }

        private void invite(Player p, Player t, String kit) {
            if (t.equals(p)) throw new IllegalArgumentException("You can't duel yourself.");
            if (opponents.containsKey(p.getUniqueId()) || opponents.containsKey(t.getUniqueId())) throw new IllegalStateException("One of you is already in a duel.");
            if (kit != null && !kit.isBlank() && !kit.equalsIgnoreCase("own") && !hb.kits.exists(kit.toLowerCase(Locale.ROOT))) throw new IllegalArgumentException("No kit called " + kit);
            invites.put(t.getUniqueId(), p.getUniqueId());
            inviteKit.put(t.getUniqueId(), kit == null ? "" : kit.toLowerCase(Locale.ROOT));
            inviteAt.put(t.getUniqueId(), System.currentTimeMillis());
            String with = kit == null || kit.isBlank() || kit.equalsIgnoreCase("own") ? "your own gear" : "the " + kit + " kit";
            t.sendMessage(Component.text(p.getName() + " wants to duel you with " + with + ". /duel accept or /duel deny (60s)", Ui.WARN));
            Ui.ok(p, "Duel request sent to " + t.getName() + ".");
        }

        private void accept(Player t) {
            UUID from = invites.remove(t.getUniqueId());
            Long at = inviteAt.remove(t.getUniqueId());
            String kit = inviteKit.remove(t.getUniqueId());
            Player p = from == null ? null : Bukkit.getPlayer(from);
            if (p == null || at == null || System.currentTimeMillis() - at > 60_000) throw new IllegalStateException("No duel request (or it ran out).");
            if (opponents.containsKey(p.getUniqueId()) || opponents.containsKey(t.getUniqueId())) throw new IllegalStateException("One of you is already in a duel.");
            KitLibrary.Kit k = kit == null || kit.isBlank() || kit.equals("own") ? null : hb.kits.load(kit);
            for (Player x : List.of(p, t)) {
                saved.put(x.getUniqueId(), new Saved(x.getInventory().getContents().clone(), x.getLevel(), x.getExp(), x.getHealth(), x.getFoodLevel()));
                if (k != null) hb.kits.apply(x, k, true, false);
                x.setHealth(x.getAttribute(Attribute.MAX_HEALTH).getValue());
                x.setFoodLevel(20);
                x.sendMessage(Component.text("Duel! " + p.getName() + " vs " + t.getName() + ". You keep your items whatever happens.", Ui.WARN));
            }
            opponents.put(p.getUniqueId(), t.getUniqueId());
            opponents.put(t.getUniqueId(), p.getUniqueId());
        }

        private void restore(Player p) {
            Saved sv = saved.remove(p.getUniqueId());
            opponents.remove(p.getUniqueId());
            if (sv == null) return;
            p.getInventory().setContents(sv.inv());
            p.setLevel(sv.level()); p.setExp(sv.exp());
            if (!p.isDead()) { p.setHealth(Math.min(sv.health(), p.getAttribute(Attribute.MAX_HEALTH).getValue())); p.setFoodLevel(sv.food()); }
        }

        private void end(Player loser, String why) {
            UUID other = opponents.get(loser.getUniqueId());
            Player winner = other == null ? null : Bukkit.getPlayer(other);
            Bukkit.getServer().sendMessage(Component.text((winner == null ? "?" : winner.getName()) + " won the duel against " + loser.getName() + why, Ui.WARN));
            if (winner != null) { Player w = winner; later(40, () -> { if (w.isOnline()) restore(w); }); opponents.remove(w.getUniqueId()); }
        }

        @EventHandler(priority = EventPriority.HIGH)
        public void death(PlayerDeathEvent e) {
            Player p = e.getEntity();
            if (!opponents.containsKey(p.getUniqueId())) return;
            e.setKeepInventory(true); e.getDrops().clear(); e.setKeepLevel(true); e.setDroppedExp(0);
            end(p, "");
            opponents.remove(p.getUniqueId());
            restoreOnRespawn.add(p.getUniqueId());
        }
        @EventHandler public void respawn(PlayerRespawnEvent e) {
            Player p = e.getPlayer();
            if (restoreOnRespawn.remove(p.getUniqueId())) later(1, () -> restore(p));
        }
        @EventHandler public void quit(PlayerQuitEvent e) {
            Player p = e.getPlayer();
            if (opponents.containsKey(p.getUniqueId())) { end(p, " (left the game)"); restore(p); }
            else if (saved.containsKey(p.getUniqueId())) restore(p);
        }
        /** Only the two duelists can hurt each other while a duel runs. */
        @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
        public void hit(EntityDamageByEntityEvent e) {
            Entity src = e.getDamager() instanceof Projectile pr && pr.getShooter() instanceof Entity sh ? sh : e.getDamager();
            if (!(src instanceof Player a) || !(e.getEntity() instanceof Player v)) return;
            UUID oa = opponents.get(a.getUniqueId()), ov = opponents.get(v.getUniqueId());
            if ((oa != null || ov != null) && !(v.getUniqueId().equals(oa))) e.setCancelled(true);
        }
    }

    // ---------------- Items ----------------

    /** In-game recipe editor: /homebase recipe new <id> opens a 3x3 grid + result slot; closing it saves the recipe. */
    public static class RecipeEditor extends Mod {
        static final int[] GRID = {10, 11, 12, 19, 20, 21, 28, 29, 30};
        static final int RESULT = 24;
        private final Map<String, NamespacedKey> registered = new HashMap<>();
        private static final class Holder implements InventoryHolder {
            final String id; Inventory inv;
            Holder(String id) { this.id = id; }
            @Override public Inventory getInventory() { return inv; }
        }
        @Override protected void onStart() {
            for (String id : hb.store.keys("recipes")) register(id);
            sub("recipe", (s, a) -> {
                String what = a.length == 0 ? "list" : a[0].toLowerCase(Locale.ROOT);
                switch (what) {
                    case "new", "edit" -> {
                        if (a.length < 2) throw new IllegalArgumentException("/homebase recipe new <id>");
                        String id = a[1].toLowerCase(Locale.ROOT);
                        if (!id.matches("[a-z0-9_]{1,32}")) throw new IllegalArgumentException("Recipe ids: a-z, 0-9 and _");
                        open(Ui.player(s), id);
                    }
                    case "delete" -> {
                        if (a.length < 2) throw new IllegalArgumentException("/homebase recipe delete <id>");
                        unregister(a[1].toLowerCase(Locale.ROOT));
                        hb.store.set("recipes." + a[1].toLowerCase(Locale.ROOT), null);
                        Ui.ok(s, "Deleted recipe " + a[1]);
                    }
                    default -> Ui.info(s, "Recipes: " + (hb.store.keys("recipes").isEmpty() ? "none" : String.join(", ", hb.store.keys("recipes"))) + " · /homebase recipe new <id> | delete <id>");
                }
            });
        }
        @Override protected void onStop() { for (String id : new ArrayList<>(registered.keySet())) unregister(id); }

        private void open(Player p, String id) {
            Holder h = new Holder(id);
            Inventory inv = dev.arena.homebase.core.Platform.inventory(h, 54, Component.text("Recipe: " + id + " (grid left, result right)"));
            h.inv = inv;
            ItemStack pane = new ItemStack(Material.GRAY_STAINED_GLASS_PANE);
            var meta = pane.getItemMeta(); meta.displayName(Component.text(" ")); pane.setItemMeta(meta);
            for (int n = 0; n < 54; n++) inv.setItem(n, pane);
            for (int g : GRID) inv.setItem(g, null);
            inv.setItem(RESULT, null);
            List<String> mats = hb.store.getList("recipes." + id + ".grid");
            for (int n = 0; n < Math.min(9, mats.size()); n++) { Material m = Material.matchMaterial(mats.get(n)); if (m != null && !m.isAir()) inv.setItem(GRID[n], new ItemStack(m)); }
            if (hb.store.get("recipes." + id + ".result") instanceof ItemStack r) inv.setItem(RESULT, r);
            p.openInventory(inv);
        }
        @EventHandler(ignoreCancelled = true)
        public void click(InventoryClickEvent e) {
            if (!(e.getView().getTopInventory().getHolder() instanceof Holder)) return;
            if (e.getClickedInventory() == e.getView().getTopInventory() && e.getSlot() != RESULT && Arrays.stream(GRID).noneMatch(g -> g == e.getSlot())) e.setCancelled(true);
        }
        @EventHandler
        public void close(InventoryCloseEvent e) {
            if (!(e.getInventory().getHolder() instanceof Holder h)) return;
            Inventory inv = e.getInventory();
            ItemStack result = inv.getItem(RESULT);
            List<String> grid = new ArrayList<>();
            boolean any = false;
            for (int g : GRID) { ItemStack i = inv.getItem(g); grid.add(i == null ? "AIR" : i.getType().name()); if (i != null && !i.getType().isAir()) any = true; }
            // Give the items back: the editor only records materials.
            for (int g : GRID) { ItemStack i = inv.getItem(g); if (i != null && !i.getType().isAir()) e.getPlayer().getInventory().addItem(i); }
            if (result != null) e.getPlayer().getInventory().addItem(result.clone());
            if (result == null || result.getType().isAir() || !any) { e.getPlayer().sendMessage(Component.text("Recipe not saved: put ingredients in the grid and a result on the right.", Ui.WARN)); return; }
            hb.store.set("recipes." + h.id + ".grid", grid);
            hb.store.set("recipes." + h.id + ".result", result.clone());
            unregister(h.id);
            boolean ok = register(h.id);
            e.getPlayer().sendMessage(Component.text(ok ? "Saved recipe " + h.id + "." : "That recipe couldn't be registered (see log).", ok ? Ui.ON : Ui.BAD));
        }
        private boolean register(String id) {
            List<String> grid = hb.store.getList("recipes." + id + ".grid");
            if (!(hb.store.get("recipes." + id + ".result") instanceof ItemStack result) || grid.size() != 9) return false;
            NamespacedKey key = new NamespacedKey(hb, "editor_" + id);
            Recipe r = Recipes.shaped(key, result, grid);
            if (r == null) return false;
            try { if (Bukkit.addRecipe(r, true)) { registered.put(id, key); return true; } }
            catch (Exception ex) { hb.getLogger().warning("Recipe " + id + ": " + ex); }
            return false;
        }
        private void unregister(String id) { NamespacedKey k = registered.remove(id); if (k != null) Bukkit.removeRecipe(k, true); }
    }

    /** Builds shaped recipes from 9 material names (row by row), trimming empty rows and columns. */
    public static final class Recipes {
        private Recipes() {}
        /** Returns the trimmed shape rows for 9 cells ("" or AIR = empty); empty list if all empty. Pure, unit-tested. */
        public static List<String> shape(List<String> cells) {
            int minR = 3, maxR = -1, minC = 3, maxC = -1;
            for (int n = 0; n < 9; n++) if (!empty(cells.get(n))) { minR = Math.min(minR, n / 3); maxR = Math.max(maxR, n / 3); minC = Math.min(minC, n % 3); maxC = Math.max(maxC, n % 3); }
            List<String> rows = new ArrayList<>();
            if (maxR < 0) return rows;
            for (int r = minR; r <= maxR; r++) {
                StringBuilder sb = new StringBuilder();
                for (int c = minC; c <= maxC; c++) sb.append(empty(cells.get(r * 3 + c)) ? ' ' : (char) ('a' + r * 3 + c));
                rows.add(sb.toString());
            }
            return rows;
        }
        static boolean empty(String s) { return s == null || s.isBlank() || s.equalsIgnoreCase("AIR"); }
        public static ShapedRecipe shaped(NamespacedKey key, ItemStack result, List<String> cells) {
            List<String> rows = shape(cells);
            if (rows.isEmpty()) return null;
            ShapedRecipe r = new ShapedRecipe(key, result);
            r.shape(rows.toArray(String[]::new));
            for (int n = 0; n < 9; n++) {
                if (empty(cells.get(n))) continue;
                char ch = (char) ('a' + n);
                if (rows.stream().noneMatch(row -> row.indexOf(ch) >= 0)) continue;
                Material m = Material.matchMaterial(cells.get(n));
                if (m == null) return null;
                r.setIngredient(ch, m);
            }
            return r;
        }
        /** "RESULT[:n]=ABC/DEF/GHI;A=ITEM;B=ITEM" -> {result, amount, 9 cells}. Pure, unit-tested. */
        public static Optional<Object[]> parseLine(String line) {
            String[] parts = line.split(";");
            int eq = parts[0].indexOf('=');
            if (eq <= 0) return Optional.empty();
            String res = parts[0].substring(0, eq).trim();
            int amount = 1;
            if (res.matches(".*:\\d+")) {
                amount = Integer.parseInt(res.substring(res.lastIndexOf(':') + 1));
                res = res.substring(0, res.lastIndexOf(':'));
            }
            String[] rows = parts[0].substring(eq + 1).replace("\r", "").split("/");
            if (rows.length == 0 || rows.length > 3) return Optional.empty();
            Map<Character, String> keys = new HashMap<>();
            for (int n = 1; n < parts.length; n++) { String p = parts[n].trim(); if (p.length() > 2 && p.charAt(1) == '=') keys.put(p.charAt(0), p.substring(2).trim()); }
            List<String> cells = new ArrayList<>(Collections.nCopies(9, "AIR"));
            for (int r = 0; r < rows.length; r++) for (int c = 0; c < Math.min(3, rows[r].length()); c++) {
                char ch = rows[r].charAt(c);
                if (ch == ' ' || ch == '_' || ch == '.') continue;
                String m = keys.get(ch);
                if (m == null) return Optional.empty();
                cells.set(r * 3 + c, m);
            }
            return Optional.of(new Object[]{res, amount, cells});
        }
    }

    /** Recipes written in the settings box (one per line or split with |). */
    public static class CustomCrafts extends Mod {
        private final List<NamespacedKey> keys = new ArrayList<>();
        @Override protected void onStart() {
            int n = 0;
            for (String line : s("recipes").split("[|\\n]")) {
                if (line.isBlank()) continue;
                n++;
                Optional<Object[]> spec = Recipes.parseLine(line.trim());
                if (spec.isEmpty()) { hb.getLogger().warning("Custom craft #" + n + " can't be read: " + line); continue; }
                Material m = Material.matchMaterial((String) spec.get()[0]);
                if (m == null) { hb.getLogger().warning("Custom craft #" + n + ": unknown item " + spec.get()[0]); continue; }
                @SuppressWarnings("unchecked") List<String> cells = (List<String>) spec.get()[2];
                NamespacedKey key = new NamespacedKey(hb, "custom_" + n);
                ShapedRecipe r = Recipes.shaped(key, new ItemStack(m, Math.max(1, Math.min(64, (Integer) spec.get()[1]))), cells);
                if (r != null && Bukkit.addRecipe(r, false)) keys.add(key);
            }
            if (!keys.isEmpty()) Bukkit.updateRecipes();
        }
        @Override protected void onStop() { for (NamespacedKey k : keys) Bukkit.removeRecipe(k, false); if (!keys.isEmpty()) Bukkit.updateRecipes(); keys.clear(); }
    }

    /** Removes "Too expensive!": anvil costs are capped at the chosen level. */
    public static class AnvilCostCap extends Mod {
        @EventHandler
        public void prepare(PrepareAnvilEvent e) {
            AnvilView v = e.getView();
            v.setMaximumRepairCost(10_000);
            if (v.getRepairCost() > i("cap")) v.setRepairCost(i("cap"));
            Bukkit.getScheduler().runTask(hb, () -> { if (v.getRepairCost() > i("cap")) v.setRepairCost(i("cap")); });
        }
    }

    /** Known duplication tricks blocked. */
    public static class DupePatches extends Mod {
        @EventHandler(ignoreCancelled = true)
        public void portal(EntityPortalEvent e) {
            if (e.getEntity() instanceof ChestedHorse h && h.isCarryingChest()) e.setCancelled(true);
            else if (b("storage_carts") && e.getEntity() instanceof Minecart && e.getEntity() instanceof InventoryHolder) e.setCancelled(true);
        }
        @EventHandler public void quit(PlayerQuitEvent e) { e.getPlayer().closeInventory(); }
        @EventHandler(ignoreCancelled = true)
        public void deadClick(InventoryClickEvent e) { if (e.getWhoClicked().isDead()) e.setCancelled(true); }
        @EventHandler(ignoreCancelled = true)
        public void book(PlayerEditBookEvent e) {
            int chars = 0;
            for (Component page : e.getNewBookMeta().pages()) chars += net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(page).length();
            if (e.getNewBookMeta().getPageCount() > 100 || chars > i("max_book_chars")) { e.setCancelled(true); e.getPlayer().sendMessage(Component.text("That book is too big.", Ui.BAD)); }
        }
    }

    /** SMP items get their own look: a vanilla item model per SMP item (or your resource pack's models). */
    public static class ItemPictures extends Mod {
        @Override protected void onStart() {
            // "tag=namespace:model"; a key ending in * matches every tag with that prefix; <tag> in the model is replaced by the item's tag.
            Map<String, String> map = new LinkedHashMap<>();
            for (String part : Parse.list(s("models"))) {
                int eq = part.indexOf('=');
                if (eq > 0) map.put(part.substring(0, eq).trim(), part.substring(eq + 1).trim().toLowerCase(Locale.ROOT));
            }
            SmpItems.pictures = tag -> {
                String raw = map.get(tag);
                if (raw == null) for (Map.Entry<String, String> e : map.entrySet())
                    if (e.getKey().endsWith("*") && tag.startsWith(e.getKey().substring(0, e.getKey().length() - 1))) { raw = e.getValue(); break; }
                return raw == null ? null : NamespacedKey.fromString(raw.replace("<tag>", tag.toLowerCase(Locale.ROOT)));
            };
            for (Player p : Bukkit.getOnlinePlayers()) pack(p);
        }
        @Override protected void onStop() { SmpItems.pictures = null; }
        @EventHandler public void join(PlayerJoinEvent e) { pack(e.getPlayer()); }
        private void pack(Player p) {
            String url = s("resource_pack").trim();
            if (url.isEmpty()) return;
            byte[] hash = null;
            String hex = s("pack_sha1").trim();
            if (hex.matches("[0-9a-fA-F]{40}")) { hash = new byte[20]; for (int n = 0; n < 20; n++) hash[n] = (byte) Integer.parseInt(hex.substring(n * 2, n * 2 + 2), 16); }
            p.setResourcePack(url, hash, b("required"));
        }
    }

    /** Adds extra loot to generated chests and removes unwanted items. */
    public static class LootTables extends Mod {
        @EventHandler(ignoreCancelled = true)
        public void loot(LootGenerateEvent e) {
            if (e.getInventoryHolder() == null && !b("mob_drops")) return;
            List<ItemStack> loot = new ArrayList<>(e.getLoot());
            Set<Material> remove = mats("remove");
            loot.removeIf(i -> i != null && remove.contains(i.getType()));
            for (String part : Parse.list(s("add"))) {
                String[] f = part.split(":");
                if (f.length < 3) continue;
                Material m = Material.matchMaterial(f[0].trim());
                try {
                    int n = Integer.parseInt(f[1].trim());
                    double chance = Double.parseDouble(f[2].replace("%", "").trim());
                    if (m != null && ThreadLocalRandom.current().nextDouble(100) < chance) loot.add(new ItemStack(m, Math.max(1, Math.min(64, n))));
                } catch (NumberFormatException ignored) {}
            }
            e.setLoot(loot);
        }
    }
}
