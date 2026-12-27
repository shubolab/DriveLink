# DriveLink CP 0.1 · Experimental build

[简体中文](README.md) · **English**

We tested a Xiaomi Mi 8 SE running Android 13 with the original DiPlay 0.2.22 installed separately. This module handles screen capture, DLB1 transport and gesture forwarding. It checks DiPlay's signing certificate. No third-party APK, private signing key or device identifier is bundled. The head unit runs DriveLink Car 0.2.1.

## Build

Use JDK 17, Android SDK Platform 34 and Build Tools 35.0.0. The parent directory of this module must be writable. Run these commands from `cp8/`.

```sh
export BRIDGE_SDK="$HOME/Library/Android/sdk"
python3 -B tests/test_di_touch.py
bash tests/test_video.sh
python3 -B build.py
```

The first build generates a local signing key and APK in `../cp8-local/build/`. Keep the key safe. An APK signed with a new key cannot directly replace the test build on the device.

## Permissions and limits

Keep DiPlay in the foreground in landscape orientation. Android 13 requires manual approval for full-screen capture through MediaProjection. Notifications and transitions between apps may appear briefly. Connect only to trusted USB hosts.

The phone uses a hardware AVC encoder at 1280 × 720 with a 30 fps cap. An accessibility service checks the foreground window before replaying single-finger gestures. Long drags are subject to duration and point-count limits. The window can change between the check and gesture dispatch. Stop sharing and disable the service when finished.

Audio capture is off by default. CP requests only media and game tracks that DiPlay allows Android to capture. End-to-end audio remains unverified. See [connection and permissions](../docs/QUICKSTART.en.md).
