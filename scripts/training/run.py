"""Run an explicit reproduction stage with a bounded child process."""

import argparse
import json
import os
from pathlib import Path
import subprocess
import sys
import time

from config import OUT, validate_inputs


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("stage", choices=("check", "train", "evaluate", "verify"))
    parser.add_argument("--python", default=sys.executable)
    args = parser.parse_args()
    checked = validate_inputs()
    if args.stage == "check":
        print(json.dumps(checked))
        return
    OUT.mkdir(parents=True, exist_ok=True)
    scripts = {
        "train": "train_gpu.py",
        "evaluate": "evaluate_cpu.py",
        "verify": "verify_cpu.py",
    }
    limit = 1800 if args.stage == "train" else 300
    env = {
        **os.environ,
        "CUBLAS_WORKSPACE_CONFIG": ":4096:8",
        "MKL_THREADING_LAYER": "SEQUENTIAL",
    }
    started = time.monotonic()
    status = {
        "stage": args.stage,
        "seed": 42,
        "timeout_seconds": limit,
        "input_checks": checked,
    }
    with (OUT / f"{args.stage}.log").open("x", encoding="utf-8") as log:
        child = subprocess.Popen(
            [
                args.python,
                "-X",
                "utf8",
                str(Path(__file__).with_name(scripts[args.stage])),
                "42",
            ],
            env=env,
            stdout=log,
            stderr=subprocess.STDOUT,
        )
        try:
            status["exit_code"] = child.wait(timeout=limit)
        except subprocess.TimeoutExpired:
            child.kill()
            child.wait()
            status["exit_code"] = -1
            status["timed_out"] = True
    status["elapsed_seconds"] = time.monotonic() - started
    (OUT / f"{args.stage}-status.json").write_text(
        json.dumps(status, indent=2), encoding="utf-8"
    )
    print(json.dumps(status))
    sys.exit(0 if status["exit_code"] == 0 else 1)


if __name__ == "__main__":
    main()
