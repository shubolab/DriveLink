# DriveLink Bridge · Xiaomi Mi 8 SE experimental build

[简体中文](README.md) · **English**

Your primary Xiaomi phone runs the built-in CarWith app and sends the projection wirelessly. The Mi 8 SE acts as the receiver and forwards compressed frames over a USB cable. On the bench, a Mac acts as the USB host. DriveLink Car is a separate app for testing on an Android 9 head unit.

```text
Xiaomi 17 Pro · built-in CarWith
  │  Bluetooth discovery and pairing, then Wi-Fi Direct
  │  ICCOA CarLink · measured at 5745 MHz, channel 149
  ▼
Mi 8 SE · PixelExperience Plus 13 · DriveLink Bridge 0.2.2
  ├─ Original SDK player ──► Local Surface preview and sound
  └─ In-process media callback ──► H.264 Annex B and AAC ADTS
          │  USB data cable, Mi 8 SE in accessory mode
          │  DLB1 frames with a return channel for touch events
          ▼
Mac USB host + local browser  or  Android USB host + DriveLink Car 0.2.1
          │
          └─ Single touch → USB → Mi 8 SE → SDK sendTouchEvent → primary phone
```

## Power management

Start with the Mi 8 SE powered on and paired. With external power connected, Bridge stays in the foreground and covers the preview with a black overlay. Press and hold for about one second, then release to see the PIN or preview. The overlay returns after 20 seconds. Keep the physical power button untouched so the display stays on. See [power states and testing](POWER.en.md).

## What works

- The Mi 8 SE joined a 5 GHz group and forwarded compressed media. The Mac decoded video, sent touch events back and recovered when the viewer joined mid-session. An Android 9 emulator also decoded and displayed video and returned touch events through a Mac relay. The K20 Pro, the vehicle's USB policy and vehicle power behavior remain untested.
- The source phone connects wirelessly. The head unit uses a USB cable and needs no Wi-Fi. Video left the Mi 8 SE over the USB Android Open Accessory (AOA) interface. ADB was used to install, operate and inspect the test devices. The app retains an abstract local debug socket restricted to shell and root. The tests did not use that socket for the stream.
- The SDK's high-level API renders to a Surface. This build uses reflection to read the private `SinkNative.mWfdListener` field in its own process. A wrapper forwards media and delegates callbacks to the original player, avoiding screen capture and re-encoding. This depends on the runtime shipped with MiAuto 0.1.4. Recheck it after any SDK upgrade. The SDK offers no verified stable public interface for exporting compressed frames.
- While external power is present, the original player keeps decoding behind the black overlay. The display stays on and the phone may also play audio. Losing power stops projection and starts standby. This build does not support projection with the display off, exclusive speaker routing, full A/V clock correction, calls, microphone input, multi-touch or automatic restart after a force stop. Use trusted cables, hosts and local accounts. DLB1 provides no additional authentication or encryption.

## Reproduce the bench test

1. Launch **DriveLink Bridge** on the Mi 8 SE and allow Nearby devices. Keep the original MiAuto app closed. Both apps can be installed together. Bridge uses the package `io.shubolab.bridge` and its own pairing identity. Hold the black overlay for about one second and release to see the PIN.
2. Connect the Mi 8 SE to a Mac or Android USB host with a data cable. For the Mac, start the two commands below in separate terminals. Allow the accessory on the phone when prompted. The USB host checks both the specified serial number and the physical port.
3. On the Mac, open a single Chrome tab at `http://127.0.0.1:27488/`. Select **MiAutoCar** in CarWith on the primary phone. If it is already connected, open the preview directly. Enable sound and single-touch control in the upper-right corner. Closing the tab leaves the background processes running.
4. Switch between the app list and home screen, drag the map and try existing audio. Check packet sequence numbers at both ends, decoded dimensions and the first decodable keyframe. If the stream stalls on startup, return to the Mi 8 SE home screen and reopen Bridge. To finish, exit Bridge and press Control+C in each receiver terminal you started.

```sh
# Run from bridge/ after setting both device variables in your shell.
python3 -B usb/aoa_host.py --serial "$PHONE_USB_SERIAL" --location "$PHONE_LOCATION_HEX"
# In a second terminal
python3 -B -u mac/viewer.py --port 27487
```

Use Python 3.10 or later. The first command needs pyusb and libusb-package. The second uses aiohttp and optionally FFmpeg. See the [USB guide](usb/README.en.md) and [browser viewer guide](mac/README.en.md). Check the serial number and location ID in the USB tree in macOS System Information. Store local configuration outside the repository. Avoid restarting the shared ADB server while other devices are under test.

To start both processes together, run `python3 -B mac/launch.py --config /path/to/bench.json`. The JSON file has three string fields. Set `serial` to the device serial number, `location` to the hexadecimal location ID and `usb_python` to the absolute path of a Python interpreter with both USB dependencies installed. The launcher interpreter must have aiohttp. Keep the file on your own machine. Pass `--no-open` to check the services without opening a browser. The launcher keeps the web service running across disconnects and restarts the USB process only when the same phone returns to the same port. See [reconnection](mac/LAUNCH.en.md).

## Test on a head unit

Park the vehicle. Stop the Mac receiver and move the cable to the head unit's data port. Keep Bridge in the foreground on the Mi 8 SE. Install the standalone DriveLink Car test app and leave factory apps in place. Tap **选择 USB 设备** (Select USB device), select the Mi 8 SE and confirm the system prompts before and after the mode switch. The tested USB IDs are `18d1:4ee7` in normal mode and `18d1:2d00` or `18d1:2d01` in AOA mode. Manual selection of eligible Mi 8 SE devices in MTP or PTP mode has only been simulated. If the phone is already in AOA mode on first selection, verify its identity yourself. See the [USB host flow](../car/USB_HOST.en.md).

First confirm permission, re-enumeration and two-way data transfer. Then check 1280 × 720 decoding, touch and audio. Sound defaults to muted and can be enabled in the upper-right menu. The head unit app passed API 28 compilation checks and JVM tests with test doubles. USB host availability, decoding performance, channel routing, navigation mixing, recovery after unplugging and power behavior still need vehicle tests.

If the head unit blocks USB access, try the Mac receiver to isolate the bridge, then investigate USB networking modes available on the head unit. If an SDK change breaks access to compressed frames, seek a supported media API first. A separate fallback would be to measure the cost of routing the Surface through a hardware encoder.

## Build and regression tests

Run `bash check.sh` from the repository root. Run the individual tests below from `bridge/`.

- The [Mi 8 SE build](build/README.en.md) requires a local copy of the upstream APK you are authorized to use, matching compile-time interfaces and the Android SDK. The source archive excludes third-party runtimes, SDKs, signing material and personal configuration. The build reads the local inputs and adds a separate entry point and media forwarding code.
- The [Android 9 build](../car/build/README.en.md) requires only the Android SDK, a JDK and Python. The head unit package is `io.shubolab.carbridge`. It runs independently of the MiAuto runtime. See [DLB1](PROTOCOL.en.md) for the USB protocol.

```sh
bash tests/test-wire.sh
python3 -B usb/tests/test_aoa_host.py
python3 -B ../car/tests/test_car_usb.py
python3 -B ../car/tests/test_car_session.py
(cd mac && python3 -B -m unittest -v test_launch test_viewer test_webui && node test_screen.js)
```

`mac/bulk_check.py` checks a physical device with a byte-for-byte loopback test. It needs exclusive use of the USB host's local receiver port. Run it in place of the viewer only while projection is idle. Its throughput measurements apply only to that loopback workload.
