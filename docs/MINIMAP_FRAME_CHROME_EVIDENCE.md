# Minimap frame chrome continuity evidence

## Purpose

`MinimapDisplayModeClassifier` is an independent, fail-closed diagnostic signal. It compares the fixed minimap frame/chrome signature between consecutive confirmed minimap observations:

- source ROI dimensions;
- top-centre compass gold-pixel fraction;
- left and right frame-rail gold-pixel fractions;
- continuity coverage of the left frame rail.

It is intentionally separate from ORB feature matches and RANSAC. The classifier is reset when the minimap is absent, uncertain, invalid, or capture temporal state is reset.

## Result meanings

- `UNKNOWN`: no prior valid baseline, invalid dimensions/metrics, or missing confirmed structure.
- `VERIFIED_SAME_CHROME`: dimensions match and all measured chrome deltas remain within conservative tolerances.
- `VERIFIED_CHANGED_CHROME`: dimensions or at least one chrome measurement changed beyond tolerance. The current observation becomes the next baseline.

## Critical scope limitation

This signal verifies only stability/change of the minimap's surrounding frame/chrome signature. It does **not** identify the dungeon, level, map region, zoom, viewport content, or world-coordinate continuity. In particular, a different floor can be shown inside an unchanged frame. Therefore:

- this signal is logged for diagnostics only;
- it is **not passed into** `MinimapRegistrationQualityGate`;
- `sameDisplayMode` and `displayModeEvidenceAvailable` in the registration gate remain fail-closed;
- no pairwise registration is accepted on the basis of this classifier;
- `world_map_ready=false` and `world_map_merge_allowed=false` remain unchanged.

## Tolerances

Initial conservative thresholds are absolute normalized-fraction deltas: 0.08 for compass and each rail, and 0.18 for left-rail row coverage. These are engineering starting points, not calibrated production thresholds. They require evaluation against a labelled dataset covering stable frames, overlays, menus, transitions, pan, zoom, level changes, and resized UI.

## Tests

Unit tests cover baseline warm-up, stable chrome, dimension changes, feature changes, invalid/missing evidence, and fail-closed reset behavior. Passing unit tests proves deterministic classifier behavior, not real-world classification accuracy.


## Viewport geometry continuity evidence

`MinimapViewportContentClassifier` compares the extracted 48x48 candidate-geometry mask between consecutive confirmed minimap frames. It reports a stable pattern only when the overlap, centroid, and bounding-extent checks all pass. A translation, changed extent (possible zoom), or changed shape is reported as changed geometry. Invalid or sparse masks clear the baseline and return UNKNOWN.

This is intentionally a diagnostic signal, not a map identity classifier. Two different floors can share similar room geometry, and newly revealed rooms can change the mask. It is therefore not used to authorize registration or merging. The evidence is emitted alongside the existing registration diagnostics; the registration quality gate remains fail-closed. The classifier's thresholds are conservative initial values and must be calibrated against labelled real captures before any future integration.

The 2026-12-18 screen recording demonstrates why frame/chrome alone is insufficient: the outer minimap frame remains stable while the inner map geometry changes substantially, including later map layouts. Neither classifier can yet prove same-floor identity or global coordinates.


## ORB/RANSAC viewport-motion evidence

The analyzer also emits `viewport_motion_evidence`, derived from the independent pairwise ORB + mutual-ratio-match + RANSAC affine estimate already produced by `MinimapPairwiseRegistrar`. It classifies a high-quality transform as stable, pan, zoom, rotation, or combined viewport change. It requires at least 25 inliers, 0.30 inlier ratio, and median reprojection error no greater than 3.5 px; otherwise it returns UNKNOWN. This evidence is diagnostic only and does not change the registration quality gate.

Review of the 2026-12-18 screen recording confirms that the fixed minimap frame can contain a small, partially revealed room/corridor pattern in one moment and a much larger connected dungeon layout later. That is consistent with progressive map reveal and must not automatically be labelled zoom. The binary geometry-mask comparison is therefore only a content-pattern change signal. The ORB/RANSAC transform provides a separate scale/translation estimate from matching local visual features, but repeated dungeon textures and different floors can still produce false correspondences. No result from either classifier proves same-floor identity.

Current behavior remains intentionally conservative: the registration gate still rejects with `DISPLAY_MODE_UNVERIFIED`; no transform is accumulated into world coordinates; `world_map_ready=false` and `world_map_merge_allowed=false`.
