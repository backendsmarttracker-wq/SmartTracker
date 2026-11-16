package com.trackpro.bootstrap;

import java.util.*;
import java.util.function.Supplier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.support.TransactionTemplate;

/** One-time operator command; the owner role row serializes simultaneous attempts. */
public final class OwnerProvisioner {
    private final JdbcTemplate jdbc;private final TransactionTemplate transaction;private final PasswordEncoder encoder;
    public OwnerProvisioner(JdbcTemplate jdbc,TransactionTemplate transaction,PasswordEncoder encoder){this.jdbc=jdbc;this.transaction=transaction;this.encoder=encoder;}
    public UUID create(String email,Supplier<char[]> passwordInput){
        if(email==null||email.length()>320||!email.matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+"))throw new IllegalArgumentException("A valid --email is required");
        return transaction.execute(status->{
            // FOR UPDATE on the existing role is supported by PostgreSQL and isolated H2 tests.
            var ownerRoles=jdbc.queryForList("SELECT id FROM roles WHERE name='SUPER_ADMIN' FOR UPDATE",UUID.class);
            if(ownerRoles.size()!=1)throw new IllegalStateException("Owner role must be initialized by the schema bootstrap");
            Integer owners=jdbc.queryForObject("SELECT count(*) FROM user_roles ur JOIN roles r ON r.id=ur.role_id WHERE r.name='SUPER_ADMIN'",Integer.class);
            if(owners!=null&&owners>0)throw new IllegalStateException("An owner already exists; no account was changed");
            if(jdbc.queryForObject("SELECT count(*) FROM users WHERE lower(email)=lower(?)",Integer.class,email)>0)
                throw new IllegalStateException("Email already belongs to an account; automatic promotion is refused");
            char[] password=passwordInput.get();
            try{
                if(password==null||Character.codePointCount(password,0,password.length)<15||java.nio.charset.StandardCharsets.UTF_8.encode(java.nio.CharBuffer.wrap(password)).remaining()>72)
                    throw new IllegalArgumentException("Owner password must have at least 15 characters and at most 72 UTF-8 bytes");
                UUID user=UUID.randomUUID();String hash=encoder.encode(java.nio.CharBuffer.wrap(password));
                jdbc.update("INSERT INTO users(id,email,password_hash,display_name,enabled,created_at) VALUES(?,?,?,?,true,CURRENT_TIMESTAMP)",user,email.toLowerCase(Locale.ROOT),hash,"Platform owner");
                jdbc.update("INSERT INTO user_roles(user_id,role_id) VALUES(?,?)",user,ownerRoles.get(0));
                jdbc.update("INSERT INTO security_audit_events(id,event_type,actor_id,subject_id,occurred_at,details) VALUES(?,?,?,?,CURRENT_TIMESTAMP,?)",UUID.randomUUID(),"OWNER_CREATED",user,user,"{\"source\":\"create-owner\"}");
                return user;
            } finally {if(password!=null)Arrays.fill(password,'\0');}
        });
    }
}
