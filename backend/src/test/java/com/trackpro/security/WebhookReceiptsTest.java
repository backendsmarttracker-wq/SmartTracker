package com.trackpro.security;

import com.trackpro.exception.BadRequestException;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import static org.junit.jupiter.api.Assertions.*;

class WebhookReceiptsTest {
    JdbcTemplate jdbc;WebhookReceipts receipts;
    final String hash=TokenHasher.sha256Hex("test-event");
    @BeforeEach void setup(){
        var ds=new DriverManagerDataSource("jdbc:h2:mem:webhook_"+UUID.randomUUID()+";MODE=PostgreSQL;DB_CLOSE_DELAY=-1","sa","");jdbc=new JdbcTemplate(ds);
        jdbc.execute("CREATE TABLE webhook_receipts(provider VARCHAR(32),event_id VARCHAR(200),payload_hash VARCHAR(64),received_at TIMESTAMP,PRIMARY KEY(provider,event_id))");
        jdbc.execute("CREATE TABLE effects(id UUID PRIMARY KEY)");receipts=new WebhookReceipts(jdbc,new DataSourceTransactionManager(ds));
    }
    @Test void successfulReplayIsAcknowledgedWithoutRepeatedEffect(){
        var calls=new AtomicInteger();assertEquals("new",receipts.once("resend","event",hash,()->{calls.incrementAndGet();return "new";},()->"duplicate"));
        assertEquals("duplicate",receipts.once("resend","event",hash,()->{calls.incrementAndGet();return "new";},()->"duplicate"));assertEquals(1,calls.get());
    }
    @Test void failureRollsBackReceiptAndHandlerWritesSoRetryCanSucceed(){
        assertThrows(IllegalStateException.class,()->receipts.once("resend","event",hash,()->{jdbc.update("INSERT INTO effects VALUES(?)",UUID.randomUUID());throw new IllegalStateException("Simulated failure");},()->false));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM webhook_receipts",Integer.class));assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM effects",Integer.class));
        assertTrue(receipts.once("resend","event",hash,()->true,()->false));
    }
    @Test void reusedIdWithChangedContentIsRejected(){receipts.once("termii","event",hash,()->true,()->false);assertThrows(BadRequestException.class,()->receipts.once("termii","event",TokenHasher.sha256Hex("changed"),()->true,()->false));}
    @Test void simultaneousDuplicateDeliveriesPerformOneEffect()throws Exception{
        var executor=Executors.newFixedThreadPool(2);var ready=new CountDownLatch(1);var calls=new AtomicInteger();
        Callable<Boolean> delivery=()->{ready.await();return receipts.once("resend","event",hash,()->{calls.incrementAndGet();return true;},()->false);};
        try{var first=executor.submit(delivery);var second=executor.submit(delivery);ready.countDown();assertNotEquals(first.get(15,TimeUnit.SECONDS),second.get(15,TimeUnit.SECONDS));assertEquals(1,calls.get());}finally{executor.shutdownNow();}
    }
}
