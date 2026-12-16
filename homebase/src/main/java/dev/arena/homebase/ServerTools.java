package dev.arena.homebase;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.bukkit.scoreboard.*;

/** Small implemented supporting modules; no placeholder homes/anti-cheat/SMP claims. */
public final class ServerTools implements Listener,AutoCloseable {
    private final HomebasePlugin plugin;private final Map<UUID,Long> tags=new HashMap<>();
    ServerTools(HomebasePlugin p){plugin=p;Bukkit.getPluginManager().registerEvents(this,p);}
    public void clearTags(){tags.clear();}
    public boolean tagged(Player p){Long until=tags.get(p.getUniqueId());if(until==null)return false;if(until<=System.currentTimeMillis()){tags.remove(p.getUniqueId());return false;}return true;}
    private boolean banned(ItemStack i){return i!=null&&plugin.enabled("items")&&plugin.getConfig().getStringList("items.banned-materials").stream().anyMatch(s->i.getType()==Material.matchMaterial(s));}
    @EventHandler(priority=EventPriority.HIGH,ignoreCancelled=true) public void friendly(EntityDamageByEntityEvent e){
        if(!plugin.enabled("teams")||plugin.getConfig().getBoolean("combat.friendly-fire"))return;
        Entity source=e.getDamager();if(source instanceof Projectile arrow&&arrow.getShooter() instanceof Entity owner)source=owner;
        if(source instanceof Player a&&e.getEntity() instanceof Player b){Team t=Bukkit.getScoreboardManager().getMainScoreboard().getEntryTeam(a.getName());if(t!=null&&t.getName().startsWith("hb_")&&t.hasEntry(b.getName()))e.setCancelled(true);}
    }
    @EventHandler(priority=EventPriority.HIGH,ignoreCancelled=true) public void bannedDamage(EntityDamageByEntityEvent e){if(e.getDamager() instanceof Player p&&banned(p.getInventory().getItemInMainHand()))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void tag(EntityDamageByEntityEvent e){
        if(!plugin.enabled("combat"))return;Entity a=e.getDamager();if(a instanceof Projectile arrow&&arrow.getShooter() instanceof Entity owner)a=owner;
        if(a instanceof Player p&&e.getEntity() instanceof Player q&&!plugin.encounters.isGuard(p)&&!plugin.encounters.isGuard(q)){
            long until=System.currentTimeMillis()+plugin.getConfig().getInt("combat.tag-seconds")*1000L;tags.put(p.getUniqueId(),until);tags.put(q.getUniqueId(),until);
        }
    }
    @EventHandler(ignoreCancelled=true) public void teleport(PlayerTeleportEvent e){if(plugin.enabled("combat")&&plugin.getConfig().getBoolean("combat.block-teleport-in-combat")&&e.getCause()==PlayerTeleportEvent.TeleportCause.COMMAND&&tagged(e.getPlayer())){e.setCancelled(true);plugin.tell(e.getPlayer(),"Command teleport blocked while combat-tagged.");}}
    @EventHandler public void quit(PlayerQuitEvent e){if(tagged(e.getPlayer()))plugin.audit(e.getPlayer().getUniqueId(),"quit while combat-tagged (log only; no kill punishment)");tags.remove(e.getPlayer().getUniqueId());}
    @EventHandler(ignoreCancelled=true) public void interact(PlayerInteractEvent e){if(banned(e.getItem())){e.setCancelled(true);plugin.tell(e.getPlayer(),"This item is disabled by server rules.");}}
    @EventHandler(ignoreCancelled=true) public void craft(CraftItemEvent e){if(banned(e.getCurrentItem()))e.setCancelled(true);}
    @EventHandler(ignoreCancelled=true) public void shoot(EntityShootBowEvent e){if(banned(e.getBow()))e.setCancelled(true);}
    public boolean command(Player p,String[] args)throws Exception{
        if(args[0].equalsIgnoreCase("kit")){
            plugin.require(p,"kits");if(!plugin.enabled("kits"))throw new IllegalStateException("Kits module disabled");
            if(args.length<3)throw new IllegalArgumentException("/homebase kit save <name> | kit give <name> confirm");String name=kitName(args[2]);
            if(args[1].equalsIgnoreCase("save")){saveKit(name,p);plugin.tell(p,"Saved kit "+name+" (inventory, armor, offhand; not ender chest)");}
            else if(args[1].equalsIgnoreCase("give")){if(args.length!=4||!args[3].equalsIgnoreCase("confirm"))throw new IllegalArgumentException("Replaces your inventory. Use /homebase kit give "+name+" confirm");giveKit(name,p);}
            else throw new IllegalArgumentException("Unknown kit action");return true;
        }
        if(args[0].equalsIgnoreCase("team")){
            plugin.require(p,"admin");if(!plugin.enabled("teams"))throw new IllegalStateException("Teams module disabled");if(args.length!=2)throw new IllegalArgumentException("/homebase team <name|leave>");
            Scoreboard board=Bukkit.getScoreboardManager().getMainScoreboard();Team old=board.getEntryTeam(p.getName());
            if(old!=null&&!old.getName().startsWith("hb_"))throw new IllegalStateException("You belong to another plugin's scoreboard team; leave it first");
            if(args[1].equalsIgnoreCase("leave")){if(old!=null)old.removeEntry(p.getName());plugin.tell(p,"Left team");return true;}
            String name=args[1].toLowerCase(Locale.ROOT);if(!name.matches("[a-z0-9_]{1,12}"))throw new IllegalArgumentException("Team name: 1–12 lowercase letters/numbers/_");
            Team t=board.getTeam("hb_"+name);if(t==null)t=board.registerNewTeam("hb_"+name);t.addEntry(p.getName());plugin.tell(p,"Joined "+name);plugin.audit(p.getUniqueId(),"joined team "+name);return true;
        }
        if(args[0].equalsIgnoreCase("announce")){
            plugin.require(p,"staff");if(!plugin.enabled("staff"))throw new IllegalStateException("Staff module disabled");String message=String.join(" ",Arrays.copyOfRange(args,1,args.length));if(message.isBlank()||message.length()>200)throw new IllegalArgumentException("Announcement must be 1–200 characters");Bukkit.broadcastMessage("[Announcement] "+message);plugin.audit(p.getUniqueId(),"announcement "+message);return true;
        }
        return false;
    }
    private String kitName(String name){if(!name.matches("[a-z0-9_-]{1,32}"))throw new IllegalArgumentException("Kit name: lowercase letters/numbers/_/- only");return name;}
    private void saveKit(String name,Player p)throws Exception{
        ItemStack[] contents=p.getInventory().getContents();ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        try(DataOutputStream out=new DataOutputStream(bytes)){out.writeInt(0x48424b31);out.writeInt(contents.length);for(ItemStack i:contents){byte[] item=i==null?new byte[0]:i.serializeAsBytes();if(item.length>1048576)throw new IOException("Kit item data too large");out.writeInt(item.length);out.write(item);}}
        InstanceStore.atomic(plugin.directory("kits").resolve(kitName(name)+".bin"),bytes.toByteArray());plugin.audit(p.getUniqueId(),"kit saved "+name);
    }
    public ItemStack[] readKit(String name)throws Exception{
        Path path=plugin.directory("kits").resolve(kitName(name)+".bin");if(Files.size(path)>8*1024*1024)throw new IOException("Kit too large");
        try(DataInputStream in=new DataInputStream(Files.newInputStream(path))){if(in.readInt()!=0x48424b31)throw new IOException("Unknown kit format");int n=in.readInt();if(n!=41)throw new IOException("Expected 41 inventory slots");ItemStack[] items=new ItemStack[n];for(int i=0;i<n;i++){int len=in.readInt();if(len<0||len>1048576)throw new IOException("Invalid kit item length");byte[] bytes=in.readNBytes(len);if(bytes.length!=len)throw new EOFException();items[i]=len==0?null:ItemStack.deserializeBytes(bytes);}if(in.read()!=-1)throw new IOException("Trailing kit data");return items;}
    }
    public void giveKit(String name,Player p)throws Exception{plugin.requireOperational();plugin.require(p,"kits");if(!plugin.enabled("kits"))throw new IllegalStateException("Kits disabled");if(tagged(p))throw new IllegalStateException("Cannot replace inventory while combat-tagged");ItemStack[] items=readKit(name);for(ItemStack i:items)if(banned(i))throw new IllegalStateException("Kit contains a banned item");p.getInventory().setContents(items);plugin.audit(p.getUniqueId(),"kit given "+name);plugin.tell(p,"Kit applied: "+name);}
    public List<String> kits()throws IOException{try(var paths=Files.list(plugin.directory("kits"))){return paths.map(p->p.getFileName().toString()).filter(n->n.matches("[a-z0-9_-]{1,32}\\.bin")).map(n->n.substring(0,n.length()-4)).sorted().limit(64).toList();}}
    public void close(){tags.clear();}
}
