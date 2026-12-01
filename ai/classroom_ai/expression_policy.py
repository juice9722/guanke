"""Selective near-face expression output; rejected evidence stays unknown."""

from dataclasses import dataclass

import numpy as np

from classroom_ai.expression import EXPRESSION_NAMES, expression_crop


@dataclass(frozen=True)
class ExpressionThresholds:
    native_pixels: int = 48
    minimum_score: float = 0.45
    minimum_margin: float = 0.10

    def __post_init__(self):
        if type(self.native_pixels) is not int or not 32 <= self.native_pixels <= 128:
            raise ValueError("Native face threshold must be between 32 and 128 pixels")
        values = [self.minimum_score, self.minimum_margin]
        if not np.isfinite(values).all() or not all(0 <= value <= 1 for value in values):
            raise ValueError("Expression thresholds must be finite values between zero and one")

    def accepts(self, result: dict) -> bool:
        scores = result.get("expression_scores", {})
        if not isinstance(scores, dict) or set(scores) != set(EXPRESSION_NAMES):
            raise RuntimeError("Expression score labels mismatch")
        values = np.asarray([scores[name] for name in EXPRESSION_NAMES], dtype=float)
        if (
            values.shape != (len(EXPRESSION_NAMES),)
            or not np.isfinite(values).all()
            or (values < 0).any()
            or (values > 1).any()
            or not np.isclose(values.sum(), 1, atol=1e-6, rtol=0)
            or result.get("expression") != EXPRESSION_NAMES[int(values.argmax())]
        ):
            raise RuntimeError("Expression scores are invalid or inconsistent")
        ranked = np.sort(values)
        # Allow floating-point roundoff at the two inclusive decision boundaries.
        return (
            ranked[-1] + 1e-12 >= self.minimum_score
            and ranked[-1] - ranked[-2] + 1e-12 >= self.minimum_margin
        )


class SelectiveExpression:
    def __init__(self, model, thresholds: ExpressionThresholds | None = None):
        self.model = model
        self.thresholds = thresholds or ExpressionThresholds()
        self.version = model.version + "/near-v1"
        self.policy = dict(
            name="near-v1",
            minimum_native_face_pixels=self.thresholds.native_pixels,
            minimum_score=self.thresholds.minimum_score,
            minimum_margin=self.thresholds.minimum_margin,
            calibrated=False,
        )

    def analyze(self, frame, box, confidence: float) -> dict | None:
        crop = expression_crop(frame, box, confidence)
        if crop is None or min(crop.shape[:2]) < self.thresholds.native_pixels:
            return None
        result = self.model.analyze(frame, box, confidence)
        if result is None or not self.thresholds.accepts(result):
            return None
        return dict(result, expression_model=self.version)
