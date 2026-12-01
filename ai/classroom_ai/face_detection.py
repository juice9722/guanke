"""Bounded SCRFD-10G face proposals; no face identity recognition.

Decode, top-left letterbox and inclusive-coordinate NMS follow Jia Guo's
InsightFace SCRFD reference (Apache-2.0). Only the registered 3-stride model
is supported; generic model loading and identity networks are omitted.
"""

import hashlib
from pathlib import Path

import cv2
import numpy as np

SCRFD_SHA256 = "5838f7fe053675b1c7a08b633df49e7af5495cee0493c7dcf6697200b85b5b91"


def suppress_overlaps(boxes: np.ndarray, scores: np.ndarray) -> list[int]:
    order = scores.argsort()[::-1][:4096]
    areas = (boxes[:, 2] - boxes[:, 0] + 1) * (boxes[:, 3] - boxes[:, 1] + 1)
    keep = []
    while order.size and len(keep) < 120:
        chosen, other = int(order[0]), order[1:]
        keep.append(chosen)
        low = np.maximum(boxes[chosen, :2], boxes[other, :2])
        high = np.minimum(boxes[chosen, 2:], boxes[other, 2:])
        intersection = np.maximum(0, high - low + 1).prod(axis=1)
        overlap = intersection / (areas[chosen] + areas[other] - intersection)
        order = other[overlap <= 0.4]
    return keep


class ScrfdFaceDetector:
    def __init__(self, path: Path, input_size: int = 640, layout: str = "whole"):
        if type(input_size) is not int or input_size not in (480, 512, 640):
            raise ValueError("SCRFD input size must be 480, 512 or 640")
        if layout not in ("whole", "grid"):
            raise ValueError("SCRFD layout must be whole or grid")
        if hashlib.sha256(path.read_bytes()).hexdigest() != SCRFD_SHA256:
            raise RuntimeError("SCRFD weight digest mismatch")
        import onnxruntime as ort

        options = ort.SessionOptions()
        options.intra_op_num_threads = options.inter_op_num_threads = 1
        # The author's dynamic-input graph declares 640-sized output metadata.
        # Smaller inputs produce valid runtime tensors, checked below by stride.
        if input_size != 640:
            options.log_severity_level = 3
        self.session = ort.InferenceSession(str(path), options, providers=["CPUExecutionProvider"])
        inputs = self.session.get_inputs()
        if (
            len(inputs) != 1
            or inputs[0].type != "tensor(float)"
            or len(self.session.get_outputs()) != 9
        ):
            raise RuntimeError("SCRFD tensor contract mismatch")
        self.input_name = inputs[0].name
        self.input_size = input_size
        self.layout = layout
        self.version = "scrfd-10g" + (f"/{input_size}" if input_size != 640 else "")
        if layout == "grid":
            self.version += "/grid-v1"
        self.anchors = {}
        for stride in (8, 16, 32):
            grid = np.stack(np.mgrid[: input_size // stride, : input_size // stride][::-1], axis=-1)
            centers = (grid.astype(np.float32) * stride).reshape(-1, 2)
            self.anchors[stride] = np.repeat(centers, 2, axis=0)

    def detect(self, frame: np.ndarray, check_deadline=lambda: None) -> list[dict]:
        if frame.ndim != 3 or frame.shape[2] != 3 or frame.dtype != np.uint8:
            raise ValueError("SCRFD requires an 8-bit BGR frame")
        height, width = frame.shape[:2]
        if not height or not width or height * width > 20_000_000:
            raise ValueError("SCRFD frame size exceeds its limit")
        columns, rows = [(0, width)], [(0, height)]
        if self.layout == "grid":
            columns, rows = self._axis_tiles(width), self._axis_tiles(height)
        faces = []
        for top, bottom in rows:
            for left, right in columns:
                check_deadline()
                proposals = self._detect_tile(frame[top:bottom, left:right])
                check_deadline()
                if len(columns) == len(rows) == 1:
                    return proposals
                for face in proposals:
                    box = np.asarray(face["bbox"])
                    center = (box[:2] + box[2:]) / 2
                    # Reject detections in letterbox padding before translating coordinates.
                    if not (0 <= center[0] < right - left and 0 <= center[1] < bottom - top):
                        continue
                    faces.append(
                        dict(
                            bbox=(box + [left, top, left, top]).tolist(),
                            confidence=face["confidence"],
                            landmarks=(np.asarray(face["landmarks"]) + [left, top]).tolist(),
                        )
                    )
        if not faces:
            return []
        boxes = np.asarray([face["bbox"] for face in faces])
        scores = np.asarray([face["confidence"] for face in faces])
        return [faces[index] for index in suppress_overlaps(boxes, scores)]

    def _axis_tiles(self, length: int) -> list[tuple[int, int]]:
        if length <= self.input_size:
            return [(0, length)]
        extent = (3 * length + 4) // 5
        return [(0, extent), (length - extent, length)]

    def _detect_tile(self, frame: np.ndarray) -> list[dict]:
        height, width = frame.shape[:2]
        ratio = height / width
        size = self.input_size
        resized_width, resized_height = (
            (int(size / ratio), size) if ratio > 1 else (size, int(size * ratio))
        )
        if not resized_width or not resized_height:
            raise ValueError("SCRFD frame aspect ratio is unusable")
        scale = resized_height / height
        padded = np.zeros((size, size, 3), dtype=np.uint8)
        padded[:resized_height, :resized_width] = cv2.resize(frame, (resized_width, resized_height))
        tensor = cv2.dnn.blobFromImage(padded, 1 / 128, (size, size), (127.5,) * 3, swapRB=True)
        outputs = self.session.run(None, {self.input_name: tensor})
        if len(outputs) != 9:
            raise RuntimeError("SCRFD output count mismatch")
        scores, boxes, landmarks = [], [], []
        for index, stride in enumerate((8, 16, 32)):
            anchors = self.anchors[stride]
            count = len(anchors)
            confidence, distances, points = outputs[index], outputs[index + 3], outputs[index + 6]
            if (
                confidence.shape != (count, 1)
                or distances.shape != (count, 4)
                or points.shape != (count, 10)
                or not all(np.isfinite(value).all() for value in (confidence, distances, points))
                or (confidence < 0).any()
                or (confidence > 1).any()
            ):
                raise RuntimeError("SCRFD returned invalid tensors")
            selected = np.flatnonzero(confidence[:, 0] >= 0.5)
            offsets = distances[selected] * stride
            decoded = np.c_[anchors[selected] - offsets[:, :2], anchors[selected] + offsets[:, 2:]]
            valid = ((decoded[:, 2:] - decoded[:, :2]) > 0).all(axis=1)
            selected, decoded = selected[valid], decoded[valid]
            scores.append(confidence[selected, 0])
            boxes.append(decoded / scale)
            landmarks.append(
                (points[selected].reshape(-1, 5, 2) * stride + anchors[selected, None]) / scale
            )
        confidence = np.concatenate(scores)
        boxes, landmarks = np.vstack(boxes), np.vstack(landmarks)
        return [
            dict(
                bbox=boxes[i].tolist(),
                confidence=float(confidence[i]),
                landmarks=landmarks[i].tolist(),
            )
            for i in suppress_overlaps(boxes, confidence)
        ]
