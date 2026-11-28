package com.trackpro.video;

import com.trackpro.mettax.MettaCodec;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.util.*;

/** A resource reply can span several reports; the declared total is not the current report length. */
public final class RecordingResources {
    public record Resource(int channel,Instant start,Instant end,String alarmFlags,int mediaType,int streamType,int storageType,long bytes) {
        public String key(){
            String identity=channel+"|"+start+"|"+end+"|"+mediaType+"|"+streamType+"|"+storageType;
            try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(identity.getBytes(StandardCharsets.US_ASCII)));}catch(NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
        }
    }
    public record Reply(int sequence,int total,List<Resource> resources){}
    private RecordingResources(){}
    public static Reply decode(byte[] bytes,ZoneId deviceZone){
        if(bytes.length<6||bytes.length>280006||(bytes.length-6)%28!=0)throw new IllegalArgumentException("Invalid recording resource reply size");
        var reader=new MettaCodec.Reader(bytes);int sequence=reader.u16();long total=reader.u32();int count=reader.remaining()/28;
        if(total>10000||count>total)throw new IllegalArgumentException("Recording resource limit exceeded");
        var resources=new ArrayList<Resource>(count);
        for(int n=0;n<count;n++){
            int channel=reader.u8();String from=MettaCodec.time(reader.bytes(6)),to=MettaCodec.time(reader.bytes(6));
            if(channel<1||channel>32||from.isBlank()||to.isBlank())throw new IllegalArgumentException("Recording resource has no valid channel or time");
            Instant start=LocalDateTime.parse(from).atZone(deviceZone).toInstant(),end=LocalDateTime.parse(to).atZone(deviceZone).toInstant();
            String flags=String.format(Locale.ROOT,"%016x",reader.u64());int media=reader.u8(),stream=reader.u8(),storage=reader.u8();long size=reader.u32();
            if(end.isBefore(start)||media>3||stream>2||storage>2)throw new IllegalArgumentException("Invalid recording resource metadata");
            resources.add(new Resource(channel,start,end,flags,media,stream,storage,size));
        }
        return new Reply(sequence,(int)total,List.copyOf(resources));
    }
}
