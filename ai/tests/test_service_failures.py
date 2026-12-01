import io
import json
import threading
from concurrent.futures import ThreadPoolExecutor

import pytest
from fastapi.testclient import TestClient
from PIL import Image

from classroom_ai.app import configured_pipeline, create_app


def fixture_bytes():
    stream = io.BytesIO()
    Image.new("RGB", (10, 10)).save(stream, "JPEG")
    return stream.getvalue()


def request(client):
    return client.post(
        "/v1/analyze",
        headers={"X-AI-Token": "test"},
        files={"file": ("fixture.jpg", fixture_bytes())},
    )


@pytest.mark.parametrize(
    "failure,status", [(TimeoutError("deadline"), 504), (RuntimeError("private details"), 500)]
)
def test_failure_releases_capacity_without_exposing_internal_errors(failure, status):
    class BrokenPipeline:
        def analyze(self, path):
            raise failure

    with TestClient(create_app(BrokenPipeline(), "test")) as client:
        first = request(client)
        assert first.status_code == status
        assert "private details" not in first.text
        assert request(client).status_code == status


def test_busy_worker_rejects_parallel_request():
    started = threading.Event()
    release = threading.Event()

    class SlowPipeline:
        def analyze(self, path):
            started.set()
            assert release.wait(5)
            return {"ok": True}

    with TestClient(create_app(SlowPipeline(), "test")) as client, ThreadPoolExecutor(1) as pool:
        pending = pool.submit(request, client)
        try:
            assert started.wait(3)
            assert request(client).status_code == 429
        finally:
            release.set()
        assert pending.result().status_code == 200


def test_missing_secret_fails_closed():
    with pytest.raises(RuntimeError, match="AI_TOKEN"), TestClient(create_app(token="")):
        pass


def test_missing_weights_are_visible_and_calibration_is_loaded(tmp_path, monkeypatch):
    calibration = tmp_path / "calibration.json"
    calibration.write_text(
        json.dumps({"pitch_zero": 0, "yaw_zero": 0, "pitch_limit": 15, "yaw_limit": 20})
    )
    monkeypatch.setenv("RTMO_MODEL", str(tmp_path / "not-installed.onnx"))
    monkeypatch.setenv("POSE_CALIBRATION", str(calibration))
    monkeypatch.delenv("LIBREFACE_WEIGHTS", raising=False)
    monkeypatch.delenv("LEARNING_MODEL", raising=False)
    pipeline = configured_pipeline()
    assert pipeline.detector is None
    assert pipeline.face is None
    assert pipeline.learning is None
    assert pipeline.calibration["pitch_limit"] == 15


def test_file_limit_is_enforced_and_worker_recovers(monkeypatch):
    monkeypatch.setattr("classroom_ai.app.MAX_BYTES", 20)

    class Pipeline:
        def analyze(self, path):
            return {"ok": True}

    with TestClient(create_app(Pipeline(), "test")) as client:
        assert request(client).status_code == 413
        monkeypatch.setattr("classroom_ai.app.MAX_BYTES", 10000)
        assert request(client).status_code == 200
