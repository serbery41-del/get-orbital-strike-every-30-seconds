package dev.arena.homebase.fabric;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import dev.arena.homebase.common.ArmyType;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Homebase for Fabric 1.21.11: everything runs on the server, so vanilla clients can join. */
public final class HomebaseFabric implements ModInitializer {
    public static final Logger LOG = LoggerFactory.getLogger("homebase");
    static final Scheduler SCHEDULER = new Scheduler();
    static final Bots BOTS = new Bots();
    static final Cannons CANNONS = new Cannons();
    static final Builder BUILDER = new Builder();

    @Override
    public void onInitialize() {
        BUILDER.init();
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            SCHEDULER.tick();
            BOTS.tick(server);
            CANNONS.tick(server);
            BUILDER.tick();
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            BOTS.removeAll();
            CANNONS.clear();
            BUILDER.clear();
            SCHEDULER.clear();
        });
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            // A bot saved with a chunk (after a crash or unload) has no brain any more: remove it.
            if (entity.getTags().contains(Bots.TAG) && !BOTS.isBot(entity)) SCHEDULER.later(1, entity::discard);
        });
        ServerLivingEntityEvents.ALLOW_DAMAGE.register(BOTS::allowDamage);
        ServerLivingEntityEvents.ALLOW_DEATH.register(BOTS::allowDeath);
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
                .then(Commands.literal("dismiss").executes(c -> say(c.getSource(), "Removed " + BOTS.removeAll() + " bots")))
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
