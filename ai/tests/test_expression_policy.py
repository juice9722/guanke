from types import SimpleNamespace
from unittest.mock import Mock

import numpy as np
import pytest

from classroom_ai.expression import EXPRESSION_NAMES
from classroom_ai.expression_analysis import ExpressionAnalysis
from classroom_ai.expression_policy import ExpressionThresholds, SelectiveExpression


def prediction(first=0.45, second=0.35):
    scores = [first, second] + [(1 - first - second) / 6] * 6
    return dict(
        expression=EXPRESSION_NAMES[int(np.argmax(scores))],
        expression_model="fixture",
        expression_scores=dict(zip(EXPRESSION_NAMES, scores, strict=True)),
        expression_max_score=max(scores),
    )


def test_inclusive_score_and_margin_boundaries_do_not_force_close_scores_to_a_label():
    thresholds = ExpressionThresholds()
    assert thresholds.accepts(prediction())
    assert not thresholds.accepts(prediction(0.45 - 1e-7, 0.34))
    assert not thresholds.accepts(prediction(0.45, 0.35 + 1e-7))
    assert not thresholds.accepts(prediction(0.30, 0.29))
    assert thresholds.accepts(prediction(0.8, 0.1))


@pytest.mark.parametrize("pixels", [47, 48, 49])
def test_native_pixels_are_checked_before_inference_and_after_clipping(pixels):
    model = SimpleNamespace(version="fixture", analyze=Mock(return_value=prediction(0.8, 0.1)))
    policy = SelectiveExpression(model)
    frame = np.zeros((80, 80, 3), dtype=np.uint8)
    result = policy.analyze(frame, [0, 0, pixels, 64], 0.9)
    assert (result is not None) == (pixels >= 48)
    assert model.analyze.call_count == int(pixels >= 48)
    model.analyze.reset_mock()
    assert policy.analyze(frame, [-2, 0, 47, 64], 0.9) is None
    model.analyze.assert_not_called()


def test_uncertain_result_has_no_label_scores_or_cross_frame_carryover():
    confident = prediction(0.8, 0.1)
    model = SimpleNamespace(
        version="fixture", analyze=Mock(side_effect=[confident, prediction(0.3, 0.29), None])
    )
    policy = SelectiveExpression(model)
    detector = SimpleNamespace(
        version="synthetic-detector",
        detect=lambda frame, **kwargs: [dict(bbox=[0, 0, 64, 64], confidence=0.9)],
    )
    service = ExpressionAnalysis(detector, policy)
    frame = np.zeros((64, 64, 3), dtype=np.uint8)
    first = service.analyze_frame(frame, 0, lambda: None)
    assert first[0]["quality"] == "CLASSIFIED"
    assert first[0]["expression_model"] == "fixture/near-v1"
    for seconds in (1, 2):
        rows = service.analyze_frame(frame, seconds, lambda: None)
        assert rows[0]["quality"] == "UNAVAILABLE"
        assert rows[0]["unavailable_reason"] == "INSUFFICIENT_EVIDENCE"
        assert not any(key.startswith("expression") for key in rows[0])
        result = service.result(rows)
        assert result["summary"]["detected_face_observations"] == 1
        assert result["summary"]["classified_face_observations"] == 0
        assert result["summary"]["coverage"] == 0
        assert sum(result["summary"]["counts"].values()) == 0
        assert result["prediction_policy"]["minimum_native_face_pixels"] == 48
        assert result["prediction_policy"]["calibrated"] is False
    assert confident["expression_model"] == "fixture"


@pytest.mark.parametrize(
    "change",
    [
        {"expression_scores": {}},
        {"expression_scores": None},
        {"expression_scores": dict.fromkeys(EXPRESSION_NAMES, np.nan)},
        {"expression_scores": dict.fromkeys(EXPRESSION_NAMES, 0.5)},
        {"expression_scores": dict.fromkeys(EXPRESSION_NAMES, [0.125])},
        {"expression": "Neutral"},
    ],
)
def test_invalid_model_result_is_failure_instead_of_silent_unknown(change):
    value = prediction(0.8, 0.1)
    value.update(change)
    with pytest.raises(RuntimeError):
        ExpressionThresholds().accepts(value)


@pytest.mark.parametrize(
    "arguments",
    [
        {"native_pixels": 31},
        {"native_pixels": 129},
        {"native_pixels": 48.0},
        {"minimum_score": np.nan},
        {"minimum_margin": -0.01},
        {"minimum_score": 1.01},
    ],
)
def test_invalid_policy_is_rejected(arguments):
    with pytest.raises(ValueError):
        ExpressionThresholds(**arguments)
