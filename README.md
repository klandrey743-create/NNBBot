# NNBBot

Kotlin Android application for local No Name Below automation research.

This repository contains the installable app shell, screen-capture and overlay services, local diagnostics, OpenCV minimap-region analysis, and an optional uploader for a separate private diagnostics repository.

Security: no token or signing key is committed. GitHub upload credentials are entered on-device and encrypted with Android Keystore. The uploader refuses public repositories. The current OBSERVE-only app uses user-granted overlay permission (for the floating controller), notification permission where required, and MediaProjection screen-capture consent. It does not declare or require an AccessibilityService.

The initial engine is OBSERVE-only: it does not send gameplay taps, gestures or movement commands. Any future active-control mode requires a separate design review, validated diagnostics and explicit approval. Map output is candidate geometry only, not verified floor/wall/occupancy/walkability. A CI build proves packaging, not physical-device behavior.

See docs/IMPLEMENTATION_STATUS.md.

See [OBSERVE-only boundary and map semantics](docs/OBSERVE_ONLY_AND_MAP_SEMANTICS.md) and [release readiness / device validation](docs/RELEASE_READINESS_DEVICE_VALIDATION.md).
