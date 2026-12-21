# Release readiness and real-device validation

**Purpose:** define the evidence required before a signed release is published and before NNBBot can be called ready for regular use.

> A green CI run is necessary but not sufficient. Unit tests and Android Lint do not exercise MediaProjection, Android foreground-service policy, overlays on the target OEM, actual installer handoff, in-place updates, or process recovery on a physical device.

## Current verified state (2026-12-21)

- PR #21, #23 and #24 are merged into `main`.
- PR #23 hardens updater manifest and APK metadata validation and makes release publication manual-only.
- PR #24 records the historical signing evidence and corrects the earlier false suggestion that the last release used a temporary runner key.
- Last published release: `build-222-1`, Actions run [50605118495](https://github.com/klandrey743-create/NNBBot/actions/runs/50605118495).
- The run logs show `ANDROID_SIGNING_BUNDLE` was present and decoded. Published APK signer SHA-256: `ee8cd83b4a4bdb0e40b6731d65c7dc5b76eebfde7779ebe7c125b0bb78da1573`.
- The initial verifier-only PR #25 head passed CI in run [50751002333](https://github.com/klandrey743-create/NNBBot/actions/runs/50751002333). The PR was subsequently expanded with signing-contract checks, removal of AccessibilityService APIs, candidate-only map semantics, a non-publishing signed-candidate build path and documentation corrections. Consult PR #25 for the latest head and CI status. The verifier has not yet been run on `main`, so the current secret's signer is not yet confirmed.
- No new APK has been published as part of this work.
- No physical-device integration report is available. Device validation remains blocked/pending.
- Release package ID is `com.nbbot.debug`; Debug package ID is `com.nbbot.debug.dev`.
- Current source uses MediaProjection for user-consented screen capture. The gesture-capable AccessibilityService, its manifest declaration and configuration have been removed. CI now rejects reintroduction of AccessibilityService APIs, gesture descriptors or gesture-dispatch calls under `app/src/main`.
- Pairwise registration remains fail-closed. Map summary schema version 2 uses only `candidate_cells` and `visible_cells`; the ambiguous `occupied_cells` alias is removed. `world_map_ready=false` and `world_map_merge_allowed=false`. No global map fusion, path planning or gameplay input is enabled. See `OBSERVE_ONLY_AND_MAP_SEMANTICS.md`.

## Release process: avoid circular gates

There are two separate decisions:

1. **Pre-publication candidate validation:** run the signing verifier on `main`, then manually dispatch `Android CI` on `main` with `publish_release=false` (the default). This creates a signed candidate artifact without publishing a GitHub Release. Install that candidate over the existing app and complete Gates 1–3 and 5 on the target phone.
2. **Publication:** after those gates pass, obtain explicit user approval and manually dispatch again with `publish_release=true`. The workflow builds and publishes a new, higher-version signed Release APK.
3. **Post-publication update validation:** complete Gate 4 by updating the installed candidate from inside NNBBot to the newly published Release. Only then claim that the in-app update path has been end-to-end validated.

Gate 4 cannot be a prerequisite for the first publication because its test requires a published release. A successful publication alone does not mean Gate 4 passed. The signed candidate artifact is not discoverable by the in-app updater.

## Gate 1 — signing, package and version preflight

- [x] Historical evidence: `ANDROID_SIGNING_BUNDLE` was present and successfully decoded for `build-222-1`.
- [ ] Run the non-publishing signing verifier on `main`; compare the current repository secret with the latest published APK signer.
- [ ] Confirm the permanent keystore and bundle are securely backed up. Do not generate a replacement key.
- [ ] Candidate Release APK package ID is exactly `com.nbbot.debug`.
- [ ] Candidate versionCode exceeds the latest published versionCode.
- [ ] Candidate APK passes `apksigner verify`.
- [ ] Candidate signer exactly matches the published signer. If not, stop; migration requires a separate explicit user decision.
- [ ] Never uninstall as a diagnostic step. Before any separately approved migration, export diagnostics and preserve credentials/tokens.

## Gate 2 — install and basic Android integration

On the actual target phone, record Android version, device model, package name, installed versionCode and installed signer SHA-256 before testing.

- [ ] Download and extract the `NNBBot-signed-release-candidate` Actions artifact produced by a manual `publish_release=false` run on `main`.
- [ ] Install the candidate APK over the existing app using Android's installer; do not uninstall first. If Android rejects it, stop and investigate package/signature/version rather than wiping the app.
- [ ] Launch app; verify no crash and expected version is displayed.
- [ ] Grant only required permissions using Android system prompts: overlay permission if needed for the floating controller, notification permission where applicable, and MediaProjection consent at capture start.
- [ ] Confirm no AccessibilityService enablement is requested or required.
- [ ] Start screen observation through MediaProjection consent.
- [ ] Confirm foreground notification/service remains active during capture.
- [ ] Confirm frames and diagnostic events are written to the intended session.
- [ ] Stop capture normally; confirm service exits and archive reaches READY.
- [ ] Cancel MediaProjection consent; verify previous READY archive remains accessible.
- [ ] Verify screen rotation, app background/foreground and display lock/unlock do not cause false map updates.

## Gate 3 — lifecycle and recovery

- [ ] Run a short capture and stop normally.
- [ ] Run a longer capture (at least 10 minutes); monitor frame cadence, memory, heat and service stability.
- [ ] During capture, force-stop the process from Android Settings (do not use gameplay input). Relaunch app.
- [ ] Confirm interrupted session is recovered or explicitly marked FAILED with diagnostics preserved; no new session may overwrite it while the old worker is alive.
- [ ] Confirm a new capture can start only after previous worker termination/recovery.
- [ ] Confirm partial `.tmp`/`.part` files do not appear as completed frames or archives.
- [ ] Confirm export can be opened and includes manifest, events, report and available frame files.

## Gate 4 — updater end-to-end (post-publication)

- [ ] Confirm the installed signed candidate package is `com.nbbot.debug` and its signer matches the published release signer.
- [ ] After the user-approved Release is published, from the installed candidate app check for updates; verify the new Release metadata and manifest are accepted.
- [ ] Verify APK download completes and SHA-256 matches the published manifest.
- [ ] Verify updater rejects wrong package, wrong signer, bad digest, invalid tag and non-increasing version.
- [ ] Launch Android package installer from FileProvider URI and complete installation.
- [ ] Verify the published Release installs over the candidate without uninstall when signer continuity is expected.
- [ ] Relaunch app; verify settings/diagnostics survive the candidate-to-Release update and displayed versionCode increases.
- [ ] Repeat update check; it should report no newer version.

## Gate 5 — observe-only safety and perception evidence (pre-publication)

- [ ] Verify the app contains no AccessibilityService or callable gesture/tap path.
- [ ] Verify no code sends gameplay taps, gestures or movement commands.
- [ ] Verify `UNKNOWN` never becomes `WALL` or `WALKABLE`.
- [ ] Verify map output is explicitly a candidate geometry snapshot, not occupied/free/walkable classification.
- [ ] Verify `world_map_ready=false` and no cross-frame/global merge is allowed.
- [ ] Capture representative sessions with stable viewport, panning, zoom, overlays and screen transitions.
- [ ] Inspect pairwise correspondence visualizations and false matches; do not infer registration quality from inlier count alone.
- [ ] Keep pairwise registration fail-closed until an independent display-mode classifier is implemented and validated on labelled data.
- [ ] Do not enable global map fusion, path planning or gameplay input as part of release smoke testing.

## Test report template

For every device run, record:

- Date/time:
- Device model / Android version:
- APK versionName / versionCode:
- Package ID:
- APK signer SHA-256:
- Test gate and case:
- Steps performed:
- Expected result:
- Actual result:
- Diagnostic session/archive ID:
- Result: PASS / FAIL / BLOCKED
- Relevant logs or screenshots (redact tokens and personal data):

## Release decision

Do not claim full release readiness from CI alone. Publish only after pre-publication Gates 1–3 and 5 pass on the intended phone and the user explicitly approves the release dispatch. Gate 4 is a separate post-publication validation. Do not claim the updater is end-to-end proven until Gate 4 has a real-device PASS report. Do not claim device validation until a report with actual device evidence exists.
