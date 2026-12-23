package dev.arena.homebase.gui;

import dev.arena.homebase.HomebasePlugin;
import dev.arena.homebase.core.*;
import dev.arena.homebase.bots.Bot;
import dev.arena.homebase.bots.BotMods;
import dev.arena.homebase.common.ArmyType;
import dev.arena.homebase.common.MapPack;
import dev.arena.homebase.edit.Maps;
import dev.arena.homebase.kits.KitLibrary;
import dev.arena.homebase.modes.Mode;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.dialog.DialogResponseView;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.input.SingleOptionDialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import java.time.Duration;
import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.*;
import org.bukkit.entity.Player;

/**
 * The admin panel (native Paper dialogs). Layout mirrors the reference: a left sidebar (logo, Home, categories with
 * counts, locked Bosses) and a right column of rows with descriptions, a search box on top and a close button.
 */
public final class Panel {
    public static final int SIDE_W = 116, ROW_W = 300;
    @FunctionalInterface public interface Click { void run(Player p, DialogResponseView view) throws Exception; }
    public record Extra(String label, String tooltip, Click click) {}

    private final HomebasePlugin hb;
    private final Map<UUID, String> playerVoicePick = new HashMap<>();
    private final Map<String, List<Extra>> extras = new HashMap<>();

    public Panel(HomebasePlugin hb) {
        this.hb = hb;
        extra("world_edit", "Give me a wand", "Wooden axe: left-click = pos1, right-click = pos2", (p, v) -> p.performCommand("/wand"));
        extra("schematics", "Load Null Capital", "Loads the bundled Null Capital.litematic into your clipboard", (p, v) -> p.performCommand("/schem load null_capital"));
        extra("gamerules", "Edit gamerules ›", "Every gamerule for this world on one page", (p, v) -> gamerules(p, null));
        extra("pregen", "Pregen this world ›", "Starts pregeneration with the default radius", (p, v) -> p.performCommand("homebase pregen " + p.getWorld().getName()));
        extra("bots", "Spawn a hard spear bot", "Appears where you stand", (p, v) -> p.performCommand("bot spawn spear hard"));
        extra("bots", "Remove all bots", "Despawns every bot", (p, v) -> p.performCommand("bot remove all"));
        extra("bot_armies", "Open the Armies tab", "Null, Clown, Nether Kingdom and more", (p, v) -> hb.panel.armies(p, null));
        extra("broken_worlds", "Go to the Far Lands", "Creates the world the first time", (p, v) -> p.performCommand("homebase worlds go farlands"));
        extra("broken_worlds", "Go to the Shattered world", "Creates the world the first time", (p, v) -> p.performCommand("homebase worlds go shattered"));
        extra("broken_worlds", "Go to the Null world", "Creates the world the first time", (p, v) -> p.performCommand("homebase worlds go null"));
        extra("backups", "Back up now", "Zips plugins/Homebase (and worlds if switched on)", (p, v) -> p.performCommand("homebase backup"));
        extra("lag_report", "Show lag report", "Printed in chat", (p, v) -> p.performCommand("homebase lag"));
        for (String mode : List.of("strength", "bliss", "unstable", "glitch", "infuse", "lifesteal", "ranked", "trim", "level"))
            extra(mode, "Stacking rules ›", "How this mode combines with the others", (p, v) -> feature(p, FeatureRegistry.STACKING, null));
    }

    private void extra(String id, String label, String tip, Click c) { extras.computeIfAbsent(id, k -> new ArrayList<>()).add(new Extra(label, tip, c)); }

    // ---------- look ----------
    public TextColor accent() { return Ui.ACCENTS.getOrDefault(hb.getConfig().getString("menu.accent", "purple"), Ui.ACCENTS.get("purple")); }
    private TextColor colour(Feature f) {
        return f.cat == Feature.Cat.PLUGINS && hb.getConfig().getBoolean("menu.mode_colours", true) && !f.id.equals("stacking") ? Ui.mode(f.id) : accent();
    }
    private static Component txt(String s, TextColor c) { return Component.text(s, c); }

    // ---------- plumbing ----------
    private ActionButton button(UUID viewer, Component label, Component tooltip, int width, Click click) {
        if (click == null) return ActionButton.create(label, tooltip, width, null);
        DialogAction action = DialogAction.customClick((view, audience) -> {
            if (!(audience instanceof Player p) || viewer == null || !p.getUniqueId().equals(viewer)) return;
            Bukkit.getScheduler().runTask(hb, () -> {
                if (!p.isOnline()) return;
                if (!p.hasPermission("homebase.admin")) { p.closeDialog(); return; }
                try { click.run(p, view); }
                catch (IllegalArgumentException | IllegalStateException e) { home(p, txt(e.getMessage() == null ? "Invalid input" : e.getMessage(), Ui.BAD)); }
                catch (Exception e) { hb.getLogger().warning("Panel action failed: " + e); home(p, txt("That didn't work; see the server log.", Ui.BAD)); }
            });
        }, ClickCallback.Options.builder().uses(ClickCallback.UNLIMITED_USES).lifetime(Duration.ofMinutes(30)).build());
        return ActionButton.create(label, tooltip, width, action);
    }
    private ActionButton blank(int width) { return ActionButton.create(Component.empty(), null, width, null); }

    /** Pictures (item sprites) in menu text; can be switched off in Menu Look. */
    public boolean pictures() { return hb.getConfig().getBoolean("menu.pictures", true); }
    /** Icon tile: the item's real picture, or a coloured symbol if that item has no flat texture or pictures are off. */
    public Component icon(String material, String glyph, TextColor colour) { return Icons.of(material, glyph, colour, pictures()); }

    /** Cuts a description so a row stays on one line inside the 300px button (like the reference's "…"). */
    static String cut(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, Math.max(1, max - 1)).stripTrailing() + "…";
    }

    /** Row like the reference: icon tile, white title, grey (truncated) description, chevron. */
    private ActionButton row(UUID viewer, String icon, String title, String desc, TextColor iconColour, Click click) {
        return row(viewer, txt(icon, iconColour), title, Ui.WHITE, desc, click);
    }
    private ActionButton row(UUID viewer, Component icon, String title, TextColor titleColour, String desc, Click click) {
        Component label = icon.append(txt("  ", Ui.WHITE)).append(txt(title, titleColour));
        int room = Math.max(8, 46 - title.length());
        if (desc != null && !desc.isEmpty()) label = label.append(txt("   " + cut(desc, room), Ui.DIM));
        if (click != null) label = label.append(txt("   >", Ui.GREY));
        return button(viewer, label, desc == null || desc.isEmpty() ? null : txt(desc, Ui.GREY), ROW_W, click);
    }
    private ActionButton note(String text) { return ActionButton.create(txt(text, Ui.DIM), null, ROW_W, null); }

    /** The Armies tab: pick a size and difficulty, then raise an army or start a war. */
    public void armies(Player p, Component toast) { p.showDialog(armiesDialog(p.getUniqueId(), toast)); }

    public Dialog armiesDialog(UUID viewer, Component toast) {
        List<DialogInput> inputs = List.of(
            DialogInput.numberRange("size", txt("Army size", Ui.WHITE), 5f, 200f).step(5f).initial(25f).width(ROW_W).build(),
            DialogInput.bool("hard", txt("Hard bots", Ui.WHITE)).initial(false).build());
        List<ActionButton> right = new ArrayList<>();
        for (ArmyType type : ArmyType.ALL)
            right.add(row(viewer, icon(type.icon(), "⚔", accent()), type.label(), Ui.WHITE, type.description(), (pl, v) -> armyAction(pl, () -> {
                int n = BotMods.raise(hb, type, size(v), tier(v), type.id() + "-" + pl.getName(), pl.getUniqueId(), BotMods.front(pl, 4), pl.getLocation().getDirection());
                return type.label() + ": " + n + " soldiers";
            })));
        for (String[] pair : new String[][]{{"null", "clown"}, {"kingdom", "slayers"}, {"spears", "archers"}}) {
            ArmyType a = ArmyType.get(pair[0]), b = ArmyType.get(pair[1]);
            right.add(row(viewer, icon("TNT", "✦", Ui.WARN), "War: " + a.label() + " vs " + b.label(), Ui.WHITE, "both sides, same size", (pl, v) ->
                armyAction(pl, () -> BotMods.war(hb, pl, a, b, size(v), tier(v)) + " bots at war")));
        }
        right.add(row(viewer, "◎", "Follow me", "your bots follow you", Ui.ON, (pl, v) -> armyAction(pl, () -> {
            int n = 0;
            for (Bot b : hb.bots.all()) if (pl.getUniqueId().equals(b.owner)) { b.follow = true; b.stay = false; b.walkTo = null; n++; }
            return n + " following";
        })));
        right.add(row(viewer, "✕", "Dismiss all armies", "removes every bot", Ui.BAD, (pl, v) -> armyAction(pl, () -> "Removed " + (hb.bots.removeAll() + hb.vex.killAll()) + " bots")));
        String sub = hb.bots.count() + " / " + hb.bots.maxBots + " bots · AI " + String.format(Locale.ROOT, "%.2f", hb.bots.averageTickMs()) + " ms per tick";
        return dialog(icon("IRON_SWORD", "⚔", accent()).append(txt(" Armies", Ui.WHITE).decorate(TextDecoration.BOLD)), header(sub, toast), inputs, sidebar(viewer, "armies"), right);
    }

    private static int size(io.papermc.paper.dialog.DialogResponseView v) {
        Float f = v.getFloat("size");
        return f == null ? 25 : Math.round(f);
    }
    private static Bot.Tier tier(io.papermc.paper.dialog.DialogResponseView v) { return Boolean.TRUE.equals(v.getBoolean("hard")) ? Bot.Tier.HARD : Bot.Tier.NORMAL; }

    /** Errors and results show on the page itself, never in chat. */
    private void armyAction(Player p, java.util.function.Supplier<String> action) {
        try { armies(p, txt(action.get(), Ui.ON)); }
        catch (IllegalStateException | IllegalArgumentException e) { armies(p, txt(String.valueOf(e.getMessage()), Ui.BAD)); }
    }

    /** The Scripted tab: vanilla-look toggles, Null behavior, scene freezes, squads and dramatic cues for scripted SMPs. */
    public void scripted(Player p, Component toast) { p.showDialog(scriptedDialog(p.getUniqueId(), toast)); }

    public Dialog scriptedDialog(UUID viewer, Component toast) {
        TextColor a = accent();
        boolean vanilla = hb.bots.vanillaLook;
        boolean aggro = hb.bots.nullAggroClose;
        boolean passive = hb.bots.nullPassive;
        boolean frozen = hb.bots.frozen;
        List<DialogInput> inputs = List.of(
            DialogInput.numberRange("null_radius", txt("Null aggro range (blocks)", Ui.WHITE), 8f, 64f).step(4f).initial((float) hb.bots.nullAggroRadius).width(ROW_W).build(),
            DialogInput.text("cue_title", txt("Optional scene title cue", Ui.GREY)).width(ROW_W).maxLength(64).build(),
            DialogInput.text("voice_player", txt("Voice target player (any player)", Ui.GREY)).width(ROW_W).maxLength(32).build()
        );
        List<ActionButton> right = new ArrayList<>();
        boolean hideTab = hb.hideTabList;
        right.add(row(viewer, icon("SPYGLASS", hideTab ? "●" : "○", hideTab ? Ui.ON : Ui.OFF),
            "Hide tab list: " + (hideTab ? "ON" : "OFF"), Ui.WHITE, "hides players from the TAB list while keeping them visible", (pl, v) -> {
                hb.hideTabList = !hb.hideTabList;
                hb.getConfig().set("scripted.hide_tab_list", hb.hideTabList);
                hb.saveConfig();
                hb.applyAllTabVisibility();
                scripted(pl, txt("Tab list is now " + (hb.hideTabList ? "HIDDEN." : "VISIBLE."), Ui.ON));
            }));
        var curInvisVoice = dev.arena.homebase.common.VoicePresets.get(hb.voice.invisPreset());
        right.add(row(viewer, icon("SCULK_SENSOR", "♪", curInvisVoice == dev.arena.homebase.common.VoicePresets.OFF ? Ui.OFF : a),
            "Invis voice: " + curInvisVoice.label(), Ui.WHITE, curInvisVoice.description() + " (click to cycle 8 presets)", (pl, v) -> {
                var next = dev.arena.homebase.common.VoicePresets.next(hb.voice.invisPreset());
                hb.voice.setInvisPreset(next.id());
                scripted(pl, txt("Invisible player voice: " + next.label() + " (" + next.description() + ")"
                    + (hb.voice.svcInstalled() ? "" : " · needs Simple Voice Chat for live audio"), Ui.ON));
            }));
        String pickedId = playerVoicePick.getOrDefault(viewer, "deep");
        var pickedPreset = dev.arena.homebase.common.VoicePresets.get(pickedId);
        right.add(row(viewer, icon("NOTE_BLOCK", "♪", a),
            "Player voice preset: " + pickedPreset.label(), Ui.WHITE, pickedPreset.description() + " (click to cycle)", (pl, v) -> {
                var next = dev.arena.homebase.common.VoicePresets.next(pickedId);
                playerVoicePick.put(viewer, next.id());
                scripted(pl, txt("Selected player voice preset: " + next.label() + " · " + next.description(), Ui.ON));
            }));
        right.add(row(viewer, icon("AMETHYST_CLUSTER", "♪", Ui.ON),
            "Apply voice to player", Ui.WHITE, "applies selected preset to typed player (visible or invis)", (pl, v) -> {
                String who = v.getText("voice_player");
                Player target = (who == null || who.isBlank()) ? pl : Bukkit.getPlayerExact(who.trim());
                if (target == null) { scripted(pl, txt("Player not online: " + who, Ui.BAD)); return; }
                hb.voice.setPlayerPreset(target.getUniqueId(), pickedPreset.id());
                scripted(pl, txt(target.getName() + " voice -> " + pickedPreset.label()
                    + (hb.voice.svcInstalled() ? "." : " (needs Simple Voice Chat for live audio)."), Ui.ON));
            }));
        right.add(row(viewer, icon("BARRIER", "✕", Ui.WARN),
            "Clear player voice", Ui.WHITE, "resets typed player (or you) back to normal voice", (pl, v) -> {
                String who = v.getText("voice_player");
                Player target = (who == null || who.isBlank()) ? pl : Bukkit.getPlayerExact(who.trim());
                if (target == null) { scripted(pl, txt("Player not online: " + who, Ui.BAD)); return; }
                hb.voice.clearPlayer(target.getUniqueId());
                scripted(pl, txt("Cleared voice override for " + target.getName() + ".", Ui.ON));
            }));
        if (hb.crowd != null) {
            boolean killable = hb.crowd.blastsKill();
            right.add(row(viewer, icon("TNT", killable ? "●" : "○", killable ? Ui.ON : Ui.OFF),
                "Crowd blasts kill: " + (killable ? "ON" : "OFF"), Ui.WHITE, "lets nukes/explosions/hits kill /bot crowd bots in O(1)", (pl, v) -> {
                    hb.crowd.setBlastsKill(!hb.crowd.blastsKill());
                    scripted(pl, txt("Crowd blasts kill: " + (hb.crowd.blastsKill() ? "ON" : "OFF (invulnerable)") + ".", Ui.ON));
                }));
            boolean dmsg = hb.crowd.deathMessages();
            right.add(row(viewer, icon("SKELETON_SKULL", dmsg ? "●" : "○", dmsg ? Ui.ON : Ui.OFF),
                "Crowd death msgs: " + (dmsg ? "ON" : "OFF"), Ui.WHITE, "posts batched death messages when crowd bots die", (pl, v) -> {
                    hb.crowd.setDeathMessages(!hb.crowd.deathMessages());
                    scripted(pl, txt("Crowd death messages: " + (hb.crowd.deathMessages() ? "ON (auto-batched)" : "OFF") + ".", Ui.ON));
                }));
        }
        right.add(row(viewer, icon("NAME_TAG", vanilla ? "●" : "○", vanilla ? Ui.ON : Ui.OFF),
            "Vanilla look: " + (vanilla ? "ON" : "OFF"), Ui.WHITE, "plain white names, no subtitles or colored tab suffixes", (pl, v) -> {
                hb.bots.vanillaLook = !hb.bots.vanillaLook;
                hb.getConfig().set("scripted.vanilla_look", hb.bots.vanillaLook);
                hb.saveConfig();
                hb.refreshAllNames();
                scripted(pl, txt("Vanilla look " + (hb.bots.vanillaLook ? "enabled (plain vanilla names)." : "disabled (colored debug names)."), Ui.ON));
            }));
        right.add(row(viewer, icon("ENDER_EYE", aggro ? "●" : "○", aggro ? Ui.ON : Ui.OFF),
            "Null attack nearby: " + (aggro ? "ON" : "OFF"), Ui.WHITE, "Null aggro any non-exempt survival player in range", (pl, v) -> {
                hb.bots.nullAggroClose = !hb.bots.nullAggroClose;
                Float r = v.getFloat("null_radius");
                if (r != null) hb.bots.nullAggroRadius = r;
                hb.getConfig().set("scripted.null_aggro_close", hb.bots.nullAggroClose);
                hb.getConfig().set("scripted.null_aggro_radius", hb.bots.nullAggroRadius);
                hb.saveConfig();
                scripted(pl, txt("Null attack nearby: " + (hb.bots.nullAggroClose ? "ON" : "OFF") + " (" + (int) hb.bots.nullAggroRadius + " blocks).", Ui.ON));
            }));
        right.add(row(viewer, icon("WHITE_BANNER", passive ? "●" : "○", passive ? Ui.WARN : Ui.OFF),
            "Null passive (cutscene): " + (passive ? "ON" : "OFF"), Ui.WHITE, "stops Null attacking while filming dialogue", (pl, v) -> {
                hb.bots.nullPassive = !hb.bots.nullPassive;
                hb.getConfig().set("scripted.null_passive", hb.bots.nullPassive);
                hb.saveConfig();
                if (hb.bots.nullPassive) for (Bot b : hb.bots.all()) if (b.arch == Bot.Arch.NULL) b.target = null;
                scripted(pl, txt("Null cutscene mode: " + (hb.bots.nullPassive ? "PASSIVE" : "HOSTILE") + ".", Ui.ON));
            }));
        right.add(row(viewer, icon("PACKED_ICE", frozen ? "●" : "○", frozen ? Ui.WARN : Ui.OFF),
            "Freeze all bots: " + (frozen ? "ON" : "OFF"), Ui.WHITE, "holds every bot in place for dialogue/shots", (pl, v) -> {
                hb.bots.frozen = !hb.bots.frozen;
                scripted(pl, txt(hb.bots.frozen ? "All bots frozen in place." : "All bots unfrozen.", Ui.ON));
            }));
        right.add(row(viewer, icon("NETHERITE_SWORD", "⚔", a), "Spawn Null squad (5)", Ui.WHITE, "5 black-skinned Null ahead of you", (pl, v) -> scriptedAction(pl, () -> {
            int n = BotMods.raise(hb, ArmyType.get("null"), 5, Bot.Tier.HARD, "null-" + pl.getName(), pl.getUniqueId(), BotMods.front(pl, 8), pl.getLocation().getDirection());
            return "Spawned " + n + " Null.";
        })));
        right.add(row(viewer, icon("REDSTONE", "⚔", a), "Spawn Clown squad (5)", Ui.WHITE, "5 clowns with normal player names", (pl, v) -> scriptedAction(pl, () -> {
            int n = BotMods.raise(hb, ArmyType.get("clown"), 5, Bot.Tier.NORMAL, "clown-" + pl.getName(), pl.getUniqueId(), BotMods.front(pl, 4), pl.getLocation().getDirection());
            return "Spawned " + n + " clowns.";
        })));
        boolean clownUtil = hb.bots.clownUtilities;
        right.add(row(viewer, icon("COBWEB", clownUtil ? "●" : "○", clownUtil ? Ui.WARN : Ui.OFF),
            "Clown lava/cobwebs: " + (clownUtil ? "ON" : "OFF"), Ui.WHITE, "OFF = clowns attack normally without spamming lava/cobwebs", (pl, v) -> {
                hb.bots.clownUtilities = !hb.bots.clownUtilities;
                hb.getConfig().set("scripted.clown_utilities", hb.bots.clownUtilities);
                hb.saveConfig();
                scripted(pl, txt("Clown lava/cobwebs: " + (hb.bots.clownUtilities ? "ON" : "OFF (normal melee)") + ".", Ui.ON));
            }));
        right.add(row(viewer, icon("ENDER_PEARL", "✦", a), "Ambush behind me (3 Null)", Ui.WHITE, "spawns 3 Null behind you with portal burst", (pl, v) -> scriptedAction(pl, () -> {
            org.bukkit.util.Vector back = pl.getLocation().getDirection().setY(0).multiply(-1);
            if (back.lengthSquared() < 1e-4) back = new org.bukkit.util.Vector(0, 0, -1);
            Location behind = pl.getLocation().add(back.normalize().multiply(4));
            behind.setY(BotMods.standY(behind, pl.getLocation().getY()));
            pl.getWorld().spawnParticle(Particle.PORTAL, behind.clone().add(0, 1, 0), 80, 0.5, 1, 0.5, 0.6);
            int n = BotMods.raise(hb, ArmyType.get("null"), 3, Bot.Tier.HARD, "null-ambush-" + pl.getName(), null, behind, back);
            return "Ambush! " + n + " Null spawned behind you.";
        })));
        right.add(row(viewer, icon("LIGHTNING_ROD", "⚡", Ui.WARN), "Cue: Lightning flash", Ui.WHITE, "harmless lightning bolt effect at your look spot", (pl, v) -> {
            org.bukkit.block.Block hit = pl.getTargetBlockExact(80);
            Location at = hit == null ? pl.getLocation() : hit.getLocation().add(0.5, 1, 0.5);
            pl.getWorld().strikeLightningEffect(at);
            scripted(pl, txt("Lightning cue fired.", Ui.ON));
        }));
        right.add(row(viewer, icon("ENDER_EYE", "✦", a), "Cue: Null portal burst", Ui.WHITE, "silent purple portal particle burst around you", (pl, v) -> {
            pl.getWorld().spawnParticle(Particle.REVERSE_PORTAL, pl.getLocation().add(0, 1, 0), 120, 2.5, 1.2, 2.5, 0.15);
            scripted(pl, txt("Portal burst cue played.", Ui.ON));
        }));
        right.add(row(viewer, icon("PAPER", "T", a), "Cue: Show title to all", Ui.WHITE, "shows the title text box above in plain white", (pl, v) -> {
            String t = v.getText("cue_title");
            if (t == null || t.isBlank()) { scripted(pl, txt("Type a scene title above first.", Ui.WARN)); return; }
            for (Player o : Bukkit.getOnlinePlayers()) o.showTitle(net.kyori.adventure.title.Title.title(Component.text(t), Component.empty()));
            scripted(pl, txt("Title cue shown.", Ui.ON));
        }));
        right.add(row(viewer, icon("AMETHYST_SHARD", "◎", a), "Spawn Live Mirror (exact move)", Ui.WHITE, "mirrors your exact movement live every tick", (pl, v) -> scriptedAction(pl, () -> {
            var mods = hb.modules.get("bot_armies", BotMods.Bots.class);
            if (mods == null || mods.mirrors() == null) return "Enable Bot Armies first.";
            mods.mirrors().startLiveMirror(pl, Bot.Arch.NULL);
            return "Live Mirror spawned — it copies your exact movement every tick.";
        })));
        right.add(row(viewer, icon("CLOCK", "⟳", Ui.ON), "Refresh all nametags", Ui.WHITE, "re-applies current Vanilla Look setting to players & bots", (pl, v) -> {
            hb.refreshAllNames();
            scripted(pl, txt("Refreshed all player and bot nametags.", Ui.ON));
        }));
        right.add(row(viewer, "✕", "Dismiss all bots", "removes every bot & queued spawn", Ui.BAD, (pl, v) -> scriptedAction(pl, () -> "Removed " + (hb.bots.removeAll() + hb.vex.killAll()) + " bots.")));
        String sub = "Vanilla look " + (vanilla ? "ON" : "OFF") + " · Null aggro " + (passive ? "PASSIVE" : aggro ? (int) hb.bots.nullAggroRadius + "m" : "GUARD") + " · " + (frozen ? "FROZEN" : hb.bots.count() + " bots active");
        return dialog(icon("WRITABLE_BOOK", "✎", a).append(txt(" Scripted", Ui.WHITE).decorate(TextDecoration.BOLD)), header(sub, toast), inputs, sidebar(viewer, "scripted"), right);
    }

    private void scriptedAction(Player p, java.util.function.Supplier<String> action) {
        try { scripted(p, txt(action.get(), Ui.ON)); }
        catch (IllegalStateException | IllegalArgumentException e) { scripted(p, txt(String.valueOf(e.getMessage()), Ui.BAD)); }
    }

    /** The Maps tab: built-in builds, then whatever is in plugins/Homebase/maps, 20 per page. */
    public void maps(Player p, Component toast, int page) {
        if (hb.maps.found() == null) {
            hb.maps.scan(list -> { if (p.isOnline()) maps(p, null, 0); });
            p.showDialog(mapsDialog(p.getUniqueId(), txt("Scanning your map packs...", Ui.WARN), 0));
            return;
        }
        p.showDialog(mapsDialog(p.getUniqueId(), toast, page));
    }

    public Dialog mapsDialog(UUID viewer, Component toast, int page) {
        List<String[]> all = new ArrayList<>();
        for (String id : Maps.BUILT_IN) all.add(new String[]{id, "built in · pasted at your feet", "BRICKS"});
        List<MapPack.Found> found = hb.maps.found();
        if (found != null) for (MapPack.Found f : found) all.add(f.kind() == MapPack.Kind.WORLD
            ? new String[]{f.id(), "world · opens and teleports you", "GRASS_BLOCK"} : new String[]{f.id(), "schematic · pasted at your feet", "BRICKS"});
        int pages = Math.max(1, (all.size() + 19) / 20), shown = Math.max(0, Math.min(page, pages - 1));
        List<ActionButton> right = new ArrayList<>();
        for (String[] m : all.subList(shown * 20, Math.min(all.size(), shown * 20 + 20)))
            right.add(row(viewer, icon(m[2], "▦", accent()), m[0], Ui.WHITE, m[1], (pl, v) ->
                hb.maps.load(pl, m[0], text -> maps(pl, txt(text, Ui.WARN), shown))));
        if (shown > 0) right.add(row(viewer, "‹", "Previous page", "", Ui.GREY, (pl, v) -> maps(pl, null, shown - 1)));
        if (shown < pages - 1) right.add(row(viewer, "›", "Next page", "", Ui.GREY, (pl, v) -> maps(pl, null, shown + 1)));
        right.add(row(viewer, "⟳", "Rescan maps folder", "after adding zips", Ui.ON, (pl, v) -> hb.maps.scan(list -> maps(pl, txt(list.size() + " maps found", Ui.ON), 0))));
        String sub = found == null || found.isEmpty() ? "Put map zips or schematics in plugins/Homebase/maps" : found.size() + " from your packs · page " + (shown + 1) + " of " + pages;
        return dialog(icon("FILLED_MAP", "▦", accent()).append(txt(" Maps", Ui.WHITE).decorate(TextDecoration.BOLD)), header(sub, toast), List.of(), sidebar(viewer, "maps"), right);
    }

    private List<ActionButton> sidebar(UUID viewer, String selected) {
        TextColor a = accent();
        List<ActionButton> out = new ArrayList<>();
        out.add(button(viewer, icon("OAK_DOOR", "⌂", a).append(txt(" Homebase", Ui.WHITE).decorate(TextDecoration.BOLD)), txt("Home", Ui.GREY), SIDE_W, (p, v) -> home(p, null)));
        out.add(side(viewer, icon("COMPASS", "⌂", selected.equals("home") ? a : Ui.GREY), "Home", null, selected.equals("home"), (p, v) -> home(p, null)));
        out.add(side(viewer, icon("IRON_SWORD", "⚔", selected.equals("armies") ? a : Ui.GREY), "Armies", ArmyType.ALL.size(), selected.equals("armies"), (p, v) -> armies(p, null)));
        out.add(side(viewer, icon("WRITABLE_BOOK", "✎", selected.equals("scripted") ? a : Ui.GREY), "Scripted", null, selected.equals("scripted"), (p, v) -> scripted(p, null)));
        out.add(side(viewer, icon("FILLED_MAP", "▦", selected.equals("maps") ? a : Ui.GREY), "Maps", null, selected.equals("maps"), (p, v) -> maps(p, null, 0)));
        for (Feature.Cat c : Feature.Cat.values()) {
            if (c == Feature.Cat.BOSSES) continue;
            Integer count = c == Feature.Cat.KITS ? hb.kits.count() : hb.registry.in(c).size();
            Click go = c == Feature.Cat.KITS ? (p, v) -> kits(p, null, 0) : (p, v) -> category(p, c, null);
            out.add(side(viewer, icon(c.material, c.icon, selected.equals(c.name()) ? a : Ui.GREY), c.label, count, selected.equals(c.name()), go));
        }
        boolean bossesBuilt = hb.registry.in(Feature.Cat.BOSSES).stream().anyMatch(Feature::implemented);
        if (bossesBuilt) out.add(side(viewer, icon("NETHER_STAR", "☠", selected.equals("BOSSES") ? a : Ui.GREY), "Bosses", hb.registry.in(Feature.Cat.BOSSES).size(), selected.equals("BOSSES"),
            (p, v) -> category(p, Feature.Cat.BOSSES, null)));
        else out.add(button(viewer, txt("☠ Bosses ", Ui.SOON).append(txt("[locked]", Ui.SOON)), txt("Locked · Coming soon", Ui.GREY), SIDE_W, (p, v) -> category(p, Feature.Cat.BOSSES, null)));
        return out;
    }
    private ActionButton side(UUID viewer, Component icon, String label, Integer count, boolean selected, Click c) {
        TextColor a = accent();
        Component l = txt(selected ? "▍" : " ", a).append(icon).append(txt(" " + label, selected ? a : Ui.WHITE));
        if (count != null) l = l.append(txt("  " + count, selected ? a : Ui.DIM));
        return button(viewer, l, null, SIDE_W, c);
    }

    /**
     * Two columns (sidebar | rows). afterAction NONE keeps the current page on screen while the server builds the
     * next one, so players never see Minecraft's "Waiting for response" screen.
     */
    private Dialog dialog(Component title, List<DialogBody> body, List<DialogInput> inputs, List<ActionButton> left, List<ActionButton> right) {
        List<ActionButton> grid = new ArrayList<>();
        int rows = Math.max(left.size(), right.size());
        for (int n = 0; n < rows; n++) {
            grid.add(n < left.size() ? left.get(n) : blank(SIDE_W));
            grid.add(n < right.size() ? right.get(n) : blank(ROW_W));
        }
        ActionButton close = ActionButton.create(txt("✕", Ui.GREY), txt("Close", Ui.GREY), 40, null);
        return Dialog.create(b -> b.empty()
            .base(DialogBase.builder(title).canCloseWithEscape(true).pause(false)
                .afterAction(DialogBase.DialogAfterAction.NONE).body(body).inputs(inputs).build())
            .type(DialogType.multiAction(grid).columns(2).exitAction(close).build()));
    }

    private List<DialogBody> header(String subtitle, Component toast) {
        List<DialogBody> body = new ArrayList<>();
        if (toast != null) body.add(DialogBody.plainMessage(toast, 420));
        body.add(DialogBody.plainMessage(txt(subtitle, Ui.GREY), 420));
        return body;
    }

    private String subtitle() {
        return "Homebase " + HomebasePlugin.VERSION + " · " + hb.enabledCount() + " of " + hb.registry.size() + " features on · TPS " + Ui.tps();
    }

    // ---------- favourites ----------
    private List<String> favs(UUID id) { return hb.store.getList("favorites." + id); }
    private void toggleFav(UUID id, String fid) {
        List<String> l = favs(id);
        if (!l.remove(fid)) l.add(fid);
        hb.store.set("favorites." + id, l);
    }

    // ---------- pages ----------
    public void home(Player p) { home(p, null); }
    public void home(Player p, Component toast) { p.showDialog(homeDialog(p.getUniqueId(), toast)); }

    public Dialog homeDialog(UUID viewer, Component toast) {
        TextColor a = accent();
        List<ActionButton> right = new ArrayList<>();
        right.add(row(viewer, icon("SPYGLASS", "⌕", a), "Search features", Ui.WHITE, "type above, then click", (p, v) -> {
            String q = v.getText("search");
            if (q == null || q.isBlank()) { home(p, txt("Type something in the search box first.", Ui.WARN)); return; }
            search(p, q);
        }));
        right.add(row(viewer, icon("OAK_DOOR", "⌂", a), "Homebase " + HomebasePlugin.VERSION, Ui.WHITE, "Everything your server needs, all in one homebase.", (p, v) -> about(p)));
        right.add(row(viewer, icon("PAINTING", "✎", a), "Menu Look", Ui.WHITE, "menu colours, SMP items' pictures, menu position", (p, v) -> menuLook(p, null)));
        right.add(row(viewer, icon("NETHER_STAR", "☆", a), "Add favorites", Ui.WHITE, "star features or settings", (p, v) -> favorites(p)));
        List<String> favs = viewer == null ? List.of() : favs(viewer);
        if (favs.isEmpty()) right.add(note("      No favorites yet"));
        for (String id : favs) {
            Feature f = hb.registry.get(id);
            if (f != null) right.add(row(viewer, icon(f.icon, "★", Ui.WARN), f.name, Ui.WHITE, status(f), (p, v) -> feature(p, f, null)));
        }
        right.add(row(viewer, icon("BUNDLE", "▣", a), "Kits", Ui.WHITE, hb.kits.count() + " kits · preview, give, save your own", (p, v) -> kits(p, null, 0)));
        right.add(row(viewer, icon("RECOVERY_COMPASS", "◎", a), "Look up", Ui.WHITE, "a player's trust list, cooldowns, SMP-mode state", (p, v) -> lookup(p, null)));
        right.add(row(viewer, icon("BOOK", "?", a), "Help", Ui.WHITE, "/homebase · this panel", (p, v) -> help(p)));
        right.add(row(viewer, icon("CLOCK", "⟳", a), "Reload", Ui.WHITE, "re-read config.yml after a hand edit", (p, v) -> { hb.reloadAll(); home(p, txt("Reloaded config.yml.", Ui.ON)); }));
        List<DialogInput> inputs = List.of(DialogInput.text("search", txt("⌕ Search features", Ui.GREY)).width(ROW_W + SIDE_W).maxLength(64).build());
        return dialog(txt("Home", Ui.WHITE).decorate(TextDecoration.BOLD), header(subtitle(), toast), inputs, sidebar(viewer, "home"), right);
    }

    private String status(Feature f) {
        if (!f.implemented()) return "Coming soon";
        return hb.modules.running(f.id) ? "On" : "Off";
    }
    private String glyph(Feature f) { return !f.implemented() ? "◌" : hb.modules.running(f.id) ? "●" : "○"; }
    private TextColor glyphColour(Feature f) { return !f.implemented() ? Ui.SOON : hb.modules.running(f.id) ? Ui.ON : Ui.OFF; }

    public void category(Player p, Feature.Cat c, Component toast) { p.showDialog(categoryDialog(p.getUniqueId(), c, toast)); }

    public Dialog categoryDialog(UUID viewer, Feature.Cat c, Component toast) {
        List<Feature> list = hb.registry.in(c);
        long on = list.stream().filter(f -> hb.modules.running(f.id)).count();
        long built = list.stream().filter(Feature::implemented).count();
        List<ActionButton> right = new ArrayList<>();
        if (c == Feature.Cat.PLUGINS)
            right.add(row(viewer, icon("COMPARATOR", "⚖", accent()), "Stacking rules", Ui.WHITE, "how SMP modes combine", (p, v) -> feature(p, FeatureRegistry.STACKING, null)));
        if (c == Feature.Cat.KITS)
            right.add(row(viewer, icon("BUNDLE", "▣", accent()), "Open the kit library", Ui.WHITE, hb.kits.count() + " kits", (p, v) -> kits(p, null, 0)));
        for (Feature f : list) right.add(featureRow(viewer, f, f.implemented() ? f.description : "Coming soon"));
        String sub = list.size() == built ? on + " of " + list.size() + " on"
            : c == Feature.Cat.BOSSES && built == 0 ? "Bosses are locked · Coming soon in a later version"
            : on + " of " + list.size() + " on · " + built + " built · " + (list.size() - built) + " coming soon";
        return dialog(icon(c.material, c.icon, accent()).append(txt(" " + c.label, Ui.WHITE).decorate(TextDecoration.BOLD)), header(sub, toast), List.of(), sidebar(viewer, c.name()), right);
    }

    /** A feature row: its item picture, name (dimmed when not built), a coloured on/off dot and its description. */
    private ActionButton featureRow(UUID viewer, Feature f, String desc) {
        Component icon = icon(f.icon, glyph(f), glyphColour(f));
        Component label = icon.append(txt("  ", Ui.WHITE)).append(txt(f.name, f.implemented() ? (f.cat == Feature.Cat.PLUGINS ? colour(f) : Ui.WHITE) : Ui.SOON))
            .append(txt(" " + glyph(f), glyphColour(f)));
        label = label.append(txt("   " + cut(desc, Math.max(8, 44 - f.name.length())), Ui.DIM)).append(txt("   >", Ui.GREY));
        return button(viewer, label, txt(f.description + (f.implemented() ? "" : " · Coming soon"), Ui.GREY), ROW_W, (p, v) -> feature(p, f, null));
    }

    public void feature(Player p, Feature f, Component toast) { p.showDialog(featureDialog(p.getUniqueId(), f, toast)); }

    public Dialog featureDialog(UUID viewer, Feature f, Component toast) {
        TextColor col = colour(f);
        boolean stacking = f == FeatureRegistry.STACKING;
        List<DialogBody> body = new ArrayList<>();
        if (toast != null) body.add(DialogBody.plainMessage(toast, 420));
        body.add(DialogBody.plainMessage(txt(f.description, Ui.GREY), 420));
        if (!f.implemented() && !stacking) {
            body.add(DialogBody.plainMessage(txt(f.locked() ? "Locked · Coming soon. Not built yet, so it has no switch." : "Coming soon. Not built yet, so it has no switch.", Ui.WARN), 420));
        } else if (!stacking) {
            boolean on = hb.modules.running(f.id);
            body.add(DialogBody.plainMessage(txt(on ? "● On" : "○ Off", on ? Ui.ON : Ui.OFF), 420));
        }
        if (f.cat == Feature.Cat.PLUGINS) {
            Set<String> ids = new LinkedHashSet<>(hb.resolver.ids());
            if (!stacking) ids.add(f.id);
            body.add(DialogBody.plainMessage(txt("Stacking with: " + (ids.isEmpty() ? "nothing" : String.join(", ", ids)), col), 420));
            for (String n : dev.arena.homebase.modes.Stacking.notes(ids, hb.settings.s(FeatureRegistry.STACKING, "health_owner"),
                hb.settings.i(FeatureRegistry.STACKING, "max_damage_percent"), hb.settings.b(FeatureRegistry.STACKING, "snowball_guard")))
                body.add(DialogBody.plainMessage(txt("• " + n, Ui.GREY), 420));
        }
        List<DialogInput> inputs = new ArrayList<>();
        if (f.implemented()) inputs.add(DialogInput.bool("enabled", txt("Enabled", col)).initial(hb.modules.running(f.id)).build());
        if (f.implemented() || stacking) for (Feature.Setting s : f.settings) inputs.add(input(f, s, col));
        List<ActionButton> right = new ArrayList<>();
        if (f.implemented() || stacking) right.add(row(viewer, "✔", "Save", "apply these settings now", Ui.ON, (p, v) -> save(p, f, v)));
        boolean fav = viewer != null && favs(viewer).contains(f.id);
        right.add(row(viewer, fav ? "★" : "☆", fav ? "Unfavourite" : "Favourite", fav ? "remove from Home" : "pin to Home", Ui.WARN, (p, v) -> { toggleFav(p.getUniqueId(), f.id); feature(p, f, null); }));
        if (hb.modules.running(f.id) || stacking) for (Extra e : extras.getOrDefault(f.id, List.of()))
            right.add(row(viewer, "➤", e.label(), e.tooltip(), col, (p, v) -> { e.click().run(p, v); if (!e.label().endsWith("›")) feature(p, f, txt("Done: " + e.label(), Ui.ON)); }));
        if (f.cat == Feature.Cat.PLUGINS && hb.modules.running(f.id)) {
            for (String g : hb.givers.keySet()) if (g.startsWith(f.id + "_"))
                right.add(row(viewer, "✚", "Give " + g.substring(f.id.length() + 1).replace('_', ' '), "into your inventory", col, (p, v) -> { p.performCommand("homebase give " + g); feature(p, f, txt("Given.", Ui.ON)); }));
        }
        right.add(row(viewer, "‹", "Back", f.cat.label, Ui.GREY, (p, v) -> category(p, f.cat, null)));
        return dialog(txt(f.cat.label + " › ", Ui.GREY).append(txt(f.name, col).decorate(TextDecoration.BOLD)), body, inputs, sidebar(viewer, f.cat.name()), right);
    }

    private DialogInput input(Feature f, Feature.Setting s, TextColor col) {
        Component label = txt(s.label(), Ui.WHITE);
        return switch (s.kind()) {
            case BOOL -> DialogInput.bool(s.key(), label).initial(hb.settings.b(f, s.key())).build();
            case INT -> (s.max() - s.min()) <= 600
                ? DialogInput.numberRange(s.key(), label, s.min(), s.max()).width(ROW_W).step(1f).initial((float) hb.settings.i(f, s.key())).build()
                : DialogInput.text(s.key(), label).width(ROW_W).maxLength(12).initial(String.valueOf(hb.settings.i(f, s.key()))).build();
            case CHOICE -> {
                String cur = hb.settings.s(f, s.key());
                List<SingleOptionDialogInput.OptionEntry> opts = new ArrayList<>();
                for (String o : s.options()) opts.add(SingleOptionDialogInput.OptionEntry.create(o, txt(o, Ui.WHITE), o.equals(cur)));
                yield DialogInput.singleOption(s.key(), label, opts).width(ROW_W).build();
            }
            case TEXT -> DialogInput.text(s.key(), label).width(ROW_W + SIDE_W).maxLength(1024).initial(hb.settings.s(f, s.key())).build();
        };
    }

    private void save(Player p, Feature f, DialogResponseView v) {
        for (Feature.Setting s : f.settings) {
            Object value = switch (s.kind()) {
                case BOOL -> v.getBoolean(s.key());
                case INT -> {
                    Float fl = v.getFloat(s.key());
                    yield fl != null ? HomebasePlugin.coerce(s, String.valueOf(fl)) : v.getText(s.key()) == null ? null : HomebasePlugin.coerce(s, v.getText(s.key()));
                }
                case CHOICE, TEXT -> v.getText(s.key());
            };
            if (value != null) hb.settings.set(f, s.key(), value);
        }
        Boolean on = f.implemented() ? v.getBoolean("enabled") : null;
        if (on != null) hb.settings.setEnabled(f, on);
        hb.settings.save();
        if (f == FeatureRegistry.STACKING) hb.resolver.refresh(); else hb.modules.apply(f);
        hb.onModulesChanged();
        feature(p, f, txt("Saved · " + f.name + (f.implemented() ? " is " + (hb.modules.running(f.id) ? "on" : "off") : ""), Ui.ON));
    }

    private void search(Player p, String q) {
        UUID viewer = p.getUniqueId();
        List<ActionButton> right = new ArrayList<>();
        List<Feature> found = hb.registry.search(q);
        for (Feature f : found) right.add(featureRow(viewer, f, f.cat.label + " · " + status(f)));
        for (String k : hb.kits.search(q)) right.add(row(viewer, icon("BUNDLE", "▣", accent()), k, Ui.WHITE, "Kit · " + hb.kits.summary(k), (pl, v) -> kit(pl, k, null)));
        if (right.isEmpty()) right.add(note("      Nothing matches \"" + q + "\""));
        right.add(row(viewer, "‹", "Back", "Home", Ui.GREY, (pl, v) -> home(pl, null)));
        List<DialogInput> inputs = List.of(DialogInput.text("search", txt("⌕ Search features", Ui.GREY)).width(ROW_W + SIDE_W).maxLength(64).initial(q).build());
        right.add(0, row(viewer, icon("SPYGLASS", "⌕", accent()), "Search again", Ui.WHITE, "edit the box above", (pl, v) -> { String n = v.getText("search"); if (n == null || n.isBlank()) home(pl, null); else search(pl, n); }));
        p.showDialog(dialog(txt("Search", Ui.WHITE).decorate(TextDecoration.BOLD), header(found.size() + " result(s) for \"" + q + "\"", null), inputs, sidebar(viewer, "home"), right));
    }

    private void about(Player p) {
        UUID viewer = p.getUniqueId();
        List<DialogBody> body = header(subtitle(), null);
        for (Feature.Cat c : Feature.Cat.values()) {
            List<Feature> l = hb.registry.in(c);
            body.add(DialogBody.plainMessage(txt(c.icon + " " + c.label + ": " + l.stream().filter(f -> hb.modules.running(f.id)).count() + " on / "
                + l.stream().filter(Feature::implemented).count() + " built / " + l.size() + " total", Ui.GREY), 420));
        }
        body.add(DialogBody.plainMessage(txt("SMP modes on: " + (hb.resolver.ids().isEmpty() ? "none" : String.join(", ", hb.resolver.ids())), Ui.GREY), 420));
        body.add(DialogBody.plainMessage(txt("Bots: " + hb.bots.count() + " · edits running: " + hb.edits.active() + " · MSPT " + String.format(Locale.ROOT, "%.1f", Bukkit.getAverageTickTime()), Ui.GREY), 420));
        body.add(DialogBody.plainMessage(txt("Storage: plugins/Homebase (config.yml, data.yml, logs, backups). No licence checks, no slot limits, no network calls unless you turn on Discord bridge or /skin lookups.", Ui.DIM), 420));
        p.showDialog(dialog(txt("Homebase " + HomebasePlugin.VERSION, accent()).decorate(TextDecoration.BOLD), body, List.of(), sidebar(viewer, "home"),
            List.of(row(viewer, "‹", "Back", "Home", Ui.GREY, (pl, v) -> home(pl, null)))));
    }

    private void menuLook(Player p, Component toast) {
        UUID viewer = p.getUniqueId();
        String cur = hb.getConfig().getString("menu.accent", "purple");
        List<SingleOptionDialogInput.OptionEntry> opts = new ArrayList<>();
        Ui.ACCENTS.forEach((name, col) -> opts.add(SingleOptionDialogInput.OptionEntry.create(name, txt(name, col), name.equals(cur))));
        List<DialogInput> inputs = List.of(
            DialogInput.singleOption("accent", txt("Menu colour", Ui.WHITE), opts).width(ROW_W).build(),
            DialogInput.bool("mode_colours", txt("SMP pages use each mode's colour", Ui.WHITE)).initial(hb.getConfig().getBoolean("menu.mode_colours", true)).build(),
            DialogInput.bool("pictures", txt("Item pictures next to every row", Ui.WHITE)).initial(pictures()).build());
        List<DialogBody> body = header("Menu colours, SMP items' pictures, menu position", toast);
        body.add(DialogBody.plainMessage(txt("SMP items' pictures: Items › SMP item pictures (" + (hb.modules.running("item_pictures") ? "on" : "off") + ").", Ui.GREY), 420));
        body.add(DialogBody.plainMessage(txt("Menu position: Coming soon. Minecraft always centres dialogs.", Ui.SOON), 420));
        List<ActionButton> right = List.of(
            row(viewer, "✔", "Save", "apply menu colour", Ui.ON, (pl, v) -> {
                String a = v.getText("accent");
                if (a != null && Ui.ACCENTS.containsKey(a)) hb.getConfig().set("menu.accent", a);
                Boolean mc = v.getBoolean("mode_colours");
                if (mc != null) hb.getConfig().set("menu.mode_colours", mc);
                Boolean pics = v.getBoolean("pictures");
                if (pics != null) hb.getConfig().set("menu.pictures", pics);
                hb.settings.save();
                menuLook(pl, txt("Saved.", Ui.ON));
            }),
            row(viewer, "‹", "Back", "Home", Ui.GREY, (pl, v) -> home(pl, null)));
        p.showDialog(dialog(txt("Menu Look", Ui.WHITE).decorate(TextDecoration.BOLD), body, inputs, sidebar(viewer, "home"), right));
    }

    private void favorites(Player p) {
        UUID viewer = p.getUniqueId();
        List<ActionButton> right = new ArrayList<>();
        for (String id : favs(viewer)) {
            Feature f = hb.registry.get(id);
            if (f != null) right.add(row(viewer, "★", f.name, "click to remove", Ui.WARN, (pl, v) -> { toggleFav(pl.getUniqueId(), f.id); favorites(pl); }));
        }
        for (Feature.Cat c : Feature.Cat.values())
            right.add(row(viewer, c.icon, "Browse " + c.label, "open a feature, then press ☆ Favourite", accent(), (pl, v) -> category(pl, c, null)));
        right.add(row(viewer, "‹", "Back", "Home", Ui.GREY, (pl, v) -> home(pl, null)));
        p.showDialog(dialog(txt("Favorites", Ui.WHITE).decorate(TextDecoration.BOLD), header("Starred features show up on Home", null), List.of(), sidebar(viewer, "home"), right));
    }

    private void lookup(Player p, String name) {
        UUID viewer = p.getUniqueId();
        List<DialogBody> body = header("A player's trust list, cooldowns and SMP-mode state", null);
        if (name != null && !name.isBlank()) {
            OfflinePlayer target = dev.arena.homebase.core.Platform.cached(name);
            if (target == null) body.add(DialogBody.plainMessage(txt("No player called " + name + " has joined this server.", Ui.BAD), 420));
            else for (String line : lookupLines(target)) body.add(DialogBody.plainMessage(txt(line, Ui.WHITE), 420));
        }
        List<DialogInput> inputs = List.of(DialogInput.text("player", txt("Player name", Ui.GREY)).width(ROW_W).maxLength(16).initial(name == null ? "" : name).build());
        List<ActionButton> right = List.of(
            row(viewer, "◎", "Look up", "type a name above", accent(), (pl, v) -> lookup(pl, v.getText("player"))),
            row(viewer, "‹", "Back", "Home", Ui.GREY, (pl, v) -> home(pl, null)));
        p.showDialog(dialog(txt("Look up", Ui.WHITE).decorate(TextDecoration.BOLD), body, inputs, sidebar(viewer, "home"), right));
    }

    public List<String> lookupLines(OfflinePlayer t) {
        List<String> out = new ArrayList<>();
        UUID id = t.getUniqueId();
        out.add((t.getName() == null ? id.toString() : t.getName()) + (t.isOnline() ? " · online" : " · offline"));
        List<String> trust = new ArrayList<>();
        for (String u : hb.store.getList(hb.store.p(id, "trust"))) {
            try { String n = Bukkit.getOfflinePlayer(UUID.fromString(u)).getName(); trust.add(n == null ? u : n); } catch (Exception ignored) {}
        }
        out.add("Trusts: " + (trust.isEmpty() ? "nobody" : String.join(", ", trust)));
        long tag = hb.tags.remaining(id);
        out.add("Combat tag: " + (tag > 0 ? Parse.human(tag) + " left" : "none"));
        Player p = t.getPlayer();
        if (p != null) {
            List<String> cds = new ArrayList<>();
            for (Material m : List.of(Material.ENDER_PEARL, Material.GOLDEN_APPLE, Material.TOTEM_OF_UNDYING, Material.WIND_CHARGE, Material.MACE, Material.CHORUS_FRUIT)) {
                int ticks = p.getCooldown(m);
                if (ticks > 0) cds.add(Bans.pretty(m) + " " + Parse.human(ticks * 50L));
            }
            out.add("Cooldowns: " + (cds.isEmpty() ? "none" : String.join(", ", cds)));
            out.add(String.format(Locale.ROOT, "Health: %.1f / %.1f", p.getHealth(), p.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH).getValue()));
            for (Mode m : hb.resolver.modes()) for (String s : m.state(p)) out.add(m.feature().name + ": " + s);
        } else out.add("Cooldowns and live SMP state show while the player is online.");
        return out;
    }

    private void help(Player p) {
        UUID viewer = p.getUniqueId();
        List<DialogBody> body = header("/homebase · this panel", null);
        for (String line : List.of("Click a category on the left, then a feature to switch it and change its settings.",
            "Coming soon entries aren't built yet, so they have no switch.",
            "Players only see /kit rules (rules, active modes and bans).",
            "/homebase help prints every command in chat.",
            "/homebase rollback restores an earlier config.yml.",
            "/homebase selftest runs the built-in checks on this server."))
            body.add(DialogBody.plainMessage(txt(line, Ui.WHITE), 420));
        p.showDialog(dialog(txt("Help", Ui.WHITE).decorate(TextDecoration.BOLD), body, List.of(), sidebar(viewer, "home"),
            List.of(row(viewer, "‹", "Back", "Home", Ui.GREY, (pl, v) -> { pl.performCommand("homebase help"); home(pl, null); }))));
    }

    /** Every gamerule as a toggle or number box, for one world (or all worlds). */
    public void gamerules(Player p, Component toast) { p.showDialog(gamerulesDialog(p.getUniqueId(), p.getWorld(), toast)); }

    public Dialog gamerulesDialog(UUID viewer, Component toast) { return gamerulesDialog(viewer, Bukkit.getWorlds().get(0), toast); }

    public Dialog gamerulesDialog(UUID viewer, World w, Component toast) {
        List<GameRule<?>> rules = Gr.all();
        List<DialogInput> inputs = new ArrayList<>();
        for (int n = 0; n < rules.size(); n++) {
            GameRule<?> r = rules.get(n);
            String cur = Gr.get(w, r);
            if (r.getType() == Boolean.class) inputs.add(DialogInput.bool("g" + n, txt(r.getName(), Ui.WHITE)).initial(Boolean.parseBoolean(cur)).build());
            else inputs.add(DialogInput.text("g" + n, txt(r.getName(), Ui.WHITE)).width(ROW_W).maxLength(11).initial(cur).build());
        }
        Feature f = hb.registry.get("gamerules");
        boolean all = hb.settings.b(f, "all_worlds");
        List<ActionButton> right = List.of(
            row(viewer, "✔", "Save gamerules", all ? "applies to every world" : "applies to " + w.getName(), Ui.ON, (pl, v) -> {
                int changed = 0;
                for (int n = 0; n < rules.size(); n++) {
                    GameRule<?> r = rules.get(n);
                    String val = r.getType() == Boolean.class ? String.valueOf(v.getBoolean("g" + n)) : v.getText("g" + n);
                    if (val == null || val.equals("null") || val.equals(Gr.get(pl.getWorld(), r))) continue;
                    for (World target : all ? Bukkit.getWorlds() : List.of(pl.getWorld())) if (Gr.set(target, r, val)) changed++;
                    hb.getConfig().set("features.gamerules.values." + r.getName().replace('.', '_').replace(':', '_'), val);
                    hb.getConfig().set("features.gamerules.names." + r.getName().replace('.', '_').replace(':', '_'), r.getName());
                }
                hb.settings.save();
                gamerules(pl, txt("Saved " + changed + " change(s).", Ui.ON));
            }),
            row(viewer, "‹", "Back", "Gamerules", Ui.GREY, (pl, v) -> feature(pl, f, null)));
        return dialog(txt("World › ", Ui.GREY).append(txt("Gamerules", accent()).decorate(TextDecoration.BOLD)),
            header(rules.size() + " gamerules · world " + w.getName(), toast), inputs, sidebar(viewer, Feature.Cat.WORLD.name()), right);
    }

    // ---------- kits area ----------
    private static final int KITS_PER_PAGE = 14;

    /** Kit library: group filters on top, then one row per kit with its picture, group and item count. */
    public void kits(Player p, String group, int page) { p.showDialog(kitsDialog(p.getUniqueId(), group, page, null)); }

    public Dialog kitsDialog(UUID viewer, String group, int page, Component toast) {
        TextColor a = accent();
        List<String> list = hb.kits.inGroup(group);
        int pages = Math.max(1, (list.size() + KITS_PER_PAGE - 1) / KITS_PER_PAGE);
        int pg = Math.max(0, Math.min(page, pages - 1));
        List<ActionButton> right = new ArrayList<>();
        right.add(row(viewer, icon("WRITABLE_BOOK", "✚", Ui.ON), "Save my inventory as a kit", Ui.WHITE, "type a name in the box above first", (pl, v) -> {
            String name = KitLibrary.clean(v.getText("kit_name"));
            hb.kits.save(name, pl);
            kit(pl, name, txt("Saved kit " + name + " from your inventory and ender chest.", Ui.ON));
        }));
        for (Feature f : hb.registry.in(Feature.Cat.KITS)) right.add(featureRow(viewer, f, f.description));
        StringBuilder filters = new StringBuilder();
        for (String g : hb.kits.groups()) {
            if (filters.length() > 0) filters.append(" · ");
            filters.append(g).append(' ').append(hb.kits.inGroup(g).size());
        }
        right.add(row(viewer, icon("HOPPER", "⚲", a), group == null ? "Showing: all kits" : "Showing: " + group, Ui.WHITE, "click to cycle · " + filters, (pl, v) -> {
            List<String> gs = hb.kits.groups();
            int at = group == null ? -1 : gs.indexOf(group);
            kits(pl, at + 1 >= gs.size() ? null : gs.get(at + 1), 0);
        }));
        for (String k : list.subList(pg * KITS_PER_PAGE, Math.min(list.size(), (pg + 1) * KITS_PER_PAGE))) {
            KitLibrary.Kit kit = hb.kits.load(k);
            String mat = kit == null ? "BARRIER" : kit.firstPicture().getType().name();
            right.add(row(viewer, icon(mat, "▣", a), k, hb.kits.isCustom(k) ? Ui.ON : Ui.WHITE, hb.kits.summary(k), (pl, v) -> kit(pl, k, null)));
        }
        if (list.isEmpty()) right.add(note("      No kits yet: save your inventory above"));
        if (pages > 1) {
            if (pg > 0) right.add(row(viewer, "‹", "Previous page", (pg) + " of " + pages, Ui.GREY, (pl, v) -> kits(pl, group, pg - 1)));
            if (pg < pages - 1) right.add(row(viewer, "›", "Next page", (pg + 2) + " of " + pages, Ui.GREY, (pl, v) -> kits(pl, group, pg + 1)));
        }
        List<DialogInput> inputs = List.of(DialogInput.text("kit_name", txt("New kit name", Ui.GREY)).width(ROW_W + SIDE_W).maxLength(32).build());
        boolean claims = hb.modules.running("kits");
        String sub = hb.kits.count() + " kits · " + hb.kits.custom().size() + " saved in game · " + (hb.kits.bundledOn() ? hb.kits.bundledCount() + " from KIts.zip" : "KIts.zip kits hidden")
            + " · page " + (pg + 1) + "/" + pages + (claims ? " · players: /kits" : " · player claims off (Kits › Kits)");
        return dialog(icon("BUNDLE", "▣", a).append(txt(" Kits", Ui.WHITE).decorate(TextDecoration.BOLD)), header(sub, toast), inputs, sidebar(viewer, Feature.Cat.KITS.name()), right);
    }

    public void kit(Player p, String name, Component toast) { p.showDialog(kitDialog(p.getUniqueId(), name, toast)); }

    public Dialog kitDialog(UUID viewer, String name, Component toast) {
        TextColor a = accent();
        KitLibrary.Kit k = hb.kits.load(name);
        if (k == null) return kitsDialog(viewer, null, 0, txt("No kit called " + name, Ui.BAD));
        List<DialogBody> body = new ArrayList<>();
        if (toast != null) body.add(DialogBody.plainMessage(toast, 420));
        body.add(DialogBody.plainMessage(txt(hb.kits.summary(name) + (k.failed() > 0 ? " · " + k.failed() + " item(s) this server can't read were left out" : ""), Ui.GREY), 420));
        body.addAll(KitPreview.body(k, pictures()));
        List<ActionButton> right = new ArrayList<>();
        right.add(row(viewer, icon("CHEST_MINECART", "⇩", Ui.ON), "Give to me (add)", Ui.WHITE, "adds the items, keeps what you carry", (pl, v) -> {
            int[] r = hb.kits.apply(pl, k, false, false); kit(pl, name, txt("Gave " + r[0] + " stacks" + (r[1] > 0 ? ", skipped " + r[1] + " banned" : "") + ".", Ui.ON)); }));
        right.add(row(viewer, icon("NETHERITE_CHESTPLATE", "⇩", Ui.WARN), "Wear it (replace)", Ui.WHITE, "clears your inventory and loads the exact layout", (pl, v) -> {
            int[] r = hb.kits.apply(pl, k, true, true); kit(pl, name, txt("Loaded " + r[0] + " stacks in their slots" + (r[1] > 0 ? ", skipped " + r[1] + " banned" : "") + ".", Ui.ON)); }));
        right.add(row(viewer, icon("ENDER_EYE", "➤", a), "Give to everyone online", Ui.WHITE, "adds the kit to every player", (pl, v) -> {
            int n = 0; for (Player o : Bukkit.getOnlinePlayers()) { hb.kits.apply(o, k, false, false); n++; } kit(pl, name, txt("Gave " + name + " to " + n + " player(s).", Ui.ON)); }));
        if (hb.modules.running("bots")) right.add(row(viewer, icon("ARMOR_STAND", "☺", a), "Spawn a bot wearing it", Ui.WHITE, "hard stacked bot in front of you", (pl, v) -> {
            Location at = pl.getLocation().add(pl.getLocation().getDirection().setY(0).normalize().multiply(3));
            Bot b = hb.bots.spawn(at, Bot.Arch.STACKED, Bot.Tier.HARD, null, null, name);
            hb.kits.wear(b.body.getEquipment(), k); kit(pl, name, txt("Bot spawned in " + name + ".", Ui.ON)); }));
        right.add(row(viewer, icon("WRITABLE_BOOK", "✎", a), hb.kits.isCustom(name) ? "Overwrite from my inventory" : "Save my inventory as " + name, Ui.WHITE,
            hb.kits.isCustom(name) ? "replaces this saved kit" : "a saved kit with this name replaces the bundled one", (pl, v) -> { hb.kits.save(name, pl); kit(pl, name, txt("Saved.", Ui.ON)); }));
        if (hb.kits.isCustom(name)) right.add(row(viewer, icon("BARRIER", "✕", Ui.BAD), "Delete this saved kit", Ui.WHITE, "can't be undone", (pl, v) -> { hb.kits.delete(name); kits(pl, null, 0); }));
        right.add(row(viewer, "‹", "Back", "Kits", Ui.GREY, (pl, v) -> kits(pl, hb.kits.isCustom(name) ? "saved" : null, 0)));
        return dialog(txt("Kits › ", Ui.GREY).append(txt(name, a).decorate(TextDecoration.BOLD)), body, List.of(), sidebar(viewer, Feature.Cat.KITS.name()), right);
    }
}
