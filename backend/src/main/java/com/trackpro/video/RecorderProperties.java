package com.trackpro.video;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix="trackpro.video.recorder")
public record RecorderProperties(boolean enabled,int controlPort,int attachmentPort,int ftpPort,int passiveFrom,int passiveTo,String publicHost,String publicIpv4) {
    public RecorderProperties {
        if(enabled){
            for(int port:new int[]{controlPort,attachmentPort,ftpPort,passiveFrom,passiveTo})if(port<1024||port>65535)throw new IllegalArgumentException("Invalid recorder port");
            if(controlPort==attachmentPort||controlPort==ftpPort||attachmentPort==ftpPort||passiveTo<passiveFrom||passiveTo-passiveFrom>63)throw new IllegalArgumentException("Invalid recorder port allocation");
            for(int port:new int[]{controlPort,attachmentPort,ftpPort})if(port>=passiveFrom&&port<=passiveTo)throw new IllegalArgumentException("Recorder listener overlaps passive range");
            if(publicHost==null||!publicHost.matches("[A-Za-z0-9.-]{1,253}")||publicIpv4==null||!publicIpv4.matches("(?:[0-9]{1,3}\\.){3}[0-9]{1,3}")||java.util.Arrays.stream(publicIpv4.split("\\.")).anyMatch(part->Integer.parseInt(part)>255))throw new IllegalArgumentException("Recorder host and public IPv4 are required");
        }
    }
}
