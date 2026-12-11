package com.voidfarlands;

import com.google.gson.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.zip.GZIPInputStream;
import net.minecraft.core.*;
import net.minecraft.core.registries.*;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.levelgen.feature.*;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;

/** One coordinate-locked landmark, sliced into independently generated vanilla chunks.
 * Runs on normal worldgen workers, not server tick callbacks. No forced chunks, entities,
 * neighbor writes, retro-generation, runtime Litematica dependency or huge in-memory schematic.
 */
public final class CapitalFeature extends Feature<NoneFeatureConfiguration> {
    public static final int MIN_X=19453, MIN_Z=299451, WIDTH=1094, DEPTH=1098, HEIGHT=384;
    private static final String ASSETS="/assets/voidfarlands/capital/";
    private static volatile BlockState[] palette;
    public CapitalFeature() { super(NoneFeatureConfiguration.CODEC); }
    public static void init() {
        Registry.register(BuiltInRegistries.FEATURE,VoidFarlands.id("null_capital"),new CapitalFeature());
        palette=readPalette(); // Validate once at startup, before concurrent worldgen begins.
    }
    public static boolean containsChunk(int cx,int cz) {
        return cx>=(MIN_X>>4) && cx<=((MIN_X+WIDTH-1)>>4) && cz>=(MIN_Z>>4) && cz<=((MIN_Z+DEPTH-1)>>4);
    }
    public static boolean contains(int x,int z) {
        return x>=MIN_X && x<MIN_X+WIDTH && z>=MIN_Z && z<MIN_Z+DEPTH;
    }
    public static boolean isDungeonChest(int x,int y,int z) {
        int rx=x-MIN_X-64,rz=z-MIN_Z-68;
        return y==40 && rx>=0 && rx<=960 && rz>=0 && rz<=960 && rx%160==0 && rz%160==0;
    }
    private static InputStream resource(String name) throws IOException {
        InputStream input=CapitalFeature.class.getResourceAsStream(ASSETS+name);
        if(input==null) throw new FileNotFoundException("Missing capital asset: "+name);
        return input;
    }
    private static BlockState[] readPalette() {
        try(var reader=new InputStreamReader(resource("manifest.json"),StandardCharsets.UTF_8)) {
            JsonArray entries=JsonParser.parseReader(reader).getAsJsonObject().getAsJsonArray("palette");
            BlockState[] result=new BlockState[entries.size()];
            for(int i=0;i<result.length;i++) {
                JsonObject entry=entries.get(i).getAsJsonObject();
                var id=net.minecraft.resources.Identifier.parse(entry.get("Name").getAsString());
                if(!BuiltInRegistries.BLOCK.containsKey(id)) throw new IllegalArgumentException("Unknown capital block "+id);
                BlockState state=BuiltInRegistries.BLOCK.getValue(id).defaultBlockState();
                if(entry.has("Properties")) for(var prop:entry.getAsJsonObject("Properties").entrySet()) {
                    Property<?> property=state.getBlock().getStateDefinition().getProperty(prop.getKey());
                    if(property==null) throw new IllegalArgumentException("Unknown property "+prop.getKey()+" on "+id);
                    state=withProperty(state,property,prop.getValue().getAsString());
                }
                result[i]=state;
            }
            return result;
        } catch(IOException|RuntimeException ex) { throw new IllegalStateException("Invalid bundled Null Capital",ex); }
    }
    private static <T extends Comparable<T>> BlockState withProperty(BlockState state,Property<T> property,String value) {
        return state.setValue(property,property.getValue(value).orElseThrow(()->new IllegalArgumentException("Invalid capital state: "+property.getName()+"="+value)));
    }
    @Override public boolean place(FeaturePlaceContext<NoneFeatureConfiguration> context) {
        // /place feature on a live chunk is deliberately refused: never refill player-looted chests.
        if(!VoidFarlands.CONFIG.capitalEnabled || !(context.level() instanceof WorldGenRegion region)
            || !region.getLevel().dimension().equals(VoidFarlands.UNDER_END)) return false;
        int cx=context.origin().getX()>>4,cz=context.origin().getZ()>>4;
        if(!containsChunk(cx,cz)) return false;
        var chunk=region.getChunk(cx,cz);
        if(chunk.getMinY()>0 || chunk.getMaxY()<HEIGHT-1) throw new IllegalStateException("Null Capital requires Under-End height 384");
        long start=System.nanoTime();int changed=0,chests=0;
        try(var data=new DataInputStream(new BufferedInputStream(new GZIPInputStream(resource(cx+"_"+cz+".bin.gz"))))) {
            BlockPos.MutableBlockPos pos=new BlockPos.MutableBlockPos();
            for(int y=0;y<HEIGHT;y++) for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
                int index=data.readUnsignedShort();
                if(index==65535) continue; // Outside the rectangular source footprint: leave terrain untouched.
                if(index>=palette.length) throw new IOException("Invalid capital palette index "+index);
                pos.set((cx<<4)+x,y,(cz<<4)+z);
                BlockState desired=palette[index],old=chunk.getBlockState(pos);
                if(old!=desired) {
                    if(old.hasBlockEntity()) chunk.removeBlockEntity(pos);
                    chunk.setBlockState(pos,desired,2|16);changed++;
                }
                // ProtoChunk writes do not create ticking block entities. Instantiate machinery,
                // but never import original inventories/commands or assign loot to source containers.
                if(desired.hasBlockEntity() && desired.getBlock() instanceof EntityBlock block) {
                    var entity=block.newBlockEntity(pos.immutable(),desired);
                    if(entity instanceof ChestBlockEntity chest && isDungeonChest(pos.getX(),pos.getY(),pos.getZ())) {
                        chest.setLootTable(ResourceKey.create(Registries.LOOT_TABLE,VoidFarlands.id("chests/capital_pvp")),
                            region.getSeed()^pos.asLong()^0x4e554c4c434150L);
                        chests++;
                    }
                    if(entity!=null) chunk.setBlockEntity(entity);
                }
            }
            if(data.read()!=-1) throw new IOException("Trailing capital chunk data");
        } catch(IOException ex) { throw new IllegalStateException("Failed generating capital chunk "+cx+","+cz,ex); }
        if(Boolean.getBoolean("voidfarlands.diagnostics")) VoidFarlands.LOG.info("CAPITAL_CHUNK {},{} blocks={} chests={} worker_ms={}",cx,cz,changed,chests,(System.nanoTime()-start)/1_000_000);
        return true;
    }
}
