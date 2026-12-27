# Test results and scope

[简体中文](TESTING.md) · **English**

## Bench setup · 2026-12-27

A Xiaomi phone or iPhone sent the wireless projection session to a Xiaomi Mi 8 SE running PixelExperience Plus 13. The Mi 8 SE connected to a Mac as a USB accessory. The Mac relayed the DLB1 stream to DriveLink Car on an Android 9 emulator. Touch events followed the same path in reverse.

| Test | Observation |
| --- | --- |
| Wireless group | Both modes formed a group on channel 149 at 5745 MHz. An ordinary Wi-Fi connection alone would not establish the Wi-Fi Direct group's actual band. |
| CarWith video | Verified compressed video forwarding, display in the emulator, single-finger controls and recovery at a keyframe when joining an active stream. The Mac received media audio. |
| CarPlay video | An early session dropped. Pairing again restored the picture. We changed pages, opened Amap, panned repeatedly and returned to the app list. |
| CarPlay input | Single-finger gestures replay on release. We retested the bottom-left button after fixing how the bottom gesture area affected stationary taps. |
| Power | CarWith supports a black overlay on external power, standby on power loss and a recovery sequence when power returns. Vehicle USB power behavior and long-term operation remain untested. |

### Two separate map-panning sessions in Amap

| Mode | Duration | Average USB receive rate | Average video presentation rate in the Android 9 emulator |
| --- | ---: | ---: | ---: |
| CarWith | 6 s | 39.17 fps | 35.33 fps |
| CarPlay | 6 s | 26.50 fps | 26.17 fps |

The gestures, timing and map views differed between runs. The USB column counts video frames received by the Mac. The presentation column counts distinct presentation timestamps from the SurfaceFlinger video layer. Frames can cross the boundaries of the measurement window, so the difference between the two counts cannot establish the number of dropped frames. The 60 fps setting in CarWith and the 30 fps encoder setting in CP are upper limits. USB heartbeat round-trip time also leaves out other parts of touch-to-display latency.

### Isolated audio test in the emulator

We fed DriveLink Car 375 synthetic DLB1 PCM packets through the local bench relay. Each packet contained 20 ms of 48 kHz stereo PCM16LE. After we enabled sound in the head unit menu, the status panel showed `PCM 48000 Hz ×2`. Between two samples, the active track's read position in Android AudioFlinger advanced by 55,872 frames. We also observed buffer underruns.

This test confirms that the head unit can receive the test packets and write to the Android audio path. It bypassed the iPhone, DiPlay, the Mi 8 SE and physical USB. The emulator did not output sound to the Mac's speakers. Real media capture and uninterrupted playback still need separate tests.

## In-car checks still pending

The target vehicle is a BYD Qin PLUS DM-i 2023 Champion Edition, 55 km Leading trim (比亚迪秦 PLUS DM-i 2023 冠军版 55KM 领先型), with an Android 9 head unit at 1280 × 720. Test only while parked.

- [ ] USB host enumeration, both permission prompts, switching to AOA and two-way communication.
- [ ] MT6765 decoding, presentation rate during continuous panning and display latency.
- [ ] Speaker output, audio mixing and whether the spare phone also plays sound.
- [ ] Unplugging, vehicle power cycles, permissions and reconnection after power returns.
- [ ] Power delivery and temperature during extended operation. Take the phone with you after testing.

The emulator and JVM tests cannot cover a physical head unit's USB drivers, system policies or speakers. Other Android phone models also need their own tests.
