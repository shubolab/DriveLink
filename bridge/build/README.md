# Android 接收端的离线构建

**简体中文** · [English](README.en.md)

在仓库的 `bridge/` 目录运行 `bash build/build.sh`。脚本只构建本地安装包。自测只需 JDK，运行 `bash tests/test-wire.sh`，不需要 USB、手机或媒体文件。

默认产物放在仓库根目录的 `bridge-local/DriveLinkBridge.apk`。保留同目录中的 `local.p12` 与 `local.password`，以后可使用相同签名覆盖测试包。勿将签名材料与本地 APK 纳入源码归档。

## 构建输入

使用 Python 3.9 以上、JDK 17 或 21、Android SDK Platform 34 和 Build Tools 35.0.0。设置以下环境变量即可指定其他本地路径。

| 变量 | 本地文件或目录 |
|---|---|
| `MIAUTO_APK` | 有权使用的上游 [MiAuto v0.1.4](https://github.com/PiggyBackBayonet/MiAuto/releases/tag/v0.1.4) 的原版安装包 |
| `ICCOA_STUBS` | 同版本源码中的 [app/stubs/icar-sdk-stubs.jar](https://github.com/PiggyBackBayonet/MiAuto/blob/v0.1.4/app/stubs/icar-sdk-stubs.jar) 编译期接口 |
| `BRIDGE_SDK` | 包含 `build-tools/` 和 `platforms/` 的 Android SDK 目录 |
| `BRIDGE_LOCAL` | 独立的本地输出目录，须在源码树之外 |
| `BRIDGE_PLATFORM` | 默认 `android-34` |
| `BRIDGE_TOOLS` | 默认 `35.0.0` |

也可以设置 `MIAUTO_DIR` 指向统一的本地目录，其下有 `upstream.apk`、`src/app/stubs/icar-sdk-stubs.jar` 和 `sdk/`。构建过程完全离线，校验输入的 SHA-256。程序入口为 `io.shubolab.bridge/.BridgeActivity`，独立包名与原版并存。Manifest 注册自有 Activity、待机服务和五项运行时服务，不注册 MiAuto 的原始 Provider、启动页和后台广播。

本地构建保留原版的 3 个 DEX（含 Room 和 ICCOA 运行时）、`assets/ccd.data`、`assets/LICENSE` 及 ARM64 原生库。新增桥接代码为 `classes4.dex`。构建后对原始条目逐个比对内容，并核验 ZIP 对齐、签名、启动入口和 ABI。脚本不修改原版 SDK 或原始 APK。上游项目采用 AGPL-3.0，专有运行库另有使用条件，详见[上游运行库说明](https://github.com/PiggyBackBayonet/MiAuto/blob/v0.1.4/app/libs/README.md)。此源码目录不含这些第三方二进制文件。
