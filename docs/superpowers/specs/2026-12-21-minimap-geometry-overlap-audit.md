# Minimap geometry overlap audit — design

**Date:** 2026-12-21  
**Base:** `main` after PR #26 (commit `93d3018ff06a53ae820b918be14b8e3f06ce8596`).

## Goal

Add a separate, diagnostic-only comparison of candidate geometry masks from consecutive confirmed minimap frames. The result must help inspect whether two normalized minimap viewports have similar candidate geometry without changing the ORB registrar, its quality gate, map memory, or gameplay behavior.

## Current evidence

The recording from 2026-12-18 provides useful spot checks using the app's 48×48 filled-contour candidate masks:

| Pair | Source cells | Target cells | Intersection | Union | IoU | Smaller-mask containment |
|---|---:|---:|---:|---:|---:|---:|
| 81.0 → 82.8 s | 491 | 506 | 491 | 506 | 0.97036 | 1.00000 |
| 82.8 → 84.6 s | 506 | 550 | 249 | 807 | 0.30855 | 0.49209 |
| 84.6 → 86.4 s | 550 | 696 | 471 | 775 | 0.60774 | 0.85636 |

The first pair retains room geometry while marker and lighting change. The second is a visually different layout. The third may preserve room geometry while additional regions become visible, but ORB has too few mutual matches to estimate a transform. These are visual spot checks from one recording, not independently adjudicated labels or calibrated thresholds.

## Design

Create `MinimapGeometryOverlapDiagnostic`, a small pure-Kotlin stateful component. For each valid geometry frame it stores the last valid frame name and mask, then compares the current mask directly against that previous mask on the same normalized grid.

Metrics:
- source and target candidate-cell counts;
- intersection and union cell counts;
- IoU = intersection / union;
- smaller-mask containment = intersection / min(source count, target count);
- Dice coefficient = 2 × intersection / (source count + target count);
- smaller/larger candidate-area ratio;
- normalized centroid distance;
- grid width and height.

No translation, rotation, scale compensation, image warp, ORB score, or acceptance threshold is applied. The result describes **unaligned overlap in normalized viewport coordinates**. In particular, low IoU may be caused by pan/zoom or partial visibility, and high IoU does not prove semantic identity.

State rules:
- First valid mask returns `geometry_overlap_warmup` and becomes the baseline.
- Each following valid mask returns `geometry_overlap_computed`, then replaces the baseline.
- Missing/invalid/empty geometry resets the baseline and returns an unavailable reason.
- A grid-size change reanchors on the current valid mask and reports the change; it is not compared across sizes.
- Frame names are required so exported records can be traced.
- The audit runs independently of ORB success/failure. Low feature count must not suppress geometry metrics.

## Integration

- `MinimapAnalyzer` records the audit beside the existing pairwise ORB result.
- Reset the audit with capture lifecycle breaks (new session, pause/resume, absent/unknown minimap, analysis error, release). A rejected ORB pair alone must not reset the independent geometry audit.
- `DiagnosticVisualizer` writes `geometry_overlap_audit` in each frame details JSON. Increment that details schema from 6 to 7.
- `DiagnosticExporter` carries the nested audit into the corresponding frame record in `registration_audit.json`.
- Update geometry pipeline and diagnostics documentation.

## Non-goals and safety

- Do not change ORB matching, `MinimapRegistrationQualityGate`, display-mode evidence, anchor-chain acceptance, `ExplorationMap`, or `BotEngine`.
- Do not classify pairs as same-level/different-level or accepted/rejected from overlap metrics.
- Do not authorize map fusion, world coordinates, player localization, pathfinding, or gameplay input.
- Keep `world_map_ready=false`, `world_map_merge_allowed=false`, and OBSERVE-only.

## Acceptance criteria

1. Pure Kotlin unit tests reproduce the three reference-pair metrics above from masks extracted from the uploaded recording.
2. Tests cover first-frame warmup, sequential reference advancement, invalid/empty masks, missing geometry reset, dimension changes, and explicit no-decision safety fields.
3. Geometry metrics are persisted per frame and retained in `registration_audit.json`.
4. Android CI (Unit Tests, Lint, embedded workflow Python validation, OBSERVE-only guard) passes.
5. Documentation makes clear that metrics are unaligned, diagnostic-only, and not calibrated ground truth.
