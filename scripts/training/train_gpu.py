"""Matched F0/F arms with per-fold validation stopping; no test scoring here."""

from pathlib import Path
import shutil
import sys
import time

import numpy as np
import torch

from config import DATA, OUT, PREPARED, REPO, ROOT, validate_inputs
from training_core import (
    CLASSES,
    TRAINABLE_BACKBONE,
    ClipHead,
    assert_backbone_guard,
    configure,
    evaluate,
    load_backbone,
    metric,
    read,
    set_backbone_grad,
    sha,
    state_cpu,
    state_digest,
    train_epoch,
    write,
)


def encode(model, stored, clips):
    means, spreads = [], []
    with torch.no_grad():
        for start in range(0, len(clips), 8):
            batch = clips[start : start + 8]
            indices = [v for c in batch for v in c]
            values = torch.from_numpy(np.array(stored[indices], copy=True)).cuda()
            features, _ = model(values)
            cursor = 0
            for c in batch:
                part = features[cursor : cursor + len(c)]
                means.append(part.mean(0).cpu().numpy())
                spreads.append(part.std(0, correction=0).cpu().numpy())
                cursor += len(c)
    mean = np.stack(means).astype(np.float32)
    return mean, np.concatenate([mean, np.stack(spreads)], axis=1).astype(np.float32)


def main():
    seed = int(sys.argv[1]) if len(sys.argv) > 1 else 42
    assert seed in [42, 2026]
    configure()
    validate_inputs()
    OUT.mkdir(parents=True, exist_ok=True)
    prep = read(PREPARED / "preparation.json")
    assert sha(PREPARED / "inputs.npy") == prep["inputs_sha256"]
    assert sha(PREPARED / "manifest.json") == prep["manifest_sha256"]
    inputs = np.load(PREPARED / "inputs.npy", mmap_mode="r", allow_pickle=False)
    data = read(PREPARED / "manifest.json")
    rows, clips = data["rows"], data["clips"]
    labels = np.array([CLASSES.index(r["scripted_label"]) for r in rows])
    gpu_labels = torch.as_tensor(labels, device="cuda", dtype=torch.long)
    destination = OUT / f"seed-{seed}"
    destination.mkdir(exist_ok=False)
    for src in [
        Path(__file__),
        Path(__file__).with_name("training_core.py"),
        REPO / "ai/classroom_ai/posed_finetune.py",
    ]:
        shutil.copyfile(src, destination / src.name)
    # Verify the native tensor path against the already frozen ONNX vectors.
    model = load_backbone()
    old_features = np.load(
        DATA / "20261027/posed-training/shortclip-cache-v1/features.npz",
        allow_pickle=False,
    )["features"]
    old_map = read(
        DATA / "20261027/posed-training/native-preflight-20261029-v1/eligible-map.json"
    )["feature_rows"]
    new_features = np.load(ROOT / "cache-v1/features.npz", allow_pickle=False)[
        "features"
    ]
    check_indices = np.r_[
        np.linspace(0, data["old_frame_count"] - 1, 12, dtype=int),
        data["old_frame_count"]
        + np.linspace(0, len(data["new_frame_map"]) - 1, 12, dtype=int),
    ]
    expected = np.stack(
        [
            old_features[old_map[i]]
            if i < data["old_frame_count"]
            else new_features[
                data["new_frame_map"][i - data["old_frame_count"]]["feature_row"]
            ]
            for i in check_indices
        ]
    )
    with torch.no_grad():
        actual = (
            model(torch.from_numpy(np.array(inputs[check_indices], copy=True)).cuda())[
                0
            ]
            .cpu()
            .numpy()
        )
    delta = np.abs(actual - expected)
    parity = {
        "count": len(check_indices),
        "max_abs": float(delta.max()),
        "mean_abs": float(delta.mean()),
    }
    write(destination / "preflight-parity.json", parity)
    assert delta.max() <= 0.003 and delta.mean() <= 0.0001, parity
    del model
    started = time.monotonic()
    summaries = []
    for fold in [5, 1, 2, 3, 4]:
        plan = data["plans"][fold - 1]
        train, valid = [
            np.array(plan["parts"][k], dtype=np.int64) for k in ["train", "validation"]
        ]
        warmup = None
        for arm in ["F0", "F"]:
            directory = destination / f"fold-{fold}" / arm
            directory.mkdir(parents=True)
            torch.manual_seed(seed)
            torch.cuda.manual_seed_all(seed)
            torch.cuda.reset_peak_memory_stats()
            tick = time.monotonic()
            model, head = load_backbone(), ClipHead().cuda()
            initial = state_cpu(model)
            parameters = [
                v for n, v in model.named_parameters() if n in TRAINABLE_BACKBONE
            ]
            optimizer = torch.optim.AdamW(
                [
                    {"params": head.parameters(), "lr": 0.0003},
                    {"params": parameters, "lr": 0.00001},
                ],
                weight_decay=0.001,
                foreach=False,
            )
            counts = np.bincount(labels[train], minlength=3)
            assert np.all(counts > 0)
            criterion = torch.nn.CrossEntropyLoss(
                weight=torch.tensor(
                    len(train) / (3 * counts), device="cuda", dtype=torch.float32
                )
            )
            order_rng, augmentation_rng = (
                np.random.default_rng(seed),
                np.random.default_rng(seed + 10000),
            )
            history, best, stale, best_epoch = [], -1.0, 0, 0
            best_head, best_backbone = None, None
            for epoch in range(1, 31):
                assert time.monotonic() - started < 1800
                set_backbone_grad(model, arm, epoch)
                loss, schedule = train_epoch(
                    model,
                    head,
                    optimizer,
                    criterion,
                    inputs,
                    clips,
                    gpu_labels,
                    train,
                    order_rng,
                    augmentation_rng,
                )
                logits = evaluate(model, head, inputs, clips, valid)
                score = metric(labels[valid], logits.argmax(1))["macro_f1"]
                record = {
                    "epoch": epoch,
                    "training_loss": loss,
                    "validation_macro_f1": score,
                    "schedule_sha256": schedule,
                    "head_state_sha256": state_digest(state_cpu(head)),
                }
                history.append(record)
                if arm == "F" and epoch <= 3:
                    assert record == warmup[epoch - 1], "Paired warm-up differs"
                if score > best + 1e-12:
                    best, best_epoch, stale = score, epoch, 0
                    best_head = state_cpu(head)
                    best_backbone = {
                        n: v.detach().cpu().clone()
                        for n, v in model.named_parameters()
                        if n in TRAINABLE_BACKBONE
                    }
                else:
                    stale += 1
                write(
                    directory / "progress.json",
                    {"history": history, "best_epoch": best_epoch},
                )
                print(
                    f"fold={fold} seed={seed} arm={arm} epoch={epoch} loss={loss:.5f} valF1={score:.5f} elapsed={time.monotonic() - started:.1f}",
                    flush=True,
                )
                if stale >= 7:
                    break
            changed = assert_backbone_guard(model, initial, arm)
            if arm == "F0":
                warmup = history[:3]
            head.load_state_dict(best_head, strict=True)
            with torch.no_grad():
                for name, value in model.named_parameters():
                    if name in TRAINABLE_BACKBONE:
                        value.copy_(best_backbone[name].cuda())
            head.eval()
            assert_backbone_guard(model, initial, arm)
            logits = evaluate(model, head, inputs, clips, np.arange(len(rows)))
            mean, mean_std = encode(model, inputs, clips)
            np.save(directory / "gpu-logits.npy", logits, allow_pickle=False)
            np.savez_compressed(
                directory / "features.npz", mean=mean, mean_std=mean_std
            )
            np.savez_compressed(
                directory / "head.npz",
                **{n: v.numpy().astype(np.float32) for n, v in best_head.items()},
            )
            np.savez_compressed(
                directory / "backbone-updates.npz",
                **{n: v.numpy().astype(np.float32) for n, v in best_backbone.items()},
            )
            with (directory / "backbone-trusted.pt").open("xb") as stream:
                torch.jit.save(model, stream)
            summary = {
                "fold": fold,
                "seed": seed,
                "arm": arm,
                "best_epoch": best_epoch,
                "stopped_epoch": epoch,
                "best_validation_macro_f1": best,
                "history": history,
                "changed_during_training": changed,
                "paired_warmup_matched": arm == "F",
                "seconds": time.monotonic() - tick,
                "gpu_peak_bytes": torch.cuda.max_memory_allocated(),
                "model_sha256": sha(directory / "backbone-trusted.pt"),
                "production_enabled": False,
            }
            write(directory / "model.json", summary)
            summaries.append(summary)
            write(destination / "partial.json", summaries)
            del model, head, optimizer
            torch.cuda.empty_cache()
    write(
        destination / "training-complete.json",
        {
            "seed": seed,
            "arms": summaries,
            "seconds": time.monotonic() - started,
            "device": torch.cuda.get_device_name(),
            "torch": torch.__version__,
            "numpy": np.__version__,
            "test_scores_inspected": False,
        },
    )


if __name__ == "__main__":
    main()
