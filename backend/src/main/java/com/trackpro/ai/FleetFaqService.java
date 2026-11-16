package com.trackpro.ai;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import java.io.InputStream;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

@Service
public class FleetFaqService {
    private final ObjectMapper mapper;
    private List<FaqEntry> entries = List.of();

    public FleetFaqService(ObjectMapper mapper) { this.mapper = mapper; }

    @PostConstruct
    void load() {
        try (InputStream input = new ClassPathResource("fleet-ai/knowledge/faq.json").getInputStream()) {
            entries = mapper.readValue(input, new TypeReference<>() {});
        } catch (Exception error) {
            throw new IllegalStateException("Unable to load Fleet AI FAQs", error);
        }
    }

    public Optional<FaqMatch> match(String question) {
        String normalized = normalize(question);
        FaqMatch best = null;
        for (FaqEntry entry : entries) {
            for (String pattern : entry.patterns()) {
                String candidate = normalize(pattern);
                double score = normalized.equals(candidate) ? 1.0
                        : normalized.contains(candidate) || candidate.contains(normalized) ? 0.94
                        : tokenSimilarity(normalized, candidate);
                if (score >= 0.72 && (best == null || score > best.confidence())) {
                    best = new FaqMatch(entry.id(), score, entry.response());
                }
            }
        }
        return Optional.ofNullable(best);
    }

    static String normalize(String text) {
        return text == null ? "" : text.toLowerCase(Locale.ROOT)
                .replace('’', '\'').replaceAll("[^a-z0-9]+", " ").trim().replaceAll("\\s+", " ");
    }

    private double tokenSimilarity(String left, String right) {
        Set<String> a = new HashSet<>(List.of(left.split(" ")));
        Set<String> b = new HashSet<>(List.of(right.split(" ")));
        if (a.isEmpty() || b.isEmpty()) return 0;
        Set<String> intersection = new HashSet<>(a);
        intersection.retainAll(b);
        return (2d * intersection.size()) / (a.size() + b.size());
    }

    public record FaqEntry(String id, List<String> patterns, String response) {}
    public record FaqMatch(String id, double confidence, String response) {}
}
