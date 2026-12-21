# Minimap geometry pipeline — milestone 1

## Purpose

Convert the current game minimap frame into a machine-readable geometry candidate. This is a per-frame perception snapshot, not persistent world memory. It is an input for later registration, room/corridor segmentation, player localization and route planning.

## Calibrated crop

The reviewed gameplay recording is 1220×2712. The current outer crop is x=0, y=1930, width=315, height=330. The inner geometry viewport is now derived from proportional margins calibrated against that 315×330 crop: left=38, top=96, right=38, bottom=28. At the reference size this produces x=38, y=96, width=239, height=206 within the outer crop.

The inner margins scale independently with the actual outer-crop width and height. This fixes the inner crop geometry when the crop is resized; it does not make the outer screen ROI adaptive to arbitrary UI relocation or aspect-ratio changes. The outer ROI still uses normalized screen coordinates calibrated against the reviewed device/video and must be checked on other layouts.

## Current extraction

MinimapGeometryExtractor:
1. receives the HSV minimap content ROI after structural presence detection;
2. selects the gold room/corridor outline palette;
3. closes small outline gaps with morphology and fills the external contours;
4. downsamples the candidate region to a 48×48 mask;
5. records candidate bounds, accepted contour count, connected components and the fraction of bright pixels inside candidate geometry;
6. writes the mask into diagnostic JSON and paints it as a translucent overlay on the original minimap.

The mask field is named explored_mask_rows for compatibility with the existing data contract, but its semantics remain UNVERIFIED. It is not proof of explored floor, current visibility, or walkability. The bright fraction is only a measurement; it is not yet classified as the player's visible radius. Filling external contours can overfill holes or non-floor regions, so the resulting cells remain geometry candidates.

## Current-frame snapshot (no spatial accumulation)

ExplorationMap retains only the latest confirmed candidate mask. A valid frame replaces the previous frame; invalid or unconfirmed frames do not erase the last valid snapshot. It does not union cells across frames and does not record world-space observation frequency.

Current registration policy: SINGLE_FRAME_ONLY_PAN_ZOOM_NOT_REGISTERED. Automatic zoom, pan and level-transition registration are not implemented. world_map_ready=false; do not feed this snapshot to autonomous movement.

## Pairwise registration quality contract

MinimapRegistrationQualityGate defines a fail-closed acceptance contract for a future pairwise transform estimator. It rejects display-mode changes, weak feature support, poor inlier ratio, high median reprojection error, implausible scale/rotation/translation, invalid dimensions and non-finite metrics.

The current limits are conservative engineering defaults, not calibrated ground truth. The gate only labels evidence as acceptable for diagnostics. Its result explicitly keeps worldMapMergeAllowed=false.

MinimapPairwiseRegistrar now implements the first estimator pass:
1. use the V channel of the confirmed inner content ROI as grayscale input;
2. extract up to 1,200 ORB keypoints/descriptors;
3. match consecutive confirmed frames with Hamming KNN and a 0.75 ratio test;
4. estimate a 4-DoF similarity transform with RANSAC (3 px reprojection threshold);
5. compute inlier count/ratio, median inlier reprojection error, scale, rotation and translation;
6. pass those metrics through MinimapRegistrationQualityGate and save them in the per-frame JSON.

The reference frame advances after every confirmed frame, even when a pair is rejected. An absent/unknown minimap or analysis error resets the temporal reference so the matcher cannot bridge across a hidden/uncertain interval. The reported transform maps points from the previous content viewport into the current content viewport.

A preliminary offline run over the 18.12 recording sampled at about 1.8-second intervals found long stable sequences whose pairwise estimates stayed close to scale 1, near-zero rotation/translation and low residual. Other frame pairs produced coherent scale/translation changes, while UI transitions often produced too few inliers or implausible transforms. This supports trying pairwise registration, but does not validate a global map or the current thresholds. The recording is a single session and the display-mode label currently means only that both adjacent frames passed the minimap-presence gate; it is not a semantic classifier for every game overlay.

The quality gate also rejects transforms whose inliers are concentrated in too few cells of a 4×4 grid (at least four occupied cells spanning at least two rows and two columns are required). This reduces the chance that a small UI detail or local texture patch dominates an otherwise numerically plausible fit. The threshold is a conservative heuristic and must be calibrated against labeled device frames.

The estimator is diagnostic-only. It does not warp images, update ExplorationMap, fuse observations, localize the player or authorize navigation. Even an accepted pair remains a candidate requiring independent validation.

DiagnosticExporter now writes registration_audit.json for each exported session. It lists per-frame status/reason and transform metrics, and aggregates status/reason counts plus min/median/max metrics for accepted diagnostic candidates. The report deliberately keeps pairwise registration separate from global map registration: world_map_ready=false and world_map_merge_allowed=false. The audit makes it possible to assess an entire session instead of cherry-picking successful frame pairs, but it is not a substitute for labeled ground truth.

Each confirmed frame now carries its source filename into the pairwise registrar. The registrar records the exact previous/target frame names and a deterministic sample of up to 200 Lowe-ratio matches, including the RANSAC inlier flag and descriptor distance. DiagnosticVisualizer writes `frames/bot_map/pairwise_audit_<target-frame>.jpg`: source and target minimap crops side by side, green lines for RANSAC inliers and red lines for ratio-test matches rejected as RANSAC outliers. Coordinates are relative to the inner content viewport and are offset into the saved crops only for drawing. The artifact is diagnostic evidence, not a corrected/warped image. Older sessions without pairwise correspondence records cannot be retroactively rendered and require a new capture.

## Independent geometry-overlap diagnostic

`MinimapGeometryOverlapDiagnostic` compares the 48×48 `explored_mask_rows` from consecutive confirmed geometry frames. It is deliberately independent of the ORB result: a low ORB match count does not suppress these metrics.

It reports:
- source/target candidate-cell counts;
- intersection, union and symmetric-difference counts;
- IoU, smaller-mask containment, Dice coefficient and smaller/larger area ratio;
- normalized centroid distance;
- exact source/target frame names and grid dimensions.

The comparison is a direct cell-for-cell comparison in `NORMALIZED_MINIMAP_VIEWPORT_GRID`. It does not estimate pan/zoom, compensate translation, warp masks, or classify a pair. There are no overlap thresholds and no accepted/rejected state. Low overlap may reflect pan/zoom or partial visibility; high overlap is not proof of same-level identity.

Reference spot checks from the 18.12.2026 video, using the app's same contour-fill and 48×48 thresholding pipeline:

| Pair | Source / target cells | Intersection / union | IoU | Smaller-mask containment |
|---|---:|---:|---:|---:|
| 81.0 → 82.8 s | 491 / 506 | 491 / 506 | 0.97036 | 1.00000 |
| 82.8 → 84.6 s | 506 / 550 | 249 / 807 | 0.30855 | 0.49209 |
| 84.6 → 86.4 s | 550 / 696 | 471 / 775 | 0.60774 | 0.85636 |

These are visual spot checks from one recording, not independently adjudicated ground truth or calibrated thresholds. The last pair illustrates why the overlap metric should remain descriptive: a likely partial-visibility case can retain considerable mask containment while ORB has too few features to estimate a transform.

Temporal state resets on a missing/invalid/empty geometry mask, ABSENT/UNKNOWN minimap, OpenCV/analysis error, capture start, pause/resume and release. A grid-size change reanchors instead of comparing incompatible masks. An ORB pair rejection alone does not reset this independent geometry sequence.

The audit is stored as `geometry_overlap_audit` in per-frame details JSON (schema version 7) and retained for each frame in `registration_audit.json`. Implementation and documentation currently live on PR #27's feature branch; CI run #416 passed all configured quality checks on head `8eebc7718d6acca58bdb90dc3b41a2a1e5687457`. The change has not yet been merged into `main`. It does not modify `ExplorationMap`, `MinimapRegistrationQualityGate`, anchor-chain decisions, or world-map merge flags. `world_map_ready=false` and `world_map_merge_allowed=false` remain unchanged.

## Next engineering milestones

1. Validate the candidate mask visually on the existing recording and independent sessions; quantify overfill, underfill and frame-to-frame mask variation before tuning HSV/density thresholds.
2. Separate solid floor, diagonal hatching, walls and unknown background.
3. Distinguish currently bright/visible regions from dim previously explored regions using temporal evidence, not a single brightness threshold.
4. Detect the player marker and other marker types with temporal tracking and confidence.
5. Validate pairwise estimates against manually labeled frame pairs and fresh device sessions; use registration_audit.json to quantify candidate/rejected rates and failure reasons.
6. Improve display-mode classification so overlays, menus, map transitions and actual minimap frames are not treated as equivalent.
7. Add a frame-pair visual audit showing source/target keypoints, inliers, rejected matches and estimated transform; do not warp or fuse maps yet.
8. Only after independent validation, design a graph of registered frame relationships and test loop consistency before creating any global map layer.
9. Convert validated geometry to room polygons, corridor centerlines and a connectivity graph.
10. Test pathfinding on offline maps before any touch automation.

## Safety state

The engine remains OBSERVE-only. No gameplay touch action is invoked by this pipeline.

## Exported map-summary contract (schema version 2)

The runtime summary is deliberately named and typed as candidate geometry:

- `candidate_cells`: number of candidate-geometry cells in the latest accepted frame.
- `visible_cells`: subset of candidate cells also marked visible in that frame.
- `state_rows`: `U` = UNKNOWN, `E` = unverified geometry candidate, `V` = visible unverified geometry candidate.
- `world_map_ready=false` and `world_map_merge_allowed=false`.
- `merge_policy=REPLACE_WITH_LATEST_CONFIRMED_FRAME_NO_UNREGISTERED_UNION`.

The former `occupied_cells` alias has been removed because it incorrectly implied semantic occupancy. Do not interpret any candidate cell as WALL, FLOOR, FREE, OCCUPIED or WALKABLE. See [OBSERVE-only boundary and map semantics](OBSERVE_ONLY_AND_MAP_SEMANTICS.md) for the complete contract.
