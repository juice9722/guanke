"""Independently reload exported GPU backbones in the existing CPU environment."""

import hashlib
import json
import sys
import time

import numpy as np
import torch

from config import OUT, PREPARED, validate_inputs


def read(p):
    return json.loads(p.read_text(encoding="utf-8"))


def sha(p):
    with p.open("rb") as f:
        return hashlib.file_digest(f, "sha256").hexdigest()


def main():
    torch.set_num_threads(1)
    torch.set_num_interop_threads(1)
    seed = int(sys.argv[1]) if len(sys.argv) > 1 else 42
    validate_inputs()
    destination = OUT / f"seed-{seed}"
    data = read(PREPARED / "manifest.json")
    inputs = np.load(PREPARED / "inputs.npy", mmap_mode="r", allow_pickle=False)
    checks = []
    started = time.monotonic()
    for fold in [5, 1, 2, 3, 4]:
        test = data["plans"][fold - 1]["parts"]["test"]
        selected = list(range(0, 305, 50))[:6] + [
            test[int(i)] for i in np.linspace(0, len(test) - 1, 6, dtype=int)
        ]
        for arm in ["F0", "F"]:
            assert time.monotonic() - started < 300
            directory = destination / f"fold-{fold}" / arm
            summary = read(directory / "model.json")
            assert sha(directory / "backbone-trusted.pt") == summary["model_sha256"]
            with (directory / "backbone-trusted.pt").open("rb") as stream:
                model = torch.jit.load(stream, map_location="cpu").eval()
            with np.load(directory / "features.npz", allow_pickle=False) as z:
                expected = z["mean_std"][selected]
            with np.load(directory / "head.npz", allow_pickle=False) as z:
                parameters = {k: torch.tensor(z[k]) for k in z.files}
            index = [v for i in selected for v in data["clips"][i]]
            with torch.no_grad():
                features = model(torch.from_numpy(np.array(inputs[index], copy=True)))[
                    0
                ]
                cursor, parts = 0, []
                for i in selected:
                    count = len(data["clips"][i])
                    f = features[cursor : cursor + count]
                    parts.append(torch.cat([f.mean(0), f.std(0, correction=0)]))
                    cursor += count
                pooled = torch.stack(parts)
                logits = torch.nn.functional.linear(
                    torch.nn.functional.layer_norm(
                        pooled[:, :1280],
                        (1280,),
                        parameters["norm.weight"],
                        parameters["norm.bias"],
                        1e-5,
                    ),
                    parameters["linear.weight"],
                    parameters["linear.bias"],
                ).numpy()
            delta = np.abs(pooled.numpy() - expected)
            gpu_logits = np.load(directory / "gpu-logits.npy", allow_pickle=False)[
                selected
            ]
            assert delta.max() <= 0.003 and delta.mean() <= 0.0001
            assert np.array_equal(logits.argmax(1), gpu_logits.argmax(1))
            checks.append(
                {
                    "fold": fold,
                    "arm": arm,
                    "clips": len(selected),
                    "feature_max_abs": float(delta.max()),
                    "feature_mean_abs": float(delta.mean()),
                    "logit_max_abs": float(np.abs(logits - gpu_logits).max()),
                    "classes_equal": True,
                }
            )
            print(
                f"CPU_RELOAD fold={fold} arm={arm} max_feature_delta={delta.max():.8f}",
                flush=True,
            )
    validate_inputs()
    report = {
        "passed": True,
        "seed": seed,
        "checks": checks,
        "input_hashes_preserved": True,
        "seconds": time.monotonic() - started,
        "torch": torch.__version__,
        "model_paths_are_locally_generated": True,
    }
    (destination / "cpu-verification.json").write_text(
        json.dumps(report, indent=2), encoding="utf-8"
    )
    print(json.dumps(report), flush=True)


if __name__ == "__main__":
    main()
