"""Offline clip-head inference and bounded augmentation for scripted experiments."""

from pathlib import Path

import numpy as np

CLASSES = ("engaged", "confused", "bored")
TRAINABLE_BACKBONE = frozenset(
    {
        "model.blocks.6.0.conv_pw.weight",
        "model.blocks.6.0.conv_dw.weight",
        "model.blocks.6.0.se.conv_reduce.weight",
        "model.blocks.6.0.se.conv_reduce.bias",
        "model.blocks.6.0.se.conv_expand.weight",
        "model.blocks.6.0.se.conv_expand.bias",
        "model.blocks.6.0.conv_pwl.weight",
        "model.conv_head.weight",
    }
)


def sample_augmentation(generator, count):
    if not isinstance(count, int) or not 1 <= count <= 512:
        raise ValueError("Bounded nonempty clip count required")
    return {
        "flip": generator.random(count) < 0.5,
        "brightness": generator.uniform(-0.08, 0.08, count).astype(np.float32),
        "contrast": generator.uniform(0.9, 1.1, count).astype(np.float32),
    }


def augment_rgb(frames, flip, brightness, contrast):
    values = np.asarray(frames)
    if values.ndim != 4 or not 2 <= len(values) <= 3 or values.shape[1] != 3:
        raise ValueError("Two or three RGB CHW frames required")
    if values.dtype != np.float32 or not np.isfinite(values).all():
        raise ValueError("Finite float32 RGB required")
    if values.min() < 0 or values.max() > 1:
        raise ValueError("RGB must be within [0,1]")
    if not isinstance(flip, bool | np.bool_):
        raise ValueError("Boolean flip required")
    if not np.isfinite(brightness) or not -0.08 <= brightness <= 0.08:
        raise ValueError("Brightness outside frozen range")
    if not np.isfinite(contrast) or not 0.9 <= contrast <= 1.1:
        raise ValueError("Contrast outside frozen range")
    altered = values[..., ::-1] if flip else values
    return np.clip(
        (altered - np.float32(0.5)) * contrast + np.float32(0.5) + brightness, 0, 1
    ).astype(np.float32)


def validate_head(parameters):
    shapes = {
        "norm.weight": (1280,),
        "norm.bias": (1280,),
        "linear.weight": (3, 1280),
        "linear.bias": (3,),
    }
    if set(parameters) != set(shapes):
        raise ValueError("Clip-head parameter keys differ")
    checked = {}
    for name, shape in shapes.items():
        value = np.asarray(parameters[name])
        if value.shape != shape or value.dtype != np.float32 or not np.isfinite(value).all():
            raise ValueError(f"Invalid clip-head parameter: {name}")
        checked[name] = value
    return checked


def load_head(path: Path):
    with np.load(path, allow_pickle=False) as archive:
        return validate_head({name: archive[name] for name in archive.files})


def clip_logits(features, parameters):
    values = np.asarray(features)
    if values.ndim != 2 or values.shape[1] != 1280 or not 2 <= len(values) <= 3:
        raise ValueError("Two or three real 1280-dimensional frame features required")
    if not np.isfinite(values).all():
        raise ValueError("Features unavailable or nonfinite")
    parameters = validate_head(parameters)
    pooled = values.astype(np.float32).mean(axis=0, dtype=np.float32)
    centered = pooled - pooled.mean(dtype=np.float32)
    variance = (centered**2).mean(dtype=np.float32)
    normalized = centered / np.sqrt(variance + np.float32(1e-5))
    hidden = normalized * parameters["norm.weight"] + parameters["norm.bias"]
    result = hidden @ parameters["linear.weight"].T + parameters["linear.bias"]
    if not np.isfinite(result).all():
        raise ValueError("Clip-head output nonfinite")
    return result
