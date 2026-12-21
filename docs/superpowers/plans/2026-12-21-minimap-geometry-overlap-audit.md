# Minimap geometry overlap audit Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [x]`) syntax for tracking.

**Goal:** Add a per-frame diagnostic of overlap between consecutive confirmed minimap candidate-geometry masks without changing registration or map-fusion decisions.

**Architecture:** A pure Kotlin stateful comparator measures direct overlap on the normalized candidate-mask grid. The analyzer records the metrics independently of ORB, lifecycle boundaries reset the comparator, and diagnostic export preserves the metrics per frame.

**Tech Stack:** Kotlin, JUnit 4, Android diagnostics JSON, OpenCV-derived 48×48 mask fixtures.

**Spec:** `docs/superpowers/specs/2026-12-21-minimap-geometry-overlap-audit.md`

## Global Constraints
- OBSERVE-only; no gameplay touch, gesture, or movement.
- Never enable world-map merge; `world_map_ready=false`.
- Geometry mask remains an unverified candidate, not wall/floor/free/walkable ground truth.
- Do not change ORB estimator, registration quality thresholds, display-mode evidence, or anchor-chain behavior.
- Overlap values are diagnostics only; no pass/fail thresholds or transform compensation.

## Review Focus
- Malformed, non-binary, ragged, empty and all-zero masks must not create metrics or preserve stale temporal state.
- Missing/unknown minimap and capture lifecycle resets must prevent comparisons across a gap.
- ORB rejection must not suppress or reset independent geometry overlap metrics.
- A viewport grid size change must reanchor, not compare masks with different dimensions.
- High overlap must never be described as a verified same-level match or accepted transform.

---

### Task 1: Pure Kotlin geometry overlap audit

**Files:**
- Create: `app/src/main/java/com/nbbot/MinimapGeometryOverlapDiagnostic.kt`
- Create: `app/src/test/java/com/nbbot/MinimapGeometryOverlapDiagnosticTest.kt`

**Interfaces:**
- `reset()`
- `observe(frameName: String?, geometryStatus: String?, rawMaskRows: Any?): Map<String, Any?>`
- Output fields: `status`, `reason`, `source_frame`, `target_frame`, `source_candidate_cells`, `target_candidate_cells`, `intersection_cells`, `union_cells`, `iou`, `smaller_mask_containment`, `dice_coefficient`, `area_ratio`, `centroid_distance_normalized`, `coordinate_space`, `alignment`, `diagnostic_only`, `registration_decision`, `world_map_ready`, `world_map_merge_allowed`.

- [x] Write tests first using packed 48×48 masks extracted from video frames 81.0, 82.8, 84.6 and 86.4 s.
- [x] Verify RED through the Android CI Unit Tests job.
- [x] Implement strict mask validation and sequential direct-overlap metrics, without thresholds.
- [x] Verify GREEN for all three recorded pairs and invalid/reset cases.
- [x] Commit the core comparator and tests.

### Task 2: Analyzer and capture lifecycle integration

**Files:**
- Modify: `app/src/main/java/com/nbbot/MinimapAnalyzer.kt`
- Modify: `app/src/main/java/com/nnbbot/CaptureService.kt`
- Modify: `app/src/test/java/com/nbbot/MinimapAnalyzerTest.kt` only if a platform-free integration seam can be tested without adding Robolectric.

**Interfaces:**
- Analyzer output includes `geometry_overlap_audit` as a sibling of `registration`.
- The overlap audit advances on valid geometry even if ORB rejects the pair.
- Capture start, pause/resume, absent/unknown minimap, analysis errors and release reset the overlap audit.

- [x] Integrate the audit after candidate geometry extraction.
- [x] Add a coordinated reset helper for lifecycle breaks only; do not couple resets to ORB quality rejection.
- [x] Review all direct `MinimapPairwiseRegistrar.reset()` call sites and map each lifecycle reason.
- [x] Verify Kotlin compilation, existing tests and OBSERVE-only source guard in CI.
- [x] Commit analyzer/lifecycle integration.

### Task 3: Diagnostic persistence and documentation

**Files:**
- Modify: `app/src/main/java/com/nbbot/DiagnosticVisualizer.kt`
- Modify: `app/src/main/java/com/nnbbot/DiagnosticExporter.kt`
- Modify: `app/src/test/java/com/nbbot/DiagnosticExporterTest.kt`
- Modify: `docs/MINIMAP_GEOMETRY_PIPELINE.md`
- Modify: `docs/OBSERVE_ONLY_AND_MAP_SEMANTICS.md`
- Modify: `docs/IMPLEMENTATION_STATUS.md`
- Modify: `docs/PROJECT_HANDOFF_AND_ROADMAP.md`

- [x] Persist `geometry_overlap_audit` in per-frame JSON and increment DiagnosticVisualizer details schema to 7.
- [x] Carry the audit into the matching frame entry in `registration_audit.json`.
- [x] Add an exporter test that proves the nested audit survives serialization.
- [x] Document exact metric definitions, unaligned normalized-grid semantics, limitations, and no-decision invariants.
- [x] Run full Android CI and review the final diff against this plan/spec.
- [x] Create a PR; do not publish an APK or Release.

## Execution rulings
- Ruling: keep the audit diagnostic-only with no numeric classification thresholds — the available 18.12 recording is useful for spot checks but is not an independently labelled dataset.
- Ruling: compare raw normalized-grid masks without transform compensation — this makes the output interpretable and avoids quietly turning an uncalibrated overlap score into an alignment algorithm.


## Completion record

- TDD RED: Android CI run #405 failed at test compilation with unresolved `MinimapGeometryOverlapDiagnostic`, as intended before production implementation.
- TDD GREEN: Android CI run #413 passed on the implementation head. Final verification: Android CI run #418 passed Unit Tests, Android Lint, embedded workflow Python syntax validation, and OBSERVE-only source guard on final head `6783aad5380caf2b5bacc21bdd779773614c262e`.
- The three recording-derived mask pairs are pinned by pure Kotlin tests; invalid/empty masks, missing frame name, lifecycle reset and dimension changes are covered.
- The audit is integrated independently of ORB, reset on capture lifecycle breaks, persisted in per-frame details JSON schema 7, and retained in `registration_audit.json`.
- No ORB thresholds, world-map flags, ExplorationMap behavior, gameplay input, APK, or release publication changed.
- Final review: self-review (no subagent reviewer tool available). The feature remains unmerged in PR #27 for final human review.
