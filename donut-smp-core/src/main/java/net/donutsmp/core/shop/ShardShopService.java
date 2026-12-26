package net.donutsmp.core.shop;

import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.donutsmp.core.DonutSMPCore;
import net.donutsmp.core.config.Catalog;
import net.donutsmp.core.config.Messages;
import net.donutsmp.core.dialogue.Dialogs;
import net.donutsmp.core.economy.ClaimService;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/** Shard shop: spends the slowly-accrued shard currency on spawners, chunk loaders, wands, keys and cosmetics. */
public final class ShardShopService {
    private final DonutSMPCore plugin;

    public ShardShopService(DonutSMPCore plugin) {
        this.plugin = plugin;
    }

    public void open(Player p, String error) {
        Dialogs d = plugin.dialogues().dialogs();
        var account = plugin.economy().account(p.getUniqueId());
        long shards = account == null ? 0 : account.shards;
        List<DialogBody> body = new ArrayList<>();
        if (error != null) body.add(Dialogs.text("<" + Messages.RED + "><bold>" + error + "</bold></" + Messages.RED + ">"));
        body.add(Dialogs.text("<gray>You have</gray> <" + Messages.PURPLE + ">" + shards + " shards</" + Messages.PURPLE + ">"
            + " <gray>· earn 1 every " + Math.max(1, plugin.cfg().shardIntervalSeconds / 60) + " min of active play (standing still counts as AFK), plus duel and streak bonuses.</gray>"));
        UUID token = plugin.dialogues().freshToken(p.getUniqueId());
        List<ActionButton> buttons = new ArrayList<>();
        for (Catalog.ShardItem item : plugin.catalog().shardItems()) {
            buttons.add(d.button(p,
                Messages.mm("<white>" + item.displayName() + "</white> <" + Messages.PURPLE + ">" + item.shards() + " shards</" + Messages.PURPLE + ">"),
                Messages.mm("<gray>Reward:</gray> <white>" + (item.amount() > 1 ? item.amount() + "× " : "") + item.material().name().toLowerCase().replace('_', ' ') + "</white>"),
                Dialogs.WIDE, (pl, v) -> {
                    if (!plugin.dialogues().consume(pl.getUniqueId(), token)) {
                        plugin.dialogues().error(pl, "This dialog has expired.");
                        return;
                    }
                    buy(pl, item);
                }));
        }
        var dialog = d.multi(Messages.mm("<" + Messages.PURPLE + "><bold>Shard Shop</bold></" + Messages.PURPLE + ">"), body,
            List.of(), buttons, 1, d.close(p));
        plugin.dialogues().open(p, dialog);
    }

    private void buy(Player p, Catalog.ShardItem item) {
        plugin.async(() -> {
            if (!plugin.economy().debitShards(p.getUniqueId(), item.shards(), "shard_shop", item.displayName())) {
                plugin.onPlayer(p, () -> {
                    plugin.dialogues().error(p, "Not enough shards.");
                    open(p, "Not enough shards for " + item.displayName() + ".");
                });
                return;
            }
            ItemStack stack = Catalog.buildStack(item.material(), item.spawnerType(), item.amount());
            plugin.onPlayer(p, () -> {
                ClaimService.giveOrVault(plugin, p, stack);
                p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.7f, 1.3f);
                Messages.actionBar(p, "<" + Messages.PURPLE + ">Bought " + item.displayName() + "!</" + Messages.PURPLE + ">");
                open(p, null);
            });
        });
    }

    public void command(Player p) {
        open(p, null);
    }
}
