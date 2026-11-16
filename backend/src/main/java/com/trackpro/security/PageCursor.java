package com.trackpro.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.exception.BadRequestException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import org.springframework.stereotype.Component;

/** Ordering only, never authority: every page resolves current permissions independently. */
@Component
public class PageCursor {
    private final ObjectMapper mapper;
    public PageCursor(ObjectMapper mapper){this.mapper=mapper;}
    public record Anchor(int version,UUID id,Instant createdAt,Instant asOf,String context){}
    public String context(String value){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}}
    public String encode(Anchor value){try{return Base64.getUrlEncoder().withoutPadding().encodeToString(mapper.writeValueAsBytes(value));}catch(Exception failure){throw new IllegalStateException("Could not encode page cursor");}}
    public Anchor decode(String value,String context){
        try{
            if(value==null||value.length()>1024||!value.matches("[A-Za-z0-9_-]+"))throw new IllegalArgumentException();
            var tree=mapper.readTree(Base64.getUrlDecoder().decode(value));
            if(!tree.isObject()||tree.size()!=5||!tree.has("version")||!tree.has("id")||!tree.has("createdAt")||!tree.has("asOf")||!tree.has("context"))throw new IllegalArgumentException();
            var anchor=mapper.treeToValue(tree,Anchor.class);
            if(anchor.version()!=1||anchor.id()==null||anchor.createdAt()==null||anchor.asOf()==null||anchor.createdAt().isAfter(anchor.asOf())||!context.equals(anchor.context()))throw new IllegalArgumentException();
            return anchor;
        }catch(Exception invalid){throw new BadRequestException("Invalid page cursor");}
    }
}
