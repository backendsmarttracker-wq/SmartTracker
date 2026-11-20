package com.trackpro.demo;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * Caps assistant calls per demo account per UTC day, so a public demo cannot run up provider costs.
 * Counted in memory on the single API node; a restart starts the day's count again.
 */
@Component
public class DemoAiBudget {
    private final DemoAccounts demo;private final int dailyCap;
    private final Map<String,AtomicInteger> calls=new ConcurrentHashMap<>();
    public DemoAiBudget(DemoAccounts demo,@Value("${trackpro.demo.ai-daily-cap:20}") int dailyCap){
        if(dailyCap<0)throw new IllegalStateException("trackpro.demo.ai-daily-cap must not be negative");
        this.demo=demo;this.dailyCap=dailyCap;
    }
    /** Consumes one assistant call for a demo user; non-demo users are never counted. */
    public void consume(UUID userId){
        var account=demo.accountOf(userId);
        if(account.isEmpty())return;
        String today=LocalDate.now(ZoneOffset.UTC).toString();
        calls.keySet().removeIf(key->!key.startsWith(today));
        if(calls.computeIfAbsent(today+"/"+account.get(),key->new AtomicInteger()).incrementAndGet()>dailyCap)
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,"The demo assistant has reached today's limit. Try again tomorrow.");
    }
}
