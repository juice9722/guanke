import hmac
import json
import logging
import os
import tempfile
import threading
from contextlib import asynccontextmanager
from pathlib import Path

from fastapi import Depends, FastAPI, Header, HTTPException, UploadFile

from classroom_ai.features import LearningModel
from classroom_ai.integrity import load_registry, verify_registered_weights
from classroom_ai.pipeline import InvalidMediaError, ModelUnavailableError, VisionPipeline

LOGGER = logging.getLogger(__name__)
MAX_BYTES = 100 * 1024 * 1024


def configured_expressions():
    detector_path, classifier_path = os.getenv("SCRFD_MODEL"), os.getenv("EXPRESSION_MODEL")
    if not detector_path and not classifier_path:
        return None
    if not detector_path or not classifier_path:
        raise RuntimeError("Set both SCRFD_MODEL and EXPRESSION_MODEL to enable basic expressions")
    from classroom_ai.expression import PretrainedExpression
    from classroom_ai.expression_analysis import ExpressionAnalysis
    from classroom_ai.expression_policy import SelectiveExpression
    from classroom_ai.face_detection import ScrfdFaceDetector

    profile = os.getenv("EXPRESSION_PROFILE", "near")
    if profile not in ("near", "raw"):
        raise ValueError("EXPRESSION_PROFILE must be near or raw")
    classifier = PretrainedExpression(Path(classifier_path), "enet_b0_8_best_afew")
    if profile == "near":
        classifier = SelectiveExpression(classifier)
    return ExpressionAnalysis(
        ScrfdFaceDetector(
            Path(detector_path),
            input_size=int(os.getenv("SCRFD_INPUT_SIZE", "480")),
            layout=os.getenv("SCRFD_LAYOUT", "whole"),
        ),
        classifier,
    )


def configured_three_class():
    from classroom_ai.face_detection import ScrfdFaceDetector
    from classroom_ai.three_class import FrozenClipClassifier, ThreeClassPipeline

    detector = Path(os.getenv("SCRFD_MODEL", "models/scrfd-10g.onnx"))
    backbone = Path(os.getenv("THREE_CLASS_BACKBONE", "models/three-class/backbone-trusted.pt"))
    head = Path(os.getenv("THREE_CLASS_HEAD", "models/three-class/head.npz"))
    if not all(path.is_file() for path in (detector, backbone, head)):
        LOGGER.warning("Frozen three-class artifacts are missing; inference is unavailable")
        return ThreeClassPipeline()
    return ThreeClassPipeline(
        ScrfdFaceDetector(detector, 480),
        FrozenClipClassifier(backbone, head, os.getenv("AI_DEVICE", "cpu")),
    )


def configured_pipeline():
    pipeline = os.getenv("AI_PIPELINE", "legacy")
    if pipeline == "posed-three-class":
        return configured_three_class()
    if pipeline != "legacy":
        raise ValueError("AI_PIPELINE must be legacy or posed-three-class")
    registry = load_registry()
    model_path = Path(os.getenv("RTMO_MODEL", "models/rtmo-s.onnx"))
    face_directory = os.getenv("LIBREFACE_WEIGHTS")
    learning_path = os.getenv("LEARNING_MODEL")
    verify_registered_weights(
        registry,
        model_path if model_path.is_file() else None,
        Path(face_directory) if face_directory else None,
        Path(learning_path) if learning_path else None,
    )
    detector = None
    face = None
    if model_path.is_file():
        from classroom_ai.pose import RtmoDetector

        detector = RtmoDetector(model_path, os.getenv("AI_DEVICE", "cpu"))
    if face_directory:
        from classroom_ai.face import LibreFaceAdapter

        face = LibreFaceAdapter(Path(face_directory), os.getenv("AI_DEVICE", "cpu"))
    learning = LearningModel(Path(learning_path)) if learning_path else None
    calibration_path = os.getenv("POSE_CALIBRATION")
    calibration = json.loads(Path(calibration_path).read_text()) if calibration_path else None
    return VisionPipeline(
        detector, face, learning, calibration, expressions=configured_expressions()
    )


def create_app(pipeline: VisionPipeline | None = None, token: str | None = None) -> FastAPI:
    secret = token if token is not None else os.getenv("AI_TOKEN", "")
    lock = threading.Lock()

    @asynccontextmanager
    async def lifespan(application: FastAPI):
        if not secret:
            raise RuntimeError("Set AI_TOKEN before starting the inference service")
        application.state.pipeline = pipeline if pipeline is not None else configured_pipeline()
        yield

    application = FastAPI(
        title="Classroom AI",
        version="0.1.0",
        lifespan=lifespan,
        docs_url=None,
        redoc_url=None,
        openapi_url=None,
    )

    def authenticate(x_ai_token: str = Header(default="")):
        if not secret or not hmac.compare_digest(x_ai_token, secret):
            raise HTTPException(401, "Invalid inference service token")

    @application.get("/health")
    def health():
        model = application.state.pipeline
        if hasattr(model, "health"):
            return model.health()
        return {
            "status": "ok",
            "pose_ready": model.detector is not None,
            "face_ready": model.face is not None,
            "learning_ready": model.learning is not None,
        }

    @application.post("/v1/analyze", dependencies=[Depends(authenticate)])
    def analyze(file: UploadFile):
        if not lock.acquire(blocking=False):
            raise HTTPException(429, "Inference worker is busy")
        try:
            with tempfile.TemporaryDirectory(prefix="classroom-") as directory:
                head = file.file.read(16)
                suffix = ".mp4" if head[4:8] == b"ftyp" else ".jpg"
                path = Path(directory) / f"input{suffix}"
                size = len(head)
                with path.open("wb") as destination:
                    destination.write(head)
                    while chunk := file.file.read(1024 * 1024):
                        size += len(chunk)
                        if size > MAX_BYTES:
                            raise HTTPException(413, "File exceeds 100MB")
                        destination.write(chunk)
                if not size:
                    raise HTTPException(400, "Empty file")
                return application.state.pipeline.analyze(path)
        except ModelUnavailableError as error:
            raise HTTPException(503, str(error)) from error
        except InvalidMediaError as error:
            raise HTTPException(422, str(error)) from error
        except TimeoutError as error:
            raise HTTPException(504, str(error)) from error
        except HTTPException:
            raise
        except Exception as error:
            LOGGER.exception("Inference failed")
            raise HTTPException(500, "Inference failed; see service logs") from error
        finally:
            file.file.close()
            lock.release()

    return application


app = create_app()
