package dev.arena.homebase;

import java.nio.file.*;
import java.util.*;
import org.bukkit.Bukkit;

public final class MapLibrary {
    private final HomebasePlugin plugin;
    private Map<String,MapPackage> packages=Map.of();private Map<String,String> errors=Map.of();private boolean loading;private int generation;
    MapLibrary(HomebasePlugin p){plugin=p;}
    public Map<String,MapPackage> packages(){return packages;}
    public Map<String,String> errors(){return errors;}
    public boolean loading(){return loading;}
    public void invalidate(){generation++;packages=Map.of();errors=Map.of();loading=false;}
    public void refresh(Runnable done){
        try{RequiredMapArchive.require(plugin.directory("maps"));}catch(java.io.IOException e){throw new IllegalStateException(e.getMessage(),e);}
        if(loading)throw new IllegalStateException("Map scan already running");loading=true;int token=++generation;
        int max=plugin.getConfig().getInt("placement.max-volume"),dim=plugin.getConfig().getInt("placement.max-dimension");
        Bukkit.getScheduler().runTaskAsynchronously(plugin,()->{
            Map<String,MapPackage> maps=new TreeMap<>();Map<String,String> failures=new TreeMap<>();Set<String> duplicate=new HashSet<>();
            try(var stream=Files.list(plugin.directory("maps"))){
                List<Path> paths=stream.filter(x->!RequiredMapArchive.isReserved(x)).filter(x->x.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".zip")).sorted().toList();
                if(paths.size()>32)throw new IllegalArgumentException("Maximum 32 packages; remove unused ZIPs");
                for(Path path:paths){try{
                    MapPackage m=MapPackage.load(path,max,dim);
                    if(maps.containsKey(m.id())||duplicate.contains(m.id())){maps.remove(m.id());duplicate.add(m.id());throw new IllegalArgumentException("Duplicate package id "+m.id()+"; all copies disabled");}
                    maps.put(m.id(),m);
                }catch(Exception e){failures.put(path.getFileName().toString(),HomebasePlugin.reason(e));}}
            }catch(Exception e){failures.put("library",HomebasePlugin.reason(e));}
            try{Bukkit.getScheduler().runTask(plugin,()->{
                if(token!=generation||!plugin.enabled("maps"))return;
                packages=Map.copyOf(maps);errors=Map.copyOf(failures);loading=false;
                failures.forEach((name,error)->plugin.getLogger().warning(name+": "+error));done.run();
            });}catch(IllegalStateException ignored){/* plugin disabled while parsing */}
        });
    }
}
