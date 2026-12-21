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
