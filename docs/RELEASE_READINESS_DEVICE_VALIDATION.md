# Release readiness and real-device validation

**Baseline:** `main` after PR #23 (`9bcce43386184853a430a8e0335b434590b78670`); PR #21 and PR #23 are squash-merged.  
**Purpose:** define evidence required before publishing a release APK or calling the app ready for daily use.

> CI success is necessary but not sufficient. Unit tests and Android Lint do not exercise MediaProjection, Android foreground-service policy, FileProvider installation, actual APK signing continuity, or recovery on a physical device.

## Current verified state

- PR #21 is merged into `main`.
- The main-branch workflow run for the merge completed successfully: Unit Tests and Android Lint passed.
- The signed production APK job was skipped; no release APK was produced by that run.
- No physical-device integration test has been recorded for this commit.
- Release application ID is `com.nbbot.debug`; debug application ID is `com.nbbot.debug.dev`.
- The last published release `build-222-1` was produced by successful Actions run [50605118495](https://github.com/klandrey743-create/NNBBot/actions/runs/50605118495). Its logs show `Decode permanent signing key` succeeded, `ANDROID_SIGNING_BUNDLE` was present, and the APK signer SHA-256 was `ee8cd83b4a4bdb0e40b6731d65c7dc5b76eebfde7779ebe7c125b0bb78da1573`.
- Therefore, there is direct evidence that the repository secret and permanent signing bundle were available and used for the last published release. The earlier suggestion that this APK may have used an ephemeral runner key was incorrect.
- The current workflow compares the candidate signer with the latest published APK and fails closed on mismatch unless the one-time migration input is explicitly enabled. Do not generate a new key or perform a signing migration unless a real comparison proves it is necessary.
- The secret's current value cannot be read through repository source inspection, but the successful build log proves it was usable for `build-222-1`.

## Release gates

### Gate 1 — signing and package preflight

- [x] Historical evidence: `ANDROID_SIGNING_BUNDLE` was present and successfully decoded for release `build-222-1` (Actions run 222).
- [ ] Confirm the existing permanent keystore and bundle are securely backed up. Do not generate a replacement key just because a new release workflow is being prepared; never commit the key or send it in chat.
- [ ] Candidate APK package name is exactly `com.nbbot.debug`.
- [ ] Candidate versionCode is greater than the latest published versionCode.
- [ ] Candidate APK signature is verified with apksigner.
- [ ] If the signer differs from the published APK, migration is explicitly accepted and the user is warned that old installations need a one-time uninstall/reinstall.
- [ ] Before any uninstall, export diagnostics and securely preserve any app credentials/tokens that would otherwise be lost. Android Keystore data is removed with the app.

### Gate 2 — install and basic Android integration

On the actual target phone, record Android version, device model, installed package name, installed versionCode, and installed signer SHA-256 before testing.

- [ ] Install the candidate APK using the intended initial-install or migration path.
- [ ] Launch app; verify no crash and expected version is displayed.
- [ ] Grant only the permissions needed for the test, using Android system prompts.
- [ ] Start screen observation through MediaProjection consent.
- [ ] Confirm foreground notification/service remains active during capture.
- [ ] Confirm frames and diagnostic events are written to the intended session.
- [ ] Stop capture normally; confirm service exits and archive reaches READY.
- [ ] Repeat with user cancelling MediaProjection consent; previous READY archive must remain accessible.
- [ ] Verify screen rotation, app backgrounding/foregrounding, and display lock/unlock behavior are handled safely (no false map updates).

### Gate 3 — lifecycle and recovery

- [ ] Run a short capture and stop normally.
- [ ] Run a longer capture (at least 10 minutes); monitor frame cadence, memory, heat, and service stability.
- [ ] During capture, force-stop the process from Android Settings (do not use gameplay input). Relaunch app.
- [ ] Confirm interrupted session is recovered or explicitly marked FAILED with diagnostics preserved; no new session may overwrite it while the old worker is alive.
- [ ] Confirm a new capture can start only after previous worker termination/recovery.
- [ ] Confirm partial `.tmp`/`.part` files do not appear as completed frames or archives.
- [ ] Confirm export can be opened and includes manifest, events, report, and available frame files.

### Gate 4 — updater end-to-end

- [ ] Confirm installed release package is `com.nbbot.debug`.
- [ ] Publish a candidate release only after Gates 1–3 pass.
- [ ] From the installed app, check for updates; verify release metadata and manifest are accepted.
- [ ] Verify APK download completes and SHA-256 matches the published manifest.
- [ ] Verify updater rejects wrong package, wrong signer, bad digest, invalid tag, and non-increasing version.
- [ ] Launch Android package installer from FileProvider URI and complete installation.
- [ ] Verify update installs over the existing app without uninstall when signer continuity is expected.
- [ ] Relaunch app; verify settings/diagnostics survive update and displayed versionCode increases.
- [ ] Repeat update check; it should report no newer version.

### Gate 5 — observe-only safety and perception evidence

- [ ] Verify app does not send gameplay taps, gestures, or movement commands.
- [ ] Verify `UNKNOWN` never becomes `WALL` or `WALKABLE`.
- [ ] Verify `world_map_ready=false` and `world_map_merge_allowed=false`.
- [ ] Capture representative sessions with stable viewport, panning, zoom, overlays, and screen transitions.
- [ ] Inspect pairwise correspondence visualizations and false matches; do not infer registration quality from inlier count alone.
- [ ] Keep pairwise registration fail-closed until an independent display-mode classifier is implemented and validated on labelled data.
- [ ] Do not enable global map fusion, path planning, or gameplay input as part of release smoke testing.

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

A successful CI run alone does **not** authorize release. Publish only when Gates 1–4 pass on the intended phone and Gate 5 confirms the observe-only invariants. Do not assume signing migration is needed: the last published release was signed with the permanent bundle (SHA-256 above). Only consider migration if the actual candidate signer differs from that published certificate, and then treat it as a separate, explicitly approved one-time installation event. Do not claim device validation until a test report with actual device evidence exists.
