# Mi 8 SE in-vehicle power management · 0.2.2

[简体中文](POWER.md) · **English**

## Before testing

This mode targets a powered-on phone running PixelExperience Plus 13 that has already paired with CarWith. Test while parked. At the accessory permission prompt, check that the app is DriveLink Bridge and the accessory is DriveLink / Bridge 1.0. Leave **Always open** unchecked if you plan to switch to DriveLink CP. Both the Mac and the head unit need USB host support. Connect only to trusted hosts.

- After installation, open Bridge, allow Nearby devices and enable notifications as needed. On the primary phone, select MiAutoCar for initial pairing. On the Mi 8 SE, hold the black overlay for at least 0.8 seconds and release to see the pairing code or preview. The overlay returns after 20 seconds. Tap **恢复黑屏** (Restore black screen) in the upper-right corner to bring it back sooner. The overlay blocks local touch forwarding while USB touch control stays active.
- Keep Bridge in the foreground. Returning home, locking the screen or force-stopping the app can interrupt video. Press Back while waiting for power to exit standby. Exit the app on the Mi 8 SE when finished.
- Android determines when external power is present. If the port stays powered after the vehicle shuts down, Bridge keeps running. A full battery or USB re-enumeration alone does not trigger standby. A charging-only connection can leave the overlay in place without delivering video to the head unit.
- Bridge leaves the charging circuit unchanged and provides no automotive power protection, hardware temperature limit or battery protection. A black screen and standby cannot protect the phone from heat in a parked vehicle. Take the phone with you after testing.

## State transitions

| State | What Bridge does |
| --- | --- |
| External power connected | Overrides brightness to 0.01 in its own window, keeps the display on and covers the preview in black. The SDK Surface stays active. USB monitoring and CarWith advertising start. |
| External power lost | Waits 2.5 seconds and checks again. If power has returned, standby is canceled. |
| Power loss confirmed | Stops projection, advertising and USB monitoring. Ends the session and releases the screen-on flag. A separate standby activity and foreground notification service listen for power changes. |
| Standby | Shuts down the receiver process to prevent SDK partial wake locks from keeping the phone awake. Android may recreate SDK services. Check display state and actual wake locks. Bridge schedules no periodic wake-ups and holds no persistent CPU lock. |
| External power restored | The standby activity brings back the projection screen and resumes advertising with the saved identity. Android and the primary phone handle reconnection. A previously authorized USB accessory can resume transport. |

This version does not guarantee startup at boot, power-on from a complete shutdown when plugged in, or restart after task removal or a force stop. A secure lock screen may still require unlocking. Bridge requests no device administrator, system overlay, accessibility or root privileges. The standby notification uses a foreground service. The Mac viewer can wait for the same phone on the original port. DriveLink Car 0.2.1 still requires manual device selection and permission checks before and after the USB mode switch.

## Verification

Bridge changes only its own window. Choose a system screen timeout appropriate for the test phone.

Check the visible pixels separately from the display state and wake locks reported by `dumpsys power`. Verify the actual Wi-Fi Direct frequency and group membership, USB host re-enumeration and receipt and decoding of a fresh keyframe on the Mac. Follow simulated power events with a real unplug and reconnect. A short standby test cannot establish overnight power consumption.
