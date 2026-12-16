package dev.arena.homebase;

import org.bukkit.configuration.file.YamlConfiguration;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import static dev.arena.homebase.Geometry.*;

public record MapPackage(String id,String name,String author,String version,String description,String category,String dimension,int players,String difficulty,String hash,Schematic schematic,Vec entry,Vec spectator,List<Integer> rotations,List<Defender> defenders,List<Reward> rewards,int cooldown,String file) {
    public record Defender(String type,Vec position,String difficulty,double health,double detection,double leash,int cooldown,String weapon,String armor,int wave){}
    public record Reward(String material,int min,int max,int weight){}
    public Box bounds(){return new Box(new Vec(0,0,0),new Vec(schematic.width()-1,schematic.height()-1,schematic.length()-1));}
    public static MapPackage load(Path path,int maxVolume,int maxDimension)throws Exception {
        Map<String,byte[]> files=SecureZip.read(path);YamlConfiguration y=yaml(files.get("map.yml"));
        if(y.getInt("schema")!=1)throw new IOException("map.yml schema must be 1");
        String id=y.getString("id","");if(!id.matches("[a-z0-9][a-z0-9_-]{0,47}"))throw new IOException("Invalid package id");
        String structure=y.getString("structure","");if(!structure.matches("structures/[a-z0-9_-]+\\.schem")||!files.containsKey(structure))throw new IOException("Missing declared structure");
        if(!y.getStringList("minecraft-versions").contains("1.21.11"))throw new IOException("Package must declare minecraft-versions: ['1.21.11']");
        Schematic s=Schematic.read(files.get(structure),maxVolume,maxDimension);
        if(!vec(y.getList("dimensions")).equals(new Vec(s.width(),s.height(),s.length())))throw new IOException("Manifest dimensions differ from schematic");
        Vec entry=vec(y.getList("entry")),spectator=vec(y.getList("spectator"));
        Box box=new Box(new Vec(0,0,0),new Vec(s.width()-1,s.height()-1,s.length()-1));
        if(!box.contains(entry)||!box.contains(spectator))throw new IOException("Entry/spectator must be inside structure bounds");
        List<Integer> rotations=y.getIntegerList("rotations");if(rotations.isEmpty()||rotations.stream().anyMatch(r->!Set.of(0,90,180,270).contains(r)))throw new IOException("Invalid permitted rotations");
        if(y.getBoolean("mirroring",false))throw new IOException("Mirroring is not supported in schema 1");
        String dimension=y.getString("dimension","NORMAL");if(!Set.of("NORMAL","NETHER","THE_END","ANY").contains(dimension))throw new IOException("Invalid dimension");
        List<Defender> defenders=new ArrayList<>();
        if(files.containsKey("defenders.yml")){
            YamlConfiguration d=yaml(files.get("defenders.yml"));
            for(Map<?,?> row:d.getMapList("defenders")){
                String type=str(row,"type","melee");if(!Set.of("melee","archer","heavy","captain").contains(type))throw new IOException("Unsupported defender archetype: "+type+" (mace/shield AI not implemented)");
                Vec p=vec((List<?>)row.get("position"));if(!box.contains(p))throw new IOException("Defender outside bounds");
                String skill=str(row,"difficulty","normal");if(!Set.of("easy","normal","hard").contains(skill))throw new IOException("Invalid difficulty");
                defenders.add(new Defender(type,p,skill,decimal(row,"health",20,1,200),decimal(row,"detection",16,2,48),decimal(row,"leash",24,2,64),(int)decimal(row,"attack-cooldown-ticks",20,12,100),str(row,"weapon",type.equals("archer")?"BOW":"IRON_SWORD"),str(row,"armor","IRON_CHESTPLATE"),(int)decimal(row,"wave",1,1,8)));
            }
        }
        if(defenders.size()>32)throw new IOException("At most 32 defenders per package");
        Set<Integer> waves=new TreeSet<>();for(Defender d:defenders)waves.add(d.wave);
        for(int i=1;i<=waves.size();i++)if(!waves.contains(i))throw new IOException("Defender waves must be consecutive starting at 1");
        List<Reward> rewards=new ArrayList<>();
        if(files.containsKey("loot.yml")){
            for(Map<?,?> row:yaml(files.get("loot.yml")).getMapList("rewards")){
                int min=(int)decimal(row,"min",1,1,64),max=(int)decimal(row,"max",min,min,64);
                rewards.add(new Reward(str(row,"material","EMERALD"),min,max,(int)decimal(row,"weight",1,1,1000)));
            }
        }
        if(rewards.size()>32)throw new IOException("At most 32 reward entries");
        MessageDigest digest=MessageDigest.getInstance("SHA-256");
        for(String name:new TreeSet<>(files.keySet())){digest.update(name.getBytes(StandardCharsets.UTF_8));digest.update((byte)0);digest.update(files.get(name));}
        return new MapPackage(id,text(y,"name",64),text(y,"author",64),text(y,"version",24),text(y,"description",240),y.getString("category","Encounter"),dimension,Math.clamp(y.getInt("recommended-players",1),1,32),y.getString("difficulty","normal"),HexFormat.of().formatHex(digest.digest()),s,entry,spectator,List.copyOf(rotations),List.copyOf(defenders),List.copyOf(rewards),Math.clamp(y.getInt("reset-cooldown-seconds",300),10,86400),path.getFileName().toString());
    }
    static YamlConfiguration yaml(byte[] data)throws Exception{
        if(data==null||data.length>65536)throw new IOException("Missing/oversized YAML (64 KiB maximum)");
        String text=new String(data,StandardCharsets.UTF_8);
        // Packages have no reason to use YAML tags, anchors or aliases.
        if(java.util.regex.Pattern.compile("(^|\\s)[&*!][^\\s]",java.util.regex.Pattern.MULTILINE).matcher(text).find())throw new IOException("YAML tags/anchors/aliases are not supported");
        YamlConfiguration y=new YamlConfiguration();y.loadFromString(text);return y;
    }
    private static String text(YamlConfiguration y,String key,int max)throws IOException{String s=y.getString(key,"");if(s.isBlank()||s.length()>max)throw new IOException("Invalid "+key);return s;}
    static Vec vec(List<?> list)throws IOException{
        if(list==null||list.size()!=3)throw new IOException("Coordinates need three integers");int[] n=new int[3];
        for(int i=0;i<3;i++){Object o=list.get(i);if(!(o instanceof Number v)||v.doubleValue()!=v.intValue()||Math.abs(v.longValue())>30000000)throw new IOException("Invalid integer coordinate");n[i]=v.intValue();}
        return new Vec(n[0],n[1],n[2]);
    }
    private static String str(Map<?,?> m,String key,String fallback){Object value=m.get(key);return value==null?fallback:value.toString();}
    private static double decimal(Map<?,?> m,String key,double fallback,double min,double max)throws IOException{
        Object o=m.get(key);double n=o==null?fallback:o instanceof Number num?num.doubleValue():Double.NaN;
        if(!Double.isFinite(n)||n<min||n>max)throw new IOException("Invalid defender/reward value: "+key);return n;
    }
}
