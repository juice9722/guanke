import hashlib
from types import SimpleNamespace
from unittest.mock import Mock

import numpy as np
import pytest

from classroom_ai import expression


@pytest.fixture
def classifier(tmp_path, monkeypatch):
    path = tmp_path / "test.onnx"
    path.write_bytes(b"isolated model contract fixture, no weights")
    monkeypatch.setitem(
        expression.MODEL_CONTRACTS, "test", (224, hashlib.sha256(path.read_bytes()).hexdigest())
    )
    session = Mock()
    session.get_inputs.return_value = [
        SimpleNamespace(name="input", type="tensor(float)", shape=[None, 3, 224, 224])
    ]
    session.get_outputs.return_value = [SimpleNamespace(shape=[None, 8])]
    session.run.return_value = [np.asarray([[0, 0, 0, 0, 1000, 0, 0, 0]], dtype=float)]
    import onnxruntime as ort

    monkeypatch.setattr(ort, "InferenceSession", lambda *args, **kwargs: session)
    return expression.PretrainedExpression(path, "test"), session, path


@pytest.mark.parametrize(
    "box,score,valid",
    [
        ([0, 0, 31, 32], 0.9, False),
        ([0, 0, 31.9, 32], 0.9, False),
        ([0, 0, 32, 32], 0.5, True),
        ([0, 0, 33, 32], 0.499, False),
        ([-2, 0, 31, 32], 0.9, False),
        ([0, 0, 64, 64], 1.0, True),
        ([64, 0, 32, 32], 0.9, False),
        ([0, 0, np.nan, 32], 0.9, False),
        ([0, 0, np.inf, 32], 0.9, False),
        ([0, 0, 32], 0.9, False),
        ([0, 0, 32, 32], np.nan, False),
        ([0, 0, 32, 32], 1.1, False),
    ],
)
def test_native_size_confidence_and_clipping_boundaries(box, score, valid):
    frame = np.zeros((64, 64, 3), dtype=np.uint8)
    assert (expression.expression_crop(frame, box, score) is not None) == valid


@pytest.mark.parametrize("frame", [np.zeros((64, 64)), np.zeros((64, 64, 3))])
def test_invalid_image_contract_is_explicit(frame):
    with pytest.raises(ValueError, match="8-bit BGR"):
        expression.expression_crop(frame, [0, 0, 64, 64], 0.9)


def test_rgb_normalization_label_order_stable_softmax_and_no_learning_claim(classifier):
    model, session, _ = classifier
    frame = np.full((64, 64, 3), [0, 128, 255], dtype=np.uint8)
    result = model.analyze(frame, [0, 0, 64, 64], 0.9)
    tensor = session.run.call_args.args[1]["input"]
    np.testing.assert_allclose(
        tensor[0, :, 0, 0],
        ([1, 128 / 255, 0] - np.asarray([0.485, 0.456, 0.406])) / [0.229, 0.224, 0.225],
        rtol=1e-6,
    )
    assert tensor.dtype == np.float32 and tensor.shape == (1, 3, 224, 224)
    assert result["expression"] == "Happiness"
    assert result["expression_max_score"] == 1
    assert sum(result["expression_scores"].values()) == pytest.approx(1)
    assert "learning_state" not in result and "head_up" not in result
    assert list(result["expression_scores"]) == list(expression.EXPRESSION_NAMES)


def test_small_native_face_does_not_invoke_model(classifier):
    model, session, _ = classifier
    assert model.analyze(np.zeros((64, 64, 3), dtype=np.uint8), [0, 0, 31, 64], 0.9) is None
    session.run.assert_not_called()


@pytest.mark.parametrize(
    "logits", [np.ones((1, 7)), np.ones((8,)), np.full((1, 8), np.nan), np.full((1, 8), np.inf)]
)
def test_invalid_output_cannot_become_prediction(classifier, logits):
    model, session, _ = classifier
    session.run.return_value = [logits]
    with pytest.raises(RuntimeError, match="invalid logits"):
        model.analyze(np.zeros((64, 64, 3), dtype=np.uint8), [0, 0, 64, 64], 0.9)


def test_weight_and_graph_mismatch_fail_closed(classifier):
    _, session, path = classifier
    session.get_outputs.return_value = [SimpleNamespace(shape=[None, 7])]
    with pytest.raises(RuntimeError, match="contract mismatch"):
        expression.PretrainedExpression(path, "test")
    path.write_bytes(b"changed")
    with pytest.raises(RuntimeError, match="digest mismatch"):
        expression.PretrainedExpression(path, "test")
    with pytest.raises(ValueError, match="Unregistered"):
        expression.PretrainedExpression(path, "unregistered")
    with pytest.raises(FileNotFoundError):
        expression.PretrainedExpression(path.parent / "missing", "test")
