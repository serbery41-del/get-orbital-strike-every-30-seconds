package dev.arena.homebase;

import org.bukkit.World;
import org.bukkit.event.*;
import java.util.UUID;

/** Fired synchronously before preflight; protection integrations must veto unauthorized operations. */
public final class StructureAuthorizeEvent extends Event implements Cancellable {
    private static final HandlerList HANDLERS=new HandlerList();
    public final UUID actor;public final World world;public final Geometry.Box bounds;public final String operation;
    private boolean cancelled;
    public StructureAuthorizeEvent(UUID actor,World world,Geometry.Box bounds,String operation){this.actor=actor;this.world=world;this.bounds=bounds;this.operation=operation;}
    public boolean isCancelled(){return cancelled;}public void setCancelled(boolean v){cancelled=v;}
    public HandlerList getHandlers(){return HANDLERS;}public static HandlerList getHandlerList(){return HANDLERS;}
}
