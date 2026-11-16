package com.trackpro.service;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;

class CommittedEffectsTest {
    final TransactionTemplate tx=new TransactionTemplate(new DataSourceTransactionManager(new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID(),"sa","")));
    @Test void effectsRunAfterCommitAndAreDiscardedOnRollback(){
        var calls=new AtomicInteger();tx.executeWithoutResult(status->{CommittedEffects.run(calls::incrementAndGet);assertEquals(0,calls.get());});assertEquals(1,calls.get());
        tx.executeWithoutResult(status->{CommittedEffects.run(calls::incrementAndGet);status.setRollbackOnly();});assertEquals(1,calls.get());
    }
    @Test void unavailableLiveNotificationCannotTurnACommittedWriteIntoAnIngestFailure(){
        assertDoesNotThrow(()->tx.executeWithoutResult(status->CommittedEffects.run(()->{throw new IllegalStateException("fixture unavailable");})));
    }
}
