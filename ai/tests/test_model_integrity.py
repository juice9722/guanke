import hashlib
import json

import pytest

from classroom_ai.integrity import load_registry, verify_registered_weights


def test_matching_weights_pass_and_mismatch_fails(tmp_path):
    weight = tmp_path / "model.bin"
    weight.write_bytes(b"weights")
    registry = {"rtmo": {"sha256": hashlib.sha256(b"weights").hexdigest()}}
    verify_registered_weights(registry, weight, None, None)
    tampered = tmp_path / "tampered.bin"
    tampered.write_bytes(b"other")
    with pytest.raises(RuntimeError, match="RTMO"):
        verify_registered_weights(registry, tampered, None, None)


def test_unrecorded_or_missing_files_are_skipped(tmp_path):
    verify_registered_weights({}, tmp_path / "absent.onnx", None, None)


def test_libreface_entries_are_verified_under_the_weight_directory(tmp_path):
    weights = tmp_path / "LibreFace"
    weights.mkdir()
    target = weights / "AU_Recognition" / "weights"
    target.mkdir(parents=True)
    file = target / "combined_resnet.pt"
    file.write_bytes(b"pt")
    registry = {"libreface": {"weights": [
        {"path": "AU_Recognition/weights/combined_resnet.pt",
         "sha256": hashlib.sha256(b"pt").hexdigest()},
    ]}}
    verify_registered_weights(registry, None, weights, None)
    file.write_bytes(b"swapped")
    with pytest.raises(RuntimeError, match="LibreFace"):
        verify_registered_weights(registry, None, weights, None)


def test_registry_loader_reads_env_or_defaults_to_empty(tmp_path, monkeypatch):
    monkeypatch.delenv("MODEL_REGISTRY", raising=False)
    assert load_registry() == {}
    registry_file = tmp_path / "registry.json"
    registry_file.write_text(json.dumps({"rtmo": {"sha256": "abc"}}))
    monkeypatch.setenv("MODEL_REGISTRY", str(registry_file))
    assert load_registry()["rtmo"]["sha256"] == "abc"
