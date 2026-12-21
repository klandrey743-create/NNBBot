# NNBBot — APK build and release policy

**Status:** Active  
**Applies to:** Every NNBBot CI run, signed APK build, and publication.

## Workflow triggers and what they do

The authoritative workflow is `.github/workflows/android-ci.yml`.

| Trigger | Quality checks | Signed candidate artifact | GitHub Release publication |
|---|---:|---:|---:|
| Push to `main` | Yes | No | No |
| Push to `feature/**` | Yes | No | No |
| Pull request | Yes | No | No |
| Manual dispatch on `main`, default inputs | Yes | Yes, after quality passes | **No** |
| Manual dispatch on `main`, `publish_release=true` | Yes | Yes | Yes, after candidate build succeeds |
| Manual dispatch on another ref | Yes | No | No |

The build job is guarded by both `github.ref == 'refs/heads/main'` and `github.event_name == 'workflow_dispatch'`. A push, pull request, or commit-message convention cannot build a signed candidate or publish a release.

The `publish_release` input defaults to `false`. A manual run therefore creates a signed APK artifact for device testing and does not publish a GitHub Release. Publication requires the separate explicit input `publish_release=true`, successful candidate build, and prior user approval.

## Quality job

The `quality` job runs, in order:

- `gradle --no-daemon testDebugUnitTest`
- `gradle --no-daemon lintDebug`
- syntax compilation of every embedded Python heredoc in `.github/workflows/*.yml` (without executing the scripts or accessing secrets)
- an OBSERVE-only source-boundary check that fails if `AccessibilityService`, `GestureDescription`, `android.accessibilityservice`, `dispatchGesture`, `dispatchTap` or `canPerformGestures` reappears under `app/src/main`

The signed candidate build has `needs: quality` and cannot run unless the complete quality job succeeds.

## Signed candidate build

A manual dispatch on `main` builds the **Release** variant using `assembleRelease`, not `assembleDebug`.

Before creating an artifact, the workflow:

1. Reads the existing `ANDROID_SIGNING_BUNDLE` repository secret. It must be the established PKCS12 signing bundle; do not generate a replacement as part of routine builds.
2. Verifies the APK signature.
3. Verifies package ID `com.nbbot.debug`.
4. Verifies that the new `versionCode` exceeds the latest published manifest version.
5. Validates the latest manifest schema, release tag, APK asset name, package ID, positive Android versionCode, non-empty versionName and SHA-256; then verifies the published APK's package/versionCode/versionName and file digest against that manifest.
6. Compares the candidate signing-certificate SHA-256 set with the integrity-verified latest published APK. A mismatch fails closed unless the one-time migration input is explicitly enabled by an authorized maintainer after a separate user-approved migration decision.
7. Generates `NNBBot-update.json` with the APK SHA-256, package, version and release tag.
8. Uploads `NNBBot.apk` and `NNBBot-update.json` as the Actions artifact `NNBBot-signed-release-candidate` (14-day retention).

The candidate build job has only `contents: read` permission. It cannot create or modify GitHub Releases.

Version values are derived from the GitHub Actions run:
- `versionCode = 1000 + GITHUB_RUN_NUMBER * 100 + GITHUB_RUN_ATTEMPT`
- `versionName = 0.2.<GITHUB_RUN_NUMBER>.<GITHUB_RUN_ATTEMPT>`
- release tag: `build-<GITHUB_RUN_NUMBER>-<GITHUB_RUN_ATTEMPT>`

The APK's package ID is `com.nbbot.debug`; the development Debug variant uses `com.nbbot.debug.dev`.

## Optional publication job

The separate `publish-release` job runs only when all conditions are true:

- the event is `workflow_dispatch`;
- the selected ref is `main`;
- `publish_release=true`;
- the signed candidate build job succeeded.

It downloads the candidate artifact, rechecks its package, tag and SHA-256, then publishes `NNBBot.apk` and `NNBBot-update.json` to GitHub Releases. Only this job receives `contents: write` permission.

## Approval and release verification

A green CI run or signed candidate artifact is not authorization to publish. The safe sequence is:

1. Run the workflow manually on `main` with the default `publish_release=false`.
2. Install the signed candidate on the target phone and complete pre-publication device Gates 1–3 and 5 in `RELEASE_READINESS_DEVICE_VALIDATION.md`.
3. Obtain explicit user approval for publication.
4. Manually dispatch the workflow on `main` with `publish_release=true`.
5. Verify the resulting GitHub Release and complete post-publication updater Gate 4.

Never tell the user that a public release is ready, or share a new release download URL, until the relevant run has been checked:

- workflow run conclusion is `success`;
- `quality`, signed candidate build and publication jobs completed successfully;
- the release exists and contains both expected assets;
- the release tag and source commit are correct;
- the release is the intended latest release.

Stable direct-download URL, only after verifying the new release:

`https://github.com/klandrey743-create/NNBBot/releases/latest/download/NNBBot.apk`

An Actions artifact is a signed device-test candidate, not a published release. Do not describe it as the latest app update or imply that the in-app updater can discover it.

## Failure handling

- If tests or lint fail, do not build or publish. Fix the cause and rerun checks.
- If signing, package/version compatibility or APK verification fails, treat the candidate as invalid.
- If publication fails, treat the candidate as unpublished.
- Do not substitute an older APK for a newer source revision.
- Verify the workflow run's commit SHA before describing which source revision an artifact or release contains.
- Never expose signing passwords, private key bytes, upload tokens or other secrets in logs, issues or chat.

## Signing continuity

The last published release, `build-222-1`, was built by Actions run [50605118495](https://github.com/klandrey743-create/NNBBot/actions/runs/50605118495). Its logs show the permanent signing bundle was decoded and its signer SHA-256 was:

`ee8cd83b4a4bdb0e40b6731d65c7dc5b76eebfde7779ebe7c125b0bb78da1573`

This is evidence that the permanent key was used for that release; the previous claim that it was signed by an ephemeral runner key was incorrect. The non-publishing `Verify existing Android release signing key` workflow checks whether the current repository secret still matches the published APK. It must not create a key or publish a release.

Do not generate a new key, uninstall the installed app, or perform a migration unless a real signer comparison demonstrates a mismatch and the user explicitly approves the migration.

## Scope and limitations

CI proves only the checks that ran in GitHub Actions. It does not prove real-device behavior for MediaProjection, foreground services, overlays, OEM restrictions, APK installer handoff, update continuity, capture lifecycle, or recovery. These require physical-device validation.

The app's first-stage operating mode is OBSERVE-only. No AccessibilityService, gameplay taps, gestures, movement commands, path planning, or global map fusion are permitted in this stage. The CI source-boundary check and unit tests enforce part of this contract; the full device behavior still requires physical-device validation. See `OBSERVE_ONLY_AND_MAP_SEMANTICS.md`.
