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
import java.util.concurrent.ConcurrentHashMap;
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
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.projectile.thrown.EnderPearlEntity;
import net.minecraft.entity.projectile.thrown.SplashPotionEntity;
import net.minecraft.item.Instrument;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.potion.Potions;
import net.minecraft.registry.entry.RegistryEntry;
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
        "NONE", "RANKS", "LINE", "COLUMN", "CIRCLE", "WEDGE", "SHIELDWALL", "HOLD");

    public enum Stance { ESCORT, AGGRESSIVE, PASSIVE, HOLD }

    private static final class OwnerProfile {
        Stance stance = Stance.ESCORT;
        NullEquipment.WeaponStyle weapon = NullEquipment.WeaponStyle.SWORD;
        NullEquipment.TrimStyle trim = NullEquipment.TrimStyle.DEFAULT;
        boolean commanderLeft = false; // Default false = Commander always walks on your right.
        double spacing = 2.4;
        String spacingLabel = "normal";
        final Set<String> allies = new LinkedHashSet<>();
        long hornCooldownUntil = 0;
    }

    private static final Map<UUID, Squad> squads = new LinkedHashMap<>();
    private static final Map<String, Guard> guards = new ConcurrentHashMap<>();
    private static final Map<UUID, OwnerProfile> profiles = new HashMap<>();
    // A spare marked totem must not immediately recreate a squad after its totem pops.
    private static final Set<UUID> poppedOwners = new HashSet<>();
    private static String voidRemovalInProgress;
    private static boolean voidLeaveObserved;
    private static final ThreadLocal<Integer> authorizedTeleportDepth = ThreadLocal.withInitial(() -> 0);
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
        String formation; // null uses neat forward-facing rear ranks.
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
        float desiredYaw;
        boolean hasDesiredYaw;
        long nextTeleportBlockLog;
        long nextCombatBuff, nextSelfHeal, nextFireRes;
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

    public static void beginAuthorizedTeleport() {
        authorizedTeleportDepth.set(authorizedTeleportDepth.get() + 1);
    }

    public static void endAuthorizedTeleport() {
        int depth = authorizedTeleportDepth.get();
        if (depth > 0) authorizedTeleportDepth.set(depth - 1);
    }

    public static <T> T supplyAuthorizedTeleport(Supplier<T> action) {
        beginAuthorizedTeleport();
        try { return action.get(); }
        finally { endAuthorizedTeleport(); }
    }

    public static void runAuthorizedTeleport(Runnable action) {
        beginAuthorizedTeleport();
        try { action.run(); }
        finally { endAuthorizedTeleport(); }
    }

    /** Suppress VexBot's constant look-at-owner gaze whenever a NULL guard is marching out of combat. */
    public static boolean shouldSuppressFollowGaze(ServerPlayerEntity player) {
        if (guards.isEmpty() || player == null) return false;
        Guard guard = resolveAnyGuard(player);
        if (guard == null || guard.dead || guard.squad.retiring) return false;
        return !(guard.squad.target != null && now < guard.squad.targetUntil);
    }

    /** Treat all NULL guards, their squad owner, and squad allies as protected teammates (prevents sweep hits). */
    public static boolean areProtectedTeammates(Entity a, Entity b) {
        if (guards.isEmpty() || a == null || b == null || a == b) return false;
        Guard ga = resolveAnyGuard(a);
        Guard gb = resolveAnyGuard(b);
        if (ga != null && gb != null) return true;
        if (ga != null) return isProtectedByGuard(ga, b);
        if (gb != null) return isProtectedByGuard(gb, a);
        return false;
    }

    private static boolean isProtectedByGuard(Guard guard, Entity other) {
        if (guard.squad.owner.equals(other.getUuid())) return true;
        if (other instanceof ServerPlayerEntity otherPlayer && otherPlayer.getEntityWorld() != null) {
            MinecraftServer server = otherPlayer.getEntityWorld().getServer();
            ServerPlayerEntity owner = server.getPlayerManager().getPlayer(guard.squad.owner);
            if (owner != null && isAlly(server, owner, profile(guard.squad.owner), otherPlayer)) return true;
        }
        return false;
    }

    /** Cancel any melee attack by a NULL guard against fellow guards, its owner, allies, or non-targets. */
    public static boolean shouldBlockAttack(ServerPlayerEntity attacker, Entity target) {
        if (guards.isEmpty() || attacker == null || target == null) return false;
        Guard guard = resolveAnyGuard(attacker);
        if (guard == null) return false;
        if (resolveAnyGuard(target) != null || isProtectedByGuard(guard, target)) {
            repairGuardOrders(attacker, guard);
            return true;
        }
        if (guard.squad.target == null || now >= guard.squad.targetUntil
                || !target.getUuid().equals(guard.squad.target)) {
            repairGuardOrders(attacker, guard);
            return true;
        }
        return false;
    }

    /** Suppress phantom/friendly sword swings when a guard is out of combat or VexBot targeted a friendly. */
    public static boolean shouldSuppressFriendlySwing(ServerPlayerEntity attacker) {
        if (guards.isEmpty() || attacker == null) return false;
        Guard guard = resolveAnyGuard(attacker);
        if (guard == null || guard.dead || guard.squad.retiring) return false;
        String vexTarget = VexBotAdapter.attackTarget(guard.name);
        if (guard.squad.target == null || now >= guard.squad.targetUntil) {
            if (!"none".equals(vexTarget)) repairGuardOrders(attacker, guard);
            return true;
        }
        if (guards.containsKey(vexTarget)) {
            repairGuardOrders(attacker, guard);
            return true;
        }
        MinecraftServer server = attacker.getEntityWorld().getServer();
        ServerPlayerEntity owner = server.getPlayerManager().getPlayer(guard.squad.owner);
        if (owner != null && owner.getGameProfile().name().equalsIgnoreCase(vexTarget)) {
            repairGuardOrders(attacker, guard);
            return true;
        }
        return false;
    }

    private static void repairGuardOrders(ServerPlayerEntity bot, Guard guard) {
        if (bot.getAttacker() != null
                && (resolveAnyGuard(bot.getAttacker()) != null || isProtectedByGuard(guard, bot.getAttacker()))) {
            bot.setAttacker(null);
        }
        MinecraftServer server = bot.getEntityWorld().getServer();
        ServerPlayerEntity owner = server.getPlayerManager().getPlayer(guard.squad.owner);
        if (guard.squad.target != null && now < guard.squad.targetUntil) {
            ServerPlayerEntity target = server.getPlayerManager().getPlayer(guard.squad.target);
            if (validTarget(server, guard.squad, owner, target)) {
                VexBotAdapter.attack(guard.name, target.getGameProfile().name());
                return;
            }
        }
        if (owner != null) {
            applyFollow(guard, owner);
        }
    }

    /** Align non-combat guard yaw/headYaw/bodyYaw right before EntityTrackerEntry sends rotation packets. */
    public static void onBotEntityTickTail(ServerPlayerEntity player) {
        if (guards.isEmpty() || player == null) return;
        Guard guard = resolveAnyGuard(player);
        if (guard == null || guard.dead || guard.squad.retiring) return;
        if (player.getAttacker() != null
                && (resolveAnyGuard(player.getAttacker()) != null || isProtectedByGuard(guard, player.getAttacker()))) {
            player.setAttacker(null);
        }
        if (guard.squad.target != null && now < guard.squad.targetUntil) return;
        if (!guard.hasDesiredYaw) return;
        float nextYaw = stepAngle(player.getYaw(), guard.desiredYaw, 38.0f);
        player.setYaw(nextYaw);
        player.setHeadYaw(nextYaw);
        player.setBodyYaw(nextYaw);
        player.setPitch(0.0f);
    }

    private static float stepAngle(float current, float target, float maxDelta) {
        float diff = MathHelper.wrapDegrees(target - current);
        if (diff > maxDelta) diff = maxDelta;
        if (diff < -maxDelta) diff = -maxDelta;
        return current + diff;
    }

    /** Block VexBot's random catch-up teleports while allowing pearls, portals, and operator /tp. */
    public static boolean shouldBlockTeleport(
            ServerPlayerEntity player, ServerWorld destWorld, double destX, double destY, double destZ) {
        if (guards.isEmpty() || authorizedTeleportDepth.get() > 0 || player == null || player.age < 1
                || player.getGameProfile() == null) {
            return false;
        }
        Guard guard = owned(player);
        if (guard == null || guard.dead || guard.squad.retiring) return false;
        boolean crossWorld = destWorld != null && destWorld != player.getEntityWorld();
        if (!crossWorld && player.squaredDistanceTo(destX, destY, destZ) <= 16.0) return false;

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

    private static void unspendTotem(ItemStack stack) {
        NbtCompound nbt = stack.getOrDefault(DataComponentTypes.CUSTOM_DATA, NbtComponent.DEFAULT).copyNbt();
        nbt.remove("null_arena_totem_used");
        nbt.remove("null_arena_totem_id");
        stack.set(DataComponentTypes.CUSTOM_DATA, NbtComponent.of(nbt));
        stack.remove(DataComponentTypes.LORE);
    }

    /** Recharge spent Totems of NULL in the player's hands/inventory and clear any post-pop lock. */
    public static String resetTotems(ServerPlayerEntity player) {
        poppedOwners.remove(player.getUuid());
        int recharged = 0;
        int alreadyReady = 0;
        ItemStack offhand = player.getOffHandStack();
        if (isNullTotem(offhand)) {
            if (isSpentNullTotem(offhand)) { unspendTotem(offhand); recharged++; }
            else alreadyReady++;
        }
        for (int i = 0; i < 36; i++) {
            ItemStack slot = player.getInventory().getStack(i);
            if (isNullTotem(slot)) {
                if (isSpentNullTotem(slot)) { unspendTotem(slot); recharged++; }
                else alreadyReady++;
            }
        }
        if (recharged > 0) {
            return "Recharged " + recharged + " Totem(s) of Null; ready to summon a fresh squad.";
        }
        if (alreadyReady > 0) {
            return "Your Totem of Null is already charged (post-pop lock cleared).";
        }
        return "Cleared post-pop lock; run /null totem to receive a fresh Totem of Null.";
    }

    public static String dismissSquad(ServerPlayerEntity owner) {
        Squad squad = squads.get(owner.getUuid());
        if (squad == null || squad.retiring) return "No active NULL squad.";
        int active = squad.members.size();
        retire(squad);
        return "Dismissing your active NULL squad (" + active + " guard(s)).";
    }

    private static Guard owned(Entity entity) {
        if (!(entity instanceof ServerPlayerEntity player) || player.getGameProfile() == null) return null;
        Guard guard = guards.get(player.getGameProfile().name());
        return guard != null && guard.uuid != null && guard.uuid.equals(player.getUuid()) ? guard : null;
    }

    private static Guard resolveAnyGuard(Entity entity) {
        if (!(entity instanceof ServerPlayerEntity player) || player.getGameProfile() == null) return null;
        Guard guard = guards.get(player.getGameProfile().name());
        if (guard == null) return null;
        if (guard.uuid != null) return guard.uuid.equals(player.getUuid()) ? guard : null;
        return player.getEntityWorld() != null
            && VexBotAdapter.isBot(player.getEntityWorld().getServer(), guard.name) ? guard : null;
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
        ServerWorld world = owner.getEntityWorld();
        world.playSound(
            null, owner.getX(), owner.getY(), owner.getZ(),
            SoundEvents.ENTITY_WITHER_DEATH, SoundCategory.PLAYERS, 1.5f, 0.95f);
        world.spawnParticles(
            ParticleTypes.SOUL_FIRE_FLAME,
            owner.getX(), owner.getY() + 1.0, owner.getZ(),
            42, 0.85, 0.95, 0.85, 0.06);
        Squad squad = squads.get(owner.getUuid());
        poppedOwners.add(owner.getUuid());
        if (squad != null) {
            squad.voidRetirement = true;
            retire(squad);
            LOG.info("Totem popped for {} (wither death sound); retiring their guards", owner.getGameProfile().name());
        } else {
            LOG.info("Totem popped for {} (wither death sound)", owner.getGameProfile().name());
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
        Guard guard = resolveAnyGuard(attacker);
        if (guard != null) {
            if (resolveAnyGuard(victim) != null || isProtectedByGuard(guard, victim)) {
                if (attacker instanceof ServerPlayerEntity bot) repairGuardOrders(bot, guard);
                return false;
            }
            if (guard.uuid == null) return false;
            // VexBot can auto-target; a guard may damage only its squad's explicitly chosen target.
            if (!victim.getUuid().equals(guard.squad.target) || now >= guard.squad.targetUntil) {
                if (attacker instanceof ServerPlayerEntity bot) repairGuardOrders(bot, guard);
                return false;
            }
            return true;
        }
        Guard attackedGuard = resolveAnyGuard(victim);
        if (amount > 0 && attackedGuard != null && attacker instanceof ServerPlayerEntity player) {
            MinecraftServer server = player.getEntityWorld().getServer();
            ServerPlayerEntity owner = server.getPlayerManager().getPlayer(attackedGuard.squad.owner);
            if (owner == null || !isAlly(server, owner, profile(attackedGuard.squad.owner), player)) {
                attackedGuard.squad.ceasefireUntil = 0;
                target(attackedGuard.squad, player);
            }
        } else if (amount > 0 && victim instanceof ServerPlayerEntity ownerPlayer && resolveAnyGuard(ownerPlayer) == null) {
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
            case "NONE", "HOLD", "RANKS" -> "NONE";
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
                            bot.getEntityWorld().spawnParticles(
                                ParticleTypes.LARGE_SMOKE,
                                bot.getX(), bot.getY() + 1.0, bot.getZ(),
                                20, 0.35, 0.7, 0.35, 0.04);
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

    private static void policeVexBotTarget(
            ServerPlayerEntity owner, Guard guard, ServerPlayerEntity bot,
            boolean inCombat, ServerPlayerEntity activeTarget) {
        if (bot.getAttacker() != null
                && (resolveAnyGuard(bot.getAttacker()) != null || isProtectedByGuard(guard, bot.getAttacker()))) {
            bot.setAttacker(null);
        }
        String vexTarget = VexBotAdapter.attackTarget(guard.name);
        if (!inCombat || activeTarget == null || bot.getEntityWorld() != activeTarget.getEntityWorld()) {
            if (!"none".equals(vexTarget)) {
                applyFollow(guard, owner);
            }
            return;
        }
        String expectedName = activeTarget.getGameProfile().name();
        if (!expectedName.equalsIgnoreCase(vexTarget)) {
            VexBotAdapter.attack(guard.name, expectedName);
        }
    }

    private static void tickGuardPotions(ServerPlayerEntity bot, Guard guard, boolean inCombat) {
        if ((bot.isOnFire() || bot.isInLava())
                && !bot.hasStatusEffect(StatusEffects.FIRE_RESISTANCE)
                && now >= guard.nextFireRes) {
            guard.nextFireRes = now + 20 * 45;
            bot.addStatusEffect(new StatusEffectInstance(StatusEffects.FIRE_RESISTANCE, 20 * 60, 0));
            bot.getEntityWorld().playSound(
                null, bot.getBlockPos(), SoundEvents.ENTITY_GENERIC_DRINK.value(), SoundCategory.PLAYERS, 0.7f, 1.0f);
        }
        if (!inCombat) return;
        if (now >= guard.nextCombatBuff) {
            guard.nextCombatBuff = now + 20 * 16;
            if (!bot.hasStatusEffect(StatusEffects.STRENGTH)) {
                bot.addStatusEffect(new StatusEffectInstance(StatusEffects.STRENGTH, 20 * 14, 0));
            }
            if (!bot.hasStatusEffect(StatusEffects.SPEED)) {
                bot.addStatusEffect(new StatusEffectInstance(StatusEffects.SPEED, 20 * 14, 0));
            }
            bot.getEntityWorld().playSound(
                null, bot.getBlockPos(), SoundEvents.ENTITY_GENERIC_DRINK.value(), SoundCategory.PLAYERS, 0.65f, 1.05f);
        }
        if (bot.getHealth() <= bot.getMaxHealth() * 0.5f && now >= guard.nextSelfHeal) {
            guard.nextSelfHeal = now + 20 * 12;
            ItemStack healStack = PotionContentsComponent.createStack(Items.SPLASH_POTION, Potions.STRONG_HEALING);
            SplashPotionEntity splash = new SplashPotionEntity(bot.getEntityWorld(), bot, healStack);
            splash.setVelocity(0.0, -0.35, 0.0, 0.5f, 0.0f);
            bot.getEntityWorld().spawnEntity(splash);
        }
    }

    private static void tickPositioningAndPortals(MinecraftServer server, ServerPlayerEntity owner, Squad squad) {
        OwnerProfile ownerProfile = profile(squad.owner);
        boolean stanceHolding = ownerProfile.stance == Stance.HOLD;
        boolean formationHolding = stanceHolding || "HOLD".equals(squad.formation);
        boolean inCombat = squad.target != null && now < squad.targetUntil;

        int nonCommanderIdx = 0;
        List<Guard> nonCommanders = new ArrayList<>();
        for (Guard g : squad.members.values()) {
            if (!g.dead && g.rank != NullEquipment.Rank.COMMANDER) nonCommanders.add(g);
        }

        ServerPlayerEntity activeTarget = inCombat && squad.target != null
            ? server.getPlayerManager().getPlayer(squad.target) : null;

        for (Guard guard : squad.members.values()) {
            if (guard.dead) continue;
            ServerPlayerEntity bot = verified(server, guard);
            if (bot == null || !bot.isAlive()) continue;

            policeVexBotTarget(owner, guard, bot, inCombat, activeTarget);
            tickGuardPotions(bot, guard, inCombat);

            if (bot.getEntityWorld() != owner.getEntityWorld()) {
                if (PortalClusterManager.tickCrossDimensionGuard(server, owner, bot, guard.name, now)) {
                    refreshOrdersAfterTransit(server, owner, guard);
                }
                guard.lastX = bot.getX(); guard.lastZ = bot.getZ(); guard.hasLastPos = true;
                continue;
            }
            if (inCombat) {
                guard.hasDesiredYaw = false;
                guard.lastX = bot.getX(); guard.lastZ = bot.getZ(); guard.hasLastPos = true;
                continue;
            }

            // Commander ALWAYS walks beside the owner on their right (or chosen side), regardless of formation!
            if (guard.rank == NullEquipment.Rank.COMMANDER && !stanceHolding) {
                Vec3d sidePos = computeCommanderSidePos(owner, ownerProfile);
                stepGuardToSlot(bot, guard, sidePos, owner.getYaw(), owner.isSprinting());
                guard.lastX = bot.getX(); guard.lastZ = bot.getZ(); guard.hasLastPos = true;
                continue;
            }

            if (formationHolding) {
                if (guard.holdPos == null) guard.holdPos = bot.getEntityPos();
                stepGuardToSlot(bot, guard, guard.holdPos, owner.getYaw(), false);
                guard.lastX = bot.getX(); guard.lastZ = bot.getZ(); guard.hasLastPos = true;
                continue;
            }
            guard.holdPos = null;

            // All non-commander guards march neatly in formation behind/around the owner facing forward/outward.
            FormationSlot slot = computeSquadSlot(
                owner, squad.formation, nonCommanderIdx, Math.max(1, nonCommanders.size()), ownerProfile.spacing);
            nonCommanderIdx++;
            stepGuardToSlot(bot, guard, slot.pos(), slot.yaw(), owner.isSprinting());
            guard.lastX = bot.getX(); guard.lastZ = bot.getZ(); guard.hasLastPos = true;
        }
    }

    private record FormationSlot(Vec3d pos, float yaw) { }

    /**
     * Smoothly guides a guard into its exact formation slot at 1x vanilla foot speed while neutralizing
     * VexBot's tendency to crowd the owner or stare backward at the owner's face.
     */
    private static void stepGuardToSlot(
            ServerPlayerEntity bot, Guard guard, Vec3d slotPos, float slotYaw, boolean ownerSprinting) {
        double startX = guard.hasLastPos ? guard.lastX : bot.getX();
        double startZ = guard.hasLastPos ? guard.lastZ : bot.getZ();
        if (Math.hypot(bot.getX() - startX, bot.getZ() - startZ) > 2.5) {
            startX = bot.getX();
            startZ = bot.getZ();
        }
        double dxFromStart = slotPos.x - startX;
        double dzFromStart = slotPos.z - startZ;
        double distFromStart = Math.hypot(dxFromStart, dzFromStart);

        if (distFromStart <= 20.0) {
            ServerWorld world = bot.getEntityWorld();
            BlockPos targetBp = BlockPos.ofFloored(slotPos);
            boolean slotClear = !world.isChunkLoaded(targetBp) || isWalkable(world, targetBp)
                || isWalkable(world, targetBp.up());
            if (slotClear && distFromStart > 0.04) {
                double maxStep = (ownerSprinting || distFromStart > 2.6)
                    ? 0.28 : (distFromStart > 0.85 ? 0.215 : distFromStart * 0.45);
                double step = Math.min(distFromStart, maxStep);
                double idealX = startX + (dxFromStart / distFromStart) * step;
                double idealZ = startZ + (dzFromStart / distFromStart) * step;
                double corrX = idealX - bot.getX();
                double corrZ = idealZ - bot.getZ();
                double corrMag = Math.hypot(corrX, corrZ);
                if (corrMag > 0.48) {
                    corrX = (corrX / corrMag) * 0.48;
                    corrZ = (corrZ / corrMag) * 0.48;
                }
                if (corrMag > 0.015) {
                    bot.setSprinting(step >= 0.25);
                    bot.move(MovementType.SELF, new Vec3d(corrX, 0.0, corrZ));
                    if (bot.horizontalCollision && bot.isOnGround()) {
                        bot.jump();
                    }
                } else {
                    bot.setSprinting(false);
                }
            } else if (distFromStart <= 0.08) {
                bot.setSprinting(false);
            }
            float marchYaw = distFromStart > 1.75 ? yawToward(startX, startZ, slotPos.x, slotPos.z) : slotYaw;
            applyForwardGaze(bot, guard, marchYaw);
            return;
        }

        // Long-distance foot walk-back (>20m): supplement VexBot if blocked or idle, never exceeding 1x sprint.
        double movedThisTick = Math.hypot(bot.getX() - startX, bot.getZ() - startZ);
        if (distFromStart <= 112.0 && movedThisTick < 0.08) {
            walkBotToward(bot, slotPos, 0.26);
        }
        float travelYaw = yawToward(bot.getX(), bot.getZ(), slotPos.x, slotPos.z);
        applyForwardGaze(bot, guard, travelYaw);
    }

    private static void applyForwardGaze(ServerPlayerEntity bot, Guard guard, float yaw) {
        guard.desiredYaw = yaw;
        guard.hasDesiredYaw = true;
        float smooth = stepAngle(bot.getYaw(), yaw, 38.0f);
        bot.setYaw(smooth);
        bot.setHeadYaw(smooth);
        bot.setBodyYaw(smooth);
        bot.setPitch(0.0f);
    }

    private static float yawToward(double fromX, double fromZ, double toX, double toZ) {
        return (float) (MathHelper.atan2(toZ - fromZ, toX - fromX) * (180.0 / Math.PI)) - 90.0f;
    }

    private static Vec3d computeCommanderSidePos(ServerPlayerEntity owner, OwnerProfile ownerProfile) {
        ServerWorld world = owner.getEntityWorld();
        double rad = Math.toRadians(owner.getYaw());
        double fwdX = -Math.sin(rad);
        double fwdZ = Math.cos(rad);
        double rightX = -Math.cos(rad);
        double rightZ = -Math.sin(rad);
        double sign = ownerProfile.commanderLeft ? -1.0 : 1.0;
        double offset = Math.max(1.75, Math.min(2.4, ownerProfile.spacing * 0.82));
        for (double side : new double[]{ sign, -sign }) {
            double cx = owner.getX() + rightX * side * offset - fwdX * 0.15;
            double cz = owner.getZ() + rightZ * side * offset - fwdZ * 0.15;
            Vec3d candidate = new Vec3d(cx, owner.getY(), cz);
            BlockPos bp = BlockPos.ofFloored(candidate);
            if (world.isChunkLoaded(bp) && (isWalkable(world, bp) || isWalkable(world, bp.up()))) {
                return candidate;
            }
        }
        return new Vec3d(owner.getX() - fwdX * 1.8, owner.getY(), owner.getZ() - fwdZ * 1.8);
    }

    private static FormationSlot computeSquadSlot(
            ServerPlayerEntity owner, String formation, int index, int total, double spacing) {
        float ownerYaw = owner.getYaw();
        double rad = Math.toRadians(ownerYaw);
        double fwdX = -Math.sin(rad);
        double fwdZ = Math.cos(rad);
        double rightX = -Math.cos(rad);
        double rightZ = -Math.sin(rad);

        if ("SHIELDWALL".equals(formation)) {
            double centered = index - (total - 1) / 2.0;
            double forward = 2.8;
            double lateral = centered * (spacing * 0.68);
            Vec3d pos = new Vec3d(
                owner.getX() + fwdX * forward + rightX * lateral,
                owner.getY(),
                owner.getZ() + fwdZ * forward + rightZ * lateral);
            return new FormationSlot(pos, ownerYaw);
        }
        if ("LINE".equals(formation)) {
            double centered = index - (total - 1) / 2.0;
            double back = -2.8;
            double lateral = centered * (spacing * 0.85);
            Vec3d pos = new Vec3d(
                owner.getX() + fwdX * back + rightX * lateral,
                owner.getY(),
                owner.getZ() + fwdZ * back + rightZ * lateral);
            return new FormationSlot(pos, ownerYaw);
        }
        if ("COLUMN".equals(formation)) {
            double back = -(2.6 + index * (spacing * 0.85));
            Vec3d pos = new Vec3d(
                owner.getX() + fwdX * back,
                owner.getY(),
                owner.getZ() + fwdZ * back);
            return new FormationSlot(pos, ownerYaw);
        }
        if ("WEDGE".equals(formation)) {
            int row = (index / 2) + 1;
            double side = (index % 2 == 0) ? 1.0 : -1.0;
            double back = -(2.0 + row * (spacing * 0.85));
            double lateral = row * (spacing * 0.85) * side;
            Vec3d pos = new Vec3d(
                owner.getX() + fwdX * back + rightX * lateral,
                owner.getY(),
                owner.getZ() + fwdZ * back + rightZ * lateral);
            return new FormationSlot(pos, ownerYaw);
        }
        if ("CIRCLE".equals(formation)) {
            double radius = Math.max(3.3, spacing * 1.45 + total * 0.1);
            double baseAngle = Math.atan2(fwdZ, fwdX);
            double angle = baseAngle + (2.0 * Math.PI * index) / Math.max(1, total);
            Vec3d pos = new Vec3d(
                owner.getX() + Math.cos(angle) * radius,
                owner.getY(),
                owner.getZ() + Math.sin(angle) * radius);
            float outwardYaw = yawToward(owner.getX(), owner.getZ(), pos.x, pos.z);
            return new FormationSlot(pos, outwardYaw);
        }

        // Default / RANKS / NONE: crisp 3-abreast marching ranks behind the owner, facing forward.
        int cols = 3;
        int row = index / cols;
        int col = index % cols;
        int inThisRow = Math.min(cols, total - row * cols);
        double lateralFactor;
        if (inThisRow == 1) {
            lateralFactor = 0.0;
        } else if (inThisRow == 2) {
            lateralFactor = (col == 0) ? -0.55 : 0.55;
        } else {
            lateralFactor = (col == 0) ? 0.0 : (col == 1 ? -0.95 : 0.95);
        }
        double back = -(2.6 + row * (spacing * 0.95));
        double lateral = lateralFactor * spacing;
        Vec3d pos = new Vec3d(
            owner.getX() + fwdX * back + rightX * lateral,
            owner.getY(),
            owner.getZ() + fwdZ * back + rightZ * lateral);
        return new FormationSlot(pos, ownerYaw);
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
        bot.setBodyYaw(desiredYaw);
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
            guard.desiredYaw = owner.getYaw();
            guard.hasDesiredYaw = true;
            bot.setYaw(owner.getYaw());
            bot.setHeadYaw(owner.getYaw());
            bot.setBodyYaw(owner.getYaw());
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
        ServerPlayerEntity activeTarget = (squad.target != null && now < squad.targetUntil)
            ? server.getPlayerManager().getPlayer(squad.target) : null;
        boolean keepCombat = validTarget(server, squad, owner, activeTarget);
        for (Guard guard : squad.members.values()) {
            ServerPlayerEntity bot = verified(server, guard);
            if ("HOLD".equals(value) && guard.rank != NullEquipment.Rank.COMMANDER && bot != null) {
                guard.holdPos = bot.getEntityPos();
            } else {
                guard.holdPos = null;
            }
            if (bot != null && !guard.dead) {
                applyFollow(guard, owner);
                if (keepCombat) {
                    VexBotAdapter.attack(guard.name, activeTarget.getGameProfile().name());
                }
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
        if ("HOLD".equals(squad.formation)) squad.formation = "RANKS";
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
        return "NULL squad rallied to your side"
            + (portalled > 0 ? " (" + portalled + " reinforced via portal cluster)." : ".");
    }

    /** Blow the Horn of NULL using its authentic Dream or Yearn goat-horn sound. */
    public static boolean useHorn(ServerPlayerEntity owner, ItemStack heldStack) {
        if (owner.isSpectator() || !owner.isAlive()) return false;
        OwnerProfile p = profile(owner.getUuid());
        if (now < p.hornCooldownUntil || owner.getItemCooldownManager().isCoolingDown(heldStack)) {
            owner.sendMessage(Text.literal("Horn of NULL is cooling down."), true);
            return false;
        }
        p.hornCooldownUntil = now + 60;
        owner.getItemCooldownManager().set(heldStack, 60);

        RegistryEntry<Instrument> entry = NullEquipment.resolveHornInstrument(owner, heldStack);
        Instrument instrument = entry.value();
        ServerWorld world = owner.getEntityWorld();
        world.playSoundFromEntity(
            null, owner, instrument.soundEvent(), SoundCategory.RECORDS,
            Math.max(2.0f, instrument.range() / 16.0f), 1.0f, world.getRandom().nextLong());
        String keyId = entry.getKey().map(k -> k.getValue().getPath()).orElse("dream_goat_horn");
        LOG.info("Horn of NULL ({}) blown by {}", keyId, owner.getGameProfile().name());

        Squad squad = squads.get(owner.getUuid());
        if (squad == null || squad.retiring) {
            owner.sendMessage(Text.literal("No active NULL squad."), true);
            return true;
        }
        if (!owner.isSneaking()) {
            ServerPlayerEntity aimed = findAimedEnemy(owner, p, 64.0);
            if (aimed != null) {
                owner.sendMessage(Text.literal(focus(owner, aimed.getGameProfile().name())), true);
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

    public static NullEquipment.WeaponStyle ownerWeapon(ServerPlayerEntity owner) {
        return profile(owner.getUuid()).weapon;
    }

    public static NullEquipment.TrimStyle ownerTrim(ServerPlayerEntity owner) {
        return profile(owner.getUuid()).trim;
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
        voidRemovalInProgress = null; voidLeaveObserved = false; authorizedTeleportDepth.set(0);
        now = 0; journal = null;
        PortalClusterManager.stop();
    }
}
