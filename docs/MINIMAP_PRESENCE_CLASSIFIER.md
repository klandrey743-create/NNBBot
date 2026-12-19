# Minimap presence validation

## Scope

The first perception gate detects only whether the calibrated minimap overlay is present in the ROI. It does not identify the overall game screen, marker semantics, room topology, or a globally registered map.

## Structural evidence

The detector measures gold-frame pixels in three fixed subregions of the calibrated 315x330 ROI: the top-centre compass, the left vertical frame rail, and the right vertical frame rail.

A frame is accepted only when all three cues pass thresholds. Missing or ambiguous evidence fails closed to UNKNOWN. Gold colour counts or isolated inventory borders are not sufficient.

## Real recording samples

Classifier unit tests use feature fractions measured from the uploaded 2026-12-18 recording:
- around second 10: minimap overlay; compass 0.33696, left rail 0.38684, right rail 0.34546 -> PRESENT;
- around second 14: inventory/reward cards; compass 0.00692, left rail 0.05249, right rail 0.55679 -> ABSENT.

These are calibration samples, not a complete validation dataset. Thresholds must be evaluated against more gameplay, inventory, loading, combat, modal and resized-screen frames before the detector can be considered production-grade.

## Safety invariants

- ExplorationMap accepts only features_extracted frames with map_presence=PRESENT and confidence >= 0.80.
- All other frames remain ScreenState.UNKNOWN.
- The bot remains in OBSERVE mode; no taps or navigation actions are enabled.
- Global map registration/auto-zoom/frame alignment remains unimplemented.
