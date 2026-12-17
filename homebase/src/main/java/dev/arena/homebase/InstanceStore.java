package dev.arena.homebase;

import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.configuration.file.YamlConfiguration;
import static dev.arena.homebase.Geometry.*;

public final class InstanceStore {
    public enum State {INSTALLING,READY,ACTIVE,COMPLETED,RESETTING,DISABLED,ERROR,REMOVED}
    public static final class Instance {
        public final UUID id,world;public final Vec origin;public final int rotation;public final MapPackage map;
        public State state=State.INSTALLING;public long completedAt;public int cycle;public String error="";
        public final Set<UUID> participants=new HashSet<>();
        Instance(UUID id,UUID world,Vec origin,int rotation,MapPackage map){this.id=id;this.world=world;this.origin=origin;this.rotation=rotation;this.map=map;}
        public Box bounds(){return map.bounds().transform(origin,rotation);}
        public Location location(Vec v){Vec p=v.rotate(rotation).add(origin);return new Location(Bukkit.getWorld(world),p.x()+.5,p.y(),p.z()+.5);}
        public boolean contains(Location l){return l.getWorld()!=null&&world.equals(l.getWorld().getUID())&&bounds().contains(new Vec(l.getBlockX(),l.getBlockY(),l.getBlockZ()));}
    }
    public record Cell(Vec p,String before,String after){}
    private final HomebasePlugin plugin;
    public final Map<UUID,Instance> instances=new LinkedHashMap<>();
    InstanceStore(HomebasePlugin p){plugin=p;}
    public Path dir(UUID id)throws IOException{return plugin.directory("instances").resolve(id.toString());}
    public void load(){
        try(var dirs=Files.list(plugin.directory("instances"))){for(Path dir:dirs.filter(Files::isDirectory).toList()){
            try{
                YamlConfiguration y=YamlConfiguration.loadConfiguration(dir.resolve("instance.yml").toFile());UUID id=UUID.fromString(dir.getFileName().toString());
                if(!id.toString().equals(y.getString("id")))throw new IOException("Instance id mismatch");
                MapPackage map=MapPackage.load(dir.resolve("package.zip"),plugin.getConfig().getInt("placement.max-volume"),plugin.getConfig().getInt("placement.max-dimension"));
                if(!map.hash().equals(y.getString("package-hash")))throw new IOException("Stored package hash mismatch");
                Instance i=new Instance(id,UUID.fromString(y.getString("world")),MapPackage.vec(y.getList("origin")),y.getInt("rotation"),map);
                if(!map.rotations().contains(i.rotation))throw new IOException("Invalid stored rotation");
                i.state=State.valueOf(y.getString("state","ERROR"));i.completedAt=y.getLong("completed-at");i.cycle=y.getInt("cycle");i.error=y.getString("error","");
                if(Set.of(State.ACTIVE,State.INSTALLING,State.RESETTING).contains(i.state)){i.state=State.ERROR;i.error="Interrupted operation/encounter. Inspect region; restore using Recovery rollback in panel.";save(i);}
                instances.put(id,i);
            }catch(Exception e){plugin.getLogger().severe("Cannot load instance "+dir.getFileName()+": "+HomebasePlugin.reason(e)+". Directory retained; inspect before installing overlapping maps.");plugin.recoveryBlocked=true;}
        }}catch(IOException e){plugin.getLogger().severe("Instance load failed: "+e);plugin.recoveryBlocked=true;}
    }
    public void create(Instance i)throws Exception{
        Path dir=dir(i.id);Files.createDirectories(dir);
        byte[] source=Files.readAllBytes(plugin.directory("maps").resolve(i.map.file()));
        atomic(dir.resolve("package.zip"),source);
        MapPackage copy=MapPackage.load(dir.resolve("package.zip"),plugin.getConfig().getInt("placement.max-volume"),plugin.getConfig().getInt("placement.max-dimension"));
        if(!copy.hash().equals(i.map.hash()))throw new IOException("Package changed since preview; refresh and try again");
        save(i);instances.put(i.id,i);
    }
    public void save(Instance i)throws IOException{
        YamlConfiguration y=new YamlConfiguration();y.set("id",i.id.toString());y.set("world",i.world.toString());y.set("origin",List.of(i.origin.x(),i.origin.y(),i.origin.z()));y.set("rotation",i.rotation);y.set("package-hash",i.map.hash());y.set("state",i.state.name());y.set("completed-at",i.completedAt);y.set("cycle",i.cycle);y.set("error",i.error);
        atomic(dir(i.id).resolve("instance.yml"),y.saveToString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
    public static void writeCells(Path file,List<Cell> cells)throws IOException{
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();try(DataOutputStream out=new DataOutputStream(bytes)){
            out.writeInt(0x48425331);out.writeInt(cells.size());for(Cell c:cells){out.writeInt(c.p.x());out.writeInt(c.p.y());out.writeInt(c.p.z());out.writeUTF(c.before);out.writeUTF(c.after);}
        }atomic(file,bytes.toByteArray());
    }
    public static List<Cell> readCells(Path file,int max)throws IOException{
        if(Files.size(file)>128L*1024*1024)throw new IOException("Oversized recovery journal");
        try(DataInputStream in=new DataInputStream(Files.newInputStream(file))){
            if(in.readInt()!=0x48425331)throw new IOException("Unknown journal version");int count=in.readInt();if(count<0||count>max)throw new IOException("Journal size out of range");
            List<Cell> cells=new ArrayList<>();Set<Vec> seen=new HashSet<>();
            for(int n=0;n<count;n++){Vec p=new Vec(in.readInt(),in.readInt(),in.readInt());String before=in.readUTF(),after=in.readUTF();if(before.length()>1024||after.length()>1024||!seen.add(p))throw new IOException("Invalid recovery journal");cells.add(new Cell(p,before,after));}
            if(in.read()!=-1)throw new IOException("Trailing recovery data");return cells;
        }
    }
    public static void atomic(Path path,byte[] bytes)throws IOException{
        Files.createDirectories(path.getParent());Path temp=path.resolveSibling(path.getFileName()+".tmp");
        try(FileChannel ch=FileChannel.open(temp,StandardOpenOption.CREATE,StandardOpenOption.TRUNCATE_EXISTING,StandardOpenOption.WRITE)){
            java.nio.ByteBuffer b=java.nio.ByteBuffer.wrap(bytes);while(b.hasRemaining())ch.write(b);ch.force(true);
        }
        Files.move(temp,path,StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);
    }
}
