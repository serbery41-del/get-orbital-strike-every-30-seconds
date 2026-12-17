package dev.arena.homebase;

import java.util.*;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import static dev.arena.homebase.InstanceStore.*;

/** Experimental fair, leashed NPC combat. No claims of human-level mace/shield AI. */
public final class EncounterService implements Listener,AutoCloseable {
    private final HomebasePlugin plugin;private CitizensAdapter adapter;private String providerError="Citizens is not installed";
    private final Map<UUID,Run> runs=new HashMap<>();private final Map<UUID,Guard> guards=new HashMap<>();private final Map<UUID,Instance> projectiles=new HashMap<>();
    private final NamespacedKey marker;private BukkitTask task;private long ticks;
    private static final class Run {final Instance instance;int wave=1;final long started=System.currentTimeMillis();Run(Instance i){instance=i;}}
    private static final class Guard {final Object npc;final Run run;final MapPackage.Defender spec;long lastAttack,lastPath;Guard(Object npc,Run run,MapPackage.Defender spec){this.npc=npc;this.run=run;this.spec=spec;}}
    EncounterService(HomebasePlugin p){plugin=p;marker=new NamespacedKey(p,"encounter");Bukkit.getPluginManager().registerEvents(this,p);}
    public String availability(){return adapter!=null?"Citizens connected (experimental AI)":providerError;}
    public int botCount(){return guards.size();}
    public int activeCount(){return runs.size();}
    public boolean isGuard(Entity e){return guards.containsKey(e.getUniqueId())||e.getPersistentDataContainer().has(marker,PersistentDataType.STRING);}
    public boolean isProjectile(Entity e){return projectiles.containsKey(e.getUniqueId());}
    public void enable(){
        if(adapter!=null)return;
        if(!Bukkit.getPluginManager().isPluginEnabled("Citizens")){providerError="Install a Citizens build compatible with Paper 1.21.11 to use defenders";return;}
        try{adapter=new CitizensAdapter();int period=plugin.getConfig().getInt("bots.tick-interval");task=Bukkit.getScheduler().runTaskTimer(plugin,()->{ticks+=period;tick();},period,period);}
        catch(Exception e){providerError="Citizens adapter unavailable: "+HomebasePlugin.reason(e);plugin.getLogger().warning(providerError);}
    }
    public void start(Instance i)throws Exception{
        plugin.requireOperational();if(!plugin.enabled("bots")||!plugin.enabled("maps"))throw new IllegalStateException("Maps and bots modules must be enabled");
        if(adapter==null)throw new IllegalStateException(availability());
        if(i.state!=State.READY||runs.containsKey(i.id))throw new IllegalStateException("Encounter must be READY; reset it first");
        if(i.map.defenders().isEmpty())throw new IllegalStateException("This is a decorative map with no defenders");
        if(runs.size()>=plugin.getConfig().getInt("bots.max-active-encounters")||guards.size()+i.map.defenders().size()>plugin.getConfig().getInt("bots.max-total"))throw new IllegalStateException("Encounter/bot limit reached");
        if(Bukkit.getWorld(i.world)==null)throw new IllegalStateException("World is unloaded");
        for(var d:i.map.defenders()){
            Location at=i.location(d.position());
            if(!at.getWorld().isChunkLoaded(at.getBlockX()>>4,at.getBlockZ()>>4))throw new IllegalStateException("Load the encounter region before activation");
            if(!at.getBlock().isPassable()||!at.clone().add(0,1,0).getBlock().isPassable()||!at.clone().add(0,-1,0).getBlock().getType().isSolid())throw new IllegalStateException("Unsafe defender spawn at "+d.position());
        }
        i.participants.clear();i.state=State.ACTIVE;plugin.store.save(i);Run run=new Run(i);runs.put(i.id,run);
        try{spawnWave(run);}catch(Exception e){stop(i,"Spawn failed: "+HomebasePlugin.reason(e),State.ERROR);throw e;}
        plugin.audit(null,"encounter start "+i.id);
    }
    private void spawnWave(Run run)throws Exception{
        for(var spec:run.instance.map.defenders())if(spec.wave()==run.wave){
            Object npc=adapter.spawn(spec.type(),run.instance.location(spec.position()));Entity entity=adapter.entity(npc);
            Guard guard=new Guard(npc,run,spec);guards.put(entity.getUniqueId(),guard);
            entity.getPersistentDataContainer().set(marker,PersistentDataType.STRING,run.instance.id.toString());
            Player p=(Player)entity;p.setPersistent(false);p.setCanPickupItems(false);p.setRemoveWhenFarAway(false);
            Objects.requireNonNull(p.getAttribute(Attribute.MAX_HEALTH)).setBaseValue(spec.health());p.setHealth(spec.health());
            p.getInventory().setItemInMainHand(new ItemStack(Objects.requireNonNull(Material.matchMaterial(spec.weapon()))));
            p.getInventory().setChestplate(new ItemStack(Objects.requireNonNull(Material.matchMaterial(spec.armor()))));
        }
    }
    private boolean eligible(Player p,Instance i){
        return p.isOnline()&&!p.isDead()&&!isGuard(p)&&p.getGameMode()==GameMode.SURVIVAL&&!p.hasPermission(Names.PERMISSION+"exempt")&&i.contains(p.getLocation())&&p.getMetadata("vanished").stream().noneMatch(v->v.asBoolean());
    }
    private void tick(){
        if(!plugin.operational())return;
        for(Run r:new ArrayList<>(runs.values())){
            if(System.currentTimeMillis()-r.started>plugin.getConfig().getInt("bots.encounter-timeout-seconds")*1000L){stop(r.instance,"Encounter timed out; reset to retry",State.DISABLED);continue;}
            World w=Bukkit.getWorld(r.instance.world);if(w==null){stop(r.instance,"World unloaded",State.ERROR);continue;}
            for(Player p:w.getPlayers())if(eligible(p,r.instance))r.instance.participants.add(p.getUniqueId());
        }
        for(var entry:new ArrayList<>(guards.entrySet())){
            Guard g=entry.getValue();if(!runs.containsKey(g.run.instance.id))continue;
            try{
                Entity e=adapter.entity(g.npc);if(!(e instanceof Player bot)||!e.isValid()){stop(g.run.instance,"A defender disappeared; no completion awarded",State.ERROR);continue;}
                if(bot.isDead())continue;Instance i=g.run.instance;Location home=i.location(g.spec.position());
                if(!i.contains(bot.getLocation())||bot.getLocation().distanceSquared(home)>g.spec.leash()*g.spec.leash()){
                    adapter.cancel(g.npc);bot.teleport(home);continue;
                }
                Player target=bot.getWorld().getPlayers().stream().filter(p->eligible(p,i)&&bot.canSee(p)&&p.getLocation().distanceSquared(home)<=g.spec.leash()*g.spec.leash()&&p.getLocation().distanceSquared(bot.getLocation())<=g.spec.detection()*g.spec.detection()).min(Comparator.comparingDouble(p->p.getLocation().distanceSquared(bot.getLocation()))).orElse(null);
                int react=g.spec.difficulty().equals("easy")?20:g.spec.difficulty().equals("hard")?5:10;
                if(target==null){if(ticks-g.lastPath>=40){adapter.navigate(g.npc,home);g.lastPath=ticks;}continue;}
                if(ticks-g.lastPath>=react){
                    Location dest=target.getLocation();
                    if(g.spec.difficulty().equals("hard")&&target.getLocation().distanceSquared(bot.getLocation())<16){
                        var side=target.getLocation().toVector().subtract(bot.getLocation().toVector()).crossProduct(new org.bukkit.util.Vector(0,1,0)).normalize().multiply((ticks/40%2==0?1:-1)*1.1);
                        Location flank=dest.clone().add(side);if(i.contains(flank)&&flank.getBlock().isPassable())dest=flank;
                    }
                    adapter.navigate(g.npc,dest);g.lastPath=ticks;
                }
                double distance=target.getLocation().distanceSquared(bot.getLocation());
                long cooldown=Math.max(g.spec.cooldown(),g.spec.difficulty().equals("easy")?30:20);
                if(ticks-g.lastAttack<cooldown||!bot.hasLineOfSight(target))continue;
                if(g.spec.type().equals("archer")){
                    if(distance>24*24)continue;
                    var direction=target.getEyeLocation().toVector().subtract(bot.getEyeLocation().toVector());
                    direction.setY(direction.getY()+Math.sqrt(distance)*.055);
                    Arrow arrow=bot.launchProjectile(Arrow.class,direction.normalize().multiply(2.5));arrow.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);arrow.setDamage(2.5);projectiles.put(arrow.getUniqueId(),i);g.lastAttack=ticks;
                    Bukkit.getScheduler().runTaskLater(plugin,()->{projectiles.remove(arrow.getUniqueId());arrow.remove();},100);
                }else if(distance<=2.8*2.8){bot.attack(target);bot.swingMainHand();g.lastAttack=ticks;}
            }catch(Exception e){stop(g.run.instance,HomebasePlugin.reason(e),State.ERROR);}
        }
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void damage(EntityDamageByEntityEvent event){
        Instance arrowOwner=projectiles.get(event.getDamager().getUniqueId());
        if(arrowOwner!=null&&(arrowOwner.state!=State.ACTIVE||!(event.getEntity() instanceof Player target)||!eligible(target,arrowOwner))){event.setCancelled(true);return;}
        Entity source=event.getDamager();if(source instanceof Projectile p&&p.getShooter() instanceof Entity shooter)source=shooter;
        Guard attacker=guards.get(source.getUniqueId());Guard victim=guards.get(event.getEntity().getUniqueId());
        if(attacker!=null){if(!(event.getEntity() instanceof Player target)||!eligible(target,attacker.run.instance))event.setCancelled(true);}
        if(victim!=null){if(!(source instanceof Player p)||!eligible(p,victim.run.instance)||attacker!=null)event.setCancelled(true);else victim.run.instance.participants.add(p.getUniqueId());}
    }
    @EventHandler(priority=EventPriority.HIGHEST) public void death(EntityDeathEvent e){
        Guard g=guards.remove(e.getEntity().getUniqueId());if(g==null)return;
        e.getDrops().clear();e.setDroppedExp(0);adapter.destroy(g.npc);
        Bukkit.getScheduler().runTask(plugin,()->{
            Run run=runs.get(g.run.instance.id);if(run==null||guards.values().stream().anyMatch(v->v.run==run))return;
            int max=run.instance.map.defenders().stream().mapToInt(MapPackage.Defender::wave).max().orElse(1);
            try{if(run.wave<max){run.wave++;spawnWave(run);}else complete(run);}catch(Exception ex){stop(run.instance,HomebasePlugin.reason(ex),State.ERROR);}
        });
    }
    private void complete(Run run)throws Exception{
        Instance i=run.instance;if(i.state!=State.ACTIVE||!runs.containsKey(i.id))return;
        // Persist terminal state before granting anything: at-most-once, not guaranteed delivery across a crash.
        i.state=State.COMPLETED;i.completedAt=System.currentTimeMillis();plugin.store.save(i);runs.remove(i.id);clearProjectiles(i);
        int total=i.map.rewards().stream().mapToInt(MapPackage.Reward::weight).sum();
        for(UUID id:i.participants){Player p=Bukkit.getPlayer(id);if(p==null||!eligible(p,i))continue;plugin.tell(p,"Encounter complete: "+i.map.name());
            if(total>0){int roll=java.util.concurrent.ThreadLocalRandom.current().nextInt(total);for(var reward:i.map.rewards()){
                roll-=reward.weight();if(roll<0){int amount=java.util.concurrent.ThreadLocalRandom.current().nextInt(reward.min(),reward.max()+1);var remaining=p.getInventory().addItem(new ItemStack(Objects.requireNonNull(Material.matchMaterial(reward.material())),amount));if(!remaining.isEmpty())plugin.tell(p,"Inventory full: excess reward could not be delivered (not queued). Leave space before a fight.");break;}
            }}
        }plugin.audit(null,"encounter completed "+i.id+" cycle="+i.cycle);
    }
    public void stop(Instance i,String reason,State state){
        runs.remove(i.id);
        for(var entry:new ArrayList<>(guards.entrySet()))if(entry.getValue().run.instance.id.equals(i.id)){guards.remove(entry.getKey());if(adapter!=null)adapter.destroy(entry.getValue().npc);}
        clearProjectiles(i);
        i.state=state;i.error=reason;try{plugin.store.save(i);}catch(Exception e){plugin.getLogger().severe("Encounter state save failed: "+e);}
    }
    private void clearProjectiles(Instance i){for(var entry:new ArrayList<>(projectiles.entrySet()))if(entry.getValue().id.equals(i.id)){Entity entity=Bukkit.getEntity(entry.getKey());if(entity!=null)entity.remove();projectiles.remove(entry.getKey());}}
    public void close(){for(Run r:new ArrayList<>(runs.values()))stop(r.instance,"Bots stopped; reset to retry",State.DISABLED);if(task!=null)task.cancel();if(adapter!=null){adapter.close();adapter=null;}}
}
