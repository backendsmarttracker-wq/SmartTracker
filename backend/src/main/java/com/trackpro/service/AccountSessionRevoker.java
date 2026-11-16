package com.trackpro.service;
import com.trackpro.security.AccountTree;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
@Service
public class AccountSessionRevoker {
    private final NamedParameterJdbcTemplate jdbc;private final AccountTree tree;
    public AccountSessionRevoker(NamedParameterJdbcTemplate jdbc,AccountTree tree){this.jdbc=jdbc;this.tree=tree;}
    @Transactional(propagation=Propagation.MANDATORY)
    public void revoke(UUID account){
        var ids=tree.subtree(account);if(ids.isEmpty())return;
        var parameters=new org.springframework.jdbc.core.namedparam.MapSqlParameterSource("ids",ids).addValue("now",Timestamp.from(Instant.now()));
        jdbc.update("UPDATE users SET token_version=token_version+1,access_version=access_version+1 WHERE organisation_id IN (:ids)",parameters);
        jdbc.update("UPDATE refresh_tokens SET revoked_at=:now WHERE revoked_at IS NULL AND user_id IN (SELECT id FROM users WHERE organisation_id IN (:ids))",parameters);
    }
}
