package edu.ustc.classroom.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import edu.ustc.classroom.VisionFixtures;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class VisionResultValidatorTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final VisionResultValidator validator = new VisionResultValidator(JSON, new BasicExpressionResult(JSON));
    private static ObjectNode valid() {
        ObjectNode root;
        try { root = (ObjectNode) JSON.readTree(VisionFixtures.observed(1, "contract-fixture")); }
        catch (java.io.IOException failure) { throw new IllegalStateException(failure); }
        root.put("model_version", "synthetic-model");
        root.putObject("capabilities").put("face", true).put("learning_state", true).put("head_pose_calibrated", true);
        root.putObject("timings_ms").put("total", 1).put("face", 0).put("detection", 0);
        var item = observation(root);
        item.put("quality", "VALID_FACE").put("head_up", true).put("pitch", 0).put("yaw", 0).put("roll", 0)
                .put("au_12", 2.5).put("expression", "Neutral");
        var features = item.putArray("features");
        for (int i = 0; i < 18; i++) { features.add(0); }
        var learning = item.putObject("learning_state");
        for (String target : java.util.List.of("engagement", "confusion", "boredom")) {
            learning.put(target, 1.5);
            learning.putObject(target + "_probabilities").put("0", 0.5).put("3", 0.5);
        }
        ((ObjectNode) root.path("summary")).put("valid_observations", 1).put("head_up_rate", 1).put("coverage", 1);
        return root;
    }
    private static ObjectNode observation(ObjectNode root) { return (ObjectNode) root.path("observations").get(0); }
    private record InvalidCase(String name, Consumer<ObjectNode> mutate) {
        @Override public String toString() { return name; }
    }
    private static InvalidCase bad(String name, Consumer<ObjectNode> mutate) { return new InvalidCase(name, mutate); }
    static Stream<InvalidCase> invalidResults() {
        return Stream.of(
                bad("null observations", root -> root.putNull("observations")),
                bad("object observations", root -> root.putObject("observations")),
                bad("null summary", root -> root.putNull("summary")),
                bad("array summary", root -> root.putArray("summary")),
                bad("wrong version type", root -> root.put("schema_version", 1)),
                bad("wrong source", root -> root.put("source", "SELF_REPORT")),
                bad("wrong model type", root -> root.put("model_version", 1)),
                bad("invalid sampled count", root -> root.put("sampled_frames", 61)),
                bad("invalid time", root -> observation(root).put("time_seconds", 60)),
                bad("invalid track", root -> observation(root).put("track_id", -1)),
                bad("invalid region", root -> observation(root).put("region", "3-0")),
                bad("invalid box shape", root -> observation(root).putArray("bbox").add(1)),
                bad("invalid box order", root -> observation(root).putArray("bbox").add(2).add(2).add(1).add(1)),
                bad("text head pose", root -> observation(root).put("head_up", "true")),
                bad("invalid feature count", root -> observation(root).putArray("features").add(0)),
                bad("nonfinite pose", root -> observation(root).put("pitch", Double.NaN)),
                bad("AU out of range", root -> observation(root).put("au_12", 6)),
                bad("self-report as expression", root -> observation(root).put("expression", "ENGAGED")),
                bad("wrong quality enum", root -> observation(root).put("quality", "UNKNOWN")),
                bad("unknown carries prediction", root -> observation(root).put("quality", "FACE_UNAVAILABLE")),
                bad("missing learning field", root -> observation(root).remove("learning_state")),
                bad("missing features field", root -> observation(root).remove("features")),
                bad("inconsistent visible total", root -> ((ObjectNode) root.path("summary")).put("visible_observations", 2)),
                bad("inconsistent valid total", root -> ((ObjectNode) root.path("summary")).put("valid_observations", 0)),
                bad("inconsistent rate", root -> ((ObjectNode) root.path("summary")).put("head_up_rate", 0.5)),
                bad("inconsistent coverage", root -> ((ObjectNode) root.path("summary")).put("coverage", 0)),
                bad("missing probability mass", root -> ((ObjectNode) observation(root).at("/learning_state/engagement_probabilities")).put("3", 0.2)),
                bad("negative probability", root -> ((ObjectNode) observation(root).at("/learning_state/engagement_probabilities")).put("3", -0.5)),
                bad("inconsistent expectation", root -> ((ObjectNode) observation(root).path("learning_state")).put("engagement", 3)),
                bad("invalid probability label", root -> ((ObjectNode) observation(root).at("/learning_state/engagement_probabilities")).put("4", 0)),
                bad("contradictory capabilities", root -> ((ObjectNode) root.path("capabilities")).put("learning_state", false)),
                bad("negative processing time", root -> ((ObjectNode) root.path("timings_ms")).put("total", -1)),
                bad("invalid optional expression", root -> root.putNull("expression_analysis")));
    }
    @ParameterizedTest @MethodSource("invalidResults")
    void rejectsMalformedOrContradictoryInference(InvalidCase input) {
        var root = valid();
        input.mutate().accept(root);
        assertThatThrownBy(() -> validator.validate(root)).isInstanceOf(IllegalStateException.class);
    }
    @ParameterizedTest @NullAndEmptySource @ValueSource(strings = {"null", "[]", "{}", "broken", "{} {}"})
    void rejectsAbsentMalformedAndTrailingPayloads(String raw) {
        assertThatThrownBy(() -> validator.parse(raw)).isInstanceOf(IllegalStateException.class);
    }
    @Test void acceptsValidUnknownAndMeasuredResultsWithoutInventingRates() {
        assertThat(validator.parse(VisionFixtures.empty()).at("/summary/head_up_rate").isNull()).isTrue();
        assertThat(validator.parse(VisionFixtures.observed(1, "unknown")).at("/summary/coverage").asInt()).isZero();
        assertThat(validator.parse(valid().toString()).at("/summary/head_up_rate").asDouble()).isEqualTo(1);
    }
    @Test void rejectsFalseZeroWhenThereIsNoDenominator() throws Exception {
        var root = (ObjectNode) JSON.readTree(VisionFixtures.empty());
        ((ObjectNode) root.path("summary")).put("head_up_rate", 0);
        assertThatThrownBy(() -> validator.validate(root)).isInstanceOf(IllegalStateException.class);
    }
    @Test void rejectsDuplicateTrackTimesAndOversizedResults() {
        var root = valid();
        ((com.fasterxml.jackson.databind.node.ArrayNode) root.path("observations")).add(observation(root).deepCopy());
        assertThatThrownBy(() -> validator.validate(root)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> validator.parse(" ".repeat(VisionResultValidator.MAX_BYTES + 1))).isInstanceOf(IllegalStateException.class);
    }
}
