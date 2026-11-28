package com.trackpro.video;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.mettax.MettaFiles;
import java.io.*;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** Derived files have a separate receipt directory; original-file discovery cannot misclassify them. */
@Service
public class VideoDerivedFiles {
    public record Receipt(Path path,long bytes,String sha256){}
    private final Path root;private final ObjectMapper json;
    public VideoDerivedFiles(@Value("${trackpro.mettax.upload-directory:./uploads/mettax}") String root,ObjectMapper json){this.root=Path.of(root).toAbsolutePath().normalize();this.json=json;}
    public Path work(UUID lease)throws IOException{
        Path spool=root.resolve("recorder-spool"),directory=spool.resolve("processing-"+lease);Files.createDirectories(directory);
        if(Files.isSymbolicLink(root)||Files.isSymbolicLink(spool)||Files.isSymbolicLink(directory))throw new IOException("Invalid processing directory");return directory;
    }
    private Path path(UUID device,UUID id){return root.resolve("derived").resolve(device.toString()).resolve(id+".data");}
    public Receipt adopt(UUID device,UUID id,Path input,String name,UUID organisation,Instant boundary,Instant received)throws IOException{
        Path source=input.toAbsolutePath().normalize(),spool=root.resolve("recorder-spool");if(!source.startsWith(spool)||Files.isSymbolicLink(source)||Files.isSymbolicLink(source.getParent())||!Files.isRegularFile(source,LinkOption.NOFOLLOW_LINKS)||Files.size(source)>128L*1024*1024)throw new IOException("Invalid derived spool file");
        Path data=path(device,id),directory=data.getParent(),metadata=data.resolveSibling(id+".json");Files.createDirectories(directory);
        if(Files.isSymbolicLink(root)||Files.isSymbolicLink(directory)||Files.isSymbolicLink(directory.getParent())||Files.isSymbolicLink(data)||Files.isSymbolicLink(metadata))throw new IOException("Invalid derived receipt directory");
        if(!Files.exists(data))Files.move(source,data,StandardCopyOption.ATOMIC_MOVE);
        if(!Files.isRegularFile(data,LinkOption.NOFOLLOW_LINKS)||Files.size(data)<1)throw new IOException("Derived file is missing");long size=Files.size(data);
        if(Files.exists(metadata)){
            var stored=json.readValue(metadata.toFile(),MettaFiles.Stored.class);if(!stored.id().equals(id)||stored.size()!=size||!organisation.equals(stored.organisationHint())||!Objects.equals(stored.ownershipBoundaryHint(),boundary==null?null:boundary.toString()))throw new IOException("Derived receipt identity changed");
        }else{
            var temporary=Files.createTempFile(directory,"receipt-",".part");
            try{json.writeValue(temporary.toFile(),new MettaFiles.Stored(id,name,size,received.toEpochMilli(),name.endsWith(".webp")?0:2,organisation,boundary==null?null:boundary.toString()));Files.move(temporary,metadata,StandardCopyOption.ATOMIC_MOVE);}
            finally{Files.deleteIfExists(temporary);}
        }
        return new Receipt(data,size,VideoStorage.sha256(data));
    }
    public void cleanWork(Path directory)throws IOException{
        Path normalized=directory.toAbsolutePath().normalize(),spool=root.resolve("recorder-spool");
        if(!Objects.equals(normalized.getParent(),spool)||!normalized.getFileName().toString().matches("processing-[a-f0-9-]{36}")||Files.isSymbolicLink(normalized)||Files.isSymbolicLink(spool))throw new IOException("Invalid processing cleanup path");
        try(var files=Files.newDirectoryStream(normalized)){for(Path file:files){if(Files.isSymbolicLink(file)||!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)||!file.getFileName().toString().matches("source\\.data|PLAYABLE\\.mp4|PREVIEW_(480|960|1920)\\.webp"))throw new IOException("Unexpected processing temporary file");Files.deleteIfExists(file);}}
        Files.deleteIfExists(normalized);
    }
}
