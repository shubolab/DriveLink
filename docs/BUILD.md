# 从源码构建

**简体中文** · [English](BUILD.en.md)

在仓库根目录执行。使用 Python 3.10+、JDK 17 或 21、Android SDK Platform 34 和 Build Tools 35.0.0。构建过程在本地完成，无需 Gradle、ADB 或连接手机。请把 `BRIDGE_SDK` 改为自己的 Android SDK 路径。

```sh
export BRIDGE_SDK="$HOME/Library/Android/sdk"
```

## 车机

```sh
bash car/build/build.sh
```

产物为 `bridge-local/car/DriveLinkCar.apk`。车端没有第三方运行时依赖。见[车机构建细节](../car/build/README.md)。

## CarPlay

```sh
python3 -B cp8/build.py
```

产物为 `cp8-local/build/DriveLink-CP-0.1.apk`。构建无需 DiPlay。使用时请在同一台 Android 13 手机上单独安装经过测试的 [DiPlay 0.2.22](https://github.com/shihabal3amri/DiPlay/releases/tag/v0.2.22)。程序通过包名和签名证书识别接收端。见 [DiTarget](../cp8/src/DiTarget.java)。

## CarWith

先准备两个本地文件。请确认自己有权使用对应的运行时，保留其许可和来源信息。

| 输入 | 对应版本 | SHA-256 |
| --- | --- | --- |
| `MiAuto-0.1.4.apk` | [上游 v0.1.4 原版](https://github.com/PiggyBackBayonet/MiAuto/releases/tag/v0.1.4) | `dbbf30aba2b80afa9e4a4f8a8a6a9c7979b4b27f4df1bf5046265458a2c96b96` |
| `icar-sdk-stubs.jar` | [同一标签的 app/stubs 编译接口](https://github.com/PiggyBackBayonet/MiAuto/blob/v0.1.4/app/stubs/icar-sdk-stubs.jar) | `224fc1f5014f50a8f1670eb42f3c80625a2978ba5299fde2480a3c49eee2c242` |

把下列路径改成两个文件的实际位置。校验失败时先核对版本和来源。

```sh
export MIAUTO_APK="/path/to/MiAuto-0.1.4.apk"
export ICCOA_STUBS="/path/to/icar-sdk-stubs.jar"
bash bridge/build/build.sh
```

产物为 `bridge-local/DriveLinkBridge.apk`。本地构建仅适用于 ARM64。脚本校验两个输入的摘要，编译桥接代码，并从所提供的 APK 读取运行时。脚本保留上游 DEX、许可、ccd.data 和 ARM64 库，逐项核对内容。详见[构建规则](../bridge/build/README.md)。请勿将含第三方运行时的本地产物直接当作本项目的公开发行包。

## 自签名与测试

三个模块分别在自己的输出目录生成本地签名材料。妥善备份 `*.p12` 和 `*.password`，请勿提交。自建包和公开 APK 的签名通常不同，系统无法用不同签名直接覆盖安装。仓库忽略本地输出、签名文件与私有输入。

```sh
bash check.sh
# 可选的本机预览回归需要 Node.js 18+、FFmpeg 6+ 和 Python aiohttp 3.x
bash check.sh --viewer
```

默认测试覆盖 DLB1 分帧、协议与触控、USB 读写与枚举、车机解码队列和 CP 手势限制。测试使用本地样本与替身，不会访问实体手机或车机。可选网页测试仅使用本机临时回环端口。
