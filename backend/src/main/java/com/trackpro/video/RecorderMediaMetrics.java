package com.trackpro.video;

import com.trackpro.mettax.MettaMedia;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.stereotype.Component;

/** Bounded wire diagnostics only. Receiving packets does not assert that a browser stream is ready. */
@Component
public class RecorderMediaMetrics {
    private static final class Counters {long packets,videoBytes,audioBytes;int payloadType;Instant last;}
    public record Snapshot(int channel,long packets,long videoBytes,long audioBytes,int payloadType,Instant lastReceivedAt){}
    private final Map<String,Counters> channels=new ConcurrentHashMap<>();
    public void received(UUID device,MettaMedia.Packet packet){
        if(packet.channel()<1||packet.channel()>32)return;
        synchronized(channels){while(channels.size()>=2048&&!channels.containsKey(device+":"+packet.channel()))channels.remove(channels.keySet().iterator().next());var row=channels.computeIfAbsent(device+":"+packet.channel(),ignored->new Counters());row.packets++;if(packet.dataType()<=2)row.videoBytes+=packet.body().length;else if(packet.dataType()==3)row.audioBytes+=packet.body().length;row.payloadType=packet.payloadType();row.last=Instant.now();}
    }
    public List<Snapshot> snapshot(UUID device){var result=new ArrayList<Snapshot>();synchronized(channels){for(int channel=1;channel<=32;channel++){var row=channels.get(device+":"+channel);if(row!=null)result.add(new Snapshot(channel,row.packets,row.videoBytes,row.audioBytes,row.payloadType,row.last));}}return List.copyOf(result);}
    @org.springframework.scheduling.annotation.Scheduled(fixedDelay=300000) public void expire(){synchronized(channels){channels.entrySet().removeIf(entry->entry.getValue().last.isBefore(Instant.now().minusSeconds(1800)));}}
}
