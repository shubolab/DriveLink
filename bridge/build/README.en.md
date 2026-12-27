# Build the Android receiver offline

[简体中文](README.md) · **English**

From the repository's `bridge/` directory, run `bash build/build.sh` to build a local APK. Run `bash tests/test-wire.sh` for a JDK-only self-test. It needs no USB connection, phone or media files.

The default output is `bridge-local/DriveLinkBridge.apk` under the repository root. Keep `local.p12` and `local.password` in that directory so future builds can update the installed app with the same signature. Exclude signing material and local APKs from source archives.

## Build inputs

Use Python 3.9 or later, JDK 17 or 21, Android SDK Platform 34 and Build Tools 35.0.0. Use these environment variables to select local inputs and tool versions.

| Variable | File, directory or version |
| --- | --- |
| `MIAUTO_APK` | Original upstream [MiAuto v0.1.4](https://github.com/PiggyBackBayonet/MiAuto/releases/tag/v0.1.4) APK that you are authorized to use |
| `ICCOA_STUBS` | Compile-time interfaces from [app/stubs/icar-sdk-stubs.jar](https://github.com/PiggyBackBayonet/MiAuto/blob/v0.1.4/app/stubs/icar-sdk-stubs.jar) in the same release |
| `BRIDGE_SDK` | Android SDK directory containing `build-tools/` and `platforms/` |
| `BRIDGE_LOCAL` | Separate local output directory outside the `bridge/` source tree |
| `BRIDGE_PLATFORM` | Defaults to `android-34` |
| `BRIDGE_TOOLS` | Defaults to `35.0.0` |

Alternatively, point `MIAUTO_DIR` to a local directory containing `upstream.apk`, `src/app/stubs/icar-sdk-stubs.jar` and `sdk/`. The build runs entirely offline and checks the SHA-256 hashes of the APK and stubs. The entry point is `io.shubolab.bridge/.BridgeActivity`. The distinct package name allows the original app to remain installed. The manifest registers Bridge's own activities, standby service and five runtime services. It omits MiAuto's original provider, launcher and background broadcast receivers.

The local build preserves the original three DEX files, including Room and the ICCOA runtime, along with `assets/ccd.data`, `assets/LICENSE` and the ARM64 native libraries. It adds the bridge code as `classes4.dex`. The script compares each retained entry with its original contents and verifies ZIP alignment, signing, entry point and ABI. It leaves the original SDK and APK unchanged.

The upstream project uses AGPL-3.0. Its proprietary runtime has separate terms, as explained in the [upstream runtime documentation](https://github.com/PiggyBackBayonet/MiAuto/blob/v0.1.4/app/libs/README.md). This source tree excludes those third-party binaries.
