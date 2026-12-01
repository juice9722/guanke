from pathlib import Path

import numpy as np


class RtmoDetector:
    def __init__(self, model: Path, device: str):
        import onnxruntime
        from rtmlib import RTMO

        provider_device = "cuda" if device.startswith("cuda") else device
        if (
            provider_device == "cuda"
            and "CUDAExecutionProvider" not in onnxruntime.get_available_providers()
        ):
            raise RuntimeError("CUDA provider is unavailable; refusing silent CPU fallback")
        if provider_device == "cuda":
            onnxruntime.preload_dlls(directory="")
        self.model = RTMO(
            str(model), model_input_size=(640, 640), backend="onnxruntime", device=provider_device
        )
        if (
            provider_device == "cuda"
            and "CUDAExecutionProvider" not in self.model.session.get_providers()
        ):
            raise RuntimeError("CUDA session initialization failed")

    def detect(self, frame) -> list[dict]:
        points, scores = self.model(frame)
        height, width = frame.shape[:2]
        people = []
        for keypoints, confidence in zip(points, scores, strict=True):
            visible = keypoints[confidence >= 0.4]
            if len(visible) < 3:
                continue
            low = np.maximum(visible.min(axis=0) - 12, 0)
            high = np.minimum(visible.max(axis=0) + 12, [width - 1, height - 1])
            face_points = keypoints[:5][confidence[:5] >= 0.4]
            face_box = None
            if len(face_points) >= 3:
                center = face_points.mean(axis=0)
                span = max(float(np.ptp(face_points, axis=0).max()) * 1.6, 24)
                top = np.maximum(center - span, 0)
                bottom = np.minimum(center + span, [width, height])
                face_box = [int(top[0]), int(top[1]), int(bottom[0]), int(bottom[1])]
            people.append(
                {
                    "bbox": [int(low[0]), int(low[1]), int(high[0]), int(high[1])],
                    "face_box": face_box,
                }
            )
        return people[:120]
