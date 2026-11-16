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
}
