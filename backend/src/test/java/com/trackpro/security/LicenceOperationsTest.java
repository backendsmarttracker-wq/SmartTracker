package com.trackpro.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.licensing.LicenceOperations;
import com.trackpro.model.*;
import com.trackpro.repository.UserRepository;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class LicenceOperationsTest {
    final UUID actor=UUID.randomUUID(),account=UUID.randomUUID();final AccountScopeResolver scopes=mock(AccountScopeResolver.class);final UserRepository users=mock(UserRepository.class);
    JdbcTemplate jdbc;TransactionTemplate tx;LicenceOperations operations;UserEntity user;
    @BeforeEach void setup(){
        var data=new DriverManagerDataSource("jdbc:h2:mem:licence_ops_"+UUID.randomUUID()+";MODE=PostgreSQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000","sa","");
        jdbc=new JdbcTemplate(data);tx=new TransactionTemplate(new DataSourceTransactionManager(data));
        jdbc.execute("CREATE TABLE licence_operations(id UUID PRIMARY KEY,actor_id UUID,request_key UUID,fingerprint VARCHAR(64),response_json TEXT,created_at TIMESTAMP,UNIQUE(actor_id,request_key))");
        jdbc.execute("CREATE TABLE effects(id UUID PRIMARY KEY)");
        user=new UserEntity();user.setId(actor);user.setEnabled(true);var role=new RoleEntity();role.setName(RoleName.TENANT_ADMIN);user.getRoles().add(role);when(users.findById(actor)).thenReturn(Optional.of(user));
        when(scopes.resolve(PlatformCapability.LICENCE_DISTRIBUTE)).thenReturn(new AccountScopeResolver.Scope(actor,account,false,false,Set.of(account)));
        operations=new LicenceOperations(jdbc,new ObjectMapper().findAndRegisterModules(),scopes,users);
    }
    Map<String,UUID> effect(){var id=UUID.randomUUID();jdbc.update("INSERT INTO effects VALUES(?)",id);return Map.of("id",id);}
    @Test void retryReturnsTheOriginalResultWithoutRepeatingTheMutation(){
        UUID key=UUID.randomUUID();var first=tx.execute(status->operations.execute(key,"issue",Map.of("quantity",3),this::effect));
        var retry=tx.execute(status->operations.execute(key,"issue",Map.of("quantity",3),()->{fail("Mutation must not repeat");return null;}));
        assertEquals(first,retry);assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM effects",Integer.class));
    }
    @Test void changedRequestOrOperationCannotReuseAKey(){
        UUID key=UUID.randomUUID();tx.execute(status->operations.execute(key,"issue",Map.of("quantity",3),this::effect));
        var changed=assertThrows(ResponseStatusException.class,()->tx.execute(status->operations.execute(key,"issue",Map.of("quantity",4),this::effect)));assertEquals(409,changed.getStatusCode().value());
        assertThrows(ResponseStatusException.class,()->tx.execute(status->operations.execute(key,"renew",Map.of("quantity",3),this::effect)));assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM effects",Integer.class));
    }
    @Test void failedMutationRollsBackReceiptAndEffectsSoTheSameKeyCanRetry(){
        UUID key=UUID.randomUUID();assertThrows(IllegalStateException.class,()->tx.execute(status->operations.execute(key,"issue",Map.of(),()->{effect();throw new IllegalStateException("Fixture failure");})));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM effects",Integer.class));assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM licence_operations",Integer.class));
        assertNotNull(tx.execute(status->operations.execute(key,"issue",Map.of(),this::effect)));
    }
    @Test void lostAuthorityCannotRetrieveAnEarlierResponse(){
        UUID key=UUID.randomUUID();tx.execute(status->operations.execute(key,"issue",Map.of(),this::effect));
        user.setTokenVersion(user.getTokenVersion()+1);assertThrows(ResponseStatusException.class,()->tx.execute(status->operations.execute(key,"issue",Map.of(),this::effect)));
        when(scopes.resolve(PlatformCapability.LICENCE_DISTRIBUTE)).thenReturn(new AccountScopeResolver.Scope(actor,account,false,false,Set.of()));
        assertThrows(AccessDeniedException.class,()->tx.execute(status->operations.execute(key,"issue",Map.of(),this::effect)));assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM effects",Integer.class));
    }
    @Test void sameKeyBelongsToOneActorOnly(){
        UUID key=UUID.randomUUID();tx.execute(status->operations.execute(key,"issue",Map.of(),this::effect));
        UUID second=UUID.randomUUID();var other=new UserEntity();other.setId(second);other.setEnabled(true);other.getRoles().addAll(user.getRoles());when(users.findById(second)).thenReturn(Optional.of(other));
        when(scopes.resolve(PlatformCapability.LICENCE_DISTRIBUTE)).thenReturn(new AccountScopeResolver.Scope(second,account,false,false,Set.of(account)));
        tx.execute(status->operations.execute(key,"issue",Map.of(),this::effect));assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM effects",Integer.class));
    }
    @Test void simultaneousRetriesCommitOnlyOneEffect()throws Exception{
        UUID key=UUID.randomUUID();var executor=Executors.newFixedThreadPool(2);var count=new AtomicInteger();
        Callable<String> attempt=()->tx.execute(status->operations.execute(key,"renew",Map.of("device",UUID.nameUUIDFromBytes(new byte[]{1}).toString()),()->{count.incrementAndGet();try{Thread.sleep(50);}catch(InterruptedException failure){Thread.currentThread().interrupt();throw new IllegalStateException("Interrupted");}return effect();})).toString();
        try{var responses=executor.invokeAll(List.of(attempt,attempt));assertEquals(responses.get(0).get(),responses.get(1).get());assertEquals(1,count.get());assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM effects",Integer.class));}finally{executor.shutdownNow();}
    }
}
