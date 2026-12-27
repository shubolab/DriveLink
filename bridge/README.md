# DriveLink Bridge · 小米 8 SE 实验版

**简体中文** · [English](README.en.md)

主力小米是投屏源。小米 8 SE 作为车端接收 CarWith，再将压缩帧送给有线 USB 主机。Mac 用于台架，独立的 DriveLink Car 用于 Android 9 车机验证。主力手机沿用系统 CarWith。

```text
小米 17 Pro，系统 CarWith
  │  蓝牙发现及配对，随后建立 Wi-Fi Direct
  │  ICCOA CarLink，实测 5745 MHz，信道 149
  ▼
小米 8 SE，PixelExperience Plus 13，DriveLink Bridge 0.2.2
  ├─ SDK 原播放器 ──► 手机 Surface 预览及本地声音
  └─ 同一进程的媒体回调 ──► H.264 Annex B 和 AAC ADTS
          │  USB 数据线，8 SE 为 accessory
          │  DLB1 帧，含反向控制通道
          ▼
Mac USB Host + 本地浏览器  或  Android USB Host + DriveLink Car 0.2.1
          │
          └─ 单指事件 → USB → 8 SE → SDK sendTouchEvent → 主力小米
```

## 车载电源模式

本版以已开机、完成配对的 8 SE 为目标。详见 [电源状态与复测](POWER.md)。首次打开后，接电保持前台黑屏，长按约一秒后松开可查看 PIN 和投屏画面，20 秒后重新遮黑。不要按实体电源键模拟黑屏。

## 当前可用范围

- 8 SE 已验证 5 GHz 入组、原始压缩流转发、Mac 实际解码、Mac 反控、接收器中途接入恢复。Android 9 模拟器已通过 Mac 转交的数据完成解码、显示和反控。K20 Pro、车机 USB 策略和整车供电均未在本轮验证。
- 优先保留无线手机端与有线车端。无需车机 Wi-Fi。本次视频经过 USB AOA 数据接口，ADB 仅用于安装、操作测试机及核对。保留了仅允许本机 shell 或 root 连接的抽象调试套接字，实测数据没有使用该套接字。
- 官方高层接口向 Surface 投屏。这个实验版通过反射读取本进程的私有字段 `SinkNative.mWfdListener`，以原样委托的方式接入单个媒体回调。保留原播放器，转发侧不做屏幕采集或二次编码。接口与 MiAuto 0.1.4 运行时绑定，升级 SDK 后需要重新核验。尚不能据此声称官方提供稳定的压缩流导出接口。
- 接电时 8 SE 显示纯黑遮罩，底层播放器会解码、保持屏幕开启并可能同时出声。断电后停止投屏进入待机。没有实现系统真正灭屏时持续投屏、扬声器独占、完整音画时钟校正、通话、麦克风、多点反控或被强行停止后的后台拉起。仅用可信的线缆、主机和本地账户。自定义 USB 帧没有额外鉴权或加密。

## 复现实验

1. 在 8 SE 上启动 **DriveLink Bridge**，允许附近设备。保持原版 MiAuto 未运行。两个包可共存。桥接包是 `io.shubolab.bridge`。它有独立身份，首次使用时长按黑屏约一秒并松开，看 8 SE 上的 PIN。
2. 用数据线将 8 SE 连到 Mac 或 Android USB Host。Mac 上分别运行下方两个进程。按提示允许 8 SE 打开配件。默认只连接明确给出的序列号及物理端口，两者均需匹配。
3. 在 Chrome 地址栏输入 `http://127.0.0.1:27488/`，只开一页。主力小米从系统 CarWith 里选择 **MiAutoCar**。如果已经建链，可直接打开预览。右上角可开启声音、单指反控。关闭预览页不会结束后台进程。
4. 在预览中切换应用列表和首页、拖动地图并测试已有的音频。检查两端序号、解码尺寸和首个可解码关键帧。等待较久可在 8 SE 上切回桌面再打开桥接包。停用时退出手机端应用并用 Control+C 关闭自己启动的接收进程。

```sh
# 从仓库的 bridge 目录运行，先在终端设置这两个设备参数
python3 -B usb/aoa_host.py --serial "$PHONE_USB_SERIAL" --location "$PHONE_LOCATION_HEX"
# 第二个终端
python3 -B -u mac/viewer.py --port 27487
```

请使用 Python 3.10 以上。第一条命令使用 pyusb 和 libusb-package，第二条使用 aiohttp 和可选的 FFmpeg，详见 [USB 说明](usb/README.md) 和 [网页说明](mac/README.md)。可用 macOS 系统信息的 USB 树核对序列号和位置 ID。请将本地配置文件保存在仓库外。环境中有其他设备测试时，勿重启公用 ADB 服务。

也可以运行 `python3 -B mac/launch.py --config /path/to/bench.json` 一次启动两个本机进程。文件包含 `serial`、`location`、`usb_python` 三个字符串，分别为设备序列号、十六进制位置 ID、可导入两个 USB 依赖的 Python 解释器绝对路径。当前 Python 解释器需要能导入 aiohttp。配置应保存在个人设备上。只验证服务时加 `--no-open`。新版启动器会在拔线时保留本机网页服务，仅在原设备插回原位置后重新启动 USB 子进程。详见 [连接恢复](mac/LAUNCH.md)。

## 车机验证顺序

在停车状态试验，先关闭 Mac 端并将数据线移到车机的数据口，8 SE 保持前台。只安装独立的 DriveLink Car 测试包，不覆盖原车应用。点击“选择 USB 设备”，选择 8 SE，并在切换前后分别确认系统提示。已测普通 USB ID 18d1:4ee7 和 AOA 18d1:2d00 或 18d1:2d01。另可手选符合条件的 8 SE MTP 或 PTP 设备，这个分支仅做过模拟测试。首次选择已在 AOA 模式的设备时需人工核对身份。详见 [USB Host 流程](../car/USB_HOST.md)。

先验证授权、重新枚举、双向收发，再验 1280×720 解码、触控和右上角菜单内的声音。默认静音。车端经过 API 28 编译兼容性检查和 JVM 替身测试。需要实车核对 USB Host 可用性、解码性能、声道、导航混音、USB 断开恢复和供电。若车机系统拦截 USB，先用 Mac 判断桥接端是否仍正常，再评估车机开放的 USB 网络模式。若 SDK 变更导致无法获取压缩帧，首选申请受支持的媒体接口，其次单独评估 Surface 到硬件编码器的转码成本。

## 构建与回归

可从仓库根目录运行 `bash check.sh`。下面的分项测试命令从 `bridge/` 目录运行。

- [8 SE 端](build/README.md) 依赖本地有权使用的上游 APK、匹配的编译期接口与 Android SDK。此源码包不含第三方运行时、SDK、签名材料或个人配置。构建脚本只读取这些输入，新增独立入口与媒体转发代码。
- [Android 9 端](../car/build/README.md) 只需要 Android SDK、JDK 和 Python。车端包名 `io.shubolab.carbridge`，无需 MiAuto 运行时。USB 桥接协议见 [DLB1](PROTOCOL.md)。

```sh
bash tests/test-wire.sh
python3 -B usb/tests/test_aoa_host.py
python3 -B ../car/tests/test_car_usb.py
python3 -B ../car/tests/test_car_session.py
(cd mac && python3 -B -m unittest -v test_launch test_viewer test_webui && node test_screen.js)
```

`mac/bulk_check.py` 为真机数据往返测试，须独占 USB Host 本地接收端口。仅在未投屏时替代 viewer 运行。它按字节核对测试数据，吞吐结果只适用于此回环负载。
