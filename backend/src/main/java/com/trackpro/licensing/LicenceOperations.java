package com.trackpro.licensing;

import com.fasterxml.jackson.databind.*;
import com.trackpro.exception.*;
import com.trackpro.repository.UserRepository;
import com.trackpro.security.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Receipt, inventory mutation and audit commit together. Authority is resolved on every retry. */
@Service
public class LicenceOperations {
    private final JdbcTemplate jdbc;private final ObjectMapper mapper;private final AccountScopeResolver scopes;private final UserRepository users;
    public LicenceOperations(JdbcTemplate jdbc,ObjectMapper mapper,AccountScopeResolver scopes,UserRepository users){this.jdbc=jdbc;this.mapper=mapper;this.scopes=scopes;this.users=users;}
    @Transactional(timeout=20)
    public JsonNode execute(UUID key,String operation,Object body,Supplier<?> action){
        if(key==null||operation==null||!operation.matches("[a-z0-9:-]{1,100}"))throw new BadRequestException("A valid Idempotency-Key is required");
        var scope=scopes.resolve(PlatformCapability.LICENCE_DISTRIBUTE);
        if(!scope.global()&&scope.accountIds().isEmpty())throw new AccessDeniedException("Licence management is unavailable");
        var actor=users.findById(scope.userId()).orElseThrow(()->new UnauthorizedException("Account unavailable"));
        if(!actor.isEnabled())throw new UnauthorizedException("Account unavailable");
        String fingerprint;
        try{
            var roles=actor.getRoles().stream().map(role->role.getName().name()).sorted().toList();
            String context=mapper.writeValueAsString(List.of(scope.userId().toString(),scope.global(),new TreeSet<>(scope.accountIds()),roles,actor.getTokenVersion(),operation,body));
            fingerprint=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(context.getBytes(StandardCharsets.UTF_8)));
        }catch(Exception invalid){throw new IllegalStateException("Could not encode licence request metadata");}
        int inserted=jdbc.update("INSERT INTO licence_operations(id,actor_id,request_key,fingerprint,created_at) VALUES(?,?,?,?,?) ON CONFLICT DO NOTHING",UUID.randomUUID(),scope.userId(),key,fingerprint,LicenceTime.bind(Instant.now()));
        if(inserted==0){
            var previous=jdbc.queryForMap("SELECT fingerprint,response_json FROM licence_operations WHERE actor_id=? AND request_key=?",scope.userId(),key);
            if(!fingerprint.equals(previous.get("fingerprint")))throw new ResponseStatusException(HttpStatus.CONFLICT,"Idempotency-Key was already used with different request content or permissions");
            if(previous.get("response_json")==null)throw new ResponseStatusException(HttpStatus.CONFLICT,"This operation has not completed; retry with the same key");
            try{return mapper.readTree(String.valueOf(previous.get("response_json")));}catch(Exception invalid){throw new IllegalStateException("Stored operation response could not be read");}
        }
        Object result=action.get();
        JsonNode response=mapper.valueToTree(result);
        jdbc.update("UPDATE licence_operations SET response_json=? WHERE actor_id=? AND request_key=?",response.toString(),scope.userId(),key);
        return response;
    }
}
