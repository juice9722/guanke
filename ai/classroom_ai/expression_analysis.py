"""Separate detected-face expression observations from body/learning-state statistics."""

from collections import Counter

import numpy as np

from classroom_ai.expression import EXPRESSION_NAMES


class ExpressionAnalysis:
    def __init__(self, detector, classifier):
        self.detector, self.classifier = detector, classifier

    def analyze_frame(self, frame, seconds: float, check_deadline) -> list[dict]:
        check_deadline()
        faces = self.detector.detect(frame, check_deadline=check_deadline)
        check_deadline()
        height, width = frame.shape[:2]
        observations = []
        for face in faces[:120]:
            check_deadline()
            box = face["bbox"]
            center = np.clip(
                [(box[0] + box[2]) / (2 * width), (box[1] + box[3]) / (2 * height)], 0, 1
            )
            item = dict(
                time_seconds=seconds,
                bbox=box,
                region=f"{min(2, int(center[1] * 3))}-{min(2, int(center[0] * 3))}",
                quality="UNAVAILABLE",
            )
            result = self.classifier.analyze(frame, box, face["confidence"])
            check_deadline()
            if result:
                item.update(result)
                item["quality"] = "CLASSIFIED"
            else:
                item["unavailable_reason"] = "INSUFFICIENT_EVIDENCE"
            observations.append(item)
        return observations

    def result(self, observations: list[dict]) -> dict:
        counts = Counter(
            item["expression"] for item in observations if item["quality"] == "CLASSIFIED"
        )
        classified = sum(counts.values())
        result = dict(
            scope="DETECTED_FACE_OBSERVATIONS",
            status="EXPERIMENTAL",
            model_version=self.detector.version + "+" + self.classifier.version,
            score_calibrated=False,
            student_identity=False,
            observations=observations,
            summary=dict(
                detected_face_observations=len(observations),
                classified_face_observations=classified,
                coverage=classified / len(observations) if observations else None,
                counts={label: counts[label] for label in EXPRESSION_NAMES},
            ),
        )
        policy = getattr(self.classifier, "policy", None)
        if isinstance(policy, dict):
            result["prediction_policy"] = dict(policy)
        return result
