import time
from collections import defaultdict
from pathlib import Path

import cv2
import numpy as np
from PIL import Image, UnidentifiedImageError
from scipy.optimize import linear_sum_assignment

from classroom_ai.features import LearningModel, window_features


class ModelUnavailableError(RuntimeError):
    pass


class InvalidMediaError(ValueError):
    pass


def sampled_frames(path: Path):
    if path.suffix.lower() not in {".mp4", ".avi"}:
        try:
            with Image.open(path) as image:
                if image.width * image.height > 20_000_000:
                    raise InvalidMediaError("Image exceeds 20 megapixels")
        except (UnidentifiedImageError, OSError, Image.DecompressionBombError) as error:
            raise InvalidMediaError("Image header cannot be decoded safely") from error
        frame = cv2.imread(str(path))
        if frame is None or frame.shape[0] * frame.shape[1] > 20_000_000:
            raise InvalidMediaError("Image cannot be decoded or exceeds 20 megapixels")
        yield 0.0, frame
        return
    capture = cv2.VideoCapture(str(path))
    try:
        fps = capture.get(cv2.CAP_PROP_FPS)
        count = capture.get(cv2.CAP_PROP_FRAME_COUNT)
        if not capture.isOpened() or not np.isfinite([fps, count]).all() or fps <= 0 or count <= 0:
            raise InvalidMediaError("Invalid video")
        pixels = capture.get(cv2.CAP_PROP_FRAME_WIDTH) * capture.get(cv2.CAP_PROP_FRAME_HEIGHT)
        if not np.isfinite(pixels) or pixels <= 0 or pixels > 20_000_000:
            raise InvalidMediaError("Video frame size is invalid or exceeds 20 megapixels")
        duration = count / fps
        if duration > 60:
            raise InvalidMediaError("Video must be at most 60 seconds; split longer recordings")
        # Container duration extends one frame beyond its last presentation timestamp.
        # At 29.97 fps, 150 frames last 5.005s but have no image at second 5.
        last_presented = (count - 1) / fps
        for second in range(int(np.floor(last_presented)) + 1):
            capture.set(cv2.CAP_PROP_POS_MSEC, second * 1000)
            success, frame = capture.read()
            if not success:
                raise InvalidMediaError("Video contains an undecodable sampled frame")
            if frame.shape[0] * frame.shape[1] > 20_000_000:
                raise InvalidMediaError("Video frame exceeds 20 megapixels")
            yield float(second), frame
    finally:
        capture.release()


def summary(observations: list[dict]) -> dict:
    visible = len(observations)
    valid = [observation for observation in observations if observation["head_up"] is not None]
    return {
        "visible_observations": visible,
        "valid_observations": len(valid),
        "head_up_rate": sum(observation["head_up"] for observation in valid) / len(valid)
        if valid
        else None,
        "coverage": len(valid) / visible if visible else None,
    }


class CentroidTracker:
    """Conservative per-clip association; never represents a student's identity."""

    def __init__(self):
        self.previous = {}
        self.next_id = 0

    def assign(self, centers: list[tuple[float, float]]) -> list[int]:
        previous_ids = sorted(self.previous)
        matched = {}
        if centers and previous_ids:
            distances = np.linalg.norm(
                np.asarray(centers)[:, None, :]
                - np.asarray([self.previous[track] for track in previous_ids])[None, :, :],
                axis=2,
            )
            # Dummy columns allow unmatched detections. Their cost makes feasible
            # one-to-one continuity take priority over a locally shorter match.
            unmatched_cost = len(centers) + 1.0
            costs = np.full((len(centers), len(previous_ids) + len(centers)), unmatched_cost)
            costs[:, : len(previous_ids)] = np.where(
                distances < 0.08, distances, unmatched_cost * (len(centers) + 1)
            )
            rows, columns = linear_sum_assignment(costs)
            matched = {
                int(row): previous_ids[column]
                for row, column in zip(rows, columns, strict=True)
                if column < len(previous_ids) and distances[row, column] < 0.08
            }
        current = {}
        ids = []
        for index, center in enumerate(centers):
            if index in matched:
                track = matched[index]
            else:
                track = self.next_id
                self.next_id += 1
            ids.append(track)
            current[track] = center
        self.previous = current
        return ids


class VisionPipeline:
    def __init__(
        self,
        detector=None,
        face=None,
        learning: LearningModel | None = None,
        calibration: dict | None = None,
        deadline_seconds: float = 100,
        expressions=None,
    ):
        self.detector = detector
        self.face = face
        self.learning = learning
        self.calibration = calibration
        self.deadline_seconds = deadline_seconds
        self.expressions = expressions

    def analyze(self, path: Path) -> dict:
        if self.detector is None:
            raise ModelUnavailableError("RTMO weights are not configured")
        started = time.perf_counter()
        observations = []
        tracking = CentroidTracker()
        detection_ms = 0.0
        face_ms = 0.0
        expression_ms = 0.0
        expression_observations = []
        frames = 0

        def check_deadline():
            if time.perf_counter() - started > self.deadline_seconds:
                raise TimeoutError("Inference exceeded its time budget")

        for second, frame in sampled_frames(path):
            if time.perf_counter() - started > self.deadline_seconds:
                raise TimeoutError("Inference exceeded its time budget")
            frames += 1
            stage = time.perf_counter()
            people = self.detector.detect(frame)
            detection_ms += (time.perf_counter() - stage) * 1000
            height, width = frame.shape[:2]
            centers = [
                (
                    (p["bbox"][0] + p["bbox"][2]) / (2 * width),
                    (p["bbox"][1] + p["bbox"][3]) / (2 * height),
                )
                for p in people
            ]
            tracks = tracking.assign(centers)
            for person, center, track in zip(people, centers, tracks, strict=True):
                if time.perf_counter() - started > self.deadline_seconds:
                    raise TimeoutError("Inference exceeded its time budget")
                item = {
                    "time_seconds": second,
                    "track_id": track,
                    "region": f"{min(2, int(center[1] * 3))}-{min(2, int(center[0] * 3))}",
                    "bbox": person["bbox"],
                    "quality": "FACE_UNAVAILABLE",
                    "head_up": None,
                    "learning_state": None,
                    "features": None,
                }
                stage = time.perf_counter()
                attributes = self.face.analyze(frame, person) if self.face else None
                face_ms += (time.perf_counter() - stage) * 1000
                if attributes:
                    item.update(attributes)
                    item["quality"] = "VALID_FACE"
                    pose_values = [attributes.get("pitch"), attributes.get("yaw")]
                    if (
                        self.calibration
                        and all(v is not None for v in pose_values)
                        and np.isfinite(pose_values).all()
                    ):
                        pitch = attributes["pitch"] - self.calibration["pitch_zero"]
                        yaw = attributes["yaw"] - self.calibration["yaw_zero"]
                        item["head_up"] = bool(
                            abs(pitch) <= self.calibration["pitch_limit"]
                            and abs(yaw) <= self.calibration["yaw_limit"]
                        )
                observations.append(item)
            check_deadline()
            if self.expressions:
                stage = time.perf_counter()
                expression_observations.extend(
                    self.expressions.analyze_frame(frame, second, check_deadline)
                )
                expression_ms += (time.perf_counter() - stage) * 1000
        windows = defaultdict(list)
        for observation in observations:
            windows[(observation["track_id"], int(observation["time_seconds"] // 10))].append(
                observation
            )
        for members in windows.values():
            measured = [member for member in members if member["quality"] == "VALID_FACE"]
            features = window_features(measured)
            if features is not None:
                measured[-1]["features"] = features
                if self.learning:
                    measured[-1]["learning_state"] = self.learning.predict(features)
        result = {
            "schema_version": "1.0",
            "source": "VISION",
            "model_version": ("rtmo-s+libreface/" if self.face else "rtmo-s/no-face/")
            + (self.learning.version if self.learning else "untrained"),
            "observations": observations,
            "summary": summary(observations),
            "capabilities": {
                "face": self.face is not None,
                "learning_state": self.learning is not None,
                "head_pose_calibrated": self.calibration is not None,
            },
            "timings_ms": {
                "total": (time.perf_counter() - started) * 1000,
                "detection": detection_ms,
                "face": face_ms,
            },
            "sampled_frames": frames,
        }
        if self.expressions:
            result["expression_analysis"] = self.expressions.result(expression_observations)
            result["capabilities"]["basic_expression"] = True
            result["timings_ms"]["expression"] = expression_ms
        return result
