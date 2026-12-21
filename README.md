# NNBBot

Kotlin Android application for local No Name Below automation research.

This repository contains the installable app shell, screen-capture and overlay services, local diagnostics, OpenCV minimap-region analysis, and an optional uploader for a separate private diagnostics repository.

Security: no token or signing key is committed. GitHub upload credentials are entered on-device and encrypted with Android Keystore. The uploader refuses public repositories. The current OBSERVE-only app uses user-granted overlay permission (for the floating controller), notification permission where required, and MediaProjection screen-capture consent. It does not declare or require an AccessibilityService.

The initial engine is OBSERVE-only: it does not send gameplay taps, gestures or movement commands. Any future active-control mode requires a separate design review, validated diagnostics and explicit approval. Map output is candidate geometry only, not verified floor/wall/occupancy/walkability. A CI build proves packaging, not physical-device behavior.

See [read-only game asset discovery](docs/GAME_ASSET_DISCOVERY.md) and docs/IMPLEMENTATION_STATUS.md.

Build safety: a manual `Android CI` dispatch on `main` creates a signed device-test candidate artifact by default (`publish_release=false`). A public GitHub Release is created only by a separate explicit `publish_release=true` dispatch after device preflight and user approval. See [APK build and release policy](docs/BUILD_RELEASE_POLICY.md).

See [OBSERVE-only boundary and map semantics](docs/OBSERVE_ONLY_AND_MAP_SEMANTICS.md) and [release readiness / device validation](docs/RELEASE_READINESS_DEVICE_VALIDATION.md).
