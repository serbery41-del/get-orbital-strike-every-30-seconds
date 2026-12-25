package com.apexpvp.gui;

import com.apexpvp.ApexPlayer;
import com.apexpvp.ApexPvP;
import com.apexpvp.PlayerState;
import org.bukkit.entity.Player;

/** Leaves the editor cleanly: wipe the editing inventory and go back to the lobby hotbar. */
public final class EditorService {
    private final ApexPvP plugin;

    public EditorService(ApexPvP plugin) { this.plugin = plugin; }

    public void finish(Player p, ApexPlayer ap, boolean saved) {
        if (ap.state() != PlayerState.EDITING) return;
        if (!saved) plugin.messages().send(p, "editor.closed");
        abort(p, ap);
        plugin.lobby().send(p, ap);
    }

    /** Clears the editor state without teleporting (used on quit and by LobbyManager.send). */
    public void abort(Player p, ApexPlayer ap) {
        if (ap.state() != PlayerState.EDITING) return;
        ap.state(PlayerState.LOBBY);
        ap.editingKit(null);
        p.setItemOnCursor(null);
        p.getInventory().clear();
        if (p.getOpenInventory().getTopInventory().getHolder() instanceof KitEditorGui) p.closeInventory();
        ap.sidebarDirty = true;
    }
}
