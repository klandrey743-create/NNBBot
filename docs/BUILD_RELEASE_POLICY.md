# NNBBot — APK Build and Release Policy

**Status:** Active  
**Applies to:** Every NNBBot APK build and publication

## Required pipeline

1. A change pushed to `main`, a pull request, or a manual workflow run starts GitHub Actions.
2. The `quality` job runs first:
   - `testDebugUnitTest`
   - `lintDebug`
3. The `build-apk` job has an explicit `needs: quality` dependency. It must not start unless the complete quality job succeeds.
4. Only after the quality gate passes does the workflow run `assembleDebug`.
5. The resulting APK is uploaded as a temporary Actions artifact for traceability.
6. A direct-download APK is published to GitHub Releases only for a successful run on `main` (push or manual dispatch on `main`). Pull requests and runs on other branches must not publish a release.

## Release verification before sharing

Never tell the user that an APK is ready, and never share the direct download URL, until all of the following have been verified for the relevant workflow run:

- The workflow run completed with conclusion `success`.
- The `quality` job completed successfully.
- The `build-apk` job completed successfully.
- The GitHub Release exists and contains the `NNBBot.apk` asset.
- The release is marked as the latest release, so the stable URL resolves to the intended build.

Stable direct-download URL:

`https://github.com/klandrey743-create/NNBBot/releases/latest/download/NNBBot.apk`

The Actions artifact ZIP is a secondary diagnostic/traceability copy, not the preferred user download.

## Failure handling

- If unit tests or lint fail, do not build or publish an APK. Fix the cause and rerun the full pipeline.
- If APK assembly fails, do not publish or share a download link.
- If release publication fails, treat the APK as unpublished even if the build job produced an Actions artifact. Resolve the publication error and rerun.
- Do not use an earlier APK as though it were the result of a newer commit.
- Verify the run's commit SHA before describing which source revision the APK contains.

## Scope and limitations

A green CI run proves only the checks actually executed in GitHub Actions. It does not prove real-device behavior for MediaProjection, overlays, AccessibilityService, Android OEM restrictions, or gameplay automation. Those still require physical-device validation.

Current automated quality gates are unit tests and Android lint. Add further automated checks to the `quality` job when they become available and reliable; keep the APK job dependent on the complete quality job.
## In-place update compatibility gate

Before publishing a new APK, the release job must compare it with the latest published release:

- The APK package ID must match the latest update manifest and remain `com.nbbot.debug`.
- The new `versionCode` must be greater than the version in the latest published update manifest; do not rely on a stale hard-coded threshold.
- The new APK signing-certificate SHA-256 set must exactly match the latest published APK. If it differs, stop the release: Android will reject an in-place update, and the app's updater intentionally rejects the mismatched certificate.
- The latest APK and its manifest must agree on package ID and version before they are used as the compatibility baseline.

This protects users from receiving a release that can be downloaded but cannot be installed over their current signed app. If the original signing key for the installed release was lost, no build-system change can recreate it; a one-time uninstall/reinstall migration is required before future in-app updates can work.
