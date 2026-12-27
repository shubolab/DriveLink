# DriveLink Car 离线构建

**简体中文** · [English](README.en.md)

车端的目标设备是 Android 9（API 28）横屏车机。应用包名为 `io.shubolab.carbridge`，入口为 `.CarActivity`。仅使用 Android 系统 API 和 Java 8 语法，构建不需要 MiAuto、ICCOA SDK、第三方运行库、Gradle 或联网。

在仓库根目录执行以下命令。已设置 `ANDROID_HOME` 或已指定 `BRIDGE_SDK` 时可省略第一行。

```sh
export BRIDGE_SDK="$HOME/Library/Android/sdk"
bash car/build/build.sh
```

使用 Python 3.9 以上、JDK 17 或 21、Android SDK Platform 34 和 Build Tools 35.0.0。可用 `BRIDGE_PLATFORM` 和 `BRIDGE_TOOLS` 更换本地版本。脚本编译 `car/` 的顶层 Java 文件，生成单个 DEX，完成对齐、签名和入口检查。应用最低和目标 API 均为 28，编译使用的 SDK 平台版本可高于 28。

默认产物是仓库根目录内的 `bridge-local/car/DriveLinkCar.apk`。设置 `BRIDGE_LOCAL` 可指定其他输出根目录，脚本会在其下创建 `car/`。首次构建会在其中生成独立的本地签名 `car.p12` 与 `car.password`。后续覆盖安装需保留这两个文件，切勿随源码或安装包分发。

应用清单声明 USB Host 能力，无插线自启或网络权限。手动打开 DriveLink Car，选择桥接手机并确认系统的 USB 授权提示。切换 AOA 会中断所选手机当前的 USB 连接，请核对设备。重新枚举后需要再确认一次设备，应用会比对这次连接前后的 USB 序列号。APK 不绑定某一台手机。

构建不会连接设备或安装应用。签名检查只确认安装包结构，车机的 USB Host、AOA 切换、视频解码、音频输出和触控回传仍需实机测试。
