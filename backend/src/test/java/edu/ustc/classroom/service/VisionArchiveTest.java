package edu.ustc.classroom.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class VisionArchiveTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final VisionArchive archive = new VisionArchive(mapper);
    @Test void retainsOnlyNumericAnonymousTotalsAndFixtureMarker() throws Exception {
        String raw = "{\"summary\":{\"visible_observations\":7,\"coverage\":null,\"person\":\"private\"},"
                + "\"observations\":[{\"track_id\":3,\"features\":[1,2]}],\"synthetic_test_fixture\":true}";
        String result = archive.anonymize(raw);
        assertThat(result).doesNotContain("private", "features", "track_id", "person");
        var json = mapper.readTree(result);
        assertThat(json.path("summary").path("visible_observations").asLong()).isEqualTo(7);
        assertThat(json.path("summary").path("coverage").isNull()).isTrue();
        assertThat(json.path("synthetic_test_fixture").asBoolean()).isTrue();
        assertThat(json.path("observations")).isEmpty();
    }
    @Test void malformedOrOversizedOldResultsDoNotBlockErasureOrLeakTheirText() throws Exception {
        for (String raw : java.util.List.of("broken-private-text", "private".repeat(1_200_000))) {
            var json = mapper.readTree(archive.anonymize(raw));
            assertThat(json.path("privacy_state").asText()).isEqualTo("ANONYMIZED");
            assertThat(json.path("summary")).isEmpty();
            assertThat(json.path("observations")).isEmpty();
        }
    }
    @Test void absentResultsStayAbsentAndTextMasqueradingAsTotalsIsRemoved() throws Exception {
        assertThat(archive.anonymize(null)).isNull();
        var json = mapper.readTree(archive.anonymize("{\"summary\":{\"coverage\":\"private-name\"}}"));
        assertThat(json.path("summary")).isEmpty();
    }
    @Test void newExpressionBranchDoesNotSurviveAccountErasure() throws Exception {
        String raw = """
                {"summary":{"visible_observations":2,"head_up_rate":null},
                 "observations":[],
                 "expression_analysis":{"scope":"DETECTED_FACE_OBSERVATIONS",
                   "observations":[{"bbox":[1,2,3,4],"expression":"Neutral",
                                    "expression_scores":{"Neutral":0.9}}],
                   "summary":{"classified_face_observations":1}}}
                """;
        var json = mapper.readTree(archive.anonymize(raw));
        assertThat(json.has("expression_analysis")).isFalse();
        assertThat(json.toString()).doesNotContain("bbox", "expression_scores", "Neutral");
        assertThat(json.path("summary").path("visible_observations").asLong()).isEqualTo(2);
        assertThat(json.path("summary").path("head_up_rate").isNull()).isTrue();
    }
}
