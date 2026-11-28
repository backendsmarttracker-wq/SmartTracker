package com.trackpro.video;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

/** Short-lived, viewer-bound media grants. Process restart revokes all previously issued grants. */
@Component
final class VideoLiveTokens {
    private final byte[] secret=new byte[32];
    VideoLiveTokens(){new SecureRandom().nextBytes(secret);}
    String issue(UUID viewer,UUID actor,long now){long expires=now+300;return expires+"."+sign(viewer,actor,expires);}
    boolean valid(String value,UUID viewer,UUID actor,long now){
        if(value==null||value.length()>100)return false;String[] parts=value.split("\\.");if(parts.length!=2)return false;
        try{long expires=Long.parseLong(parts[0]);return expires>now&&expires<=now+300&&MessageDigest.isEqual(sign(viewer,actor,expires).getBytes(StandardCharsets.US_ASCII),parts[1].getBytes(StandardCharsets.US_ASCII));}catch(NumberFormatException invalid){return false;}
    }
    private String sign(UUID viewer,UUID actor,long expires){try{var mac=Mac.getInstance("HmacSHA256");mac.init(new SecretKeySpec(secret,"HmacSHA256"));return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal((viewer+":"+actor+":"+expires).getBytes(StandardCharsets.US_ASCII)));}catch(GeneralSecurityException impossible){throw new IllegalStateException(impossible);}}
}
