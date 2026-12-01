import io

import numpy as np
import pytest
from fastapi.testclient import TestClient
from PIL import Image

from classroom_ai.app import create_app
from classroom_ai.features import FRAME_FEATURES, window_features
from classroom_ai.pipeline import (
    CentroidTracker,
    InvalidMediaError,
    ModelUnavailableError,
    VisionPipeline,
    sampled_frames,
    summary,
)


class TestDetector:
    def detect(self, frame):
        return [{"bbox": [10, 10, 80, 90], "face_box": None}]


def jpeg_bytes():
    stream = io.BytesIO()
    Image.new("RGB", (100, 100), "white").save(stream, format="JPEG")
    return stream.getvalue()


def test_unknown_is_not_zero():
    assert summary([])["head_up_rate"] is None
    result = summary([{"head_up": None}, {"head_up": True}, {"head_up": False}])
    assert result["coverage"] == pytest.approx(2 / 3)
    assert result["head_up_rate"] == 0.5


def test_single_image_cannot_predict_temporal_learning(tmp_path):
    path = tmp_path / "frame.jpg"
    path.write_bytes(jpeg_bytes())
    result = VisionPipeline(TestDetector()).analyze(path)
    assert result["summary"]["visible_observations"] == 1
    assert result["observations"][0]["learning_state"] is None
    assert result["capabilities"]["head_pose_calibrated"] is False


def test_missing_models_are_explicit(tmp_path):
    with pytest.raises(ModelUnavailableError):
        VisionPipeline().analyze(tmp_path / "missing.jpg")


def test_bad_image_is_rejected(tmp_path):
    path = tmp_path / "bad.jpg"
    path.write_bytes(b"not-an-image")
    with pytest.raises(InvalidMediaError):
        list(sampled_frames(path))


def test_tracker_never_reuses_one_track_twice():
    tracker = CentroidTracker()
    assert tracker.assign([(0.2, 0.2)]) == [0]
    assigned = tracker.assign([(0.21, 0.2), (0.22, 0.2)])
    assert len(set(assigned)) == 2
    tracker.assign([])
    assert tracker.assign([(0.21, 0.2)])[0] not in assigned


def test_tracker_preserves_two_feasible_tracks_when_nearest_first_would_break_one():
    tracker = CentroidTracker()
    assert tracker.assign([(0.2, 0.2), (0.3, 0.2)]) == [0, 1]
    # Both old tracks have a feasible successor; the first detection is ambiguous.
    assert tracker.assign([(0.26, 0.2), (0.34, 0.2)]) == [0, 1]


def test_tracker_displacement_gate_is_strict_and_empty_frame_breaks_continuity():
    tracker = CentroidTracker()
    tracker.assign([(0.0, 0.0)])
    assert tracker.assign([(0.08, 0.0)]) == [1]
    assert tracker.assign([]) == []
    assert tracker.assign([(0.08, 0.0)]) == [2]


def test_features_need_duration_and_finite_values():
    observations = [
        {"time_seconds": second, **dict.fromkeys(FRAME_FEATURES, 1.0)} for second in range(10)
    ]
    vector = window_features(observations)
    assert vector == [1.0] * len(FRAME_FEATURES) + [0.0] * len(FRAME_FEATURES)
    assert window_features(observations[:3]) is None
    observations[0]["pitch"] = np.nan
    assert window_features(observations) is None


def test_api_auth_empty_bad_and_valid_upload():
    with TestClient(create_app(VisionPipeline(TestDetector()), "test-token")) as client:
        assert client.get("/health").json()["pose_ready"]
        assert (
            client.post("/v1/analyze", files={"file": ("a.jpg", jpeg_bytes())}).status_code == 401
        )
        headers = {"X-AI-Token": "test-token"}
        assert (
            client.post("/v1/analyze", headers=headers, files={"file": ("a.jpg", b"")}).status_code
            == 400
        )
        assert (
            client.post(
                "/v1/analyze", headers=headers, files={"file": ("a.jpg", b"invalid")}
            ).status_code
            == 422
        )
        response = client.post(
            "/v1/analyze", headers=headers, files={"file": ("a.jpg", jpeg_bytes())}
        )
        assert response.status_code == 200
        assert response.json()["source"] == "VISION"


def test_api_unavailable_does_not_produce_fake_success():
    with TestClient(create_app(VisionPipeline(), "test-token")) as client:
        response = client.post(
            "/v1/analyze",
            headers={"X-AI-Token": "test-token"},
            files={"file": ("a.jpg", jpeg_bytes())},
        )
        assert response.status_code == 503


def test_timeout_releases_worker(tmp_path):
    path = tmp_path / "frame.jpg"
    path.write_bytes(jpeg_bytes())
    with pytest.raises(TimeoutError):
        VisionPipeline(TestDetector(), deadline_seconds=-1).analyze(path)
