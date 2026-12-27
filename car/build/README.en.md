# Build DriveLink Car offline

[简体中文](README.md) · **English**

DriveLink Car targets landscape Android 9 head units (API 28). Its package is `io.shubolab.carbridge` and its entry point is `.CarActivity`. It uses Android platform APIs and Java 8 syntax. Building requires no MiAuto, ICCOA SDK, third-party runtime, Gradle or network access.

Run the following from the repository root. Skip the first line if you have already set `ANDROID_HOME` or `BRIDGE_SDK`.

```sh
export BRIDGE_SDK="$HOME/Library/Android/sdk"
bash car/build/build.sh
```

Use Python 3.9 or later, JDK 17 or 21, Android SDK Platform 34 and Build Tools 35.0.0. Set `BRIDGE_PLATFORM` and `BRIDGE_TOOLS` to select other local SDK versions. The script compiles the top-level Java files in `car/` into a single DEX, aligns and signs the APK, and verifies its entry point. Both the minimum and target API levels are 28. The compile SDK can be newer.

The default output is `bridge-local/car/DriveLinkCar.apk` under the repository root. Set `BRIDGE_LOCAL` to choose another output root. The script creates a `car/` subdirectory there. The first build creates `car.p12` and `car.password`. Keep both files for signing updates. Never distribute them with the source or APK.

The manifest declares USB host support. The app has no network permission and does not launch on cable insertion. Open DriveLink Car, select the bridge phone and grant USB access. Switching to AOA interrupts that phone's current USB connection, so verify the device first. After the phone reappears, confirm it again. The app compares the USB serial numbers from before and after the switch. The APK is not tied to a specific phone.

Building does not access devices or install apps. Signature verification checks the package. USB host support, switching to AOA, video decoding, audio and touch input still need testing on a physical head unit.
