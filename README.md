# DriveLink

**简体中文** · [English](README.en.md)

用一部闲置的安卓手机接收无线 CarWith 或 CarPlay，再用一根 USB 数据线把画面送到安卓车机。主力手机保持无线，车机负责解码、显示和触控回传，车机无需连接 Wi-Fi。

**[首个公开版本](https://github.com/shubolab/DriveLink/releases/tag/v0.2.2) · [连接步骤](docs/QUICKSTART.md) · [源码构建](docs/BUILD.md) · [测试记录](docs/TESTING.md) · [更新记录](CHANGELOG.md)**

> 实验项目。小米 8 SE 真机和 Android 9 模拟器已完成出画与单指反控测试。台架由 Mac 担任 USB Host 并把数据交给模拟器。实体车机直接接管 USB、解码、音响及断电恢复仍待验证。请在停车状态测试。

## 看车端怎么用

| 小米 CarWith · 进入显示设置 | 无线 CarPlay · 应用列表翻页 |
| :---: | :---: |
| [![在模拟器上打开 CarWith 设置，进入显示设置，上下滚动后返回](docs/demo/carwith-settings.gif)](docs/demo/carwith-settings.gif) | [![在模拟器上滑动 CarPlay 应用列表](docs/demo/carplay-apps.gif)](docs/demo/carplay-apps.gif) |

两段均为 **Android 9 模拟器实录**。白点表示车端触点。主力手机无线连接小米 8 SE，8 SE 通过 USB 接到 Mac，Mac 把双向数据转交给模拟器。GIF 保持操作时长，抽帧至 15 fps，流畅度请看[视频层实测](docs/TESTING.md)。

| 当前能力 | CarWith | CarPlay |
| --- | --- | --- |
| 无线接收、USB 出画 | 已验证 | 已验证 |
| 点击、翻页、高德拖图 | 已验证 | 已验证，滑动在松手后回放 |
| 高德连续拖图 6 秒 | 模拟器呈现 35.33 fps | 模拟器呈现 26.17 fps |
| 媒体声音 | Mac 已收到媒体流 | 等待播放采集验证 |
| 电源管理 | 支持前台遮黑和断电待机 | 需亮屏、前台及手动授权 |

两段拖图测量独立进行，手势和画面不同。CarPlay 的独立导航播报、Siri、通话和麦克风回传还未打通。实车 USB 和扬声器表现需单独验证。

## 选择一条链路

```mermaid
flowchart LR
  X["主力小米 · CarWith"] -->|无线| B
  I["iPhone · CarPlay"] -->|无线| P
  subgraph A["旧安卓手机 · 二选一"]
    B["DriveLink Bridge"]
    P["DiPlay + DriveLink CP"]
  end
  B <-->|USB AOA| C["DriveLink Car · 安卓车机"]
  P <-->|USB AOA| C
```

| 安装端 | 组件 | 获取方式 |
| --- | --- | --- |
| 安卓车机 | [DriveLink Car 0.2.1](car/) | [车机 APK](https://github.com/shubolab/DriveLink/releases/download/v0.2.2/DriveLink-Car-0.2.1.apk) · Android 9 起，需要可用的 USB Host 数据口 |
| 旧手机，接收 CarWith | [DriveLink Bridge 0.2.2](bridge/) | [自行构建](docs/BUILD.md#carwith) · 需另备有权使用的 MiAuto 0.1.4 运行时及编译接口 |
| 旧手机，接收 CarPlay | [DriveLink CP 0.1](cp8/) | [CP 桥接 APK](https://github.com/shubolab/DriveLink/releases/download/v0.2.2/DriveLink-CP-0.1.apk) · 仅 Android 13，另装原版 [DiPlay 0.2.22](https://github.com/shihabal3amri/DiPlay/releases/tag/v0.2.22) |

先在车机安装 Car，再为旧手机选一种模式。两种桥接可共存，但一次只能运行一种。主力手机是投屏源，旧手机是接收端。示例设备为小米 8 SE，PixelExperience Plus 13。其他机型、系统、地区的 5 GHz 建组能力和 USB 枚举情况可能不同。

## 两条链路有什么区别

- **CarWith** 在桥接进程内接入 MiAuto 所用的 ICCOA 运行时，保留原播放器并转发压缩媒体。视频无需再编码。现有实现依赖该版 SDK 的内部回调，详见 [MediaRelay.java](bridge/android/MediaRelay.java)。接电运行时可显示黑色遮罩，失去外电后进入待机，详见[电源管理](bridge/POWER.md)。
- **CarPlay** 由独立安装的 DiPlay 接收。DriveLink CP 使用 Android 13 的整屏共享和硬件 H.264 编码，输出 1280 × 720，上限 30 fps。需要亮屏、保持 DiPlay 在前台和手动授权。滑动在抬手后回放。媒体转发默认关闭，导航播报、Siri 与通话链路尚未打通。
- **车机** 用同一个 APK 接收 [DLB1](bridge/PROTOCOL.md) 帧，通过 MediaCodec 解码，回传归一化触控坐标。右上角菜单可查看状态、切换显示策略和打开声音。默认静音。

## 代码导航

| 目录 | 从哪里读起 |
| --- | --- |
| [bridge/android](bridge/android/) | CarWith 接收、回调转发、电源管理 |
| [bridge/usb](bridge/usb/) | Android 配件端和可选的 macOS USB Host |
| [car](car/) | 车机 [USB 枚举与授权](car/USB_HOST.md)、视频、音频和反控 |
| [cp8/src](cp8/src/) | DiPlay 前台检查、屏幕采集、硬件编码及单指手势 |
| [bridge/mac](bridge/mac/) | 可选的本机预览、反控与流检查工具 |

## 信任边界与许可

仅连接可信的 USB 主机。DLB1 没有独立的认证或加密。CP 使用系统无障碍服务执行手势，整屏共享可能带出通知，请在测试后停止转发并关闭反控服务。CarWith 版保留仅限本机 ADB shell 或 root 的调试套接字。不要将测试手机长期留在高温车内。

DriveLink 自有源码采用 [GNU AGPL v3.0](LICENSE)。本项目独立开发，与手机、汽车厂商及相关协议组织无隶属关系。无线接收依赖外部项目。感谢 MiAuto 与 DiPlay 的作者及贡献者。第三方软件与 ICCOA 运行库各自的许可和边界见[依赖与致谢](THIRD_PARTY_NOTICES.md)。
