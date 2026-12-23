package dev.arena.homebase.fabric;

import dev.arena.homebase.common.ArmyType;
import dev.arena.homebase.common.MapPack;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;

/** Chest menus, so the panel works on vanilla clients. Nothing can be taken out of them. */
final class Menu {
    private static final Map<UUID, Integer> SIZE = new HashMap<>();
    private static final Set<UUID> HARD = new HashSet<>();

    private static final class Screen extends ChestMenu {
        private final Map<Integer, Runnable> actions;
        Screen(int id, Inventory inventory, SimpleContainer container, Map<Integer, Runnable> actions) {
            super(MenuType.GENERIC_9x6, id, inventory, container, 6);
            this.actions = actions;
        }
        @Override public void clicked(int slot, int button, ClickType type, Player player) {
            Runnable r = actions.get(slot);
            if (r != null && type == ClickType.PICKUP) HomebaseFabric.SCHEDULER.later(1, r);
            sendAllDataToRemote();
        }
        @Override public ItemStack quickMoveStack(Player player, int slot) { return ItemStack.EMPTY; }
        @Override public boolean stillValid(Player player) { return true; }
    }

    private static final class Page {
        final SimpleContainer items = new SimpleContainer(54);
        final Map<Integer, Runnable> actions = new HashMap<>();

        void put(int slot, String icon, String name, String lore, Runnable action) {
            ItemStack s = new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(icon.toLowerCase(Locale.ROOT))));
            if (s.isEmpty()) s = new ItemStack(Items.PAPER);
            s.set(DataComponents.CUSTOM_NAME, Component.literal(name).withStyle(st -> st.withItalic(false)));
            if (lore != null) s.set(DataComponents.LORE, new ItemLore(List.of(Component.literal(lore))));
            items.setItem(slot, s);
            if (action != null) actions.put(slot, action);
        }

        void open(ServerPlayer p, String title) {
            p.openMenu(new SimpleMenuProvider((id, inventory, player) -> new Screen(id, inventory, items, actions), Component.literal(title)));
        }
    }

    /** Short results go on the action bar, never in chat. */
    private static void note(ServerPlayer p, String text) {}

    static void home(ServerPlayer p) {
        Page page = new Page();
        page.put(19, "iron_sword", "Armies", "Null, Clown, Nether Kingdom and more", () -> armies(p));
        page.put(20, "writable_book", "Scripted", "Vanilla names, Null aggro, freeze bots & squads", () -> scripted(p));
        page.put(21, "filled_map", "Maps", "Arenas, the NULL Capital and your map packs", () -> maps(p, 0));
        page.put(23, "fishing_rod", "Cannons and Null items", "One-shot rods, horn and totem", () -> items(p));
        page.put(25, "redstone", "SMP & Tools", "Blood moon, Last stand, Auto smelt, Supply drops & dummy", () -> tools(p));
        page.put(49, "barrier", "Close", null, p::closeContainer);
        page.open(p, "Homebase");
    }

    static void scripted(ServerPlayer p) {
        Page page = new Page();
        Bots b = HomebaseFabric.BOTS;
        page.put(10, "name_tag", "Vanilla look: " + (b.vanillaLook ? "ON" : "OFF"), "Plain white names with no colors", () -> {
            b.vanillaLook = !b.vanillaLook;
            b.refreshVanillaLook();
            scripted(p);
        });
        page.put(12, "ender_eye", "Null attack nearby: " + (b.nullAggroClose ? "ON" : "OFF"), "Null aggro survival players in " + (int) b.nullAggroRadius + " blocks", () -> {
            b.nullAggroClose = !b.nullAggroClose;
            scripted(p);
        });
        page.put(14, "white_banner", "Null passive (cutscene): " + (b.nullPassive ? "ON" : "OFF"), "Stops Null attacking during dialogue", () -> {
            b.nullPassive = !b.nullPassive;
            if (b.nullPassive) for (Bots.Bot bot : b.all()) if (bot.arch.equals("NULL")) bot.target = null;
            scripted(p);
        });
        page.put(15, "cobweb", "Clown lava/cobwebs: " + (b.clownUtilities ? "ON" : "OFF"), "OFF = normal melee combat", () -> {
            b.clownUtilities = !b.clownUtilities;
            scripted(p);
        });
        page.put(16, "packed_ice", "Freeze all bots: " + (b.frozen ? "ON" : "OFF"), "Holds every bot in place for scenes", () -> {
            b.frozen = !b.frozen;
            scripted(p);
        });
        page.put(19, "spyglass", "Hide tab list: " + (HomebaseFabric.FEATURES.hideTabList ? "ON" : "OFF"), "Hides players from TAB list only", () -> {
            HomebaseFabric.FEATURES.setHideTabList(p.level().getServer(), !HomebaseFabric.FEATURES.hideTabList);
            scripted(p);
        });
        var iv = dev.arena.homebase.common.VoicePresets.get(HomebaseFabric.FEATURES.invisVoice);
        page.put(21, "sculk_sensor", "Invis voice: " + iv.label(), iv.description() + " (click to cycle)", () -> {
            var next = dev.arena.homebase.common.VoicePresets.next(HomebaseFabric.FEATURES.invisVoice);
            HomebaseFabric.FEATURES.setInvisVoice(next.id());
            scripted(p);
        });
        var mv = dev.arena.homebase.common.VoicePresets.get(HomebaseFabric.FEATURES.playerVoices.getOrDefault(p.getUUID(), "off"));
        page.put(23, "note_block", "My voice: " + mv.label(), mv.description() + " (click to cycle)", () -> {
            var next = dev.arena.homebase.common.VoicePresets.next(mv.id());
            HomebaseFabric.FEATURES.setPlayerVoice(p.getUUID(), next.id());
            scripted(p);
        });
        page.put(24, "tnt", "Crowd blasts kill: " + (HomebaseFabric.CROWD.blastsKill() ? "ON" : "OFF"), "Lets nukes/explosions kill crowd bots", () -> {
            HomebaseFabric.CROWD.setBlastsKill(!HomebaseFabric.CROWD.blastsKill());
            scripted(p);
        });
        page.put(25, "skeleton_skull", "Crowd death msgs: " + (HomebaseFabric.CROWD.deathMessages() ? "ON" : "OFF"), "Batched death messages on mass blasts", () -> {
            HomebaseFabric.CROWD.setDeathMessages(!HomebaseFabric.CROWD.deathMessages());
            scripted(p);
        });
        page.put(28, "netherite_sword", "Spawn Null squad (5)", "5 black-skinned Null ahead of you", () -> {
            int n = b.raise(p.level(), Bots.front(p.position(), p.getYRot(), 8), p.getYRot(), ArmyType.get("null"), 5, true, "null", p.getUUID());
            p.closeContainer();
            note(p, "Spawned " + n + " Null");
        });
        page.put(30, "redstone", "Spawn Clown squad (5)", "5 clowns with normal player names", () -> {
            int n = b.raise(p.level(), Bots.front(p.position(), p.getYRot(), 4), p.getYRot(), ArmyType.get("clown"), 5, false, "clown", p.getUUID());
            p.closeContainer();
            note(p, "Spawned " + n + " clowns");
        });
        page.put(32, "ender_pearl", "Ambush behind me (3 Null)", "Spawns 3 Null behind you", () -> {
            int n = b.raise(p.level(), Bots.front(p.position(), p.getYRot() + 180, 4), p.getYRot(), ArmyType.get("null"), 3, true, "null-ambush", null);
            p.closeContainer();
            note(p, "Ambush: " + n + " Null");
        });
        page.put(34, "lava_bucket", "Dismiss all bots", "Removes every bot & queued spawn", () -> {
            note(p, "Removed " + b.removeAll() + " bots");
            scripted(p);
        });
        page.put(49, "arrow", "Back", null, () -> home(p));
        page.open(p, "Scripted");
    }

    static void armies(ServerPlayer p) {
        Page page = new Page();
        int size = SIZE.getOrDefault(p.getUUID(), 25);
        boolean hard = HARD.contains(p.getUUID());
        int slot = 0;
        for (ArmyType type : ArmyType.ALL)
            page.put(slot++, type.icon(), type.label(), type.description(), () -> {
                int n = HomebaseFabric.BOTS.raise(p.level(), Bots.front(p.position(), p.getYRot(), 4), p.getYRot(), type, size, hard, type.id(), p.getUUID());
                p.closeContainer();
                note(p, type.label() + ": " + n + " soldiers");
            });
        slot = 18;
        for (String[] pair : new String[][]{{"null", "clown"}, {"kingdom", "slayers"}, {"spears", "archers"}}) {
            ArmyType a = ArmyType.get(pair[0]), b = ArmyType.get(pair[1]);
            page.put(slot++, "tnt", "War: " + a.label() + " vs " + b.label(), size + " on each side", () -> {
                int n = HomebaseFabric.BOTS.war(p.level(), p.position(), p.getYRot(), a, b, size, hard, p.getUUID());
                p.closeContainer();
                note(p, n + " bots at war");
            });
        }
        page.put(36, "red_dye", "Smaller: -20", "Army size " + size, () -> { SIZE.put(p.getUUID(), Math.max(5, size - 20)); armies(p); });
        page.put(37, "paper", "Army size: " + size, HomebaseFabric.BOTS.count() + " / " + Bots.MAX + " bots alive", null);
        page.put(38, "lime_dye", "Bigger: +20", "Army size " + size, () -> { SIZE.put(p.getUUID(), Math.min(245, size + 20)); armies(p); });
        page.put(40, hard ? "netherite_helmet" : "iron_helmet", hard ? "Difficulty: Hard" : "Difficulty: Normal", "Click to change", () -> {
            if (!HARD.remove(p.getUUID())) HARD.add(p.getUUID());
            armies(p);
        });
        page.put(42, "lead", "Follow me", "Your bots follow you", () -> {
            int n = 0;
            for (Bots.Bot b : HomebaseFabric.BOTS.all()) if (p.getUUID().equals(b.owner)) { b.follow = true; n++; }
            note(p, n + " following");
        });
        page.put(44, "lava_bucket", "Dismiss all armies", "Removes every bot", () -> { note(p, "Removed " + HomebaseFabric.BOTS.removeAll() + " bots"); armies(p); });
        page.put(49, "arrow", "Back", null, () -> home(p));
        page.open(p, "Armies");
    }

    /** Scans the packs off the server thread (a big pack can take a while), then opens the page. */
    static void maps(ServerPlayer p, int number) {
        Path dir = HomebaseFabric.BUILDER.dir();
        CompletableFuture.supplyAsync(() -> {
            try { return MapPack.scan(dir); }
            catch (IOException e) { throw new UncheckedIOException(e); }
        }).whenComplete((found, error) -> p.level().getServer().execute(() -> {
            if (p.isRemoved()) return;
            if (error != null) note(p, "Map scan failed: " + error.getMessage());
            showMaps(p, number, found == null ? List.of() : found);
        }));
    }

    private static void showMaps(ServerPlayer p, int number, List<MapPack.Found> found) {
        List<String[]> all = new ArrayList<>();
        for (String id : Builder.BUILT_IN) all.add(new String[]{id, "Built in: pasted from where you stand", "bricks"});
        for (MapPack.Found f : found) all.add(f.kind() == MapPack.Kind.WORLD
            ? new String[]{f.id(), "World: unpacks it for level-name", "grass_block"} : new String[]{f.id(), "Schematic from your packs", "bricks"});
        Page page = new Page();
        int pages = Math.max(1, (all.size() + 44) / 45), shown = Math.max(0, Math.min(number, pages - 1));
        List<String[]> part = all.subList(shown * 45, Math.min(all.size(), shown * 45 + 45));
        for (int i = 0; i < part.size(); i++) {
            String[] m = part.get(i);
            page.put(i, m[2], m[0], m[1], () -> {
                p.closeContainer();
                HomebaseFabric.BUILDER.load(p.level(), p.blockPosition(), m[0], text -> note(p, text));
            });
        }
        if (shown > 0) page.put(45, "arrow", "Previous page", null, () -> maps(p, shown - 1));
        page.put(49, "barrier", "Back", null, () -> home(p));
        if (shown < pages - 1) page.put(53, "arrow", "Next page", null, () -> maps(p, shown + 1));
        page.open(p, "Maps");
    }

    static void items(ServerPlayer p) {
        Page page = new Page();
        int slot = 19;
        for (Map.Entry<String, String> e : Cannons.ITEMS.entrySet()) {
            String icon = e.getKey().equals("horn") ? "goat_horn" : e.getKey().equals("totem") ? "totem_of_undying" : "fishing_rod";
            page.put(slot++, icon, e.getValue(), "Click to get one", () -> note(p, HomebaseFabric.CANNONS.give(p, e.getKey())));
        }
        page.put(49, "arrow", "Back", null, () -> home(p));
        page.open(p, "Cannons and Null items");
    }

    static void tools(ServerPlayer p) {
        Page page = new Page();
        int slot = 10;
        String[] icons = {"redstone", "golden_apple", "blast_furnace", "chest", "red_bed", "ender_pearl"};
        String[] labels = {"Blood moon", "Last stand", "Auto smelt", "Supply drops", "Homes", "Player warps"};
        for (int i = 0; i < Features.TOGGLE_IDS.size(); i++) {
            String id = Features.TOGGLE_IDS.get(i);
            boolean on = HomebaseFabric.FEATURES.enabled(id);
            page.put(slot + i, icons[i], labels[i] + (on ? " [ON]" : " [OFF]"), "Click to toggle", () -> {
                HomebaseFabric.FEATURES.setEnabled(id, !on);
                tools(p);
            });
        }
        page.put(28, "clock", "Start Blood moon", "10 minute blood moon right now", () -> {
            HomebaseFabric.FEATURES.startBloodMoon(p.level().getServer(), 10);
            p.closeContainer();
        });
        page.put(30, "firework_rocket", "Drop supply crate", "Spawns a loot crate near you", () -> {
            var pos = HomebaseFabric.FEATURES.supplyDrop(p.level().getServer(), p.level(), p.blockPosition());
            p.closeContainer();
            note(p, "Supply drop at " + pos.getX() + ", " + pos.getY() + ", " + pos.getZ());
        });
        page.put(32, "armor_stand", "Spawn training dummy", "Measure hit damage and DPS", () -> {
            HomebaseFabric.BOTS.spawnDummy(p.level(), Bots.front(p.position(), p.getYRot(), 3), p.getYRot() + 180, p);
            p.closeContainer();
            note(p, "Training dummy placed");
        });
        page.put(34, "composter", "Open trash bin", "Items placed here are deleted", () -> HomebaseFabric.FEATURES.openTrash(p));
        page.put(49, "arrow", "Back", null, () -> home(p));
        page.open(p, "SMP & Tools");
    }
}
