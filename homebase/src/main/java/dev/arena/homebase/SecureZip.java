package dev.arena.homebase;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.apache.commons.compress.archivers.zip.*;

/** No extraction to disk; limits are enforced on observed decompressed bytes. */
public final class SecureZip {
    public static final long MAX_ZIP=16L*1024*1024,MAX_TOTAL=64L*1024*1024,MAX_ENTRY=32L*1024*1024;
    private SecureZip(){}
    public static Map<String,byte[]> read(Path path)throws IOException {
        if(Files.isSymbolicLink(path)||!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS))throw new IOException("Map must be a regular non-symlink ZIP");
        if(Files.size(path)>MAX_ZIP)throw new IOException("ZIP exceeds 16 MiB");
        Map<String,byte[]> out=new HashMap<>();long total=0;int count=0;
        try(ZipFile zip=ZipFile.builder().setPath(path).get()){
            Enumeration<ZipArchiveEntry> entries=zip.getEntries();
            while(entries.hasMoreElements()){
                ZipArchiveEntry e=entries.nextElement();if(++count>32)throw new IOException("More than 32 ZIP entries");
                String n=e.getName();validateName(n);
                // Commons Compress can normalize Windows separators in the decoded name.
                if(e.getRawName()!=null)validateName(new String(e.getRawName(),java.nio.charset.StandardCharsets.UTF_8));
                int mode=e.getUnixMode()&0170000;
                if(e.isUnixSymlink()||(mode!=0&&mode!=0100000&&mode!=0040000))throw new IOException("Link or special file rejected: "+n);
                if(e.getGeneralPurposeBit().usesEncryption())throw new IOException("Encrypted entries are not supported");
                if(e.isDirectory())continue;
                if(!allowed(n))throw new IOException("Unsupported package file: "+n);
                if(out.containsKey(n))throw new IOException("Duplicate ZIP entry: "+n);
                if(e.getSize()<0||e.getSize()>MAX_ENTRY)throw new IOException("Invalid or oversized entry: "+n);
                try(InputStream in=zip.getInputStream(e);ByteArrayOutputStream bytes=new ByteArrayOutputStream()){
                    byte[] buf=new byte[8192];int read;long size=0;
                    while((read=in.read(buf))!=-1){size+=read;total+=read;
                        if(size>MAX_ENTRY||total>MAX_TOTAL)throw new IOException("Uncompressed package size limit exceeded");
                        if(size>1024*1024&&size>Math.max(1,e.getCompressedSize())*250L)throw new IOException("Suspicious compression ratio");
                        bytes.write(buf,0,read);
                    }
                    if(size!=e.getSize())throw new IOException("ZIP size mismatch");
                    byte[] value=bytes.toByteArray();java.util.zip.CRC32 crc=new java.util.zip.CRC32();crc.update(value);
                    if(crc.getValue()!=e.getCrc())throw new IOException("ZIP checksum mismatch: "+n);
                    out.put(n,value);
                }
            }
        }
        if(!out.containsKey("map.yml"))throw new IOException("Missing map.yml at ZIP root");
        return Map.copyOf(out);
    }
    static void validateName(String n)throws IOException {
        if(n.isBlank()||n.startsWith("/")||n.contains("\\")||n.contains(":")||n.indexOf('\0')>=0)throw new IOException("Unsafe ZIP path");
        for(String part:n.split("/",-1))if(part.equals("..")||part.equals("."))throw new IOException("Unsafe ZIP traversal");
    }
    private static boolean allowed(String n){return n.equals("map.yml")||n.equals("defenders.yml")||n.equals("loot.yml")||n.equals("README.txt")||n.matches("structures/[a-z0-9_-]+\\.schem");}
}
