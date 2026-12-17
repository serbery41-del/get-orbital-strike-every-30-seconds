package dev.arena.homebase;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.apache.commons.compress.archivers.zip.*;
import static org.junit.jupiter.api.Assertions.*;
import static dev.arena.homebase.Geometry.*;

class CoreTest {
    @TempDir Path temp;
    Path archive(String name,Map<String,byte[]> files)throws Exception{
        Path path=temp.resolve(name);try(ZipArchiveOutputStream zip=new ZipArchiveOutputStream(path)){
            for(var f:files.entrySet()){ZipArchiveEntry e=new ZipArchiveEntry(f.getKey());zip.putArchiveEntry(e);zip.write(f.getValue());zip.closeArchiveEntry();}
        }return path;
    }
    @Test void rotationAndBounds(){
        Vec v=new Vec(2,4,7);assertEquals(new Vec(-7,4,2),v.rotate(90));assertEquals(v,v.rotate(90).rotate(90).rotate(90).rotate(90));
        Box b=new Box(new Vec(0,0,0),new Vec(16,8,16)).transform(new Vec(10,70,20),90);
        assertEquals(new Vec(-6,70,20),b.min());assertEquals(new Vec(10,78,36),b.max());assertTrue(b.contains(v.rotate(90).add(new Vec(10,70,20))));
    }
    @Test void overlapIncludesTouchingBlocks(){Box b=new Box(new Vec(0,0,0),new Vec(2,2,2));assertTrue(b.overlaps(new Box(new Vec(2,2,2),new Vec(3,3,3))));assertFalse(b.overlaps(new Box(new Vec(3,3,3),new Vec(4,4,4))));}
    @Test void invalidRotationRejected(){assertThrows(IllegalArgumentException.class,()->new Vec(1,2,3).rotate(45));}
    @Test void originalExamplesParse()throws Exception{
        MapPackage a=MapPackage.load(Path.of("examples/training-court.zip"),100000,128);MapPackage b=MapPackage.load(Path.of("examples/void-citadel.zip"),100000,128);
        assertEquals(2601,a.schematic().volume());assertTrue(a.defenders().isEmpty());assertEquals(3,b.defenders().size());assertEquals(2,b.defenders().getLast().wave());assertEquals(2,b.rewards().size());assertEquals(64,b.hash().length());assertNotEquals(a.hash(),b.hash());
    }
    @Test void traversalAndAbsolutePathsRejected()throws Exception{
        for(String name:List.of("../map.yml","/map.yml","C:/map.yml","structures/../../map.yml","structures\\bad.schem","./map.yml")){
            assertThrows(IOException.class,()->SecureZip.validateName(name));
            Path zip=archive(UUID.randomUUID()+".zip",Map.of("map.yml",new byte[0],name,new byte[]{1}));
            if(name.contains("\\")){
                // ZIP writer normalizes separators; patch BOTH local/central names to raw backslashes.
                byte[] raw=Files.readAllBytes(zip),needle="structures/bad.schem".getBytes();
                for(int pos=0;pos<=raw.length-needle.length;pos++){boolean match=true;for(int k=0;k<needle.length;k++)if(raw[pos+k]!=needle[k]){match=false;break;}if(match)raw[pos+10]=(byte)'\\';}
                Files.write(zip,raw);
            }
            assertThrows(IOException.class,()->SecureZip.read(zip),name);
        }
        assertFalse(Files.exists(temp.resolve("../map.yml")));
    }
    @Test void symlinkEntryRejected()throws Exception{
        Path path=temp.resolve("symlink.zip");try(ZipArchiveOutputStream zip=new ZipArchiveOutputStream(path)){ZipArchiveEntry e=new ZipArchiveEntry("map.yml");e.setUnixMode(0120777);zip.putArchiveEntry(e);zip.write("/etc/passwd".getBytes());zip.closeArchiveEntry();}assertThrows(IOException.class,()->SecureZip.read(path));
    }
    @Test void unsupportedExecutableRejected()throws Exception{Path p=archive("executable.zip",Map.of("map.yml",new byte[0],"plugin.jar",new byte[]{1}));assertThrows(IOException.class,()->SecureZip.read(p));}
    @Test void compressedBombRejected()throws Exception{byte[] data=new byte[2*1024*1024];Path p=archive("bomb.zip",Map.of("map.yml",new byte[0],"README.txt",data));assertThrows(IOException.class,()->SecureZip.read(p));}
    @Test void tooManyEntriesRejected()throws Exception{Map<String,byte[]> files=new HashMap<>();files.put("map.yml",new byte[0]);for(int i=0;i<33;i++)files.put("structures/a"+i+".schem",new byte[]{1});Path p=archive("entries.zip",files);assertThrows(IOException.class,()->SecureZip.read(p));}
    @Test void missingManifestRejected()throws Exception{Path p=archive("missing.zip",Map.of("README.txt",new byte[]{1}));assertThrows(IOException.class,()->SecureZip.read(p));}
    @Test void corruptNbtAndLimitsRejected()throws Exception{assertThrows(IOException.class,()->Schematic.read(new byte[]{1,2,3},100000,128));byte[] bytes=SecureZip.read(Path.of("examples/training-court.zip")).get("structures/citadel.schem");assertThrows(IOException.class,()->Schematic.read(bytes,100,128));assertThrows(IOException.class,()->Schematic.read(bytes,100000,8));}
    @Test void journalRoundtripAndDuplicateReject()throws Exception{
        var a=new InstanceStore.Cell(new Vec(1,70,3),"minecraft:stone","minecraft:air");Path file=temp.resolve("journal.bin");InstanceStore.writeCells(file,List.of(a));assertEquals(List.of(a),InstanceStore.readCells(file,10));InstanceStore.writeCells(file,List.of(a,a));assertThrows(IOException.class,()->InstanceStore.readCells(file,10));
    }
    @Test void requiredBundleMissingAndEmptyRejected()throws Exception{
        assertThrows(IOException.class,()->RequiredMapArchive.require(temp));Path empty=temp.resolve(RequiredMapArchive.FILE_NAME);Files.createFile(empty);assertThrows(IOException.class,()->RequiredMapArchive.require(temp));
        // No placeholder or copy of the real archive is used to unlock a server.
        assertTrue(RequiredMapArchive.isReserved(empty));assertFalse(RequiredMapArchive.isReserved(Path.of("training-court.zip")));
    }
    @Test void manifestCoordinatesMustBeExactIntegers(){assertThrows(IOException.class,()->MapPackage.vec(List.of(1,2.5,3)));assertThrows(IOException.class,()->MapPackage.vec(List.of(1,2)));}
    @Test void yamlAliasesRejected(){assertThrows(IOException.class,()->MapPackage.yaml("a: &x [1,2,3]\nb: *x\n".getBytes()));}
    @Test void packageIdAndMissingStructureRejected()throws Exception{
        Map<String,byte[]> files=new HashMap<>(SecureZip.read(Path.of("examples/training-court.zip")));String text=new String(files.get("map.yml"));files.put("map.yml",text.replace("id: training-court","id: ../bad").getBytes());Path bad=archive("bad-id.zip",files);assertThrows(Exception.class,()->MapPackage.load(bad,100000,128));
        files.put("map.yml",text.getBytes());files.remove("structures/citadel.schem");Path missing=archive("no-structure.zip",files);assertThrows(Exception.class,()->MapPackage.load(missing,100000,128));
    }
    @Test void cannonSwitchBlocksOnlyPearlExplosionBoosts(){
        assertTrue(PearlCannonPolicy.blockExplosionBoost(true,false,true,true));
        assertFalse(PearlCannonPolicy.blockExplosionBoost(true,true,true,true));
        assertFalse(PearlCannonPolicy.blockExplosionBoost(false,false,true,true));
        assertFalse(PearlCannonPolicy.blockExplosionBoost(true,false,false,true));
        assertFalse(PearlCannonPolicy.blockExplosionBoost(true,false,true,false));
    }
    @Test void normalPearlsNotRejectedBySpeedFallback(){
        assertFalse(PearlCannonPolicy.rejectVelocity(true,false,1.5,.5,0,3));
        assertFalse(PearlCannonPolicy.rejectVelocity(true,false,3,0,0,3));
        assertTrue(PearlCannonPolicy.rejectVelocity(true,false,3.1,0,0,3));
        assertFalse(PearlCannonPolicy.rejectVelocity(true,true,100,0,0,3));
        assertFalse(PearlCannonPolicy.rejectVelocity(false,false,100,0,0,3));
    }
    @Test void invalidPearlVelocityRejectedWhenBlocked(){
        assertTrue(PearlCannonPolicy.rejectVelocity(true,false,Double.NaN,0,0,3));
        assertTrue(PearlCannonPolicy.rejectVelocity(true,false,0,Double.POSITIVE_INFINITY,0,3));
    }
}
