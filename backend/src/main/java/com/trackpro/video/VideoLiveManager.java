package com.trackpro.video;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.*;
import java.net.*;
import java.net.http.*;
import java.time.*;
import java.util.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Live intent is durable; encoders and recovery budgets are bounded by admitted stream rows. */
@Component @ConditionalOnProperty(name="trackpro.video.live.enabled",havingValue="true")
public class VideoLiveManager implements org.springframework.beans.factory.DisposableBean {
    private static final class Publisher {
        final RecorderFrames frames=new RecorderFrames();VideoEncoder encoder;long receipt,accounted;long bytes,playbackMillis;
        void close(){if(encoder!=null)encoder.close();encoder=null;}
    }
    private final Map<UUID,Publisher> publishers=new HashMap<>();
    private record Admission(VideoLiveSessions.Stream stream,long until){}
    private final Map<String,Admission> admissions=new HashMap<>();
    private final Map<UUID,Long> deviceStarts=new HashMap<>();
    @org.springframework.beans.factory.annotation.Value("${trackpro.mettax.device-timezone:Africa/Lagos}") private String deviceTimezone="Africa/Lagos";
    @org.springframework.beans.factory.annotation.Autowired(required=false) private VideoCommandClock commandClock;
    private final VideoLiveSessions sessions;private final RecorderIdentityService identities;private final RecorderCommandService commands;private final RecorderProperties recorder;private final VideoLiveProperties properties;private final ObjectMapper json;
    private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofMillis(750)).followRedirects(HttpClient.Redirect.NEVER).build();
    public VideoLiveManager(VideoLiveSessions sessions,RecorderIdentityService identities,RecorderCommandService commands,RecorderProperties recorder,VideoLiveProperties properties,ObjectMapper json){this.sessions=sessions;this.identities=identities;this.commands=commands;this.recorder=recorder;this.properties=properties;this.json=json;if(!recorder.enabled())throw new IllegalStateException("Native recorder control must be enabled before live media");}
    synchronized void receive(UUID device,com.trackpro.mettax.MettaMedia.Packet packet){
        long now=System.currentTimeMillis();String key=device+":"+packet.channel();var admission=admissions.get(key);
        if(admission==null||admission.until()<now){admission=new Admission(sessions.admitted(device,packet.channel()),now+500);admissions.put(key,admission);}
        var stream=admission.stream();var publisher=publishers.computeIfAbsent(stream.id(),ignored->new Publisher());
        var frame=publisher.frames.accept(packet,now);publisher.bytes+=packet.body().length;
        if(frame==null)return;
        if(publisher.encoder==null)publisher.encoder=create(stream,frame.codec());
        try{publisher.encoder.offer(frame);}catch(RuntimeException failed){publisher.close();throw failed;}
        publisher.receipt=System.currentTimeMillis();
        publisher.playbackMillis=frame.timestamp();
        if(publisher.receipt-publisher.accounted>=1000){sessions.received(stream.id(),publisher.bytes);publisher.bytes=0;publisher.accounted=publisher.receipt;}
    }
    private VideoEncoder create(VideoLiveSessions.Stream stream,String codec){try{return new VideoEncoder(properties.ffmpeg(),"rtsp://127.0.0.1:"+properties.rtspPort()+"/"+stream.path(),codec,"SD".equals(stream.quality())?640:1280);}catch(IOException unavailable){sessions.state(stream.id(),"RECOVERING","Video encoder could not start");throw new IllegalStateException("Video encoder could not start");}}
    @org.springframework.scheduling.annotation.Scheduled(fixedDelay=1000)
    public synchronized void tick(){
        long now=System.currentTimeMillis();var streams=sessions.active();var active=new HashSet<UUID>();
        for(var stream:streams){active.add(stream.id());
            if(!sessions.hasViewers(stream.id())){stop(stream);continue;}
            if("FAILED".equals(stream.state()))continue;
            RecorderIdentityService.Identity identity;
            try{identity=identities.transport(stream.device());identities.validate(identity);if(identity.version()!=stream.version()||!identity.organisation().equals(stream.organisation()))throw new IllegalArgumentException("Ownership changed");}
            catch(RuntimeException denied){stop(stream);continue;}
            if(stream.playback()!=null&&stream.playback().paused())continue;
            var publisher=publishers.get(stream.id());
            if(publisher!=null&&stream.playback()!=null)sessions.played(stream.id(),publisher.playbackMillis);
            boolean stale=stream.lastStart()!=null&&now-stream.lastStart().toEpochMilli()>20000&&(publisher==null||publisher.encoder==null||!publisher.encoder.alive()||now-publisher.receipt>15000||publisher.encoder.lastProgress()==0&&now-stream.lastStart().toEpochMilli()>30000||publisher.encoder.lastProgress()>0&&now-publisher.encoder.lastProgress()>15000);
            if(stale&&stream.playback()!=null&&sessions.playbackComplete(stream)){stop(stream,true);continue;}
            if(stale){if(publisher!=null)publisher.close();publishers.remove(stream.id());
                stopCommand(stream,identity);
                if(stream.attempts()>=4){sessions.state(stream.id(),"FAILED","No playable video after bounded recovery; check recorder, mobile data and media ports");continue;}
                sessions.state(stream.id(),"RECOVERING","Waiting for recorder video");
            }
            if("QUEUED".equals(stream.state())||"RECOVERING".equals(stream.state())&&stream.lastStart()!=null&&now-stream.lastStart().toEpochMilli()>20000||stale){
                if(now-deviceStarts.getOrDefault(stream.device(),0L)<1500)continue;
                try{
                    var args=json.createObjectNode().put("host",recorder.publicHost()).put("tcpPort",properties.ingressPort()).put("udpPort",0).put("channel",stream.channel()).put("mediaType",1).put("streamType","HD".equals(stream.quality())?0:1);
                    if(stream.playback()!=null){var playback=stream.playback();args.put("mediaType",2).put("startTime",commandClock==null?LocalDateTime.ofInstant(playback.start(),ZoneId.of(deviceTimezone)).toString():playback.start().toString()).put("endTime",commandClock==null?LocalDateTime.ofInstant(playback.end(),ZoneId.of(deviceTimezone)).toString():playback.end().toString()).put("storageType",playback.storage()).put("mode",0).put("speed",0);}
                    var result=commands.managed(identity,stream.playback()==null?"live":"playback",args,UUID.randomUUID());deviceStarts.put(stream.device(),now);sessions.started(stream.id());
                    if(!Set.of("SENT","ACCEPTED","COMPLETED").contains(result.status()))sessions.state(stream.id(),"RECOVERING","Recorder command delivery is unconfirmed");
                }catch(RuntimeException unavailable){deviceStarts.put(stream.device(),now);sessions.started(stream.id());sessions.state(stream.id(),"RECOVERING","Recorder control is unavailable");if(stream.attempts()>=3)sessions.state(stream.id(),"FAILED","Recorder control is unavailable after bounded recovery");}
            }else if(publisher!=null&&publisher.encoder!=null&&publisher.encoder.alive()&&publisher.encoder.lastProgress()>0){
                if(transportReady(stream))sessions.state(stream.id(),"PLAYING",null);
            }
        }
        for(UUID id:new ArrayList<>(publishers.keySet()))if(!active.contains(id)){publishers.remove(id).close();}
        admissions.entrySet().removeIf(entry->entry.getValue().until()<now||!active.contains(entry.getValue().stream().id()));
        var devices=streams.stream().map(VideoLiveSessions.Stream::device).collect(java.util.stream.Collectors.toSet());deviceStarts.keySet().retainAll(devices);
    }
    private boolean transportReady(VideoLiveSessions.Stream stream){
        try{var request=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+properties.apiPort()+"/v3/paths/get/"+stream.path())).timeout(Duration.ofMillis(750)).GET().build();var response=http.send(request,HttpResponse.BodyHandlers.ofInputStream());try(var body=response.body()){byte[] bytes=body.readNBytes(65537);return response.statusCode()==200&&bytes.length<=65536&&json.readTree(bytes).path("ready").asBoolean(false);}}
        catch(IOException unavailable){return false;}catch(InterruptedException interrupted){Thread.currentThread().interrupt();return false;}
    }
    public synchronized RecorderCommandService.Result playbackControl(UUID viewer,String action,Instant seek){
        var stream=sessions.playbackControl(viewer);int control=switch(action){case "resume"->0;case "pause"->1;case "seek"->5;default->throw new com.trackpro.exception.BadRequestException("Choose pause, resume or seek");};
        if("QUEUED".equals(stream.state())||"RECOVERING".equals(stream.state()))throw new com.trackpro.exception.BadRequestException("Wait for the recording to start before using playback controls");
        if(control==5&&(seek==null||seek.isBefore(stream.playback().start())||!seek.isBefore(stream.playback().end())))throw new com.trackpro.exception.BadRequestException("Seek must stay within the selected recording");
        var args=json.createObjectNode().put("channel",stream.channel()).put("control",control).put("speed",0);if(control==5)args.put("seekTime",commandClock==null?LocalDateTime.ofInstant(seek,ZoneId.of(deviceTimezone)).toString():seek.toString());
        var identity=identities.transport(stream.device());identities.validate(identity);var result=commands.managed(identity,"playbackControl",args,UUID.randomUUID());
        if(Set.of("SENT","ACCEPTED","COMPLETED").contains(result.status())){sessions.paused(stream.id(),control==1);if(control==5){sessions.seeked(stream.id(),stream.playback().end(),seek);var publisher=publishers.remove(stream.id());if(publisher!=null)publisher.close();}}return result;
    }
    private void stopCommand(VideoLiveSessions.Stream stream,RecorderIdentityService.Identity identity){try{var args=json.createObjectNode().put("channel",stream.channel()).put("control",stream.playback()==null?0:2);if(stream.playback()!=null)args.put("speed",0);else args.put("closeType",0).put("streamType",0);commands.managed(identity,stream.playback()==null?"liveControl":"playbackControl",args,UUID.randomUUID());}catch(RuntimeException offline){/* Closed admission prevents further ingest even when the stop cannot reach the recorder. */}}
    private void stop(VideoLiveSessions.Stream stream){stop(stream,false);}
    private void stop(VideoLiveSessions.Stream stream,boolean completed){admissions.entrySet().removeIf(entry->entry.getValue().stream().id().equals(stream.id()));var publisher=publishers.remove(stream.id());if(publisher!=null)publisher.close();if(completed)sessions.completed(stream.id());else sessions.ended(stream.id());try{var identity=identities.transport(stream.device());if(identity.version()==stream.version()&&identity.organisation().equals(stream.organisation()))stopCommand(stream,identity);}catch(RuntimeException denied){}}
    @Override public synchronized void destroy(){for(var publisher:publishers.values())publisher.close();publishers.clear();admissions.clear();}
}
