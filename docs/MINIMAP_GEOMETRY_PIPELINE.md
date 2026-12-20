# Minimap geometry pipeline — milestone 1

## Purpose

Convert the current game minimap frame into a machine-readable geometry candidate. This is a per-frame perception snapshot, not persistent world memory. It is an input for later registration, room/corridor segmentation, player localization and route planning.

## Calibrated crop

The reviewed gameplay recording is 1220×2712. The current crop is x=0, y=1930, width=315, height=330. The inner geometry viewport excludes most of the minimap frame and compass: x=28, y=42, width=259, height=258 within that crop.

Coordinates are normalized to this inner viewport. The crop calibration is tied to the reviewed device resolution and must be rechecked on devices with different screen aspect ratios or game UI scaling.

## Current extraction

MinimapGeometryExtractor:
1. receives the HSV minimap crop after structural presence detection;
2. selects the gold room/corridor outline palette;
3. closes small outline gaps with morphology and fills the external contours;
4. downsamples the candidate region to a 48×48 mask;
5. records candidate bounds, accepted contour count, connected components and the fraction of bright pixels inside candidate geometry;
6. writes the mask into diagnostic JSON and paints it as a translucent overlay on the original minimap.

The mask field is named explored_mask_rows for compatibility with the persistent memory layer, but its semantics remain UNVERIFIED. It is not yet proof of explored floor, current visibility, or walkability. The bright fraction is only a measurement; it is not yet classified as the player's visible radius.

## Current-frame snapshot (no spatial accumulation)

`ExplorationMap` retains only the latest confirmed candidate mask. A valid frame replaces the previous frame; invalid or unconfirmed frames do not erase the last valid snapshot. It does not union cells across frames and does not record world-space observation frequency.

Current registration policy: `SINGLE_FRAME_ONLY_PAN_ZOOM_NOT_REGISTERED`. Automatic zoom, pan and level-transition registration are not implemented. `world_map_ready=false`; do not feed this snapshot to autonomous movement.

## Next engineering milestones

1. Validate the candidate mask visually on the existing recording and independent sessions; quantify overfill, underfill and frame-to-frame mask variation before tuning HSV/density thresholds.
2. Separate solid floor, diagonal hatching, walls and unknown background.
3. Distinguish currently bright/visible regions from dim previously explored regions using temporal evidence, not a single brightness threshold.
4. Detect the player marker and other marker types with temporal tracking and confidence.
5. Register consecutive minimaps across scale/translation changes; reject bad transforms rather than corrupting a future world map.
6. Convert geometry to room polygons, corridor centerlines and a connectivity graph.
7. Test pathfinding on offline maps before any touch automation.

## Safety state

The engine remains OBSERVE-only. No gameplay touch action is invoked by this pipeline.
