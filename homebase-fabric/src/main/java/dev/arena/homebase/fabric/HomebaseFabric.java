package dev.arena.homebase.fabric;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import dev.arena.homebase.common.ArmyType;
import java.util.List;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Homebase for Fabric 1.21.11: everything runs on the server, so vanilla clients can join. */
public final class HomebaseFabric implements ModInitializer {
    public static final Logger LOG = LoggerFactory.getLogger("homebase");
    static final Scheduler SCHEDULER = new Scheduler();
    static final Bots BOTS = new Bots();
    static final Crowd CROWD = new Crowd();
    static final Cannons CANNONS = new Cannons();
    static final Builder BUILDER = new Builder();
    static final Features FEATURES = new Features();

    @Override
    public void onInitialize() {
        BUILDER.init();
        FEATURES.init();
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            SCHEDULER.tick();
            BOTS.tick(server);
            CROWD.tick(server);
            CANNONS.tick(server);
            BUILDER.tick();
            FEATURES.tick(server);
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            BOTS.removeAll();
            CROWD.clear();
            CANNONS.clear();
            BUILDER.clear();
            FEATURES.clearTemp();
            SCHEDULER.clear();
        });
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            // A bot saved with a chunk (after a crash or unload) has no brain any more: remove it.
            if (entity.getTags().contains(Bots.TAG) && !BOTS.isBot(entity)) SCHEDULER.later(1, entity::discard);
            if (entity.getTags().contains(Crowd.TAG) && !CROWD.isCrowd(entity)) SCHEDULER.later(1, entity::discard);
            FEATURES.onEntityLoad(entity, level);
        });
        net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents.JOIN.register((handler, sender, server) ->
            SCHEDULER.later(1, () -> FEATURES.applyTabVisibility(server, handler.getPlayer())));
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) ->
            HomebaseFabric.CROWD.handleDamage(entity, source, amount) && BOTS.allowDamage(entity, source, amount));
        ServerLivingEntityEvents.AFTER_DAMAGE.register(FEATURES::onAfterDamage);
        ServerLivingEntityEvents.ALLOW_DEATH.register(BOTS::allowDeath);
        ServerLivingEntityEvents.AFTER_DEATH.register(FEATURES::onDeath);
        PlayerBlockBreakEvents.BEFORE.register(FEATURES::beforeBreak);
        UseItemCallback.EVENT.register(CANNONS::use);
        CommandRegistrationCallback.EVENT.register((dispatcher, context, environment) -> {
            for (String name : new String[]{"hb", "homebase"}) dispatcher.register(Commands.literal(name)
                .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                .executes(c -> { Menu.home(c.getSource().getPlayerOrException()); return 1; })
                .then(Commands.literal("army")
                    .then(Commands.argument("army", StringArgumentType.word())
                        .executes(c -> army(c, 25))
                        .then(Commands.argument("size", IntegerArgumentType.integer(1, 500))
                            .executes(c -> army(c, IntegerArgumentType.getInteger(c, "size"))))))
                .then(Commands.literal("war")
                    .then(Commands.argument("first", StringArgumentType.word())
                        .then(Commands.argument("second", StringArgumentType.word())
                            .then(Commands.argument("size", IntegerArgumentType.integer(1, 250))
                                .executes(c -> war(c))))))
                .then(Commands.literal("kit")
                    .executes(c -> say(c.getSource(), "Kits: " + String.join(", ", Kits.names())))
                    .then(Commands.argument("name", StringArgumentType.word())
                        .executes(c -> say(c.getSource(), Kits.give(c.getSource().getPlayerOrException(), StringArgumentType.getString(c, "name"))))))
                .then(Commands.literal("follow").executes(c -> say(c.getSource(), BOTS.orderFollow(c.getSource().getPlayerOrException()) + " bot(s) following.")))
                .then(Commands.literal("stay").executes(c -> say(c.getSource(), BOTS.orderStay(c.getSource().getPlayerOrException()) + " bot(s) staying.")))
                .then(Commands.literal("walk")
                    .executes(c -> say(c.getSource(), BOTS.orderWalk(c.getSource().getPlayerOrException(), 12) + " bot(s) walking."))
                    .then(Commands.argument("distance", IntegerArgumentType.integer(1, 128))
                        .executes(c -> say(c.getSource(), BOTS.orderWalk(c.getSource().getPlayerOrException(), IntegerArgumentType.getInteger(c, "distance")) + " bot(s) walking."))))
                .then(Commands.literal("formation")
                    .then(Commands.argument("shape", StringArgumentType.word())
                        .executes(c -> {
                            String shape = StringArgumentType.getString(c, "shape").toLowerCase();
                            if (!List.of("circle", "line", "wall", "wedge", "off").contains(shape))
                                return say(c.getSource(), "Use: circle, line, wall, wedge, or off");
                            return say(c.getSource(), BOTS.orderFormation(c.getSource().getPlayerOrException(), shape) + " bot(s) in " + shape + " formation.");
                        })))
                .then(Commands.literal("attack")
                    .then(Commands.argument("target", EntityArgument.player())
                        .executes(c -> {
                            ServerPlayer p = c.getSource().getPlayerOrException();
                            ServerPlayer t = EntityArgument.getPlayer(c, "target");
                            return say(c.getSource(), BOTS.orderAttack(p, t) + " bot(s) attacking " + t.getName().getString() + ".");
                        })))
                .then(Commands.literal("dummy")
                    .executes(c -> {
                        ServerPlayer p = c.getSource().getPlayerOrException();
                        BOTS.spawnDummy(p.level(), Bots.front(p.position(), p.getYRot(), 3), p.getYRot() + 180, p);
                        return say(c.getSource(), "Training dummy placed. Hit it to measure damage and DPS. /hb dummy remove");
                    })
                    .then(Commands.literal("remove")
                        .executes(c -> say(c.getSource(), "Removed " + BOTS.removeDummies(c.getSource().getPlayerOrException().getUUID()) + " dummy bot(s)."))))
                .then(Commands.literal("crowd")
                    .then(Commands.literal("clear").executes(c -> say(c.getSource(), "Removed " + CROWD.clear() + " frozen crowd bot(s).")))
                    .then(Commands.literal("stats").executes(c -> say(c.getSource(), CROWD.statsLine())))
                    .then(Commands.literal("wander")
                        .then(Commands.argument("state", StringArgumentType.word()).executes(c -> {
                            String v = StringArgumentType.getString(c, "state").toLowerCase();
                            boolean on = v.equals("on") || v.equals("true") || v.equals("yes");
                            CROWD.setWanderEnabled(on);
                            return say(c.getSource(), "Frozen crowd 4-minute wander is now " + (on ? "ON" : "OFF") + ".");
                        })))
                    .then(Commands.literal("blasts")
                        .then(Commands.argument("state", StringArgumentType.word()).executes(c -> {
                            String v = StringArgumentType.getString(c, "state").toLowerCase();
                            boolean on = v.equals("on") || v.equals("true") || v.equals("yes");
                            CROWD.setBlastsKill(on);
                            return say(c.getSource(), "Crowd bots killed by explosions/hits: " + (on ? "ON" : "OFF (invulnerable)") + ".");
                        })))
                    .then(Commands.literal("deaths")
                        .then(Commands.argument("state", StringArgumentType.word()).executes(c -> {
                            String v = StringArgumentType.getString(c, "state").toLowerCase();
                            boolean on = v.equals("on") || v.equals("true") || v.equals("yes");
                            CROWD.setDeathMessages(on);
                            return say(c.getSource(), "Crowd death messages: " + (on ? "ON (auto-batched on mass blasts)" : "OFF") + ".");
                        })))
                    .then(Commands.argument("count", IntegerArgumentType.integer(1, Crowd.MAX_CROWD))
                        .executes(c -> {
                            ServerPlayer p = c.getSource().getPlayerOrException();
                            int want = IntegerArgumentType.getInteger(c, "count");
                            int n = CROWD.summon(p.level(), p.getX(), p.getY(), p.getZ(), want, "random", true, 0);
                            return say(c.getSource(), "Queueing " + n + " frozen crowd bot(s) (mixed kits, 4m wander=on). /hb crowd stats · /hb crowd clear");
                        })
                        .then(Commands.argument("arch", StringArgumentType.word())
                            .executes(c -> {
                                ServerPlayer p = c.getSource().getPlayerOrException();
                                int want = IntegerArgumentType.getInteger(c, "count");
                                String arch = StringArgumentType.getString(c, "arch");
                                int n = CROWD.summon(p.level(), p.getX(), p.getY(), p.getZ(), want, arch, true, 0);
                                return say(c.getSource(), "Queueing " + n + " frozen crowd bot(s) (" + arch + ", 4m wander=on). /hb crowd stats · /hb crowd clear");
                            })
                            .then(Commands.argument("mode", StringArgumentType.word())
                                .executes(c -> {
                                    ServerPlayer p = c.getSource().getPlayerOrException();
                                    int want = IntegerArgumentType.getInteger(c, "count");
                                    String arch = StringArgumentType.getString(c, "arch");
                                    String mode = StringArgumentType.getString(c, "mode").toLowerCase();
                                    boolean wander = !(mode.equals("still") || mode.equals("freeze") || mode.equals("frozen") || mode.equals("off"));
                                    int n = CROWD.summon(p.level(), p.getX(), p.getY(), p.getZ(), want, arch, wander, 0);
                                    return say(c.getSource(), "Queueing " + n + " frozen crowd bot(s) (" + arch + ", 4m wander=" + (wander ? "on" : "off") + ").");
                                })
                                .then(Commands.argument("radius", IntegerArgumentType.integer(2, 256))
                                    .executes(c -> {
                                        ServerPlayer p = c.getSource().getPlayerOrException();
                                        int want = IntegerArgumentType.getInteger(c, "count");
                                        String arch = StringArgumentType.getString(c, "arch");
                                        String mode = StringArgumentType.getString(c, "mode").toLowerCase();
                                        boolean wander = !(mode.equals("still") || mode.equals("freeze") || mode.equals("frozen") || mode.equals("off"));
                                        int radius = IntegerArgumentType.getInteger(c, "radius");
                                        int n = CROWD.summon(p.level(), p.getX(), p.getY(), p.getZ(), want, arch, wander, radius);
                                        return say(c.getSource(), "Queueing " + n + " frozen crowd bot(s) (" + arch + ", r=" + radius + ", 4m wander=" + (wander ? "on" : "off") + ").");
                                    }))))))
                .then(Commands.literal("bloodmoon")
                    .executes(c -> { FEATURES.startBloodMoon(c.getSource().getServer(), 10); return 1; })
                    .then(Commands.literal("stop").executes(c -> { FEATURES.stopBloodMoon(c.getSource().getServer()); return 1; }))
                    .then(Commands.argument("minutes", IntegerArgumentType.integer(1, 60))
                        .executes(c -> { FEATURES.startBloodMoon(c.getSource().getServer(), IntegerArgumentType.getInteger(c, "minutes")); return 1; })))
                .then(Commands.literal("supplydrop").executes(c -> {
                    CommandSourceStack s = c.getSource();
                    var p = s.getPlayer();
                    var pos = FEATURES.supplyDrop(s.getServer(), s.getLevel(), p != null ? p.blockPosition() : s.getLevel().getRespawnData().pos());
                    return say(s, "Supply drop landed at " + pos.getX() + ", " + pos.getY() + ", " + pos.getZ());
                }))
                .then(Commands.literal("feature")
                    .executes(c -> {
                        StringBuilder sb = new StringBuilder("Features: ");
                        for (String id : Features.TOGGLE_IDS) sb.append(id).append("=").append(FEATURES.enabled(id) ? "on" : "off").append(" ");
                        return say(c.getSource(), sb.toString().trim());
                    })
                    .then(Commands.argument("id", StringArgumentType.word())
                        .then(Commands.argument("state", StringArgumentType.word())
                            .executes(c -> {
                                String id = StringArgumentType.getString(c, "id").toLowerCase();
                                if (!Features.TOGGLE_IDS.contains(id)) return say(c.getSource(), "Features: " + String.join(", ", Features.TOGGLE_IDS));
                                boolean on = StringArgumentType.getString(c, "state").equalsIgnoreCase("on") || StringArgumentType.getString(c, "state").equalsIgnoreCase("true");
                                FEATURES.setEnabled(id, on);
                                return say(c.getSource(), id + " is now " + (on ? "ON" : "OFF") + ".");
                            }))))
                .then(Commands.literal("dismiss").executes(c -> say(c.getSource(), "Removed " + BOTS.removeAll() + " bots")))
                .then(Commands.literal("tablist")
                    .executes(c -> {
                        boolean next = !FEATURES.hideTabList;
                        FEATURES.setHideTabList(c.getSource().getServer(), next);
                        return say(c.getSource(), "Tab list is now " + (next ? "HIDDEN." : "VISIBLE."));
                    })
                    .then(Commands.argument("state", StringArgumentType.word()).executes(c -> {
                        String v = StringArgumentType.getString(c, "state").toLowerCase();
                        boolean hide = v.equals("hide") || v.equals("off") || v.equals("true");
                        FEATURES.setHideTabList(c.getSource().getServer(), hide);
                        return say(c.getSource(), "Tab list is now " + (hide ? "HIDDEN." : "VISIBLE."));
                    })))
                .then(Commands.literal("voice")
                    .executes(c -> say(c.getSource(), "Voice presets: " + dev.arena.homebase.common.VoicePresets.ids()
                        + " · invis=" + FEATURES.invisVoice + " · overrides=" + FEATURES.playerVoices.size()))
                    .then(Commands.literal("invis")
                        .then(Commands.argument("preset", StringArgumentType.word()).executes(c -> {
                            String pr = StringArgumentType.getString(c, "preset");
                            if (!dev.arena.homebase.common.VoicePresets.valid(pr))
                                return say(c.getSource(), "Presets: " + dev.arena.homebase.common.VoicePresets.ids());
                            FEATURES.setInvisVoice(pr);
                            return say(c.getSource(), "Invisible voice preset: " + dev.arena.homebase.common.VoicePresets.get(pr).label());
                        })))
                    .then(Commands.literal("set")
                        .then(Commands.argument("player", EntityArgument.player())
                            .then(Commands.argument("preset", StringArgumentType.word()).executes(c -> {
                                ServerPlayer t = EntityArgument.getPlayer(c, "player");
                                String pr = StringArgumentType.getString(c, "preset");
                                if (!dev.arena.homebase.common.VoicePresets.valid(pr))
                                    return say(c.getSource(), "Presets: " + dev.arena.homebase.common.VoicePresets.ids());
                                FEATURES.setPlayerVoice(t.getUUID(), pr);
                                return say(c.getSource(), t.getName().getString() + " voice -> " + dev.arena.homebase.common.VoicePresets.get(pr).label());
                            }))))
                    .then(Commands.literal("clear")
                        .executes(c -> {
                            FEATURES.clearAllVoices();
                            return say(c.getSource(), "Cleared all player voice overrides.");
                        })
                        .then(Commands.argument("player", EntityArgument.player()).executes(c -> {
                            ServerPlayer t = EntityArgument.getPlayer(c, "player");
                            FEATURES.setPlayerVoice(t.getUUID(), "off");
                            return say(c.getSource(), "Cleared voice override for " + t.getName().getString());
                        }))))
                .then(Commands.literal("give")
                    .then(Commands.argument("item", StringArgumentType.word())
                        .executes(c -> say(c.getSource(), CANNONS.give(c.getSource().getPlayerOrException(), StringArgumentType.getString(c, "item"))))))
                .then(Commands.literal("maps")
                    .executes(c -> {
                        CommandSourceStack s = c.getSource();
                        BUILDER.list(text -> s.getServer().execute(() -> say(s, text)));
                        return 1;
                    })
                    .then(Commands.literal("load")
                        .then(Commands.argument("name", StringArgumentType.word())
                            .executes(c -> {
                                ServerPlayer p = c.getSource().getPlayerOrException();
                                BUILDER.load(p.level(), p.blockPosition(), StringArgumentType.getString(c, "name"), text -> say(c.getSource(), text));
                                return 1;
                            }))))
                .then(Commands.literal("selftest").executes(c -> { SelfTest.run(c.getSource().getServer()); return 1; })));

            // Player commands: homes, spawn, player warps, utility
            dispatcher.register(Commands.literal("sethome")
                .executes(c -> say(c.getSource(), FEATURES.setHome(c.getSource().getPlayerOrException(), "home")))
                .then(Commands.argument("name", StringArgumentType.word())
                    .executes(c -> say(c.getSource(), FEATURES.setHome(c.getSource().getPlayerOrException(), StringArgumentType.getString(c, "name"))))));
            dispatcher.register(Commands.literal("home")
                .executes(c -> say(c.getSource(), FEATURES.goHome(c.getSource().getPlayerOrException(), "home")))
                .then(Commands.argument("name", StringArgumentType.word())
                    .executes(c -> say(c.getSource(), FEATURES.goHome(c.getSource().getPlayerOrException(), StringArgumentType.getString(c, "name"))))));
            dispatcher.register(Commands.literal("delhome")
                .then(Commands.argument("name", StringArgumentType.word())
                    .executes(c -> say(c.getSource(), FEATURES.delHome(c.getSource().getPlayerOrException(), StringArgumentType.getString(c, "name"))))));
            dispatcher.register(Commands.literal("homes")
                .executes(c -> say(c.getSource(), FEATURES.listHomes(c.getSource().getPlayerOrException()))));
            dispatcher.register(Commands.literal("spawn")
                .executes(c -> say(c.getSource(), FEATURES.goSpawn(c.getSource().getPlayerOrException()))));
            dispatcher.register(Commands.literal("setspawn")
                .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                .executes(c -> say(c.getSource(), FEATURES.setSpawn(c.getSource().getPlayerOrException()))));
            dispatcher.register(Commands.literal("pwarp")
                .executes(c -> say(c.getSource(), FEATURES.listWarps()))
                .then(Commands.literal("list").executes(c -> say(c.getSource(), FEATURES.listWarps())))
                .then(Commands.literal("set").then(Commands.argument("name", StringArgumentType.word())
                    .executes(c -> say(c.getSource(), FEATURES.setWarp(c.getSource().getPlayerOrException(), StringArgumentType.getString(c, "name"))))))
                .then(Commands.literal("del").then(Commands.argument("name", StringArgumentType.word())
                    .executes(c -> say(c.getSource(), FEATURES.delWarp(c.getSource().getPlayerOrException(), StringArgumentType.getString(c, "name"))))))
                .then(Commands.argument("name", StringArgumentType.word())
                    .executes(c -> say(c.getSource(), FEATURES.goWarp(c.getSource().getPlayerOrException(), StringArgumentType.getString(c, "name"))))));
            dispatcher.register(Commands.literal("afk")
                .executes(c -> say(c.getSource(), FEATURES.toggleAfk(c.getSource().getPlayerOrException()))));
            dispatcher.register(Commands.literal("trash")
                .executes(c -> { FEATURES.openTrash(c.getSource().getPlayerOrException()); return 1; }));
            dispatcher.register(Commands.literal("heal")
                .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                .executes(c -> {
                    ServerPlayer p = c.getSource().getPlayerOrException();
                    p.setHealth(p.getMaxHealth());
                    p.getFoodData().eat(20, 20f);
                    return say(c.getSource(), "Healed.");
                }));
            dispatcher.register(Commands.literal("feed")
                .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                .executes(c -> {
                    c.getSource().getPlayerOrException().getFoodData().eat(20, 20f);
                    return say(c.getSource(), "Fed.");
                }));
            dispatcher.register(Commands.literal("fly")
                .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                .executes(c -> {
                    ServerPlayer p = c.getSource().getPlayerOrException();
                    boolean allow = !p.getAbilities().mayfly;
                    p.getAbilities().mayfly = allow;
                    if (!allow) p.getAbilities().flying = false;
                    p.onUpdateAbilities();
                    return say(c.getSource(), "Flight " + (allow ? "enabled." : "disabled."));
                }));
        });
    }

    private static int say(CommandSourceStack source, String text) {
        source.sendSuccess(() -> Component.literal(text), false);
        return 1;
    }

    private static int army(CommandContext<CommandSourceStack> c, int size) {
        ArmyType type = ArmyType.get(StringArgumentType.getString(c, "army"));
        if (type == null) return say(c.getSource(), "Armies: " + ArmyType.ids());
        CommandSourceStack s = c.getSource();
        ServerPlayer p = s.getPlayer();
        float yaw = p == null ? 0 : p.getYRot();
        int n = BOTS.raise(s.getLevel(), Bots.front(s.getPosition(), yaw, 4), yaw, type, size, false, type.id(), p == null ? null : p.getUUID());
        return say(s, type.label() + ": " + n + " soldiers");
    }

    private static int war(CommandContext<CommandSourceStack> c) {
        ArmyType a = ArmyType.get(StringArgumentType.getString(c, "first")), b = ArmyType.get(StringArgumentType.getString(c, "second"));
        if (a == null || b == null) return say(c.getSource(), "Armies: " + ArmyType.ids());
        CommandSourceStack s = c.getSource();
        ServerPlayer p = s.getPlayer();
        int n = BOTS.war(s.getLevel(), s.getPosition(), p == null ? 0 : p.getYRot(), a, b, IntegerArgumentType.getInteger(c, "size"), false, p == null ? null : p.getUUID());
        return say(s, a.label() + " vs " + b.label() + ": " + n + " bots");
    }
}
