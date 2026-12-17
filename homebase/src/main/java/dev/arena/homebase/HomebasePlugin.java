package dev.arena.homebase;

import java.io.*;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.logging.Level;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.*;
import org.bukkit.plugin.java.JavaPlugin;
import static dev.arena.homebase.InstanceStore.*;

public final class HomebasePlugin extends JavaPlugin implements Listener,CommandExecutor,TabCompleter {
    MapLibrary library;InstanceStore store;PlacementService placements;EncounterService encounters;ControlPanel panel;ServerTools tools;
    PearlCannonRules pearlCannons;boolean recoveryBlocked;private String lockReason="Starting";private boolean unlocked;
    public Path directory(String name)throws IOException{Path p=getDataFolder().toPath().resolve(name);Files.createDirectories(p);return p;}
    @Override public void onEnable(){
        try{
            saveDefaultConfig();getConfig().options().copyDefaults(true);saveConfig();validateConfig();directory("maps");directory("instances");directory("kits");
            library=new MapLibrary(this);store=new InstanceStore(this);placements=new PlacementService(this);encounters=new EncounterService(this);tools=new ServerTools(this);panel=new ControlPanel(this);pearlCannons=new PearlCannonRules(this);
            store.load();Objects.requireNonNull(getCommand(Names.COMMAND)).setExecutor(this);Objects.requireNonNull(getCommand(Names.COMMAND)).setTabCompleter(this);
            Bukkit.getPluginManager().registerEvents(this,this);checkPrerequisite();
            if(ControlPanel.smokeDialog()==null)throw new IllegalStateException("Native dialog API returned null");
            getLogger().info("HOMEBASE_NATIVE_DIALOG_API_OK");
            Bukkit.getScheduler().runTaskTimer(this,this::checkPrerequisite,100,100);
            getLogger().info("Independent Homebase prototype 0.2.0 — not affiliated with homebasemc.com. "+(unlocked?"Prerequisite present.":"LOCKED: "+lockReason));
        }catch(Exception e){getLogger().log(Level.SEVERE,"Cannot initialize Homebase",e);Bukkit.getPluginManager().disablePlugin(this);}
    }
    @Override public void onDisable(){if(pearlCannons!=null)pearlCannons.close();if(panel!=null)panel.close();if(placements!=null)placements.shutdown();if(encounters!=null)encounters.close();if(library!=null)library.invalidate();if(tools!=null)tools.close();Bukkit.getScheduler().cancelTasks(this);}
    private void validateConfig(){
        bounded("placement.blocks-per-tick",1,2000);bounded("placement.max-volume",1,100000);bounded("placement.max-dimension",1,128);bounded("placement.max-chunks",1,64);bounded("placement.max-instances",1,24);
        bounded("bots.max-total",1,64);bounded("bots.max-active-encounters",1,8);bounded("bots.tick-interval",1,20);bounded("bots.encounter-timeout-seconds",30,3600);bounded("combat.tag-seconds",0,300);
        double radius=getConfig().getDouble("combat.pearl-blast-exclusion-radius",16);if(!Double.isFinite(radius)||radius<1||radius>64)throw new IllegalArgumentException("combat.pearl-blast-exclusion-radius must be 1..64");
        double cap=getConfig().getDouble("combat.blocked-pearl-speed-cap",3.0);if(!Double.isFinite(cap)||cap<2.0||cap>20)throw new IllegalArgumentException("combat.blocked-pearl-speed-cap must be 2.0..20");
        for(String s:getConfig().getStringList("items.banned-materials"))if(Material.matchMaterial(s)==null)throw new IllegalArgumentException("Unknown banned material: "+s);
    }
    private void bounded(String key,int min,int max){if(!getConfig().isInt(key)||getConfig().getInt(key)<min||getConfig().getInt(key)>max)throw new IllegalArgumentException(key+" must be "+min+".."+max);}
    private void checkPrerequisite(){
        try{
            RequiredMapArchive.require(directory("maps"));lockReason="";
            if(!unlocked){unlocked=true;if(enabled("bots"))encounters.enable();if(enabled("maps"))library.refresh(()->getLogger().info("Map scan: "+library.packages().size()+" packages, "+library.errors().size()+" errors"));}
        }catch(Exception e){lockReason=reason(e);if(unlocked){unlocked=false;encounters.close();library.invalidate();panel.clearPreviews();getLogger().warning("Operational modules locked: "+lockReason);}}
    }
    public boolean operational(){
        if(!unlocked)return false;
        try{RequiredMapArchive.require(directory("maps"));return true;}catch(IOException e){return false;}
    }
    public void requireOperational(){if(!operational())throw new IllegalStateException(lockReason.isBlank()?"Required external map archive was removed":lockReason);}
    public String status(){return operational()?"External archive present (contents unverified)":"LOCKED: "+lockReason;}
    public boolean enabled(String module){return operational()&&getConfig().getBoolean("modules."+module,false);}
    public void toggle(String module)throws Exception{
        requireOperational();if(!List.of("maps","bots","combat","items","kits","teams","staff").contains(module))throw new IllegalArgumentException("Unknown module");
        boolean enable=!getConfig().getBoolean("modules."+module);
        if(!enable&&module.equals("maps")&&placements.busy())throw new IllegalStateException("Cancel the current placement and wait for recovery before disabling Maps");
        if(!enable&&(module.equals("maps")||module.equals("bots")))encounters.close();
        if(!enable&&module.equals("maps")){library.invalidate();panel.clearPreviews();}
        if(!enable&&module.equals("combat"))tools.clearTags();
        getConfig().set("modules."+module,enable);saveConfig();
        if(enable&&module.equals("maps"))library.refresh(()->{});
        if(enable&&(module.equals("maps")||module.equals("bots"))&&enabled("bots")&&enabled("maps"))encounters.enable();
    }
    public void tell(CommandSender p,String message){p.sendMessage(getConfig().getString("message-prefix","[Homebase] ")+message);}
    public void audit(UUID actor,String message){
        String line=Instant.now()+" "+(actor==null?"SYSTEM":actor)+" "+message.replace('\n',' ').replace('\r',' ')+"\n";
        getLogger().info(line.strip());
        try{Files.writeString(getDataFolder().toPath().resolve("audit.log"),line,StandardOpenOption.CREATE,StandardOpenOption.APPEND);}catch(IOException e){getLogger().warning("Audit log write failed: "+e.getMessage());}
    }
    static String reason(Throwable e){while(e.getCause()!=null&&e.getCause()!=e)e=e.getCause();String s=e.getMessage();return s==null?e.getClass().getSimpleName():s.substring(0,Math.min(400,s.length()));}
    @Override public boolean onCommand(CommandSender sender,Command cmd,String label,String[] args){
        if(!sender.hasPermission(Names.PERMISSION+"admin")){tell(sender,"You do not have permission.");return true;}
        try{
            if(args.length==0){if(sender instanceof Player p)panel.home(p);else tell(sender,status());return true;}
            if(args[0].equalsIgnoreCase("status")){tell(sender,status());tell(sender,"Packages="+library.packages().size()+"; instances="+store.instances.size()+"; "+placements.progress()+"; "+encounters.availability());return true;}
            requireOperational();
            if(args.length==2&&args[0].equalsIgnoreCase("maps")&&args[1].equalsIgnoreCase("refresh")){require(sender,"maps");library.refresh(()->tell(sender,"Library refreshed: "+library.packages().size()+" valid, "+library.errors().size()+" errors. No structures pasted."));return true;}
            if(args[0].equalsIgnoreCase("cancel")){require(sender,"maps");placements.cancel();tell(sender,"Cancellation requested; applied blocks will be reversed when possible.");return true;}
            if(sender instanceof Player p&&tools.command(p,args))return true;
            tell(sender,"/homebase | status | maps refresh | cancel | kit save <name> | kit give <name> | team <name|leave> | announce <message>");
        }catch(Exception e){tell(sender,reason(e));}return true;
    }
    void require(CommandSender p,String permission){if(!p.hasPermission(Names.PERMISSION+permission))throw new IllegalStateException("Missing permission: "+Names.PERMISSION+permission);}
    @Override public List<String> onTabComplete(CommandSender s,Command c,String alias,String[] args){if(!s.hasPermission(Names.PERMISSION+"admin"))return List.of();if(args.length==1)return List.of("status","maps","cancel","kit","team","announce").stream().filter(x->x.startsWith(args[0].toLowerCase(Locale.ROOT))).toList();return List.of();}
    private boolean editing(Location l){return store!=null&&store.instances.values().stream().anyMatch(i->(i.state==State.INSTALLING||i.state==State.RESETTING||i.state==State.ERROR)&&i.contains(l));}
    @EventHandler(ignoreCancelled=true) public void move(PlayerMoveEvent e){if(e.hasChangedBlock()&&editing(e.getTo()))e.setCancelled(true);}
    @EventHandler(ignoreCancelled=true) public void teleport(PlayerTeleportEvent e){if(editing(e.getTo()))e.setCancelled(true);}
    @EventHandler(ignoreCancelled=true) public void place(BlockPlaceEvent e){if(editing(e.getBlock().getLocation()))e.setCancelled(true);}
    @EventHandler(ignoreCancelled=true) public void breakBlock(BlockBreakEvent e){if(editing(e.getBlock().getLocation()))e.setCancelled(true);}
    @EventHandler(ignoreCancelled=true) public void physics(BlockPhysicsEvent e){if(editing(e.getBlock().getLocation()))e.setCancelled(true);}
    @EventHandler(ignoreCancelled=true) public void flow(BlockFromToEvent e){if(editing(e.getBlock().getLocation())||editing(e.getToBlock().getLocation()))e.setCancelled(true);}
    @EventHandler(ignoreCancelled=true) public void piston(BlockPistonExtendEvent e){if(editing(e.getBlock().getLocation())||e.getBlocks().stream().anyMatch(b->editing(b.getLocation())||editing(b.getRelative(e.getDirection()).getLocation())))e.setCancelled(true);}
    @EventHandler(ignoreCancelled=true) public void retract(BlockPistonRetractEvent e){if(editing(e.getBlock().getLocation())||e.getBlocks().stream().anyMatch(b->editing(b.getLocation())||editing(b.getRelative(e.getDirection()).getLocation())))e.setCancelled(true);}
    @EventHandler(ignoreCancelled=true) public void explode(EntityExplodeEvent e){e.blockList().removeIf(b->editing(b.getLocation()));}
    @EventHandler(ignoreCancelled=true) public void blockExplode(BlockExplodeEvent e){e.blockList().removeIf(b->editing(b.getLocation()));}
    @EventHandler(ignoreCancelled=true) public void change(EntityChangeBlockEvent e){if(editing(e.getBlock().getLocation()))e.setCancelled(true);}
    @EventHandler public void quit(PlayerQuitEvent e){panel.forget(e.getPlayer().getUniqueId());}
    static boolean tileMaterial(Material m){String n=m.name();return n.contains("CHEST")||n.contains("SHULKER_BOX")||n.endsWith("SIGN")||n.endsWith("HANGING_SIGN")||n.contains("BANNER")||n.endsWith("HEAD")||n.endsWith("SKULL")||n.endsWith("BED")||n.contains("FURNACE")||n.contains("CAMPFIRE")||n.contains("COMMAND_BLOCK")||n.contains("SCULK")||Set.of("BARREL","BEACON","BEEHIVE","BEE_NEST","BELL","BREWING_STAND","CHISELED_BOOKSHELF","COMPARATOR","CONDUIT","CRAFTER","DAYLIGHT_DETECTOR","DECORATED_POT","DISPENSER","DROPPER","ENCHANTING_TABLE","END_GATEWAY","END_PORTAL","HOPPER","JIGSAW","JUKEBOX","LECTERN","MOVING_PISTON","PISTON_HEAD","SPAWNER","STRUCTURE_BLOCK","TRIAL_SPAWNER","VAULT").contains(n);}
}
