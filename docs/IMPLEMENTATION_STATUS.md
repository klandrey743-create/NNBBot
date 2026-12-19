# NNBBot implementation status — 0.1.0

## Current repository baseline

- Android package: `com.nbbbot`; debug package suffix: `.debug`.
- minSdk 26, compileSdk 36, targetSdk 36.
- Kotlin, Android Gradle Plugin 9.4.1, Gradle 9.6.0, JDK 17.
- OpenCV Android AAR from Maven Central.
- GitHub Actions: unit tests, lint, debug APK artifact.

## Implemented in this first source drop

- Native setup screen with overlay and AccessibilityService status checks.
- User-mediated MediaProjection consent and foreground capture service.
- Floating Play/Pause, Stop and Close controller.
- Gesture-only AccessibilityService declaration; it does not inspect app window content.
- Sampled original screenshots in app-private storage.
- OpenCV minimap ROI extraction and red/cyan/yellow candidate masks using normalized provisional ROI.
- JSONL diagnostic events, report/manifest, SHA-256 and ZIP export.
- Optional WorkManager upload to GitHub Release Assets in a private repository.
- Fine-grained token entered on-device and encrypted at rest with Android Keystore; public repositories are rejected.
- Observe-only supervisory state engine and unit tests.

## Not yet implemented / must not be represented as complete

1. Reliable screen classification and OCR.
2. Minimap calibration across device sizes, UI scaling and game states.
3. Semantic detection of player, enemies, doors, explored geometry and exit.
4. World map persistence, frontier detection, reachability, route planning and floor transition.
5. Full processed/interpretation overlays, state history and performance telemetry.
6. Robust uploader behavior for rate limits, expired tokens, large archives, duplicate/retry edge cases and server-side retention.
7. Real-device validation of MediaProjection lifecycle, overlay FGS policy, gesture service and pause/resume.
8. Stable release signing key and automated signed release workflow.

## First device run

1. Install the CI debug APK.
2. Open NNBBot and grant overlay permission.
3. Enable NNBBot gesture service in Android Accessibility settings.
4. Return to NNBBot and grant screen capture consent for each new capture session.
5. Start the game; the bot remains observe-only.
6. Stop the session to create a local diagnostic ZIP.
7. Create a separate private diagnostics repository and a fine-grained token restricted to that repository (Contents read/write, Metadata read). Enter it in the app and test connection.
8. Upload only after verifying the target repository is private. Review the archive before sharing it.

## Engineering rule

Do not enable game actions until screen classification, map interpretation, planner output and action-result verification are replay-tested on real captured frames. CI success is not a substitute for device testing.
