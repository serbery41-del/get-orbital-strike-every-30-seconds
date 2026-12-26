package net.donutsmp.core.dialogue;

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
import net.donutsmp.core.DonutSMPCore;
import net.donutsmp.core.config.Messages;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import org.bukkit.entity.Player;

/**
 * Plumbing shared by every native Paper dialog: buttons whose callbacks hop onto the player's
 * (region) thread. Database work must be offloaded with {@code plugin.async(...)} inside handlers.
 */
public final class Dialogs {
    public interface Click { void run(Player p, DialogResponseView view); }

    public static final int W = 150, WIDE = 310, BODY = 300;

    private static final ClickCallback.Options OPTIONS = ClickCallback.Options.builder()
        .uses(ClickCallback.UNLIMITED_USES).lifetime(Duration.ofMinutes(15)).build();

    private final DonutSMPCore plugin;

    public Dialogs(DonutSMPCore plugin) { this.plugin = plugin; }

    public ActionButton button(Player viewer, Component label, Component tooltip, int width, Click click) {
        if (click == null) return ActionButton.create(label, tooltip, width, null);
        UUID owner = viewer.getUniqueId();
        DialogAction action = DialogAction.customClick((view, audience) -> {
            if (!(audience instanceof Player p) || !p.getUniqueId().equals(owner)) return;
            plugin.onPlayer(p, () -> {
                if (!p.isOnline()) return;
                try {
                    click.run(p, view);
                } catch (RuntimeException e) {
                    plugin.getLogger().warning("Dialog action failed for " + p.getName() + ": " + e);
                    Messages.send(p, "<" + Messages.RED + ">Something went wrong handling that action.</" + Messages.RED + ">");
                }
            });
        }, OPTIONS);
        return ActionButton.create(label, tooltip, width, action);
    }

    public ActionButton label(Component text, int width) {
        return ActionButton.create(text, null, width, null);
    }

    public Dialog multi(Component title, List<DialogBody> body, List<DialogInput> inputs, List<ActionButton> buttons, int columns, ActionButton exit) {
        return Dialog.create(b -> b.empty()
            .base(DialogBase.builder(title).canCloseWithEscape(true).pause(false)
                .afterAction(DialogBase.DialogAfterAction.CLOSE).body(body).inputs(inputs).build())
            .type(DialogType.multiAction(buttons).columns(Math.max(1, columns)).exitAction(exit).build()));
    }

    public Dialog notice(Component title, List<DialogBody> body, ActionButton ok) {
        return Dialog.create(b -> b.empty()
            .base(DialogBase.builder(title).canCloseWithEscape(true).pause(false)
                .afterAction(DialogBase.DialogAfterAction.CLOSE).body(body).build())
            .type(DialogType.notice(ok)));
    }

    public static Component mm(String mini) { return Messages.mm(mini); }

    public static DialogBody text(String mini) { return DialogBody.plainMessage(Messages.mm(mini), BODY); }

    public ActionButton close(Player p) {
        return button(p, mm("<gray>Close"), null, 100, (pl, v) -> pl.closeDialog());
    }
}
