# Android device validation checklist

Status: prepared for manual validation; **not yet executed**.
Target: signed candidate artifact from `main`, produced by manually dispatching `Android CI` with `publish_release=false`. PR #25 is merged; wait for the main CI run after merge to pass, then run the signing verifier on `main` before building the candidate. Record the exact workflow run and source commit SHA.
Mode: OBSERVE-only. Do not enable taps, movement, navigation, or map fusion.

## 0. Preconditions and safety

- [ ] Confirm the candidate workflow run is successful and its source commit is the reviewed `main` HEAD.
- [ ] Download and extract the `NNBBot-signed-release-candidate` Actions artifact from that run; do not use an APK from an older run or PR artifact.
- [ ] Verify Release `applicationId = com.nbbot.debug` (Debug uses `com.nbbot.debug.dev`) and compare the candidate signer with the currently installed app before attempting an update. Do not uninstall the existing app to work around a signature mismatch.
- [ ] Preserve/export any existing diagnostic archive before testing.
- [ ] Keep the game in a harmless/non-critical state. The bot must only capture and observe.
- [ ] Record device model, Android version, app version/commit, screen resolution, and whether battery optimization is enabled.
- [ ] Confirm `world_map_ready=false`, `world_map_merge_allowed=false`; confirm no gameplay input is issued.
- [ ] Confirm the app does not declare/request an AccessibilityService and does not expose gesture/tap dispatch.

## 1. Clean start and normal capture

- [ ] Launch the app and grant screen-capture permission through the Android MediaProjection system prompt.
- [ ] Confirm capture does not require Accessibility permission; only the permissions needed for overlay/notifications and MediaProjection are requested.
- [ ] Start capture once. Confirm the foreground notification appears and the UI reports active capture.
- [ ] Leave capture running for at least 60 seconds.
- [ ] Confirm frames are saved and analyzed; health should reach `OK` (or a clearly explained degraded state).
- [ ] Stop capture normally.
- [ ] Confirm the session reaches `READY`, report/manifest/events exist, and the archive can be opened/exported.
- [ ] Confirm frame count, analyzed count, timestamps, and event sequence are internally consistent.

Expected: no crash, no overlapping session, no zero-byte or partially written JPEGs, no unreported worker still running.

## 2. Pause and resume

- [ ] Start a new capture and wait for several frames.
- [ ] Pause; verify no new frame is processed while paused.
- [ ] Resume; verify capture continues and the first post-resume frame is treated as a fresh registration start (no transform bridged across the pause).
- [ ] Stop normally and verify archive integrity.

Expected: no stale registration chain across pause/resume; no crash or stuck PAUSED state.

## 3. Permission cancellation and failed startup preservation

- [ ] With a valid READY archive present, initiate a new capture and cancel the Android screen-capture permission dialog.
- [ ] Verify the previous archive remains visible and exportable.
- [ ] Repeat with any safe startup failure that can be induced without changing app data (for example, revoke permission before starting, if supported by the OS).
- [ ] Verify no empty new session replaces the previous archive and the service does not remain as a started background service without a foreground notification.

Expected: prior READY/UPLOADED session pointer and files remain intact.

## 4. Duplicate starts and worker-drain protection

- [ ] While capture is active, trigger a second start request if the UI permits it.
- [ ] Stop capture and immediately request another start.
- [ ] If the app reports that the previous worker is still draining/recovery is in progress, wait and retry once.
- [ ] Verify there is never more than one active capture worker/session.

Expected: duplicate/rejected requests do not stop the already active capture; no overlapping HandlerThreads or writes into the same session.

## 5. Interrupted-session recovery

Perform both cases if possible; keep a copy of the archive first.

- [ ] **Process death:** while recording, terminate the app process using Android developer/ADB tooling (do not clear app data). Relaunch the app.
- [ ] **Service destruction:** if a reliable test method is available, stop the service/process unexpectedly while recording and relaunch.
- [ ] Wait for background recovery to finish. Verify state transitions through FINALIZING to READY, or to FAILED with a visible diagnostic reason.
- [ ] Verify report.json, manifest.json, and events.jsonl exist; confirm partial session files are preserved.
- [ ] Attempt a new capture only after recovery finishes.

Expected: no silent deletion of the interrupted session; no new capture while recovery is active; repeated app launches do not corrupt or duplicate the archive.

## 6. Frame conversion and sustained operation

- [ ] Run capture for 3–5 minutes at the device's normal display resolution.
- [ ] Inspect diagnostics for conversion failures, frame-save failures, processing errors, stalls, and dropped frames.
- [ ] Confirm saved JPEGs open and match the screen orientation/dimensions.
- [ ] Confirm memory use does not grow continuously and the device does not become excessively hot.
- [ ] Repeat once with the game minimap visible and once with it absent/covered, if safe.

Expected: no malformed frames; uncertain/absent minimap observations remain UNKNOWN/ABSENT and do not become walls or walkable cells.

## 7. Registration evidence and fail-closed behavior

- [ ] Inspect exported registration audit fields.
- [ ] Confirm `display_mode_evidence_available=false` and `DISPLAY_MODE_UNVERIFIED` is reported while no independent classifier exists.
- [ ] Confirm no pair is accepted into a transform chain solely because ORB/RANSAC produced matches.
- [ ] Check pause/resume, viewport-size change, analysis error, and capture restart boundaries for chain reset/reanchor events.
- [ ] Confirm no global map is generated or merged.

Expected: registration remains diagnostic-only and fails closed when mode evidence is unavailable.

## 8. Archive and regression checks

- [ ] Export the archive and verify the zip opens.
- [ ] Verify manifest entries refer to existing files and there are no stale `.tmp`/`.part` files.
- [ ] Confirm the original READY archive remains available after a cancelled or failed new start.
- [ ] Repeat start → capture → pause → resume → stop at least twice.
- [ ] Capture screenshots of UI states and retain the diagnostic ZIP for review.

## Result record

For each run, record:

- Device / Android:
- App version / PR commit:
- Test section and step:
- PASS / FAIL / NOT RUN:
- Observed behavior:
- Diagnostic event / file evidence:
- Screenshot or archive reference:

A test is PASS only when the expected behavior is supported by device output or the exported diagnostics. Do not mark a test passed based only on the UI appearing normal.

## Release gate

Do not call the app device-validated or release-ready until:
1. all applicable sections 1–8 pass on the intended phone;
2. any failure is fixed and the full CI workflow passes again;
3. package ID and signing compatibility are verified;
4. OBSERVE-only and fail-closed invariants remain intact;
5. the device report and diagnostic archive are retained for review.

This checklist does not authorize APK publication, signing migration, gameplay input, global map fusion, or navigation. PR merge and release publication remain separate decisions.
