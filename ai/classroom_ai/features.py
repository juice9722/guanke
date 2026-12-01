import json
from pathlib import Path

import numpy as np

FRAME_FEATURES = ("pitch", "yaw", "roll", "au_1", "au_2", "au_4", "au_6", "au_12", "au_15")
FEATURE_NAMES = tuple(f"{name}_{stat}" for stat in ("mean", "std") for name in FRAME_FEATURES)
SCHEMA = "face-window-v1"
TARGETS = ("engagement", "confusion", "boredom")


def window_features(observations: list[dict]) -> list[float] | None:
    valid = [
        observation
        for observation in observations
        if all(observation.get(feature) is not None for feature in FRAME_FEATURES)
    ]
    if (
        len(valid) < 8
        or max(observation["time_seconds"] for observation in valid)
        - min(observation["time_seconds"] for observation in valid)
        < 8
    ):
        return None
    matrix = np.asarray(
        [[observation[feature] for feature in FRAME_FEATURES] for observation in valid], dtype=float
    )
    if not np.isfinite(matrix).all():
        return None
    return np.concatenate((matrix.mean(axis=0), matrix.std(axis=0))).tolist()


class LearningModel:
    def __init__(self, path: Path):
        self.data = json.loads(path.read_text(encoding="utf-8"))
        if self.data["schema"] != SCHEMA or self.data["features"] != list(FEATURE_NAMES):
            raise ValueError("Learning model feature schema mismatch")
        self.version = self.data["version"]

    def predict(self, features: list[float]) -> dict:
        values = np.asarray(features, dtype=float)
        if values.shape != (len(FEATURE_NAMES),) or not np.isfinite(values).all():
            raise ValueError("Invalid feature vector")
        standardized = (values - self.data["mean"]) / np.asarray(self.data["scale"])
        predictions = {}
        for target in TARGETS:
            model = self.data["targets"][target]
            logits = np.asarray(model["coef"]) @ standardized + model["intercept"]
            if len(model["classes"]) == 2:
                positive = 1 / (1 + np.exp(-np.clip(logits[0], -700, 700)))
                probabilities = np.asarray([1 - positive, positive])
            else:
                scores = np.exp(logits - logits.max())
                probabilities = scores / scores.sum()
            predictions[target] = float(probabilities @ np.asarray(model["classes"]))
            predictions[f"{target}_probabilities"] = dict(
                zip(map(str, model["classes"]), probabilities.tolist(), strict=True)
            )
        return predictions
