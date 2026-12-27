# Changelog

[简体中文](CHANGELOG.md) · **English**

## v0.2.2 · First public experimental release

The release number follows DriveLink Bridge. Each APK has its own version number.

- **Bridge 0.2.2** receives CarWith on a spare Android phone and forwards compressed video and audio. It can cover the screen while plugged in and enter standby on power loss. The release includes the bridge source, offline build tools and regression tests.
- **Car 0.2.1** lets you select the USB device on an Android head unit and receive H.264 video and audio over Android Open Accessory (AOA). It supports single-finger controls, a status overlay, smooth playback and low-latency mode.
- **CP 0.1** runs on an Android 13 phone alongside a separate installation of the original DiPlay app. It uses full-screen capture, hardware encoding and foreground window checks for gesture forwarding.
- **Bench tools** cover the DLB1 message format, the macOS USB host and a local browser preview.

See [test coverage](docs/TESTING.en.md) and [third-party components](THIRD_PARTY_NOTICES.en.md).
