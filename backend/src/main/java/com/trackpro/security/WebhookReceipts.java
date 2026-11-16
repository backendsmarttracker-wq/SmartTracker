package com.trackpro.security;

import com.trackpro.exception.BadRequestException;
import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Receipt insertion and handler database writes share one transaction, so failed deliveries can retry. */
@Service
public class WebhookReceipts {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    public WebhookReceipts(JdbcTemplate jdbc,PlatformTransactionManager manager){
        this.jdbc=jdbc;transaction=new TransactionTemplate(manager);transaction.setTimeout(20);
        transaction.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }
    public <T>T once(String provider,String id,String hash,Supplier<T> action,Supplier<T> duplicate){
        if(!Set.of("resend","termii","africastalking").contains(provider)||id==null||!id.matches("[A-Za-z0-9_.:-]{1,200}")||!hash.matches("[a-f0-9]{64}"))
            throw new BadRequestException("Invalid webhook event identifier");
        return transaction.execute(status->{
            int inserted=jdbc.update("INSERT INTO webhook_receipts(provider,event_id,payload_hash,received_at) VALUES(?,?,?,?) ON CONFLICT DO NOTHING",provider,id,hash,java.sql.Timestamp.from(Instant.now()));
            if(inserted==0){
                String previous=jdbc.queryForObject("SELECT payload_hash FROM webhook_receipts WHERE provider=? AND event_id=?",String.class,provider,id);
                if(!hash.equals(previous))throw new BadRequestException("Webhook identifier reused with different content");
                return duplicate.get();
            }
            return action.get();
        });
    }
}
