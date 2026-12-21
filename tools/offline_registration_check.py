#!/usr/bin/env python3
"""Compare sequential minimap transform composition with direct anchor estimates.

Requires Python 3, numpy, and opencv-python. This is an offline diagnostic tool;
it never changes the Android app or enables map fusion/gameplay input.
"""
import argparse
import json
import math
from pathlib import Path

import cv2
import numpy as np


def parse_roi(value):
    try:
        parts = [int(part.strip()) for part in value.split(",")]
    except ValueError as exc:
        raise argparse.ArgumentTypeError("ROI must contain integers") from exc
    if len(parts) != 4:
        raise argparse.ArgumentTypeError("ROI must be x0,y0,x1,y1")
    x0, y0, x1, y1 = parts
    if x0 < 0 or y0 < 0 or x1 <= x0 or y1 <= y0:
        raise argparse.ArgumentTypeError("ROI bounds must be non-negative and increasing")
    return x0, y0, x1, y1


def extract_frames(video, times, minimap_roi, content_roi):
    cap = cv2.VideoCapture(str(video))
    if not cap.isOpened():
        raise RuntimeError(f"Cannot open video: {video}")
    frames = []
    try:
        for seconds in times:
            cap.set(cv2.CAP_PROP_POS_MSEC, seconds * 1000.0)
            ok, frame = cap.read()
            if not ok:
                raise RuntimeError(f"Cannot read frame at {seconds:.3f}s")
            mx0, my0, mx1, my1 = minimap_roi
            if my1 > frame.shape[0] or mx1 > frame.shape[1]:
                raise RuntimeError("Minimap ROI exceeds source frame dimensions")
            minimap = frame[my0:my1, mx0:mx1]
            cx0, cy0, cx1, cy1 = content_roi
            if cy1 > minimap.shape[0] or cx1 > minimap.shape[1]:
                raise RuntimeError("Content ROI exceeds minimap crop dimensions")
            content = minimap[cy0:cy1, cx0:cx1]
            frames.append(cv2.cvtColor(content, cv2.COLOR_BGR2HSV)[:, :, 2])
    finally:
        cap.release()
    return frames


def mutual_ratio_matches(matcher, source, target, ratio):
    if source is None or target is None:
        return [], 0
    forward = matcher.knnMatch(source, target, k=2)
    reverse = matcher.knnMatch(target, source, k=2)
    reverse_best = {
        pair[0].queryIdx: pair[0].trainIdx
        for pair in reverse
        if len(pair) >= 2 and pair[0].distance < ratio * pair[1].distance
    }
    mutual = []
    ratio_count = 0
    for pair in forward:
        if len(pair) < 2 or pair[0].distance >= ratio * pair[1].distance:
            continue
        ratio_count += 1
        match = pair[0]
        if reverse_best.get(match.trainIdx) == match.queryIdx:
            mutual.append(match)
    return mutual, ratio_count


def estimate(features, source_index, target_index, matcher, args):
    source_kp, source_des = features[source_index]
    target_kp, target_des = features[target_index]
    matches, ratio_count = mutual_ratio_matches(matcher, source_des, target_des, args.ratio)
    if len(matches) < 3:
        return None, len(matches), ratio_count, 0
    source_points = np.float32([source_kp[m.queryIdx].pt for m in matches])
    target_points = np.float32([target_kp[m.trainIdx].pt for m in matches])
    matrix, mask = cv2.estimateAffinePartial2D(
        source_points, target_points, method=cv2.RANSAC,
        ransacReprojThreshold=args.ransac_px,
        maxIters=args.max_iterations,
        confidence=args.confidence,
        refineIters=args.refine_iterations,
    )
    inliers = int(mask.sum()) if matrix is not None and mask is not None else 0
    return matrix, len(matches), ratio_count, inliers


def homogeneous(matrix):
    return np.vstack((matrix, np.array([0.0, 0.0, 1.0]))) if matrix is not None else None


def grid_rms(direct, composed, width, height):
    xs = np.linspace(20.0, width - 20.0, 6)
    ys = np.linspace(20.0, height - 20.0, 5)
    points = np.array([[x, y, 1.0] for y in ys for x in xs], dtype=np.float64).T
    delta = (direct @ points)[:2] - (composed @ points)[:2]
    return float(math.sqrt(float(np.mean(np.sum(delta * delta, axis=0)))))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("video", type=Path)
    parser.add_argument("--start-seconds", type=float, required=True)
    parser.add_argument("--step-seconds", type=float, default=1.8)
    parser.add_argument("--samples", type=int, default=10)
    parser.add_argument("--minimap-roi", type=parse_roi, default=parse_roi("0,1930,315,2260"),
                        help="x0,y0,x1,y1 in full-frame coordinates")
    parser.add_argument("--content-roi", type=parse_roi, default=parse_roi("38,96,277,302"),
                        help="x0,y0,x1,y1 relative to minimap crop")
    parser.add_argument("--max-features", type=int, default=1200)
    parser.add_argument("--ratio", type=float, default=0.75)
    parser.add_argument("--min-inliers", type=int, default=25)
    parser.add_argument("--ransac-px", type=float, default=3.0)
    parser.add_argument("--max-iterations", type=int, default=2500)
    parser.add_argument("--confidence", type=float, default=0.995)
    parser.add_argument("--refine-iterations", type=int, default=10)
    parser.add_argument("--output", type=Path)
    args = parser.parse_args()
    if args.samples < 2 or args.step_seconds <= 0 or args.max_features <= 0:
        parser.error("samples must be >= 2; step-seconds and max-features must be positive")

    times = [args.start_seconds + i * args.step_seconds for i in range(args.samples)]
    frames = extract_frames(args.video, times, args.minimap_roi, args.content_roi)
    orb = cv2.ORB_create(args.max_features)
    matcher = cv2.BFMatcher(cv2.NORM_HAMMING, crossCheck=False)
    features = [orb.detectAndCompute(frame, None) for frame in frames]
    height, width = frames[0].shape

    composed = np.eye(3, dtype=np.float64)
    chain_available = True
    results = [{"time_seconds": times[0], "role": "anchor"}]
    for index, seconds in enumerate(times[1:], start=1):
        edge, edge_matches, edge_ratio, edge_inliers = estimate(
            features, index - 1, index, matcher, args
        )
        edge_accepted = edge is not None and edge_inliers >= args.min_inliers
        if not edge_accepted:
            chain_available = False
        elif chain_available:
            composed = homogeneous(edge) @ composed

        direct, direct_matches, direct_ratio, direct_inliers = estimate(
            features, 0, index, matcher, args
        )
        direct_available = direct is not None and direct_inliers >= args.min_inliers
        rms = grid_rms(homogeneous(direct), composed, width, height) \
            if chain_available and direct_available else None
        results.append({
            "time_seconds": seconds,
            "sequential_matches": edge_matches,
            "sequential_ratio_test_matches": edge_ratio,
            "sequential_inliers": edge_inliers,
            "sequential_edge_accepted_for_comparison": edge_accepted,
            "direct_matches": direct_matches,
            "direct_ratio_test_matches": direct_ratio,
            "direct_inliers": direct_inliers,
            "direct_available": direct_available,
            "grid_rms_disagreement_px": rms,
        })

    report = {
        "video": str(args.video),
        "sample_times_seconds": times,
        "minimap_roi_xyxy": args.minimap_roi,
        "content_roi_xyxy_relative_to_minimap": args.content_roi,
        "content_size_px": {"width": width, "height": height},
        "parameters": {
            "orb_features": args.max_features,
            "matcher": "BF_HAMMING_MUTUAL_LOWE_RATIO",
            "lowe_ratio": args.ratio,
            "ransac_reprojection_threshold_px": args.ransac_px,
            "ransac_max_iterations": args.max_iterations,
            "ransac_confidence": args.confidence,
            "ransac_refine_iterations": args.refine_iterations,
            "minimum_inliers_for_comparison": args.min_inliers,
            "comparison_grid": "6x5",
        },
        "results": results,
        "safety_note": "Offline diagnostic only; no map fusion, navigation, or gameplay input is authorized.",
    }
    output = json.dumps(report, indent=2)
    if args.output:
        args.output.write_text(output + "\n", encoding="utf-8")
    else:
        print(output)


if __name__ == "__main__":
    main()
