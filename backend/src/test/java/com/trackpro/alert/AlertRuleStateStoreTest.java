package com.trackpro.alert;
import com.trackpro.alert.service.AlertRuleStateStore;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.*;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;

class AlertRuleStateStoreTest {
    final DriverManagerDataSource ds=new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=PostgreSQL;DB_CLOSE_DELAY=-1","sa","");
    final JdbcTemplate jdbc=new JdbcTemplate(ds);final DataSourceTransactionManager manager=new DataSourceTransactionManager(ds);final TransactionTemplate tx=new TransactionTemplate(manager);
    final AlertRuleStateStore store=new AlertRuleStateStore(new NamedParameterJdbcTemplate(jdbc));
    final String key="vehicle:"+UUID.randomUUID()+":idleSince";
    AlertRuleStateStoreTest(){jdbc.execute("CREATE TABLE alert_rule_state(state_key VARCHAR(200) PRIMARY KEY,device_id UUID,payload TEXT,expires_at TIMESTAMP)");}
    @Test void ruleStateAndItsRollbackShareTheCallingTransaction(){
        tx.executeWithoutResult(status->store.put(key,"committed",Duration.ofHours(1)));
        tx.executeWithoutResult(status->{store.put(key,"not committed",Duration.ofHours(1));assertEquals("not committed",store.get(key));status.setRollbackOnly();});
        assertEquals("committed",tx.execute(status->store.get(key)));
    }
    @Test void nestedTransactionsCannotReuseUncommittedOuterState(){
        tx.executeWithoutResult(status->store.put(key,"original",Duration.ofHours(1)));
        var nested=new TransactionTemplate(manager);nested.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        tx.executeWithoutResult(status->{store.put(key,"outer",Duration.ofHours(1));assertEquals("original",nested.execute(inner->store.get(key)));assertEquals("outer",store.get(key));status.setRollbackOnly();});
        assertEquals("original",tx.execute(status->store.get(key)));
    }
}
