"""Paths and immutable-input checks for the submitted three-class experiment."""

import hashlib
import json
import os
from pathlib import Path

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[1]
DATA = Path(os.getenv("GUANKE_DEMO_DATA", str(REPO / "private" / "classroom-data"))).resolve()
ROOT = DATA / "20261105/reshoot-training-v1"
PREPARED = ROOT / "finetune-v2"
OUT = Path(os.getenv("GUANKE_TRAINING_OUTPUT", str(ROOT / "reproduction-v2"))).resolve()


def validate_inputs():
    """Verify the recorded inputs, not the output of a newly selected experiment."""
    if OUT == PREPARED or OUT.is_relative_to(PREPARED):
        raise ValueError(
            "Choose a separate reproduction output; original results are immutable"
        )
    lock = json.loads((HERE / "input-lock.json").read_text(encoding="utf-8"))
    for relative, expected in lock["files"].items():
        source = (DATA / relative).resolve()
        if not source.is_relative_to(DATA):
            raise ValueError("Input path escapes the external data directory")
        with source.open("rb") as stream:
            actual = hashlib.file_digest(stream, "sha256").hexdigest()
        if actual != expected:
            raise ValueError(f"Input digest mismatch: {relative}")
    data = json.loads((PREPARED / "manifest.json").read_text(encoding="utf-8"))
    rows, clips = data["rows"], data["clips"]
    if len(rows) != 625 or len(clips) != 625 or len(data["plans"]) != 5:
        raise ValueError("The frozen 305 + 320 person-clip manifest differs")
    if any(len(clip) not in (2, 3) for clip in clips):
        raise ValueError("Each person-clip requires two or three usable frames")
    if {row["clip_id"] for row in rows} & {"N065", "N078", "N081"}:
        raise ValueError("Reserved collective recordings must not enter training")
    for plan in data["plans"]:
        parts = [set(plan["parts"][key]) for key in ("train", "validation", "test")]
        subjects = [{rows[index]["subject"] for index in part} for part in parts]
        if set.union(*parts) != set(range(625)):
            raise ValueError("Incomplete partition")
        if any(
            parts[i] & parts[j] or subjects[i] & subjects[j]
            for i in range(3)
            for j in range(i + 1, 3)
        ):
            raise ValueError("Person or sample leakage between partitions")
    return {"verified_files": len(lock["files"]), "person_clips": 625, "folds": 5}


if __name__ == "__main__":
    print(json.dumps(validate_inputs()))
