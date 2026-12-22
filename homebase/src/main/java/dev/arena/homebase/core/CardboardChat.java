package dev.arena.homebase.core;

import io.papermc.paper.chat.ChatRenderer;
import io.papermc.paper.event.player.AsyncChatEvent;
import java.util.HashSet;
import java.util.Set;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.chat.SignedMessage;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerChatEvent;

/** Cardboard only fires the old chat event; this turns it into the Paper one the modules listen to. */
public final class CardboardChat implements Listener {
    @SuppressWarnings("deprecation")
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void chat(AsyncPlayerChatEvent e) {
        Component message = Component.text(e.getMessage());
        Set<Audience> viewers = new HashSet<>(e.getRecipients());
        viewers.add(org.bukkit.Bukkit.getConsoleSender());
        ChatRenderer plain = ChatRenderer.defaultRenderer();
        AsyncChatEvent modern = new AsyncChatEvent(e.isAsynchronous(), e.getPlayer(), viewers, plain, message, message,
            SignedMessage.system(e.getMessage(), message));
        modern.callEvent();
        if (modern.isCancelled()) { e.setCancelled(true); return; }
        String changed = PlainTextComponentSerializer.plainText().serialize(modern.message());
        if (modern.renderer() == plain) { e.setMessage(changed); return; }
        // A custom format can't be expressed in the old event, so the message is delivered here.
        e.setCancelled(true);
        for (Audience viewer : modern.viewers())
            viewer.sendMessage(modern.renderer().render(e.getPlayer(), e.getPlayer().displayName(), modern.message(), viewer));
    }
}
