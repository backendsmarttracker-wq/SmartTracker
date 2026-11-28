package com.trackpro.video;

import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Delayed records keep source time; only paced live samples can establish a timezone correction. */
@Service
public class RecorderClock {
    public record Reading(Instant raw,Instant corrected,String state){}
    public record Snapshot(String timezone,long offsetMillis,boolean confirmed){
        public ZoneId zone(){return ZoneId.of(timezone);}
        public Instant corrected(Instant raw){return raw.plusMillis(offsetMillis);}
        public String cameraLocal(Instant platform){return platform.minusMillis(offsetMillis).atZone(zone()).toLocalDateTime().withNano(0).toString();}
    }
    private record Sample(long receipt,long fix){}
    private static final class Learner {Long candidate;final Deque<Sample> samples=new ArrayDeque<>();long touched;}
    private final Map<UUID,Learner> learners=new LinkedHashMap<>();private final JdbcTemplate jdbc;private final ZoneId fallback;
    public RecorderClock(JdbcTemplate jdbc,@Value("${trackpro.mettax.device-timezone:Africa/Lagos}") String fallback){this.jdbc=jdbc;this.fallback=ZoneId.of(fallback);}
    public String profile(UUID device){var rows=jdbc.queryForList("SELECT protocol_profile FROM video_recorders WHERE device_id=?",device);return rows.isEmpty()?"STANDARD":String.valueOf(rows.get(0).get("protocol_profile"));}
    public Snapshot snapshot(UUID device){
        var rows=jdbc.queryForList("SELECT device_timezone,clock_offset_ms FROM video_recorders WHERE device_id=?",device);var config=rows.isEmpty()?Map.<String,Object>of():rows.get(0);
        String timezone=config.get("device_timezone")==null?fallback.getId():ZoneId.of((String)config.get("device_timezone")).getId();
        return new Snapshot(timezone,config.get("clock_offset_ms") instanceof Number n?n.longValue():0,config.get("clock_offset_ms") instanceof Number);
    }
    public Reading read(UUID device,String value,boolean learn){
        var rows=jdbc.queryForList("SELECT device_timezone,clock_offset_ms FROM video_recorders WHERE device_id=?",device);var config=rows.isEmpty()?Map.<String,Object>of():rows.get(0);ZoneId zone=config.get("device_timezone")==null?fallback:ZoneId.of((String)config.get("device_timezone"));
        Instant receipt=Instant.now(),raw;
        try{raw=Instant.parse(value);}catch(Exception noInstant){try{raw=LocalDateTime.parse(value).atZone(zone).toInstant();}catch(Exception invalid){return new Reading(null,receipt,"UNKNOWN");}}
        Long offset=config.get("clock_offset_ms") instanceof Number n?n.longValue():null;
        if(learn&&!rows.isEmpty()){Long confirmed=observe(device,raw.toEpochMilli(),receipt.toEpochMilli());if(confirmed!=null&&!Objects.equals(offset,confirmed)){jdbc.update("UPDATE video_recorders SET clock_offset_ms=?,clock_confirmed_at=CURRENT_TIMESTAMP WHERE device_id=?",confirmed,device);offset=confirmed;}}
        return new Reading(raw,offset==null?raw:raw.plusMillis(offset),offset==null?"SOURCE":"CONFIRMED_OFFSET");
    }
    synchronized Long observe(UUID device,long fix,long receipt){
        if(!learners.containsKey(device)&&learners.size()>=50000)learners.remove(learners.keySet().iterator().next());var learner=learners.computeIfAbsent(device,ignored->new Learner());learner.touched=receipt;
        long gap=receipt-fix,candidate=Math.round(gap/900000.0)*900000L;if(Math.abs(candidate)>14*3600000L||Math.abs(gap-candidate)>120000)return null;
        if(!Objects.equals(learner.candidate,candidate)){learner.candidate=candidate;learner.samples.clear();}
        var previous=learner.samples.peekLast();if(previous!=null){long elapsed=receipt-previous.receipt(),advanced=fix-previous.fix();if(elapsed<15000)return null;if(advanced<=0||Math.abs(elapsed-advanced)>Math.max(60000,elapsed/10))learner.samples.clear();}
        learner.samples.add(new Sample(receipt,fix));while(learner.samples.size()>12)learner.samples.removeFirst();
        return learner.samples.size()>=4&&receipt-learner.samples.getFirst().receipt()>=180000?candidate:null;
    }
    public synchronized void reset(UUID device){learners.remove(device);}
    @org.springframework.scheduling.annotation.Scheduled(fixedDelay=3600000) public synchronized void expire(){long before=System.currentTimeMillis()-86400000;learners.values().removeIf(value->value.touched<before);}
}
