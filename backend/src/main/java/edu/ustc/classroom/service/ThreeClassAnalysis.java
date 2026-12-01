package edu.ustc.classroom.service;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Checks the clip-level contract independently of legacy per-frame intensity scores. */
public final class ThreeClassAnalysis {
    public static final List<String> LABELS = List.of("engaged", "confused", "bored", "unknown");
    private ThreeClassAnalysis() { }
    private static IllegalStateException invalid() { return new IllegalStateException("Invalid three-class analysis contract"); }
    private static void text(JsonNode node, String key, String expected) {
        if (!node.path(key).isTextual() || !expected.equals(node.path(key).asText())) { throw invalid(); }
    }
    private static int integer(JsonNode value, int low, int high) {
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.asInt() < low || value.asInt() > high) { throw invalid(); }
        return value.asInt();
    }
    private static double number(JsonNode value, double low, double high) {
        if (!value.isNumber() || !Double.isFinite(value.asDouble()) || value.asDouble() < low || value.asDouble() > high) { throw invalid(); }
        return value.asDouble();
    }
    public static void validate(JsonNode analysis, JsonNode observations, int frames) {
        if (!analysis.isObject()) { throw invalid(); }
        text(analysis, "scope", "TEMPORARY_FACE_TRACKS");
        text(analysis, "purpose", "SCRIPTED_DEMONSTRATION");
        text(analysis, "model_version", "posed-three-class-finetune-v2/fold-1/F");
        for (String key : List.of("score_calibrated", "student_identity")) {
            if (!analysis.path(key).isBoolean() || analysis.path(key).asBoolean()) { throw invalid(); }
        }
        if ((frames != 1 && frames != 3) || integer(analysis.path("sampled_frames"), 1, 3) != frames
                || integer(analysis.path("minimum_native_face_pixels"), 48, 48) != 48
                || integer(analysis.path("minimum_valid_frames"), 2, 2) != 2) { throw invalid(); }
        var tracks = analysis.path("tracks");
        if (!tracks.isArray() || tracks.size() > frames * 120) { throw invalid(); }
        Map<String, Integer> counts = new LinkedHashMap<>();
        LABELS.forEach(label -> counts.put(label, 0));
        var ids = new HashSet<Integer>();
        for (var track : tracks) {
            int id = integer(track.path("track_id"), 0, 359);
            if (!ids.add(id)) { throw invalid(); }
            String label = track.path("label").asText();
            if (!counts.containsKey(label)) { throw invalid(); }
            int valid = integer(track.path("valid_frames"), 0, frames);
            int observed = 0;
            int validObserved = 0;
            for (var observation : observations) {
                if (observation.path("track_id").asInt(-1) == id) {
                    observed++;
                    if ("VALID_FACE".equals(observation.path("quality").asText())) { validObserved++; }
                }
            }
            if (observed == 0 || observed > frames || valid != validObserved) { throw invalid(); }
            var box = track.path("bbox");
            if (!box.isArray() || box.size() != 4 || !track.path("region").isTextual()
                    || !track.path("region").asText().matches("[0-2]-[0-2]")) { throw invalid(); }
            for (var coordinate : box) { number(coordinate, 0, 20_000_000); }
            if (box.get(0).asDouble() >= box.get(2).asDouble() || box.get(1).asDouble() >= box.get(3).asDouble()) { throw invalid(); }
            if ("unknown".equals(label)) {
                if (valid >= 2 || !track.path("scores").isNull()) { throw invalid(); }
                text(track, "unavailable_reason", "INSUFFICIENT_VALID_FRAMES");
            } else {
                if (valid < 2 || !track.path("unavailable_reason").isNull()) { throw invalid(); }
                scores(track.path("scores"), label);
            }
            counts.merge(label, 1, Integer::sum);
        }
        for (var observation : observations) {
            if (!ids.contains(observation.path("track_id").asInt(-1)) || !observation.path("head_up").isNull()
                    || !observation.path("features").isNull() || !observation.path("learning_state").isNull()) { throw invalid(); }
        }
        summary(analysis.path("summary"), tracks.size(), counts);
    }
    private static void scores(JsonNode scores, String label) {
        if (!scores.isObject() || scores.size() != 3) { throw invalid(); }
        double sum = 0;
        double maximum = -1;
        for (String code : LABELS.subList(0, 3)) {
            double value = number(scores.path(code), 0, 1);
            sum += value;
            maximum = Math.max(maximum, value);
        }
        if (Math.abs(sum - 1) > 1e-6 || scores.path(label).asDouble() < maximum) { throw invalid(); }
    }
    private static void summary(JsonNode summary, int total, Map<String, Integer> counts) {
        int unknown = counts.get("unknown");
        if (!summary.isObject() || integer(summary.path("total_tracks"), 0, 360) != total
                || integer(summary.path("unknown_tracks"), 0, 360) != unknown
                || integer(summary.path("classified_tracks"), 0, 360) != total - unknown
                || !summary.path("counts").isObject() || summary.path("counts").size() != 4) { throw invalid(); }
        for (var count : counts.entrySet()) {
            if (integer(summary.path("counts").path(count.getKey()), 0, 360) != count.getValue()) { throw invalid(); }
        }
        var coverage = summary.path("coverage");
        if (total == 0) {
            if (!coverage.isNull()) { throw invalid(); }
        } else if (Math.abs(number(coverage, 0, 1) - (double) (total - unknown) / total) > 1e-6) { throw invalid(); }
    }
}
