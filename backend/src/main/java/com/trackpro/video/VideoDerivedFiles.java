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
public class VideoDerivedFiles implements AutoCloseable {
    public record Receipt(Path path,long bytes,String sha256){}
    public record Manifest(UUID id,UUID source,UUID device,UUID organisation,String boundary,String kind,String name,long receivedAt,long bytes,String sha256){}
    public record Problem(UUID id,UUID device,String reason){}
    private final Path root;private final ObjectMapper json;
    private DirectoryStream<Path> deviceDirectories,receiptFiles;
    private Iterator<Path> deviceCursor,receiptCursor;
    private final ArrayDeque<Problem> problems=new ArrayDeque<>();
    public VideoDerivedFiles(@Value("${trackpro.mettax.upload-directory:./uploads/mettax}") String root,ObjectMapper json){this.root=Path.of(root).toAbsolutePath().normalize();this.json=json;}
    public Path work(UUID lease)throws IOException{
        Path spool=root.resolve("recorder-spool"),directory=spool.resolve("processing-"+lease);if(Files.isSymbolicLink(root)||Files.isSymbolicLink(spool)||Files.isSymbolicLink(directory))throw new IOException("Invalid processing directory");Files.createDirectories(directory);
        if(Files.isSymbolicLink(root)||Files.isSymbolicLink(spool)||Files.isSymbolicLink(directory))throw new IOException("Invalid processing directory");return directory;
    }
    private Path path(UUID device,UUID id){return root.resolve("derived").resolve(device.toString()).resolve(id+".data");}
    public Receipt adopt(UUID device,UUID id,Path input,String name,UUID organisation,Instant boundary,Instant received)throws IOException{
        return adopt(device,id,input,name,organisation,boundary,received,null,null);
    }
    public Receipt adopt(UUID device,UUID id,Path input,String name,UUID organisation,Instant boundary,Instant received,UUID original,VideoMediaPolicy.Kind kind)throws IOException{
        Path source=input.toAbsolutePath().normalize(),spool=root.resolve("recorder-spool");if(!source.startsWith(spool)||!Objects.equals(source.getParent().getParent(),spool)||!source.getParent().getFileName().toString().matches("processing-[a-f0-9-]{36}")||Files.isSymbolicLink(source)||Files.isSymbolicLink(source.getParent())||!Files.isRegularFile(source,LinkOption.NOFOLLOW_LINKS)||Files.size(source)>128L*1024*1024)throw new IOException("Invalid derived spool file");
        if(Files.isSymbolicLink(root)||Files.isSymbolicLink(spool)||received==null)throw new IOException("Invalid derived spool owner");
        Path data=path(device,id),directory=data.getParent(),metadata=data.resolveSibling(id+".json");if(Files.isSymbolicLink(root)||Files.isSymbolicLink(directory)||Files.isSymbolicLink(directory.getParent()))throw new IOException("Invalid derived receipt directory");Files.createDirectories(directory);
        if(Files.isSymbolicLink(root)||Files.isSymbolicLink(directory)||Files.isSymbolicLink(directory.getParent())||Files.isSymbolicLink(data)||Files.isSymbolicLink(metadata))throw new IOException("Invalid derived receipt directory");
        if(!Files.exists(data))Files.move(source,data,StandardCopyOption.ATOMIC_MOVE);
        if(!Files.isRegularFile(data,LinkOption.NOFOLLOW_LINKS)||Files.size(data)<1)throw new IOException("Derived file is missing");long size=Files.size(data);
        String checksum=VideoStorage.sha256(data);
        if(original!=null){if(kind==null)throw new IOException("Derived kind is required");
            var manifest=new Manifest(id,original,device,organisation,boundary==null?null:boundary.toString(),kind.name(),name,received.toEpochMilli(),size,checksum);validate(manifest);
            Path receipt=directory.resolve(id+".derived.json");
            if(Files.exists(receipt)){if(!manifest.equals(readManifest(receipt)))throw new IOException("Derived recovery receipt changed");}
            else atomic(receipt,manifest);
        }
        if(Files.exists(metadata)){
            var stored=json.readValue(metadata.toFile(),MettaFiles.Stored.class);if(!stored.id().equals(id)||stored.size()!=size||!organisation.equals(stored.organisationHint())||!Objects.equals(stored.ownershipBoundaryHint(),boundary==null?null:boundary.toString()))throw new IOException("Derived receipt identity changed");
        }else{
            atomic(metadata,new MettaFiles.Stored(id,name,size,received.toEpochMilli(),name.endsWith(".webp")?0:2,organisation,boundary==null?null:boundary.toString()));
        }
        return new Receipt(data,size,checksum);
    }
    private void atomic(Path path,Object value)throws IOException{if(Files.isSymbolicLink(path)||Files.isSymbolicLink(path.getParent()))throw new IOException("Invalid derived receipt path");var temporary=Files.createTempFile(path.getParent(),"receipt-",".part");try{json.writeValue(temporary.toFile(),value);Files.move(temporary,path,StandardCopyOption.ATOMIC_MOVE);}finally{Files.deleteIfExists(temporary);}}
    static UUID identity(UUID original,VideoMediaPolicy.Kind kind){return UUID.nameUUIDFromBytes((original+":"+kind.name()).getBytes(java.nio.charset.StandardCharsets.US_ASCII));}
    private static VideoMediaPolicy.Kind validate(Manifest manifest)throws IOException{
        try{var kind=VideoMediaPolicy.Kind.valueOf(manifest.kind());if(!Set.of(VideoMediaPolicy.Kind.PLAYABLE,VideoMediaPolicy.Kind.PREVIEW_480,VideoMediaPolicy.Kind.PREVIEW_960,VideoMediaPolicy.Kind.PREVIEW_1920).contains(kind)||manifest.source()==null||!identity(manifest.source(),kind).equals(manifest.id())||manifest.device()==null||manifest.organisation()==null||manifest.bytes()<1||manifest.bytes()>128L*1024*1024||!manifest.sha256().matches("[a-f0-9]{64}")||!manifest.name().equals(kind.name().toLowerCase(Locale.ROOT)+(kind==VideoMediaPolicy.Kind.PLAYABLE?".mp4":".webp"))||manifest.receivedAt()>System.currentTimeMillis()+300000)throw new IOException("Invalid derived recovery identity");if(manifest.boundary()!=null)Instant.parse(manifest.boundary());return kind;}catch(IllegalArgumentException|NullPointerException|java.time.DateTimeException invalid){throw new IOException("Invalid derived recovery receipt");}
    }
    private Manifest readManifest(Path receipt)throws IOException{if(Files.isSymbolicLink(receipt)||Files.size(receipt)>8192)throw new IOException("Invalid derived recovery receipt path");var manifest=json.readValue(receipt.toFile(),Manifest.class);validate(manifest);Path expected=path(manifest.device(),manifest.id()).resolveSibling(manifest.id()+".derived.json");if(!receipt.toAbsolutePath().normalize().equals(expected))throw new IOException("Derived recovery path disagrees with its identity");return manifest;}
    /** Streaming cursors bound each pass without starving receipts beyond a large directory. */
    public synchronized List<Manifest> recoveryCandidates(int limit)throws IOException{
        if(limit<1||limit>100)throw new IllegalArgumentException("Invalid recovery page");Path derived=root.resolve("derived");if(!Files.isDirectory(derived,LinkOption.NOFOLLOW_LINKS))return List.of();if(Files.isSymbolicLink(root)||Files.isSymbolicLink(derived))throw new IOException("Invalid recovery root");
        if(deviceDirectories==null){deviceDirectories=Files.newDirectoryStream(derived);deviceCursor=deviceDirectories.iterator();}
        var result=new ArrayList<Manifest>();int inspected=0;
        try{while(result.size()<limit&&inspected++<10000){
            if(receiptCursor!=null&&receiptCursor.hasNext()){Path receipt=receiptCursor.next();try{result.add(readManifest(receipt));}catch(IOException invalid){try{UUID id=UUID.fromString(receipt.getFileName().toString().replace(".derived.json","")),device=UUID.fromString(receipt.getParent().getFileName().toString());if(problems.size()<100)problems.add(new Problem(id,device,"Invalid derived recovery receipt"));}catch(IllegalArgumentException ignored){}org.slf4j.LoggerFactory.getLogger(VideoDerivedFiles.class).warn("Derived recovery receipt requires review ({})",invalid.getClass().getSimpleName());}continue;}
            if(receiptFiles!=null){receiptFiles.close();receiptFiles=null;receiptCursor=null;}
            if(!deviceCursor.hasNext()){close();break;}Path directory=deviceCursor.next();if(!Files.isDirectory(directory,LinkOption.NOFOLLOW_LINKS)||Files.isSymbolicLink(directory))continue;try{UUID.fromString(directory.getFileName().toString());}catch(IllegalArgumentException invalid){continue;}receiptFiles=Files.newDirectoryStream(directory,"*.derived.json");receiptCursor=receiptFiles.iterator();
        }}catch(DirectoryIteratorException invalid){close();throw new IOException("Derived recovery inventory unavailable",invalid.getCause());}return result;
    }
    @Override @jakarta.annotation.PreDestroy public synchronized void close(){try{if(receiptFiles!=null)receiptFiles.close();}catch(IOException ignored){}try{if(deviceDirectories!=null)deviceDirectories.close();}catch(IOException ignored){}receiptFiles=null;receiptCursor=null;deviceDirectories=null;deviceCursor=null;}
    public synchronized List<Problem> problems(){var result=List.copyOf(problems);problems.clear();return result;}
    public Receipt restore(Manifest manifest)throws IOException{
        validate(manifest);Path data=path(manifest.device(),manifest.id()),directory=data.getParent(),metadata=directory.resolve(manifest.id()+".json");
        if(Files.isSymbolicLink(root)||Files.isSymbolicLink(directory)||Files.isSymbolicLink(directory.getParent())||Files.isSymbolicLink(data)||!Files.isRegularFile(data,LinkOption.NOFOLLOW_LINKS)||Files.size(data)!=manifest.bytes()||!VideoStorage.sha256(data).equals(manifest.sha256()))throw new IOException("Derived recovery integrity mismatch");
        var expected=new MettaFiles.Stored(manifest.id(),manifest.name(),manifest.bytes(),manifest.receivedAt(),manifest.name().endsWith(".webp")?0:2,manifest.organisation(),manifest.boundary());
        if(Files.exists(metadata)){if(Files.isSymbolicLink(metadata)||Files.size(metadata)>8192||!expected.equals(json.readValue(metadata.toFile(),MettaFiles.Stored.class)))throw new IOException("Derived recovery metadata mismatch");}else atomic(metadata,expected);
        return new Receipt(data,manifest.bytes(),manifest.sha256());
    }
    public int cleanStaleWork(Set<UUID> active,Instant before,int maximum)throws IOException{
        Path spool=root.resolve("recorder-spool");if(Files.isSymbolicLink(root)||Files.isSymbolicLink(spool))throw new IOException("Invalid processing spool");if(!Files.isDirectory(spool))return 0;int cleaned=0,inspected=0;try(var directories=Files.newDirectoryStream(spool,"processing-*")){for(Path directory:directories){if(++inspected>10000||cleaned>=maximum)break;String name=directory.getFileName().toString();if(!name.matches("processing-[a-f0-9-]{36}")||Files.isSymbolicLink(directory)||!Files.isDirectory(directory,LinkOption.NOFOLLOW_LINKS))continue;UUID lease;try{lease=UUID.fromString(name.substring(11));}catch(IllegalArgumentException invalid){continue;}if(active.contains(lease)||Files.getLastModifiedTime(directory,LinkOption.NOFOLLOW_LINKS).toInstant().isAfter(before))continue;try{cleanWork(directory);cleaned++;}catch(IOException invalid){org.slf4j.LoggerFactory.getLogger(VideoDerivedFiles.class).warn("Stale evidence temporary cleanup requires review ({})",invalid.getClass().getSimpleName());}}}return cleaned;
    }
    public void cleanWork(Path directory)throws IOException{
        Path normalized=directory.toAbsolutePath().normalize(),spool=root.resolve("recorder-spool");
        if(!Objects.equals(normalized.getParent(),spool)||!normalized.getFileName().toString().matches("processing-[a-f0-9-]{36}")||Files.isSymbolicLink(normalized)||Files.isSymbolicLink(spool))throw new IOException("Invalid processing cleanup path");
        var candidates=new ArrayList<Path>();try(var files=Files.newDirectoryStream(normalized)){for(Path file:files){if(Files.isSymbolicLink(file)||!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)||!file.getFileName().toString().matches("source\\.data|PLAYABLE\\.mp4|PREVIEW_(480|960|1920)\\.webp"))throw new IOException("Unexpected processing temporary file");candidates.add(file);}}for(Path file:candidates)Files.deleteIfExists(file);
        Files.deleteIfExists(normalized);
    }
}
