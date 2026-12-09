package com.nullarena;

import com.nullarena.integration.VexBotAdapter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.NbtComponent;
import net.minecraft.component.type.PotionContentsComponent;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.projectile.thrown.SplashPotionEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.potion.Potions;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** All operations run on the server thread. Never act on a player based on a name alone. */
public final class GuardManager {
    private static final Logger LOG = LoggerFactory.getLogger("null_arena_guards");
    private static final int GLOBAL_LIMIT = 300;
    private static final int SPAWNS_PER_TICK = 4;
    private static final long PENDING_TIMEOUT = 20 * 60;
    private static final double TARGET_RANGE_SQUARED = 48.0 * 48.0;
    private static final Map<UUID, Squad> squads = new LinkedHashMap<>();
    private static final Map<String, Guard> guards = new LinkedHashMap<>();
    // A spare marked totem must not immediately recreate a squad after its totem pops.
    private static final java.util.Set<UUID> poppedOwners = new java.util.HashSet<>();
    private static String voidRemovalInProgress;
    private static boolean voidLeaveObserved;
    private static long now;
    private static GuardJournal journal;

    private GuardManager() { }
    private static final class Squad {
        final UUID owner;
        final Map<String, Guard> members = new LinkedHashMap<>();
        boolean retiring;
        boolean voidRetirement;
        int losses; // Deaths/disconnects are not replaced during this squad activation.
        int recruited;
        UUID target;
        String formation; // null retains VexBot's default follow behavior.
        long targetUntil, nextHeal, nextTurtle;
        Squad(UUID owner) { this.owner = owner; }
    }
    private static final class Guard {
        final String name;
        final Squad squad;
        final long requestedAt;
        final NullEquipment.Rank rank;
        UUID uuid; // Assigned only after VexBot has actually logged in.
        boolean dead, voidAnnounced;
        Guard(String name, Squad squad, NullEquipment.Rank rank) { this.name = name; this.squad = squad; this.rank = rank; this.requestedAt = now; }
    }

    public static boolean isNullTotem(ItemStack stack) {
        NbtComponent data = stack.get(DataComponentTypes.CUSTOM_DATA);
        return stack.isOf(Items.TOTEM_OF_UNDYING) && data != null
            && data.copyNbt().getBoolean("null_arena_totem", false);
    }
    private static boolean hasTotem(ServerPlayerEntity player) {
        // Carried inventory, including hotbar and offhand; not ender chests or nested containers.
        return isNullTotem(player.getOffHandStack()) || player.getInventory().contains(GuardManager::isNullTotem);
    }
    private static Guard owned(Entity entity) {
        if (!(entity instanceof ServerPlayerEntity player)) return null;
        Guard guard = guards.get(player.getGameProfile().name());
        return guard != null && guard.uuid != null && guard.uuid.equals(player.getUuid()) ? guard : null;
    }
    private static ServerPlayerEntity verified(MinecraftServer server, Guard guard) {
        if (guard.uuid == null) return null;
        ServerPlayerEntity player = VexBotAdapter.resolveBot(server, guard.name);
        return player != null && guard.uuid.equals(player.getUuid()) && VexBotAdapter.isBot(server, guard.name)
            && player.getCommandTags().contains(GuardJournal.tag(guard.name)) ? player : null;
    }
    static void removeFromTeam(MinecraftServer server, String name, UUID uuid) {
        // Do not change a real replacement player's team if a name has been reused.
        ServerPlayerEntity current = server.getPlayerManager().getPlayer(name);
        var scoreboard = server.getScoreboard();
        var team = scoreboard.getTeam("null");
        if (team != null && scoreboard.getScoreHolderTeam(name) == team
            && (current == null || uuid != null && uuid.equals(current.getUuid()))) {
            scoreboard.removeScoreHolderFromTeam(name, team);
        }
    }
    private static void forget(MinecraftServer server, Guard guard) {
        removeFromTeam(server, guard.name, guard.uuid);
        NullSkins.forget(guard.uuid);
        guards.remove(guard.name); guard.squad.members.remove(guard.name);
        if (journal != null) journal.forget(guard.name);
    }
    public static void start(MinecraftServer server) {
        try { journal = new GuardJournal(server); }
        catch (java.io.IOException error) {
            journal = null;
            LOG.error("Cannot load guard roster; guard spawning disabled", error);
        }
    }
    private static void retire(Squad squad) { squad.retiring = true; squad.target = null; }

    /** Detect a native leave message during VexBot removal to avoid a duplicate fallback. */
    static void observeLeave(net.minecraft.text.Text message) {
        if (voidRemovalInProgress == null || !(message.getContent() instanceof net.minecraft.text.TranslatableTextContent translated)
            || !translated.getKey().equals("multiplayer.player.left") || translated.getArgs().length == 0) return;
        Object arg = translated.getArgs()[0];
        String name = arg instanceof net.minecraft.text.Text text ? text.getString() : String.valueOf(arg);
        if (name.equals(voidRemovalInProgress)) voidLeaveObserved = true;
    }

    /** Called from the death-protection mixin only after the marked stack was consumed. */
    public static void popped(ServerPlayerEntity owner) {
        Squad squad = squads.get(owner.getUuid());
        poppedOwners.add(owner.getUuid());
        if (squad != null) { squad.voidRetirement = true; retire(squad); LOG.info("Totem popped for {}; retiring their guards", owner.getGameProfile().name()); }
    }
    public static boolean allowDamage(LivingEntity victim, DamageSource source, float amount) {
        Entity attacker = source.getAttacker();
        Guard guard = owned(attacker);
        if (guard != null && owned(victim) != null) return false;
        if (guard == null && attacker instanceof ServerPlayerEntity player) {
            Guard pending = guards.get(player.getGameProfile().name());
            if (pending != null && pending.uuid == null
                && VexBotAdapter.isBot(player.getEntityWorld().getServer(), pending.name)) return false;
        }
        if (guard == null) {
            // A hit directed at a squad member is a threat even if the guard's
            // shield subsequently blocks it. Ignore zero-damage requests.
            Guard attackedGuard = owned(victim);
            if (amount > 0 && attackedGuard != null && attacker instanceof ServerPlayerEntity player)
                target(attackedGuard.squad, player);
            return true;
        }
        // VexBot can auto-target; a guard may damage only its squad's explicitly chosen target.
        return victim.getUuid().equals(guard.squad.target) && now < guard.squad.targetUntil;
    }
    public static void afterDeath(LivingEntity victim, DamageSource source) {
        Guard guard = owned(victim);
        if (guard != null && !guard.dead) {
            guard.dead = true;
            if (!guard.squad.retiring) guard.squad.losses++;
            LOG.info("Guard {} died; it will not be replaced during this squad activation", guard.name);
        }
    }
    public static void afterDamage(LivingEntity victim, DamageSource source, float base, float damage, boolean blocked) {
        if (blocked || damage <= 0) return;
        Entity attacker = source.getAttacker();
        if (attacker instanceof ServerPlayerEntity player && owned(player) == null && victim instanceof ServerPlayerEntity target) {
            target(squads.get(player.getUuid()), target);
        }
        if (victim instanceof ServerPlayerEntity player && attacker instanceof ServerPlayerEntity target) {
            target(squads.get(player.getUuid()), target);
        }
    }
    private static void target(Squad squad, ServerPlayerEntity target) {
        Guard targetGuard = owned(target);
        if (squad == null || squad.retiring || squad.owner.equals(target.getUuid())
            || targetGuard != null || target.isSpectator()) return;
        MinecraftServer server = target.getEntityWorld().getServer();
        ServerPlayerEntity owner = server.getPlayerManager().getPlayer(squad.owner);
        if (!validTarget(owner, target)) return;
        squad.target = target.getUuid(); squad.targetUntil = now + 20 * 15;
        LOG.info("Guard squad for {} targeting {}", squad.owner, target.getGameProfile().name());
        for (Guard guard : new ArrayList<>(squad.members.values())) {
            if (verified(target.getEntityWorld().getServer(), guard) != null)
                VexBotAdapter.attack(guard.name, target.getGameProfile().name());
        }
    }

    private static boolean validTarget(ServerPlayerEntity owner, ServerPlayerEntity target) {
        return owner != null && owner.isAlive() && target != null && target.isAlive() && !target.isSpectator()
            && owner.getEntityWorld() == target.getEntityWorld()
            && owner.squaredDistanceTo(target) <= TARGET_RANGE_SQUARED;
    }
    private static void resumeFollowing(MinecraftServer server, Squad squad, ServerPlayerEntity owner) {
        squad.target = null; squad.targetUntil = 0;
        for (Guard guard : squad.members.values()) {
            if (!guard.dead && verified(server, guard) != null)
                VexBotAdapter.follow(guard.name, owner.getGameProfile().name(), squad.formation);
        }
    }

    public static void tick(MinecraftServer server, NullConfig config) {
        now++;
        NullSkins.tick();
        int skinBudget = 4;
        if (journal != null && now % 20 == 0) journal.recover(server, guards.keySet());
        // Reconcile pending asynchronous joins before cleanup. Do not touch non-bots.
        for (Guard guard : new ArrayList<>(guards.values())) {
            if (guard.uuid == null) {
                ServerPlayerEntity joined = VexBotAdapter.resolveBot(server, guard.name);
                if (joined != null && VexBotAdapter.isBot(server, guard.name)) {
                    guard.uuid = joined.getUuid();
                    joined.addCommandTag(GuardJournal.tag(guard.name));
                    if (journal == null || !journal.confirm(guard.name, guard.uuid)) retire(guard.squad);
                    if (!guard.squad.retiring) initialize(server, guard, joined);
                } else if ((now - guard.requestedAt) % PENDING_TIMEOUT == 0) {
                    LOG.warn("VexBot has not finished spawning guard {}; keeping it reserved for safe cleanup", guard.name);
                }
            } else if (guard.dead) {
                ServerPlayerEntity bot = verified(server, guard);
                if (bot != null && VexBotAdapter.despawnBot(server, guard.name)) {
                    LOG.info("Removed dead guard {}", guard.name);
                    forget(server, guard);
                } else if (bot == null && !VexBotAdapter.isBot(server, guard.name)) {
                    LOG.info("Removed dead guard {}", guard.name);
                    forget(server, guard);
                }
            } else {
                ServerPlayerEntity bot = verified(server, guard);
                if (bot == null) {
                    // A lost bot is also not silently replaced during this activation.
                    if (!guard.squad.retiring) guard.squad.losses++;
                    forget(server, guard);
                } else if (!guard.squad.retiring && skinBudget > 0 && NullSkins.apply(bot)) {
                    skinBudget--;
                }
            }
        }
        for (ServerPlayerEntity player : List.copyOf(server.getPlayerManager().getPlayerList())) {
            if (VexBotAdapter.isBot(server, player.getGameProfile().name())) continue;
            boolean carrying = hasTotem(player);
            if (!carrying) poppedOwners.remove(player.getUuid());
            boolean active = journal != null && journal.healthy() && config.enabled() && !player.isSpectator() && player.isAlive();
            Squad existing = squads.get(player.getUuid());
            if (existing == null && active && carrying && !poppedOwners.contains(player.getUuid())) squads.put(player.getUuid(), new Squad(player.getUuid()));
            else if (existing != null && !active) retire(existing);
        }
        poppedOwners.removeIf(id -> server.getPlayerManager().getPlayer(id) == null);
        int budget = SPAWNS_PER_TICK;
        int removalBudget = 8;
        for (Squad squad : new ArrayList<>(squads.values())) {
            ServerPlayerEntity owner = server.getPlayerManager().getPlayer(squad.owner);
            if (owner == null || journal == null || !journal.healthy() || !config.enabled() || owner.isSpectator() || !owner.isAlive()) retire(squad);
            if (squad.retiring) {
                for (Guard guard : new ArrayList<>(squad.members.values())) {
                    ServerPlayerEntity bot = verified(server, guard);
                    if (removalBudget > 0 && bot != null) {
                        // This is a simulated void death, followed by VexBot logout. Do not damage a real player.
                        if (squad.voidRetirement && !guard.dead && !guard.voidAnnounced) {
                            guard.voidAnnounced = true;
                            server.getPlayerManager().broadcast(net.minecraft.text.Text.translatable("death.attack.outOfWorld", bot.getDisplayName()), false);
                        }
                        boolean removed;
                        boolean nativeLeave = false;
                        if (squad.voidRetirement && !guard.dead) {
                            voidRemovalInProgress = guard.name; voidLeaveObserved = false;
                            try { removed = VexBotAdapter.despawnBot(server, guard.name); nativeLeave = voidLeaveObserved; }
                            finally { voidRemovalInProgress = null; voidLeaveObserved = false; }
                        } else removed = VexBotAdapter.despawnBot(server, guard.name);
                        if (removed) {
                            // VexBot's API can remove fake players without a vanilla leave broadcast.
                            if (squad.voidRetirement && !guard.dead && !nativeLeave)
                                server.getPlayerManager().broadcast(net.minecraft.text.Text.translatable("multiplayer.player.left", net.minecraft.text.Text.literal(guard.name)).formatted(net.minecraft.util.Formatting.YELLOW), false);
                            removalBudget--;
                            LOG.info("Guard {} removed for {}", guard.name, squad.owner); forget(server, guard);
                        }
                    }
                }
                if (squad.members.isEmpty()) squads.remove(squad.owner);
                continue;
            }
            if (squad.target != null) {
                ServerPlayerEntity target = server.getPlayerManager().getPlayer(squad.target);
                if (now >= squad.targetUntil || !validTarget(owner, target)) resumeFollowing(server, squad, owner);
            }
            if (squad.members.size() > config.count()) {
                for (Guard guard : new ArrayList<>(squad.members.values())) {
                    if (squad.members.size() <= config.count()) break;
                    if (removalBudget > 0 && verified(server, guard) != null && VexBotAdapter.despawnBot(server, guard.name)) {
                        removalBudget--;
                        LOG.info("Guard {} removed for {}", guard.name, squad.owner); forget(server, guard);
                    }
                }
            }
            while (budget > 0 && guards.size() < GLOBAL_LIMIT && squad.members.size() + squad.losses < config.count()) {
                if (!spawn(server, owner, squad, config.count())) break;
                budget--;
            }
            rescue(server, owner, squad);
        }
    }
    private static void initialize(MinecraftServer server, Guard guard, ServerPlayerEntity bot) {
        // Equipment is supplied only after the VexBot identity and UUID are verified.
        NullEquipment.equip(bot, guard.rank);
        var scoreboard = server.getScoreboard();
        var team = scoreboard.getTeam("null");
        if (team == null) team = scoreboard.addTeam("null");
        team.setFriendlyFireAllowed(false);
        scoreboard.addScoreHolderToTeam(guard.name, team);
        ServerPlayerEntity owner = server.getPlayerManager().getPlayer(guard.squad.owner);
        if (owner != null) {
            VexBotAdapter.follow(guard.name, owner.getGameProfile().name(), guard.squad.formation);
            ServerPlayerEntity target = guard.squad.target == null ? null : server.getPlayerManager().getPlayer(guard.squad.target);
            if (now < guard.squad.targetUntil && validTarget(owner, target))
                VexBotAdapter.attack(guard.name, target.getGameProfile().name());
            LOG.info("Guard {} ready for {} ({})", guard.name, owner.getGameProfile().name(), guard.rank);
        }
    }
    private static boolean spawn(MinecraftServer server, ServerPlayerEntity owner, Squad squad, int desired) {
        ServerWorld world = owner.getEntityWorld();
        BlockPos base = owner.getBlockPos();
        for (int i = 0; i < 12; i++) {
            int x = server.getOverworld().getRandom().nextInt(9) - 4;
            int z = server.getOverworld().getRandom().nextInt(9) - 4;
            if (Math.abs(x) < 2 && Math.abs(z) < 2) continue;
            BlockPos pos = base.add(x, 0, z);
            if (!world.isChunkLoaded(pos) || !world.getBlockState(pos).isAir() || !world.getBlockState(pos.up()).isAir()
                || !world.getBlockState(pos.down()).isSolidBlock(world, pos.down())) continue;
            NullEquipment.Rank rank = desired >= 3 && squad.recruited == 0 ? NullEquipment.Rank.COMMANDER
                : desired >= 3 && squad.recruited == 1 ? NullEquipment.Rank.GENERAL : NullEquipment.Rank.SOLDIER;
            String name = null;
            for (int attempt = 0; attempt < 12; attempt++) {
                String candidate = GuardNames.candidate(rank, attempt);
                if (!guards.containsKey(candidate) && !journal.reserved(candidate)
                    && server.getPlayerManager().getPlayer(candidate) == null && !VexBotAdapter.isBot(server, candidate)) {
                    name = candidate; break;
                }
            }
            if (name == null) continue;
            Guard guard = new Guard(name, squad, rank);
            if (!journal.reserve(name)) return false;
            squad.members.put(name, guard); guards.put(name, guard);
            if (!VexBotAdapter.spawnBot(server, name, Vec3d.ofBottomCenter(pos), owner.getYaw(), world.getRegistryKey().getValue().toString())) {
                forget(server, guard); return false;
            }
            squad.recruited++;
            LOG.info("Guard {} requested for {}", name, owner.getGameProfile().name());
            return true;
        }
        return false;
    }
    record DeploymentGuard(String name, UUID uuid) { }
    static List<DeploymentGuard> deploymentGuards(ServerPlayerEntity owner, int limit) {
        Squad squad = squads.get(owner.getUuid());
        if (squad == null || squad.retiring) return List.of();
        MinecraftServer server = owner.getEntityWorld().getServer();
        List<DeploymentGuard> result = new ArrayList<>();
        for (Guard guard : squad.members.values()) {
            ServerPlayerEntity bot = verified(server, guard);
            if (!guard.dead && bot != null && bot.isAlive() && bot.getEntityWorld() == owner.getEntityWorld()) {
                result.add(new DeploymentGuard(guard.name, guard.uuid));
                if (result.size() == limit) break;
            }
        }
        return result;
    }
    static ServerPlayerEntity deploymentBot(MinecraftServer server, UUID ownerId, DeploymentGuard requested, ServerWorld world) {
        Squad squad = squads.get(ownerId);
        ServerPlayerEntity owner = server.getPlayerManager().getPlayer(ownerId);
        if (squad == null || squad.retiring || owner == null || !owner.isAlive() || owner.isSpectator() || owner.getEntityWorld() != world) return null;
        Guard guard = squad.members.get(requested.name());
        if (guard == null || guard.dead || !requested.uuid().equals(guard.uuid)) return null;
        ServerPlayerEntity bot = verified(server, guard);
        return bot != null && bot.isAlive() && bot.getEntityWorld() == world ? bot : null;
    }

    private static void rescue(MinecraftServer server, ServerPlayerEntity owner, Squad squad) {
        if (owner.getHealth() > owner.getMaxHealth() * 0.65f) return;
        ServerPlayerEntity nearest = null;
        double distance = 100;
        for (Guard guard : squad.members.values()) {
            ServerPlayerEntity bot = verified(server, guard);
            if (bot == null || bot.getEntityWorld() != owner.getEntityWorld()) continue;
            double d = bot.squaredDistanceTo(owner);
            if (d < distance && bot.canSee(owner)) { distance = d; nearest = bot; }
        }
        if (nearest == null) return;
        boolean turtle = owner.getHealth() <= owner.getMaxHealth() * 0.4f && now >= squad.nextTurtle;
        if (!turtle && now < squad.nextHeal) return;
        ItemStack stack = PotionContentsComponent.createStack(Items.SPLASH_POTION, turtle ? Potions.TURTLE_MASTER : Potions.STRONG_HEALING);
        SplashPotionEntity potion = new SplashPotionEntity(owner.getEntityWorld(), nearest, stack);
        Vec3d delta = owner.getEntityPos().add(0, 0.9, 0).subtract(nearest.getEyePos());
        double horizontal = Math.sqrt(delta.x * delta.x + delta.z * delta.z);
        potion.setVelocity(delta.x, delta.y + horizontal * 0.18, delta.z, 0.7f, 0.0f);
        if (owner.getEntityWorld().spawnEntity(potion)) {
            if (turtle) squad.nextTurtle = now + 20 * 20;
            else squad.nextHeal = now + 20 * 5;
            LOG.info("Guard {} threw {} for {}", guardName(nearest), turtle ? "turtle master" : "healing", owner.getGameProfile().name());
        }
    }
    private static String guardName(ServerPlayerEntity bot) { return bot.getGameProfile().name(); }
    public static String formation(ServerPlayerEntity owner, String value) {
        Squad squad = squads.get(owner.getUuid());
        if (squad == null || squad.retiring) return "No active NULL squad.";
        if (!List.of("NONE", "LINE", "COLUMN", "CIRCLE").contains(value)) return "Unknown formation.";
        squad.formation = value;
        // Do not interrupt an active defensive target; it applies when follow resumes.
        if (squad.target == null) {
            MinecraftServer server = owner.getEntityWorld().getServer();
            for (Guard guard : squad.members.values()) if (verified(server, guard) != null && !guard.dead)
                VexBotAdapter.follow(guard.name, owner.getGameProfile().name(), value);
        }
        return "NULL squad formation: " + value.toLowerCase(java.util.Locale.ROOT) + ".";
    }
    public static String ceasefire(ServerPlayerEntity owner) {
        Squad squad = squads.get(owner.getUuid());
        if (squad == null || squad.retiring) return "No active NULL squad.";
        MinecraftServer server = owner.getEntityWorld().getServer();
        resumeFollowing(server, squad, owner);
        return "NULL squad stopped its current attack and is following you.";
    }
    public static String roster(ServerPlayerEntity owner, int page) {
        Squad squad = squads.get(owner.getUuid());
        if (squad == null) return "No active NULL squad.";
        List<Guard> members = new ArrayList<>(squad.members.values());
        int pages = Math.max(1, (members.size() + 9) / 10);
        if (page > pages) return "NULL roster page out of range; pages: " + pages + ".";
        int start = (page - 1) * 10;
        List<String> entries = new ArrayList<>();
        for (Guard guard : members.subList(start, Math.min(start + 10, members.size()))) {
            entries.add(guard.name + " (" + guard.rank.name().toLowerCase(java.util.Locale.ROOT)
                + (guard.dead ? ", lost" : guard.uuid == null ? ", pending" : "") + ")");
        }
        return "Your NULL roster " + page + "/" + pages + ": " + (entries.isEmpty() ? "empty" : String.join(", ", entries)) + ".";
    }
    public static int count() { return guards.size(); }
    public static String describe(ServerPlayerEntity player) {
        Squad squad = squads.get(player.getUuid());
        if (squad == null) return "No active NULL squad.";
        return "Your NULL squad: " + squad.members.size() + " active/pending, " + squad.losses
            + " lost this activation" + (squad.retiring ? ", retiring." : ".");
    }
    public static void stop(MinecraftServer server) {
        for (Guard guard : new ArrayList<>(guards.values())) {
            if (verified(server, guard) != null && VexBotAdapter.despawnBot(server, guard.name)) forget(server, guard);
        }
        guards.clear(); squads.clear(); poppedOwners.clear(); voidRemovalInProgress = null; voidLeaveObserved = false; now = 0; journal = null;
    }
}
