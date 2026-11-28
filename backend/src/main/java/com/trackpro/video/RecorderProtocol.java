package com.trackpro.video;

import com.fasterxml.jackson.databind.JsonNode;
import com.trackpro.mettax.MettaCommands;
import static com.trackpro.mettax.MettaCodec.*;
import java.util.*;

/** Device-neutral JT808/JT1078 control payloads; transport framing is shared with the existing receiver. */
public final class RecorderProtocol {
    public record Command(int messageId,byte[] body,Map<String,Object> safeArguments){}
    private RecorderProtocol(){}
    public static Command encode(String command,JsonNode args){
        if(command==null||args==null||!args.isObject()||args.toString().length()>20000)throw new IllegalArgumentException("Provide a command and bounded recorder arguments");
        var body=new Writer();int message;
        Map<String,Object> safe=new LinkedHashMap<>();
        switch(command){
            case "passthrough"->{var encoded=MettaCommands.encode("transparent",args);if(encoded.body().length>513)throw new IllegalArgumentException("Passthrough payload exceeds 512 bytes");message=encoded.messageId();body.bytes(encoded.body());safe.put("type",integer(args,"type",0,255));safe.put("length",encoded.body().length-1);safe.put("dataHex","[masked]");}
            case "capabilities"->{message=0x9003;}
            case "parametersRead"->{message=0x8104;}
            case "parametersWrite"->{
                message=0x8103;var parameters=args.path("parameters");if(!parameters.isArray()||parameters.isEmpty()||parameters.size()>63)throw new IllegalArgumentException("Choose 1–63 parameters");
                body.u8(parameters.size());var ids=new ArrayList<Long>();var seen=new HashSet<Long>();
                for(var item:parameters){long id=integer(item,"id",0,0xffffffffL);String value=item.path("valueHex").asText();if(!value.matches("(?:[0-9a-fA-F]{2}){0,255}")||!seen.add(id))throw new IllegalArgumentException("Invalid parameter value or duplicate ID");byte[] bytes=HexFormat.of().parseHex(value);body.u32(id).u8(bytes.length).bytes(bytes);ids.add(id);}
                safe.put("parameterIds",ids);safe.put("values","[masked]");
            }
            case "terminalControl"->{message=0x8105;long operation=integer(args,"control",3,7);body.u8(operation);safe.put("control",operation);}
            case "confirmAlarm"->{message=0x8203;long sequence=integer(args,"responseSequence",0,65535),mask=integer(args,"alarmMask",0,0xffffffffL);body.u16(sequence).u32(mask);safe.put("responseSequence",sequence);safe.put("alarmMask",mask);}
            default->{
                if(!Set.of("recordings","upload","uploadControl","attachments","capture","live","liveControl","playback","playbackControl","text").contains(command))throw new IllegalArgumentException("Unsupported recorder command");
                if(args.has("channel")&&integer(args,"channel",0,32)>32)throw new IllegalArgumentException("Recorder channels are 1–32");
                // "_clock" is the platform's own camera-clock snapshot (VideoCommandClock); it is stored with the command, never sent.
                var wire=args.isObject()?((com.fasterxml.jackson.databind.node.ObjectNode)args).deepCopy().without("_clock"):args;
                var encoded=MettaCommands.encode(command,wire);message=encoded.messageId();body.bytes(encoded.body());
                wire.fields().forEachRemaining(entry->{String key=entry.getKey();if(key.toLowerCase(Locale.ROOT).matches(".*(password|secret|token|credential).*"))safe.put(key,"[masked]");else safe.put(key,entry.getValue());});
            }
        }
        if(body.array().length>4096)throw new IllegalArgumentException("Recorder command exceeds the packet budget");
        return new Command(message,body.array(),safe);
    }
    static long integer(JsonNode node,String field,long min,long max){var value=node.get(field);if(value==null||!value.isIntegralNumber()||!value.canConvertToLong()||value.longValue()<min||value.longValue()>max)throw new IllegalArgumentException("Invalid "+field);return value.longValue();}
    public static Map<String,Object> capabilities(byte[] body){
        if(body.length!=10)throw new IllegalArgumentException("Invalid recorder capability report");var r=new Reader(body);int audio=r.u8(),inputs=r.u8(),sample=r.u8(),bits=r.u8(),frame=r.u16(),output=r.u8(),video=r.u8(),audioChannels=r.u8(),videoChannels=r.u8();
        if(videoChannels<1||videoChannels>255||output>1)throw new IllegalArgumentException("Invalid channel or audio capabilities");
        var result=new LinkedHashMap<String,Object>();result.put("audioCodecId",audio);result.put("audioCodec",switch(audio){case 6->"g711a";case 7->"g711u";case 8->"g726";case 19,24->"aac";case 25->"mp3";default->"unknown";});
        result.put("inputAudioChannels",inputs);result.put("sampleRateCode",sample);result.put("sampleBitsCode",bits);result.put("audioFrameLength",frame);result.put("audioOutput",output==1);result.put("videoCodecId",video);result.put("videoCodec",video==98?"h264":video==99?"h265":"unknown");result.put("maxAudioChannels",audioChannels);result.put("reportedVideoChannels",videoChannels);result.put("supportedVideoChannels",Math.min(32,videoChannels));return result;
    }
    public static Map<String,Object> parameterReply(byte[] body){
        var r=new Reader(body);int sequence=r.u16(),count=r.u8();var ids=new ArrayList<Long>();var seen=new HashSet<Long>();var safe=new ArrayList<Map<String,Object>>();
        for(int i=0;i<count;i++){long id=r.u32();if(!seen.add(id))throw new IllegalArgumentException("Duplicate parameter reply");ids.add(id);byte[] value=r.bytes(r.u8());if(VideoRecorderSettings.SAFE_PARAMETERS.contains(id))safe.add(Map.of("id",id,"valueHex",HexFormat.of().formatHex(value)));}
        if(r.remaining()!=0)throw new IllegalArgumentException("Unexpected parameter reply bytes");return Map.of("responseSequence",sequence,"parameterIds",ids,"values","[masked]","parameters",safe);
    }
}
