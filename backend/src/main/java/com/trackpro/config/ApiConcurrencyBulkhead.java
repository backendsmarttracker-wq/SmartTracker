package com.trackpro.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Reserves database connections for tracker ingestion, realtime delivery and background jobs.
 *
 * Ingestion and HTTP requests share one connection pool. Under load, HTTP requests occupied every connection and
 * the ingestion executor rejected work, so trackers resent their buffers (measured on PostgreSQL: pool 12/12 active,
 * 23 waiting, tens of thousands of rejected ingestion tasks). HTTP API requests are therefore limited to the pool size
 * minus a reserve; excess requests wait here, briefly, instead of inside the pool. A request that cannot start within
 * the wait limit receives 503 with Retry-After rather than holding a thread indefinitely.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 5)
public class ApiConcurrencyBulkhead extends OncePerRequestFilter {
    private final Semaphore permits;
    private final int limit;
    private final long waitMillis;

    public ApiConcurrencyBulkhead(
            @Value("${spring.datasource.hikari.maximum-pool-size:10}") int poolSize,
            @Value("${trackpro.db.reserved-background-connections:4}") int reserved,
            @Value("${trackpro.api.concurrency-wait-ms:10000}") long waitMillis) {
        if (reserved < 0 || waitMillis < 0) throw new IllegalArgumentException("Bulkhead settings must not be negative");
        this.limit = Math.max(2, poolSize - reserved);
        this.permits = new Semaphore(limit, true);
        this.waitMillis = waitMillis;
    }

    public int limit() { return limit; }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/api/") || "OPTIONS".equals(request.getMethod());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        boolean acquired;
        try {
            acquired = permits.tryAcquire(waitMillis, TimeUnit.MILLISECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            acquired = false;
        }
        if (!acquired) {
            response.setStatus(503);
            response.setHeader("Retry-After", "2");
            response.setContentType("application/json");
            response.getWriter().write("{\"message\":\"The service is busy. Please retry.\"}");
            return;
        }
        try {
            chain.doFilter(request, response);
        } finally {
            permits.release();
        }
    }
}
