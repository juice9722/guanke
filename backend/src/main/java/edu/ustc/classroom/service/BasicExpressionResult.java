package edu.ustc.classroom.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.stereotype.Component;

@Component
public class BasicExpressionResult {
    public enum Expression {
        Anger("生气", "😠"), Contempt("轻蔑", "😏"), Disgust("厌恶", "🤢"), Fear("害怕", "😨"),
        Happiness("微笑", "🙂"), Neutral("中性", "😐"), Sadness("悲伤", "😢"), Surprise("惊讶", "😮");
        private final String label;
        private final String emoji;
        Expression(String label, String emoji) {
            this.label = label;
            this.emoji = emoji;
        }
    }
    public record Count(String code, String label, String emoji, long count) { }
    public record Summary(String source, String purpose, String modelVersion, int sampledFrames, long detected,
                          long classified, Double coverage, List<Count> counts, double elapsedSeconds) { }
    private final ObjectMapper mapper;
    public BasicExpressionResult(ObjectMapper mapper) { this.mapper = mapper; }
    public Summary parse(String result) {
        try { return validate(mapper.readTree(result)); }
        catch (java.io.IOException invalid) { throw new IllegalStateException("Invalid basic-expression JSON", invalid); }
    }
    private IllegalStateException invalid() { return new IllegalStateException("Invalid basic-expression contract"); }
    private boolean text(JsonNode root, String field, String expected) { return root.path(field).isTextual() && expected.equals(root.path(field).asText()); }
    private int integer(JsonNode root, String field, int low, int high) {
        var value = root.path(field);
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.asInt() < low || value.asInt() > high) { throw invalid(); }
        return value.asInt();
    }
    public Summary validate(JsonNode root) {
        if (root == null || !text(root, "schema_version", "basic-expressions-1.0") || !text(root, "source", "AI")
                || !text(root, "purpose", "SCRIPTED_DEMONSTRATION")) { throw invalid(); }
        int frames = integer(root, "sampled_frames", 1, 120);
        JsonNode result = root.path("expression_analysis"), summary = result.path("summary"), observations = result.path("observations");
        String model = result.path("model_version").asText();
        if (!text(result, "scope", "DETECTED_FACE_OBSERVATIONS") || !text(result, "status", "EXPERIMENTAL")
                || !result.path("student_identity").isBoolean() || result.path("student_identity").asBoolean()
                || !result.path("score_calibrated").isBoolean() || result.path("score_calibrated").asBoolean()
                || model.isBlank() || model.length() > 200 || !observations.isArray() || observations.size() > frames * 120) { throw invalid(); }
        Map<String, Long> counts = new TreeMap<>();
        Arrays.stream(Expression.values()).forEach(e -> counts.put(e.name(), 0L));
        for (JsonNode observation : observations) {
            if (text(observation, "quality", "UNAVAILABLE")) {
                if (observation.has("expression") || observation.has("expression_scores")) { throw invalid(); }
                continue;
            }
            String label = observation.path("expression").asText();
            if (!text(observation, "quality", "CLASSIFIED") || !counts.containsKey(label)) { throw invalid(); }
            JsonNode scores = observation.path("expression_scores");
            if (!scores.isObject() || scores.size() != counts.size()) { throw invalid(); }
            double sum = 0, maximum = -1;
            for (String code : counts.keySet()) {
                var value = scores.path(code);
                if (!value.isNumber() || !Double.isFinite(value.asDouble()) || value.asDouble() < 0 || value.asDouble() > 1) { throw invalid(); }
                sum += value.asDouble();
                maximum = Math.max(maximum, value.asDouble());
            }
            if (Math.abs(sum - 1) > 1e-6 || scores.path(label).asDouble() < maximum) { throw invalid(); }
            counts.merge(label, 1L, Long::sum);
        }
        long classified = counts.values().stream().mapToLong(Long::longValue).sum();
        if (integer(summary, "detected_face_observations", 0, 14400) != observations.size()
                || integer(summary, "classified_face_observations", 0, 14400) != classified
                || !summary.path("counts").isObject() || summary.path("counts").size() != 8) { throw invalid(); }
        for (var item : counts.entrySet()) {
            if (integer(summary.path("counts"), item.getKey(), 0, 14400) != item.getValue()) { throw invalid(); }
        }
        Double coverage = observations.isEmpty() ? null : (double) classified / observations.size();
        var rawCoverage = summary.path("coverage");
        if (coverage == null ? !rawCoverage.isNull() : !rawCoverage.isNumber() || !Double.isFinite(rawCoverage.asDouble())
                || Math.abs(rawCoverage.asDouble() - coverage) > 1e-6) { throw invalid(); }
        var elapsed = root.path("elapsed_seconds");
        if (!elapsed.isNumber() || !Double.isFinite(elapsed.asDouble()) || elapsed.asDouble() < 0 || elapsed.asDouble() > 120) { throw invalid(); }
        return new Summary("AI", "SCRIPTED_DEMONSTRATION", model, frames, observations.size(), classified, coverage,
                Arrays.stream(Expression.values()).map(e -> new Count(e.name(), e.label, e.emoji, counts.get(e.name()))).toList(), elapsed.asDouble());
    }
}
