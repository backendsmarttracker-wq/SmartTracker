package com.trackpro.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class LlamaCppAiProvider implements AiProvider {
    private final ObjectMapper mapper;
    private final HttpClient client;
    private final String baseUrl;
    private final String model;
    private final Duration generationTimeout;
    private final int maxTokens;
    private final String apiKey;
    private final String healthPath;
    private final boolean localTemplateOptions;

    public LlamaCppAiProvider(ObjectMapper mapper, String baseUrl, String model,
            int connectionTimeoutSeconds, int generationTimeoutSeconds, int maxTokens) {
        this(mapper, baseUrl, model, connectionTimeoutSeconds, generationTimeoutSeconds, maxTokens, "", "/health", true);
    }

    /**
     * Any OpenAI-compatible endpoint: the optional local llama.cpp profile, or a hosted endpoint
     * (set FLEET_AI_API_KEY, FLEET_AI_HEALTH_PATH=/v1/models, FLEET_AI_LOCAL_TEMPLATE_OPTIONS=false).
     * Spend caps for hosted endpoints are enforced at the provider account; max-tokens and the
     * concurrency/queue limits bound per-request and burst usage on this side.
     */
    @org.springframework.beans.factory.annotation.Autowired
    public LlamaCppAiProvider(
            ObjectMapper mapper,
            @Value("${trackpro.ai.base-url:http://llama-cpp:8000}") String baseUrl,
            @Value("${trackpro.ai.model:qwen3-1.7b}") String model,
            @Value("${trackpro.ai.connection-timeout-seconds:10}") int connectionTimeoutSeconds,
            @Value("${trackpro.ai.generation-timeout-seconds:120}") int generationTimeoutSeconds,
            @Value("${trackpro.ai.max-tokens:160}") int maxTokens,
            @Value("${FLEET_AI_API_KEY:}") String apiKey,
            @Value("${FLEET_AI_HEALTH_PATH:/health}") String healthPath,
            @Value("${FLEET_AI_LOCAL_TEMPLATE_OPTIONS:true}") boolean localTemplateOptions) {
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.healthPath = healthPath == null || !healthPath.startsWith("/") ? "/health" : healthPath;
        this.localTemplateOptions = localTemplateOptions;
        this.mapper = mapper;
        this.baseUrl = baseUrl.replaceAll("/+$", "");
        this.model = model;
        this.generationTimeout = Duration.ofSeconds(generationTimeoutSeconds);
        this.maxTokens = maxTokens;
        this.client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(connectionTimeoutSeconds))
                .build();
    }

    @Override
    public void streamChat(List<AiMessage> messages, Consumer<String> tokenConsumer) {
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("model", model);
            body.put("messages", messages);
            body.put("stream", true);
            body.put("temperature", 0.2);
            body.put("max_tokens", maxTokens);
            if (localTemplateOptions) body.put("chat_template_kwargs", Map.of("enable_thinking", false));
            HttpRequest request = authorised(HttpRequest.newBuilder(URI.create(baseUrl + "/v1/chat/completions")))
                    .timeout(generationTimeout)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)))
                    .build();
            HttpResponse<java.io.InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            if (response.statusCode() / 100 != 2) {
                String detail = new String(response.body().readAllBytes(), StandardCharsets.UTF_8);
                throw new AiProviderException("Inference server returned " + response.statusCode() + ": "
                        + detail.substring(0, Math.min(detail.length(), 300)));
            }
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (!line.startsWith("data: ")) continue;
                    String event = line.substring(6).trim();
                    if ("[DONE]".equals(event)) break;
                    JsonNode json = mapper.readTree(event);
                    String token = json.path("choices").path(0).path("delta").path("content").asText("");
                    if (!token.isEmpty()) tokenConsumer.accept(token);
                }
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AiProviderException("Fleet AI generation was cancelled", interrupted);
        } catch (AiProviderException error) {
            throw error;
        } catch (Exception error) {
            throw new AiProviderException("Fleet AI inference server is unavailable", error);
        }
    }

    @Override
    public AiProviderHealth healthCheck() {
        try {
            HttpRequest request = authorised(HttpRequest.newBuilder(URI.create(baseUrl + healthPath)))
                    .timeout(Duration.ofSeconds(3)).GET().build();
            int status = client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
            return new AiProviderHealth(status / 100 == 2, status / 100 == 2 ? "healthy" : "unavailable");
        } catch (Exception ignored) {
            return new AiProviderHealth(false, "unavailable");
        }
    }

    private HttpRequest.Builder authorised(HttpRequest.Builder builder) {
        return apiKey.isEmpty() ? builder : builder.header("Authorization", "Bearer " + apiKey);
    }

    @Override
    public AiModelInfo getModelInfo() {
        return new AiModelInfo("llama.cpp", model, true);
    }
}
