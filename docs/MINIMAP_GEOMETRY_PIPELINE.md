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

The current limits are conservative engineering defaults, not calibrated ground truth. The gate only labels evidence as acceptable for diagnostics. Its result explicitly keeps worldMapMergeAllowed=false. No feature matcher, transform estimation, temporal map merge or gameplay behavior is enabled by this class. The next implementation must produce the evidence metrics and validate the limits against labeled frame pairs before any transform can be trusted.

## Next engineering milestones

1. Validate the candidate mask visually on the existing recording and independent sessions; quantify overfill, underfill and frame-to-frame mask variation before tuning HSV/density thresholds.
2. Separate solid floor, diagonal hatching, walls and unknown background.
3. Distinguish currently bright/visible regions from dim previously explored regions using temporal evidence, not a single brightness threshold.
4. Detect the player marker and other marker types with temporal tracking and confidence.
5. Implement pairwise feature matching and transform estimation; emit evidence metrics and reject weak pairs through the quality gate.
6. Validate transform estimates on stable same-mode frames and transitions; only later consider a registered map layer.
7. Convert validated geometry to room polygons, corridor centerlines and a connectivity graph.
8. Test pathfinding on offline maps before any touch automation.

## Safety state

The engine remains OBSERVE-only. No gameplay touch action is invoked by this pipeline.
