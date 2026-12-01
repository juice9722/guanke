import hashlib
import json
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import Mock

import jsonschema
import numpy as np
import pytest

from classroom_ai import face_detection
from classroom_ai.app import configured_expressions, create_app
from classroom_ai.expression import EXPRESSION_NAMES
from classroom_ai.expression_analysis import ExpressionAnalysis
from classroom_ai.face_detection import ScrfdFaceDetector, suppress_overlaps
from classroom_ai.pipeline import VisionPipeline


@pytest.fixture
def detector(tmp_path, monkeypatch):
    import onnxruntime as ort

    path = tmp_path / "detector-fixture.onnx"
    path.write_bytes(b"synthetic detection tensor fixture")
    monkeypatch.setattr(
        face_detection, "SCRFD_SHA256", hashlib.sha256(path.read_bytes()).hexdigest()
    )
    session = Mock()
    session.get_inputs.return_value = [SimpleNamespace(name="input", type="tensor(float)")]
    session.get_outputs.return_value = list(range(9))
    outputs = []
    for dimensions in (1, 4, 10):
        outputs.extend(
            np.zeros((2 * (640 // stride) ** 2, dimensions), dtype=np.float32)
            for stride in (8, 16, 32)
        )
    session.run.return_value = outputs
    monkeypatch.setattr(ort, "InferenceSession", lambda *a, **kw: session)
    return ScrfdFaceDetector(path), session, outputs, path


def test_decode_known_anchor_color_and_native_scale(detector):
    model, session, outputs, _ = detector
    index = 2 * (10 * 80 + 10)
    outputs[0][index : index + 2] = [[0.9], [0.8]]
    outputs[3][index : index + 2] = 2
    outputs[6][index : index + 2] = [-1, -1, 1, -1, 0, 0, -0.8, 1, 0.8, 1]
    frame = np.full((640, 640, 3), [1, 2, 3], dtype=np.uint8)
    faces = model.detect(frame)
    assert len(faces) == 1
    np.testing.assert_allclose(faces[0]["bbox"], [64, 64, 96, 96])
    np.testing.assert_allclose(faces[0]["landmarks"][:3], [[72, 72], [88, 72], [80, 80]])
    tensor = session.run.call_args.args[1]["input"]
    np.testing.assert_allclose(tensor[0, :, 0, 0], (np.asarray([3, 2, 1]) - 127.5) / 128)
    smaller = model.detect(frame[::2, ::2])[0]
    np.testing.assert_allclose(smaller["bbox"], [32, 32, 48, 48])


def test_detector_empty_boundary_invalid_size_and_model_outputs(detector):
    model, session, outputs, path = detector
    frame = np.zeros((640, 640, 3), dtype=np.uint8)
    assert model.detect(frame) == []
    outputs[0][0] = 0.5
    outputs[3][0] = 1
    assert len(model.detect(frame)) == 1
    outputs[0][0] = 0.49999
    assert model.detect(frame) == []
    for invalid_score in (np.nan, np.inf, -0.1, 1.1):
        outputs[0][0] = invalid_score
        with pytest.raises(RuntimeError, match="invalid tensors"):
            model.detect(frame)
    session.run.return_value = []
    with pytest.raises(RuntimeError, match="count mismatch"):
        model.detect(frame)
    for invalid in (
        np.zeros((2, 2)),
        np.zeros((0, 2, 3), dtype=np.uint8),
        np.zeros((1, 2000, 3), dtype=np.uint8),
    ):
        with pytest.raises(ValueError):
            model.detect(invalid)
    session.get_outputs.return_value = []
    with pytest.raises(RuntimeError, match="contract mismatch"):
        ScrfdFaceDetector(path)
    path.write_bytes(b"changed")
    with pytest.raises(RuntimeError, match="digest mismatch"):
        ScrfdFaceDetector(path)


def test_nms_keeps_distinct_faces_and_caps_work():
    boxes = np.asarray([[0, 0, 20, 20], [0, 0, 20, 20], [50, 50, 60, 60]], dtype=float)
    assert suppress_overlaps(boxes, np.asarray([0.9, 0.8, 0.7])) == [0, 2]
    boxes = np.asarray([[i * 5, 0, i * 5 + 1, 1] for i in range(130)], dtype=float)
    assert len(suppress_overlaps(boxes, np.linspace(0.5, 1, 130))) == 120


class BodyFixture:
    def detect(self, frame):
        return [dict(bbox=[0, 0, 60, 60], face_box=None)]


class ClassifierFixture:
    version = "synthetic-test-only"

    def analyze(self, frame, box, confidence):
        if box[2] - box[0] < 32:
            return None
        return dict(
            expression="Neutral",
            expression_model=self.version,
            expression_max_score=1.0,
            expression_scores={name: float(name == "Neutral") for name in EXPRESSION_NAMES},
        )


def test_optional_branch_preserves_body_unknowns_and_separate_denominator(tmp_path):
    import cv2
    from fastapi.testclient import TestClient

    path = tmp_path / "frame.jpg"
    assert cv2.imwrite(str(path), np.zeros((64, 64, 3), dtype=np.uint8))
    detector = Mock()
    detector.version = "synthetic-detector"
    detector.detect.return_value = [
        dict(bbox=[0, 0, 40, 40], confidence=0.9),
        dict(bbox=[40, 40, 60, 60], confidence=0.9),
    ]
    expressions = ExpressionAnalysis(detector, ClassifierFixture())
    baseline = VisionPipeline(BodyFixture()).analyze(path)
    pipeline = VisionPipeline(BodyFixture(), expressions=expressions)
    result = pipeline.analyze(path)
    assert result["observations"] == baseline["observations"]
    assert result["summary"] == baseline["summary"]
    assert result["observations"][0]["learning_state"] is None
    expression = result["expression_analysis"]
    assert expression["scope"] == "DETECTED_FACE_OBSERVATIONS"
    assert expression["summary"]["coverage"] == 0.5
    assert expression["summary"]["detected_face_observations"] == 2
    assert expression["summary"]["classified_face_observations"] == 1
    assert expression["summary"]["counts"]["Neutral"] == 1
    assert "expression_scores" not in expression["observations"][1]
    assert not expression["student_identity"] and not expression["score_calibrated"]
    assert expression["model_version"] == "synthetic-detector+synthetic-test-only"
    with TestClient(create_app(pipeline, "fixture-token")) as client:
        response = client.post(
            "/v1/analyze",
            headers={"X-AI-Token": "fixture-token"},
            files={"file": ("frame.jpg", path.read_bytes())},
        )
        assert response.status_code == 200 and response.json()["capabilities"]["basic_expression"]
    detector.detect.return_value = []
    empty = pipeline.analyze(path)["expression_analysis"]
    assert empty["summary"]["coverage"] is None
    assert empty["summary"]["classified_face_observations"] == 0
    assert empty["observations"] == []
    assert "expression_analysis" not in baseline
    schema = json.loads(
        (Path(__file__).parents[2] / "docs/api/vision-result.schema.json").read_text()
    )
    jsonschema.validate(result, schema)
    expression["observations"][1]["expression_scores"] = {name: 0.125 for name in EXPRESSION_NAMES}
    with pytest.raises(jsonschema.ValidationError):
        jsonschema.validate(result, schema)


def test_expression_cap_deadline_and_failure_are_explicit():
    detector, classifier = Mock(), Mock()
    detector.detect.return_value = [dict(bbox=[0, 0, 32, 32], confidence=0.9)] * 121
    classifier.analyze.return_value = None
    branch = ExpressionAnalysis(detector, classifier)
    frame = np.zeros((64, 64, 3), dtype=np.uint8)
    assert len(branch.analyze_frame(frame, 0, lambda: None)) == 120
    with pytest.raises(TimeoutError):
        branch.analyze_frame(frame, 0, Mock(side_effect=TimeoutError("deadline")))
    classifier.analyze.side_effect = RuntimeError("model failure")
    with pytest.raises(RuntimeError, match="model failure"):
        branch.analyze_frame(frame, 0, lambda: None)


def test_expression_configuration_requires_both_models(monkeypatch, tmp_path):
    from classroom_ai import expression

    monkeypatch.delenv("SCRFD_MODEL", raising=False)
    monkeypatch.delenv("EXPRESSION_MODEL", raising=False)
    assert configured_expressions() is None
    monkeypatch.setenv("SCRFD_MODEL", str(tmp_path / "absent"))
    with pytest.raises(RuntimeError, match="both"):
        configured_expressions()
    monkeypatch.setenv("EXPRESSION_MODEL", "classifier")
    with pytest.raises(FileNotFoundError):
        configured_expressions()
    requested_sizes = []

    def configured_detector(path, input_size, layout):
        requested_sizes.append((input_size, layout))
        return "detector"

    monkeypatch.setattr(face_detection, "ScrfdFaceDetector", configured_detector)
    classifier = SimpleNamespace(version="synthetic-classifier")
    monkeypatch.setattr(expression, "PretrainedExpression", lambda path, name: classifier)
    monkeypatch.delenv("SCRFD_INPUT_SIZE", raising=False)
    monkeypatch.delenv("SCRFD_LAYOUT", raising=False)
    monkeypatch.delenv("EXPRESSION_PROFILE", raising=False)
    result = configured_expressions()
    assert result.detector == "detector" and result.classifier.model is classifier
    assert requested_sizes == [(480, "whole")]
    monkeypatch.setenv("SCRFD_INPUT_SIZE", "640")
    configured_expressions()
    assert requested_sizes == [(480, "whole"), (640, "whole")]
    monkeypatch.setenv("SCRFD_LAYOUT", "grid")
    configured_expressions()
    assert requested_sizes[-1] == (640, "grid")
    monkeypatch.setenv("SCRFD_INPUT_SIZE", "not-a-size")
    with pytest.raises(ValueError):
        configured_expressions()
    monkeypatch.setenv("SCRFD_INPUT_SIZE", "480")
    monkeypatch.setenv("EXPRESSION_PROFILE", "raw")
    assert configured_expressions().classifier is classifier
    monkeypatch.setenv("EXPRESSION_PROFILE", "unregistered")
    with pytest.raises(ValueError, match="EXPRESSION_PROFILE"):
        configured_expressions()


def test_deadline_includes_detector_work_when_no_bodies_are_returned(tmp_path, monkeypatch):
    import cv2

    from classroom_ai import pipeline

    path = tmp_path / "frame.jpg"
    assert cv2.imwrite(str(path), np.zeros((32, 32, 3), dtype=np.uint8))
    now = [0.0]
    monkeypatch.setattr(pipeline.time, "perf_counter", lambda: now[0])

    def detect(frame):
        now[0] = 2.0
        return []

    model = Mock()
    model.detect.side_effect = detect
    with pytest.raises(TimeoutError, match="time budget"):
        VisionPipeline(model, deadline_seconds=1).analyze(path)


@pytest.mark.parametrize("size", [480, 512])
def test_smaller_input_decodes_native_coordinates_and_rejects_wrong_stride_shape(detector, size):
    _, session, _, path = detector
    model = ScrfdFaceDetector(path, input_size=size)
    outputs = [
        np.zeros((2 * (size // stride) ** 2, dimensions), dtype=np.float32)
        for dimensions in (1, 4, 10)
        for stride in (8, 16, 32)
    ]
    index = 2 * (10 * (size // 8) + 10)
    outputs[0][index] = 0.9
    outputs[3][index] = 2
    session.run.return_value = outputs
    face = model.detect(np.zeros((size * 2, size * 2, 3), dtype=np.uint8))[0]
    np.testing.assert_allclose(face["bbox"], [128, 128, 192, 192])
    assert session.run.call_args.args[1]["input"].shape == (1, 3, size, size)
    assert model.version == f"scrfd-10g/{size}"
    outputs[0] = np.zeros((2 * (640 // 8) ** 2, 1), dtype=np.float32)
    with pytest.raises(RuntimeError, match="invalid tensors"):
        model.detect(np.zeros((size, size, 3), dtype=np.uint8))


@pytest.mark.parametrize("size", [0, 479, 481, 513, 1024, "480", 480.0, True, None])
def test_detector_rejects_unvalidated_input_sizes_before_loading_weights(size, tmp_path):
    with pytest.raises(ValueError, match="input size"):
        ScrfdFaceDetector(tmp_path / "absent.onnx", input_size=size)


@pytest.mark.parametrize(
    "width,height,expected",
    [(639, 639, 1), (640, 640, 1), (641, 640, 2), (640, 641, 2), (641, 641, 4)],
)
def test_grid_splits_only_axes_larger_than_input_and_bounds_inference(
    detector, width, height, expected
):
    _, _, _, path = detector
    model = ScrfdFaceDetector(path, layout="grid")
    model._detect_tile = Mock(return_value=[])
    frame = np.zeros((height, width, 3), dtype=np.uint8)
    assert model.detect(frame) == []
    assert model._detect_tile.call_count == expected
    assert model.version == "scrfd-10g/grid-v1"
    for call in model._detect_tile.call_args_list:
        tile = call.args[0]
        assert tile.shape[0] == (height if height <= 640 else (height * 3 + 4) // 5)
        assert tile.shape[1] == (width if width <= 640 else (width * 3 + 4) // 5)


def test_grid_restores_original_box_and_landmarks_and_deduplicates_overlap(detector):
    _, _, _, path = detector
    model = ScrfdFaceDetector(path, layout="grid")
    proposals = []
    for left, top, score in [(0, 0, 0.7), (400, 0, 0.9), (0, 400, 0.8), (400, 400, 0.6)]:
        proposals.append(
            [
                dict(
                    bbox=[500 - left, 500 - top, 550 - left, 550 - top],
                    confidence=score,
                    landmarks=[[510 - left, 510 - top]] * 5,
                )
            ]
        )
    proposals[0].append(dict(bbox=[10, 10, 40, 40], confidence=0.95, landmarks=[[20, 20]] * 5))
    model._detect_tile = Mock(side_effect=proposals)
    frame = np.full((1000, 1000, 3), 17, dtype=np.uint8)
    faces = model.detect(frame)
    assert len(faces) == 2
    assert faces[0]["bbox"] == [10, 10, 40, 40]
    assert faces[1]["bbox"] == [500, 500, 550, 550]
    assert faces[1]["confidence"] == 0.9
    assert faces[1]["landmarks"] == [[510, 510]] * 5
    assert proposals[1][0]["bbox"] == [100, 500, 150, 550]
    assert np.all(frame == 17)


def test_grid_rejects_padding_centers_and_caps_total_faces(detector):
    _, _, _, path = detector
    model = ScrfdFaceDetector(path, layout="grid")
    model._detect_tile = Mock(
        return_value=[dict(bbox=[590, 100, 610, 120], confidence=0.99, landmarks=[[600, 110]] * 5)]
    )
    frame = np.zeros((1000, 1000, 3), dtype=np.uint8)
    assert model.detect(frame) == []
    proposals = [
        dict(bbox=[i * 5, 0, i * 5 + 1, 1], confidence=0.9, landmarks=[[i * 5, 0]] * 5)
        for i in range(80)
    ]
    model._detect_tile = Mock(return_value=proposals)
    assert len(model.detect(frame)) == 120


def test_grid_stops_between_tiles_and_never_turns_failure_into_partial_success(detector):
    _, _, _, path = detector
    model = ScrfdFaceDetector(path, layout="grid")
    model._detect_tile = Mock(return_value=[])
    deadline = Mock(side_effect=[None, None, TimeoutError("deadline")])
    frame = np.zeros((1000, 1000, 3), dtype=np.uint8)
    with pytest.raises(TimeoutError, match="deadline"):
        model.detect(frame, check_deadline=deadline)
    assert model._detect_tile.call_count == 1
    model._detect_tile = Mock(side_effect=RuntimeError("detector failed"))
    with pytest.raises(RuntimeError, match="detector failed"):
        model.detect(frame)
    assert model._detect_tile.call_count == 1


@pytest.mark.parametrize("layout", [None, "auto", "GRID", True])
def test_invalid_layout_is_rejected_before_loading_weights(layout, tmp_path):
    with pytest.raises(ValueError, match="layout"):
        ScrfdFaceDetector(tmp_path / "absent.onnx", layout=layout)


def test_grid_retains_small_faces_in_unknown_denominator_without_upsampling(detector, tmp_path):
    import cv2

    from classroom_ai.expression_policy import SelectiveExpression

    _, _, _, path = detector
    model = ScrfdFaceDetector(path, layout="grid")
    model._detect_tile = Mock(
        return_value=[dict(bbox=[10, 10, 30, 30], confidence=0.9, landmarks=[[20, 20]] * 5)]
    )
    classifier = SimpleNamespace(version="synthetic-classifier", analyze=Mock())
    branch = ExpressionAnalysis(model, SelectiveExpression(classifier))
    rows = branch.analyze_frame(np.zeros((1000, 1000, 3), dtype=np.uint8), 0, lambda: None)
    result = branch.result(rows)
    assert len(rows) == 4 and all(row["quality"] == "UNAVAILABLE" for row in rows)
    assert result["summary"]["detected_face_observations"] == 4
    assert result["summary"]["coverage"] == 0
    classifier.analyze.assert_not_called()
    source = tmp_path / "synthetic-grid.jpg"
    assert cv2.imwrite(str(source), np.zeros((1000, 1000, 3), dtype=np.uint8))
    baseline = VisionPipeline(BodyFixture()).analyze(source)
    combined = VisionPipeline(BodyFixture(), expressions=branch).analyze(source)
    assert combined["observations"] == baseline["observations"]
    assert combined["summary"] == baseline["summary"]
    assert combined["expression_analysis"]["summary"]["detected_face_observations"] == 4
    assert combined["expression_analysis"]["model_version"].startswith("scrfd-10g/grid-v1+")
    schema = json.loads(
        (Path(__file__).parents[2] / "docs/api/vision-result.schema.json").read_text()
    )
    jsonschema.validate(combined, schema)
