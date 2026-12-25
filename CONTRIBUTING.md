# Contributing

> **Project Notice:** Smart Home Launcher is **vibe-coded** and built for Fabian's own private Smart Home. Feel free to use, fork, and let your own AI customize or extend it. **No support and no feature requests are offered** — only clean, universal Pull Requests are accepted.

See [ARCHITECTURE.md](ARCHITECTURE.md) for the code layout. Development requires JDK 21 and Android SDK 35.

## Checks

```sh
./gradlew --no-daemon testStandardDebugUnitTest testFullFleetDebugUnitTest
./gradlew --no-daemon -PtvOnly=true -PtargetAbi=armeabi-v7a assembleStandardRelease
./gradlew --no-daemon -PtvOnly=false -PtargetAbi=arm64-v8a assembleStandardRelease assembleFullFleetRelease
./gradlew --no-daemon :app-desktop:test
```

On Windows, use `./gradlew.bat` with the same tasks. Before committing, run:

```sh
python scripts/check-privacy.py
```

The privacy check requires Gitleaks on `PATH` and checks source files and branch history.
Keep credentials, personal data and signing keys out of commits and issue reports.

## Release signing

Release builds are unsigned by default. CI verifies that build and uploads
flavor-qualified unsigned APKs (e.g. `app-standard-release-unsigned.apk` and
`app-fullFleet-release-unsigned.apk`); it does not publish an installable release.

To sign a release, supply all four settings through environment variables or private
Gradle properties. Keep the keystore and credentials outside the checkout.

| Environment variable | Gradle property |
| --- | --- |
| `FLICK_KEYSTORE_FILE` | `flick.signing.storeFile` |
| `FLICK_KEYSTORE_PASSWORD` | `flick.signing.storePassword` |
| `FLICK_KEY_ALIAS` | `flick.signing.keyAlias` |
| `FLICK_KEY_PASSWORD` | `flick.signing.keyPassword` |

Gradle properties take precedence over environment variables. Partial configuration
fails the build. Signed output is `app-release.apk`.

Updates must use the installed app's signing identity and a higher version code.
Before publishing, verify the APK with Android's `apksigner`, check the package and
version, and compare its certificate fingerprint with the previous release. Publish
only that verified APK as `Smart-Home-Launcher-<version>.apk`, with its SHA-256 checksum. GitHub's
release-asset digest is also checked by the updater. Never publish a CI artifact
or a development APK as an update.

## Publishing releases

Create a new `v<version>` tag and GitHub release for each version. Mark the newest stable release
as Latest. Keep earlier releases, tags and downloads available so users can refer to a version's
notes or download the original build. Keep release notes short and describe the changes users will
see, including any steps they need to take after updating.

Smart Home Launcher uses `de.fabiseitz.launcher` and looks up releases from `FaserF/smarthome-launcher`.
Older Flick builds using `app.flick` or `app.flick.tv` require a one-time backup and
restore when migrating. See [Setup](SETUP.md#moving-from-flick-0232-or-earlier).

## Changes

Keep pull requests focused and describe the behaviour they change. Use the shared TV components;
keep storage, networking and Android services outside composables. Optional features should not
hold up opening apps. Add tests for changed policy, state transitions and failure handling.

For input or layout changes, check D-pad navigation, long presses, Back and app return on an Android TV
device. Check offline and permission-denied paths when a change involves a network service or provider.
Include the device, Android version, Flick version and reproduction steps in bug reports.
