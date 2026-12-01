package edu.ustc.classroom;

import com.fasterxml.jackson.databind.ObjectMapper;

/** Explicit contract-valid fixtures, never results of real inference. */
public final class VisionFixtures {
    private VisionFixtures() { }
    public static String empty() { return observed(0, "synthetic"); }
    public static String threeClass() {
        var root = new ObjectMapper().createObjectNode().put("schema_version", "1.0").put("source", "VISION")
                .put("synthetic_test_fixture", true).put("sampled_frames", 3);
        var observations = root.putArray("observations");
        for (int frame = 0; frame < 3; frame++) {
            var item = observations.addObject().put("time_seconds", frame).put("track_id", 0).put("region", "1-1")
                    .put("quality", "VALID_FACE").putNull("head_up").putNull("features").putNull("learning_state");
            item.putArray("bbox").add(10).add(10).add(100).add(100);
        }
        root.putObject("summary").put("visible_observations", 3).put("valid_observations", 0).put("coverage", 0).putNull("head_up_rate");
        var analysis = root.putObject("three_class_analysis").put("scope", "TEMPORARY_FACE_TRACKS")
                .put("purpose", "SCRIPTED_DEMONSTRATION").put("model_version", "posed-three-class-finetune-v2/fold-1/F")
                .put("score_calibrated", false).put("student_identity", false).put("sampled_frames", 3)
                .put("minimum_native_face_pixels", 48).put("minimum_valid_frames", 2);
        var track = analysis.putArray("tracks").addObject().put("track_id", 0).put("region", "1-1")
                .put("valid_frames", 3).put("label", "engaged").putNull("unavailable_reason");
        track.putArray("bbox").add(10).add(10).add(100).add(100);
        track.putObject("scores").put("engaged", 0.7).put("confused", 0.2).put("bored", 0.1);
        analysis.putObject("summary").put("total_tracks", 1).put("classified_tracks", 1).put("unknown_tracks", 0).put("coverage", 1)
                .putObject("counts").put("engaged", 1).put("confused", 0).put("bored", 0).put("unknown", 0);
        return root.toString();
    }
    public static String observed(int people, String marker) {
        var mapper = new ObjectMapper();
        var root = mapper.createObjectNode().put("schema_version", "1.0").put("source", "VISION")
                .put("synthetic_test_fixture", true).put("fixture_note", marker).put("sampled_frames", 1);
        var observations = root.putArray("observations");
        for (int i = 0; i < people; i++) {
            var item = observations.addObject().put("time_seconds", 0).put("track_id", i).put("region", "1-1")
                    .put("quality", "FACE_UNAVAILABLE").putNull("head_up").putNull("features").putNull("learning_state");
            item.putArray("bbox").add(1).add(1).add(32).add(32);
        }
        var summary = root.putObject("summary").put("visible_observations", people).put("valid_observations", 0).putNull("head_up_rate");
        if (people == 0) { summary.putNull("coverage"); }
        else { summary.put("coverage", 0); }
        return root.toString();
    }
}
