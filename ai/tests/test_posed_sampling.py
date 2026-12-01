import numpy as np
import pytest

from classroom_ai.posed_sampling import associate_faces, five_frame_indices, interpolate_box


def test_five_indices_are_distinct_and_keep_frozen_middle():
    assert five_frame_indices(5, 2) == [0, 1, 2, 3, 4]
    assert five_frame_indices(100, 50) == [10, 30, 50, 69, 89]
    assert len(set(five_frame_indices(3600, 1800))) == 5


@pytest.mark.parametrize("count,middle", [(4, 2), (3601, 1800), (100, 30), (100, 101)])
def test_sampling_boundaries_rejected(count, middle):
    with pytest.raises(ValueError):
        five_frame_indices(count, middle)


def test_interpolation_uses_geometry_only_and_does_not_fabricate_observations():
    records = [{"seconds": 1, "bbox": [10, 20, 30, 40]}, {"seconds": 3, "bbox": [30, 40, 50, 60]}]
    np.testing.assert_equal(interpolate_box(records, 2), [20, 30, 40, 50])
    np.testing.assert_equal(interpolate_box(records, 0), records[0]["bbox"])
    np.testing.assert_equal(interpolate_box(records, 5), records[1]["bbox"])
    assert interpolate_box([], 1) is None
    with pytest.raises(ValueError):
        interpolate_box(records * 2, 2)


def test_matching_is_one_to_one_and_ambiguous_or_remote_faces_are_rejected():
    anchors = {1: [40, 40, 60, 60], 2: [140, 40, 160, 60]}
    faces = [{"bbox": anchors[2]}, {"bbox": anchors[1]}]
    assert associate_faces(faces, anchors)[0] == {1: 1, 2: 0}
    duplicate = [{"bbox": anchors[1]}, {"bbox": [41, 40, 61, 60]}]
    matches, rejected = associate_faces(duplicate, {1: anchors[1]})
    assert matches == {} and len(rejected) == 1
    assert associate_faces([{"bbox": [400, 400, 420, 420]}], anchors)[0] == {}
    assert associate_faces([], anchors) == ({}, [])


def test_inclusive_cost_boundary_and_invalid_box():
    anchors = {1: [40, 40, 60, 60]}
    assert associate_faces([{"bbox": [70, 40, 90, 60]}], anchors)[0] == {1: 0}
    assert associate_faces([{"bbox": [70.1, 40, 90.1, 60]}], anchors)[0] == {}
    with pytest.raises(ValueError):
        associate_faces([{"bbox": [40, 40, 39, 60]}], anchors)
