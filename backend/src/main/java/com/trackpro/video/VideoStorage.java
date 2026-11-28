package com.trackpro.video;

import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.security.*;
import java.time.Duration;
import java.util.*;
import org.apache.hc.client5.http.DnsResolver;
import org.springframework.stereotype.Service;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import software.amazon.awssdk.auth.credentials.*;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.core.checksums.*;
import software.amazon.awssdk.http.apache5.Apache5HttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.*;
import software.amazon.awssdk.services.s3.model.*;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/** Private, IPv4-only evidence transport. Signed URLs and provider exception messages must never be logged. */
@Service
public class VideoStorage implements AutoCloseable {
    static final int PART_SIZE=8*1024*1024;
    public static final long MAX_BYTES=2L*1024*1024*1024;
    public static final Duration LINK_LIFETIME=Duration.ofMinutes(15);
    private final S3Client client;
    private final S3Presigner signer;
    private final String bucket;
    private final String configurationState;
    private final boolean playbackConfigured;
    public record Uploaded(long bytes,String sha256){}
    public record Health(boolean configured,String state){}
    @org.springframework.beans.factory.annotation.Autowired
    public VideoStorage(VideoStorageProperties properties){
        S3Client storage=null;S3Presigner presigner=null;String state=properties.requested()?"INVALID_CONFIGURATION":"NOT_CONFIGURED";
        bucket=properties.bucket();
        if(properties.configured()){
            try{
                URI endpoint=URI.create(properties.endpoint());
                if(!"https".equals(endpoint.getScheme())||endpoint.getHost()==null||!endpoint.getHost().endsWith(".r2.cloudflarestorage.com")||endpoint.getRawUserInfo()!=null||endpoint.getRawQuery()!=null||endpoint.getRawFragment()!=null||!Set.of("","/").contains(Objects.toString(endpoint.getPath(),""))||!bucket.matches("[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]"))throw new IllegalArgumentException("Invalid storage endpoint or bucket");
                var credentials=StaticCredentialsProvider.create(AwsBasicCredentials.create(properties.accessKeyId(),properties.secretAccessKey()));
                var region=Region.of(properties.region()==null||properties.region().isBlank()?"auto":properties.region());
                storage=S3Client.builder().endpointOverride(endpoint).region(region).credentialsProvider(credentials).forcePathStyle(true)
                    .requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED).responseChecksumValidation(ResponseChecksumValidation.WHEN_REQUIRED)
                    .overrideConfiguration(config->config.apiCallTimeout(Duration.ofMinutes(3)).apiCallAttemptTimeout(Duration.ofMinutes(2)))
                    .httpClientBuilder(Apache5HttpClient.builder().dnsResolver(new IPv4Resolver()).maxConnections(4).connectionTimeout(Duration.ofSeconds(10)).connectionAcquisitionTimeout(Duration.ofSeconds(10)).socketTimeout(Duration.ofSeconds(60))).build();
                var signing=properties.separateSigner()?StaticCredentialsProvider.create(AwsBasicCredentials.create(properties.signingAccessKeyId(),properties.signingSecretAccessKey())):credentials;
                presigner=S3Presigner.builder().endpointOverride(endpoint).region(region).credentialsProvider(signing).serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build()).build();
                state="CONFIGURED";
            }catch(RuntimeException invalid){if(storage!=null)storage.close();if(presigner!=null)presigner.close();storage=null;presigner=null;state="INVALID_CONFIGURATION";}
        }
        client=storage;signer=presigner;configurationState=state;playbackConfigured=storage!=null&&properties.separateSigner();
    }
    VideoStorage(S3Client client,S3Presigner signer,String bucket){this.client=client;this.signer=signer;this.bucket=bucket;configurationState="CONFIGURED";playbackConfigured=true;}
    public boolean configured(){return client!=null;}
    public boolean required(){return !"NOT_CONFIGURED".equals(configurationState);}
    private void require(){if(client==null)throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Video storage is not configured");}
    public Health health(){
        if(!configured())return new Health(false,configurationState);
        try{client.listObjectsV2(r->r.bucket(bucket).maxKeys(1));return new Health(true,playbackConfigured?"AVAILABLE":"SIGNING_NOT_CONFIGURED");}
        catch(RuntimeException unavailable){return new Health(true,"UNAVAILABLE");}
    }
    private static void validKey(String key){if(key==null||!key.matches("clips/[0-9a-f-]{36}/[0-9]{4}/[0-9]{2}/[0-9]{2}/[0-9a-f-]{36}/[0-9a-f-]{36}/[a-z0-9_]+\\.[a-z0-9]+"))throw new IllegalArgumentException("Invalid server media key");}
    public Uploaded upload(String key,Path file,String contentType,String expectedSha256)throws IOException{
        return upload(key,file,contentType,expectedSha256,()->{});
    }
    public Uploaded upload(String key,Path file,String contentType,String expectedSha256,Runnable heartbeat)throws IOException{
        require();validKey(key);long size=Files.size(file);
        if(size<=0||size>MAX_BYTES||Files.isSymbolicLink(file)||!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS))throw new IllegalArgumentException("Invalid media size or file");
        MessageDigest digest=digest();long total=0;String uploadId=null;boolean objectWritten=false;
        try(var input=Files.newInputStream(file)){
            byte[] chunk=input.readNBytes(PART_SIZE);
            if(size<=PART_SIZE){
                digest.update(chunk);total=chunk.length;String checksum=HexFormat.of().formatHex(digest.digest());
                check(size,total,expectedSha256,checksum);
                client.putObject(r->r.bucket(bucket).key(key).contentType(contentType).metadata(Map.of("sha256",checksum)),RequestBody.fromBytes(chunk));objectWritten=true;
                heartbeat.run();verify(key,total,checksum,heartbeat);return new Uploaded(total,checksum);
            }
            uploadId=client.createMultipartUpload(r->r.bucket(bucket).key(key).contentType(contentType)).uploadId();
            var parts=new ArrayList<CompletedPart>();int partNumber=1;
            while(chunk.length>0){
                total+=chunk.length;if(total>size)throw new IOException("Media file changed during upload");digest.update(chunk);
                var request=UploadPartRequest.builder().bucket(bucket).key(key).uploadId(uploadId).partNumber(partNumber).contentLength((long)chunk.length).build();
                var result=client.uploadPart(request,RequestBody.fromBytes(chunk));parts.add(CompletedPart.builder().partNumber(partNumber++).eTag(result.eTag()).build());
                heartbeat.run();
                chunk=input.readNBytes(PART_SIZE);
            }
            String checksum=HexFormat.of().formatHex(digest.digest());check(size,total,expectedSha256,checksum);
            client.completeMultipartUpload(CompleteMultipartUploadRequest.builder().bucket(bucket).key(key).uploadId(uploadId).multipartUpload(CompletedMultipartUpload.builder().parts(parts).build()).build());
            objectWritten=true;uploadId=null;heartbeat.run();verify(key,total,checksum,heartbeat);return new Uploaded(total,checksum);
        }catch(IOException|RuntimeException failure){
            if(uploadId!=null)try{client.abortMultipartUpload(AbortMultipartUploadRequest.builder().bucket(bucket).key(key).uploadId(uploadId).build());}catch(RuntimeException ignored){}
            if(objectWritten)try{delete(key);}catch(RuntimeException ignored){}
            throw failure;
        }
    }
    private static void check(long expectedBytes,long bytes,String expectedSha,String sha)throws IOException{
        if(bytes!=expectedBytes||expectedSha!=null&&!MessageDigest.isEqual(expectedSha.toLowerCase(Locale.ROOT).getBytes(java.nio.charset.StandardCharsets.US_ASCII),sha.getBytes(java.nio.charset.StandardCharsets.US_ASCII)))throw new IOException("Media integrity verification failed");
    }
    public InputStream get(String key){require();validKey(key);return client.getObject(r->r.bucket(bucket).key(key));}
    public InputStream getRange(String key,long offset,int bytes){require();validKey(key);if(offset<0||bytes<1||bytes>65536)throw new IllegalArgumentException("Invalid media range");return client.getObject(r->r.bucket(bucket).key(key).range("bytes="+offset+"-"+(offset+bytes-1)));}
    public InputStream evidenceRange(String key,long offset,int bytes){require();validKey(key);if(offset<0||bytes<1||bytes>4*1024*1024)throw new IllegalArgumentException("Invalid public evidence range");return client.getObject(r->r.bucket(bucket).key(key).range("bytes="+offset+"-"+(offset+bytes-1)).overrideConfiguration(config->config.apiCallTimeout(Duration.ofSeconds(15)).apiCallAttemptTimeout(Duration.ofSeconds(10))));}
    public void verify(String key,long expectedBytes,String expectedSha)throws IOException{
        verify(key,expectedBytes,expectedSha,()->{});
    }
    private void verify(String key,long expectedBytes,String expectedSha,Runnable heartbeat)throws IOException{
        var digest=digest();long bytes=0;byte[] buffer=new byte[65536];
        long nextHeartbeat=PART_SIZE;
        try(var stream=get(key)){int read;while((read=stream.read(buffer))!=-1){bytes+=read;if(bytes>expectedBytes)throw new IOException("Stored media exceeds expected size");digest.update(buffer,0,read);if(bytes>=nextHeartbeat){heartbeat.run();nextHeartbeat=bytes+PART_SIZE;}}}
        check(expectedBytes,bytes,expectedSha,HexFormat.of().formatHex(digest.digest()));
    }
    public void delete(String key){require();validKey(key);client.deleteObject(r->r.bucket(bucket).key(key));}
    public String presignedGet(String key){
        return presignedGet(key,LINK_LIFETIME);
    }
    public String presignedGet(String key,Duration lifetime){
        return presignedGet(key,lifetime,null);
    }
    public String presignedGet(String key,Duration lifetime,String downloadName){
        require();validKey(key);
        if(!playbackConfigured)throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Video playback requires a read-only signing key");
        if(lifetime.isNegative()||lifetime.isZero()||lifetime.compareTo(LINK_LIFETIME)>0)throw new IllegalArgumentException("Invalid playback lifetime");
        if(downloadName!=null&&!downloadName.matches("evidence-[a-f0-9-]{36}\\.(mp4|webp|jpg|png|bin)"))throw new IllegalArgumentException("Invalid evidence download name");
        return signer.presignGetObject(r->r.signatureDuration(lifetime).getObjectRequest(g->{g.bucket(bucket).key(key).responseCacheControl("private, no-store");if(downloadName!=null)g.responseContentDisposition("attachment; filename=\""+downloadName+"\"");})).url().toExternalForm();
    }
    public static String sha256(Path file)throws IOException{
        var digest=digest();try(var stream=Files.newInputStream(file)){byte[] bytes=new byte[65536];int count;while((count=stream.read(bytes))!=-1)digest.update(bytes,0,count);}return HexFormat.of().formatHex(digest.digest());
    }
    private static MessageDigest digest(){try{return MessageDigest.getInstance("SHA-256");}catch(NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}}
    static InetAddress[] onlyIPv4(InetAddress[] addresses)throws UnknownHostException{
        var values=Arrays.stream(addresses).filter(Inet4Address.class::isInstance).toArray(InetAddress[]::new);
        if(values.length==0)throw new UnknownHostException("Video storage requires an IPv4 address");return values;
    }
    static final class IPv4Resolver implements DnsResolver {
        @Override public InetAddress[] resolve(String host)throws UnknownHostException{return onlyIPv4(InetAddress.getAllByName(host));}
        @Override public String resolveCanonicalHostname(String host){return host;}
    }
    @Override @jakarta.annotation.PreDestroy public void close(){if(signer!=null)signer.close();if(client!=null)client.close();}
}
