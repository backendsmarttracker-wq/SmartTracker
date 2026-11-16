package com.trackpro.ai;

import java.util.List;
import java.util.function.Consumer;

public interface AiProvider {
    void streamChat(List<AiMessage> messages, Consumer<String> tokenConsumer);
    AiProviderHealth healthCheck();
    AiModelInfo getModelInfo();

    record AiMessage(String role, String content) {}
    record AiProviderHealth(boolean reachable, String status) {}
    record AiModelInfo(String provider, String model, boolean streaming) {}
}
