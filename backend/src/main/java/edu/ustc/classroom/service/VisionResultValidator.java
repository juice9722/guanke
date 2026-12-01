package edu.ustc.classroom.service;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

/** Validates new inference results before they can authorize source-media deletion. */
@Component
public class VisionResultValidator {
    public static final int MAX_BYTES = 8 * 1024 * 1024;
    private static final List<String> TARGETS = List.of("engagement", "confusion", "boredom");
    private static final Set<String> EXPRESSIONS = Set.of("Anger", "Contempt", "Disgust", "Fear", "Happiness", "Neutral", "Sadness", "Surprise");
    private final ObjectMapper mapper;
    private final BasicExpressionResult expressions;
    public VisionResultValidator(ObjectMapper mapper, BasicExpressionResult expressions) {
        this.mapper = mapper;
        this.expressions = expressions;
    }
    public JsonNode parse(String raw) {
        if (raw == null || raw.length() > MAX_BYTES) { throw invalid(); }
        try {
            JsonNode root = mapper.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(raw);
            validate(root);
            return root;
        } catch (java.io.IOException failure) { throw new IllegalStateException("Invalid vision JSON", failure); }
    }
    private IllegalStateException invalid() { return new IllegalStateException("Invalid vision contract"); }
    private double number(JsonNode value, double minimum, double maximum) {
        if (!value.isNumber() || !Double.isFinite(value.asDouble()) || value.asDouble() < minimum || value.asDouble() > maximum) { throw invalid(); }
        return value.asDouble();
    }
    private int integer(JsonNode value, int minimum, int maximum) {
        if (!value.isIntegralNumber() || !value.canConvertToInt()) { throw invalid(); }
        return (int) number(value, minimum, maximum);
    }
    private void nullableRatio(JsonNode value, Double expected) {
        if (expected == null) {
            if (!value.isNull()) { throw invalid(); }
            return;
        }
        if (Math.abs(number(value, 0, 1) - expected) > 1e-6) { throw invalid(); }
    }
    private void box(JsonNode value) {
        if (!value.isArray() || value.size() != 4) { throw invalid(); }
        for (JsonNode coordinate : value) { number(coordinate, 0, 20_000_000); }
        if (value.get(2).asDouble() <= value.get(0).asDouble() || value.get(3).asDouble() <= value.get(1).asDouble()) { throw invalid(); }
    }
    public void validate(JsonNode root) {
        if (root == null || !root.isObject() || !root.path("schema_version").isTextual()
                || !"1.0".equals(root.path("schema_version").asText())
                || !root.path("observations").isArray() || root.path("observations").size() > 7200
                || !root.path("summary").isObject()) { throw invalid(); }
        if (root.has("source") && !"VISION".equals(root.path("source").asText())) { throw invalid(); }
        if (root.has("model_version") && (!root.path("model_version").isTextual()
                || root.path("model_version").asText().isBlank() || root.path("model_version").asText().length() > 200)) { throw invalid(); }
        int frames = root.has("sampled_frames") ? integer(root.path("sampled_frames"), 1, 60) : 60;
        if (root.path("observations").size() > frames * 120) { throw invalid(); }
        var seen = new HashSet<String>();
        int knownHeads = 0;
        int raisedHeads = 0;
        for (JsonNode item : root.path("observations")) {
            if (!item.isObject() || !item.path("region").isTextual() || !item.path("region").asText().matches("[0-2]-[0-2]")) { throw invalid(); }
            double seconds = number(item.path("time_seconds"), 0, 59);
            int track = integer(item.path("track_id"), 0, 7199);
            if (!seen.add(track + "@" + seconds)) { throw invalid(); }
            box(item.path("bbox"));
            observation(item);
            if (item.path("head_up").isBoolean()) {
                knownHeads++;
                if (item.path("head_up").asBoolean()) { raisedHeads++; }
            }
        }
        JsonNode summary = root.path("summary");
        int visible = root.path("observations").size();
        if (integer(summary.path("visible_observations"), 0, 7200) != visible
                || integer(summary.path("valid_observations"), 0, 7200) != knownHeads) { throw invalid(); }
        nullableRatio(summary.path("coverage"), visible == 0 ? null : (double) knownHeads / visible);
        nullableRatio(summary.path("head_up_rate"), knownHeads == 0 ? null : (double) raisedHeads / knownHeads);
        optionalMetadata(root, frames);
    }
    private void observation(JsonNode item) {
        String quality = item.path("quality").asText();
        if (!Set.of("VALID_FACE", "FACE_UNAVAILABLE").contains(quality)
                || !(item.path("head_up").isNull() || item.path("head_up").isBoolean())
                || !item.has("features") || !item.has("learning_state")) { throw invalid(); }
        if ("FACE_UNAVAILABLE".equals(quality)) {
            if (!item.path("head_up").isNull() || !item.path("features").isNull() || !item.path("learning_state").isNull()) { throw invalid(); }
        }
        for (String angle : List.of("pitch", "yaw", "roll")) {
            if (item.has(angle)) {
                if (!"VALID_FACE".equals(quality)) { throw invalid(); }
                number(item.path(angle), -180, 180);
            }
        }
        var fields = item.properties().iterator();
        while (fields.hasNext()) {
            var field = fields.next();
            if (field.getKey().startsWith("au_")) {
                if (!"VALID_FACE".equals(quality)) { throw invalid(); }
                number(field.getValue(), 0, 5);
            }
        }
        if (item.has("expression") && (!"VALID_FACE".equals(quality) || !EXPRESSIONS.contains(item.path("expression").asText()))) { throw invalid(); }
        var features = item.path("features");
        if (!features.isNull()) {
            if (!features.isArray() || features.size() != 18) { throw invalid(); }
            for (JsonNode value : features) { number(value, -10_000, 10_000); }
        }
        var learning = item.path("learning_state");
        if (!learning.isNull()) {
            if (!learning.isObject() || features.isNull()) { throw invalid(); }
            for (String target : TARGETS) { learningTarget(learning, target); }
        }
    }
    private void learningTarget(JsonNode learning, String target) {
        double expected = number(learning.path(target), 0, 3);
        var probabilities = learning.path(target + "_probabilities");
        if (!probabilities.isObject() || probabilities.isEmpty() || probabilities.size() > 4) { throw invalid(); }
        double sum = 0;
        double weighted = 0;
        var entries = probabilities.properties().iterator();
        while (entries.hasNext()) {
            var entry = entries.next();
            if (!Set.of("0", "1", "2", "3").contains(entry.getKey())) { throw invalid(); }
            double probability = number(entry.getValue(), 0, 1);
            sum += probability;
            weighted += Integer.parseInt(entry.getKey()) * probability;
        }
        if (Math.abs(sum - 1) > 1e-6 || Math.abs(weighted - expected) > 1e-6) { throw invalid(); }
    }
    private void optionalMetadata(JsonNode root, int frames) {
        if (root.has("three_class_analysis")) {
            ThreeClassAnalysis.validate(root.path("three_class_analysis"), root.path("observations"), frames);
        }
        var capabilities = root.path("capabilities");
        if (root.has("capabilities")) {
            if (!capabilities.isObject()) { throw invalid(); }
            for (String key : List.of("face", "learning_state", "head_pose_calibrated")) {
                if (!capabilities.path(key).isBoolean()) { throw invalid(); }
            }
            for (JsonNode item : root.path("observations")) {
                if ((!capabilities.path("head_pose_calibrated").asBoolean() && !item.path("head_up").isNull())
                        || (!capabilities.path("learning_state").asBoolean() && !item.path("learning_state").isNull())
                        || (!capabilities.path("face").asBoolean() && "VALID_FACE".equals(item.path("quality").asText()))) { throw invalid(); }
            }
        }
        if (root.has("timings_ms")) {
            if (!root.path("timings_ms").isObject()) { throw invalid(); }
            for (JsonNode value : root.path("timings_ms")) { number(value, 0, 120_000); }
        }
        if (root.has("expression_analysis")) {
            var wrapper = mapper.createObjectNode().put("schema_version", "basic-expressions-1.0")
                    .put("source", "AI").put("purpose", "SCRIPTED_DEMONSTRATION").put("sampled_frames", frames).put("elapsed_seconds", 0);
            wrapper.set("expression_analysis", root.path("expression_analysis"));
            expressions.validate(wrapper);
        }
    }
}
