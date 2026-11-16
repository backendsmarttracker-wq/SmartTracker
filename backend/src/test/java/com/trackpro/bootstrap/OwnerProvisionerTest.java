package com.trackpro.bootstrap;

import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import static org.junit.jupiter.api.Assertions.*;

class OwnerProvisionerTest {
    JdbcTemplate jdbc;OwnerProvisioner service;
    @BeforeEach void setup(){
        var ds=new DriverManagerDataSource("jdbc:h2:mem:owner_"+UUID.randomUUID()+";DB_CLOSE_DELAY=-1","sa","");jdbc=new JdbcTemplate(ds);
        jdbc.execute("CREATE TABLE roles(id UUID PRIMARY KEY,name VARCHAR(32) UNIQUE)");
        jdbc.execute("CREATE TABLE users(id UUID PRIMARY KEY,email VARCHAR(320) UNIQUE,password_hash VARCHAR(100),display_name VARCHAR(120),enabled BOOLEAN,created_at TIMESTAMP)");
        jdbc.execute("CREATE TABLE user_roles(user_id UUID,role_id UUID,PRIMARY KEY(user_id,role_id))");
        jdbc.execute("CREATE TABLE security_audit_events(id UUID,event_type VARCHAR(80),actor_id UUID,subject_id UUID,occurred_at TIMESTAMP,details VARCHAR(200))");
        jdbc.update("INSERT INTO roles VALUES(?,?)",UUID.randomUUID(),"SUPER_ADMIN");
        service=new OwnerProvisioner(jdbc,new TransactionTemplate(new DataSourceTransactionManager(ds)),new BCryptPasswordEncoder(10));
    }
    char[] password(){return UUID.randomUUID().toString().toCharArray();}
    @Test void acceptsFifteenCharactersAndRejectsFourteen(){
        char[] tooShort=UUID.randomUUID().toString().substring(0,14).toCharArray();
        assertThrows(IllegalArgumentException.class,()->service.create("owner@example.test",()->tooShort));
        assertTrue(new String(tooShort).chars().allMatch(c->c==0));
        assertNotNull(service.create("owner@example.test",()->UUID.randomUUID().toString().substring(0,15).toCharArray()));
    }
    @Test void createsOneAuditedOwnerAndWipesInput(){char[] input=password();assertNotNull(service.create("owner@example.test",()->input));assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM users",Integer.class));assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM security_audit_events",Integer.class));assertTrue(new String(input).chars().allMatch(c->c==0));}
    @Test void repeatRefusesBeforeReadingPassword(){service.create("owner@example.test",this::password);assertThrows(IllegalStateException.class,()->service.create("other@example.test",()->{fail("Password must not be read after owner exists");return null;}));assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM users",Integer.class));}
    @Test void invalidPasswordLeavesNoOwnerOrAudit(){assertThrows(IllegalArgumentException.class,()->service.create("owner@example.test",()->new char[]{'x'}));assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM users",Integer.class));assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM security_audit_events",Integer.class));}
    @Test void existingEmailIsNeverPromoted(){jdbc.update("INSERT INTO users(id,email) VALUES(?,?)",UUID.randomUUID(),"owner@example.test");assertThrows(IllegalStateException.class,()->service.create("owner@example.test",this::password));assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM user_roles",Integer.class));}
    @Test void simultaneousRequestsCreateExactlyOneOwner()throws Exception{
        var executor=Executors.newFixedThreadPool(2);try{
            var futures=executor.invokeAll(List.<Callable<Boolean>>of(()->attempt("one@example.test"),()->attempt("two@example.test")));
            int success=0;for(var future:futures)if(future.get())success++;assertEquals(1,success);assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM security_audit_events",Integer.class));
        }finally{executor.shutdownNow();}
    }
    boolean attempt(String email){try{service.create(email,this::password);return true;}catch(IllegalStateException rejected){return false;}}
}
