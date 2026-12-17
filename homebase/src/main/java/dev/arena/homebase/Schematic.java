package dev.arena.homebase;

import java.io.*;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** Bounded reader for the documented Sponge v3 block-only subset. */
public record Schematic(int width,int height,int length,List<String> palette,int[] blocks) {
    public int volume(){return width*height*length;}
    public Geometry.Vec position(int i){return new Geometry.Vec(i%width,i/(width*length),(i/width)%length);}
    public String block(int i){return palette.get(blocks[i]);}
    public static Schematic read(byte[] gzip,int maxVolume,int maxDimension)throws IOException {
        try(InputStream gz=new GZIPInputStream(new ByteArrayInputStream(gzip));InputStream bounded=new Limited(gz,32*1024*1024);DataInputStream in=new DataInputStream(bounded)){
            if(in.readUnsignedByte()!=10)throw new IOException("Schematic NBT root must be a compound");in.readUTF();
            Counter count=new Counter();Map<String,Object> root=compound(in,0,count);
            if(root.get("Schematic") instanceof Map<?,?>)root=map(root.get("Schematic"));
            if(number(root,"Version")!=3)throw new IOException("Only Sponge schematic v3 is supported");
            int dataVersion=number(root,"DataVersion");if(dataVersion<=0||dataVersion>4671)throw new IOException("Schematic DataVersion is newer than supported 1.21.11 (4671)");
            int w=number(root,"Width"),h=number(root,"Height"),l=number(root,"Length");
            long volume=(long)w*h*l;
            if(w<=0||h<=0||l<=0||w>maxDimension||h>maxDimension||l>maxDimension||volume>maxVolume)throw new IOException("Schematic dimensions exceed configured limits");
            Object offset=root.get("Offset");if(offset instanceof int[] a&&(a.length!=3||a[0]!=0||a[1]!=0||a[2]!=0))throw new IOException("Export with Offset [0,0,0]; v0.1 uses minimum-corner origins");
            rejectEntities(root.get("Entities"));Map<String,Object> block=map(root.get("Blocks"));rejectEntities(block.get("BlockEntities"));
            Map<String,Object> pal=map(block.get("Palette"));if(pal.isEmpty()||pal.size()>4096)throw new IOException("Invalid palette");
            String[] palette=new String[pal.size()];
            for(var e:pal.entrySet()){
                if(!(e.getValue() instanceof Number num))throw new IOException("Invalid palette index");int id=num.intValue();
                if(id<0||id>=palette.length||palette[id]!=null||e.getKey().length()>1024||!e.getKey().startsWith("minecraft:"))throw new IOException("Palette must be dense with vanilla states");
                String type=e.getKey().split("\\[",2)[0];
                if(type.contains("command_block")||Set.of("minecraft:structure_block","minecraft:jigsaw","minecraft:structure_void","minecraft:barrier","minecraft:spawner","minecraft:trial_spawner").contains(type))throw new IOException("Unsafe or unsupported block: "+type);
                palette[id]=e.getKey();
            }
            if(!(block.get("Data") instanceof byte[] bytes))throw new IOException("Missing Blocks.Data");
            int[] ids=new int[(int)volume];int p=0;
            for(int i=0;i<ids.length;i++){
                int id=0,shift=0,b;
                do{if(p>=bytes.length||shift>=35)throw new IOException("Invalid schematic varint data");b=bytes[p++]&255;id|=(b&127)<<shift;shift+=7;}while((b&128)!=0);
                if(id<0||id>=palette.length)throw new IOException("Unknown palette index");ids[i]=id;
            }
            if(p!=bytes.length)throw new IOException("Unexpected trailing block data");
            if(in.read()!=-1)throw new IOException("Trailing NBT data");
            return new Schematic(w,h,l,List.of(palette),ids);
        }catch(ClassCastException|NullPointerException|IllegalArgumentException e){throw new IOException("Malformed schematic: "+e.getMessage(),e);}
    }
    private static void rejectEntities(Object o)throws IOException{if(o!=null&&(!(o instanceof List<?> list)||!list.isEmpty()))throw new IOException("v0.1 accepts block-only schematics; entities/block entities must be empty");}
    @SuppressWarnings("unchecked") private static Map<String,Object> map(Object o)throws IOException{if(!(o instanceof Map<?,?>))throw new IOException("Missing NBT compound");return (Map<String,Object>)o;}
    private static int number(Map<String,Object> m,String k)throws IOException{if(!(m.get(k) instanceof Number n))throw new IOException("Missing numeric tag "+k);return n.intValue();}
    private static final class Counter {int n;}
    private static Map<String,Object> compound(DataInputStream in,int depth,Counter c)throws IOException{
        Map<String,Object> m=new HashMap<>();int type;
        while((type=in.readUnsignedByte())!=0){String key=in.readUTF();if(m.containsKey(key))throw new IOException("Duplicate NBT key");m.put(key,payload(in,type,depth+1,c));}return m;
    }
    private static Object payload(DataInputStream in,int type,int depth,Counter c)throws IOException{
        if(depth>24||++c.n>250000)throw new IOException("NBT nesting/tag limit exceeded");
        return switch(type){
            case 1->in.readByte();case 2->in.readShort();case 3->in.readInt();case 4->in.readLong();case 5->in.readFloat();case 6->in.readDouble();
            case 7->{int n=size(in,4*1024*1024);byte[] a=new byte[n];in.readFully(a);yield a;}
            case 8->in.readUTF();
            case 9->{int t=in.readUnsignedByte(),n=size(in,100000);List<Object> list=new ArrayList<>();for(int i=0;i<n;i++)list.add(payload(in,t,depth+1,c));yield list;}
            case 10->compound(in,depth,c);
            case 11->{int n=size(in,100000);int[] a=new int[n];for(int i=0;i<n;i++)a[i]=in.readInt();yield a;}
            case 12->{int n=size(in,100000);long[] a=new long[n];for(int i=0;i<n;i++)a[i]=in.readLong();yield a;}
            default->throw new IOException("Unknown NBT tag "+type);
        };
    }
    private static int size(DataInputStream in,int max)throws IOException{int n=in.readInt();if(n<0||n>max)throw new IOException("NBT array/list size limit");return n;}
    private static final class Limited extends FilterInputStream{
        long left;Limited(InputStream in,long left){super(in);this.left=left;}
        public int read()throws IOException{int r=super.read();if(r!=-1&&--left<0)throw new IOException("Expanded NBT exceeds 32 MiB");return r;}
        public int read(byte[] b,int o,int l)throws IOException{int r=super.read(b,o,(int)Math.min(l,left+1));if(r>0&&(left-=r)<0)throw new IOException("Expanded NBT exceeds 32 MiB");return r;}
    }
}
