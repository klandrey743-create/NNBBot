# Minimap geometry pipeline — milestone 1

## Purpose

Convert the game's minimap into a machine-readable geometry candidate and keep a persistent spatial memory across confirmed frames. This is the input layer for later room/corridor segmentation, player localization and route planning.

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

## Persistent spatial memory

ExplorationMap unions candidate cells from confirmed minimap frames in the same normalized viewport and records observation frequency. This is a first persistent representation, not a global world map.

Current registration policy: fixed minimap viewport only. Automatic zoom, pan and level-transition registration are not implemented. The model explicitly reports world_map_ready=false; do not feed it to autonomous movement.

## Next engineering milestones

1. Validate the candidate mask visually on the existing recording and independent sessions; tune HSV/density thresholds without hardcoding one screenshot.
2. Separate solid floor, diagonal hatching, walls and unknown background.
3. Distinguish currently bright/visible regions from dim previously explored regions using temporal evidence, not a single brightness threshold.
4. Detect the player marker and other marker types with temporal tracking and confidence.
5. Register consecutive minimaps across scale/translation changes; reject bad transforms rather than corrupting the persistent map.
6. Convert geometry to room polygons, corridor centerlines and a connectivity graph.
7. Test pathfinding on offline maps before any touch automation.

## Safety state

The engine remains OBSERVE-only. No gameplay touch action is invoked by this pipeline.
