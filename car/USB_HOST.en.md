# USB host setup for the Android head unit

[简体中文](USB_HOST.md) · **English**

This prototype targets Android 9 head units and the USB modes tested on the Mi 8 SE. Park the vehicle before testing. Open DriveLink Car manually, tap **选择 USB 设备** (Select USB device) and choose only the intended Mi 8 SE. Cancel if you cannot distinguish the phone from other devices in the list.

1. The app lists normal mode `18d1:4ee7` and AOA modes `18d1:2d00` and `18d1:2d01`. You can also manually select MTP or PTP devices with the standard still-image interface `06/01/01`, vendor ID `18d1` or `2717`, and a product name matching Mi 8 SE, Xiaomi Mi 8 SE, Xiaomi 8 SE or sirius. These additional modes have only been tested in simulation. Multiple phones can share a USB ID. The app sends probes and mode-switch requests only to the selected device.
2. Grant access when prompted. The head unit reads the serial number, keeps it in memory for this session only and stops if it is empty. In normal mode, the app requests AOA 1 or 2, sends the DriveLink / Bridge / 1.0 identifiers and requests one mode switch. This temporarily disconnects USB debugging on the selected phone.
3. During the first switch, the head unit waits for the original device node to disappear. Exactly one new AOA node must appear on the same bus within 15 seconds. Confirm the new node and grant it access separately. The head unit closes the connection if the two serial numbers fail to match. If you select a phone already in AOA mode, there is no switch or earlier serial number for comparison. Verify the phone’s identity yourself when selecting it.
4. The phone may also prompt you to allow DriveLink Bridge or DriveLink CP to access the accessory. Check that the app matches your current mode. Once authorized, the head unit tries to claim the bidirectional bulk interface `ff/ff/00` without forcing a driver release. It leaves the separate ADB interface available. After denial, cancellation, disconnection or session end, tap the button again to reconnect. The app never starts automatically, retries a mode switch, takes over an occupied interface or resets USB.

Android 9’s public USB Host APIs provide no stable physical port identity. Checking the bus, new node and serial number reduces selection errors but cannot authenticate a device. The prototype stops if the mode is unsupported, the serial number is unavailable, the manufacturer disabled USB Host or the head unit blocks authorization. The source contains no personal serial number and the head unit saves none.

## Troubleshooting the waiting screen

| On-screen message | What to check |
| --- | --- |
| 车机未列出 USB 设备 | No USB devices are listed. Check that the port and cable carry data. System policy may restrict access, but this message alone cannot establish the cause. |
| 系统可见若干 USB 设备，未识别 8 SE | Devices are visible, but the phone was not recognized. The app shows up to five VID/PID pairs. Check the phone’s USB mode and avoid selecting another phone. |
| 15 秒内未发现同总线的新 AOA 设备 | No new AOA device appeared on the same bus within 15 seconds. Check the phone for an accessory prompt and verify the new USB ID. Select the Mi 8 SE again if it has already entered AOA mode. The app will not repeatedly request a switch. |
| 等待 8 SE 应答 | The head unit is waiting for the phone. Confirm that the phone granted accessory access to the app for your current mode. If the first empty probe write times out, the app allows about 90 seconds for permission. |
| USB 已通，等待主力手机 CarWith 关键帧 | USB messages are flowing both ways. Both modes use the same CarWith keyframe message. Check the receiver display and bridge status on the old phone. |

## Integration

In your Activity, create `new CarUsbHost(this, listener)`. Call `start()` when the user taps the button and `close()` on disconnect or Activity destruction. Declare `<uses-feature android:name="android.hardware.usb.host" android:required="true"/>` in the manifest. No USB auto-launch filter is needed.

The `status(String)` callback runs on the UI thread. The `connected(InputStream,OutputStream)` callback blocks on a worker thread while reading the session. The interface is released when the callback returns. A separate writer thread sends control messages. Closing either direction ends the session.

Both directions use 16 KiB USB chunks. The reader buffers any unread bytes and the writer continues after partial writes. During initial authorization, only empty heartbeats and keyframe requests that time out get a limited number of retries. Touch events are never retransmitted.

## Offline verification

Run `python3 -B tests/test_car_usb.py` from this directory. The tests use a local JDK and a simulated Android USB service. They cover 18 scenarios, 4 identity checks, 3 probe checks and bidirectional I/O. They require no devices, network access or app installation. Verify the permission dialogs, USB power, throughput, video, audio and reconnection on the actual head unit.
