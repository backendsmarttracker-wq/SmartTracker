package com.trackpro.video;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix="trackpro.video.storage")
public record VideoStorageProperties(String endpoint,String bucket,String region,String accessKeyId,String secretAccessKey,
                                     String signingAccessKeyId,String signingSecretAccessKey) {
    public boolean configured(){return present(endpoint)&&present(bucket)&&present(accessKeyId)&&present(secretAccessKey);}
    public boolean separateSigner(){return present(signingAccessKeyId)&&present(signingSecretAccessKey);}
    public boolean requested(){return present(endpoint)||present(bucket)||present(accessKeyId)||present(secretAccessKey)||present(signingAccessKeyId)||present(signingSecretAccessKey);}
    private static boolean present(String value){return value!=null&&!value.isBlank();}
    @Override public String toString(){return "VideoStorageProperties[configured="+configured()+",separateSigner="+separateSigner()+"]";}
}
