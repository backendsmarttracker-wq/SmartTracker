package com.trackpro.config;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class ApiConcurrencyBulkheadTest {
    MockHttpServletRequest request(String method, String path) { var r = new MockHttpServletRequest(method, path); r.setRequestURI(path); return r; }

    @Test void limitIsThePoolMinusTheReservedConnectionsWithAFloor() {
        assertEquals(8, new ApiConcurrencyBulkhead(12, 4, 0).limit());
        assertEquals(2, new ApiConcurrencyBulkhead(4, 4, 0).limit());
    }

    @Test void requestsBeyondTheLimitAreRefusedWithRetryAfterAndPermitsAreReleased() throws Exception {
        var bulkhead = new ApiConcurrencyBulkhead(3, 1, 0); // two concurrent API requests
        List<Integer> statuses = new ArrayList<>();
        var third = new MockHttpServletResponse();
        bulkhead.doFilter(request("GET", "/api/v1/a"), new MockHttpServletResponse(), (q1, s1) ->
            bulkhead.doFilter(request("GET", "/api/v1/b"), new MockHttpServletResponse(), (q2, s2) -> {
                try { bulkhead.doFilter(request("GET", "/api/v1/c"), third, (q3, s3) -> statuses.add(200)); }
                catch (Exception e) { throw new AssertionError(e); }
            }));
        assertTrue(statuses.isEmpty(), "The third concurrent request must not reach the application");
        assertEquals(503, third.getStatus());
        assertEquals("2", third.getHeader("Retry-After"));
        var after = new MockHttpServletResponse();
        bulkhead.doFilter(request("GET", "/api/v1/d"), after, (q, s) -> statuses.add(200));
        assertEquals(List.of(200), statuses, "Permits are returned when requests finish");
    }

    @Test void nonApiPathsAndPreflightBypassTheLimit() throws Exception {
        var bulkhead = new ApiConcurrencyBulkhead(3, 1, 0);
        List<String> reached = new ArrayList<>();
        bulkhead.doFilter(request("GET", "/api/v1/a"), new MockHttpServletResponse(), (q1, s1) ->
            bulkhead.doFilter(request("GET", "/api/v1/b"), new MockHttpServletResponse(), (q2, s2) -> {
                try {
                    bulkhead.doFilter(request("GET", "/ws/info"), new MockHttpServletResponse(), (q, s) -> reached.add("ws"));
                    bulkhead.doFilter(request("OPTIONS", "/api/v1/c"), new MockHttpServletResponse(), (q, s) -> reached.add("preflight"));
                } catch (Exception e) { throw new AssertionError(e); }
            }));
        assertEquals(List.of("ws", "preflight"), reached);
    }
}
