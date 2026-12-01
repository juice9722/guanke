"""Opt-in evaluation of public EmotiEffLib weights; not the deployed learning-state model.

The RGB/normalization/class order follow sb-ai-lab/EmotiEffLib at
520a051c64cd191521e5934655314e769a319684 (Apache-2.0). This adapter keeps the
ONNX classifier intact instead of removing its last Gemm to extract features.
"""

import hashlib
from pathlib import Path

import cv2
import numpy as np

EXPRESSION_NAMES = (
    "Anger",
    "Contempt",
    "Disgust",
    "Fear",
    "Happiness",
    "Neutral",
    "Sadness",
    "Surprise",
)
MODEL_CONTRACTS = {
    "enet_b0_8_best_afew": (
        224,
        "7aa2ea31c1311f4f8aa9d3fdb085d418dd4e7a48c4b9ed41df8c044f91d0213f",
    ),
    "enet_b2_8": (260, "180a9d4845b59393de4511598a0d1d34b705034691ea32959ce5009db7cf52b7"),
}


def expression_result(logits, labels: tuple[str, ...], version: str) -> dict:
    logits = np.asarray(logits)
    if logits.shape != (1, len(labels)) or not np.isfinite(logits).all():
        raise RuntimeError("Expression model returned invalid logits")
    exponentials = np.exp(logits[0].astype(float) - logits[0].max())
    probabilities = exponentials / exponentials.sum()
    predicted = int(probabilities.argmax())
    return {
        "expression": labels[predicted],
        "expression_model": version,
        "expression_scores": dict(zip(labels, probabilities.tolist(), strict=True)),
        "expression_max_score": float(probabilities[predicted]),
    }


def expression_crop(frame: np.ndarray, box, confidence: float) -> np.ndarray | None:
    """Gate native face pixels before resizing; no upsampling to pass the size gate."""
    if frame.ndim != 3 or frame.shape[2] != 3 or frame.dtype != np.uint8:
        raise ValueError("Expression input must be an 8-bit BGR image")
    coordinates = np.asarray(box, dtype=float)
    if coordinates.shape != (4,) or not np.isfinite(coordinates).all():
        return None
    if not np.isfinite(confidence) or confidence < 0.5 or confidence > 1:
        return None
    height, width = frame.shape[:2]
    x1, y1, x2, y2 = coordinates
    # Floor both edges so a 31.9-pixel proposal cannot become a valid 32-pixel face.
    if min(x2 - x1, y2 - y1) < 32:
        return None
    x1, x2 = np.floor(np.clip([x1, x2], 0, width)).astype(int)
    y1, y2 = np.floor(np.clip([y1, y2], 0, height)).astype(int)
    if min(x2 - x1, y2 - y1) < 32:
        return None
    return frame[y1:y2, x1:x2]


class PretrainedExpression:
    """Eight basic expressions, independently of head pose, AU and learning-state scores."""

    def __init__(self, path: Path, model_name: str):
        if model_name not in MODEL_CONTRACTS:
            raise ValueError("Unregistered expression model")
        self.image_size, expected = MODEL_CONTRACTS[model_name]
        if hashlib.sha256(path.read_bytes()).hexdigest() != expected:
            raise RuntimeError("Expression weight digest mismatch")
        import onnxruntime as ort

        options = ort.SessionOptions()
        options.intra_op_num_threads = 1
        options.inter_op_num_threads = 1
        self.session = ort.InferenceSession(str(path), options, providers=["CPUExecutionProvider"])
        inputs, outputs = self.session.get_inputs(), self.session.get_outputs()
        if (
            len(inputs) != 1
            or inputs[0].type != "tensor(float)"
            or inputs[0].shape[1:] != [3, self.image_size, self.image_size]
            or len(outputs) != 1
            or outputs[0].shape[-1] != len(EXPRESSION_NAMES)
        ):
            raise RuntimeError("Expression ONNX input/output contract mismatch")
        self.input_name = inputs[0].name
        self.version = "emotiefflib/" + model_name

    def analyze(self, frame: np.ndarray, box, confidence: float) -> dict | None:
        crop = expression_crop(frame, box, confidence)
        if crop is None:
            return None
        rgb = cv2.cvtColor(crop, cv2.COLOR_BGR2RGB)
        values = cv2.resize(rgb, (self.image_size, self.image_size)) / 255
        values = (values - [0.485, 0.456, 0.406]) / [0.229, 0.224, 0.225]
        tensor = values.transpose(2, 0, 1).astype(np.float32)[None]
        logits = self.session.run(None, {self.input_name: tensor})[0]
        return expression_result(logits, EXPRESSION_NAMES, self.version)
