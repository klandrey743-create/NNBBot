# NNBBot

Kotlin Android application for local No Name Below automation research.

This repository contains the installable app shell, screen-capture and overlay services, local diagnostics, OpenCV minimap-region analysis, and an optional uploader for a separate private diagnostics repository.

Security: no token or signing key is committed. GitHub upload credentials are entered on-device and encrypted with Android Keystore. The uploader refuses public repositories. Android overlay, Accessibility and MediaProjection consent are granted by the user in system UI.

The initial engine is observe-only. It does not send gameplay taps until the screen classifier, map model, planner and action verification have been validated on real diagnostic sessions. A CI build proves packaging, not physical-device behavior.

See docs/IMPLEMENTATION_STATUS.md.
