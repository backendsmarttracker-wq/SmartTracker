package com.trackpro.video;

import com.trackpro.exception.BadRequestException;
import java.io.*;
import java.net.*;
import java.net.http.*;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import org.springframework.http.*;
import org.springframework.stereotype.Service;

/** Fixed loopback upstreams only; every manifest, segment and WHEP operation rechecks its viewer. */
@Service
public class VideoLiveProxy {
    private final VideoLiveSessions sessions;private final VideoLiveProperties properties;
    private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).followRedirects(HttpClient.Redirect.NEVER).build();
    public VideoLiveProxy(VideoLiveSessions sessions,VideoLiveProperties properties){this.sessions=sessions;this.properties=properties;}
    private record Reply(int status,java.net.http.HttpHeaders headers,byte[] body){}
    private Reply request(int port,String path,String method,String type,String match,byte[] body,int limit){
        return request(port,path,method,type,match,body,limit,null);
    }
    private Reply request(int port,String path,String method,String type,String match,byte[] body,int limit,UUID hlsSession){
        if(!path.matches("/native-[a-f0-9]{32}/[A-Za-z0-9_.~/-]{1,180}")||path.contains(".."))throw new BadRequestException("Invalid media resource");
        try{
            // MediaMTX otherwise redirects cookie-less playlist requests. The private proxy owns the session.
            String query=port==properties.hlsPort()&&"GET".equals(method)?"?cookieCheck=1"+(hlsSession==null?"":"&session="+hlsSession):"";
            var builder=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+path+query)).timeout(Duration.ofSeconds(5));
            if(type!=null)builder.header("Content-Type",type);if(match!=null&&match.length()<200)builder.header("If-Match",match);
            var response=http.send(builder.method(method,body==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofByteArray(body)).build(),HttpResponse.BodyHandlers.ofInputStream());
            try(var input=response.body()){byte[] bytes=input.readNBytes(limit+1);if(bytes.length>limit)throw new IOException("Media response limit exceeded");return new Reply(response.statusCode(),response.headers(),bytes);}
        }catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new org.springframework.web.server.ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Media service interrupted");}
        catch(IOException unavailable){throw new org.springframework.web.server.ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Media service is unavailable");}
    }
    public ResponseEntity<byte[]> hls(UUID viewer,String token,String file){
        var stream=sessions.authorise(viewer,token);if(file==null||!file.matches("[A-Za-z0-9_-]{1,100}\\.(m3u8|ts|mp4|m4s)")||file.contains(".."))throw new BadRequestException("Invalid video segment");
        var reply=request(properties.hlsPort(),"/"+stream.path()+"/"+file,"GET",null,null,null,16*1024*1024,sessions.hlsSession(viewer));
        if(reply.status()!=200)throw new org.springframework.web.server.ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Video is warming up or unavailable");
        byte[] body=reply.body();String type=file.endsWith(".m3u8")?"application/vnd.apple.mpegurl":file.endsWith(".ts")?"video/mp2t":"video/mp4";
        if(file.endsWith(".m3u8")){
            String manifest=new String(body,StandardCharsets.UTF_8);var upstreamSession=java.util.regex.Pattern.compile("[?&]session=([a-fA-F0-9-]{36})(?:[&\"\\r\\n]|$)").matcher(manifest);
            if(upstreamSession.find()){try{sessions.hlsSession(viewer,UUID.fromString(upstreamSession.group(1)));}catch(IllegalArgumentException invalid){throw new BadRequestException("Invalid internal media session");}}
            body=rewrite(manifest,token).getBytes(StandardCharsets.UTF_8);
        }
        return ResponseEntity.ok().header("Cache-Control","private, no-store").header("X-Content-Type-Options","nosniff").contentType(MediaType.parseMediaType(type)).body(body);
    }
    static String rewrite(String manifest,String token){
        if(!manifest.startsWith("#EXTM3U")||manifest.length()>262144)throw new BadRequestException("Invalid live video playlist");
        var result=new StringBuilder();
        for(String line:manifest.split("\\r?\\n")){
            if(!line.isBlank()&&!line.startsWith("#"))line=reference(line,token);
            else if(line.contains("URI=\"")){var matcher=java.util.regex.Pattern.compile("URI=\"([^\"]+)\"").matcher(line);var changed=new StringBuffer();while(matcher.find())matcher.appendReplacement(changed,java.util.regex.Matcher.quoteReplacement("URI=\""+reference(matcher.group(1),token)+"\""));matcher.appendTail(changed);line=changed.toString();}
            result.append(line).append('\n');
        }return result.toString();
    }
    private static String reference(String reference,String token){String name=reference.split("\\?",2)[0];if(!name.matches("[A-Za-z0-9_-]{1,100}\\.(m3u8|ts|mp4|m4s)"))throw new BadRequestException("Unexpected live video playlist reference");return name+"?token="+URLEncoder.encode(token,StandardCharsets.UTF_8);}
    public ResponseEntity<byte[]> whep(UUID viewer,String token,byte[] offer){
        var stream=sessions.authorise(viewer,token);if(offer.length<10||offer.length>131072)throw new BadRequestException("Invalid video negotiation");
        sessions.reserveResource(viewer);
        try {
        var reply=request(properties.whepPort(),"/"+stream.path()+"/whep","POST","application/sdp",null,offer,131072);
        if(reply.status()!=201)throw new org.springframework.web.server.ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"WebRTC is not ready; use HLS fallback");
        String location=reply.headers().firstValue("Location").orElse("");URI resolved=URI.create("http://127.0.0.1:"+properties.whepPort()+"/"+stream.path()+"/whep").resolve(location);
        String prefix="/"+stream.path()+"/whep/";
        if(!"http".equals(resolved.getScheme())||!"127.0.0.1".equals(resolved.getHost())||resolved.getPort()!=properties.whepPort()||!resolved.getPath().startsWith(prefix)||resolved.getQuery()!=null)throw new BadRequestException("Invalid WebRTC session response");
        UUID resource;try{resource=UUID.fromString(resolved.getPath().substring(prefix.length()));}catch(IllegalArgumentException invalid){throw new BadRequestException("Invalid WebRTC session response");}
        sessions.resource(viewer,resolved.getPath());
        var response=ResponseEntity.status(HttpStatus.CREATED).header("Cache-Control","private, no-store").header("Location","/api/video/live/"+viewer+"/whep/"+resource+"?token="+URLEncoder.encode(token,StandardCharsets.UTF_8)).contentType(MediaType.parseMediaType("application/sdp"));
        reply.headers().firstValue("ETag").filter(value->value.length()<200).ifPresent(value->response.header("ETag",value));return response.body(reply.body());
        } catch(RuntimeException failed){sessions.resource(viewer,null);throw failed;}
    }
    private String resource(UUID viewer,UUID resource,VideoLiveSessions.Stream stream){String path=sessions.resource(viewer);if(!("/"+stream.path()+"/whep/"+resource).equals(path))throw new com.trackpro.exception.NotFoundException("Video negotiation not found");return path;}
    public ResponseEntity<byte[]> ice(UUID viewer,String token,UUID resource,String match,byte[] body){
        var stream=sessions.authorise(viewer,token);if(body.length>131072)throw new BadRequestException("Video negotiation exceeds limit");var reply=request(properties.whepPort(),resource(viewer,resource,stream),"PATCH","application/trickle-ice-sdpfrag",match,body,131072);
        if(reply.status()!=204)throw new org.springframework.web.server.ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"WebRTC negotiation failed");return ResponseEntity.noContent().build();
    }
    public ResponseEntity<byte[]> remove(UUID viewer,String token,UUID resource){var stream=sessions.authorise(viewer,token);String path=resource(viewer,resource,stream);request(properties.whepPort(),path,"DELETE",null,null,null,65536);sessions.resource(viewer,null);return ResponseEntity.noContent().build();}
    public void close(UUID viewer){
        sessions.view(viewer,false);String path=sessions.resource(viewer);if(path!=null){try{request(properties.whepPort(),path,"DELETE",null,null,null,65536);}catch(RuntimeException unavailable){}sessions.resource(viewer,null);}
    }
}
