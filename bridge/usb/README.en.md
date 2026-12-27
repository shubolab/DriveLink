# USB accessory transport for the Mi 8 SE

[简体中文](README.md) · **English**

The Mac acts as the USB host and accepts one TCP client on `127.0.0.1`. The phone runs the standalone DriveLink Bridge app as the USB device. This layer carries a bidirectional byte stream. The layer above it handles video, audio and touch packets.

## Android

Include `AoaTransport.java` in the `io.shubolab.bridge` package and place `accessory_filter.xml` in `res/xml`. The included build scripts already handle both files. For a custom Activity, use the following entries in `AndroidManifest.xml`.

```xml
<uses-feature android:name="android.hardware.usb.accessory" android:required="false" />
<!-- Place the Activity inside application. Keep your existing permissions and launcher entry. -->
<activity android:name=".BridgeActivity" android:launchMode="singleTask" android:exported="true">
    <intent-filter>
        <action android:name="android.hardware.usb.action.USB_ACCESSORY_ATTACHED" />
    </intent-filter>
    <meta-data android:name="android.hardware.usb.action.USB_ACCESSORY_ATTACHED"
               android:resource="@xml/accessory_filter" />
</activity>
```

Create `new AoaTransport(activity, listener)` and call `start()` on the main thread. The `status(String)` callback runs on the main thread. The `connected(InputStream,OutputStream)` callback runs on a worker thread and returns when the session ends. One reader and one writer can run concurrently. Closing either wrapped stream ends the session. Call `close()` at the end of the lifecycle.

If you cancel the permission prompt, reconnect manually to try again. The filter matches the manufacturer, model and version strings to select an app. These fields cannot authenticate the host.

## macOS

Use Python 3.10 or newer with `pyusb` and `libusb-package`. Install the receiver app on the phone first. In the macOS IORegistry, verify that the USB Serial Number and `locationID` belong to the same test phone. Supply the location ID in hexadecimal and check it again after changing ports or hubs. Both arguments must match exactly. Wildcards are unsupported.

```sh
python3 -B aoa_host.py --serial "$PHONE_USB_SERIAL" --location "$PHONE_LOCATION_HEX"
```

The tool requests AOA 1 or 2 and waits for the phone to re-enumerate on the same USB port. The first connection may require selecting Bridge and granting USB permission on the phone. Switching modes can briefly interrupt USB data and debugging on that phone. The tool claims only the standard AOA interface `ff/ff/00` and leaves the separate ADB interface available. It requires no root access, driver detachment, forced reset or changes to system USB settings.

When you see `AOA claimed interface`, run `../mac/viewer.py` to connect to local port `27487`. The AOA server accepts one active viewer. Use `--no-switch` to accept only phones already in accessory mode. Use `--once` to exit when the client disconnects. Ctrl+C releases this process’s AOA channel. Returning to normal USB mode may require unplugging and reconnecting the phone. Restart the standalone host after unplugging. If the target changes, identity checks fail or another process owns the interface, check the device and local processes first. Do not restart a shared ADB service.

The receiver reads 16 KiB at a time to avoid losing the tail of an Android accessory transfer. A new TCP connection may start in the middle of an older video frame. The viewer resynchronizes on a DLB1 header and waits for an independently decodable keyframe. The local endpoint has no user authentication. Run it only on a trusted Mac with exclusive access and never forward the listening port.

## Offline tests

The Python tests use mocks without reading the USB registry or starting a network listener. The Java test checks the custom streams. Run the commands from this directory with `ANDROID_JAR` pointing to the Android SDK 34 `android.jar`.

```sh
python3 -B tests/test_aoa_host.py
classes="$(mktemp -d)"
javac -source 8 -target 8 -cp "$ANDROID_JAR" -d "$classes" AoaTransport.java tests/AccessoryStreamsTest.java
java -cp "$classes" io.shubolab.bridge.AccessoryStreamsTest
```
