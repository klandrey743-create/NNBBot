# Permanent APK signing and in-app updates

## Current signing identity — do not replace it

- User-facing Release APK application ID: `com.nbbot.debug`.
- Debug application ID: `com.nbbot.debug.dev`.
- Release signing secret: `ANDROID_SIGNING_BUNDLE` in GitHub Actions repository secrets.
- Expected keystore format: `PKCS12`.
- The same permanent signing certificate must be used for every normal Release APK so Android can install updates over an existing installation.

The last published release, `build-222-1`, was produced by Actions run [50605118495](https://github.com/klandrey743-create/NNBBot/actions/runs/50605118495). The run logs show that `ANDROID_SIGNING_BUNDLE` was present and the permanent signing key was decoded successfully. The published APK signer SHA-256 was:

`ee8cd83b4a4bdb0e40b6731d65c7dc5b76eebfde7779ebe7c125b0bb78da1573`

The earlier statement that this release used a temporary runner key was wrong and is superseded by this evidence. **Do not create a new key, uninstall the installed app, or plan a signing migration based on that earlier statement.**

The current value of a GitHub secret cannot be read from repository source. Run the manually triggered, non-publishing `Verify existing Android release signing key` workflow on `main` to compare the current secret with the published APK. That verifier must pass before treating current secret continuity as confirmed.

## Initial repository setup only

The following procedure is for a repository that has never had a permanent release key. It is **not** a step to repeat for this existing repository.

1. On a trusted computer with JDK 17 or newer, run `python3 tools/create_signing_bundle.py` from a local clone.
2. The script creates a PKCS12 keystore and an `ANDROID_SIGNING_BUNDLE.txt` payload locally.
3. Securely back up both files in a separate protected location.
4. In GitHub repository Settings → Secrets and variables → Actions, create repository secret `ANDROID_SIGNING_BUNDLE` using the complete payload.
5. Never commit either generated file, attach it to an issue, or send it in chat.

The bundle contains the private signing key and passwords. Losing it prevents future releases from updating installations signed by that key. Never paste key material or passwords into ChatGPT.

## Release versioning and assets

The manual Release workflow builds the Release variant and publishes:

- `NNBBot.apk`
- `NNBBot-update.json`

Version values are generated from the Actions run:
- `versionCode = 1000 + GITHUB_RUN_NUMBER * 100 + GITHUB_RUN_ATTEMPT`
- `versionName = 0.2.<run_number>.<run_attempt>`
- tag: `build-<run_number>-<run_attempt>`

The workflow requires the new versionCode to exceed the latest published manifest version, and checks that the latest APK and manifest agree.

## How an in-app update works

1. The user taps Check updates / Update inside NNBBot.
2. The app reads the latest GitHub Release and its update manifest.
3. It validates manifest fields, release tag, package ID and increasing version.
4. It downloads the APK and verifies SHA-256.
5. It verifies the APK package ID and signing certificate against the installed app.
6. It opens the Android system installer using a FileProvider content URI.
7. Android displays its confirmation UI; the user confirms installation.

The app cannot silently bypass Android's installation confirmation or install an APK whose signing identity is incompatible with the installed package.

## One-time signing-key migration — exceptional only

A migration is relevant only if a real comparison proves that the current candidate signer differs from the signer of the latest published APK. The release workflow fails closed by default.

Only after an explicit user-approved migration decision may an authorized maintainer manually dispatch `Android CI` on `main` with `allow_signing_key_migration=true`. This is not a routine update. Existing installations signed with the old certificate cannot be updated in place and require a separately planned uninstall/reinstall.

Before any such uninstall:
- export and verify all diagnostic sessions that must be retained;
- preserve any credentials that cannot be recovered;
- warn that uninstall removes app-local files and the app's Android Keystore encryption key;
- plan to configure the GitHub upload token again after reinstall.

No migration is currently justified by the historical evidence. Do not use the migration input merely to make a failed signing check pass.

## Workflow boundaries

- Pushes, pull requests and ordinary CI runs perform quality checks only.
- A signed Release APK is built and published only by an explicit manual dispatch on `main`, after quality passes and after user approval.
- The signing bundle is required for Release signing; Debug builds are not substitutes for the user-facing Release APK.
- The separate signing verifier is read-only with respect to releases: it does not generate keys, build APKs or publish releases.
