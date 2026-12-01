import cv2
import numpy as np
import pytest

from classroom_ai.face import estimate_head_angles


@pytest.mark.parametrize("pitch", [0, -25, 25])
def test_camera_coordinates_recover_frontal_and_tilted_pitch(pitch):
    model = np.array(
        [
            (0, 0, 0),
            (0, 330, 65),
            (-225, -170, 135),
            (225, -170, 135),
            (-150, 150, 125),
            (150, 150, 125),
        ],
        dtype=np.float64,
    )
    # An independently specified camera projects a face in front of the lens.
    rotation = np.array([np.deg2rad(pitch), 0.0, 0.0])
    camera = np.array([[640.0, 0.0, 320.0], [0.0, 640.0, 240.0], [0.0, 0.0, 1.0]])
    projected, _ = cv2.projectPoints(
        model, rotation, np.array([0.0, 0.0, 1500.0]), camera, np.zeros(4)
    )
    landmarks = np.zeros((468, 2))
    landmarks[[1, 152, 33, 263, 61, 291]] = projected.reshape(-1, 2)
    actual = estimate_head_angles(landmarks, 640, 480)
    assert actual == pytest.approx((pitch, 0.0, 0.0), abs=1e-5)
