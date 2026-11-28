package com.trackpro.video;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix="trackpro.video.live")
public record VideoLiveProperties(boolean enabled,int ingressPort,int rtspPort,int hlsPort,int whepPort,int apiPort,String ffmpeg,int organisationLimit,int globalLimit) {
    public VideoLiveProperties {
        if(enabled){
            var ports=new java.util.HashSet<Integer>();for(int port:new int[]{ingressPort,rtspPort,hlsPort,whepPort,apiPort})if(port<1024||port>65535||!ports.add(port))throw new IllegalArgumentException("Invalid live media port allocation");
            if(ffmpeg==null||ffmpeg.isBlank()||organisationLimit<1||organisationLimit>16||globalLimit<1||globalLimit>16||organisationLimit>globalLimit)throw new IllegalArgumentException("Invalid live media capacity");
        }
    }
}
