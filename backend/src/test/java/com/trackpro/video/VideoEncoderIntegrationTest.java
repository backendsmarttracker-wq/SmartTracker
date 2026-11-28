package com.trackpro.video;

import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

/** Explicit local opt-in runs real ffmpeg and MediaMTX; ordinary unit tests need neither binary. */
@EnabledIfEnvironmentVariable(named="VIDEO_TEST_MEDIAMTX",matches=".+")
class VideoEncoderIntegrationTest {
    @TempDir(cleanup=org.junit.jupiter.api.io.CleanupMode.ON_SUCCESS) Path directory;
    static int port()throws IOException{try(var server=new ServerSocket(0)){return server.getLocalPort();}}
    @Test void realH264FramesProduceDecodableHlsAndWebRtcNegotiationThroughPrivateMediaServer()throws Exception{
        int rtsp=port(),hls=port(),whep=port(),api=port(),ice=port();
        String config=Files.readString(Path.of("../deploy/mediamtx.yml"));
        config=config.replace("127.0.0.1:8555","127.0.0.1:"+rtsp).replace("127.0.0.1:8888","127.0.0.1:"+hls).replace("127.0.0.1:8889","127.0.0.1:"+whep).replace("127.0.0.1:9997","127.0.0.1:"+api).replace("Address: :8189","Address: 127.0.0.1:"+ice);
        Path file=directory.resolve("mediamtx.yml");Files.writeString(file,config);
        Process media=new ProcessBuilder(System.getenv("VIDEO_TEST_MEDIAMTX"),file.toAbsolutePath().toString()).redirectErrorStream(true).start();
        var mediaLog=new java.util.concurrent.atomic.AtomicReference<String>("");
        var logReader=new Thread(()->{try(var input=media.getInputStream()){byte[] buffer=new byte[1024];int size;while((size=input.read(buffer))>=0){String text=mediaLog.get()+new String(buffer,0,size,StandardCharsets.UTF_8);mediaLog.set(text.substring(Math.max(0,text.length()-16384)));}}catch(IOException ignored){}},"local-media-test-output");logReader.setDaemon(true);logReader.start();
        var http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build();ExecutorService feeder=Executors.newSingleThreadExecutor();
        try{
            for(int attempt=0;attempt<30;attempt++){assertTrue(media.isAlive(),()->"Media server failed: "+mediaLog.get());try{if(http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+api+"/v3/paths/list")).GET().build(),HttpResponse.BodyHandlers.discarding()).statusCode()==200)break;}catch(IOException starting){}Thread.sleep(100);}
            List<byte[]> frames=accessUnits(Files.readAllBytes(Path.of("../tools/fixtures/recorder-simulator.h264")));assertEquals(10,frames.size());
            String path="native-"+UUID.randomUUID().toString().replace("-","");
            try(var encoder=new VideoEncoder(System.getenv().getOrDefault("VIDEO_TEST_FFMPEG","ffmpeg"),"rtsp://127.0.0.1:"+rtsp+"/"+path,"h264")){
                Future<?> feeding=feeder.submit(()->{try{var parser=new RecorderFrames();for(int n=0;n<100;n++){
                    var packet=new com.trackpro.mettax.MettaMedia.Packet("999000123456",1,98,0,0,n,1000+n*200L,frames.get(n%frames.size()));
                    var frame=parser.accept(packet,10000+n*200L);if(frame!=null)encoder.offer(frame);Thread.sleep(200);
                }}catch(InterruptedException stopped){Thread.currentThread().interrupt();}});
                String playlist=null;long until=System.currentTimeMillis()+18000;
                while(System.currentTimeMillis()<until){assertTrue(encoder.alive(),"Encoder stopped before publishing a stream");
                    var response=http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+hls+"/"+path+"/index.m3u8?cookieCheck=1")).timeout(Duration.ofSeconds(2)).GET().build(),HttpResponse.BodyHandlers.ofString());
                    if(response.statusCode()==200&&response.body().startsWith("#EXTM3U")){playlist=response.body();if(playlist.contains("#EXTINF"))break;String variant=Arrays.stream(playlist.split("\\r?\\n")).filter(line->!line.isBlank()&&!line.startsWith("#")).findFirst().orElse("");if(!variant.isEmpty()){
                        var nested=http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+hls+"/"+path+"/"+variant+(variant.contains("?")?"&":"?")+"cookieCheck=1")).timeout(Duration.ofSeconds(2)).GET().build(),HttpResponse.BodyHandlers.ofString());if(nested.statusCode()==200&&nested.body().contains("#EXTINF")){playlist=nested.body();break;}
                    }}Thread.sleep(200);
                }
                if(feeding.isDone())feeding.get();
                assertNotNull(playlist,()->"No live playlist produced. Encoder: "+encoder.diagnostic()+" Media: "+mediaLog.get());assertTrue(playlist.contains("#EXTINF"),playlist);
                for(int attempt=0;attempt<20&&encoder.lastProgress()==0;attempt++)Thread.sleep(100);
                assertTrue(encoder.lastProgress()>0,"No encoded output progress");
                String segment=Arrays.stream(playlist.split("\\r?\\n")).filter(line->!line.startsWith("#")&&line.split("\\?",2)[0].endsWith(".ts")).findFirst().orElseThrow();
                byte[] bytes=http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+hls+"/"+path+"/"+segment+(segment.contains("?")?"&":"?")+"cookieCheck=1")).GET().build(),HttpResponse.BodyHandlers.ofByteArray()).body();assertTrue(bytes.length>188);assertEquals(0x47,bytes[0]&255);
                Path sample=directory.resolve("playable.ts");Files.write(sample,bytes);
                Process probe=new ProcessBuilder(System.getenv().getOrDefault("VIDEO_TEST_FFPROBE","ffprobe"),"-v","error","-select_streams","v:0","-show_entries","stream=codec_name,width,height","-of","json",sample.toString()).redirectErrorStream(true).start();
                String description=new String(probe.getInputStream().readAllBytes(),StandardCharsets.UTF_8);assertTrue(probe.waitFor(5,TimeUnit.SECONDS));assertEquals(0,probe.exitValue(),description);assertTrue(description.contains("h264"),description);assertTrue(description.contains("176"),description);
                var live=org.mockito.Mockito.mock(VideoLiveSessions.class);UUID viewer=UUID.randomUUID();String hex=path.substring(7);UUID streamId=UUID.fromString(hex.substring(0,8)+"-"+hex.substring(8,12)+"-"+hex.substring(12,16)+"-"+hex.substring(16,20)+"-"+hex.substring(20));
                var stream=new VideoLiveSessions.Stream(streamId,UUID.randomUUID(),UUID.randomUUID(),1,1,"SD","PLAYING",1,java.time.Instant.now(),java.time.Instant.now(),null);
                org.mockito.Mockito.when(live.authorise(viewer,"viewer-token")).thenReturn(stream);
                var hlsSession=new java.util.concurrent.atomic.AtomicReference<UUID>();org.mockito.Mockito.when(live.hlsSession(viewer)).thenAnswer(call->hlsSession.get());org.mockito.Mockito.doAnswer(call->{hlsSession.set(call.getArgument(1));return null;}).when(live).hlsSession(org.mockito.ArgumentMatchers.eq(viewer),org.mockito.ArgumentMatchers.any(UUID.class));
                var proxy=new VideoLiveProxy(live,new VideoLiveProperties(true,5264,rtsp,hls,whep,api,"ffmpeg",4,4));
                String master=new String(proxy.hls(viewer,"viewer-token","index.m3u8").getBody(),StandardCharsets.UTF_8);assertFalse(master.contains("session="));assertNotNull(hlsSession.get());
                String variant=Arrays.stream(master.split("\\r?\\n")).filter(line->!line.isBlank()&&!line.startsWith("#")).findFirst().orElseThrow().split("\\?",2)[0];
                String proxied=new String(proxy.hls(viewer,"viewer-token",variant).getBody(),StandardCharsets.UTF_8);assertTrue(proxied.contains("#EXTINF"));String proxySegment=Arrays.stream(proxied.split("\\r?\\n")).filter(line->!line.startsWith("#")&&line.contains(".ts?")).findFirst().orElseThrow().split("\\?",2)[0];
                assertEquals(0x47,proxy.hls(viewer,"viewer-token",proxySegment).getBody()[0]&255);
                String offer="v=0\r\no=- 1 1 IN IP4 127.0.0.1\r\ns=-\r\nt=0 0\r\na=group:BUNDLE 0\r\na=ice-options:trickle\r\nm=video 9 UDP/TLS/RTP/SAVPF 96\r\nc=IN IP4 0.0.0.0\r\na=mid:0\r\na=recvonly\r\na=rtcp-mux\r\na=ice-ufrag:localtest\r\na=ice-pwd:localtestingpassword123456789\r\na=fingerprint:sha-256 "+String.join(":",Collections.nCopies(32,"AA"))+"\r\na=setup:actpass\r\na=rtpmap:96 H264/90000\r\na=fmtp:96 packetization-mode=1;profile-level-id=42e01f;level-asymmetry-allowed=1\r\n";
                var negotiation=http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+whep+"/"+path+"/whep")).timeout(Duration.ofSeconds(5)).header("Content-Type","application/sdp").POST(HttpRequest.BodyPublishers.ofString(offer)).build(),HttpResponse.BodyHandlers.ofString());
                assertEquals(201,negotiation.statusCode(),negotiation.body());assertTrue(negotiation.body().contains("H264/90000"));String resource=negotiation.headers().firstValue("Location").orElseThrow();assertTrue(resource.contains("/whep/"));
                http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+whep+"/"+path+"/whep").resolve(resource)).DELETE().build(),HttpResponse.BodyHandlers.discarding());feeding.cancel(true);
            }
        }finally{feeder.shutdownNow();feeder.awaitTermination(3,TimeUnit.SECONDS);media.destroy();if(!media.waitFor(3,TimeUnit.SECONDS)){media.destroyForcibly();assertTrue(media.waitFor(5,TimeUnit.SECONDS),"Local media test process did not exit");}logReader.join(1000);}
    }
    private static List<byte[]> accessUnits(byte[] bytes){var units=new ArrayList<byte[]>();var current=new ByteArrayOutputStream();for(byte[] nal:RecorderFrames.nalus(bytes)){if((nal[0]&31)==9&&current.size()>0){units.add(current.toByteArray());current.reset();}current.writeBytes(new byte[]{0,0,0,1});current.writeBytes(nal);}if(current.size()>0)units.add(current.toByteArray());return units;}
}
