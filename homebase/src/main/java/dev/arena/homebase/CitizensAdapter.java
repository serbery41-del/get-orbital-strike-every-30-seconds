package dev.arena.homebase;

import java.lang.reflect.*;
import org.bukkit.*;
import org.bukkit.entity.*;

/** Optional NPC provider isolated behind reflection: no fake-player packet/NMS code. */
public final class CitizensAdapter implements AutoCloseable {
    private final Class<?> api,npcType,registryType,navigatorType;
    private final Object registry;
    public CitizensAdapter()throws ReflectiveOperationException {
        api=Class.forName("net.citizensnpcs.api.CitizensAPI");npcType=Class.forName("net.citizensnpcs.api.npc.NPC");
        registryType=Class.forName("net.citizensnpcs.api.npc.NPCRegistry");navigatorType=Class.forName("net.citizensnpcs.api.ai.Navigator");
        Class<?> store=Class.forName("net.citizensnpcs.api.npc.NPCDataStore");
        Object memory=Class.forName("net.citizensnpcs.api.npc.MemoryNPCDataStore").getConstructor().newInstance();
        registry=api.getMethod("createNamedNPCRegistry",String.class,store).invoke(null,Names.REGISTRY,memory);
    }
    public Object spawn(String name,Location at)throws ReflectiveOperationException {
        Object npc=registryType.getMethod("createNPC",EntityType.class,String.class).invoke(registry,EntityType.PLAYER,name);
        try{
            npcType.getMethod("setProtected",boolean.class).invoke(npc,false);
            if(!Boolean.TRUE.equals(npcType.getMethod("spawn",Location.class).invoke(npc,at)))throw new IllegalStateException("Citizens refused spawn");
            if(!(entity(npc) instanceof Player))throw new IllegalStateException("Citizens did not create a player NPC");
            return npc;
        }catch(ReflectiveOperationException|RuntimeException e){destroy(npc);throw e;}
    }
    public Entity entity(Object npc)throws ReflectiveOperationException{return (Entity)npcType.getMethod("getEntity").invoke(npc);}
    public void navigate(Object npc,Location at)throws ReflectiveOperationException{
        Object nav=npcType.getMethod("getNavigator").invoke(npc);navigatorType.getMethod("setTarget",Location.class).invoke(nav,at);
    }
    public void cancel(Object npc)throws ReflectiveOperationException{
        Object nav=npcType.getMethod("getNavigator").invoke(npc);navigatorType.getMethod("cancelNavigation").invoke(nav);
    }
    public void destroy(Object npc){try{npcType.getMethod("destroy").invoke(npc);}catch(ReflectiveOperationException ignored){}}
    public void close(){try{registryType.getMethod("deregisterAll").invoke(registry);api.getMethod("removeNamedNPCRegistry",String.class).invoke(null,Names.REGISTRY);}catch(ReflectiveOperationException ignored){}}
}
