package dev.arena.homebase.cardboard;

import io.papermc.paper.event.entity.EntityKnockbackEvent;
import io.papermc.paper.event.player.PlayerShieldDisableEvent;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.AbstractVillager;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.Particle;
import org.bukkit.block.data.BlockData;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.block.BlockSpreadEvent;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.event.inventory.PrepareSmithingEvent;
import org.bukkit.event.player.*;
import org.bukkit.event.world.AsyncStructureSpawnEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.MerchantRecipe;
import org.bukkit.inventory.meta.BookMeta;
import org.bukkit.inventory.view.AnvilView;
import org.bukkit.util.Vector;

/**
 * Builds and fires the Bukkit events Cardboard never fires. Cardboard's own additions to Minecraft classes are reached
 * by reflection, so this mod compiles without Cardboard.
 */
public final class Events {
    private Events() {}

    // ---------------- reaching Cardboard ----------------

    private static Object call(Object target, Class<?> type, String name, Object... args) {
        try {
            for (Method m : type.getMethods()) {
                if (!m.getName().equals(name) || m.getParameterCount() != args.length) continue;
                Class<?>[] p = m.getParameterTypes();
                boolean fits = true;
                for (int i = 0; i < p.length; i++) if (args[i] != null && !p[i].isPrimitive() && !p[i].isInstance(args[i])) { fits = false; break; }
                if (fits) return m.invoke(target, args);
            }
            throw new NoSuchMethodException(type.getName() + "#" + name);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    private static Object call(Object target, String name, Object... args) { return call(target, target.getClass(), name, args); }

    @SuppressWarnings("unchecked")
    private static <T> T bukkit(Object nms) { return (T) call(nms, "getBukkitEntity"); }

    private static World world(Level level) { return (World) call(level, "cardboard$getWorld"); }

    private static org.bukkit.block.Block block(Level level, BlockPos pos) { return world(level).getBlockAt(pos.getX(), pos.getY(), pos.getZ()); }

    private static Location location(Level level, Vec3 v) { return new Location(world(level), v.x, v.y, v.z); }

    private static Class<?> craftItem() {
        try { return Class.forName("org.bukkit.craftbukkit.inventory.CraftItemStack", true, Events.class.getClassLoader()); }
        catch (ClassNotFoundException e) { throw new IllegalStateException(e); }
    }

    private static org.bukkit.inventory.ItemStack item(ItemStack stack) { return (org.bukkit.inventory.ItemStack) call(null, craftItem(), "asCraftMirror", stack); }

    private static ItemStack nms(org.bukkit.inventory.ItemStack stack) { return stack == null ? ItemStack.EMPTY : (ItemStack) call(null, craftItem(), "asNMSCopy", stack); }

    private static final Set<String> failed = new HashSet<>();

    /** Runs one bridge; a mistake in it is logged once and never takes the server down. */
    private static void safely(String what, Runnable run) {
        if (Bukkit.getServer() == null) return;
        try { run.run(); }
        catch (Throwable t) {
            synchronized (failed) {
                if (failed.add(what)) { System.err.println("[Homebase Cardboard] " + what + " failed: " + t); t.printStackTrace(); }
            }
        }
    }

    private static void fire(Event e) { Bukkit.getPluginManager().callEvent(e); }

    /** Fires and says whether a listener cancelled it. */
    private static <T extends Event & Cancellable> boolean cancels(T e) { fire(e); return e.isCancelled(); }

    public static Object equipment(Object craftEntity) {
        try {
            Class<?> type = Class.forName("org.bukkit.craftbukkit.inventory.CraftEntityEquipment", true, Events.class.getClassLoader());
            return type.getConstructors()[0].newInstance(craftEntity);
        } catch (ReflectiveOperationException ex) { throw new IllegalStateException(ex); }
    }

    // ---------------- entity methods Cardboard leaves empty ----------------

    /** Entities a plugin marked as temporary; they are left out of chunk saves. */
    private static final Set<Entity> temporary = Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    public static void persistent(Object craftEntity, boolean persistent) {
        Entity e = (Entity) call(craftEntity, "getHandle");
        if (e instanceof Player) return;
        if (persistent) temporary.remove(e); else temporary.add(e);
    }
    public static boolean temporary(Entity e) { return temporary.contains(e); }
    public static boolean temporaryHandle(Object craftEntity) { return temporary((Entity) call(craftEntity, "getHandle")); }

    public static void stopUsing(Object craftEntity) { ((LivingEntity) call(craftEntity, "getHandle")).stopUsingItem(); }
    public static void noDamageTicks(Object craftEntity, int ticks) { ((Entity) call(craftEntity, "getHandle")).invulnerableTime = ticks; }
    public static void removeWhenFarAway(Object craftEntity, boolean remove) {
        if (call(craftEntity, "getHandle") instanceof Mob m && !remove) m.setPersistenceRequired();
    }

    public static boolean hasLineOfSight(Object craftEntity, Location to) {
        if (to == null || to.getWorld() == null) return false;
        Entity e = (Entity) call(craftEntity, "getHandle");
        if (e.level() != call(to.getWorld(), "getHandle")) return false;
        Vec3 start = e.getEyePosition(), end = new Vec3(to.getX(), to.getY(), to.getZ());
        if (end.distanceToSqr(start) > 16384.0) return false;
        return e.level().clip(new ClipContext(start, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty())).getType() == HitResult.Type.MISS;
    }

    private static final Set<Zombie> sunProof = Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    public static void burnInDay(Object craftZombie, boolean burn) {
        Zombie z = (Zombie) call(craftZombie, "getHandle");
        if (burn) sunProof.remove(z); else sunProof.add(z);
    }
    public static boolean burnsInDay(Zombie z) { return !sunProof.contains(z); }

    private record ListName(net.kyori.adventure.text.Component adventure, net.minecraft.network.chat.Component vanilla) {}
    private static final Map<ServerPlayer, ListName> listNames = Collections.synchronizedMap(new WeakHashMap<>());
    private static Method adventureAsVanilla;

    private static net.minecraft.network.chat.Component toVanilla(net.kyori.adventure.text.Component name) throws ReflectiveOperationException {
        if (name == null) return null;
        if (adventureAsVanilla == null) {
            Class<?> pa = Class.forName("io.papermc.paper.adventure.PaperAdventure", true, Events.class.getClassLoader());
            adventureAsVanilla = pa.getMethod("asVanilla", net.kyori.adventure.text.Component.class);
        }
        return (net.minecraft.network.chat.Component) adventureAsVanilla.invoke(null, name);
    }

    public static void setListName(Object craftPlayer, net.kyori.adventure.text.Component name) {
        ServerPlayer sp = (ServerPlayer) call(craftPlayer, "getHandle");
        safely("playerListName", () -> {
            try {
                if (name == null) listNames.remove(sp);
                else listNames.put(sp, new ListName(name, toVanilla(name)));
            } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
            if (sp.connection == null) return;
            var packet = new ClientboundPlayerInfoUpdatePacket(ClientboundPlayerInfoUpdatePacket.Action.UPDATE_DISPLAY_NAME, sp);
            var self = (org.bukkit.entity.Player) bukkit(sp);
            for (ServerPlayer other : sp.level().getServer().getPlayerList().getPlayers()) {
                org.bukkit.entity.Player viewer = bukkit(other);
                if (other.connection != null && viewer.canSee(self)) other.connection.send(packet);
            }
        });
    }
    public static net.kyori.adventure.text.Component getListName(Object craftPlayer) {
        ListName n = listNames.get((ServerPlayer) call(craftPlayer, "getHandle"));
        return n == null ? null : n.adventure();
    }
    public static net.minecraft.network.chat.Component nmsListName(ServerPlayer sp) {
        ListName n = listNames.get(sp);
        return n == null ? null : n.vanilla();
    }

    /** Hides or shows a player inside another viewer's TAB list without hiding their in-world body. */
    public static void setTabVisible(Object targetCraft, Object viewerCraft, boolean visible) {
        ServerPlayer target = (ServerPlayer) call(targetCraft, "getHandle");
        ServerPlayer viewer = (ServerPlayer) call(viewerCraft, "getHandle");
        if (viewer == null || target == null || viewer.connection == null) return;
        safely("setTabVisible", () -> {
            if (visible) {
                viewer.connection.send(ClientboundPlayerInfoUpdatePacket.createPlayerInitializing(List.of(target)));
            } else {
                viewer.connection.send(new ClientboundPlayerInfoRemovePacket(List.of(target.getUUID())));
            }
        });
    }

    private static Method particleParam;
    public static void spawnParticle(Object craftWorld, Particle particle, double x, double y, double z,
                                     int count, double ox, double oy, double oz, double extra, Object data, boolean force) {
        ServerLevel level = (ServerLevel) call(craftWorld, "getHandle");
        safely("spawnParticle", () -> {
            try {
                if (particleParam == null) {
                    Class<?> cp = Class.forName("org.bukkit.craftbukkit.CraftParticle", true, Events.class.getClassLoader());
                    particleParam = cp.getMethod("createParticleParam", Particle.class, Object.class);
                }
                ParticleOptions opt = (ParticleOptions) particleParam.invoke(null, particle, data);
                level.sendParticles(opt, force, false, x, y, z, count, ox, oy, oz, extra);
            } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
        });
    }

    private static Method blockDataFrom;
    private static BlockData blockData(BlockState state) throws ReflectiveOperationException {
        if (blockDataFrom == null) {
            Class<?> cb = Class.forName("org.bukkit.craftbukkit.block.data.CraftBlockData", true, Events.class.getClassLoader());
            blockDataFrom = cb.getMethod("fromData", BlockState.class);
        }
        return (BlockData) blockDataFrom.invoke(null, state);
    }

    public static boolean meltCancelled(Level level, BlockPos pos, BlockState to) {
        boolean[] cancelled = new boolean[1];
        safely("ice melt", () -> {
            try {
                var state = block(level, pos).getState();
                state.setBlockData(blockData(to));
                cancelled[0] = cancels(new BlockFadeEvent(block(level, pos), state));
            } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
        });
        return cancelled[0];
    }

    public static boolean fireSpreadCancelled(Level level, BlockPos source, BlockPos target, BlockState to) {
        if (!(to.getBlock() instanceof BaseFireBlock)) return false;
        boolean[] cancelled = new boolean[1];
        safely("fire spread", () -> {
            try {
                var state = block(level, target).getState();
                state.setBlockData(blockData(to));
                cancelled[0] = cancels(new BlockSpreadEvent(block(level, target), block(level, source), state));
            } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
        });
        return cancelled[0];
    }

    public static boolean endermanChangeCancelled(Entity enderman, BlockPos pos, BlockState to) {
        boolean[] cancelled = new boolean[1];
        safely("enderman grief", () -> {
            try {
                cancelled[0] = cancels(new EntityChangeBlockEvent(bukkit(enderman), block(enderman.level(), pos), blockData(to)));
            } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
        });
        return cancelled[0];
    }

    public static boolean inWorld(Object craftEntity) {
        // Not looked up by id: an entity in a chunk that is still loading isn't findable yet, but it is there.
        Entity e = (Entity) call(craftEntity, "getHandle");
        return !e.isRemoved() && e.isAlive();
    }

    private record Chunk(ServerLevel level, int x, int z) {}
    /** Plugin tickets per chunk, on top of Minecraft's forced chunks (which the server saves). */
    private static final Map<Chunk, Set<Object>> tickets = new HashMap<>();

    public static Collection<Object> nearby(Object craftWorld, Object box, java.util.function.Predicate<Object> filter) {
        ServerLevel level = (ServerLevel) call(craftWorld, "getHandle");
        org.bukkit.util.BoundingBox b = (org.bukkit.util.BoundingBox) box;
        List<Object> out = new ArrayList<>();
        for (Entity e : level.getEntities((Entity) null, new net.minecraft.world.phys.AABB(b.getMinX(), b.getMinY(), b.getMinZ(), b.getMaxX(), b.getMaxY(), b.getMaxZ()), x -> true)) {
            Object view = bukkit(e);
            if (filter == null || filter.test(view)) out.add(view);
        }
        return out;
    }

    public static boolean ticket(Object craftWorld, int x, int z, Object plugin, boolean add) {
        ServerLevel level = (ServerLevel) call(craftWorld, "getHandle");
        Chunk key = new Chunk(level, x, z);
        if (add) {
            // Bukkit loads the chunk as soon as the ticket is added.
            level.getChunk(x, z);
            Set<Object> holders = tickets.get(key);
            if (holders == null) {
                // A chunk someone force loaded by hand stays that way.
                holders = new HashSet<>();
                if (level.setChunkForced(x, z, true)) tickets.put(key, holders);
                else return true;
            }
            return holders.add(plugin);
        }
        Set<Object> holders = tickets.get(key);
        if (holders == null || !holders.remove(plugin)) return false;
        if (holders.isEmpty()) { tickets.remove(key); level.setChunkForced(x, z, false); }
        return true;
    }

    public static void force(Object craftWorld, int x, int z, boolean on) {
        ServerLevel level = (ServerLevel) call(craftWorld, "getHandle");
        if (on) level.getChunk(x, z);
        level.setChunkForced(x, z, on);
    }

    static void releaseTickets() {
        for (Chunk c : tickets.keySet()) c.level().setChunkForced(c.x(), c.z(), false);
        tickets.clear();
    }

    // ---------------- menus ----------------

    /** Runs the callback behind a clicked dialog button. */
    public static void click(ServerPlayer player, Identifier id, Optional<Tag> payload) {
        safely("dialog click", () -> {
            Object manager = clickManager();
            call(manager, "handleQueue", -1);
            Object audience = bukkit(player);
            call(manager, "tryRunCallback", audience, id, payload);
        });
    }

    private static Object clickManager() {
        try {
            return Class.forName("io.papermc.paper.adventure.providers.ClickCallbackProviderImpl", true, Events.class.getClassLoader())
                .getField("DIALOG_CLICK_MANAGER").get(null);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    // ---------------- spawning, chunks, ticks ----------------

    private static final Map<Entity, CreatureSpawnEvent.SpawnReason> reasons = new WeakHashMap<>();
    private static final List<Runnable> nextTick = new ArrayList<>();

    public static void reason(Entity mob, CreatureSpawnEvent.SpawnReason reason) { synchronized (reasons) { reasons.put(mob, reason); } }

    public static void finalized(Mob mob, EntitySpawnReason r) {
        reason(mob, switch (r) {
            case NATURAL -> CreatureSpawnEvent.SpawnReason.NATURAL;
            case CHUNK_GENERATION -> CreatureSpawnEvent.SpawnReason.CHUNK_GEN;
            case SPAWNER -> CreatureSpawnEvent.SpawnReason.SPAWNER;
            case TRIAL_SPAWNER -> CreatureSpawnEvent.SpawnReason.TRIAL_SPAWNER;
            case BREEDING -> CreatureSpawnEvent.SpawnReason.BREEDING;
            case SPAWN_ITEM_USE -> CreatureSpawnEvent.SpawnReason.SPAWNER_EGG;
            default -> CreatureSpawnEvent.SpawnReason.DEFAULT;
        });
    }

    /** Cardboard drops the skin part of a profile, so the plugin only tags the Null and the vanilla command writes it. */
    private static void blackSkin(Entity entity) {
        ServerLevel level = (ServerLevel) entity.level();
        level.getServer().getCommands().performPrefixedCommand(level.getServer().createCommandSourceStack().withSuppressedOutput(),
            "data merge entity " + entity.getUUID() + " {profile:{texture:\"minecraft:block/black_concrete\"}}");
        TagValueOutput saved = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        entity.saveWithoutId(saved);
        if (String.valueOf(saved.buildResult().get("profile")).contains("block/black_concrete")) entity.addTag("homebase_skin_ok");
    }

    static void loaded(Entity entity) {
        if (entity.getTags().contains("homebase_black_skin")) {
            synchronized (nextTick) { nextTick.add(() -> { if (!entity.isRemoved()) blackSkin(entity); }); }
        }
        CreatureSpawnEvent.SpawnReason reason;
        synchronized (reasons) { reason = reasons.remove(entity); }
        // Listeners may remove the entity, which must not happen while it is still being added.
        if (reason != null && entity instanceof LivingEntity) {
            synchronized (nextTick) {
                nextTick.add(() -> { if (!entity.isRemoved() && cancels(new CreatureSpawnEvent(bukkit(entity), reason))) entity.discard(); });
            }
        } else if (entity instanceof Projectile p && p.tickCount == 0 && p.getOwner() != null && p.distanceToSqr(p.getOwner()) < 16) {
            synchronized (nextTick) {
                nextTick.add(() -> { if (!p.isRemoved() && cancels(new ProjectileLaunchEvent(bukkit(p)))) p.discard(); });
            }
        }
    }

    static void generated(ServerLevel level, int x, int z) {
        synchronized (nextTick) { nextTick.add(() -> fire(new ChunkLoadEvent(world(level).getChunkAt(x, z), true))); }
    }

    static void tick(int tick) {
        safely("click queue", () -> call(clickManager(), "handleQueue", tick));
        List<Runnable> run;
        synchronized (nextTick) {
            if (nextTick.isEmpty()) return;
            run = new ArrayList<>(nextTick);
            nextTick.clear();
        }
        for (Runnable r : run) safely("delayed event", r);
    }

    // ---------------- players and entities ----------------

    static boolean interact(ServerPlayer player, Entity target, boolean off) {
        boolean[] cancelled = new boolean[1];
        safely("interact", () -> cancelled[0] = cancels(new PlayerInteractEntityEvent(bukkit(player), bukkit(target), off ? EquipmentSlot.OFF_HAND : EquipmentSlot.HAND)));
        return cancelled[0];
    }

    /** True when the totem may not be used. */
    public static boolean resurrectCancelled(LivingEntity entity) {
        EquipmentSlot hand = null;
        for (InteractionHand h : InteractionHand.values())
            if (entity.getItemInHand(h).has(DataComponents.DEATH_PROTECTION)) { hand = h == InteractionHand.MAIN_HAND ? EquipmentSlot.HAND : EquipmentSlot.OFF_HAND; break; }
        if (hand == null) return false;
        EquipmentSlot used = hand;
        boolean[] cancelled = new boolean[1];
        safely("totem", () -> cancelled[0] = cancels(new EntityResurrectEvent(bukkit(entity), used)));
        return cancelled[0];
    }

    public static void knockback(LivingEntity entity, Vec3 before) {
        safely("knockback", () -> {
            Vec3 d = entity.getDeltaMovement().subtract(before);
            if (d.lengthSqr() < 1e-8) return;
            EntityKnockbackEvent e = new EntityKnockbackEvent(bukkit(entity), EntityKnockbackEvent.Cause.ENTITY_ATTACK, new Vector(d.x, d.y, d.z));
            if (cancels(e)) entity.setDeltaMovement(before);
            else {
                Vector k = e.getKnockback();
                entity.setDeltaMovement(before.add(k.getX(), k.getY(), k.getZ()));
                if (entity instanceof ServerPlayer p) fire(new PlayerVelocityEvent(bukkit(p), k));
            }
        });
    }

    public static boolean glideCancelled(Player player) {
        boolean[] cancelled = new boolean[1];
        safely("glide", () -> cancelled[0] = cancels(new EntityToggleGlideEvent(bukkit(player), true)));
        return cancelled[0];
    }

    /** False when a listener stops the entity going through. */
    public static boolean mayPortal(Entity entity, ServerLevel to, Vec3 at) {
        boolean[] ok = {true};
        safely("portal", () -> {
            Location from = location(entity.level(), entity.position()), dest = location(to, at);
            if (entity instanceof ServerPlayer p) {
                PlayerTeleportEvent.TeleportCause cause = to.dimension() == Level.END || entity.level().dimension() == Level.END
                    ? PlayerTeleportEvent.TeleportCause.END_PORTAL : PlayerTeleportEvent.TeleportCause.NETHER_PORTAL;
                ok[0] = !cancels(new PlayerPortalEvent(bukkit(p), from, dest, cause));
            } else ok[0] = !cancels(new EntityPortalEvent(bukkit(entity), from, dest));
        });
        return ok[0];
    }

    public static float prime(Entity skull, float radius) {
        float[] r = {radius};
        safely("explosion prime", () -> {
            ExplosionPrimeEvent e = new ExplosionPrimeEvent(bukkit(skull), radius, false);
            r[0] = cancels(e) ? 0f : e.getRadius();
        });
        return r[0];
    }

    public static void shieldDisabled(LivingEntity entity, ItemStack shield) {
        if (!(entity instanceof ServerPlayer p)) return;
        safely("shield", () -> {
            // 100 ticks is vanilla's axe cooldown.
            PlayerShieldDisableEvent e = new PlayerShieldDisableEvent(bukkit(p), p.getLastHurtByMob() == null ? bukkit(p) : bukkit(p.getLastHurtByMob()), 100);
            if (cancels(e)) p.getCooldowns().removeCooldown(p.getCooldowns().getCooldownGroup(shield));
            else if (e.getCooldown() != 100) p.getCooldowns().addCooldown(shield, e.getCooldown());
        });
    }

    public static boolean bookCancelled(ServerPlayer player, int slot, List<String> pages, boolean signing) {
        boolean[] cancelled = new boolean[1];
        safely("book", () -> {
            var book = new org.bukkit.inventory.ItemStack(org.bukkit.Material.WRITABLE_BOOK);
            BookMeta before = (BookMeta) book.getItemMeta(), after = (BookMeta) book.getItemMeta();
            after.setPages(pages);
            cancelled[0] = cancels(new PlayerEditBookEvent(bukkit(player), slot, before, after, signing));
        });
        return cancelled[0];
    }

    // ---------------- blocks and worlds ----------------

    public static boolean burnCancelled(Level level, BlockPos pos) {
        boolean[] cancelled = new boolean[1];
        if (!level.getBlockState(pos).isAir()) safely("burn", () -> cancelled[0] = cancels(new BlockBurnEvent(block(level, pos))));
        return cancelled[0];
    }

    public static boolean trampleCancelled(Entity entity, Level level, BlockPos pos) {
        if (entity == null || entity instanceof Player) return false;
        boolean[] cancelled = new boolean[1];
        safely("trample", () -> cancelled[0] = cancels(new EntityInteractEvent(bukkit(entity), block(level, pos))));
        return cancelled[0];
    }

    public static boolean structureCancelled(ServerLevel level, Structure structure, BoundingBox box, int chunkX, int chunkZ) {
        // World generation runs off the main thread, which is where this event has to be fired from.
        if (Bukkit.getServer() == null || Bukkit.isPrimaryThread()) return false;
        boolean[] cancelled = new boolean[1];
        safely("structure", () -> {
            Identifier id = level.registryAccess().lookupOrThrow(Registries.STRUCTURE).getKey(structure);
            if (id == null) return;
            org.bukkit.generator.structure.Structure type = org.bukkit.Registry.STRUCTURE.get(new NamespacedKey(id.getNamespace(), id.getPath()));
            if (type == null) return;
            cancelled[0] = cancels(new AsyncStructureSpawnEvent(world(level), type,
                new org.bukkit.util.BoundingBox(box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ()), chunkX, chunkZ));
        });
        return cancelled[0];
    }

    // ---------------- trades, anvils, smithing ----------------

    public static void trades(net.minecraft.world.entity.npc.villager.AbstractVillager villager) {
        safely("trades", () -> villager.getOffers().removeIf(offer -> {
            AbstractVillager v = bukkit(villager);
            MerchantRecipe recipe = new MerchantRecipe(item(offer.getResult()), Math.max(1, offer.getMaxUses()));
            return cancels(new VillagerAcquireTradeEvent(v, recipe));
        }));
    }

    private static final Map<AbstractContainerMenu, Integer> maxCost = new WeakHashMap<>();

    public static int maxRepairCost(AbstractContainerMenu menu, int vanilla) { return maxCost.getOrDefault(menu, vanilla); }

    /** Cardboard's anvil view isn't an AnvilView, so this stands in for one. */
    private static AnvilView anvilView(AbstractContainerMenu menu) {
        Object view = call(menu, "getBukkitView");
        return (AnvilView) Proxy.newProxyInstance(Events.class.getClassLoader(), new Class<?>[]{AnvilView.class}, (self, method, args) -> {
            switch (method.getName()) {
                case "setMaximumRepairCost" -> { maxCost.put(menu, (Integer) args[0]); return null; }
                case "getMaximumRepairCost" -> { return maxCost.getOrDefault(menu, 40); }
                default -> {
                    Method real = view.getClass().getMethod(method.getName(), method.getParameterTypes());
                    return real.invoke(view, args);
                }
            }
        });
    }

    /** Returns true when the anvil should be worked out again (a listener changed the cost limit). */
    public static boolean anvil(AbstractContainerMenu menu) {
        boolean[] again = new boolean[1];
        safely("anvil", () -> {
            int before = maxCost.getOrDefault(menu, 40);
            ItemStack result = menu.getSlot(2).getItem();
            PrepareAnvilEvent e = new PrepareAnvilEvent(anvilView(menu), result.isEmpty() ? null : item(result.copy()));
            fire(e);
            again[0] = maxCost.getOrDefault(menu, 40) != before;
            if (!again[0] && !result.isEmpty()) { menu.getSlot(2).set(nms(e.getResult())); menu.broadcastChanges(); }
        });
        return again[0];
    }

    public static void smithing(AbstractContainerMenu menu) {
        safely("smithing", () -> {
            ItemStack result = menu.getSlot(3).getItem();
            if (result.isEmpty()) return;
            PrepareSmithingEvent e = new PrepareSmithingEvent((org.bukkit.inventory.InventoryView) call(menu, "getBukkitView"), item(result.copy()));
            fire(e);
            menu.getSlot(3).set(nms(e.getResult()));
            menu.broadcastChanges();
        });
    }
}
