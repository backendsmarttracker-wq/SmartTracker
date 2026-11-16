package com.trackpro.ai;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class LlamaCppAiProviderTest {
    private HttpServer server;

    @AfterEach
    void stopServer() {
        if (server != null) server.stop(0);
    }

    @Test
    void streamsOpenAiCompatibleTokensAndReportsHealth() throws Exception {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/health", exchange -> {
            exchange.sendResponseHeaders(200, 0);
            exchange.close();
        });
        server.createContext("/v1/chat/completions", exchange -> {
            String body = "data: {\"choices\":[{\"delta\":{\"content\":\"Fleet \"}}]}\n\n"
                    + "data: {\"choices\":[{\"delta\":{\"content\":\"ready\"}}]}\n\n"
                    + "data: [DONE]\n\n";
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        var provider = new LlamaCppAiProvider(new ObjectMapper(),
                "http://127.0.0.1:" + server.getAddress().getPort(), "qwen-test", 2, 5, 32);
        List<String> tokens = new ArrayList<>();

        provider.streamChat(List.of(new AiProvider.AiMessage("user", "status")), tokens::add);

        assertThat(String.join("", tokens)).isEqualTo("Fleet ready");
        assertThat(provider.healthCheck().reachable()).isTrue();
        assertThat(provider.getModelInfo().provider()).isEqualTo("llama.cpp");
    }

    @Test
    void hostedEndpointReceivesBearerKeyWithoutLocalTemplateOptions() throws Exception {
        String key = java.util.UUID.randomUUID().toString();
        List<String> authorisations = new ArrayList<>();
        List<String> bodies = new ArrayList<>();
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/v1/models", exchange -> {
            authorisations.add(exchange.getRequestHeaders().getFirst("Authorization"));
            exchange.sendResponseHeaders(200, 0);
            exchange.close();
        });
        server.createContext("/v1/chat/completions", exchange -> {
            authorisations.add(exchange.getRequestHeaders().getFirst("Authorization"));
            bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] bytes = "data: [DONE]\n\n".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        var provider = new LlamaCppAiProvider(new ObjectMapper(),
                "http://127.0.0.1:" + server.getAddress().getPort(), "hosted-test", 2, 5, 32, key, "/v1/models", false);
        provider.streamChat(List.of(new AiProvider.AiMessage("user", "status")), token -> { });
        assertThat(provider.healthCheck().reachable()).isTrue();
        assertThat(authorisations).containsOnly("Bearer " + key);
        assertThat(bodies.get(0)).doesNotContain("chat_template_kwargs").contains("\"max_tokens\":32");
    }
}
