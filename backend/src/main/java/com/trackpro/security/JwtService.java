package com.trackpro.security;

import com.trackpro.config.TrackProSecurityProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.LocatorAdapter;
import io.jsonwebtoken.ProtectedHeader;
import java.security.Key;
import java.util.Map;
import java.util.HashMap;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.springframework.stereotype.Service;

@Service
public class JwtService {
    private final TrackProSecurityProperties props;
    private final SecretKey key;
    private final String keyId;
    private final Map<String,SecretKey> verificationKeys;
    @org.springframework.beans.factory.annotation.Autowired
    private com.trackpro.repository.UserRepository users;

    public JwtService(TrackProSecurityProperties props) {
        this.props = props;
        this.key = SigningKeys.decode(props.secret(),"TRACKPRO_JWT_SECRET");
        this.keyId = props.keyId();
        if(keyId==null||!keyId.matches("[A-Za-z0-9_-]{1,64}"))throw new IllegalStateException("TRACKPRO_JWT_KEY_ID is required");
        var keys=new HashMap<String,SecretKey>();keys.put(keyId,key);
        if(props.previousKeys()!=null)props.previousKeys().forEach((id,value)->{
            if(id.equals(keyId)||!id.matches("[A-Za-z0-9_-]{1,64}"))throw new IllegalStateException("Previous JWT key IDs must be distinct valid identifiers");
            keys.put(id,SigningKeys.decode(value,"previous JWT verification key"));
        });
        this.verificationKeys=Map.copyOf(keys);
    }

    public String createAccessToken(TrackProUserPrincipal principal, Instant now) {
        Instant exp = now.plus(props.accessTokenTtl());
        return Jwts.builder()
                .header().keyId(keyId).and()
                .setIssuer(props.issuer())
                .setSubject(principal.userId().toString())
                .setIssuedAt(Date.from(now))
                .setExpiration(Date.from(exp))
                .claim("email", principal.email())
                .claim("roles", principal.roles())
                .claim("version",users==null?0:users.findById(principal.userId()).map(com.trackpro.model.UserEntity::getTokenVersion).orElse(0L))
                .signWith(key, Jwts.SIG.HS256)
                .compact();
    }

    public Instant accessTokenExpiresAt(Instant now) {
        return now.plus(props.accessTokenTtl());
    }

    public Claims parseAndValidate(String token) {
        Claims claims=parse(token);
        if(claims.get("purpose")!=null)throw new io.jsonwebtoken.JwtException("This token is not an API access token");
        return claims;
    }

    public String createSocketTicket(UUID userId,long version,Instant now) {
        return Jwts.builder().header().keyId(keyId).and().setIssuer(props.issuer()).setSubject(userId.toString())
                .setIssuedAt(Date.from(now)).setExpiration(Date.from(now.plusSeconds(60)))
                .claim("purpose","realtime").claim("version",version).signWith(key,Jwts.SIG.HS256).compact();
    }

    public Claims parseSocketTicket(String token) {
        Claims claims=parse(token);
        if(!"realtime".equals(claims.get("purpose",String.class)))throw new io.jsonwebtoken.JwtException("A realtime ticket is required");
        return claims;
    }

    private Claims parse(String token) {
        return Jwts.parser()
                .requireIssuer(props.issuer())
                .keyLocator(new LocatorAdapter<Key>() {
                    @Override public Key locate(ProtectedHeader header) {
                        if(!"HS256".equals(header.getAlgorithm()))throw new io.jsonwebtoken.JwtException("Unsupported token algorithm");
                        if(header.getKeyId()==null)throw new io.jsonwebtoken.JwtException("A token key ID is required");
                        SecretKey selected=verificationKeys.get(header.getKeyId());
                        if(selected==null)throw new io.jsonwebtoken.JwtException("Unknown token key ID");
                        return selected;
                    }
                })
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    public UUID subjectAsUserId(Claims claims) {
        return UUID.fromString(claims.getSubject());
    }

    @SuppressWarnings("unchecked")
    public List<String> roles(Claims claims) {
        Object raw = claims.get("roles");
        if (raw instanceof List<?> list) {
            return list.stream().map(String::valueOf).toList();
        }
        return List.of();
    }

}
