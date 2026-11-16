package com.trackpro.security;

import com.trackpro.config.TrackProSecurityProperties;
import com.trackpro.exception.*;
import com.trackpro.model.*;
import com.trackpro.repository.*;
import com.trackpro.service.AuthService;
import java.sql.Connection;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.orm.jpa.*;
import org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;

/** Real repositories, row locks and Spring transactions; a new in-memory database per test. */
class RefreshFamilyIntegrationTest {
    LocalContainerEntityManagerFactoryBean factory;
    Connection anchor;
    TransactionTemplate transaction;
    UserRepository users;RefreshTokenRepository tokens;AuthService auth;
    UUID userId;String password;
    org.springframework.jdbc.core.JdbcTemplate jdbc;
    final Instant now=Instant.now();

    @BeforeEach void setup()throws Exception {
        var ds=new DriverManagerDataSource("jdbc:h2:mem:refresh_"+UUID.randomUUID()+";MODE=PostgreSQL;LOCK_TIMEOUT=10000","sa","");
        anchor=ds.getConnection();
        jdbc=new org.springframework.jdbc.core.JdbcTemplate(ds);
        jdbc.execute("CREATE TABLE security_audit_events(id UUID PRIMARY KEY,event_type VARCHAR(80),actor_id UUID,subject_id UUID,occurred_at TIMESTAMP,details VARCHAR(200))");
        factory=new LocalContainerEntityManagerFactoryBean();factory.setDataSource(ds);
        factory.setManagedTypes(PersistenceManagedTypes.of(UserEntity.class.getName(),RoleEntity.class.getName(),OrganisationEntity.class.getName(),RefreshTokenEntity.class.getName()));
        factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        factory.setJpaPropertyMap(Map.of("hibernate.hbm2ddl.auto","create-only","hibernate.show_sql","false"));factory.afterPropertiesSet();
        var emf=factory.getObject();var manager=new JpaTransactionManager(emf);transaction=new TransactionTemplate(manager);
        var repositories=new JpaRepositoryFactory(SharedEntityManagerCreator.createSharedEntityManager(emf));
        users=repositories.getRepository(UserRepository.class);tokens=repositories.getRepository(RefreshTokenRepository.class);
        byte[] bytes=new byte[32];new java.security.SecureRandom().nextBytes(bytes);
        var props=new TrackProSecurityProperties("test",Base64.getEncoder().encodeToString(bytes),Duration.ofMinutes(15),Duration.ofDays(7));
        var jwt=new JwtService(props);ReflectionTestUtils.setField(jwt,"users",users);
        var encoder=new BCryptPasswordEncoder(10);
        var auditProxy=new ProxyFactory(new AuditTrail(jdbc));
        auditProxy.addAdvice(new TransactionInterceptor(manager,new AnnotationTransactionAttributeSource()));
        var proxy=new ProxyFactory(new AuthService(users,tokens,encoder,jwt,props,(AuditTrail)auditProxy.getProxy()));
        proxy.addAdvice(new TransactionInterceptor(manager,new AnnotationTransactionAttributeSource()));
        auth=(AuthService)proxy.getProxy();
        password=UUID.randomUUID().toString();
        userId=transaction.execute(status->{var user=new UserEntity();user.setEmail("user@example.test");user.setDisplayName("Test user");user.setPasswordHash(encoder.encode(password));return users.saveAndFlush(user).getId();});
    }
    @AfterEach void close()throws Exception {if(factory!=null)factory.destroy();if(anchor!=null)anchor.close();}
    String login(){return auth.login("user@example.test",password,now).refreshToken();}
    long active(UUID family){return transaction.execute(status->tokens.findAll().stream().filter(t->t.getFamilyId().equals(family)&&t.getRevokedAt()==null).count());}
    UUID family(String raw){return transaction.execute(status->tokens.findByTokenHash(TokenHasher.sha256Hex(raw)).orElseThrow().getFamilyId());}

    @Test void replayCommitsFamilyRevocationDespiteUnauthorizedException() {
        String original=login(),other=login();UUID family=family(original);
        String replacement=auth.refresh(original,now.plusSeconds(1)).refreshToken();
        assertTrue(!original.equals(replacement));assertEquals(family,family(replacement));
        assertThrows(RefreshTokenReuseException.class,()->auth.refresh(original,now.plusSeconds(2)));
        assertEquals(0,active(family));assertEquals(1,active(family(other)));
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM security_audit_events WHERE event_type='REFRESH_REUSED'",Integer.class));
        assertEquals(1L,transaction.execute(status->users.findById(userId).orElseThrow().getTokenVersion()).longValue());
        assertThrows(UnauthorizedException.class,()->auth.refresh(replacement,now.plusSeconds(3)));
    }
    @Test void logoutUsingRotatedAncestorRevokesItsReplacement() {
        String original=login();String replacement=auth.refresh(original,now.plusSeconds(1)).refreshToken();
        auth.logout(original,now.plusSeconds(2));assertEquals(0,active(family(original)));
        assertThrows(UnauthorizedException.class,()->auth.refresh(replacement,now.plusSeconds(3)));
    }
    @Test void expiredAndUnknownTokensCannotMintCredentials() {
        String original=login();assertThrows(UnauthorizedException.class,()->auth.refresh(original,now.plus(Duration.ofDays(8))));
        assertThrows(UnauthorizedException.class,()->auth.refresh(UUID.randomUUID().toString(),now));
        assertEquals(1L,transaction.execute(status->tokens.count()).longValue());
    }
    @Test void concurrentRefreshesHaveOneWinnerAndDetectTheReplay()throws Exception {
        String original=login();var start=new CountDownLatch(1);var executor=Executors.newFixedThreadPool(2);
        try {
            Callable<Boolean> attempt=()->{start.await();try{auth.refresh(original,now.plusSeconds(1));return true;}catch(UnauthorizedException rejected){return false;}};
            var first=executor.submit(attempt);var second=executor.submit(attempt);start.countDown();
            int successes=(first.get(20,TimeUnit.SECONDS)?1:0)+(second.get(20,TimeUnit.SECONDS)?1:0);
            assertEquals(1,successes);assertEquals(0,active(family(original)));
        }finally{executor.shutdownNow();}
    }

    @Test void personalAccountsDoNotShareDriverScopeThroughMissingOrganisation() {
        UUID other=transaction.execute(status->{var user=new UserEntity();user.setEmail("other@example.test");user.setDisplayName("Other");user.setPasswordHash("unused");return users.saveAndFlush(user).getId();});
        transaction.executeWithoutResult(status->{
            assertTrue(users.findAccessibleScorecardSubject(userId,userId,new UUID(0,0)).isPresent());
            assertTrue(users.findAccessibleScorecardSubject(other,userId,new UUID(0,0)).isEmpty());
        });
    }

    @Test void rejectedLoginAuditSurvivesTheAuthenticationRollback() {
        assertThrows(UnauthorizedException.class,()->auth.login("user@example.test",UUID.randomUUID().toString(),now));
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM security_audit_events WHERE event_type='LOGIN_FAILED'",Integer.class));
        assertEquals(0L,transaction.execute(status->tokens.count()).longValue());
    }
}
