package com.trackpro.service;

import com.trackpro.exception.BadRequestException;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.*;
import static org.junit.jupiter.api.Assertions.*;

class DeviceCommandLedgerTest {
    final DriverManagerDataSource source=new DriverManagerDataSource("jdbc:h2:mem:commands_"+UUID.randomUUID()+";MODE=PostgreSQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=5000","sa","");
    final JdbcTemplate jdbc=new JdbcTemplate(source);
    final DeviceCommandLedger ledger=new DeviceCommandLedger(new NamedParameterJdbcTemplate(jdbc),new DataSourceTransactionManager(source));
    final UUID key=UUID.randomUUID(),actor=UUID.randomUUID(),device=UUID.randomUUID();
    DeviceCommandLedgerTest(){jdbc.execute("CREATE TABLE device_command_attempts(id UUID PRIMARY KEY,actor_id UUID,device_id UUID,action VARCHAR(20),status VARCHAR(20),message_id VARCHAR(160),created_at TIMESTAMP,updated_at TIMESTAMP)");}
    @Test void intentIsCommittedBeforeSubmissionAndRepeatedKeyCannotClaimAgain(){
        assertTrue(ledger.begin(key,actor,device,"IMMOBILISE").created());
        assertFalse(ledger.begin(key,actor,device,"IMMOBILISE").created());
        ledger.finish(key,"PENDING","fixture-provider-id");
        var replay=ledger.begin(key,actor,device,"IMMOBILISE");assertFalse(replay.created());assertEquals("PENDING",replay.status());assertEquals("fixture-provider-id",replay.messageId());
    }
    @Test void keyCannotBeReusedAcrossActorsObjectsOrActions(){
        ledger.begin(key,actor,device,"IMMOBILISE");
        assertThrows(BadRequestException.class,()->ledger.begin(key,UUID.randomUUID(),device,"IMMOBILISE"));
        assertThrows(BadRequestException.class,()->ledger.begin(key,actor,UUID.randomUUID(),"IMMOBILISE"));
        assertThrows(BadRequestException.class,()->ledger.begin(key,actor,device,"MOBILISE"));
    }
    @Test void simultaneousDuplicateRequestsHaveOnlyOneSubmissionClaim()throws Exception{
        var executor=Executors.newFixedThreadPool(2);var gate=new CountDownLatch(1);
        Callable<DeviceCommandLedger.Claim> action=()->{gate.await();return ledger.begin(key,actor,device,"MOBILISE");};
        try{var first=executor.submit(action);var second=executor.submit(action);gate.countDown();
            assertNotEquals(first.get(10,TimeUnit.SECONDS).created(),second.get(10,TimeUnit.SECONDS).created());
            assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM device_command_attempts",Integer.class));
        }finally{executor.shutdownNow();}
    }
    @Test void ambiguousResultIsRetainedAndNeverBecomesANewDispatchClaim(){
        ledger.begin(key,actor,device,"MOBILISE");ledger.finish(key,"UNCONFIRMED",null);
        var replay=ledger.begin(key,actor,device,"MOBILISE");assertFalse(replay.created());assertEquals("UNCONFIRMED",replay.status());
    }
    @Test void staleSubmittingClaimsBecomeUnconfirmedOnceAndAreNeverReplayed(){
        var fresh=UUID.randomUUID();
        ledger.begin(key,actor,device,"IMMOBILISE");ledger.begin(fresh,actor,device,"MOBILISE");
        jdbc.update("UPDATE device_command_attempts SET updated_at=? WHERE id=?",java.sql.Timestamp.from(java.time.Instant.now().minusSeconds(3600)),key);
        var cutoff=java.time.Instant.now().minusSeconds(600);
        assertEquals(1,ledger.recoverStale(cutoff,50));assertEquals(0,ledger.recoverStale(cutoff,50));
        assertEquals("UNCONFIRMED",ledger.begin(key,actor,device,"IMMOBILISE").status());
        assertEquals("SUBMITTING",ledger.begin(fresh,actor,device,"MOBILISE").status());
        assertFalse(ledger.finish(key,"DELIVERED","late-provider-id"),"A late outcome cannot overwrite a recovered attempt");
        assertEquals("UNCONFIRMED",ledger.existing(key,actor,device,"IMMOBILISE").status());
    }
    @Test void concurrentSweepersRecoverEachStaleClaimExactlyOnce()throws Exception{
        for(int i=0;i<20;i++){var id=UUID.randomUUID();ledger.begin(id,actor,device,"MOBILISE");}
        jdbc.update("UPDATE device_command_attempts SET updated_at=?",java.sql.Timestamp.from(java.time.Instant.now().minusSeconds(3600)));
        var executor=Executors.newFixedThreadPool(3);var gate=new CountDownLatch(1);var cutoff=java.time.Instant.now().minusSeconds(600);
        try{var futures=new ArrayList<Future<Integer>>();for(int i=0;i<3;i++)futures.add(executor.submit(()->{gate.await();return ledger.recoverStale(cutoff,100);}));gate.countDown();
            int total=0;for(var f:futures)total+=f.get(20,TimeUnit.SECONDS);assertEquals(20,total);
            assertEquals(20,jdbc.queryForObject("SELECT count(*) FROM device_command_attempts WHERE status='UNCONFIRMED'",Integer.class));
        }finally{executor.shutdownNow();}
    }
    @Test void cameraRelayActionsShareTheLedger(){
        assertTrue(ledger.begin(key,actor,device,"CAMERA_RELAY_112").created());
        assertThrows(BadRequestException.class,()->ledger.begin(key,actor,device,"CAMERA_RELAY_113"));
        assertThrows(BadRequestException.class,()->ledger.begin(UUID.randomUUID(),actor,device,"CAMERA_RELAY_1"));
    }
}
