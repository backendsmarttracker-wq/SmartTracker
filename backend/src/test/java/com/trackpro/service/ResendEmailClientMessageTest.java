package com.trackpro.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import com.trackpro.config.ResendProperties;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;

/** The provider payload and HTTP behaviour, against a local stand-in for the provider API. */
class ResendEmailClientMessageTest {
    final ObjectMapper mapper = new ObjectMapper();
    HttpServer server; final AtomicReference<String> body = new AtomicReference<>(); final AtomicReference<String> key = new AtomicReference<>(); final AtomicReference<String> auth = new AtomicReference<>();
    volatile int status = 200;
    ResendProperties properties(String url, boolean enabled) { return new ResendProperties(enabled, "re_test", url, "Smart Tracker", "reports@example.test", "help@example.test", null, null, null); }
    @BeforeEach void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/emails", exchange -> {
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)); key.set(exchange.getRequestHeaders().getFirst("Idempotency-Key")); auth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] response = (status == 200 ? "{\"id\":\"msg_123\"}" : "{\"message\":\"no\"}").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("content-type", "application/json"); exchange.sendResponseHeaders(status, response.length); exchange.getResponseBody().write(response); exchange.close();
        });
        server.start();
    }
    @AfterEach void stop() { server.stop(0); }
    String url() { return "http://127.0.0.1:" + server.getAddress().getPort(); }
    ResendEmailClient.Message message(List<String> cc, List<String> bcc) {
        return new ResendEmailClient.Message(List.of("to1@example.test", "to2@example.test"), cc, bcc, "Weekly · Fuel", "<p>Hi</p>", "Hi", List.of(new ResendEmailClient.Attachment("r.csv", "text/csv", "YWJj")));
    }
    @Test void payloadCarriesToCcAndBccAsArraysAndOmitsEmptyLists() {
        var payload = ResendEmailClient.payload(properties(url(), true), message(List.of("cc@example.test"), List.of("hidden@example.test")));
        assertEquals(List.of("to1@example.test", "to2@example.test"), payload.get("to"));
        assertEquals(List.of("cc@example.test"), payload.get("cc"));
        assertEquals(List.of("hidden@example.test"), payload.get("bcc"));
        assertEquals("Smart Tracker <reports@example.test>", payload.get("from"));
        assertEquals("help@example.test", payload.get("reply_to"));
        var plain = ResendEmailClient.payload(properties(url(), true), message(List.of(), null));
        assertFalse(plain.containsKey("cc")); assertFalse(plain.containsKey("bcc"));
        assertThrows(IllegalArgumentException.class, () -> ResendEmailClient.payload(properties(url(), true), new ResendEmailClient.Message(List.of(), List.of("cc@example.test"), List.of(), "s", "h", "t", List.of())));
    }
    @Test void sendsOneRequestWithAllRecipientsAttachmentAndIdempotencyKey() throws Exception {
        var client = new ResendEmailClient(properties(url(), true));
        assertEquals("msg_123", client.sendMessage(message(List.of("cc@example.test"), List.of("hidden@example.test")), "report-abc"));
        JsonNode sent = mapper.readTree(body.get());
        assertEquals(2, sent.path("to").size()); assertEquals("cc@example.test", sent.path("cc").get(0).asText()); assertEquals("hidden@example.test", sent.path("bcc").get(0).asText());
        assertEquals("r.csv", sent.path("attachments").get(0).path("filename").asText()); assertEquals("YWJj", sent.path("attachments").get(0).path("content").asText());
        assertEquals("report-abc", key.get()); assertEquals("Bearer re_test", auth.get());
    }
    @Test void classifiesProviderFailuresForRetry() {
        var client = new ResendEmailClient(properties(url(), true));
        for (int code : List.of(429, 500, 503)) {
            status = code; var failure = assertThrows(ResendEmailClient.ProviderException.class, () -> client.sendMessage(message(List.of(), List.of()), "k"));
            assertTrue(failure.retryable(), "HTTP " + code); assertEquals(code, failure.status());
        }
        for (int code : List.of(400, 403, 422)) {
            status = code; var failure = assertThrows(ResendEmailClient.ProviderException.class, () -> client.sendMessage(message(List.of(), List.of()), "k"));
            assertFalse(failure.retryable(), "HTTP " + code);
        }
        var offline = new ResendEmailClient(properties("http://127.0.0.1:9", true));
        assertTrue(assertThrows(ResendEmailClient.ProviderException.class, () -> offline.sendMessage(message(List.of(), List.of()), "k")).retryable());
        var disabled = new ResendEmailClient(properties(url(), false));
        assertFalse(disabled.configured());
        assertFalse(assertThrows(ResendEmailClient.ProviderException.class, () -> disabled.sendMessage(message(List.of(), List.of()), "k")).retryable());
    }
}
