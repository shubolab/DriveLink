# First connection

[简体中文](QUICKSTART.md) · **English**

Park the car before you start. Use a USB cable that supports data transfer. The spare phone must support Android Open Accessory (AOA), and the head unit must allow third-party apps to use USB host mode. This release targets the USB modes of the Xiaomi Mi 8 SE. See [USB host support](../car/USB_HOST.en.md) for device restrictions.

## What goes where

1. Install [DriveLink Car](https://github.com/shubolab/DriveLink/releases/tag/v0.2.2) on the Android head unit and open it.
2. Choose one of the two receiver modes below for the spare phone. Install the head unit APK only on the head unit. Unlock the spare phone, turn on Bluetooth and Wi-Fi, and close any other receiver apps that might compete for the wireless connection.
3. On your primary phone, use the built-in CarWith feature or wireless CarPlay. When pairing for the first time, check the device names and prompts on both phones.

## Xiaomi and CarWith

1. Install your [local build of DriveLink Bridge](BUILD.en.md#carwith) on the spare phone. Keep the original MiAuto and DiPlay apps closed. Connect the spare phone to the head unit with the USB cable, open DriveLink Bridge and grant the Nearby devices permission. The screen goes black by default on external power. Press and hold the screen for about a second, then release to see the pairing code and preview.
2. In CarWith on your primary Xiaomi phone, select **MiAutoCar**. Check that the spare phone shows the projected image.
3. On the head unit, tap **选择 USB 设备** (Select USB device) and select only the spare phone. When the phone switches to accessory mode, the head unit detects it again. You may need to select the phone and grant access a second time. On the spare phone, allow DriveLink Bridge to access the USB accessory.
4. Try tapping and panning the map. Use the top-right menu to show status or enable sound. The black overlay keeps the display on. Locking the phone with the power button can interrupt forwarding. See [Power management](../bridge/POWER.en.md).

## iPhone and CarPlay

1. Stop DriveLink Bridge on the spare phone. Install and open the original [DiPlay 0.2.22](https://github.com/shihabal3amri/DiPlay/releases/tag/v0.2.22), then install [DriveLink CP](https://github.com/shubolab/DriveLink/releases/tag/v0.2.2) separately. CP supports Android 13 only.
2. Select wireless receiver mode in DiPlay. Keep the spare phone in landscape orientation with its screen on. Leave Wi-Fi and Bluetooth on for the iPhone and follow the prompts to pair it with the spare phone. Check that DiPlay shows the CarPlay screen before proceeding.
3. Open DriveLink CP, tap **无障碍设置** (Accessibility settings), enable **DriveLink CP · DiPlay 车机反控** and return to CP. This service can inspect windows and perform gestures. CP checks the foreground app, window state and display state before attempting a gesture. The active window can change between the check and the gesture.
4. Connect the spare phone to a USB data port on the head unit. Select the phone on the head unit and approve USB access both before and after the mode switch. If the spare phone prompts you to launch DriveLink Bridge automatically, cancel so the two apps do not compete for the accessory.
5. In DriveLink CP, tap **开始转发** (Start forwarding). Approve the system prompt to share the entire screen and the USB accessory request for DriveLink CP. Return to DiPlay in full screen. Notifications and other content may appear briefly. Leave **转发媒体声音** (Forward media audio) off for the first test. The optional audio feature uses Android playback capture and requests only media or game tracks that DiPlay permits other apps to capture.
6. Open Amap, pan the map and tap the bottom-left button to return to the app list. Forwarding pauses when you leave DiPlay. Turning the screen off, disconnecting USB or waiting too long ends the session. Restart it manually as needed.
7. When finished, tap **停止** (Stop) and disable the DriveLink CP accessibility service in system settings. To switch back to CarWith, exit DiPlay and manually open DriveLink Bridge.

## Troubleshooting

| Symptom | What to check |
| --- | --- |
| No picture on the spare phone | Check pairing, close competing receiver apps and confirm that the system supports the required Wi-Fi Direct band. |
| No device listed on the head unit | Check that both the cable and USB port support data, then confirm that the head unit allows apps to use USB host mode. |
| Still waiting after the mode switch | Check the second round of permissions on both devices. If the new accessory appears, select the same phone again manually. |
| CP shows a message about waiting for a CarWith keyframe | The first head unit release uses this message for both modes. Check CP's status on the spare phone and make sure DiPlay is visible in the foreground. |
| Picture but no sound on the head unit | The head unit starts muted. Enable sound from the top-right menu. CP does not yet forward separate navigation prompts, Siri or phone calls. |
| Unplugging and reconnecting does not restore the session | Select the USB device again on the head unit. For CP, restart forwarding and approve the prompts again. |

Use only trusted USB hosts. When reporting a problem, include the OS version, device model, receiver mode, the step that failed and whether video and touch controls worked. Keep pairing codes, device serial numbers, private routes, account details and full system logs out of issue reports.
