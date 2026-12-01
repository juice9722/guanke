"""Offline sampling and temporary-seat association; anchors never replace observations."""

import numpy as np
from scipy.optimize import linear_sum_assignment


def five_frame_indices(frame_count, frozen_middle):
    if not isinstance(frame_count, int) or not 5 <= frame_count <= 3600:
        raise ValueError("Video frame count outside experiment bounds")
    indices = [round((frame_count - 1) * fraction) for fraction in [0.1, 0.3, 0.5, 0.7, 0.9]]
    indices[2] = frozen_middle
    if any(not isinstance(index, int) or not 0 <= index < frame_count for index in indices):
        raise ValueError("Invalid sample index")
    if any(a >= b for a, b in zip(indices, indices[1:], strict=False)):
        raise ValueError("Sampling must preserve five distinct ordered frames")
    return indices


def interpolate_box(records, second):
    if not records:
        return None
    if not np.isfinite(second) or second < 0:
        raise ValueError("Invalid target time")
    rows = sorted(records, key=lambda record: record["seconds"])
    times = np.array([row["seconds"] for row in rows], dtype=float)
    boxes = np.array([row["bbox"] for row in rows], dtype=float)
    if boxes.shape != (len(rows), 4) or not np.isfinite(boxes).all():
        raise ValueError("Invalid anchor boxes")
    if not np.isfinite(times).all() or np.any(np.diff(times) <= 0):
        raise ValueError("Invalid anchor times")
    if np.any(boxes[:, 2:] <= boxes[:, :2]):
        raise ValueError("Empty anchor box")
    return np.array([np.interp(second, times, boxes[:, column]) for column in range(4)])


def associate_faces(detections, anchors):
    positions = sorted(anchors)
    if not detections or not positions:
        return {}, []
    costs = np.full((len(detections), len(positions)), 1e6)
    for proposal, detection in enumerate(detections):
        box = np.asarray(detection["bbox"], dtype=float)
        if box.shape != (4,) or not np.isfinite(box).all() or np.any(box[2:] <= box[:2]):
            raise ValueError("Invalid face proposal")
        size, center = box[2:] - box[:2], (box[:2] + box[2:]) / 2
        for column, position in enumerate(positions):
            anchor = np.asarray(anchors[position], dtype=float)
            anchor_size = anchor[2:] - anchor[:2]
            if anchor.shape != (4,) or not np.isfinite(anchor).all() or np.any(anchor_size <= 0):
                raise ValueError("Invalid interpolated anchor")
            anchor_center = (anchor[:2] + anchor[2:]) / 2
            costs[proposal, column] = np.linalg.norm((center - anchor_center) / anchor_size)
            costs[proposal, column] += 0.25 * np.abs(np.log(size / anchor_size)).sum()
    proposals, seats = linear_sum_assignment(costs)
    matches, rejected = {}, []
    for proposal, seat in zip(proposals, seats, strict=True):
        cost = float(costs[proposal, seat])
        alternatives = np.r_[np.delete(costs[proposal], seat), np.delete(costs[:, seat], proposal)]
        margin = float(alternatives.min() - cost) if len(alternatives) else None
        if cost > 1.5 or (margin is not None and margin < 0.2):
            rejected.append(
                {
                    "position": positions[seat],
                    "proposal": int(proposal),
                    "cost": cost,
                    "margin": margin,
                }
            )
        else:
            matches[positions[seat]] = int(proposal)
    return matches, rejected
