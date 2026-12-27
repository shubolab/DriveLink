# Build from source

[简体中文](BUILD.md) · **English**

Run these commands from the repository root. Use Python 3.10+, JDK 17 or 21, Android SDK Platform 34 and Build Tools 35.0.0. All builds run locally without Gradle, ADB or a connected phone. Set `BRIDGE_SDK` to your Android SDK directory.

```sh
export BRIDGE_SDK="$HOME/Library/Android/sdk"
```

## Head unit

```sh
bash car/build/build.sh
```

The build produces `bridge-local/car/DriveLinkCar.apk`. The head unit app has no third-party runtime dependencies. See [Head unit build details](../car/build/README.en.md).

## CarPlay

```sh
python3 -B cp8/build.py
```

The build produces `cp8-local/build/DriveLink-CP-0.1.apk`. You can build it without DiPlay. To run it, install [DiPlay 0.2.22](https://github.com/shihabal3amri/DiPlay/releases/tag/v0.2.22), the tested version, separately on the same Android 13 phone. CP identifies the receiver by its package name and signing certificate. See [DiTarget](../cp8/src/DiTarget.java).

## CarWith

Prepare the following two files locally. Confirm that you have permission to use the runtime and retain its license and source information.

| Input | Version | SHA-256 |
| --- | --- | --- |
| `MiAuto-0.1.4.apk` | [Original upstream v0.1.4 release](https://github.com/PiggyBackBayonet/MiAuto/releases/tag/v0.1.4) | `dbbf30aba2b80afa9e4a4f8a8a6a9c7979b4b27f4df1bf5046265458a2c96b96` |
| `icar-sdk-stubs.jar` | [Compile-time interfaces in app/stubs at the same tag](https://github.com/PiggyBackBayonet/MiAuto/blob/v0.1.4/app/stubs/icar-sdk-stubs.jar) | `224fc1f5014f50a8f1670eb42f3c80625a2978ba5299fde2480a3c49eee2c242` |

Replace the example paths with the actual file locations. If verification fails, check the version and source of each file.

```sh
export MIAUTO_APK="/path/to/MiAuto-0.1.4.apk"
export ICCOA_STUBS="/path/to/icar-sdk-stubs.jar"
bash bridge/build/build.sh
```

The build produces `bridge-local/DriveLinkBridge.apk` for ARM64 devices only. The script checks both input hashes, compiles the bridge and reads the runtime from the supplied APK. It preserves the upstream DEX files, license, `ccd.data` and ARM64 libraries and verifies each entry individually. See [Bridge build details](../bridge/build/README.en.md). Do not publish a local APK containing the third-party runtime as a DriveLink release.

## Local signing and tests

Each of the three modules generates signing files in its own output directory. Back up `*.p12` and `*.password` securely and keep them out of version control. Local builds usually have different signatures from the published APKs. Android cannot install an update over an existing app if the signatures differ. The repository ignores local outputs, signing files and private inputs.

```sh
bash check.sh
# Optional local preview tests require Node.js 18+, FFmpeg 6+ and Python aiohttp 3.x
bash check.sh --viewer
```

The default tests cover DLB1 framing, protocol handling, touch input, USB reads, writes and enumeration, the head unit's decoder queue and CP gesture restrictions. They use local samples and test doubles without accessing a physical phone or head unit. The optional web tests use only temporary loopback ports.
