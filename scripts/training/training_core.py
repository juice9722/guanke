"""Shared frozen-protocol Torch operations, only imported in the existing GPU env."""

import hashlib
import json
import os
import sys

import numpy as np
import torch
from torch import nn

from config import DATA, REPO

sys.path.insert(0, str(REPO / "ai"))
from classroom_ai.posed_finetune import TRAINABLE_BACKBONE, sample_augmentation  # noqa: E402
from classroom_ai.posed_finetune import CLASSES as CLASSES  # noqa: E402

PREFLIGHT = DATA / "20261027/posed-training/native-preflight-20261029-v1"


def read(path):
    return json.loads(path.read_text(encoding="utf-8"))


def write(path, value):
    path.write_text(json.dumps(value, ensure_ascii=False, indent=2), encoding="utf-8")


def sha(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def configure():
    assert torch.cuda.is_available(), "CUDA unavailable; no CPU fallback"
    assert os.environ.get("CUBLAS_WORKSPACE_CONFIG") == ":4096:8"
    assert os.environ.get("MKL_THREADING_LAYER") == "SEQUENTIAL"
    torch.set_num_threads(1)
    torch.set_num_interop_threads(1)
    torch.use_deterministic_algorithms(True)
    torch.backends.cuda.matmul.allow_tf32 = False
    torch.backends.cudnn.allow_tf32 = False
    torch.backends.cudnn.benchmark = False


class ClipHead(nn.Module):
    def __init__(self):
        super().__init__()
        self.norm = nn.LayerNorm(1280, eps=1e-5)
        self.dropout = nn.Dropout(0.35)
        self.linear = nn.Linear(1280, 3)

    def forward(self, features):
        return self.linear(self.dropout(self.norm(features)))


def load_backbone():
    path = PREFLIGHT / "native-b0-traced-v2.pt"
    expected = "90f9e31bf2fd99f53816784fc51e149f60170d77c33cc766e110b4c303572781"
    assert sha(path) == expected
    with path.open("rb") as stream:
        model = torch.jit.load(stream, map_location="cuda")
    model.eval()
    for value in model.parameters():
        value.requires_grad_(False)
    assert TRAINABLE_BACKBONE <= {name for name, _ in model.named_parameters()}
    return model


def state_cpu(model):
    return {
        name: value.detach().cpu().clone() for name, value in model.state_dict().items()
    }


def state_digest(state):
    digest = hashlib.sha256()
    for name, value in sorted(state.items()):
        digest.update(name.encode())
        digest.update(value.detach().cpu().contiguous().numpy().tobytes())
    return digest.hexdigest()


def assert_backbone_guard(model, original, arm):
    changed = []
    for name, value in model.state_dict().items():
        if not torch.equal(value.detach().cpu(), original[name]):
            changed.append(name)
    permitted = TRAINABLE_BACKBONE if arm == "F" else set()
    assert set(changed) <= permitted, (
        f"Frozen state changed: {set(changed) - permitted}"
    )
    graph = model.inlined_graph
    assert all(
        list(node.inputs())[5].toIValue() is False
        for node in graph.findAllNodes("aten::batch_norm")
    )
    assert all(
        list(node.inputs())[-1].toIValue() is False
        for node in graph.findAllNodes("aten::_convolution")
    )
    return changed


def set_backbone_grad(model, arm, epoch):
    for name, value in model.named_parameters():
        value.requires_grad_(arm == "F" and epoch >= 4 and name in TRAINABLE_BACKBONE)
    model.eval()


def metric(labels, predicted):
    confusion = np.zeros((3, 3), dtype=int)
    for actual, inferred in zip(labels, predicted, strict=True):
        confusion[int(actual), int(inferred)] += 1
    recall, f1 = [], []
    for index in range(3):
        tp = confusion[index, index]
        denominator = confusion[index].sum() + confusion[:, index].sum()
        recall.append(
            float(tp / confusion[index].sum()) if confusion[index].sum() else 0.0
        )
        f1.append(float(2 * tp / denominator) if denominator else 0.0)
    return {
        "n": len(labels),
        "accuracy": float(np.trace(confusion) / len(labels)),
        "macro_f1": float(np.mean(f1)),
        "recall": recall,
        "confusion": confusion.tolist(),
    }


def pool_clips(model, stored, clips, selected, augmentation=None):
    indices = [index for clip in selected for index in clips[int(clip)]]
    tensor = torch.from_numpy(np.array(stored[indices], copy=True)).to("cuda")
    if augmentation is not None:
        mean = tensor.new_tensor([0.485, 0.456, 0.406]).reshape(1, 3, 1, 1)
        scale = tensor.new_tensor([0.229, 0.224, 0.225]).reshape(1, 3, 1, 1)
        rgb = tensor * scale + mean
        cursor = 0
        for offset, clip in enumerate(selected):
            count = len(clips[int(clip)])
            part = rgb[cursor : cursor + count]
            if augmentation["flip"][offset]:
                part = part.flip(-1)
            part = torch.clamp(
                (part - 0.5) * float(augmentation["contrast"][offset])
                + 0.5
                + float(augmentation["brightness"][offset]),
                0,
                1,
            )
            rgb[cursor : cursor + count] = part
            cursor += count
        tensor = (rgb - mean) / scale
    features, _ = model(tensor)
    result, cursor = [], 0
    for clip in selected:
        count = len(clips[int(clip)])
        if count not in [2, 3]:
            raise ValueError("Unusable clip must not be predicted")
        result.append(features[cursor : cursor + count].mean(dim=0))
        cursor += count
    return torch.stack(result)


def evaluate(model, head, stored, clips, selected):
    head.eval()
    outputs = []
    with torch.no_grad():
        for start in range(0, len(selected), 8):
            outputs.append(
                head(pool_clips(model, stored, clips, selected[start : start + 8]))
                .cpu()
                .numpy()
            )
    return np.concatenate(outputs)


def train_epoch(
    model,
    head,
    optimizer,
    criterion,
    stored,
    clips,
    labels,
    train,
    order_rng,
    augmentation_rng,
):
    head.train()
    order = train[order_rng.permutation(len(train))]
    losses, schedule = [], hashlib.sha256()
    for start in range(0, len(order), 8):
        selected = order[start : start + 8]
        augmentation = sample_augmentation(augmentation_rng, len(selected))
        schedule.update(selected.tobytes())
        for key in ["flip", "brightness", "contrast"]:
            schedule.update(augmentation[key].tobytes())
        optimizer.zero_grad(set_to_none=True)
        pooled = pool_clips(model, stored, clips, selected, augmentation)
        loss = criterion(head(pooled), labels[selected])
        assert torch.isfinite(loss), "Nonfinite training loss"
        loss.backward()
        parameters = [
            v
            for v in list(head.parameters()) + list(model.parameters())
            if v.requires_grad
        ]
        torch.nn.utils.clip_grad_norm_(parameters, 1.0, foreach=False)
        optimizer.step()
        losses.append(float(loss.detach().cpu()))
    return float(np.mean(losses)), schedule.hexdigest()
