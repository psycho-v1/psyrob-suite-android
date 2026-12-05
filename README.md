# PSYROB Suite for Android

Wallet, voting and CPU mining for the PSYROB network (chain ID 87870) on Android phones. Kotlin and Java with
Jetpack Compose, no native code.

Download the signed app from the explorer: <https://explorer.psyrob.com/run-a-node#android>

| Build | Android | Flavor |
|---|---|---|
| `psyrob-suite-<version>-android10-and-above.apk` | 10 and newer (minSdk 29) | `modern` |
| `psyrob-suite-<version>-android7-to-9.apk` | 7, 8 and 9 (minSdk 24, maxSdk 28) | `legacy` |

Every official build is signed with the certificate whose SHA-256 is
`8d9b30b0aebf59c7d3c89785ce2cb7769b1125ae2082781bc3c2306e3d779a1e`. Check a download with
`apksigner verify --print-certs <file>.apk`. The app tells its users when a newer version is published on the
explorer (it reads `/downloads/manifest.json`); it never installs anything by itself.

## Build

Needs JDK 17, the Android SDK (platform android-36, build-tools) and Gradle 8.13 or newer.

```sh
echo "sdk.dir=$HOME/Android/Sdk" > local.properties
gradle assembleModernDebug assembleLegacyDebug     # unsigned check builds
gradle testModernDebugUnitTest                     # unit and screen tests
```

Signed release builds need the release keystore, given by a `signing.properties` file (`storeFile`,
`storePasswordFile`, `keyAlias`) or the `KEYSTORE`, `KEYSTORE_PASS_FILE` and `KEY_ALIAS` environment variables.
Neither the keystore nor its password is part of this repository.

The node, explorer and desktop programs are in [psyrob-node](https://github.com/psycho-v1/psyrob-node).

## Licence

MIT, see [LICENSE](LICENSE).
