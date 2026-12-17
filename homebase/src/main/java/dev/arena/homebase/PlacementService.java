package dev.arena.homebase;

import java.nio.file.*;
import java.util.*;
import java.util.function.Consumer;
import org.bukkit.*;
import org.bukkit.block.*;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.structure.StructureRotation;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;
import static dev.arena.homebase.Geometry.*;
import static dev.arena.homebase.InstanceStore.*;

public final class PlacementService {
    public enum Policy {REJECT,PRESERVE,REPLACE}
    private final HomebasePlugin plugin;private Job current;
    PlacementService(HomebasePlugin p){plugin=p;}
    public boolean busy(){return current!=null;}
    public String progress(){return current==null?"Idle":current.phase+" "+current.cursor+"/"+current.size();}
    public void install(UUID actor,MapPackage map,Location origin,int rotation,Policy policy,Consumer<Instance> done)throws Exception{
        checkIdle();if(!map.rotations().contains(rotation))throw new IllegalArgumentException("Rotation is not permitted by this package");
        if(plugin.store.instances.values().stream().filter(i->i.state!=State.REMOVED).count()>=plugin.getConfig().getInt("placement.max-instances"))throw new IllegalStateException("Instance limit reached");
        Instance i=new Instance(UUID.randomUUID(),origin.getWorld().getUID(),new Vec(origin.getBlockX(),origin.getBlockY(),origin.getBlockZ()),rotation,map);
        validate(i,actor,"install");validateMaterials(map);
        plugin.store.create(i);start(new Job(i,actor,"install",policy,List.of(),done));
    }
    public void reset(UUID actor,Instance i,boolean remove,Consumer<Instance> done)throws Exception{
        checkIdle();if(i.state==State.ACTIVE)throw new IllegalStateException("Stop encounter before changing its region");
        if(i.state==State.REMOVED)throw new IllegalStateException("Instance is already removed");
        if(!remove&&i.state!=State.ERROR&&System.currentTimeMillis()-i.completedAt<i.map.cooldown()*1000L)throw new IllegalStateException("Reset cooldown has not elapsed");
        if(!remove&&i.state==State.ERROR)throw new IllegalStateException("Interrupted work must be rolled back first");
        validate(i,actor,remove?"rollback":"reset");
        Path baseline=plugin.store.dir(i.id).resolve("baseline.bin");
        if(!Files.exists(baseline))throw new IllegalStateException("No durable baseline exists; no world edits began. Inspect and archive this instance directory manually.");
        List<Cell> cells=InstanceStore.readCells(baseline,plugin.getConfig().getInt("placement.max-volume"));
        for(Cell c:cells)if(!i.bounds().contains(c.p()))throw new IllegalStateException("Journal coordinate outside instance");
        start(new Job(i,actor,remove?"rollback":"reset",Policy.REPLACE,cells,done));
    }
    private void checkIdle(){try{RequiredMapArchive.require(plugin.directory("maps"));}catch(java.io.IOException e){throw new IllegalStateException(e.getMessage(),e);}if(!plugin.enabled("maps"))throw new IllegalStateException("Maps module is disabled");if(plugin.recoveryBlocked)throw new IllegalStateException("A damaged instance could not be loaded. Resolve its files before editing worlds.");if(current!=null)throw new IllegalStateException("Another placement is running");}
    private void validate(Instance i,UUID actor,String op){
        World w=Bukkit.getWorld(i.world);if(w==null)throw new IllegalArgumentException("World is unloaded");
        if(!i.map.dimension().equals("ANY")&&!i.map.dimension().equals(w.getEnvironment().name()))throw new IllegalArgumentException("Package requires dimension "+i.map.dimension());
        Box box=i.bounds();
        if(box.min().y()<w.getMinHeight()||box.max().y()>=w.getMaxHeight())throw new IllegalArgumentException("Placement exceeds build height");
        for(int x:new int[]{box.min().x(),box.max().x()})for(int z:new int[]{box.min().z(),box.max().z()})if(!w.getWorldBorder().isInside(new Location(w,x+.5,box.min().y(),z+.5)))throw new IllegalArgumentException("Outside world border");
        for(Instance other:plugin.store.instances.values())if(!other.id.equals(i.id)&&other.state!=State.REMOVED&&other.world.equals(i.world)&&box.overlaps(other.bounds()))throw new IllegalArgumentException("Overlaps instance "+other.id);
        if(Bukkit.getPluginManager().isPluginEnabled("WorldGuard"))throw new IllegalStateException("WorldGuard detected: placement is blocked until a WorldGuard adapter is implemented (fail closed)");
        if(w.getPlayers().stream().anyMatch(p->i.contains(p.getLocation())))throw new IllegalStateException("Players are inside the region. Move them out first; no unsafe automatic teleport will be attempted.");
        StructureAuthorizeEvent event=new StructureAuthorizeEvent(actor,w,box,op);Bukkit.getPluginManager().callEvent(event);if(event.isCancelled())throw new IllegalStateException("A protection integration rejected this operation");
    }
    private void validateMaterials(MapPackage map){
        for(String s:map.schematic().palette()){
            BlockData data=Bukkit.createBlockData(s);
            // State-only rollback deliberately excludes all block-entity materials.
            if(HomebasePlugin.tileMaterial(data.getMaterial()))throw new IllegalArgumentException("Block entities are unsupported in v0.1: "+data.getMaterial());
        }
        for(var d:map.defenders())for(String s:List.of(d.weapon(),d.armor()))if(Material.matchMaterial(s)==null||!Objects.requireNonNull(Material.matchMaterial(s)).isItem())throw new IllegalArgumentException("Invalid defender item: "+s);
        for(var r:map.rewards())if(Material.matchMaterial(r.material())==null||!Objects.requireNonNull(Material.matchMaterial(r.material())).isItem())throw new IllegalArgumentException("Invalid reward material: "+r.material());
    }
    private void start(Job job){current=job;job.loadChunks();}
    public void cancel(){if(current!=null)current.cancelled=true;}
    public void shutdown(){if(current!=null){Job job=current;current=null;job.release();try{job.instance.state=State.ERROR;job.instance.error="Server/module stopped; inspect and recover with rollback";plugin.store.save(job.instance);}catch(Exception e){plugin.getLogger().severe("Cannot save interrupted operation: "+e);}}}
    private final class Job {
        final Instance instance;final State previousState;final UUID actor;final String operation;final Policy policy;final List<Cell> baseline;final Consumer<Instance> done;final World world;
        final List<Cell> changes=new ArrayList<>();final List<Cell> installBaseline=new ArrayList<>();final List<Chunk> tickets=new ArrayList<>();final Queue<int[]> chunks=new ArrayDeque<>();
        int cursor,applied;String phase="Loading chunks";boolean cancelled;BukkitTask task;
        Job(Instance i,UUID actor,String op,Policy policy,List<Cell> base,Consumer<Instance> done){instance=i;previousState=i.state;this.actor=actor;operation=op;this.policy=policy;baseline=base;this.done=done;world=Bukkit.getWorld(i.world);
            Box b=i.bounds();for(int x=b.min().x()>>4;x<=b.max().x()>>4;x++)for(int z=b.min().z()>>4;z<=b.max().z()>>4;z++)chunks.add(new int[]{x,z});
        }
        int size(){return phase.equals("Applying")?changes.size():operation.equals("install")?instance.map.schematic().volume():baseline.size();}
        void loadChunks(){
            if(chunks.size()>plugin.getConfig().getInt("placement.max-chunks")){fail(new IllegalStateException("Too many chunks"));return;}nextChunk();
        }
        void nextChunk(){
            if(current!=this)return;if(cancelled){fail(new IllegalStateException("Cancelled before world edits"));return;}
            int[] pair=chunks.poll();if(pair==null){phase="Preflight";task=Bukkit.getScheduler().runTaskTimer(plugin,this::tick,1,1);return;}
            world.getChunkAtAsync(pair[0],pair[1],true).whenComplete((chunk,error)->{
                if(!plugin.isEnabled())return;
                Bukkit.getScheduler().runTask(plugin,()->{if(current!=this)return;if(error!=null){fail(error);return;}chunk.addPluginChunkTicket(plugin);tickets.add(chunk);nextChunk();});
            });
        }
        void tick(){
            try{
                if(actor!=null){Player p=Bukkit.getPlayer(actor);if(p==null||!p.hasPermission(Names.PERMISSION+"maps"))cancelled=true;}
                if(cancelled)throw new IllegalStateException("Cancelled; any already-applied changes will be reversed");
                if(world.getPlayers().stream().anyMatch(p->instance.contains(p.getLocation())))throw new IllegalStateException("A player entered the edit region; operation stopped safely");
                int batch=plugin.getConfig().getInt("placement.blocks-per-tick");
                if(phase.equals("Preflight")){
                    for(int k=0;k<batch&&cursor<size();k++,cursor++){
                        Vec p;String desired;
                        if(operation.equals("install")){
                            Schematic s=instance.map.schematic();p=s.position(cursor).rotate(instance.rotation).add(instance.origin);
                            BlockData data=Bukkit.createBlockData(s.block(cursor));data.rotate(rotation(instance.rotation));desired=data.getAsString();
                        }else{Cell original=baseline.get(cursor);p=original.p();desired=operation.equals("rollback")?original.before():original.after();}
                        Block block=world.getBlockAt(p.x(),p.y(),p.z());String before=block.getBlockData().getAsString();
                        if(block.getState() instanceof TileState||HomebasePlugin.tileMaterial(block.getType()))throw new IllegalArgumentException("Existing block entity at "+p+"; refusing state-only rollback");
                        if(operation.equals("rollback")&&!before.equals(baseline.get(cursor).after())&&!before.equals(baseline.get(cursor).before()))throw new IllegalStateException("Region changed after installation at "+p+". Rollback refuses to overwrite later edits.");
                        if(operation.equals("install")&&!block.getType().isAir()){
                            if(!before.equals(desired)&&policy==Policy.REJECT)throw new IllegalArgumentException("Collision at "+p+"; choose Preserve or explicitly Replace");
                            if(policy==Policy.PRESERVE)desired=before;
                        }
                        if(operation.equals("install"))installBaseline.add(new Cell(p,before,desired));
                        if(!before.equals(desired))changes.add(new Cell(p,before,desired));
                    }
                    if(cursor>=size())persistPlan();
                }else if(phase.equals("Applying")){
                    for(int k=0;k<batch&&cursor<changes.size();k++,cursor++){
                        Cell c=changes.get(cursor);Block block=world.getBlockAt(c.p().x(),c.p().y(),c.p().z());
                        if(!block.getBlockData().getAsString().equals(c.before()))throw new IllegalStateException("Concurrent world change at "+c.p());
                        block.setBlockData(Bukkit.createBlockData(c.after()),false);applied=cursor+1;
                    }
                    if(cursor>=changes.size())finish();
                }
            }catch(Exception e){fail(e);}
        }
        void persistPlan()throws Exception{
            task.cancel();phase="Saving recovery journal";
            // Stop encounter/restart recovery from treating a partially changed world as ready.
            instance.state=operation.equals("install")?State.INSTALLING:State.RESETTING;plugin.store.save(instance);
            List<Cell> snapshot=List.copyOf(changes);Path directory=plugin.store.dir(instance.id);
            Bukkit.getScheduler().runTaskAsynchronously(plugin,()->{
                Throwable failure=null;
                try{InstanceStore.writeCells(directory.resolve("operation.bin"),snapshot);if(operation.equals("install"))InstanceStore.writeCells(directory.resolve("baseline.bin"),List.copyOf(installBaseline));}catch(Exception e){failure=e;}
                Throwable error=failure;
                if(plugin.isEnabled())Bukkit.getScheduler().runTask(plugin,()->{if(current!=this)return;if(error!=null){fail(error);return;}phase="Applying";cursor=0;task=Bukkit.getScheduler().runTaskTimer(plugin,this::tick,1,1);});
            });
        }
        void finish()throws Exception{
            instance.state=operation.equals("rollback")?State.REMOVED:State.READY;instance.error="";
            if(operation.equals("reset")){instance.cycle++;instance.participants.clear();}
            plugin.store.save(instance);release();current=null;plugin.audit(actor,operation+" complete "+instance.id+" blocks="+changes.size());try{done.accept(instance);}catch(Exception e){plugin.getLogger().warning("Operation completed; notification failed: "+HomebasePlugin.reason(e));}
        }
        void fail(Throwable error){
            // Reverse at most one tick's batches over subsequent ticks, never a giant sync undo.
            if(task!=null)task.cancel();phase="Reversing partial operation";cancelled=false;
            String message=HomebasePlugin.reason(error);plugin.getLogger().warning(operation+" failed: "+message);
            if(applied==0){markFailed(message,true);return;}
            task=Bukkit.getScheduler().runTaskTimer(plugin,()->{
                try{
                    int batch=plugin.getConfig().getInt("placement.blocks-per-tick");
                    for(int k=0;k<batch&&applied>0;k++){
                        Cell c=changes.get(--applied);Block b=world.getBlockAt(c.p().x(),c.p().y(),c.p().z());
                        if(!b.getBlockData().getAsString().equals(c.after()))throw new IllegalStateException("Concurrent change prevents automatic reversal at "+c.p());
                        b.setBlockData(Bukkit.createBlockData(c.before()),false);
                    }
                    if(applied==0)markFailed(message+"; partial changes reversed",true);
                }catch(Exception e){markFailed(message+"; recovery required: "+HomebasePlugin.reason(e),false);}
            },1,1);
        }
        void markFailed(String error,boolean restored){
            instance.state=restored?(operation.equals("install")?State.REMOVED:previousState):State.ERROR;instance.error=error;try{plugin.store.save(instance);}catch(Exception e){plugin.getLogger().severe("Recovery state save failed: "+e);}
            release();current=null;
            if(actor!=null){Player p=Bukkit.getPlayer(actor);if(p!=null)plugin.tell(p,error);}
        }
        void release(){if(task!=null)task.cancel();for(Chunk c:tickets)c.removePluginChunkTicket(plugin);tickets.clear();}
    }
    static StructureRotation rotation(int r){return switch(r){case 0->StructureRotation.NONE;case 90->StructureRotation.CLOCKWISE_90;case 180->StructureRotation.CLOCKWISE_180;case 270->StructureRotation.COUNTERCLOCKWISE_90;default->throw new IllegalArgumentException("Invalid rotation");};}
}
