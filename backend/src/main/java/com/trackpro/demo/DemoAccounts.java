package com.trackpro.demo;

import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Answers whether a user belongs to a view-only demo account, and which one. */
@Component
public class DemoAccounts {
    private final JdbcTemplate jdbc;
    public DemoAccounts(JdbcTemplate jdbc){this.jdbc=jdbc;}

    /** The demo account the user belongs to, or empty for every non-demo user. */
    public Optional<UUID> accountOf(UUID userId){
        if(userId==null)return Optional.empty();
        return jdbc.queryForList("SELECT o.id FROM users u JOIN organisations o ON o.id=u.organisation_id WHERE u.id=? AND o.demo=true",UUID.class,userId).stream().findFirst();
    }
    public boolean isDemoUser(UUID userId){return accountOf(userId).isPresent();}
}
