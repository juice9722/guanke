package edu.ustc.classroom.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import edu.ustc.classroom.VisionFixtures;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ThreeClassAnalysisTest {
    private final ObjectMapper json = new ObjectMapper();
    private final VisionResultValidator validator = new VisionResultValidator(json, new BasicExpressionResult(json));
    private ObjectNode fixture() throws Exception { return (ObjectNode) json.readTree(VisionFixtures.threeClass()); }
    @Test void acceptsClassifiedResultWithNoFabricatedLegacyMeasurements() {
        assertThatCode(() -> validator.parse(VisionFixtures.threeClass())).doesNotThrowAnyException();
    }
    @ParameterizedTest
    @CsvSource({"/three_class_analysis/scope,'\"STUDENT_IDENTITY\"'", "/three_class_analysis/score_calibrated,true",
            "/three_class_analysis/student_identity,true", "/three_class_analysis/sampled_frames,2",
            "/three_class_analysis/minimum_valid_frames,1", "/three_class_analysis/minimum_native_face_pixels,16",
            "/three_class_analysis/tracks/0/label,'\"happy\"'", "/three_class_analysis/tracks/0/valid_frames,1",
            "/three_class_analysis/tracks/0/track_id,3", "/three_class_analysis/tracks/0/region,'\"3-0\"'",
            "/three_class_analysis/tracks/0/bbox,'[1,1,0,0]'", "/three_class_analysis/tracks/0/scores/engaged,0.1",
            "/three_class_analysis/tracks/0/scores/confused,-0.1", "/three_class_analysis/tracks/0/scores,null",
            "/three_class_analysis/tracks/0/unavailable_reason,'\"MISSING\"'", "/three_class_analysis/summary/counts/engaged,2",
            "/three_class_analysis/summary/total_tracks,2", "/three_class_analysis/summary/unknown_tracks,1",
            "/three_class_analysis/summary/classified_tracks,0", "/three_class_analysis/summary/coverage,0.5",
            "/three_class_analysis/tracks,null", "/three_class_analysis/summary,null", "/three_class_analysis,null",
            "/observations/0/features,'[1]'", "/observations/0/head_up,true"})
    void rejectsBoundaryAndConsistencyViolations(String pointer, String replacement) throws Exception {
        var root = fixture();
        int split = pointer.lastIndexOf('/');
        ((ObjectNode) root.at(pointer.substring(0, split))).set(pointer.substring(split + 1), json.readTree(replacement));
        assertThatThrownBy(() -> validator.validate(root)).isInstanceOf(IllegalStateException.class);
    }
    @Test void rejectsDuplicateOrUnobservedTracks() throws Exception {
        var root = fixture();
        var tracks = (ArrayNode) root.at("/three_class_analysis/tracks");
        tracks.add(tracks.get(0).deepCopy());
        assertThatThrownBy(() -> validator.validate(root)).isInstanceOf(IllegalStateException.class);
        tracks.remove(1);
        ((ArrayNode) root.path("observations")).removeAll();
        assertThatThrownBy(() -> validator.validate(root)).isInstanceOf(IllegalStateException.class);
    }
    @Test void preservesUnknownWhenNoNativeSizeFacesAreUsable() throws Exception {
        var root = fixture();
        for (var observation : root.path("observations")) { ((ObjectNode) observation).put("quality", "FACE_UNAVAILABLE"); }
        var track = (ObjectNode) root.at("/three_class_analysis/tracks/0");
        track.put("valid_frames", 0).put("label", "unknown").putNull("scores").put("unavailable_reason", "INSUFFICIENT_VALID_FRAMES");
        var summary = (ObjectNode) root.at("/three_class_analysis/summary");
        summary.put("classified_tracks", 0).put("unknown_tracks", 1).put("coverage", 0);
        ((ObjectNode) summary.path("counts")).put("engaged", 0).put("unknown", 1);
        assertThatCode(() -> validator.validate(root)).doesNotThrowAnyException();
        track.putObject("scores").put("bored", 1);
        assertThatThrownBy(() -> validator.validate(root)).isInstanceOf(IllegalStateException.class);
    }
    @Test void emptyDetectionHasNoCoverageDenominator() throws Exception {
        var root = fixture();
        ((ArrayNode) root.path("observations")).removeAll();
        ((ObjectNode) root.path("summary")).put("visible_observations", 0).putNull("coverage");
        ((ArrayNode) root.at("/three_class_analysis/tracks")).removeAll();
        var summary = (ObjectNode) root.at("/three_class_analysis/summary");
        summary.put("total_tracks", 0).put("classified_tracks", 0).putNull("coverage");
        ((ObjectNode) summary.path("counts")).put("engaged", 0);
        assertThatCode(() -> validator.validate(root)).doesNotThrowAnyException();
        summary.put("coverage", 0);
        assertThatThrownBy(() -> validator.validate(root)).isInstanceOf(IllegalStateException.class);
    }
}
