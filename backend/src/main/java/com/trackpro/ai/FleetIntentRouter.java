package com.trackpro.ai;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import java.io.InputStream;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

@Service
public class FleetIntentRouter {
    private static final Pattern DRIVER = Pattern.compile("(?:driver|captain)\\s+([a-z][a-z .'-]{1,60})", Pattern.CASE_INSENSITIVE);
    private static final Pattern DURATION = Pattern.compile("(?:more than|over|for)\\s+(\\d+)\\s*(minutes?|mins?|hours?|hrs?)", Pattern.CASE_INSENSITIVE);
    private final ObjectMapper mapper;
    private final double threshold;
    private List<IntentDefinition> definitions = List.of();

    public FleetIntentRouter(ObjectMapper mapper, @Value("${trackpro.ai.intent-threshold:0.80}") double threshold) {
        this.mapper = mapper;
        this.threshold = threshold;
    }

    @PostConstruct
    void load() {
        try (InputStream input = new ClassPathResource("fleet-ai/intents.json").getInputStream()) {
            definitions = mapper.readValue(input, new TypeReference<>() {});
        } catch (Exception error) {
            throw new IllegalStateException("Unable to load Fleet AI intent registry", error);
        }
    }

    public Route route(String question, FleetToolRegistry.FleetScope scope, ConversationContext context) {
        long started = System.nanoTime();
        String normalized = FleetFaqService.normalize(question);
        Map<String, String> entities = extractEntities(normalized, scope, context);
        String scoringText = normalized;
        if (entities.containsKey("vehicle") && normalized.matches(".*\\b(it|its)\\b.*")) {
            scoringText = normalized.replaceAll("\\bits\\b|\\bit\\b", FleetFaqService.normalize(entities.get("vehicle")));
        }
        List<IntentScore> scores = new ArrayList<>();
        for (IntentDefinition definition : definitions) {
            String routedText = scoringText;
            double best = definition.patterns().stream().mapToDouble(pattern -> score(routedText, pattern, entities)).max().orElse(0);
            if (best >= threshold) scores.add(new IntentScore(definition.intent(), best));
        }
        scores.sort(Comparator.comparingDouble(IntentScore::confidence).reversed());
        List<IntentScore> selected = new ArrayList<>();
        for (IntentScore score : scores) {
            if (selected.size() >= 3) break;
            if (selected.isEmpty() || isMultiIntent(normalized, selected.get(0).intent(), score.intent())) selected.add(score);
        }
        boolean needsLlm = containsAny(normalized, "why", "recommend", "advise", "compare", "analyse", "analyze", "cause", "improve");
        return new Route(selected, entities, needsLlm, Duration.ofNanos(System.nanoTime() - started).toMillis());
    }

    private Map<String, String> extractEntities(String query, FleetToolRegistry.FleetScope scope, ConversationContext context) {
        Map<String, String> entities = new LinkedHashMap<>();
        scope.fleet().stream().filter(device -> query.contains(FleetFaqService.normalize(device.getName()))
                        || device.getVehiclePlate() != null && query.contains(FleetFaqService.normalize(device.getVehiclePlate())))
                .findFirst().ifPresent(device -> entities.put("vehicle", device.getName()));
        if (!entities.containsKey("vehicle") && context != null && context.lastVehicle() != null
                && query.matches(".*\\b(it|its)\\b.*") || !entities.containsKey("vehicle") && context != null
                && context.lastVehicle() != null && containsAny(query, "that vehicle", "this vehicle")) {
            entities.put("vehicle", context.lastVehicle());
        }
        Matcher driver = DRIVER.matcher(query);
        if (driver.find()) entities.put("driver", driver.group(1).trim());
        Matcher duration = DURATION.matcher(query);
        if (duration.find()) entities.put("duration", duration.group(1) + " " + duration.group(2));
        DateRange range = dateRange(query);
        entities.put("dateRange", range.label());
        entities.put("from", range.from().toString());
        entities.put("to", range.to().toString());
        return entities;
    }

    private DateRange dateRange(String query) {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        if (query.contains("yesterday")) return day("yesterday", today.minusDays(1));
        if (query.contains("last week")) {
            LocalDate start = today.minusWeeks(1).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            return range("last_week", start, start.plusDays(7));
        }
        if (query.contains("this week") || query.contains("weekly")) {
            LocalDate start = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            return range("this_week", start, today.plusDays(1));
        }
        return day("today", today);
    }

    private DateRange day(String label, LocalDate day) { return range(label, day, day.plusDays(1)); }
    private DateRange range(String label, LocalDate from, LocalDate to) {
        return new DateRange(label, from.atStartOfDay().toInstant(ZoneOffset.UTC), to.atStartOfDay().toInstant(ZoneOffset.UTC));
    }

    private double score(String query, String rawPattern, Map<String, String> entities) {
        String pattern = FleetFaqService.normalize(rawPattern.replace("{vehicle}", entities.getOrDefault("vehicle", "vehicle"))
                .replace("{driver}", entities.getOrDefault("driver", "driver")));
        if (query.equals(pattern)) return 1.0;
        if (query.contains(pattern) || pattern.contains(query)) return 0.96;
        Set<String> expected = meaningfulTokens(pattern);
        Set<String> actual = meaningfulTokens(query);
        Set<String> overlap = new LinkedHashSet<>(expected);
        overlap.retainAll(actual);
        double recall = expected.isEmpty() ? 0 : (double) overlap.size() / expected.size();
        double entityBonus = entities.containsKey("vehicle") && rawPattern.contains("{vehicle}") ? 0.12 : 0;
        return Math.min(0.95, recall * 0.88 + entityBonus);
    }

    private Set<String> meaningfulTokens(String text) {
        Set<String> stop = Set.of("a", "an", "the", "is", "are", "me", "my", "of", "for", "to", "did", "does", "what");
        Set<String> result = new LinkedHashSet<>();
        for (String token : text.split(" ")) if (token.length() > 1 && !stop.contains(token)) result.add(token);
        return result;
    }

    private boolean isMultiIntent(String query, String first, String candidate) {
        if (first.equals(candidate)) return false;
        return query.contains(" and ") || query.contains(" also ") || query.contains(" plus ");
    }

    private boolean containsAny(String text, String... values) {
        String padded = " " + text + " ";
        for (String value : values) if (padded.contains(value)) return true;
        return false;
    }

    public double threshold() { return threshold; }
    public int variationCount() { return definitions.stream().mapToInt(value -> value.patterns().size()).sum(); }

    public record IntentDefinition(String intent, List<String> patterns) {}
    public record IntentScore(String intent, double confidence) {}
    public record Route(List<IntentScore> intents, Map<String, String> entities, boolean needsLlm, long durationMs) {
        public boolean known() { return !intents.isEmpty(); }
        public double confidence() { return known() ? intents.get(0).confidence() : 0; }
    }
    public record DateRange(String label, Instant from, Instant to) {}
    public record ConversationContext(String lastVehicle, String lastDriver, String lastIntent, Instant updatedAt) {}
}
