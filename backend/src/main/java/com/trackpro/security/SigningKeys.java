package com.trackpro.security;

import java.util.Base64;
import java.util.HashSet;
import javax.crypto.SecretKey;
import io.jsonwebtoken.security.Keys;

/** Validates key material without including it in any error or diagnostic. */
public final class SigningKeys {
    private SigningKeys() {}
    public static SecretKey decode(String value,String variable) {
        if(value==null||value.isBlank()||value.contains("${"))throw invalid(variable);
        String lower=value.toLowerCase(java.util.Locale.ROOT);
        if(lower.matches(".*(change.me|example|sample|preview|test.only|placeholder|set.in.server).*"))throw invalid(variable);
        final byte[] bytes;
        try { bytes=Base64.getDecoder().decode(value); }
        catch(IllegalArgumentException malformed) { throw invalid(variable); }
        var distinct=new HashSet<Byte>();for(byte b:bytes)distinct.add(b);
        if(bytes.length<32||distinct.size()<16)throw invalid(variable);
        return Keys.hmacShaKeyFor(bytes);
    }
    private static IllegalStateException invalid(String variable) {
        return new IllegalStateException(variable+" must be fresh Base64-encoded random key material of at least 32 bytes");
    }
}
