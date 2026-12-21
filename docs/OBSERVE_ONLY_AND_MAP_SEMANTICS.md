# OBSERVE-only boundary and map semantics

**Status:** Required invariant for the first user-testable stage.

## Runtime permissions and screen capture

- Screen capture is performed through Android `MediaProjection` after the system consent dialog.
- `MediaProjection` does not require an `AccessibilityService`.
- The app must not declare or request a gesture-capable AccessibilityService for OBSERVE mode.
- The app must not call `dispatchGesture`, expose a `dispatchTap` helper, send touch injection, or issue movement/gameplay commands.
- Overlay permission is used only for the user-visible floating controller. Notification permission is requested where Android requires it for the foreground capture service.
- The user starts and stops capture explicitly. The app does not interact with the game.

The Android CI quality job has a source-boundary check that fails if gesture-capable AccessibilityService identifiers or gesture-dispatch APIs reappear under `app/src/main`.

## Map output is not a world map

The current `ExplorationMap` is a latest-confirmed-frame geometry candidate snapshot. It is not an accumulated world map and it is not a semantic classification of floor, wall, occupied, free or walkable space.

Map summary schema version: **2**.

| Field | Meaning |
|---|---|
| `kind` | `current_frame_minimap_geometry_candidate` |
| `coordinate_space` | Normalized minimap viewport, not world coordinates |
| `candidate_cells` | Number of cells marked as candidate geometry in the current accepted frame |
| `visible_cells` | Candidate cells also marked visible in that frame |
| `mask_rows` | Binary candidate-geometry mask |
| `state_rows` | Per-cell state encoding described below |
| `observations` | Count of accepted frame observations; not historical cell confidence |
| `world_map_ready` | Always `false` at this stage |
| `world_map_merge_allowed` | Always `false` at this stage |
| `merge_policy` | Replace the previous snapshot with the latest accepted frame; never union unregistered frames |

State encoding:

- `U` = UNKNOWN. No inference of wall, floor, free or walkable.
- `E` = GEOMETRY_CANDIDATE_NOT_VERIFIED.
- `V` = VISIBLE_GEOMETRY_CANDIDATE_NOT_VERIFIED.

The deprecated `occupied_cells` alias was removed because candidate geometry must not be described as occupancy. Consumers must use `candidate_cells` and the explicit `semantic_result`.

## Geometry-overlap metrics are not map registration

The optional per-frame `geometry_overlap_audit` compares two candidate masks directly on the same normalized grid. It is descriptive only: it has no acceptance thresholds, does not estimate a transform, and cannot establish that two frames depict the same level or world location. A high overlap is not permission to merge maps; a low overlap can be caused by pan, zoom, or partial visibility.

The comparator resets when the minimap or geometry is unconfirmed, the mask is invalid/empty, capture lifecycle breaks, or viewport grid dimensions change. Its values are included for diagnostics only. They do not update map memory, screen-mode evidence, ORB quality-gate decisions, or gameplay behavior.

## Conditions for future changes

Do not enable any of the following as part of routine cleanup or release preparation:

- cross-frame/global map fusion;
- world-coordinate claims without a validated pan/zoom registration transform;
- wall, floor, free-space, occupied-space or walkability classification without an independent validated semantic classifier;
- path planning or gameplay input;
- automated game interaction.

Any proposal to leave OBSERVE mode requires a separate design review, labelled test data, explicit user approval, and new tests proving that UNKNOWN remains unknown and that uncertain geometry is not promoted to a semantic class.

## Diagnostic JSON versioning

The nested map summary has its own `schema_version: 2`. The surrounding `DiagnosticVisualizer` details document uses `schema_version: 7` on the geometry-overlap feature branch. These are separate versioned contracts: changing the map summary does not make the top-level diagnostic version interchangeable with the map schema version. The new optional `geometry_overlap_audit` is diagnostic-only and does not change map semantics.
