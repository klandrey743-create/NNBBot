# Permanent APK signing and in-app updates

## What changes

- User-facing Release APKs keep application ID com.nbbot.debug.
- Debug builds use a separate ID com.nbbot.debug.dev.
- All Release APKs use one persistent signing key stored as the GitHub Actions repository secret ANDROID_SIGNING_BUNDLE.
- CI versionCode increases automatically: 1000 + GITHUB_RUN_NUMBER * 100 + GITHUB_RUN_ATTEMPT. Re-running the same workflow therefore still creates a newer version.
- Each release publishes NNBBot.apk and NNBBot-update.json.
- The in-app updater downloads the release, checks SHA-256, package ID and the currently installed signing certificate, then opens the Android system installer.

## One-time GitHub setup

1. Open repository klandrey743-create/NNBBot.
2. Open Settings -> Secrets and variables -> Actions.
3. Under Repository secrets, choose New repository secret.
4. Name it ANDROID_SIGNING_BUNDLE.
5. Paste the complete contents of the separately supplied file ANDROID_SIGNING_BUNDLE.txt into Secret.
6. Save it. Never commit the bundle or JKS file to the repository or publish them as an artifact.

The bundle contains the private signing key and its passwords. Keep an offline backup in a secure place. Losing this key means future APKs cannot update installations signed with it.

## One final transition install

The APK currently published was signed using a temporary GitHub runner debug key. Its private key was not retained, so Android cannot accept the new permanent signature as an in-place update.

Export any diagnostic data that should be kept. Then uninstall the old app once and install the first signed Release APK. Its application ID remains com.nbbot.debug. Every later release can install over that copy without uninstalling.

## How in-app updates work

1. Tap Check updates / Update inside NNBBot.
2. The app checks the latest published GitHub Release and downloads its manifest.
3. The APK is downloaded and checked against the manifest SHA-256, its package ID and the installed signing certificate.
4. Android displays its system installation confirmation. The first time, Android may also ask you to allow NNBBot to install APKs from this source.
5. Confirm the install in Android.

Android normally requires user confirmation for this type of installation. The app cannot silently bypass that system control.

## CI sequence

The quality job runs unit tests and lint. The APK job depends on it, so no release APK is assembled or published unless both pass. Pull requests build only the development APK. A signed user release is published only on pushes to main or manual workflow runs on main.

## One-time signing-key transition gate

The release workflow compares the candidate APK signing certificate with the latest published APK. A mismatch fails closed by default.

For the one-time transition described above, an authorized repository maintainer must manually run the `Android CI` workflow on `main` and explicitly set `allow_signing_key_migration=true`. This is not a normal update path: devices with the old certificate must uninstall the old app and install the first APK signed by the permanent key. Do not use this option for routine releases.

After that first permanent-key release, leave the option false. The workflow will require exact signing-certificate continuity for every subsequent release.
