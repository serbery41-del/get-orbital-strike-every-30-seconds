package com.apexpvp.dialog;

import com.apexpvp.ApexPvP;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.dialog.DialogResponseView;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

/** Plumbing shared by every native dialog: buttons whose callbacks hop back to the main thread. */
final class Dialogs {
    interface Click { void run(Player p, DialogResponseView view); }

    private static final ClickCallback.Options OPTIONS = ClickCallback.Options.builder()
        .uses(ClickCallback.UNLIMITED_USES).lifetime(Duration.ofMinutes(15)).build();

    private final ApexPvP plugin;

    Dialogs(ApexPvP plugin) { this.plugin = plugin; }

    ActionButton button(Player viewer, Component label, Component tooltip, int width, Click click) {
        if (click == null) return ActionButton.create(label, tooltip, width, null);
        UUID owner = viewer.getUniqueId();
        DialogAction action = DialogAction.customClick((view, audience) -> {
            if (!(audience instanceof Player p) || !p.getUniqueId().equals(owner)) return;
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (!p.isOnline()) return;
                try {
                    click.run(p, view);
                } catch (RuntimeException e) {
                    plugin.getLogger().warning("Dialog action failed for " + p.getName() + ": " + e);
                    plugin.messages().send(p, "general.error");
                }
            });
        }, OPTIONS);
        return ActionButton.create(label, tooltip, width, action);
    }

    ActionButton label(Component text, int width) { return ActionButton.create(text, null, width, null); }

    Dialog multi(Component title, List<DialogBody> body, List<DialogInput> inputs, List<ActionButton> buttons, int columns, ActionButton exit) {
        return Dialog.create(b -> b.empty()
            .base(DialogBase.builder(title).canCloseWithEscape(true).pause(false)
                .afterAction(DialogBase.DialogAfterAction.CLOSE).body(body).inputs(inputs).build())
            .type(DialogType.multiAction(buttons).columns(Math.max(1, columns)).exitAction(exit).build()));
    }

    Dialog notice(Component title, List<DialogBody> body, ActionButton ok) {
        return Dialog.create(b -> b.empty()
            .base(DialogBase.builder(title).canCloseWithEscape(true).pause(false)
                .afterAction(DialogBase.DialogAfterAction.CLOSE).body(body).build())
            .type(DialogType.notice(ok)));
    }
}
