from pathlib import Path
from types import SimpleNamespace

import cv2
import numpy as np
from PIL import Image


def estimate_head_angles(points, width, height):
    # Camera coordinates are x-right, y-down, z-away. Nose is the nearest point.
    # Mixing this with y-up/z-forward makes a frontal face pitch about 180 degrees.
    canonical = np.asarray(
        [
            (0, 0, 0),
            (0, 330, 65),
            (-225, -170, 135),
            (225, -170, 135),
            (-150, 150, 125),
            (150, 150, 125),
        ],
        dtype=np.float64,
    )
    camera = np.asarray(
        [[width, 0, width / 2], [0, width, height / 2], [0, 0, 1]], dtype=np.float64
    )
    success, rotation, _ = cv2.solvePnP(
        canonical,
        points[[1, 152, 33, 263, 61, 291]].astype(np.float64),
        camera,
        np.zeros((4, 1)),
        flags=cv2.SOLVEPNP_ITERATIVE,
    )
    if not success:
        return None
    return cv2.RQDecomp3x3(cv2.Rodrigues(rotation)[0])[0]


class LibreFaceAdapter:
    """Reuse LibreFace networks; align each detected face and estimate calibrated image geometry."""

    def __init__(self, weights: Path, device: str):
        import mediapipe as mp
        import torch
        from libreface.AU_Recognition.solver_inference_combine import (
            solver_inference_image_task_combine,
        )
        from libreface.Facial_Expression_Recognition.solver_inference_image import (
            solver_inference_image,
        )

        au_path = weights / "AU_Recognition/weights/combined_resnet.pt"
        expression_path = weights / "Facial_Expression_Recognition/weights/repvgg.pt"
        if not au_path.is_file() or not expression_path.is_file():
            raise FileNotFoundError("Provision LibreFace AU and expression weights before startup")
        self.torch = torch
        self.device = device
        self.mesh = mp.solutions.face_mesh.FaceMesh(
            static_image_mode=True,
            max_num_faces=1,
            refine_landmarks=True,
            min_detection_confidence=0.6,
        )
        self.au = (
            solver_inference_image_task_combine(
                SimpleNamespace(
                    device=device,
                    image_size=256,
                    crop_size=224,
                    au_recognition_num_labels=12,
                    au_detection_num_labels=12,
                    model_name="resnet",
                    dropout=0.1,
                    fm_distillation=False,
                    ckpt_path=au_path.as_posix(),
                    weights_download_id="",
                )
            )
            .to(device)
            .eval()
        )
        self.expression = (
            solver_inference_image(
                SimpleNamespace(
                    device=device,
                    image_size=224,
                    student_model_name="repvgg",
                    num_labels=8,
                    dropout=0.1,
                    fm_distillation=True,
                    ckpt_path=expression_path.as_posix(),
                    weights_download_id="",
                )
            )
            .to(device)
            .eval()
        )

    def analyze(self, frame, person: dict) -> dict | None:
        box = person.get("face_box")
        if not box or min(box[2] - box[0], box[3] - box[1]) < 64:
            return None
        crop = frame[box[1] : box[3], box[0] : box[2]]
        rgb = cv2.cvtColor(crop, cv2.COLOR_BGR2RGB)
        result = self.mesh.process(rgb)
        if not result.multi_face_landmarks:
            return None
        height, width = crop.shape[:2]
        points = np.asarray(
            [(lm.x * width, lm.y * height) for lm in result.multi_face_landmarks[0].landmark]
        )
        angles = estimate_head_angles(points, width, height)
        if angles is None:
            return None
        source = points[[33, 263, 1]].astype(np.float32)
        target = np.asarray([[76, 90], [180, 90], [128, 145]], dtype=np.float32)
        aligned = cv2.warpAffine(rgb, cv2.getAffineTransform(source, target), (256, 256))
        pil = Image.fromarray(aligned)
        au_input = self.au.image_transform(pil).unsqueeze(0).to(self.device)
        expression_input = (
            self.expression.transform(self.expression.convert(pil.resize((224, 224))))
            .unsqueeze(0)
            .to(self.device)
        )
        with self.torch.inference_mode():
            intensities = self.au.model(au_input, task_name="au_recognition")[0].cpu().tolist()
            expression, _ = self.expression.student_model(expression_input)
            expression_id = int(expression.argmax(dim=1).item())
        names = (
            "Neutral",
            "Happiness",
            "Sadness",
            "Surprise",
            "Fear",
            "Disgust",
            "Anger",
            "Contempt",
        )
        attributes = {
            "pitch": float(angles[0]),
            "yaw": float(angles[1]),
            "roll": float(angles[2]),
            "expression": names[expression_id],
        }
        attributes.update(
            {
                f"au_{index}": value * 5
                for index, value in zip(self.au.au_recognition_aus, intensities, strict=True)
            }
        )
        return attributes
