package com.trackpro.video;

import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.function.Consumer;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.AbortableInputStream;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.*;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class VideoStorageTest {
    @TempDir Path directory;
    final UUID organisation=UUID.randomUUID(),device=UUID.randomUUID(),event=UUID.randomUUID();
    String key(){return VideoMediaPolicy.key(organisation,device,event,Instant.parse("2026-11-28T00:00:00Z"),VideoMediaPolicy.Kind.ORIGINAL,"bin");}
    @Test void keysAndRetentionAreServerDefinedAndUtc(){
        assertEquals("clips/"+organisation+"/2026/11/28/"+device+"/"+event+"/original.bin",key());
        assertThrows(IllegalArgumentException.class,()->VideoMediaPolicy.key(organisation,device,event,Instant.now(),VideoMediaPolicy.Kind.ORIGINAL,"../file"));
        for(var tier:VideoMediaPolicy.Retention.values()){
            long days=switch(tier){case ROUTINE->30;case ALARM->90;case CRITICAL->180;};
            var start=Instant.parse("2026-03-28T23:30:00Z");assertEquals(start.plusSeconds(days*86400),tier.expires(start));
        }
    }
    @Test void unsetAndPartialConfigurationDoNotPreventStartupOrExposeCredentials(){
        for(var properties:List.of(new VideoStorageProperties("","","","","","",""),new VideoStorageProperties("https://invalid.example","bucket","auto","test-id","test-secret","",""))){
            try(var storage=new VideoStorage(properties)){assertFalse(storage.configured());assertFalse(storage.health().configured());assertThrows(org.springframework.web.server.ResponseStatusException.class,()->storage.presignedGet(key()));assertFalse(properties.toString().contains("test-secret"));}
        }
    }
    @Test void storageDnsCannotFallBackToIpv6()throws Exception{
        var v4=InetAddress.getByName("127.0.0.1");var v6=InetAddress.getByName("::1");
        assertArrayEquals(new InetAddress[]{v4},VideoStorage.onlyIPv4(new InetAddress[]{v6,v4}));
        assertThrows(UnknownHostException.class,()->VideoStorage.onlyIPv4(new InetAddress[]{v6}));
    }
    @Test void writerCredentialsAloneNeverIssueBrowserLinks(){
        try(var storage=new VideoStorage(new VideoStorageProperties("https://test-account.r2.cloudflarestorage.com","private-bucket","auto","test-writer","test-writer-secret","",""))){
            assertTrue(storage.configured());assertTrue(storage.required());
            assertEquals(503,assertThrows(org.springframework.web.server.ResponseStatusException.class,()->storage.presignedGet(key())).getStatusCode().value());
        }
    }
    void download(S3Client client,byte[] bytes){when(client.getObject(org.mockito.ArgumentMatchers.<Consumer<GetObjectRequest.Builder>>any())).thenAnswer(invocation->new ResponseInputStream<>(GetObjectResponse.builder().contentLength((long)bytes.length).build(),AbortableInputStream.create(new ByteArrayInputStream(bytes))));}
    @Test void uploadRequiresRemoteHashVerification()throws Exception{
        byte[] bytes={1,2,3,4};Path file=directory.resolve("source");Files.write(file,bytes);
        var client=mock(S3Client.class);download(client,bytes);
        try(var storage=new VideoStorage(client,mock(S3Presigner.class),"private-bucket")){
            var result=storage.upload(key(),file,"application/octet-stream",VideoStorage.sha256(file));
            assertEquals(bytes.length,result.bytes());assertEquals(VideoStorage.sha256(file),result.sha256());
            verify(client).putObject(org.mockito.ArgumentMatchers.<Consumer<PutObjectRequest.Builder>>any(),any(RequestBody.class));
        }
    }
    @Test void aCorruptCopyIsRejectedAndRemovedWithoutDeletingTheOriginal()throws Exception{
        Path file=directory.resolve("source");Files.write(file,new byte[]{1,2,3});
        var client=mock(S3Client.class);download(client,new byte[]{1,9,3});
        try(var storage=new VideoStorage(client,mock(S3Presigner.class),"private-bucket")){
            assertThrows(IOException.class,()->storage.upload(key(),file,"application/octet-stream",VideoStorage.sha256(file)));
            verify(client).deleteObject(org.mockito.ArgumentMatchers.<Consumer<DeleteObjectRequest.Builder>>any());assertTrue(Files.exists(file));
        }
    }
    @Test void multipartStreamsBoundedPartsAndAbortsAnIncompleteTransfer()throws Exception{
        byte[] bytes=new byte[VideoStorage.PART_SIZE+3];Arrays.fill(bytes,(byte)7);Path file=directory.resolve("large");Files.write(file,bytes);
        var client=mock(S3Client.class);download(client,bytes);
        when(client.createMultipartUpload(org.mockito.ArgumentMatchers.<Consumer<CreateMultipartUploadRequest.Builder>>any())).thenReturn(CreateMultipartUploadResponse.builder().uploadId("test-upload").build());
        when(client.uploadPart(any(UploadPartRequest.class),any(RequestBody.class))).thenReturn(UploadPartResponse.builder().eTag("part").build());
        try(var storage=new VideoStorage(client,mock(S3Presigner.class),"private-bucket")){
            assertEquals(bytes.length,storage.upload(key(),file,"application/octet-stream",VideoStorage.sha256(file)).bytes());
            verify(client,times(2)).uploadPart(any(UploadPartRequest.class),any(RequestBody.class));verify(client).completeMultipartUpload(any(CompleteMultipartUploadRequest.class));
            when(client.uploadPart(any(UploadPartRequest.class),any(RequestBody.class))).thenThrow(new IllegalStateException("test failure"));
            assertThrows(IllegalStateException.class,()->storage.upload(key(),file,"application/octet-stream",VideoStorage.sha256(file)));
            verify(client).abortMultipartUpload(any(AbortMultipartUploadRequest.class));
        }
    }
}
