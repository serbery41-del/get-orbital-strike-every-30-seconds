package com.nullarena;

import com.nullarena.integration.VexBotAdapter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.LoreComponent;
import net.minecraft.component.type.NbtComponent;
import net.minecraft.component.type.PotionContentsComponent;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.MovementType;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.projectile.thrown.EnderPearlEntity;
import net.minecraft.entity.projectile.thrown.SplashPotionEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.potion.Potions;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.TeleportCommand;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** All operations run on the server thread. Never act on a player based on a name alone. */
public final class GuardManager {
    private static final Logger LOG = LoggerFactory.getLogger("null_arena_guards");
    private static final int GLOBAL_LIMIT = 300;
    private static final int SPAWNS_PER_TICK = 4;
    private static final long PENDING_TIMEOUT = 20 * 60;
    private static final double OWNER_TARGET_RANGE_SQ = 48.0 * 48.0;
    private static final double GUARD_TARGET_RANGE_SQ = 24.0 * 24.0;
    private static final double MAX_OWNER_ENGAGEMENT_SQ = 160.0 * 160.0;
    private static final List<String> FORMATIONS = List.of(
        "NONE", "LINE", "COLUMN", "CIRCLE", "WEDGE", "SHIELDWALL", "HOLD");

    public enum Stance { ESCORT, AGGRESSIVE, PASSIVE, HOLD }

    private static final class OwnerProfile {
        Stance stance = Stance.ESCORT;
        NullEquipment.WeaponStyle weapon = NullEquipment.WeaponStyle.SWORD;
        NullEquipment.TrimStyle trim = NullEquipment.TrimStyle.DEFAULT;
        boolean commanderLeft = false;
        double spacing = 2.4;
        String spacingLabel = "normal";
        final Set<String> allies = new LinkedHashSet<>();
        long hornCooldownUntil = 0;
    }

    private static final Map<UUID, Squad> squads = new LinkedHashMap<>();
    private static final Map<String, Guard> guards = new LinkedHashMap<>();
    private static final Map<UUID, OwnerProfile> profiles = new HashMap<>();
    // A spare marked totem must not immediately recreate a squad after its totem pops.
    private static final Set<UUID> poppedOwners = new HashSet<>();
    private static String voidRemovalInProgress;
    private static boolean voidLeaveObserved;
    private static int authorizedTeleportDepth;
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
        long targetUntil, ceasefireUntil, nextHeal, nextTurtle;
        Squad(UUID owner) { this.owner = owner; }
    }

    private static final class Guard {
        final String name;
        final Squad squad;
        final long requestedAt;
        final NullEquipment.Rank rank;
        UUID uuid; // Assigned only after VexBot has actually logged in.
        Vec3d holdPos;
        double lastX, lastZ;
        boolean hasLastPos;
        long nextTeleportBlockLog;
        boolean dead, voidAnnounced;
        Guard(String name, Squad squad, NullEquipment.Rank rank) {
            this.name = name; this.squad = squad; this.rank = rank; this.requestedAt = now;
        }
    }

    private static OwnerProfile profile(UUID owner) {
        return profiles.computeIfAbsent(owner, k -> new OwnerProfile());
    }

    private static final StackWalker CLASS_WALKER =
        StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE);

    public static void beginAuthorizedTeleport() { authorizedTeleportDepth++; }
    public static void endAuthorizedTeleport() { if (authorizedTeleportDepth > 0) authorizedTeleportDepth--; }

    public static <T> T supplyAuthorizedTeleport(Supplier<T> action) {
        authorizedTeleportDepth++;
        try { return action.get(); }
        finally { authorizedTeleportDepth--; }
    }

    public static void runAuthorizedTeleport(Runnable action) {
        authorizedTeleportDepth++;
        try { action.run(); }
        finally { authorizedTeleportDepth--; }
    }

    /** Block VexBot's random catch-up teleports while allowing pearls, portals, and operator /tp. */
    public static boolean shouldBlockTeleport(
            ServerPlayerEntity player, ServerWorld destWorld, double destX, double destY, double destZ) {
        if (guards.isEmpty() || authorizedTeleportDepth > 0 || player == null || player.age < 1
                || player.getGameProfile() == null) {
            return false;
        }
        Guard guard = owned(player);
        if (guard == null || guard.dead || guard.squad.retiring) return false;
        boolean crossWorld = destWorld != null && destWorld != player.getEntityWorld();
        if (!crossWorld && player.squaredDistanceTo(destX, destY, destZ) <= 16.0) return false;

        // Check whether an operator /tp command or thrown ender pearl initiated this teleport.
        // Note: player itself is a VexBot subclass, so vexbot.* frames appear ABOVE TeleportCommand
        // when TeleportCommand invokes overridden Entity/ServerPlayerEntity methods on the bot.
        boolean authorizedCaller = CLASS_WALKER.walk(stream -> {
            boolean seenTpCommand = false;
            boolean vexBotBelowTp = false;
            var it = stream.iterator();
            while (it.hasNext()) {
                StackWalker.StackFrame frame = it.next();
                Class<?> decl = frame.getDeclaringClass();
                if (decl == EnderPearlEntity.class) return true;
                if (decl == TeleportCommand.class) {
                    seenTpCommand = true;
                    continue;
                }
                if (seenTpCommand && decl.getName().startsWith("vexbot.")) {
                    vexBotBelowTp = true;
                }
            }
            return seenTpCommand && !vexBotBelowTp;
        });
        if (authorizedCaller) return false;

        if (now >= guard.nextTeleportBlockLog) {
            guard.nextTeleportBlockLog = now + 200;
            LOG.info("Blocked random VexBot teleport for guard {}", guard.name);
        }
        return true;
    }

    public static boolean isNullTotem(ItemStack stack) {
        NbtComponent data = stack.get(DataComponentTypes.CUSTOM_DATA);
        return stack.isOf(Items.TOTEM_OF_UNDYING) && data != null
            && data.copyNbt().getBoolean("null_arena_totem", false);
    }

    public static boolean isSpentNullTotem(ItemStack stack) {
        if (!isNullTotem(stack)) return false;
        NbtComponent data = stack.get(DataComponentTypes.CUSTOM_DATA);
        return data != null && data.copyNbt().getBoolean("null_arena_totem_used", false);
    }

    private static boolean hasTotem(ServerPlayerEntity player) {
        return isNullTotem(player.getOffHandStack()) || player.getInventory().contains(GuardManager::isNullTotem);
    }

    /** Each Totem of NULL can summon a squad only once; stamp it as spent when used. */
    private static boolean consumeUnusedTotem(ServerPlayerEntity player) {
        ItemStack offhand = player.getOffHandStack();
        if (isNullTotem(offhand) && !isSpentNullTotem(offhand)) {
            markTotemSpent(offhand);
            return true;
        }
        for (int i = 0; i < 36; i++) {
            ItemStack slot = player.getInventory().getStack(i);
            if (isNullTotem(slot) && !isSpentNullTotem(slot)) {
                markTotemSpent(slot);
                return true;
            }
        }
        return false;
    }

    private static void markTotemSpent(ItemStack stack) {
        NbtCompound nbt = stack.getOrDefault(DataComponentTypes.CUSTOM_DATA, NbtComponent.DEFAULT).copyNbt();
        nbt.putBoolean("null_arena_totem_used", true);
        nbt.putString("null_arena_totem_id", UUID.randomUUID().toString());
        stack.set(DataComponentTypes.CUSTOM_DATA, NbtComponent.of(nbt));
        stack.set(DataComponentTypes.LORE, new LoreComponent(List.of(
            Text.literal("NULL squad charge spent (pop still banishes active guards)").formatted(Formatting.DARK_GRAY))));
    }

    private static Guard owned(Entity entity) {
        if (!(entity instanceof ServerPlayerEntity player) || player.getGameProfile() == null) return null;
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
        if (voidRemovalInProgress == null
                || !(message.getContent() instanceof net.minecraft.text.TranslatableTextContent translated)
                || !translated.getKey().equals("multiplayer.player.left")
                || translated.getArgs().length == 0) {
            return;
        }
        Object arg = translated.getArgs()[0];
        String name = arg instanceof net.minecraft.text.Text text ? text.getString() : String.valueOf(arg);
        if (name.equals(voidRemovalInProgress)) voidLeaveObserved = true;
    }

    /** Called from the death-protection mixin only after the marked stack was consumed. */
    public static void popped(ServerPlayerEntity owner) {
        Squad squad = squads.get(owner.getUuid());
        poppedOwners.add(owner.getUuid());
        if (squad != null) {
            squad.voidRetirement = true;
            retire(squad);
            LOG.info("Totem popped for {}; retiring their guards", owner.getGameProfile().name());
        }
    }

    private static boolean isAlly(
            MinecraftServer server, ServerPlayerEntity owner, OwnerProfile ownerProfile, ServerPlayerEntity other) {
        if (owner == null || other == null) return false;
        if (owner.getUuid().equals(other.getUuid())) return true;
        if (owned(other) != null || guards.containsKey(other.getGameProfile().name())) return true;
        if (owner.isTeammate(other)) return true;
        var board = server.getScoreboard();
        var ownerTeam = board.getScoreHolderTeam(owner.getNameForScoreboard());
        if (ownerTeam != null && ownerTeam.equals(board.getScoreHolderTeam(other.getNameForScoreboard()))) {
            return true;
        }
        return ownerProfile.allies.contains(other.getGameProfile().name().toLowerCase(Locale.ROOT));
    }

    public static boolean allowDamage(LivingEntity victim, DamageSource source, float amount) {
        Entity attacker = source.getAttacker();
        Guard guard = owned(attacker);
        if (guard != null && owned(victim) != null) return false;
        if (guard == null && attacker instanceof ServerPlayerEntity player) {
            Guard pending = guards.get(player.getGameProfile().name());
            if (pending != null && pending.uuid == null
                    && VexBotAdapter.isBot(player.getEntityWorld().getServer(), pending.name)) {
                return false;
            }
        }
        if (guard == null) {
            Guard attackedGuard = owned(victim);
            if (amount > 0 && attackedGuard != null && attacker instanceof ServerPlayerEntity player) {
                attackedGuard.squad.ceasefireUntil = 0;
                target(attackedGuard.squad, player);
            } else if (amount > 0 && victim instanceof ServerPlayerEntity ownerPlayer && owned(ownerPlayer) == null) {
                Squad ownerSquad = squads.get(ownerPlayer.getUuid());
                if (ownerSquad != null && !ownerSquad.retiring && attacker instanceof LivingEntity) {
                    MinecraftServer server = ownerPlayer.getEntityWorld().getServer();
                    if (attacker instanceof ServerPlayerEntity attackerPlayer) {
                        if (!isAlly(server, ownerPlayer, profile(ownerPlayer.getUuid()), attackerPlayer)) {
                            ownerSquad.ceasefireUntil = 0;
                            PortalClusterManager.onOwnerAttacked(
                                ownerPlayer, distantOrCrossWorldGuards(ownerPlayer, 10.0), now);
                            target(ownerSquad, attackerPlayer);
                        }
                    } else {
                        PortalClusterManager.onOwnerAttacked(
                            ownerPlayer, distantOrCrossWorldGuards(ownerPlayer, 10.0), now);
                    }
                }
            }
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
        if (attacker instanceof ServerPlayerEntity player && owned(player) == null
                && victim instanceof ServerPlayerEntity targetPlayer) {
            Squad squad = squads.get(player.getUuid());
            if (squad != null) {
                squad.ceasefireUntil = 0;
                target(squad, targetPlayer);
            }
        }
        if (victim instanceof ServerPlayerEntity player && attacker instanceof ServerPlayerEntity targetPlayer) {
            Squad squad = squads.get(player.getUuid());
            if (squad != null) {
                squad.ceasefireUntil = 0;
                target(squad, targetPlayer);
            }
        }
    }

    private static void target(Squad squad, ServerPlayerEntity targetPlayer) {
        Guard targetGuard = owned(targetPlayer);
        if (squad == null || squad.retiring || squad.owner.equals(targetPlayer.getUuid())
                || targetGuard != null || guards.containsKey(targetPlayer.getGameProfile().name())
                || targetPlayer.isSpectator()) {
            return;
        }
        MinecraftServer server = targetPlayer.getEntityWorld().getServer();
        ServerPlayerEntity owner = server.getPlayerManager().getPlayer(squad.owner);
        if (!validTarget(server, squad, owner, targetPlayer)) return;
        squad.target = targetPlayer.getUuid();
        squad.targetUntil = now + 20 * 15;
        LOG.info("Guard squad for {} targeting {}", squad.owner, targetPlayer.getGameProfile().name());
        for (Guard guard : new ArrayList<>(squad.members.values())) {
            ServerPlayerEntity bot = verified(server, guard);
            if (!guard.dead && bot != null && bot.getEntityWorld() == targetPlayer.getEntityWorld()) {
                VexBotAdapter.attack(guard.name, targetPlayer.getGameProfile().name());
            }
        }
    }

    private static boolean validTarget(
            MinecraftServer server, Squad squad, ServerPlayerEntity owner, ServerPlayerEntity targetPlayer) {
        if (owner == null || !owner.isAlive() || targetPlayer == null || !targetPlayer.isAlive()
                || targetPlayer.isSpectator()) {
            return false;
        }
        if (owner.getEntityWorld() == targetPlayer.getEntityWorld()) {
            double ownerDistSq = owner.squaredDistanceTo(targetPlayer);
            if (ownerDistSq <= OWNER_TARGET_RANGE_SQ) return true;
            if (ownerDistSq > MAX_OWNER_ENGAGEMENT_SQ) return false;
        }
        for (Guard guard : squad.members.values()) {
            if (guard.dead) continue;
            ServerPlayerEntity bot = verified(server, guard);
            if (bot != null && bot.getEntityWorld() == targetPlayer.getEntityWorld()
                    && bot.squaredDistanceTo(targetPlayer) <= GUARD_TARGET_RANGE_SQ) {
                return true;
            }
        }
        return false;
    }

    private static String vexBotFormationFor(String squadFormation) {
        if (squadFormation == null) return null;
        return switch (squadFormation) {
            case "NONE", "HOLD" -> "NONE";
            case "LINE", "WEDGE", "SHIELDWALL" -> "LINE";
            case "COLUMN" -> "COLUMN";
            case "CIRCLE" -> "CIRCLE";
            default -> "NONE";
        };
    }

    private static void applyFollow(Guard guard, ServerPlayerEntity owner) {
        VexBotAdapter.follow(guard.name, owner.getGameProfile().name(), vexBotFormationFor(guard.squad.formation));
    }

    private static void resumeFollowing(MinecraftServer server, Squad squad, ServerPlayerEntity owner) {
        squad.target = null; squad.targetUntil = 0;
        for (Guard guard : squad.members.values()) {
            if (!guard.dead && verified(server, guard) != null) {
                applyFollow(guard, owner);
            }
        }
    }

    static List<ServerPlayerEntity> distantOrCrossWorldGuards(ServerPlayerEntity owner, double minSameWorldDistance) {
        Squad squad = squads.get(owner.getUuid());
        if (squad == null || squad.retiring) return List.of();
        MinecraftServer server = owner.getEntityWorld().getServer();
        double minSq = minSameWorldDistance * minSameWorldDistance;
        List<ServerPlayerEntity> result = new ArrayList<>();
        for (Guard guard : squad.members.values()) {
            if (guard.dead) continue;
            ServerPlayerEntity bot = verified(server, guard);
            if (bot == null || !bot.isAlive()) continue;
            if (bot.getEntityWorld() != owner.getEntityWorld() || bot.squaredDistanceTo(owner) > minSq) {
                result.add(bot);
            }
        }
        return result;
    }

    public static void tick(MinecraftServer server, NullConfig config) {
        now++;
        NullSkins.tick();
        int skinBudget = 4;
        if (journal != null && now % 20 == 0) journal.recover(server, guards.keySet());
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
            if (existing == null && active && !poppedOwners.contains(player.getUuid()) && consumeUnusedTotem(player)) {
                squads.put(player.getUuid(), new Squad(player.getUuid()));
                LOG.info("Activated NULL squad for {} (totem marked spent)", player.getGameProfile().name());
            } else if (existing != null && !active) {
                retire(existing);
            }
        }
        poppedOwners.removeIf(id -> server.getPlayerManager().getPlayer(id) == null);
        int budget = SPAWNS_PER_TICK;
        int removalBudget = 8;
        for (Squad squad : new ArrayList<>(squads.values())) {
            ServerPlayerEntity owner = server.getPlayerManager().getPlayer(squad.owner);
            if (owner == null || journal == null || !journal.healthy() || !config.enabled()
                    || owner.isSpectator() || !owner.isAlive()) {
                retire(squad);
            }
            if (squad.retiring) {
                for (Guard guard : new ArrayList<>(squad.members.values())) {
                    ServerPlayerEntity bot = verified(server, guard);
                    if (removalBudget > 0 && bot != null) {
                        if (squad.voidRetirement && !guard.dead && !guard.voidAnnounced) {
                            guard.voidAnnounced = true;
                            server.getPlayerManager().broadcast(
                                Text.translatable("death.attack.outOfWorld", bot.getDisplayName()), false);
                        }
                        boolean removed;
                        boolean nativeLeave = false;
                        if (squad.voidRetirement && !guard.dead) {
                            voidRemovalInProgress = guard.name; voidLeaveObserved = false;
                            try { removed = VexBotAdapter.despawnBot(server, guard.name); nativeLeave = voidLeaveObserved; }
                            finally { voidRemovalInProgress = null; voidLeaveObserved = false; }
                        } else removed = VexBotAdapter.despawnBot(server, guard.name);
                        if (removed) {
                            if (squad.voidRetirement && !guard.dead && !nativeLeave) {
                                server.getPlayerManager().broadcast(
                                    Text.translatable("multiplayer.player.left", Text.literal(guard.name))
                                        .formatted(Formatting.YELLOW), false);
                            }
                            removalBudget--;
                            LOG.info("Guard {} removed for {}", guard.name, squad.owner);
                            forget(server, guard);
                        }
                    }
                }
                if (squad.members.isEmpty()) squads.remove(squad.owner);
                continue;
            }
            // If all guards in this squad have been killed, retire the wiped squad so a fresh totem is needed.
            if (squad.recruited > 0 && squad.members.isEmpty() && squad.losses >= config.count()) {
                squads.remove(squad.owner);
                owner.sendMessage(Text.literal("Your NULL squad was wiped out; a fresh Totem of Null is required."), false);
                LOG.info("NULL squad for {} wiped out; fresh totem required", owner.getGameProfile().name());
                continue;
            }
            PortalClusterManager.trackOwner(server, owner, now);
            if (squad.target != null) {
                ServerPlayerEntity target = server.getPlayerManager().getPlayer(squad.target);
                if (now >= squad.targetUntil || !validTarget(server, squad, owner, target)) {
                    resumeFollowing(server, squad, owner);
                }
            }
            if (now % 5 == 0) {
                scanProximityTargets(server, owner, squad);
            }
            if (squad.members.size() > config.count()) {
                for (Guard guard : new ArrayList<>(squad.members.values())) {
                    if (squad.members.size() <= config.count()) break;
                    if (removalBudget > 0 && verified(server, guard) != null
                            && VexBotAdapter.despawnBot(server, guard.name)) {
                        removalBudget--;
                        LOG.info("Guard {} removed for {}", guard.name, squad.owner);
                        forget(server, guard);
                    }
                }
            }
            while (budget > 0 && guards.size() < GLOBAL_LIMIT
                    && squad.members.size() + squad.losses < config.count()) {
                if (!spawn(server, owner, squad)) break;
                budget--;
            }
            tickPositioningAndPortals(server, owner, squad);
            rescue(server, owner, squad);
        }
    }

    private static void scanProximityTargets(MinecraftServer server, ServerPlayerEntity owner, Squad squad) {
        OwnerProfile ownerProfile = profile(squad.owner);
        if (ownerProfile.stance == Stance.PASSIVE || now < squad.ceasefireUntil) return;
        if (squad.target != null && now < squad.targetUntil) return;
        double range = ownerProfile.stance == Stance.AGGRESSIVE ? 18.0 : 10.0;
        double rangeSq = range * range;
        ServerPlayerEntity closest = null;
        double closestSq = rangeSq;
        for (Guard guard : squad.members.values()) {
            if (guard.dead) continue;
            ServerPlayerEntity bot = verified(server, guard);
            if (bot == null || !bot.isAlive()) continue;
            for (ServerPlayerEntity candidate : bot.getEntityWorld().getPlayers()) {
                if (!candidate.isAlive() || candidate.isSpectator() || candidate.isCreative()) continue;
                if (isAlly(server, owner, ownerProfile, candidate)) continue;
                double dSq = bot.squaredDistanceTo(candidate);
                if (dSq <= closestSq) {
                    closestSq = dSq;
                    closest = candidate;
                }
            }
        }
        if (closest != null) {
            target(squad, closest);
        }
    }

    private static void tickPositioningAndPortals(MinecraftServer server, ServerPlayerEntity owner, Squad squad) {
        OwnerProfile ownerProfile = profile(squad.owner);
        boolean holding = ownerProfile.stance == Stance.HOLD || "HOLD".equals(squad.formation);
        int nonCommanderIdx = 0;
        List<Guard> nonCommanders = new ArrayList<>();
        for (Guard g : squad.members.values()) {
            if (!g.dead && g.rank != NullEquipment.Rank.COMMANDER) nonCommanders.add(g);
        }
        for (Guard guard : squad.members.values()) {
            if (guard.dead) continue;
            ServerPlayerEntity bot = verified(server, guard);
            if (bot == null || !bot.isAlive()) continue;
            double movedThisTick = guard.hasLastPos
                ? Math.hypot(bot.getX() - guard.lastX, bot.getZ() - guard.lastZ) : 0.0;
            if (movedThisTick > 2.0) movedThisTick = 0.0;

            if (bot.getEntityWorld() != owner.getEntityWorld()) {
                if (PortalClusterManager.tickCrossDimensionGuard(server, owner, bot, guard.name, now)) {
                    refreshOrdersAfterTransit(server, owner, guard);
                }
                guard.lastX = bot.getX(); guard.lastZ = bot.getZ(); guard.hasLastPos = true;
                continue;
            }
            if (squad.target != null && now < squad.targetUntil) {
                guard.lastX = bot.getX(); guard.lastZ = bot.getZ(); guard.hasLastPos = true;
                continue;
            }

            // Commander always walks beside the owner unless the squad is explicitly holding ground.
            if (guard.rank == NullEquipment.Rank.COMMANDER && !holding) {
                Vec3d sidePos = computeCommanderSidePos(owner, ownerProfile);
                double dx = sidePos.x - bot.getX();
                double dz = sidePos.z - bot.getZ();
                double dist = Math.hypot(dx, dz);
                if (dist > 0.5 && dist <= 96.0) {
                    double desired = dist > 3.2 || owner.isSprinting() ? 0.27 : dist > 1.2 ? 0.21 : dist * 0.14;
                    double budget = dist <= 8.0 ? Math.max(0.08, desired - movedThisTick)
                        : Math.max(0.0, desired - movedThisTick);
                    if (budget > 0.02) {
                        walkBotToward(bot, sidePos, budget);
                    }
                }
                if (dist <= 1.35) {
                    bot.setYaw(owner.getYaw());
                    bot.setHeadYaw(owner.getYaw());
                }
                guard.lastX = bot.getX(); guard.lastZ = bot.getZ(); guard.hasLastPos = true;
                continue;
            }

            if (holding) {
                if (guard.holdPos == null) guard.holdPos = bot.getEntityPos();
                double d = Math.hypot(guard.holdPos.x - bot.getX(), guard.holdPos.z - bot.getZ());
                if (d > 1.5 && d <= 48.0) {
                    double budget = Math.max(0.0, 0.22 - movedThisTick);
                    if (budget > 0.02) walkBotToward(bot, guard.holdPos, budget);
                }
                guard.lastX = bot.getX(); guard.lastZ = bot.getZ(); guard.hasLastPos = true;
                continue;
            }
            guard.holdPos = null;

            if ("WEDGE".equals(squad.formation) || "SHIELDWALL".equals(squad.formation)) {
                Vec3d slot = computeCustomFormationSlot(
                    owner, squad.formation, nonCommanderIdx, Math.max(1, nonCommanders.size()), ownerProfile.spacing);
                nonCommanderIdx++;
                double dist = Math.hypot(slot.x - bot.getX(), slot.z - bot.getZ());
                if (dist > 0.7 && dist <= 64.0) {
                    double desired = dist > 3.5 ? 0.26 : 0.20;
                    double budget = Math.max(0.05, desired - movedThisTick);
                    walkBotToward(bot, slot, budget);
                }
                guard.lastX = bot.getX(); guard.lastZ = bot.getZ(); guard.hasLastPos = true;
                continue;
            }

            // If VexBot's catch-up teleport was blocked at long distance, keep the guard marching back on foot.
            double ownerHoriz = Math.hypot(owner.getX() - bot.getX(), owner.getZ() - bot.getZ());
            if (ownerHoriz > 18.0 && ownerHoriz <= 112.0 && movedThisTick < 0.05) {
                walkBotToward(bot, owner.getEntityPos(), 0.25);
            }
            guard.lastX = bot.getX(); guard.lastZ = bot.getZ(); guard.hasLastPos = true;
        }
    }

    private static Vec3d computeCommanderSidePos(ServerPlayerEntity owner, OwnerProfile ownerProfile) {
        ServerWorld world = owner.getEntityWorld();
        double rad = Math.toRadians(owner.getYaw());
        double sign = ownerProfile.commanderLeft ? -1.0 : 1.0;
        double offset = Math.max(1.6, Math.min(2.5, ownerProfile.spacing * 0.8));
        for (double side : new double[]{ sign, -sign }) {
            double rx = -Math.cos(rad) * side * offset;
            double rz = -Math.sin(rad) * side * offset;
            Vec3d candidate = new Vec3d(owner.getX() + rx, owner.getY(), owner.getZ() + rz);
            BlockPos bp = BlockPos.ofFloored(candidate);
            if (world.isChunkLoaded(bp) && isWalkable(world, bp)) return candidate;
        }
        return owner.getEntityPos();
    }

    private static Vec3d computeCustomFormationSlot(
            ServerPlayerEntity owner, String formation, int index, int total, double spacing) {
        double rad = Math.toRadians(owner.getYaw());
        double fwdX = -Math.sin(rad);
        double fwdZ = Math.cos(rad);
        double rightX = -Math.cos(rad);
        double rightZ = -Math.sin(rad);
        if ("SHIELDWALL".equals(formation)) {
            double centered = index - (total - 1) / 2.0;
            double forward = 2.6;
            double lateral = centered * (spacing * 0.65);
            return new Vec3d(
                owner.getX() + fwdX * forward + rightX * lateral,
                owner.getY(),
                owner.getZ() + fwdZ * forward + rightZ * lateral);
        }
        int row = (index / 2) + 1;
        double side = (index % 2 == 0) ? 1.0 : -1.0;
        double back = -row * (spacing * 0.9);
        double lateral = row * (spacing * 0.85) * side;
        return new Vec3d(
            owner.getX() + fwdX * back + rightX * lateral,
            owner.getY(),
            owner.getZ() + fwdZ * back + rightZ * lateral);
    }

    private static boolean isWalkable(ServerWorld world, BlockPos pos) {
        BlockState feet = world.getBlockState(pos);
        BlockState head = world.getBlockState(pos.up());
        return (feet.isAir() || feet.isReplaceable()) && (head.isAir() || head.isReplaceable())
            && !feet.isOf(Blocks.LAVA);
    }

    static void walkBotToward(ServerPlayerEntity bot, Vec3d goal, double speed) {
        double dx = goal.x - bot.getX();
        double dz = goal.z - bot.getZ();
        double horiz = Math.hypot(dx, dz);
        if (horiz < 0.05) return;
        double step = Math.min(speed, horiz);
        float desiredYaw = (float) (MathHelper.atan2(dz, dx) * (180.0 / Math.PI)) - 90.0f;
        bot.setYaw(desiredYaw);
        bot.setHeadYaw(desiredYaw);
        bot.setSprinting(step >= 0.25);
        bot.move(MovementType.SELF, new Vec3d((dx / horiz) * step, 0.0, (dz / horiz) * step));
        if (bot.horizontalCollision && bot.isOnGround()) {
            bot.jump();
        }
    }

    private static void refreshOrdersAfterTransit(MinecraftServer server, ServerPlayerEntity owner, Guard guard) {
        applyFollow(guard, owner);
        if (guard.squad.target != null && now < guard.squad.targetUntil) {
            ServerPlayerEntity targetPlayer = server.getPlayerManager().getPlayer(guard.squad.target);
            if (validTarget(server, guard.squad, owner, targetPlayer)) {
                VexBotAdapter.attack(guard.name, targetPlayer.getGameProfile().name());
            }
        }
    }

    private static void initialize(MinecraftServer server, Guard guard, ServerPlayerEntity bot) {
        OwnerProfile ownerProfile = profile(guard.squad.owner);
        NullEquipment.equip(bot, guard.rank, ownerProfile.weapon, ownerProfile.trim);
        var scoreboard = server.getScoreboard();
        var team = scoreboard.getTeam("null");
        if (team == null) team = scoreboard.addTeam("null");
        team.setFriendlyFireAllowed(false);
        scoreboard.addScoreHolderToTeam(guard.name, team);
        ServerPlayerEntity owner = server.getPlayerManager().getPlayer(guard.squad.owner);
        if (owner != null) {
            applyFollow(guard, owner);
            ServerPlayerEntity target = guard.squad.target == null
                ? null : server.getPlayerManager().getPlayer(guard.squad.target);
            if (now < guard.squad.targetUntil && validTarget(server, guard.squad, owner, target)) {
                VexBotAdapter.attack(guard.name, target.getGameProfile().name());
            }
            LOG.info("Guard {} ready for {} ({})", guard.name, owner.getGameProfile().name(), guard.rank);
        }
    }

    private static boolean spawn(MinecraftServer server, ServerPlayerEntity owner, Squad squad) {
        ServerWorld world = owner.getEntityWorld();
        BlockPos base = owner.getBlockPos();
        for (int i = 0; i < 12; i++) {
            int x = server.getOverworld().getRandom().nextInt(9) - 4;
            int z = server.getOverworld().getRandom().nextInt(9) - 4;
            if (Math.abs(x) < 2 && Math.abs(z) < 2) continue;
            BlockPos pos = base.add(x, 0, z);
            if (!world.isChunkLoaded(pos) || !world.getBlockState(pos).isAir()
                    || !world.getBlockState(pos.up()).isAir()
                    || !world.getBlockState(pos.down()).isSolidBlock(world, pos.down())) {
                continue;
            }
            NullEquipment.Rank rank = squad.recruited == 0 ? NullEquipment.Rank.COMMANDER
                : squad.recruited == 1 ? NullEquipment.Rank.GENERAL : NullEquipment.Rank.SOLDIER;
            String name = null;
            for (int attempt = 0; attempt < 16; attempt++) {
                String candidate = GuardNames.candidate(rank, attempt);
                if (!guards.containsKey(candidate) && !journal.reserved(candidate)
                        && server.getPlayerManager().getPlayer(candidate) == null
                        && !VexBotAdapter.isBot(server, candidate)) {
                    name = candidate;
                    break;
                }
            }
            if (name == null) continue;
            Guard guard = new Guard(name, squad, rank);
            if (!journal.reserve(name)) return false;
            squad.members.put(name, guard); guards.put(name, guard);
            if (!VexBotAdapter.spawnBot(
                    server, name, Vec3d.ofBottomCenter(pos), owner.getYaw(),
                    world.getRegistryKey().getValue().toString())) {
                forget(server, guard);
                return false;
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

    static ServerPlayerEntity deploymentBot(
            MinecraftServer server, UUID ownerId, DeploymentGuard requested, ServerWorld world) {
        Squad squad = squads.get(ownerId);
        ServerPlayerEntity owner = server.getPlayerManager().getPlayer(ownerId);
        if (squad == null || squad.retiring || owner == null || !owner.isAlive()
                || owner.isSpectator() || owner.getEntityWorld() != world) {
            return null;
        }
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
        ItemStack stack = PotionContentsComponent.createStack(
            Items.SPLASH_POTION, turtle ? Potions.TURTLE_MASTER : Potions.STRONG_HEALING);
        SplashPotionEntity potion = new SplashPotionEntity(owner.getEntityWorld(), nearest, stack);
        Vec3d delta = owner.getEntityPos().add(0, 0.9, 0).subtract(nearest.getEyePos());
        double horizontal = Math.sqrt(delta.x * delta.x + delta.z * delta.z);
        potion.setVelocity(delta.x, delta.y + horizontal * 0.18, delta.z, 0.7f, 0.0f);
        if (owner.getEntityWorld().spawnEntity(potion)) {
            if (turtle) squad.nextTurtle = now + 20 * 20;
            else squad.nextHeal = now + 20 * 5;
            LOG.info("Guard {} threw {} for {}",
                guardName(nearest), turtle ? "turtle master" : "healing", owner.getGameProfile().name());
        }
    }

    private static String guardName(ServerPlayerEntity bot) { return bot.getGameProfile().name(); }

    public static String formationInfo(ServerPlayerEntity owner) {
        Squad squad = squads.get(owner.getUuid());
        OwnerProfile p = profile(owner.getUuid());
        if (squad == null || squad.retiring) {
            return "No active NULL squad (default spacing: " + p.spacingLabel
                + ", commander side: " + (p.commanderLeft ? "left" : "right") + ").";
        }
        String current = squad.formation == null ? "default" : squad.formation.toLowerCase(Locale.ROOT);
        return "NULL squad formation: " + current + " (spacing: " + p.spacingLabel
            + ", commander escort: " + (p.commanderLeft ? "left" : "right")
            + (squad.target != null ? ", currently in combat" : ", active") + ").";
    }

    public static String formation(ServerPlayerEntity owner, String value) {
        Squad squad = squads.get(owner.getUuid());
        if (squad == null || squad.retiring) return "No active NULL squad.";
        if (!FORMATIONS.contains(value)) return "Unknown formation.";
        squad.formation = value;
        MinecraftServer server = owner.getEntityWorld().getServer();
        for (Guard guard : squad.members.values()) {
            ServerPlayerEntity bot = verified(server, guard);
            if ("HOLD".equals(value) && bot != null) guard.holdPos = bot.getEntityPos();
            else guard.holdPos = null;
            if (squad.target == null && bot != null && !guard.dead) {
                applyFollow(guard, owner);
            }
        }
        return "NULL squad formation: " + value.toLowerCase(Locale.ROOT) + ".";
    }

    public static String formationSpacing(ServerPlayerEntity owner, String mode) {
        OwnerProfile p = profile(owner.getUuid());
        switch (mode) {
            case "tight" -> { p.spacing = 1.6; p.spacingLabel = "tight"; }
            case "normal" -> { p.spacing = 2.4; p.spacingLabel = "normal"; }
            case "wide" -> { p.spacing = 3.8; p.spacingLabel = "wide"; }
            default -> { return "Unknown spacing; use tight, normal, or wide."; }
        }
        return "NULL formation spacing set to " + p.spacingLabel + " (" + p.spacing + "m).";
    }

    public static String stance(ServerPlayerEntity owner, Stance newStance) {
        OwnerProfile p = profile(owner.getUuid());
        p.stance = newStance;
        Squad squad = squads.get(owner.getUuid());
        if (squad != null && !squad.retiring) {
            MinecraftServer server = owner.getEntityWorld().getServer();
            for (Guard g : squad.members.values()) {
                ServerPlayerEntity bot = verified(server, g);
                if (newStance == Stance.HOLD && bot != null) g.holdPos = bot.getEntityPos();
                else if (newStance != Stance.HOLD) g.holdPos = null;
            }
            if (newStance == Stance.PASSIVE) {
                resumeFollowing(server, squad, owner);
            }
        }
        return "NULL squad stance set to " + newStance.name().toLowerCase(Locale.ROOT) + ".";
    }

    public static String addAlly(ServerPlayerEntity owner, String name) {
        if (name == null || !name.matches("[A-Za-z0-9_]{1,16}")) return "Invalid player name.";
        if (name.equalsIgnoreCase(owner.getGameProfile().name())) return "You are already the squad owner.";
        OwnerProfile p = profile(owner.getUuid());
        if (p.allies.size() >= 64) return "Ally list is full (max 64).";
        p.allies.add(name.toLowerCase(Locale.ROOT));
        Squad squad = squads.get(owner.getUuid());
        if (squad != null && squad.target != null) {
            MinecraftServer server = owner.getEntityWorld().getServer();
            ServerPlayerEntity currentTarget = server.getPlayerManager().getPlayer(squad.target);
            if (currentTarget != null && currentTarget.getGameProfile().name().equalsIgnoreCase(name)) {
                resumeFollowing(server, squad, owner);
            }
        }
        return "Added " + name + " to your NULL squad allies.";
    }

    public static String removeAlly(ServerPlayerEntity owner, String name) {
        OwnerProfile p = profile(owner.getUuid());
        boolean removed = p.allies.remove(name.toLowerCase(Locale.ROOT));
        return removed ? "Removed " + name + " from your NULL squad allies." : name + " was not on your ally list.";
    }

    public static String listAllies(ServerPlayerEntity owner) {
        OwnerProfile p = profile(owner.getUuid());
        var team = owner.getScoreboardTeam();
        String teamInfo = team == null ? "none" : team.getName();
        return "NULL allies (scoreboard team: " + teamInfo + "): "
            + (p.allies.isEmpty() ? "none" : String.join(", ", p.allies)) + ".";
    }

    public static String clearAllies(ServerPlayerEntity owner) {
        OwnerProfile p = profile(owner.getUuid());
        int count = p.allies.size();
        p.allies.clear();
        return "Cleared " + count + " custom NULL squad allies.";
    }

    public static String focus(ServerPlayerEntity owner, String targetName) {
        Squad squad = squads.get(owner.getUuid());
        if (squad == null || squad.retiring) return "No active NULL squad.";
        MinecraftServer server = owner.getEntityWorld().getServer();
        ServerPlayerEntity targetPlayer = server.getPlayerManager().getPlayer(targetName);
        if (targetPlayer == null || !targetPlayer.isAlive() || targetPlayer.isSpectator()) {
            return "Target player is not available.";
        }
        if (isAlly(server, owner, profile(owner.getUuid()), targetPlayer)) {
            return "Cannot focus an ally, NULL guard, or yourself.";
        }
        if (!validTarget(server, squad, owner, targetPlayer)) {
            return "Target is out of engagement range.";
        }
        squad.ceasefireUntil = 0;
        target(squad, targetPlayer);
        squad.targetUntil = now + 20 * 20;
        return "NULL squad focusing " + targetPlayer.getGameProfile().name() + ".";
    }

    public static String rally(ServerPlayerEntity owner) {
        Squad squad = squads.get(owner.getUuid());
        if (squad == null || squad.retiring) return "No active NULL squad.";
        OwnerProfile p = profile(owner.getUuid());
        if (p.stance == Stance.HOLD) p.stance = Stance.ESCORT;
        if ("HOLD".equals(squad.formation)) squad.formation = "LINE";
        MinecraftServer server = owner.getEntityWorld().getServer();
        for (Guard g : squad.members.values()) g.holdPos = null;
        resumeFollowing(server, squad, owner);
        List<ServerPlayerEntity> distant = distantOrCrossWorldGuards(owner, 18.0);
        int portalled = 0;
        if (!distant.isEmpty()) {
            portalled = PortalClusterManager.onOwnerAttacked(owner, distant, now);
            for (Guard g : squad.members.values()) {
                if (!g.dead && verified(server, g) != null) applyFollow(g, owner);
            }
        }
        owner.getEntityWorld().playSound(
            null, owner.getBlockPos(), SoundEvents.ENTITY_RAVAGER_ROAR, SoundCategory.PLAYERS, 0.8f, 0.85f);
        return "NULL squad rallied to your side"
            + (portalled > 0 ? " (" + portalled + " reinforced via portal cluster)." : ".");
    }

    public static boolean useHorn(ServerPlayerEntity owner) {
        if (owner.isSpectator() || !owner.isAlive()) return false;
        OwnerProfile p = profile(owner.getUuid());
        if (now < p.hornCooldownUntil) {
            owner.sendMessage(Text.literal("Horn of NULL is cooling down."), true);
            return false;
        }
        p.hornCooldownUntil = now + 60;
        Squad squad = squads.get(owner.getUuid());
        if (squad == null || squad.retiring) {
            owner.sendMessage(Text.literal("No active NULL squad."), true);
            return false;
        }
        if (!owner.isSneaking()) {
            ServerPlayerEntity aimed = findAimedEnemy(owner, p, 64.0);
            if (aimed != null) {
                String msg = focus(owner, aimed.getGameProfile().name());
                owner.getEntityWorld().playSound(
                    null, owner.getBlockPos(), SoundEvents.ENTITY_RAVAGER_ROAR, SoundCategory.PLAYERS, 0.9f, 1.15f);
                owner.sendMessage(Text.literal(msg), true);
                return true;
            }
        }
        owner.sendMessage(Text.literal(rally(owner)), true);
        return true;
    }

    private static ServerPlayerEntity findAimedEnemy(
            ServerPlayerEntity owner, OwnerProfile ownerProfile, double maxDist) {
        MinecraftServer server = owner.getEntityWorld().getServer();
        Vec3d eye = owner.getEyePos();
        Vec3d look = owner.getRotationVec(1.0f).normalize();
        ServerPlayerEntity best = null;
        double bestDist = maxDist;
        for (ServerPlayerEntity candidate : owner.getEntityWorld().getPlayers()) {
            if (!candidate.isAlive() || candidate.isSpectator() || candidate.isCreative()) continue;
            if (isAlly(server, owner, ownerProfile, candidate)) continue;
            Vec3d toTarget = candidate.getEyePos().subtract(eye);
            double proj = toTarget.dotProduct(look);
            if (proj < 1.0 || proj > bestDist) continue;
            Vec3d perp = toTarget.subtract(look.multiply(proj));
            if (perp.lengthSquared() <= 2.25 && owner.canSee(candidate)) {
                bestDist = proj;
                best = candidate;
            }
        }
        return best;
    }

    public static String setCustomWeapon(ServerPlayerEntity owner, NullEquipment.WeaponStyle weapon) {
        OwnerProfile p = profile(owner.getUuid());
        p.weapon = weapon;
        Squad squad = squads.get(owner.getUuid());
        int updated = 0;
        if (squad != null && !squad.retiring) {
            MinecraftServer server = owner.getEntityWorld().getServer();
            for (Guard g : squad.members.values()) {
                ServerPlayerEntity bot = verified(server, g);
                if (!g.dead && bot != null) {
                    NullEquipment.equipWeapon(bot, weapon);
                    updated++;
                }
            }
        }
        return "NULL custom weapon set to " + weapon.name().toLowerCase(Locale.ROOT)
            + " (" + updated + " active guard(s) updated).";
    }

    public static String setCustomTrim(ServerPlayerEntity owner, NullEquipment.TrimStyle trim) {
        OwnerProfile p = profile(owner.getUuid());
        p.trim = trim;
        Squad squad = squads.get(owner.getUuid());
        int updated = 0;
        if (squad != null && !squad.retiring) {
            MinecraftServer server = owner.getEntityWorld().getServer();
            for (Guard g : squad.members.values()) {
                ServerPlayerEntity bot = verified(server, g);
                if (!g.dead && bot != null) {
                    NullEquipment.equip(bot, g.rank, p.weapon, p.trim);
                    updated++;
                }
            }
        }
        return "NULL custom trim set to " + trim.name().toLowerCase(Locale.ROOT)
            + " (" + updated + " active guard(s) updated).";
    }

    public static String setCommanderSide(ServerPlayerEntity owner, boolean left) {
        OwnerProfile p = profile(owner.getUuid());
        p.commanderLeft = left;
        return "NULL commander escort side set to " + (left ? "left" : "right") + ".";
    }

    public static String customStatus(ServerPlayerEntity owner) {
        OwnerProfile p = profile(owner.getUuid());
        Squad squad = squads.get(owner.getUuid());
        String form = squad == null || squad.formation == null ? "default" : squad.formation.toLowerCase(Locale.ROOT);
        return "NULL custom profile: weapon=" + p.weapon.name().toLowerCase(Locale.ROOT)
            + ", trim=" + p.trim.name().toLowerCase(Locale.ROOT)
            + ", commander=" + (p.commanderLeft ? "left" : "right")
            + ", stance=" + p.stance.name().toLowerCase(Locale.ROOT)
            + ", formation=" + form + " (" + p.spacingLabel + ")"
            + ", allies=" + p.allies.size()
            + ", auto-portals=" + (PortalClusterManager.isAutoEnabled(owner.getUuid()) ? "on" : "off") + ".";
    }

    public static String ceasefire(ServerPlayerEntity owner) {
        Squad squad = squads.get(owner.getUuid());
        if (squad == null || squad.retiring) return "No active NULL squad.";
        MinecraftServer server = owner.getEntityWorld().getServer();
        squad.ceasefireUntil = now + 20 * 10;
        resumeFollowing(server, squad, owner);
        return "NULL squad stopped its current attack and is following you (10s truce).";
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
            entries.add(guard.name + " (" + guard.rank.name().toLowerCase(Locale.ROOT)
                + (guard.dead ? ", lost" : guard.uuid == null ? ", pending" : "") + ")");
        }
        return "Your NULL roster " + page + "/" + pages + ": "
            + (entries.isEmpty() ? "empty" : String.join(", ", entries)) + ".";
    }

    public static long currentTick() { return now; }
    public static int count() { return guards.size(); }

    public static String describe(ServerPlayerEntity player) {
        Squad squad = squads.get(player.getUuid());
        if (squad == null) return "No active NULL squad.";
        OwnerProfile p = profile(player.getUuid());
        return "Your NULL squad: " + squad.members.size() + " active/pending, " + squad.losses
            + " lost this activation, stance " + p.stance.name().toLowerCase(Locale.ROOT)
            + (squad.retiring ? ", retiring." : ".");
    }

    public static void stop(MinecraftServer server) {
        for (Guard guard : new ArrayList<>(guards.values())) {
            if (verified(server, guard) != null && VexBotAdapter.despawnBot(server, guard.name)) {
                forget(server, guard);
            }
        }
        guards.clear(); squads.clear(); profiles.clear(); poppedOwners.clear();
        voidRemovalInProgress = null; voidLeaveObserved = false; authorizedTeleportDepth = 0;
        now = 0; journal = null;
        PortalClusterManager.stop();
    }
}
