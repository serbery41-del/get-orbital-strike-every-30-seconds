package dev.arena.homebase.modules;

import dev.arena.homebase.core.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.block.*;
import org.bukkit.block.data.type.Leaves;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.*;
import org.bukkit.event.world.AsyncStructureSpawnEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Merchant;
import org.bukkit.inventory.MerchantRecipe;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

/** World features added in 1.1 (the former "Coming soon" entries plus Mob heads). */
public final class WorldExtras {
    private WorldExtras() {}

    /** Caps how big a villager discount (zombie curing, Hero of the Village) can get, as a % of the price. */
    public static class VillagerDiscountCap extends Mod {
        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void open(InventoryOpenEvent e) {
            if (!(e.getInventory().getHolder() instanceof Merchant m) || !(m instanceof Villager)) return;
            int cap = i("max_percent");
            for (int n = 0; n < m.getRecipeCount(); n++) {
                MerchantRecipe r = m.getRecipe(n);
                if (r.getIngredients().isEmpty()) continue;
                int base = r.getIngredients().get(0).getAmount();
                int min = -(int) Math.floor(base * cap / 100.0);
                if (r.getSpecialPrice() < min) r.setSpecialPrice(min);
            }
        }
    }

    /** Sneak + right-click a villager with an empty hand to pick it up as an item; right-click a block to put it down. */
    public static class VillagerMover extends Mod {
        private NamespacedKey key() { return new NamespacedKey(hb, "carried_villager"); }
        @EventHandler(ignoreCancelled = true)
        public void pick(PlayerInteractEntityEvent e) {
            Player p = e.getPlayer();
            if (!p.isSneaking() || !(e.getRightClicked() instanceof Villager v) || !p.getInventory().getItemInMainHand().getType().isAir()) return;
            if (e.getHand() != org.bukkit.inventory.EquipmentSlot.HAND) return;
            e.setCancelled(true);
            byte[] data = Bukkit.getUnsafe().serializeEntity(v);
            ItemStack egg = new ItemStack(Material.VILLAGER_SPAWN_EGG);
            ItemMeta m = egg.getItemMeta();
            m.displayName(Component.text("Carried villager (" + v.getProfession().getKey().getKey() + ", level " + v.getVillagerLevel() + ")", Ui.WARN));
            m.lore(List.of(Component.text("Right-click a block to put it down", Ui.GREY)));
            m.getPersistentDataContainer().set(key(), PersistentDataType.BYTE_ARRAY, data);
            egg.setItemMeta(m);
            v.remove();
            p.getInventory().setItemInMainHand(egg);
        }
        @EventHandler(ignoreCancelled = false)
        public void place(PlayerInteractEvent e) {
            if (e.getAction() != org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK || e.getClickedBlock() == null || e.getItem() == null) return;
            ItemStack it = e.getItem();
            if (!it.hasItemMeta() || !it.getItemMeta().getPersistentDataContainer().has(key(), PersistentDataType.BYTE_ARRAY)) return;
            e.setCancelled(true);
            byte[] data = it.getItemMeta().getPersistentDataContainer().get(key(), PersistentDataType.BYTE_ARRAY);
            Location at = e.getClickedBlock().getRelative(e.getBlockFace()).getLocation().add(0.5, 0, 0.5);
            Entity v = Bukkit.getUnsafe().deserializeEntity(data, at.getWorld());
            if (v.spawnAt(at)) it.setAmount(it.getAmount() - 1);
        }
    }

    /** The End stays closed until a set date and time, then opens with an announcement. */
    public static class EndOpenTimer extends Mod {
        private long opensAt() {
            try { return new SimpleDateFormat("yyyy-MM-dd HH:mm").parse(s("opens_at")).getTime(); }
            catch (Exception e) { return Long.MAX_VALUE; }
        }
        private boolean announced;
        @Override protected void onStart() {
            announced = System.currentTimeMillis() >= opensAt();
            every(200, () -> {
                if (!announced && System.currentTimeMillis() >= opensAt()) {
                    announced = true;
                    Bukkit.getServer().sendMessage(Component.text("The End is now open!", Ui.WARN));
                }
            });
        }
        @EventHandler(ignoreCancelled = true)
        public void portal(PlayerPortalEvent e) {
            if (e.getTo() == null || e.getTo().getWorld() == null || e.getTo().getWorld().getEnvironment() != World.Environment.THE_END) return;
            long left = opensAt() - System.currentTimeMillis();
            if (left <= 0 || exempt(e.getPlayer())) return;
            e.setCancelled(true);
            e.getPlayer().sendActionBar(Component.text(opensAt() == Long.MAX_VALUE ? "The End is closed." : "The End opens in " + Parse.human(left), Ui.WARN));
        }
    }

    /** A protected area around spawn: no breaking, placing, using blocks or PvP inside it (staff are exempt). */
    public static class SpawnRegion extends Mod {
        private boolean inside(Location l) {
            Location c = hb.store.get("server.spawn") instanceof Location sp && sp.getWorld() != null ? sp : Bukkit.getWorlds().get(0).getSpawnLocation();
            if (!l.getWorld().equals(c.getWorld())) return false;
            int r = i("radius");
            return Math.abs(l.getBlockX() - c.getBlockX()) <= r && Math.abs(l.getBlockZ() - c.getBlockZ()) <= r;
        }
        private boolean deny(Player p, Location l) { return !exempt(p) && inside(l); }
        @EventHandler(ignoreCancelled = true) public void brk(BlockBreakEvent e) { if (deny(e.getPlayer(), e.getBlock().getLocation())) e.setCancelled(true); }
        @EventHandler(ignoreCancelled = true) public void place(BlockPlaceEvent e) { if (deny(e.getPlayer(), e.getBlock().getLocation())) e.setCancelled(true); }
        @EventHandler(ignoreCancelled = true)
        public void use(PlayerInteractEvent e) {
            if (b("allow_use") || e.getClickedBlock() == null || e.getAction() != org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK) return;
            if (deny(e.getPlayer(), e.getClickedBlock().getLocation()) && e.getClickedBlock().getState() instanceof Container) e.setCancelled(true);
        }
        @EventHandler(ignoreCancelled = true)
        public void pvp(EntityDamageByEntityEvent e) {
            if (e.getEntity() instanceof Player v && inside(v.getLocation())) {
                Entity src = e.getDamager() instanceof Projectile pr && pr.getShooter() instanceof Entity sh ? sh : e.getDamager();
                if (src instanceof Player) e.setCancelled(true);
            }
        }
        @EventHandler(ignoreCancelled = true) public void boom(EntityExplodeEvent e) { e.blockList().removeIf(b -> inside(b.getLocation())); }
    }

    /** Nearby mobs of the same kind merge into one with a count; killing it drops one and leaves the rest. */
    public static class MobStacking extends Mod {
        private NamespacedKey key() { return new NamespacedKey(hb, "stack"); }
        private int size(Entity e) { Integer n = e.getPersistentDataContainer().get(key(), PersistentDataType.INTEGER); return n == null ? 1 : n; }
        private void set(LivingEntity e, int n) {
            e.getPersistentDataContainer().set(key(), PersistentDataType.INTEGER, n);
            e.customName(n > 1 ? Component.text("x" + n, Ui.WARN) : null);
            e.setCustomNameVisible(n > 1);
        }
        @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
        public void spawn(CreatureSpawnEvent e) {
            CreatureSpawnEvent.SpawnReason r = e.getSpawnReason();
            if (r != CreatureSpawnEvent.SpawnReason.NATURAL && r != CreatureSpawnEvent.SpawnReason.SPAWNER) return;
            LivingEntity mob = e.getEntity();
            if (!(mob instanceof Mob) || mob instanceof Boss || mob.customName() != null && size(mob) == 1) return;
            double rad = i("radius");
            for (Entity n : mob.getNearbyEntities(rad, rad, rad)) {
                if (n.getType() != mob.getType() || !(n instanceof LivingEntity le) || le.isDead()) continue;
                int sz = size(le);
                if (sz >= i("max")) continue;
                set(le, sz + 1);
                e.setCancelled(true);
                return;
            }
        }
        @EventHandler
        public void death(EntityDeathEvent e) {
            LivingEntity mob = e.getEntity();
            int sz = size(mob);
            if (sz <= 1) return;
            Location at = mob.getLocation();
            EntityType type = mob.getType();
            later(1, () -> {
                Entity n = dev.arena.homebase.core.Platform.spawn(at, type);
                if (n instanceof LivingEntity le) set(le, sz - 1);
            });
        }
    }

    /** Most hoppers allowed in one chunk. */
    public static class HopperLimiter extends Mod {
        @EventHandler(ignoreCancelled = true)
        public void place(BlockPlaceEvent e) {
            Material m = e.getBlockPlaced().getType();
            if (m != Material.HOPPER || exempt(e.getPlayer())) return;
            int n = 0;
            for (BlockState s : e.getBlockPlaced().getChunk().getTileEntities()) if (s.getType() == Material.HOPPER) n++;
            if (n > i("per_chunk")) { e.setCancelled(true); e.getPlayer().sendActionBar(Component.text("This chunk already has " + (n - 1) + " hoppers (max " + i("per_chunk") + ")", Ui.WARN)); }
        }
        @EventHandler(ignoreCancelled = true)
        public void cart(EntityPlaceEvent e) {
            if (e.getEntityType() != EntityType.HOPPER_MINECART || e.getPlayer() == null || exempt(e.getPlayer())) return;
            int n = 0;
            for (Entity x : e.getBlock().getChunk().getEntities()) if (x.getType() == EntityType.HOPPER_MINECART) n++;
            if (n >= i("per_chunk")) e.setCancelled(true);
        }
    }

    /** Stops redstone in chunks that update too often (lag machines) and tells staff. */
    public static class RedstoneLimiter extends Mod {
        private final Map<Long, Integer> counts = new HashMap<>();
        private final Set<Long> warned = new HashSet<>();
        @Override protected void onStart() { every(20, () -> { counts.clear(); }); every(1200, warned::clear); }
        @EventHandler
        public void redstone(BlockRedstoneEvent e) {
            Chunk c = e.getBlock().getChunk();
            long k = ((long) c.getX() << 32) ^ (c.getZ() & 0xffffffffL) ^ ((long) c.getWorld().getName().hashCode() << 16);
            int n = counts.merge(k, 1, Integer::sum);
            if (n > i("per_second")) {
                e.setNewCurrent(0);
                if (warned.add(k)) Ui.staff(Component.text("[Redstone] Chunk " + c.getX() + "," + c.getZ() + " in " + c.getWorld().getName() + " passed " + i("per_second") + " updates/s and was paused", Ui.WARN));
            }
        }
    }

    /** Mine spawners with Silk Touch and place them again with the same mob. */
    public static class SpawnerPickup extends Mod {
        private NamespacedKey key() { return new NamespacedKey(hb, "spawner_type"); }
        @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
        public void brk(BlockBreakEvent e) {
            if (e.getBlock().getType() != Material.SPAWNER) return;
            ItemStack tool = e.getPlayer().getInventory().getItemInMainHand();
            if (!tool.containsEnchantment(Enchantment.SILK_TOUCH) && !b("no_silk")) return;
            if (!(e.getBlock().getState() instanceof CreatureSpawner cs) || cs.getSpawnedType() == null) return;
            ItemStack drop = new ItemStack(Material.SPAWNER);
            ItemMeta m = drop.getItemMeta();
            m.displayName(Component.text(cs.getSpawnedType().getKey().getKey().replace('_', ' ') + " spawner", Ui.WARN));
            m.getPersistentDataContainer().set(key(), PersistentDataType.STRING, cs.getSpawnedType().name());
            drop.setItemMeta(m);
            e.setExpToDrop(0);
            e.getBlock().getWorld().dropItemNaturally(e.getBlock().getLocation().add(0.5, 0.5, 0.5), drop);
        }
        @EventHandler(ignoreCancelled = true)
        public void place(BlockPlaceEvent e) {
            ItemStack it = e.getItemInHand();
            if (it.getType() != Material.SPAWNER || !it.hasItemMeta()) return;
            String t = it.getItemMeta().getPersistentDataContainer().get(key(), PersistentDataType.STRING);
            if (t == null) return;
            if (e.getBlockPlaced().getState() instanceof CreatureSpawner cs) {
                try { cs.setSpawnedType(EntityType.valueOf(t)); cs.update(true, false); } catch (IllegalArgumentException ignored) {}
            }
        }
    }

    /** Chunks that stay loaded: /homebase chunkloader add | remove | list. */
    public static class ChunkLoaders extends Mod {
        private void apply(boolean on) {
            for (String s : hb.store.getList("chunkloaders")) {
                String[] f = s.split(",");
                World w = f.length == 3 ? Bukkit.getWorld(f[0]) : null;
                if (w == null) continue;
                int x = Integer.parseInt(f[1]), z = Integer.parseInt(f[2]);
                if (on) w.addPluginChunkTicket(x, z, hb); else w.removePluginChunkTicket(x, z, hb);
            }
        }
        @Override protected void onStart() {
            apply(true);
            sub("chunkloader", (s, a) -> {
                String what = a.length == 0 ? "list" : a[0].toLowerCase(Locale.ROOT);
                List<String> l = hb.store.getList("chunkloaders");
                switch (what) {
                    case "add", "remove" -> {
                        Player p = Ui.player(s);
                        Chunk c = p.getLocation().getChunk();
                        String id = c.getWorld().getName() + "," + c.getX() + "," + c.getZ();
                        if (what.equals("add")) {
                            if (l.size() >= i("max") && !l.contains(id)) throw new IllegalStateException("Already " + l.size() + " chunk loaders (max " + i("max") + ").");
                            if (!l.contains(id)) l.add(id);
                            c.addPluginChunkTicket(hb);
                        } else { l.remove(id); c.removePluginChunkTicket(hb); }
                        hb.store.set("chunkloaders", l);
                        Ui.ok(s, (what.equals("add") ? "This chunk stays loaded: " : "Chunk released: ") + id);
                    }
                    default -> Ui.info(s, "Chunk loaders (" + l.size() + "/" + i("max") + "): " + (l.isEmpty() ? "none" : String.join("  ", l)) + " · /homebase chunkloader add|remove");
                }
            });
        }
        @Override protected void onStop() { apply(false); }
    }

    /** Extra ore veins in newly generated chunks. */
    public static class CustomOres extends Mod {
        @EventHandler
        public void gen(ChunkLoadEvent e) {
            if (!e.isNewChunk() || e.getWorld().getEnvironment() != World.Environment.NORMAL) return;
            Chunk c = e.getChunk();
            ThreadLocalRandom r = ThreadLocalRandom.current();
            for (String part : Parse.list(s("ores"))) {
                String[] f = part.split(":");
                if (f.length < 4) continue;
                Material ore = Material.matchMaterial(f[0].trim());
                if (ore == null || !ore.isBlock()) continue;
                int veins, minY, maxY;
                try { veins = Integer.parseInt(f[1].trim()); minY = Integer.parseInt(f[2].trim()); maxY = Integer.parseInt(f[3].trim()); } catch (NumberFormatException ex) { continue; }
                for (int v = 0; v < veins; v++) {
                    int x = r.nextInt(16), z = r.nextInt(16), y = minY + r.nextInt(Math.max(1, maxY - minY));
                    for (int k = 0; k < 4 + r.nextInt(4); k++) {
                        Block b = c.getBlock(Math.max(0, Math.min(15, x + r.nextInt(3) - 1)), Math.max(c.getWorld().getMinHeight(), Math.min(dev.arena.homebase.core.Platform.maxY(c.getWorld()) - 1, y + r.nextInt(3) - 1)), Math.max(0, Math.min(15, z + r.nextInt(3) - 1)));
                        Material t = b.getType();
                        if (t == Material.STONE || t == Material.DEEPSLATE || t == Material.TUFF) b.setType(ore, false);
                    }
                }
            }
        }
    }

    /** Leaves left floating after a tree is cut decay within seconds. */
    public static class FastLeafDecay extends Mod {
        private void scan(Block origin) {
            for (int dx = -4; dx <= 4; dx++) for (int dy = -4; dy <= 4; dy++) for (int dz = -4; dz <= 4; dz++) {
                Block b = origin.getRelative(dx, dy, dz);
                if (!(b.getBlockData() instanceof Leaves)) continue;
                later(10 + ThreadLocalRandom.current().nextInt(40), () -> {
                    if (b.getBlockData() instanceof Leaves l && !l.isPersistent() && l.getDistance() >= l.getMaximumDistance()) {
                        LeavesDecayEvent ev = new LeavesDecayEvent(b);
                        Bukkit.getPluginManager().callEvent(ev);
                        if (!ev.isCancelled()) b.breakNaturally();
                    }
                });
            }
        }
        @EventHandler(ignoreCancelled = true, priority = EventPriority.MONITOR)
        public void brk(BlockBreakEvent e) { if (Tag.LOGS.isTagged(e.getBlock().getType())) later(5, () -> scan(e.getBlock())); }
    }

    /** Stops chosen structures (e.g. ancient cities, trial chambers) from generating in new chunks. */
    public static class StructureToggles extends Mod {
        @EventHandler(ignoreCancelled = true)
        public void spawn(AsyncStructureSpawnEvent e) {
            String key = e.getStructure().getKey().getKey();
            for (String s : Parse.list(s("blocked"))) if (key.equalsIgnoreCase(s.replace("minecraft:", "").trim())) { e.setCancelled(true); return; }
        }
    }

    /** Mobs with a head item sometimes drop it when killed by a player. */
    public static class MobHeads extends Mod {
        @EventHandler
        public void death(EntityDeathEvent e) {
            if (e.getEntity().getKiller() == null) return;
            Material head = switch (e.getEntityType()) {
                case ZOMBIE -> Material.ZOMBIE_HEAD; case SKELETON -> Material.SKELETON_SKULL; case CREEPER -> Material.CREEPER_HEAD;
                case WITHER_SKELETON -> Material.WITHER_SKELETON_SKULL; case PIGLIN -> Material.PIGLIN_HEAD; case ENDER_DRAGON -> Material.DRAGON_HEAD;
                default -> null;
            };
            if (head == null) return;
            double chance = e.getEntityType() == EntityType.WITHER_SKELETON ? Math.max(i("percent"), 2.5) : i("percent");
            if (ThreadLocalRandom.current().nextDouble(100) < chance) e.getDrops().add(new ItemStack(head));
        }
    }
}
