# Mac preview and Mi 8 SE reconnection

[简体中文](LAUNCH.md) · **English**

Keep `mac/launch.py` and `usb/aoa_host.py` from the same revision of the source tree. Run the launcher from this directory with your local configuration file.

```sh
python3 -B -u launch.py --config "$LOCAL_CONFIG"
```

The launcher reads `usb_python`, `serial` and a hexadecimal `location` once at startup. Use `--no-open` to keep your existing browser window and visit http://127.0.0.1:27488/ manually. Keep only one preview tab open. Press Control+C or close the terminal that started the launcher to stop waiting and receiving.

- When you unplug the Mi 8 SE, the USB subprocess exits with code 75 once it confirms that the device is absent or receives a libusb disconnect error. The launcher keeps the viewer and page open and checks the macOS USB registry once per second. It waits for a usable serial number before opening the device.
- The launcher restarts the USB subprocess only when the original serial number reappears at the original USB location. A different serial number at that location, conflicting identities, an unavailable interface or another persistent error stops the launcher. The USB bus address may change during re-enumeration. Connecting at a different location does not trigger a restart.
- The viewer reconnects to the local data port. Video resumes after the phone sends a decodable keyframe. Check accessory permission, Bridge startup, CarWith session recovery and operation under the black overlay separately. The Mac launcher runs no ADB commands and cannot grant permission on the phone.
- Quit the older launcher before starting an updated version. If the launcher finds an existing preview service, it opens the preview and leaves the running processes alone.

## Verification

Run both simulated test suites from this directory.

```sh
python3 -B test_launch.py
python3 -B ../usb/tests/test_aoa_host.py
```

For a hardware test, leave the same page open. Check whether the viewer process and browser WebSocket survive unplugging and reconnecting the phone. Verify that the AOA interface reappears and the first packet arrives. Then check the first frame, continuous video, audio and one reversible touch action. Reconnection logs alone cannot confirm media recovery.
