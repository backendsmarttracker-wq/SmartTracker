package com.trackpro.bootstrap;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.video.*;
import java.net.*;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import org.springframework.boot.*;
import org.springframework.boot.context.properties.bind.*;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;

/** Operator-only, non-web commands. No recorder listeners, background jobs or application component scan. */
@Configuration(proxyBeanMethods=false) @Profile(VideoMediaCommand.PROFILE)
public class VideoMediaCommand {
    public static final String PROFILE="video-media-command";
    public static final Set<String> NAMES=Set.of("video-storage-check","video-media-migrate","video-media-retention");
    private static int result;
    public static void validateArguments(String[] args){
        if(args==null||args.length!=1||!NAMES.contains(args[0]))throw new IllegalArgumentException("Use video-storage-check, video-media-migrate or video-media-retention without further arguments; configuration comes from the environment");
    }
    public static int run(String[] args){
        try{validateArguments(args);}catch(IllegalArgumentException invalid){System.err.println(invalid.getMessage());return 2;}
        result=1;var app=new SpringApplication(VideoMediaCommand.class);app.setWebApplicationType(WebApplicationType.NONE);app.setAddCommandLineProperties(false);app.setAdditionalProfiles(PROFILE);
        try(var context=app.run(args)){return result;}
        catch(RuntimeException failure){System.err.println("Video media command failed ("+failure.getClass().getSimpleName()+")");return 1;}
    }
    @Bean ApplicationRunner execute(Environment env){return args->{
        try(var storage=new VideoStorage(Binder.get(env).bind("trackpro.video.storage",Bindable.of(VideoStorageProperties.class)).orElseGet(()->new VideoStorageProperties("","","","","","","")))){
            if(!storage.configured()){System.out.println("Video storage: "+storage.health().state());result=1;return;}
            if(args.getSourceArgs()[0].equals("video-storage-check"))check(storage);
            else if(args.getSourceArgs()[0].equals("video-media-retention"))retention(env,storage);
            else migrate(env,storage);
            result=0;
        }catch(Exception failure){System.err.println("Video media command failed ("+failure.getClass().getSimpleName()+"); original media is retained for retry");result=1;}
    };}
    private static void check(VideoStorage storage)throws Exception{
        Path sample=Files.createTempFile("video-storage-check-",".bin");
        String key=VideoMediaPolicy.key(new UUID(0,0),new UUID(0,0),UUID.randomUUID(),Instant.now(),VideoMediaPolicy.Kind.ORIGINAL,"bin");
        boolean wrote=false,uploaded=false,linked=false,deleted=false;
        try{
            byte[] bytes=new byte[65536];new java.security.SecureRandom().nextBytes(bytes);Files.write(sample,bytes);
            String sha=VideoStorage.sha256(sample);wrote=true;storage.upload(key,sample,"application/octet-stream",sha);uploaded=true;
            // The operator must also test from outside the VPS: source-IP restrictions are invisible here.
            var request=java.net.http.HttpRequest.newBuilder(URI.create(storage.presignedGet(key))).timeout(java.time.Duration.ofSeconds(30)).GET().build();
            var response=java.net.http.HttpClient.newBuilder().connectTimeout(java.time.Duration.ofSeconds(10)).followRedirects(java.net.http.HttpClient.Redirect.NEVER).build().send(request,java.net.http.HttpResponse.BodyHandlers.ofInputStream());
            try(var input=response.body()){
                byte[] actual=input.readNBytes(bytes.length+1);linked=response.statusCode()==200&&Arrays.equals(bytes,actual);
            }
            if(!linked)throw new java.io.IOException("Signed storage read failed");
        }finally{
            if(wrote)try{storage.delete(key);deleted=true;}finally{Files.deleteIfExists(sample);}
            else Files.deleteIfExists(sample);
            System.out.println("Video storage check: uploadAndHash="+uploaded+", signedRead="+linked+", probeDeleted="+deleted+" (external browser/CORS check still required)");
        }
    }
    private static void migrate(Environment env,VideoStorage storage)throws Exception{
        var source=new DriverManagerDataSource(env.getRequiredProperty("spring.datasource.url"),env.getRequiredProperty("spring.datasource.username"),env.getRequiredProperty("spring.datasource.password"));
        var jdbc=new JdbcTemplate(source);var catalogue=new VideoMediaCatalogue(jdbc,new DataSourceTransactionManager(source),new VideoEvidenceContext(jdbc));
        var local=new VideoLocalFiles(env.getProperty("trackpro.mettax.upload-directory","./uploads/mettax"),new ObjectMapper());var migration=new VideoLocalMigration(local,catalogue);
        int inspected=0,queued=0,known=0,review=0,processed=0;
        try(var worker=new VideoMediaWorker(storage,local,catalogue)){
            while(true){var batch=migration.scan(100);inspected+=batch.inspected();queued+=batch.queued();known+=batch.alreadyKnown();review+=batch.requiresReview();if(batch.inspected()==0)break;}
            // A bounded invocation; durable leases and receipts make repeated runs safe.
            while(processed<10000&&worker.uploadOne())processed++;
            worker.cleanupStored();
            var counts=jdbc.queryForList("SELECT upload_state,count(*) AS count FROM video_media GROUP BY upload_state ORDER BY upload_state");
            System.out.println("Video media migration: inspected="+inspected+", queued="+queued+", known="+known+", requiresReview="+review+", processed="+processed+", catalogue="+counts);
            if(review>0||jdbc.queryForObject("SELECT count(*) FROM video_media WHERE upload_state IN ('PENDING','UPLOADING','RETRY')",Long.class)>0)throw new IllegalStateException("Some media requires retry or ownership review");
        }
    }
    private static void retention(Environment env,VideoStorage storage){
        var source=new DriverManagerDataSource(env.getRequiredProperty("spring.datasource.url"),env.getRequiredProperty("spring.datasource.username"),env.getRequiredProperty("spring.datasource.password"));
        var jdbc=new JdbcTemplate(source);var catalogue=new VideoMediaCatalogue(jdbc,new DataSourceTransactionManager(source),new VideoEvidenceContext(jdbc));
        var local=new VideoLocalFiles(env.getProperty("trackpro.mettax.upload-directory","./uploads/mettax"),new ObjectMapper());
        int processed=0;
        try(var worker=new VideoMediaWorker(storage,local,catalogue)){
            while(processed<100&&worker.purgeOne())processed++;
            long retrying=jdbc.queryForObject("SELECT count(*) FROM video_media WHERE deleted_at IS NULL AND legal_hold=false AND expires_at<=CURRENT_TIMESTAMP AND last_delete_error IS NOT NULL",Long.class);
            System.out.println("Video retention: processed="+processed+", pendingDeleteRetries="+retrying);
            if(retrying>0)throw new IllegalStateException("Expired evidence deletion requires retry");
        }
    }
}
