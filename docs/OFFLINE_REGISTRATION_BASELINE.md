# Offline registration baseline — recording from 2026-12-18

**Purpose:** preserve a reproducible reference experiment for transform-direction and anchor-chain checks. This is an offline analysis of one historical screen recording, not a current-build or real-device acceptance test.

## Input and crop

- Recording: `Screenrecorder-2026-12-18-19-30-49-952.mp4`
- Resolution: 1220 × 2712
- Frame rate reported by the container: approximately 30.08 fps
- Duration: approximately 98.56 seconds
- Minimap crop in full-frame coordinates: `y=1930..2259, x=0..314`
- Inner content crop used for registration: `y=96..301, x=38..276` relative to the minimap crop

The recording contains visibly different minimap layouts and marker/UI changes. It must not be treated as a single globally consistent map sequence.

## Experiment

The experiment compared sequential registration composition against an independent direct anchor-to-current estimate.

- Anchor frame: 45.0 s
- Stable comparison segment: subsequent samples through 59.4 s
- Feature image: HSV value channel
- ORB: 1200 features
- Matcher: Hamming BFMatcher
- Lowe ratio: 0.75, applied in both directions
- Correspondences: mutual-best matches
- Transform: `estimateAffinePartial2D` with RANSAC
- RANSAC reprojection threshold: 3 px
- Maximum iterations: 2500
- Confidence: 0.995
- Refinement iterations: 10

## Observations

- In the stable segment, direct anchor estimates were available for eight subsequent samples.
- The comparison values below are produced by the committed offline tool; RMS is measured over a 6 × 5 grid of points in the content crop.
- A repeatable pass over samples at 1.8-second intervals produced the following direct-anchor evidence. RMS is the root-mean-square Euclidean difference between direct and composed transforms evaluated on a 6 × 5 grid of points inside the content crop.

| Target time | Direct matches | Direct RANSAC inliers | RMS disagreement |
|---:|---:|---:|---:|
| 46.8 s | 469 | 469 | 0.000 px |
| 48.6 s | 360 | 360 | 0.017 px |
| 50.4 s | 472 | 471 | 0.017 px |
| 52.2 s | 145 | 143 | 0.088 px |
| 54.0 s | 41 | 40 | 0.115 px |
| 55.8 s | 75 | 72 | 0.185 px |
| 57.6 s | 65 | 63 | 0.138 px |
| 59.4 s | 82 | 79 | 0.306 px |
| 61.2 s | 24 | 24 | unavailable (below 25-inlier minimum) |

- At 61.2 s, the direct estimate had 24 inliers, below the configured minimum of 25; the comparison was correctly treated as unavailable rather than accepted.
- This is useful evidence that the tested transform direction and composition convention agree on this particular stable segment.

## Reproducing the experiment

The repository includes `tools/offline_registration_check.py`. Install Python 3, NumPy, and OpenCV (for example, `pip install numpy opencv-python`), then run:

```bash
python tools/offline_registration_check.py recording.mp4 \
  --start-seconds 45 --step-seconds 1.8 --samples 10 \
  --output registration-report.json
```

The default crop coordinates and estimator parameters match the experiment above. Override `--minimap-roi` and `--content-roi` when the recording uses another screen resolution or minimap placement. The script reports sequential-edge and direct-anchor inliers separately; it withholds RMS comparison if the sequential chain breaks or the direct estimate has fewer than the minimum inliers.

## What this does not prove

- It does not validate registration during live panning, zooming, rotation, transitions, or changing minimap layouts.
- It does not prove that matched features represent the same semantic map locations; repeated UI/overlay features can still match.
- It does not validate the current app build or Android capture lifecycle.
- It does not calibrate the quality-gate thresholds on a labeled dataset.
- It does not authorize map fusion, player localization, pathfinding, or gameplay input.

The current production registrar must remain fail-closed while independent display-mode evidence is unavailable. `world_map_ready` and `world_map_merge_allowed` remain false.

## Next offline dataset

Before enabling any accepted production registration, assemble a labeled set with separate classes for:

1. Stable same-view frames.
2. Translation/panning in each direction.
3. Zoom in and zoom out.
4. Rotation, if the game supports it.
5. UI overlays and repeated decorative patterns.
6. Minimap resize or layout change.
7. Menu, combat, transition, loading, and different-level states.
8. Low-texture, blurred, partially occluded, and corrupted frames.

For each pair, retain the source frames, crop coordinates, expected relation, independently labeled mode identity, and adjudicated inlier correspondences. Report false-accept and false-reject rates as well as transform residuals. A good RANSAC score alone is not an acceptance criterion.


## Additional false-accept probe — same recording, 2026-12-21

This follow-up uses the same uploaded recording but asks a different question: can a visually different minimap layout still produce a strong ORB/RANSAC transform?

### Sampling and presence observations

- The video was sampled at 1.0-second intervals: 99 frames.
- A Python OpenCV 4.13.0 reproduction of the committed ROI and presence thresholds classified 59 samples as PRESENT, 33 as ABSENT, and 7 as UNKNOWN.
- Manually inspected examples: combat frames at 34 s and 42 s were UNKNOWN; a large left-side decorative overlay at 75 s was UNKNOWN; a combat frame at 87 s was ABSENT. These are useful spot checks, not an independently labeled benchmark or a measured false-positive rate.
- A second sequence used the app's 1.8-second capture interval and retained only consecutive samples that the reproduced presence classifier called PRESENT. It yielded 23 adjacent pairs.

### Important observation: a visually different layout passes the numeric gate

The pair at 81.0 s → 82.8 s is visually different: the first crop shows a multi-room/corridor layout, while the second shows a distinct large room layout. The video alone does not provide an authoritative level identifier, so this is recorded as a **visually distinct layout / likely transition**, not a ground-truth level label.

The ORB/RANSAC reproduction nevertheless produced:

| Metric | 81.0 s → 82.8 s |
|---|---:|
| Keypoints (source / target) | 388 / 418 |
| Ratio-test matches | 133 |
| Mutual-best matches | 103 |
| RANSAC inliers | 103 |
| Inlier ratio | 1.000 |
| Median reprojection error | 0.0475 px |
| Scale | 1.00047 |
| Rotation | 0.0282° |
| Translation | -0.0965 / -0.0226 px |
| Inlier grid coverage | 9 cells, 3 columns, 4 rows |
| Numeric quality-gate result, ignoring display-mode evidence | PASS |

For comparison, the visually stable pair 80.0 s → 81.0 s had 293 inliers, 0.0121 px median error, and mean absolute pixel difference 1.39/255. The visually different 81.0 s → 82.8 s pair had mean absolute pixel difference 12.48/255, yet still passed every numeric registration threshold. The inlier visualization shows that a repeated room-like pattern can provide a coherent local fit even when the broader minimap layout changes.

Across the 23 adjacent PRESENT pairs, 18 passed the numeric thresholds when the mandatory independent display-mode evidence check was deliberately omitted. This is not a production acceptance result: the Python reproduction uses OpenCV 4.13.0, while the Android app declares OpenCV 4.14.0, and no Kotlin/Android runtime was executed.

### Engineering consequence

The current production code correctly remains fail-closed: `MinimapPairwiseRegistrar` sets `displayModeEvidenceAvailable=false`, so the quality gate rejects these pairs as `DISPLAY_MODE_UNVERIFIED`. Do **not** enable that flag merely by adding a screen-mode classifier. This recording demonstrates that mode identity alone may not establish that two minimap crops refer to the same map region.

Before any future production registration can be accepted, the design needs an additional independent content-consistency signal and a regression case for 81.0 s → 82.8 s. Candidate approaches include geometry-aware feature masks and aligned crop consistency checks, but their thresholds and failure behavior must be designed and tested against stable, pan/zoom, overlay, and different-layout examples. Do not choose thresholds from this one recording.

The current fail-closed behavior is unchanged. No source code, registration thresholds, map-fusion rules, or device claims were changed by this experiment.
