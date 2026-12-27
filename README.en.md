# DriveLink

[简体中文](README.md) · **English**

Turn a spare Android phone into a wireless CarWith or CarPlay receiver. Connect it to an Android head unit with a USB data cable. Your primary phone stays wireless, and the head unit decodes the video and sends touch events back over USB. The head unit needs no Wi-Fi connection.

**[First public release](https://github.com/shubolab/DriveLink/releases/tag/v0.2.2) · [Quick start](docs/QUICKSTART.en.md) · [Build from source](docs/BUILD.en.md) · [Test results](docs/TESTING.en.md) · [Changelog](CHANGELOG.en.md)**

> **Experimental.** We verified video and single-finger controls with a physical Xiaomi Mi 8 SE and an Android 9 emulator. A Mac acted as the USB host and relayed data to the emulator. Direct USB connectivity, decoding, audio output and power recovery on a physical head unit still need testing. Keep the vehicle parked during tests.

## See the head unit in action

| Xiaomi CarWith · Display settings | Wireless CarPlay · Swipe between app pages |
| :---: | :---: |
| [![Opening CarWith display settings, scrolling and going back](docs/demo/carwith-settings.gif)](docs/demo/carwith-settings.gif) | [![Swiping between CarPlay app pages from the emulator](docs/demo/carplay-apps.gif)](docs/demo/carplay-apps.gif) |

Both clips show the **Android 9 emulator**. The white dot marks touch input on the head unit. The primary phone connected wirelessly to the Mi 8 SE, which connected to the Mac over USB. The Mac relayed data in both directions. The GIFs run at the original speed with 15 frames per second. See the [measured presentation rates](docs/TESTING.en.md) for performance data.

| Feature | CarWith | CarPlay |
| --- | --- | --- |
| Wireless reception and video over USB | Verified | Verified |
| Taps, page swipes and panning in Amap | Verified | Verified. Swipes replay after you lift your finger. |
| Six seconds of continuous map panning | 35.33 fps on the emulator | 26.17 fps on the emulator |
| Media audio | The Mac received the audio stream | Playback capture still needs testing |
| Power management | Black overlay while powered, standby on power loss | Requires the screen on, DiPlay in the foreground and manual permission |

We measured the two map sessions separately, with different gestures and map views. CarPlay still lacks separate navigation prompts, Siri, calls and a microphone return path. Direct USB and speaker output require in-car testing.

## Choose a receiver

```mermaid
flowchart LR
  X["Primary Xiaomi phone · CarWith"] -->|Wireless| B
  I["iPhone · CarPlay"] -->|Wireless| P
  subgraph A["Spare Android phone · Choose one"]
    B["DriveLink Bridge"]
    P["DiPlay + DriveLink CP"]
  end
  B <-->|USB AOA| C["DriveLink Car · Android head unit"]
  P <-->|USB AOA| C
```

| Install on | Component | Get started |
| --- | --- | --- |
| Android head unit | [DriveLink Car 0.2.1](car/) | [Head unit APK](https://github.com/shubolab/DriveLink/releases/download/v0.2.2/DriveLink-Car-0.2.1.apk) · Android 9 or later with a USB host port that supports data |
| Spare phone for CarWith | [DriveLink Bridge 0.2.2](bridge/README.en.md) | [Build locally](docs/BUILD.en.md#carwith) · Supply the MiAuto 0.1.4 runtime and compile-time stubs you have permission to use |
| Spare phone for CarPlay | [DriveLink CP 0.1](cp8/README.en.md) | [CP bridge APK](https://github.com/shubolab/DriveLink/releases/download/v0.2.2/DriveLink-CP-0.1.apk) · Android 13 only. Install the original [DiPlay 0.2.22](https://github.com/shihabal3amri/DiPlay/releases/tag/v0.2.22) separately. |

Install DriveLink Car on the head unit, then choose a mode for the spare phone. Both bridges can be installed together, but only one should run at a time. Your primary phone supplies the projection session. The spare phone receives it. We tested a Xiaomi Mi 8 SE running PixelExperience Plus 13. The ability to create a 5 GHz Wi-Fi Direct group and the USB devices that appear can vary with the hardware, OS and region.

## How the two modes work

- **CarWith** uses the ICCOA runtime that MiAuto relies on. Bridge keeps the original player running and forwards compressed media without re-encoding the video. [MediaRelay.java](bridge/android/MediaRelay.java) depends on an internal callback in this SDK version. While plugged in, the phone can cover the preview with a black overlay. It enters standby when external power drops. See [power management](bridge/POWER.en.md).
- **CarPlay** runs in a separate installation of DiPlay. DriveLink CP uses Android 13 full-screen capture and a hardware H.264 encoder at 1280 × 720, capped at 30 fps. Keep the screen on and DiPlay in front. Grant access manually. CP replays swipes after release. Media forwarding defaults to off. Navigation prompts, Siri and calls are still unsupported.
- **The head unit** uses the same APK in both modes. It receives [DLB1](bridge/PROTOCOL.en.md) frames, decodes video with MediaCodec and sends normalized touch coordinates back. Use the top-right menu to view statistics, change display modes or enable audio. Audio starts muted.

## Source guide

| Directory | What to look for |
| --- | --- |
| [bridge/android](bridge/android/) | CarWith reception, media callbacks and power management |
| [bridge/usb](bridge/usb/README.en.md) | Android accessory transport and the optional macOS USB host |
| [car](car/) | Head unit [USB discovery and permissions](car/USB_HOST.en.md), video, audio and touch input |
| [cp8/src](cp8/src/) | DiPlay foreground checks, screen capture, hardware encoding and single-finger gestures |
| [bridge/mac](bridge/mac/README.en.md) | Optional local preview, touch controls and stream inspection |

## Privacy and license

Connect only to trusted USB hosts. DLB1 provides no additional authentication or encryption. CP uses Android Accessibility to perform gestures. Full-screen capture may include notifications. Stop sharing and disable the accessibility service after testing. The CarWith build retains a local debug socket restricted to ADB shell or root. Avoid leaving the test phone in a hot vehicle.

DriveLink's own source code is available under the [GNU AGPL v3.0](LICENSE). This independent project has no affiliation with phone or vehicle manufacturers or protocol organizations. Thanks to the authors and contributors of MiAuto and DiPlay for the wireless receivers. See [third-party notices](THIRD_PARTY_NOTICES.en.md) for the external components and the ICCOA runtime.
