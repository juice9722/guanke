"""Startup verification of model weights against the recorded registry digests.

The registry (docs/model-registry.json) is the authoritative record from the
download checks; verifying at load time catches silently swapped or corrupted
weight files on the machine. Files the registry does not describe are skipped.
"""
import hashlib
import json
import logging
import os
from pathlib import Path

LOGGER = logging.getLogger(__name__)


def load_registry() -> dict:
    configured = os.getenv("MODEL_REGISTRY")
    if not configured:
        return {}
    path = Path(configured)
    if not path.is_file():
        LOGGER.warning("MODEL_REGISTRY is set but missing; digests not verified: %s", path)
        return {}
    return json.loads(path.read_text())


def verify_registered_weights(registry: dict, rtmo: Path | None, face_dir: Path | None,
                              learning: Path | None) -> None:
    """Fail closed when a recorded model file no longer matches its digest."""
    if rtmo is not None and (expected := registry.get("rtmo", {}).get("sha256")):
        _verify(rtmo, expected, "RTMO")
    if face_dir is not None:
        for entry in registry.get("libreface", {}).get("weights", []):
            candidate = face_dir / entry["path"]
            if candidate.is_file():
                _verify(candidate, entry["sha256"], f"LibreFace {entry['path']}")
    if learning is not None and (expected := registry.get("learning_state", {}).get("sha256")):
        _verify(learning, expected, "learning model")


def _verify(path: Path, expected: str, label: str) -> None:
    actual = _sha256(path)
    if actual != expected:
        raise RuntimeError(
            f"{label} weight digest mismatch: registry {expected[:12]}..., file {actual[:12]}...; "
            "refusing to start with unverified weights"
        )


def _sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for block in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()
