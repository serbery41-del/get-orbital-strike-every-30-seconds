package dev.arena.homebase;

import java.util.*;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.scheduler.BukkitTask;
import static dev.arena.homebase.InstanceStore.*;

public final class ControlPanel implements Listener,AutoCloseable {
    @FunctionalInterface interface Action{void run()throws Exception;}
    private static final class Page implements InventoryHolder {
        final UUID owner;final Map<Integer,Action> actions=new HashMap<>();Inventory inventory;
        Page(Player p){owner=p.getUniqueId();}public Inventory getInventory(){return inventory;}
    }
    private record Selection(MapPackage map,Location origin,int rotation,PlacementService.Policy policy){}
    private record Preview(UUID world,Geometry.Box box,long expires){}
    private final HomebasePlugin plugin;private final Map<UUID,Selection> selections=new HashMap<>();private final Map<UUID,Preview> previews=new HashMap<>();private final BukkitTask previewTask;
    ControlPanel(HomebasePlugin p){plugin=p;Bukkit.getPluginManager().registerEvents(this,p);previewTask=Bukkit.getScheduler().runTaskTimer(p,this::particles,10,10);}
    private Page page(Player p,String title){Page page=new Page(p);page.inventory=Bukkit.createInventory(page,54,title.substring(0,Math.min(60,title.length())));return page;}
    private ItemStack item(Material m,String name,String... lore){ItemStack i=new ItemStack(m);ItemMeta meta=i.getItemMeta();meta.setDisplayName(ChatColor.AQUA+name);meta.setLore(Arrays.stream(lore).map(s->ChatColor.GRAY+s).toList());i.setItemMeta(meta);return i;}
    private void button(Page page,int slot,Material icon,String name,String permission,Action action,String... lore){page.inventory.setItem(slot,item(icon,name,lore));if(action!=null)page.actions.put(slot,()->{Player p=Bukkit.getPlayer(page.owner);if(p==null||!p.hasPermission(Names.PERMISSION+"admin")||!p.hasPermission(Names.PERMISSION+permission))throw new IllegalStateException("Permission revoked");action.run();});}
    private void show(Player p,Page page){p.openInventory(page.inventory);}
    private void back(Page page,Player p){button(page,45,Material.ARROW,"Back to overview","admin",()->home(p));}
    public void home(Player p){
        Page page=page(p,plugin.getConfig().getString("display-name","Homebase")+" · Control panel");
        button(page,4,Material.NETHER_STAR,"Server overview","admin",null,plugin.status(),"Paper target: 1.21.11 / Java 21","Placement: "+plugin.placements.progress(),"Bots: "+plugin.encounters.botCount()+" · active: "+plugin.encounters.activeCount());
        button(page,10,Material.MAP,"Maps & structures","maps",()->maps(p,0),"Browse validated packages; never auto-paste");
        button(page,11,Material.END_PORTAL_FRAME,"Installed encounters","maps",()->instances(p,0),"Separate from the available ZIP library");
        button(page,12,Material.IRON_SWORD,"Practice / defender bots","bots",()->bots(p),plugin.encounters.availability(),"NPCs attach to installed map encounters");
        button(page,13,Material.CHEST,"Kits","kits",()->kits(p),"Save inventory with /homebase kit save <name>");
        button(page,14,Material.COMPARATOR,"Module switches","modules",()->modules(p),"Only genuinely implemented modules are listed");
        button(page,15,Material.SHIELD,"Combat & team rules","admin",()->rules(p),"Combat tags, friendly fire, banned items");
        button(page,16,Material.WRITABLE_BOOK,"Staff tools","staff",()->staff(p),"Audit log and announcements");
        button(page,28,Material.BARRIER,"World tools / SMP powers","admin",null,"Not implemented in v0.1","No fake WorldEdit or SMP mode buttons");
        button(page,31,Material.PAPER,"External map archive required","admin",null,"Place your own file here:","plugins/Homebase/maps/","all maps in one.zip","Not included; never downloaded automatically","Presence is not content/compatibility validation");
        button(page,49,Material.REDSTONE,"Refresh status","admin",()->home(p));show(p,page);
    }
    void maps(Player p,int number){
        Page page=page(p,"Map library · "+(number+1));List<MapPackage> maps=plugin.library.packages().values().stream().sorted(Comparator.comparing(MapPackage::id)).toList();
        int start=Math.max(0,number)*36;
        for(int n=start;n<Math.min(start+36,maps.size());n++){
            MapPackage map=maps.get(n);Schematic s=map.schematic();long installed=plugin.store.instances.values().stream().filter(i->i.state!=State.REMOVED&&i.map.id().equals(map.id())).count();
            button(page,n-start,map.defenders().isEmpty()?Material.FILLED_MAP:Material.DIAMOND_SWORD,map.name(),"maps",()->{
                plugin.requireOperational();Location origin=p.getLocation().getBlock().getLocation().add(4,0,4);selections.put(p.getUniqueId(),new Selection(map,origin,map.rotations().getFirst(),PlacementService.Policy.REJECT));selection(p);
            },"ID: "+map.id()+" · "+map.version(),"By "+map.author(),map.description(),"Size: "+s.width()+" × "+s.height()+" × "+s.length(),"Dimension: "+map.dimension()+" · "+map.category(),"Players: "+map.players()+" · difficulty: "+map.difficulty(),"Defenders: "+map.defenders().size()+" · "+map.defenders().stream().map(MapPackage.Defender::type).distinct().toList(),"Installed instances: "+installed,map.defenders().isEmpty()?"Decorative structure":"Requires compatible Citizens plugin");
        }
        button(page,38,Material.BOOK,"How to add maps","maps",()->plugin.tell(p,Names.MAP_HELP),"Download a map and put the .zip in","plugins/Homebase/maps on your server","to have that structure in your server.","Some of the structures come with","bots defending them!","Required large bundle is a separate prerequisite.");
        button(page,40,Material.EMERALD,"Refresh library","maps",()->{plugin.requireOperational();plugin.library.refresh(()->{plugin.tell(p,"Scan complete. No structures were pasted.");if(p.isOnline())maps(p,number);});},plugin.library.loading()?"Scan running":"Scan packages asynchronously");
        button(page,42,Material.REDSTONE_TORCH,"Validation errors: "+plugin.library.errors().size(),"maps",()->{plugin.library.errors().forEach((file,error)->plugin.tell(p,file+": "+error));},"Click for actionable errors in chat");
        if(number>0)button(page,48,Material.ARROW,"Previous","maps",()->maps(p,number-1));if(start+36<maps.size())button(page,50,Material.ARROW,"Next","maps",()->maps(p,number+1));back(page,p);show(p,page);
    }
    private void selection(Player p){
        Selection s=selections.get(p.getUniqueId());if(s==null){maps(p,0);return;}Page page=page(p,"Install · "+s.map.name());Location l=s.origin;
        button(page,4,Material.MAP,s.map.name(),"maps",null,"World: "+l.getWorld().getName(),"Origin: "+l.getBlockX()+", "+l.getBlockY()+", "+l.getBlockZ(),"Rotation: "+s.rotation+"°","Policy: "+s.policy,"Defenders: "+s.map.defenders().size(),"Bounds include air; Replace can erase builds");
        button(page,19,Material.COMPASS,"Set origin near my current position","maps",()->{selections.put(p.getUniqueId(),new Selection(s.map,p.getLocation().getBlock().getLocation().add(4,0,4),s.rotation,s.policy));selection(p);},"Moves origin 4 blocks east and south","Does not paste or teleport anything");
        button(page,20,Material.ENDER_PEARL,"Cycle loaded world","maps",()->{List<World> worlds=Bukkit.getWorlds();World w=worlds.get((worlds.indexOf(l.getWorld())+1)%worlds.size());Location next=l.clone();next.setWorld(w);selections.put(p.getUniqueId(),new Selection(s.map,next,s.rotation,s.policy));selection(p);},"Current: "+l.getWorld().getName(),"Retains coordinates; no automatic teleport");
        button(page,21,Material.CLOCK,"Rotate","maps",()->{List<Integer> r=s.map.rotations();selections.put(p.getUniqueId(),new Selection(s.map,l,r.get((r.indexOf(s.rotation)+1)%r.size()),s.policy));selection(p);},"Rotates blocks, entry, bounds, and bot spawns");
        button(page,22,Material.PISTON,"Collision policy: "+s.policy,"maps",()->{var policies=PlacementService.Policy.values();selections.put(p.getUniqueId(),new Selection(s.map,l,s.rotation,policies[(s.policy.ordinal()+1)%policies.length]));selection(p);},"REJECT: abort on changed non-air blocks","PRESERVE: retain existing non-air blocks","REPLACE: explicitly overwrite blocks","Block entities are always refused in v0.1");
        button(page,23,Material.GLOWSTONE_DUST,"Preview bounds for 15 seconds","maps",()->preview(p,s),"Particles only; no blocks are changed");
        button(page,25,Material.LIME_CONCRETE,"Install structure…","maps",()->confirm(p,"INSTALL / "+s.policy,()->{
            plugin.requireOperational();MapPackage current=plugin.library.packages().get(s.map.id());if(current==null||!current.hash().equals(s.map.hash()))throw new IllegalStateException("Package library changed; select it again");
            plugin.placements.install(p.getUniqueId(),s.map,l,s.rotation,s.policy,i->{plugin.tell(p,"Installed "+i.map.name()+" · "+i.id);if(p.isOnline())instance(p,i);});p.closeInventory();
        },()->selection(p),"World: "+l.getWorld().getName(),"Origin: "+l.getBlockX()+", "+l.getBlockY()+", "+l.getBlockZ(),"Rotation: "+s.rotation+"° · Policy: "+s.policy),"Review placement and confirm on next screen");
        button(page,49,Material.ARROW,"Back to library","maps",()->maps(p,0));show(p,page);
    }
    private void confirm(Player p,String title,Action action,Action back,String... details){
        Page page=page(p,"Confirm · "+title);button(page,13,Material.PAPER,"Review operation","maps",null,details);
        button(page,30,Material.RED_CONCRETE,"Cancel","maps",back);button(page,32,Material.LIME_CONCRETE,"Confirm "+title,"maps",action,"Rechecks permissions and world preflight","Snapshot is saved before block changes");show(p,page);
    }
    void instances(Player p,int number){
        Page page=page(p,"Installed structures · "+(number+1));List<Instance> list=plugin.store.instances.values().stream().filter(i->i.state!=State.REMOVED).toList();int start=number*36;
        for(int n=start;n<Math.min(start+36,list.size());n++){Instance i=list.get(n);button(page,n-start,i.state==State.ERROR?Material.RED_CONCRETE:Material.END_STONE_BRICKS,i.map.name(),"maps",()->instance(p,i),i.id.toString(),"State: "+i.state+" · cycle "+i.cycle,"Origin: "+i.origin,"Source snapshot: "+i.map.hash().substring(0,12),i.error);}
        if(number>0)button(page,48,Material.ARROW,"Previous","maps",()->instances(p,number-1));if(start+36<list.size())button(page,50,Material.ARROW,"Next","maps",()->instances(p,number+1));back(page,p);show(p,page);
    }
    private void instance(Player p,Instance i){
        Page page=page(p,"Encounter · "+i.map.name());button(page,4,Material.PAPER,i.map.name(),"maps",null,"State: "+i.state,"Placement: "+plugin.placements.progress(),"Origin: "+i.origin,"Players must leave before reset/rollback",i.error);
        button(page,20,Material.DIAMOND_SWORD,"Activate defenders","bots",()->{plugin.encounters.start(i);instance(p,i);},"Manual activation; waves from defenders.yml","Entering players join the active encounter");
        button(page,22,Material.BARRIER,"Stop defenders…","bots",()->confirm(p,"STOP ENCOUNTER",()->{plugin.require(p,"bots");plugin.requireOperational();plugin.encounters.stop(i,"Stopped by administrator",State.DISABLED);instance(p,i);},()->instance(p,i),"Requires reset before another attempt"));
        button(page,24,Material.CLOCK,"Reset structure…","maps",()->confirm(p,"RESET",()->{plugin.placements.reset(p.getUniqueId(),i,false,j->{plugin.tell(p,"Reset complete");if(p.isOnline())instance(p,j);});p.closeInventory();},()->instance(p,i),"Restores installed region from its saved baseline","Refuses occupied regions and block entities","Only this instance's coordinates are edited"));
        button(page,31,Material.RED_CONCRETE,"Rollback / remove structure…","maps",()->confirm(p,"ROLLBACK",()->{plugin.placements.reset(p.getUniqueId(),i,true,j->{plugin.tell(p,"Rollback complete; instance retired");if(p.isOnline())instances(p,0);});p.closeInventory();},()->instance(p,i),"Restores blocks that existed before installation","Refuses conflicts with later block edits","Never deletes the source ZIP"));
        button(page,49,Material.ARROW,"Back to instances","maps",()->instances(p,0));show(p,page);
    }
    private void modules(Player p){Page page=page(p,"Module switches");int n=10;for(String name:List.of("maps","bots","combat","items","kits","teams","staff")){boolean on=plugin.getConfig().getBoolean("modules."+name);button(page,n++,on?Material.LIME_DYE:Material.GRAY_DYE,name+": "+(on?"ON":"OFF"),"modules",()->{plugin.toggle(name);plugin.audit(p.getUniqueId(),"module toggled "+name);modules(p);},"Maps/bots require the external archive","Disabling maps also stops encounters","Active placement must finish/cancel first");}back(page,p);show(p,page);}
    private void bots(Player p){Page page=page(p,"Defender bot provider");button(page,13,Material.PLAYER_HEAD,"Citizens adapter","bots",null,plugin.encounters.availability(),"Player NPCs, bounded chase, LOS and reach checks","Melee / archer / heavy / captain roles","Easy/normal/hard affect reaction and movement","Mace, shield timing, healing and crit AI: not implemented","Select an installed encounter to activate its guards");button(page,31,Material.MAP,"Installed encounters","maps",()->instances(p,0));back(page,p);show(p,page);}
    private void kits(Player p)throws Exception{Page page=page(p,"Saved kits");int n=0;for(String name:plugin.tools.kits()){if(n>=36)break;button(page,n++,Material.CHEST,name,"kits",()->kit(p,name),"Preview before replacing your inventory");}button(page,40,Material.BOOK,"Save a kit","kits",()->plugin.tell(p,"Use /homebase kit save <name> to capture your inventory, armor and offhand."));back(page,p);show(p,page);}
    private void kit(Player p,String name)throws Exception{Page page=page(p,"Kit preview · "+name);ItemStack[] items=plugin.tools.readKit(name);for(int n=0;n<Math.min(41,items.length);n++)if(items[n]!=null)page.inventory.setItem(n,items[n].clone());button(page,49,Material.LIME_CONCRETE,"Replace my inventory with this kit","kits",()->{plugin.tools.giveKit(name,p);p.closeInventory();},"Destructive: current inventory is replaced","Ender chest is unchanged","Blocked while combat-tagged");button(page,45,Material.ARROW,"Back","kits",()->kits(p));show(p,page);}
    private void rules(Player p){Page page=page(p,"Combat / item / team rules");button(page,13,Material.SHIELD,"Current rules","admin",null,"Combat tag: "+plugin.getConfig().getInt("combat.tag-seconds")+"s","Command teleports blocked: "+plugin.getConfig().getBoolean("combat.block-teleport-in-combat"),"Friendly fire: "+plugin.getConfig().getBoolean("combat.friendly-fire"),"Banned materials: "+plugin.getConfig().getStringList("items.banned-materials"),"Edit config.yml and restart for numeric/list changes","/homebase team <name|leave>","Enchantment limits / recipe editing: not implemented");back(page,p);show(p,page);}
    private void staff(Player p){Page page=page(p,"Staff tools");button(page,13,Material.WRITABLE_BOOK,"Audit & announcements","staff",null,"Audit file: plugins/Homebase/audit.log","/homebase announce <message>","Combat logout: audit only, no automatic punishment","Vanish / anti-cheat / moderation: not implemented");back(page,p);show(p,page);}
    private void preview(Player p,Selection s){plugin.requireOperational();if(previews.size()>=4&&!previews.containsKey(p.getUniqueId()))throw new IllegalStateException("Four previews already active; wait for one to expire");previews.put(p.getUniqueId(),new Preview(s.origin.getWorld().getUID(),s.map.bounds().transform(new Geometry.Vec(s.origin.getBlockX(),s.origin.getBlockY(),s.origin.getBlockZ()),s.rotation),System.currentTimeMillis()+15000));p.closeInventory();plugin.tell(p,"15-second bounding-box preview. No blocks placed.");}
    private void particles(){
        previews.entrySet().removeIf(e->e.getValue().expires<System.currentTimeMillis()||Bukkit.getPlayer(e.getKey())==null);
        for(var e:previews.entrySet()){
            Player p=Bukkit.getPlayer(e.getKey());Preview v=e.getValue();if(p==null||!p.hasPermission(Names.PERMISSION+"maps")||!p.getWorld().getUID().equals(v.world))continue;
            var a=v.box.min();var b=v.box.max();int[][] corners={{a.x(),a.y(),a.z()},{b.x()+1,a.y(),a.z()},{a.x(),b.y()+1,a.z()},{a.x(),a.y(),b.z()+1},{b.x()+1,b.y()+1,a.z()},{b.x()+1,a.y(),b.z()+1},{a.x(),b.y()+1,b.z()+1},{b.x()+1,b.y()+1,b.z()+1}};
            for(int i=0;i<8;i++)for(int j=i+1;j<8;j++){int count=0;for(int k=0;k<3;k++)if(corners[i][k]!=corners[j][k])count++;if(count!=1)continue;for(int n=0;n<6;n++){double t=n/5.;p.spawnParticle(Particle.END_ROD,corners[i][0]+(corners[j][0]-corners[i][0])*t,corners[i][1]+(corners[j][1]-corners[i][1])*t,corners[i][2]+(corners[j][2]-corners[i][2])*t,1,0,0,0,0);}}
        }
    }
    @EventHandler public void click(InventoryClickEvent e){
        if(!(e.getView().getTopInventory().getHolder() instanceof Page page))return;e.setCancelled(true);
        if(!(e.getWhoClicked() instanceof Player p)||!page.owner.equals(p.getUniqueId())||e.getRawSlot()<0||e.getRawSlot()>=54)return;
        if(!e.getClick().isLeftClick()&&!e.getClick().isRightClick())return;
        Action action=page.actions.get(e.getRawSlot());if(action!=null)Bukkit.getScheduler().runTask(plugin,()->{if(p.isOnline()&&p.getOpenInventory().getTopInventory()==page.inventory){try{action.run();}catch(Exception ex){plugin.tell(p,HomebasePlugin.reason(ex));}}});
    }
    @EventHandler public void drag(InventoryDragEvent e){if(e.getView().getTopInventory().getHolder() instanceof Page)e.setCancelled(true);}
    public void clearPreviews(){previews.clear();selections.clear();}
    public void forget(UUID id){previews.remove(id);selections.remove(id);}
    public void close(){previewTask.cancel();clearPreviews();for(Player p:Bukkit.getOnlinePlayers())if(p.getOpenInventory().getTopInventory().getHolder() instanceof Page)p.closeInventory();}
}
