package dev.arena.homebase;

import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.ExplosionPrimeEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import java.util.*;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.scheduler.BukkitTask;

/** Blocks cannon use by clearing blast-area pearls, not TNT itself. No NMS patch. */
public final class PearlCannonRules implements Listener,AutoCloseable {
    private final HomebasePlugin plugin;private final Set<UUID> pearls=new HashSet<>();private final BukkitTask monitor;
    private int sweepIndex;
    PearlCannonRules(HomebasePlugin plugin){
        this.plugin=plugin;Bukkit.getPluginManager().registerEvents(this,plugin);
        // Entity lookup is bounded by the world's loaded pearl count; no chunk loads.
        monitor=Bukkit.getScheduler().runTaskTimer(plugin,this::tick,1,1);
    }
    private boolean blocked(){return plugin.enabled("combat")&&!plugin.getConfig().getBoolean("combat.allow-pearl-cannons",true);}
    // Paper 1.21.11 explosion code only emits knockback events for LIVING entities,
    // not ender pearls. Intercept explosion neighborhoods instead of relying on that event.
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void prime(ExplosionPrimeEvent event){clearBlast(event.getEntity().getLocation(),Math.min(64,Math.max(0,event.getRadius())*2+1));}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void explode(EntityExplodeEvent event){clearBlast(event.getLocation(),plugin.getConfig().getDouble("combat.pearl-blast-exclusion-radius",16));}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void blockExplode(BlockExplodeEvent event){clearBlast(event.getBlock().getLocation().add(.5,.5,.5),plugin.getConfig().getDouble("combat.pearl-blast-exclusion-radius",16));}
    private void clearBlast(Location origin,double radius){
        if(!blocked())return;
        for(Entity entity:origin.getWorld().getNearbyEntities(origin,radius,radius,radius))if(entity instanceof EnderPearl&&PearlCannonPolicy.blockBlast(true,false,true,entity.getLocation().distanceSquared(origin),radius)){
            entity.remove();pearls.remove(entity.getUniqueId());
        }
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void launched(ProjectileLaunchEvent event){if(event.getEntity() instanceof EnderPearl)pearls.add(event.getEntity().getUniqueId());}
    private void tick(){
        boolean blocked=blocked();
        // Periodic sweep catches pre-existing and newly loaded pearls without loading chunks.
        // One loaded world per 20 ticks, not an unbounded chunk/entity scan every tick.
        if(++sweepIndex%20==0){List<World> worlds=Bukkit.getWorlds();if(!worlds.isEmpty())for(EnderPearl pearl:worlds.get((sweepIndex/20)%worlds.size()).getEntitiesByClass(EnderPearl.class))pearls.add(pearl.getUniqueId());}
        double cap=plugin.getConfig().getDouble("combat.blocked-pearl-speed-cap",3.0);
        Iterator<UUID> iterator=pearls.iterator();
        while(iterator.hasNext()){
            Entity entity=Bukkit.getEntity(iterator.next());if(!(entity instanceof EnderPearl pearl)||!entity.isValid()){iterator.remove();continue;}
            if(!blocked)continue;var v=pearl.getVelocity();
            if(PearlCannonPolicy.rejectVelocity(true,false,v.getX(),v.getY(),v.getZ(),cap)){
                pearl.remove();iterator.remove();
                // Never delete the shooter, refund/duplicate pearls, cancel TNT, or teleport players here.
            }
        }
    }
    public void close(){monitor.cancel();pearls.clear();}
}
