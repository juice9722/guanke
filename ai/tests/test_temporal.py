import cv2
import numpy as np
import pytest

from classroom_ai.features import FRAME_FEATURES
from classroom_ai.pipeline import InvalidMediaError, VisionPipeline, sampled_frames
from classroom_ai.pose import RtmoDetector


class FixedPerson:
    def detect(self, frame):
        return [{"bbox": [10, 10, 80, 90]}]


class MeasuredFace:
    def analyze(self, frame, person):
        return {**dict.fromkeys(FRAME_FEATURES, 0.0), "pitch": 5.0, "yaw": 10.0}


def write_video(path, duration):
    writer = cv2.VideoWriter(str(path), cv2.VideoWriter_fourcc(*"mp4v"), 10, (100, 100))
    assert writer.isOpened()
    for _ in range(duration * 10):
        writer.write(np.zeros((100, 100, 3), dtype=np.uint8))
    writer.release()


def test_video_sampling_and_calibrated_window(tmp_path):
    path = tmp_path / "ten-seconds.mp4"
    write_video(path, 10)
    frames = list(sampled_frames(path))
    assert [timestamp for timestamp, _ in frames] == list(range(10))
    calibration = {"pitch_zero": 5, "yaw_zero": 10, "pitch_limit": 15, "yaw_limit": 20}
    result = VisionPipeline(FixedPerson(), MeasuredFace(), calibration=calibration).analyze(path)
    assert result["summary"]["head_up_rate"] == 1
    assert result["summary"]["coverage"] == 1
    assert len({observation["track_id"] for observation in result["observations"]}) == 1
    assert sum(observation["features"] is not None for observation in result["observations"]) == 1
    assert all(observation["learning_state"] is None for observation in result["observations"])
    calibration["pitch_zero"] = 40
    assert (
        VisionPipeline(FixedPerson(), MeasuredFace(), calibration=calibration).analyze(path)[
            "summary"
        ]["head_up_rate"]
        == 0
    )


def test_unavailable_last_face_does_not_receive_a_window_prediction(monkeypatch):
    class FaceWithLastSampleMissing:
        def analyze(self, frame, person):
            return dict.fromkeys(FRAME_FEATURES, 1.0) if int(frame[0, 0, 0]) < 9 else None

    class WindowModel:
        version = "synthetic-window-test"

        def predict(self, features):
            return {"engagement": 1.0}

    monkeypatch.setattr(
        "classroom_ai.pipeline.sampled_frames",
        lambda _: ((float(i), np.full((100, 100, 3), i, dtype=np.uint8)) for i in range(10)),
    )
    result = VisionPipeline(FixedPerson(), FaceWithLastSampleMissing(), WindowModel()).analyze(
        None
    )
    unavailable = result["observations"][-1]
    assert unavailable["quality"] == "FACE_UNAVAILABLE"
    assert unavailable["features"] is None and unavailable["learning_state"] is None
    measured_window = result["observations"][-2]
    assert measured_window["time_seconds"] == 8
    assert measured_window["features"] is not None
    assert measured_window["learning_state"] == {"engagement": 1.0}


def test_bad_and_overlong_video_rejected(tmp_path):
    path = tmp_path / "invalid.mp4"
    path.write_bytes(b"invalid")
    with pytest.raises(InvalidMediaError):
        list(sampled_frames(path))
    write_video(path, 61)
    with pytest.raises(InvalidMediaError, match="60 seconds"):
        list(sampled_frames(path))


def test_pose_output_filters_low_confidence_and_clips_to_image():
    detector = RtmoDetector.__new__(RtmoDetector)
    points = np.full((2, 17, 2), 5.0)
    scores = np.ones((2, 17))
    scores[1] = 0.1
    detector.model = lambda _: (points, scores)
    people = detector.detect(np.zeros((100, 100, 3), dtype=np.uint8))
    assert len(people) == 1
    assert people[0]["bbox"] == [0, 0, 17, 17]
    assert people[0]["face_box"][0] == 0


def test_cuda_request_never_silently_falls_back_to_cpu(tmp_path, monkeypatch):
    import onnxruntime
    import rtmlib

    monkeypatch.setattr(onnxruntime, "get_available_providers", lambda: ["CPUExecutionProvider"])
    with pytest.raises(RuntimeError, match="CUDA provider is unavailable"):
        RtmoDetector(tmp_path / "weights.onnx", "cuda:0")
    monkeypatch.setattr(onnxruntime, "get_available_providers", lambda: ["CUDAExecutionProvider"])
    monkeypatch.setattr(onnxruntime, "preload_dlls", lambda **kwargs: None)

    class FailedCudaModel:
        def __init__(self, *args, **kwargs):
            self.session = self

        def get_providers(self):
            return ["CPUExecutionProvider"]

    monkeypatch.setattr(rtmlib, "RTMO", FailedCudaModel)
    with pytest.raises(RuntimeError, match="session initialization failed"):
        RtmoDetector(tmp_path / "weights.onnx", "cuda:0")
