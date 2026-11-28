package com.trackpro.video;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.*;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** Only server-generated UUID paths are admitted. Device-supplied names are display metadata. */
@Service
public class VideoLocalFiles {
    private final Path root;private final ObjectMapper json;
    public record Local(UUID id,UUID device,String originalName,long bytes,Instant receivedAt,String contentType,String extension,VideoMediaPolicy.Kind kind,UUID organisationHint,Instant ownershipBoundaryHint){}
    public VideoLocalFiles(@Value("${trackpro.mettax.upload-directory:./uploads/mettax}") String directory,ObjectMapper json){root=Path.of(directory).toAbsolutePath().normalize();this.json=json;}
    public Path path(UUID device,UUID id){Path derived=root.resolve("derived").resolve(device.toString()).resolve(id+".data");if(Files.exists(derived)||Files.exists(derived.resolveSibling(id+".json")))return derived;Path nativePath=root.resolve("native").resolve(device.toString()).resolve(id+".data");if(Files.exists(nativePath)||Files.exists(nativePath.resolveSibling(id+".json")))return nativePath;return root.resolve(device.toString()).resolve(id+".data");}
    public Local read(UUID device,UUID id)throws IOException{
        Path data=path(device,id),metadata=data.resolveSibling(id+".json");
        if(Files.isSymbolicLink(root)||Files.isSymbolicLink(data.getParent())||Files.isSymbolicLink(data.getParent().getParent())||Files.isSymbolicLink(data)||Files.isSymbolicLink(metadata)||!Files.isRegularFile(data,LinkOption.NOFOLLOW_LINKS)||Files.size(metadata)>8192)throw new IOException("Invalid local evidence path");
        var row=json.readTree(Files.readString(metadata));
        if(row==null||!id.toString().equals(row.path("id").asText()))throw new IOException("Local evidence identity mismatch");
        long size=Files.size(data);if(size!=row.path("size").asLong(-1)||size<=0||size>VideoStorage.MAX_BYTES)throw new IOException("Local evidence size mismatch");
        Instant received=row.hasNonNull("capturedAtEpochMs")?Instant.ofEpochMilli(row.get("capturedAtEpochMs").asLong()):Files.getLastModifiedTime(metadata).toInstant();
        if(received.isAfter(Instant.now().plusSeconds(300)))throw new IOException("Invalid local evidence time");
        String name=row.path("name").asText("Recorder evidence");if(name.length()>200)name=name.substring(0,200);
        byte[] header;try(var input=Files.newInputStream(data)){header=input.readNBytes(16);}
        String content="application/octet-stream",extension="bin";var kind=VideoMediaPolicy.Kind.ORIGINAL;
        if(header.length>=3&&(header[0]&255)==255&&(header[1]&255)==216&&(header[2]&255)==255){content="image/jpeg";extension="jpg";kind=VideoMediaPolicy.Kind.PHOTO;}
        else if(header.length>=8&&Arrays.equals(Arrays.copyOf(header,8),new byte[]{(byte)137,80,78,71,13,10,26,10})){content="image/png";extension="png";kind=VideoMediaPolicy.Kind.PHOTO;}
        else if(header.length>=12&&new String(header,0,4,java.nio.charset.StandardCharsets.US_ASCII).equals("RIFF")&&new String(header,8,4,java.nio.charset.StandardCharsets.US_ASCII).equals("WEBP")){content="image/webp";extension="webp";kind=VideoMediaPolicy.Kind.PHOTO;}
        else if(header.length>=12&&new String(header,4,4,java.nio.charset.StandardCharsets.US_ASCII).equals("ftyp")){content="video/mp4";extension="mp4";}
        UUID organisation=row.hasNonNull("organisationHint")?UUID.fromString(row.get("organisationHint").asText()):null;
        Instant boundary=row.hasNonNull("ownershipBoundaryHint")?Instant.parse(row.get("ownershipBoundaryHint").asText()):null;
        return new Local(id,device,name,size,received,content,extension,kind,organisation,boundary);
    }
    public void removeVerified(Local local)throws IOException{
        Path data=path(local.device(),local.id());
        if(Files.isSymbolicLink(data.getParent())||Files.isSymbolicLink(data))throw new IOException("Invalid cleanup path");
        Files.deleteIfExists(data); // Adjacent metadata remains as a receipt for legacy links and idempotent migration.
    }
    public List<UUID[]> inventory(int maximum)throws IOException{
        return inventory(maximum,"");
    }
    static String identity(UUID[] entry){return entry[0]+"/"+entry[1];}
    public List<UUID[]> inventory(int maximum,String after)throws IOException{
        if(maximum<1||maximum>10000)throw new IllegalArgumentException("Invalid migration batch size");
        var found=new TreeSet<UUID[]>(Comparator.comparing(VideoLocalFiles::identity));if(!Files.isDirectory(root)||Files.isSymbolicLink(root))return List.of();
        for(Path scanRoot:List.of(root,root.resolve("native"))){
          if(!Files.isDirectory(scanRoot)||Files.isSymbolicLink(scanRoot))continue;
          try(var directories=Files.newDirectoryStream(scanRoot)){
            for(Path directory:directories){
                if(!Files.isDirectory(directory,LinkOption.NOFOLLOW_LINKS))continue;
                UUID device;try{device=UUID.fromString(directory.getFileName().toString());}catch(IllegalArgumentException invalid){continue;}
                try(var files=Files.newDirectoryStream(directory,"*.data")){
                    for(Path file:files){String name=file.getFileName().toString();try{var entry=new UUID[]{device,UUID.fromString(name.substring(0,name.length()-5))};if(identity(entry).compareTo(after)>0){found.add(entry);if(found.size()>maximum)found.pollLast();}}catch(IllegalArgumentException ignored){}
                    }
                }
            }
          }
        }
        return List.copyOf(found);
    }
}
