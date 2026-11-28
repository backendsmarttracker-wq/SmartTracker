package com.trackpro.video;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix="trackpro.video.processing")
public record VideoProcessingProperties(boolean enabled,String ffmpeg,String ffprobe,int timeoutSeconds) {
    public VideoProcessingProperties {if(enabled&&(ffmpeg==null||ffmpeg.isBlank()||ffprobe==null||ffprobe.isBlank()||timeoutSeconds<10||timeoutSeconds>900))throw new IllegalArgumentException("Invalid video processing configuration");}
}
