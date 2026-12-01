"""Frozen short-clip inference; labels describe scripted demonstrations, not identity."""

import time
from collections import Counter
from pathlib import Path

import cv2
import numpy as np

from classroom_ai.expression import expression_crop
from classroom_ai.integrity import _verify
from classroom_ai.pipeline import InvalidMediaError, ModelUnavailableError, sampled_frames, summary
from classroom_ai.posed_finetune import CLASSES, clip_logits, load_head
from classroom_ai.posed_sampling import associate_faces

MODEL_VERSION = "posed-three-class-finetune-v2/fold-1/F"
BACKBONE_SHA256 = "af647df33dc7fdd384cd94913508354846091c64cf5aac7753b437bea9ed0f3c"
HEAD_SHA256 = "eed85596da0d8798044005c3cc87ee33cb89829ccdd3493bf1b76291209f63f2"
MINIMUM_PIXELS = 48
MINIMUM_FRAMES = 2


def clip_frames(path: Path, check_deadline):
    if path.suffix.lower() not in {".mp4", ".avi"}:
        yield from sampled_frames(path)
        return
    capture = cv2.VideoCapture(str(path))
    try:
        fps = capture.get(cv2.CAP_PROP_FPS)
        count = capture.get(cv2.CAP_PROP_FRAME_COUNT)
        pixels = capture.get(cv2.CAP_PROP_FRAME_WIDTH) * capture.get(cv2.CAP_PROP_FRAME_HEIGHT)
        if (
            not capture.isOpened()
            or not np.isfinite([fps, count, pixels]).all()
            or fps <= 0
            or not 3 <= count <= 3600
            or count != int(count)
            or not 0 < pixels <= 20_000_000
        ):
            raise InvalidMediaError("Video metadata is invalid or outside supported bounds")
        if count / fps > 60:
            raise InvalidMediaError("Video must be at most 60 seconds; split longer recordings")
        indices = [round((int(count) - 1) * fraction) for fraction in (0.15, 0.5, 0.85)]
        if len(set(indices)) != 3:
            raise InvalidMediaError("Video must contain three distinct sampled frames")
        for index in indices:
            check_deadline()
            capture.set(cv2.CAP_PROP_POS_FRAMES, index)
            success, frame = capture.read()
            if not success or frame is None:
                raise InvalidMediaError("Video contains an undecodable sampled frame")
            if frame.shape[0] * frame.shape[1] > 20_000_000:
                raise InvalidMediaError("Video frame exceeds 20 megapixels")
            check_deadline()
            yield index / fps, frame
    finally:
        capture.release()


class FrozenClipClassifier:
    def __init__(self, backbone_path: Path, head_path: Path, device: str = "cpu"):
        if device not in ("cpu", "cuda", "cuda:0"):
            raise ValueError("AI_DEVICE must be cpu, cuda or cuda:0")
        # TorchScript can execute code; only the exact project-reviewed artifact is loaded.
        _verify(backbone_path, BACKBONE_SHA256, "Three-class backbone")
        _verify(head_path, HEAD_SHA256, "Three-class head")
        import torch

        torch.set_num_threads(1)
        if device != "cpu" and not torch.cuda.is_available():
            raise ModelUnavailableError("The requested CUDA device is unavailable")
        self.device = device
        with backbone_path.open("rb") as stream:
            self.backbone = torch.jit.load(stream, map_location=device).eval()
        self.head = load_head(head_path)

    def predict(self, frames):
        import torch

        values = np.asarray(frames)
        if (
            values.shape not in ((2, 3, 224, 224), (3, 3, 224, 224))
            or values.dtype != np.float32
            or not np.isfinite(values).all()
        ):
            raise RuntimeError("Invalid three-class input tensors")
        with torch.inference_mode():
            outputs = self.backbone(torch.from_numpy(values).to(self.device))
        if not isinstance(outputs, tuple | list) or not outputs:
            raise RuntimeError("Three-class backbone returned an invalid structure")
        features = outputs[0].detach().cpu().numpy()
        logits = clip_logits(features, self.head).astype(np.float64)
        exponential = np.exp(logits - logits.max())
        scores = exponential / exponential.sum()
        return dict(zip(CLASSES, scores.tolist(), strict=True))


def checked_box(face, width, height):
    box = np.asarray(face.get("bbox"), dtype=float)
    confidence = face.get("confidence")
    if (
        box.shape != (4,)
        or not np.isfinite(box).all()
        or not isinstance(confidence, int | float)
        or not np.isfinite(confidence)
        or not 0 <= confidence <= 1
    ):
        raise RuntimeError("Face detector returned an invalid proposal")
    box = np.clip(box, [0, 0, 0, 0], [width, height, width, height])
    if np.any(box[2:] <= box[:2]):
        return None
    return box.tolist()


class ThreeClassPipeline:
    def __init__(self, detector=None, classifier=None, deadline_seconds=100):
        if not np.isfinite(deadline_seconds) or not 0 < deadline_seconds <= 100:
            raise ValueError("Three-class deadline must be within (0,100] seconds")
        self.detector = detector
        self.classifier = classifier
        self.deadline_seconds = deadline_seconds

    @property
    def ready(self):
        return self.detector is not None and self.classifier is not None

    def health(self):
        return {
            "status": "ok" if self.ready else "unavailable",
            "pipeline": "posed-three-class",
            "pose_ready": False,
            "face_ready": self.detector is not None,
            "learning_ready": False,
            "three_class_ready": self.ready,
            "model_version": MODEL_VERSION if self.ready else None,
        }

    def analyze(self, path: Path):
        if not self.ready:
            raise ModelUnavailableError("Frozen three-class weights are not configured")
        started = time.perf_counter()

        def deadline():
            if time.perf_counter() - started > self.deadline_seconds:
                raise TimeoutError("Inference exceeded its time budget")

        tracks, previous, observations = {}, {}, []
        detection_ms = 0.0
        sampled = 0
        for second, frame in clip_frames(path, deadline):
            deadline()
            sampled += 1
            height, width = frame.shape[:2]
            stage = time.perf_counter()
            proposals = self.detector.detect(frame, deadline)
            detection_ms += (time.perf_counter() - stage) * 1000
            if not isinstance(proposals, list) or len(proposals) > 120:
                raise RuntimeError("Face detector exceeded its proposal bound")
            faces = []
            for face in proposals:
                box = checked_box(face, width, height)
                if box is not None:
                    faces.append({"bbox": box, "confidence": face["confidence"]})
            matches, _ = associate_faces(faces, previous)
            mapping = {proposal: track for track, proposal in matches.items()}
            for proposal, face in enumerate(faces):
                deadline()
                if proposal not in mapping:
                    mapping[proposal] = len(tracks)
                    tracks[mapping[proposal]] = {"frames": []}
                track_id = mapping[proposal]
                track = tracks[track_id]
                box = face["bbox"]
                center = (np.asarray(box[:2]) + box[2:]) / 2
                row = min(2, int(center[1] / height * 3))
                column = min(2, int(center[0] / width * 3))
                region = f"{row}-{column}"
                track.update(bbox=box, region=region)
                crop = expression_crop(frame, box, face["confidence"])
                usable = crop is not None and min(crop.shape[:2]) >= MINIMUM_PIXELS
                if usable:
                    rgb = cv2.resize(cv2.cvtColor(crop, cv2.COLOR_BGR2RGB), (224, 224)) / 255
                    tensor = ((rgb - [.485, .456, .406]) / [.229, .224, .225]).transpose(2, 0, 1)
                    track["frames"].append(tensor.astype(np.float32))
                observations.append({
                    "time_seconds": second, "track_id": track_id, "bbox": box, "region": region,
                    "quality": "VALID_FACE" if usable else "FACE_UNAVAILABLE",
                    "head_up": None, "learning_state": None, "features": None,
                })
            # Do not bridge a missed sampling instant and silently join different people.
            previous = {track: faces[proposal]["bbox"] for proposal, track in mapping.items()}
        inference_started = time.perf_counter()
        results = []
        counts = Counter(dict.fromkeys((*CLASSES, "unknown"), 0))
        for track_id, track in tracks.items():
            deadline()
            label, scores = "unknown", None
            if len(track["frames"]) >= MINIMUM_FRAMES:
                scores = self.classifier.predict(np.stack(track["frames"]))
                if set(scores) != set(CLASSES):
                    raise RuntimeError("Three-class score labels differ from the frozen model")
                values = np.asarray([scores[name] for name in CLASSES], dtype=float)
                if not np.isfinite(values).all() or (values < 0).any() or (values > 1).any():
                    raise RuntimeError("Three-class scores are invalid")
                if not np.isclose(values.sum(), 1, atol=1e-6, rtol=0):
                    raise RuntimeError("Three-class scores do not sum to one")
                label = CLASSES[int(values.argmax())]
            counts[label] += 1
            results.append({
                "track_id": track_id, "bbox": track["bbox"], "region": track["region"],
                "valid_frames": len(track["frames"]), "label": label, "scores": scores,
                "unavailable_reason": "INSUFFICIENT_VALID_FRAMES" if label == "unknown" else None,
            })
        deadline()
        classified = len(tracks) - counts["unknown"]
        return {
            "schema_version": "1.0", "source": "VISION", "model_version": MODEL_VERSION,
            "observations": observations, "summary": summary(observations),
            "capabilities": {"face": True, "learning_state": False,
                             "head_pose_calibrated": False, "posed_classification": True},
            "sampled_frames": sampled,
            "timings_ms": {"total": (time.perf_counter() - started) * 1000,
                           "detection": detection_ms,
                           "classification": (time.perf_counter() - inference_started) * 1000},
            "three_class_analysis": {
                "scope": "TEMPORARY_FACE_TRACKS", "purpose": "SCRIPTED_DEMONSTRATION",
                "model_version": MODEL_VERSION, "score_calibrated": False,
                "student_identity": False, "minimum_native_face_pixels": MINIMUM_PIXELS,
                "minimum_valid_frames": MINIMUM_FRAMES, "sampled_frames": sampled,
                "tracks": results,
                "summary": {"total_tracks": len(tracks), "classified_tracks": classified,
                            "unknown_tracks": counts["unknown"],
                            "coverage": classified / len(tracks) if tracks else None,
                            "counts": dict(counts)},
            },
        }
