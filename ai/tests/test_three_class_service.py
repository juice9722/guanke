import io
from pathlib import Path

import numpy as np
import pytest
from fastapi.testclient import TestClient
from PIL import Image

from classroom_ai.app import configured_pipeline, create_app
from classroom_ai.pipeline import InvalidMediaError
from classroom_ai.three_class import (
    FrozenClipClassifier,
    ThreeClassPipeline,
    checked_box,
    clip_frames,
)


class Detector:
    def __init__(self, proposals=None):
        self.proposals = proposals if proposals is not None else [
            {"bbox": [10, 10, 70, 70], "confidence": 0.9},
            {"bbox": [100, 10, 130, 40], "confidence": 0.9},
        ]

    def detect(self, frame, deadline):
        deadline()
        return self.proposals


class Classifier:
    def predict(self, frames):
        assert frames.dtype == np.float32 and len(frames) == 3
        return {"engaged": 0.7, "confused": 0.2, "bored": 0.1}


def frames(monkeypatch, count=3):
    monkeypatch.setattr(
        "classroom_ai.three_class.clip_frames",
        lambda path, check: ((float(i), np.zeros((200, 200, 3), np.uint8)) for i in range(count)),
    )


def test_real_frame_gate_unknown_denominators_and_independent_semantics(monkeypatch):
    frames(monkeypatch)
    result = ThreeClassPipeline(Detector(), Classifier()).analyze(Path("fixture.mp4"))
    analysis = result["three_class_analysis"]
    assert analysis["summary"] == {
        "total_tracks": 2, "classified_tracks": 1, "unknown_tracks": 1, "coverage": 0.5,
        "counts": {"engaged": 1, "confused": 0, "bored": 0, "unknown": 1},
    }
    assert analysis["tracks"][1]["valid_frames"] == 0
    assert analysis["tracks"][1]["scores"] is None
    assert all(row["head_up"] is None and row["learning_state"] is None
               and row["features"] is None for row in result["observations"])
    assert result["summary"]["head_up_rate"] is None
    assert result["capabilities"]["learning_state"] is False
    assert analysis["student_identity"] is False


def test_single_image_has_detection_but_no_temporal_classification(tmp_path):
    image = tmp_path / "image.jpg"
    Image.new("RGB", (200, 200)).save(image)
    result = ThreeClassPipeline(Detector(), Classifier()).analyze(image)
    analysis = result["three_class_analysis"]
    assert result["sampled_frames"] == 1
    assert analysis["summary"]["classified_tracks"] == 0
    assert analysis["summary"]["unknown_tracks"] == 2
    assert analysis["tracks"][0]["valid_frames"] == 1


def test_no_detections_has_null_coverage(monkeypatch):
    frames(monkeypatch)
    result = ThreeClassPipeline(Detector([]), Classifier()).analyze(Path("fixture.mp4"))
    assert result["three_class_analysis"]["summary"]["coverage"] is None
    assert result["observations"] == []


def test_configured_missing_model_is_health_unavailable_not_legacy(monkeypatch, tmp_path):
    monkeypatch.setenv("AI_PIPELINE", "posed-three-class")
    monkeypatch.setenv("SCRFD_MODEL", str(tmp_path / "absent.onnx"))
    pipeline = configured_pipeline()
    stream = io.BytesIO()
    Image.new("RGB", (100, 100)).save(stream, "JPEG")
    with TestClient(create_app(pipeline, "test")) as client:
        health = client.get("/health").json()
        assert health["status"] == "unavailable" and not health["three_class_ready"]
        response = client.post("/v1/analyze", headers={"X-AI-Token": "test"},
                               files={"file": ("input.jpg", stream.getvalue())})
        assert response.status_code == 503


def test_unrecognized_pipeline_and_untrusted_model_fail_closed(monkeypatch, tmp_path):
    monkeypatch.setenv("AI_PIPELINE", "typo")
    with pytest.raises(ValueError, match="AI_PIPELINE"):
        configured_pipeline()
    backbone = tmp_path / "untrusted.pt"
    backbone.write_bytes(b"not trusted TorchScript")
    with pytest.raises(RuntimeError, match="digest mismatch"):
        FrozenClipClassifier(backbone, tmp_path / "head.npz")
    with pytest.raises(ValueError, match="AI_DEVICE"):
        FrozenClipClassifier(backbone, tmp_path / "head.npz", "anything")


@pytest.mark.parametrize("scores", [
    {"engaged": np.nan, "confused": 0, "bored": 0},
    {"engaged": 0.1, "confused": 0.1, "bored": 0.1},
    {"engaged": 1.5, "confused": -0.5, "bored": 0},
    {"Happiness": 1},
])
def test_invalid_classifier_output_is_failure_not_success(monkeypatch, scores):
    frames(monkeypatch)

    class BrokenClassifier:
        def predict(self, frames):
            return scores

    with pytest.raises(RuntimeError, match="Three-class"):
        ThreeClassPipeline(Detector(), BrokenClassifier()).analyze(Path("fixture.mp4"))


def test_deadline_and_proposal_count_are_bounded(monkeypatch):
    frames(monkeypatch)
    with pytest.raises(ValueError, match="deadline"):
        ThreeClassPipeline(deadline_seconds=101)
    with pytest.raises(TimeoutError):
        ThreeClassPipeline(Detector(), Classifier(), 1e-12).analyze(Path("fixture.mp4"))
    with pytest.raises(RuntimeError, match="proposal bound"):
        ThreeClassPipeline(Detector([{}] * 121), Classifier()).analyze(Path("fixture.mp4"))


def test_detection_boxes_are_clipped_but_invalid_numbers_rejected():
    assert checked_box({"bbox": [-1, -2, 80, 90], "confidence": 1}, 60, 70) == [0, 0, 60, 70]
    assert checked_box({"bbox": [20, 30, 10, 10], "confidence": 1}, 60, 70) is None
    with pytest.raises(RuntimeError, match="invalid proposal"):
        checked_box({"bbox": [0, 0, np.nan, 90], "confidence": 1}, 60, 70)


def test_video_sampling_uses_distinct_frozen_fractions_and_bounds(monkeypatch):
    import cv2

    class Capture:
        count = 100
        fps = 25
        positions = []
        released = False

        def get(self, property_id):
            return {cv2.CAP_PROP_FPS: self.fps, cv2.CAP_PROP_FRAME_COUNT: self.count,
                    cv2.CAP_PROP_FRAME_WIDTH: 200, cv2.CAP_PROP_FRAME_HEIGHT: 200}[property_id]

        def isOpened(self):
            return True

        def set(self, key, index):
            self.positions.append(index)

        def read(self):
            return True, np.zeros((200, 200, 3), np.uint8)

        def release(self):
            self.released = True

    capture = Capture()
    monkeypatch.setattr("classroom_ai.three_class.cv2.VideoCapture", lambda path: capture)
    selected = list(clip_frames(Path("test.mp4"), lambda: None))
    assert capture.positions == [15, 50, 84]
    assert [row[0] for row in selected] == [0.6, 2, 3.36]
    assert capture.released
    capture.count = 1600
    with pytest.raises(InvalidMediaError, match="60 seconds"):
        list(clip_frames(Path("test.mp4"), lambda: None))
    capture.count = 2
    with pytest.raises(InvalidMediaError, match="metadata"):
        list(clip_frames(Path("test.mp4"), lambda: None))


def test_missed_frame_breaks_track_continuity(monkeypatch):
    frames(monkeypatch)

    class IntermittentDetector(Detector):
        call = 0

        def detect(self, frame, deadline):
            self.call += 1
            return [] if self.call == 2 else self.proposals

    result = ThreeClassPipeline(IntermittentDetector(), Classifier()).analyze(Path("fixture.mp4"))
    assert result["three_class_analysis"]["summary"]["total_tracks"] == 4
    assert result["three_class_analysis"]["summary"]["classified_tracks"] == 0
