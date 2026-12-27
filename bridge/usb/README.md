# 8 SE 的 USB accessory 传输

**简体中文** · [English](README.en.md)

Mac 做 USB Host，只在本机 127.0.0.1 监听一个 TCP 客户端。手机做 USB device，运行独立的 DriveLink Bridge。这里仅传输双向字节流，视频、音频和触控的封包由上层负责。

## Android 端

将 AoaTransport.java 作为包 io.shubolab.bridge 的源码，把 accessory_filter.xml 放入 res/xml。随附构建脚本已包含这两项。自定义 Activity 在 AndroidManifest.xml 中的配置示例见下。

```xml
<uses-feature android:name="android.hardware.usb.accessory" android:required="false" />
<!-- 以下放在 application 内，其他权限和启动入口仍沿用现有配置 -->
<activity android:name=".BridgeActivity" android:launchMode="singleTask" android:exported="true">
    <intent-filter>
        <action android:name="android.hardware.usb.action.USB_ACCESSORY_ATTACHED" />
    </intent-filter>
    <meta-data android:name="android.hardware.usb.action.USB_ACCESSORY_ATTACHED"
               android:resource="@xml/accessory_filter" />
</activity>
```

主线程创建 new AoaTransport(activity, listener) 并调用 start()。status(String) 回调在主线程。connected(InputStream,OutputStream) 在工作线程持续执行，结束会话时才返回。单读者与单写者可并行。关闭任一包装流会结束整个会话。在生命周期终点调用 close()。权限提示取消后不会重复打扰，需要手动重连。过滤器匹配提供的厂商、型号与版本字符串，这些字段仅用于选择应用，无法认证主机。

## Mac 端

Python 3.10 以上，依赖 pyusb 和 libusb-package。先安装目标接收程序，并以 macOS 的 IORegistry 确认同一台测试手机的 USB Serial Number 与 locationID。locationID 写为十六进制，换接口或换集线器后重新确认。参数中的序列号与位置必须同时匹配，不接受通配符。

```sh
python3 -B aoa_host.py --serial "$PHONE_USB_SERIAL" --location "$PHONE_LOCATION_HEX"
```

工具请求 AOA 1 或 2 通用接口并等待手机在原 USB 口重新枚举。第一次接入可能需在手机上选择 Bridge 并确认 USB 权限。切换时该手机的 USB 数据和调试连接可能短暂中断。工具只占用标准 AOA 的 ff/ff/00 接口，并保留独立的 ADB 接口。没有 root、驱动分离、强制 reset 或修改系统 USB 配置的步骤。

看到 AOA claimed interface 后即可用上一级 mac 目录里的 viewer.py 连接本地端口 27487。AOA 服务端只接受一个活动 viewer。加 --no-switch 可限制为已经处于 accessory 模式的手机。加 --once 在客户端退出后结束。Ctrl+C 只释放本进程的 AOA 通道，回到普通 USB 模式可能需要单独重新插拔这台手机。拔线后需重启主机程序。目标设备变化、身份校验失败或接口被其他程序占用均应先排查设备及本机占用，不要重启共享 ADB 服务。

接收端每次读取 16 KiB，避免分次读取 Android accessory 的同一传输时丢失余包。TCP 重连时可以落到旧视频帧中间，viewer 需要按 DLB1 帧头重新同步，后续待独立可解码的关键帧恢复画面。接入点没有本机用户认证，仅在可信、独占的 Mac 上运行。不要转发本地监听端口。

## 离线测试

Python 测试使用模拟对象，不读取 USB 注册表，不创建网络监听。Java 测试仅检验自定义流的逻辑。下例从本目录运行，ANDROID_JAR 指向 Android SDK 34 的 android.jar。

```sh
python3 -B tests/test_aoa_host.py
classes="$(mktemp -d)"
javac -source 8 -target 8 -cp "$ANDROID_JAR" -d "$classes" AoaTransport.java tests/AccessoryStreamsTest.java
java -cp "$classes" io.shubolab.bridge.AccessoryStreamsTest
```
