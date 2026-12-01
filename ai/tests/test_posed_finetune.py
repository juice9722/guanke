import numpy as np
import pytest

from classroom_ai.posed_finetune import (
    CLASSES,
    TRAINABLE_BACKBONE,
    augment_rgb,
    clip_logits,
    load_head,
    sample_augmentation,
)


def parameters():
    return {
        "norm.weight": np.ones(1280, np.float32),
        "norm.bias": np.zeros(1280, np.float32),
        "linear.weight": np.zeros((3, 1280), np.float32),
        "linear.bias": np.array([1, 3, 2], np.float32),
    }


def test_clip_shared_augmentation_and_bounds():
    frame = np.linspace(0, 1, 3 * 4 * 5, dtype=np.float32).reshape(3, 4, 5)
    frames = np.stack([frame, frame, frame])
    actual = augment_rgb(frames, True, 0.05, 1.05)
    assert actual.min() >= 0 and actual.max() <= 1
    np.testing.assert_array_equal(actual[0], actual[1])
    np.testing.assert_array_equal(actual[1], actual[2])
    np.testing.assert_allclose(
        augment_rgb(frames, False, 0, 1), frames, atol=np.finfo(np.float32).eps
    )


def test_independent_generators_produce_paired_orders_and_augmentations():
    left, right = np.random.default_rng(42), np.random.default_rng(42)
    aug_left, aug_right = np.random.default_rng(10042), np.random.default_rng(10042)
    for _ in range(3):
        np.testing.assert_array_equal(left.permutation(19), right.permutation(19))
        paired_left, paired_right = (
            sample_augmentation(aug_left, 8),
            sample_augmentation(aug_right, 8),
        )
        for key, value in paired_left.items():
            np.testing.assert_array_equal(value, paired_right[key])
    first, second = (
        sample_augmentation(np.random.default_rng(10042), 50),
        sample_augmentation(np.random.default_rng(10042), 50),
    )
    for name in first:
        np.testing.assert_array_equal(first[name], second[name])
    assert np.all(np.abs(first["brightness"]) <= 0.08)
    assert np.all((first["contrast"] >= 0.9) & (first["contrast"] <= 1.1))


@pytest.mark.parametrize("count", [2, 3])
def test_head_uses_real_frame_mean_and_class_order(count):
    values = np.random.default_rng(42).normal(size=(count, 1280)).astype(np.float32)
    weights = parameters()
    assert CLASSES[int(clip_logits(values, weights).argmax())] == "confused"
    weights["linear.weight"][0] = np.arange(1280, dtype=np.float32) / 1280
    np.testing.assert_allclose(
        clip_logits(values, weights), clip_logits(values[::-1], weights), atol=1e-6
    )


@pytest.mark.parametrize("count", [0, 1, 4])
def test_unavailable_or_excess_frames_rejected(count):
    with pytest.raises(ValueError):
        clip_logits(np.zeros((count, 1280), np.float32), parameters())


def test_invalid_head_or_augmentation_rejected(tmp_path):
    values = np.zeros((2, 1280), np.float32)
    values[0, 0] = np.nan
    with pytest.raises(ValueError):
        clip_logits(values, parameters())
    with pytest.raises(ValueError):
        augment_rgb(np.zeros((2, 3, 4, 4), np.float32), False, 0.09, 1)
    weights = parameters()
    file = tmp_path / "head.npz"
    np.savez(file, **weights)
    np.testing.assert_array_equal(
        clip_logits(np.zeros((2, 1280), np.float32), load_head(file)), weights["linear.bias"]
    )
    weights["linear.bias"][0] = np.inf
    with pytest.raises(ValueError):
        clip_logits(np.zeros((2, 1280), np.float32), weights)


def test_only_non_bn_stage_parameters_are_allowlisted():
    assert len(TRAINABLE_BACKBONE) == 8
    assert "model.conv_head.weight" in TRAINABLE_BACKBONE
    assert all(".bn" not in name and "running_" not in name for name in TRAINABLE_BACKBONE)
