# 依赖、来源与许可范围

**简体中文** · [English](THIRD_PARTY_NOTICES.en.md)

DriveLink 的旧手机桥接应用、DLB1 帧协议、USB 传输、安卓车机应用和台架工具以 [AGPL-3.0-only](LICENSE) 发布。发布者为 [shubolab](https://github.com/shubolab)。下面的软件和协议均保留各自的权利与许可。本仓库与 Release 不包含外部接收程序、ICCOA 二进制运行库、签名私钥、设备身份或原始录屏。仓库中的两段演示动图来自模拟器实录。

## MiAuto 与 ICCOA

CarWith 路线参考 [PiggyBackBayonet/MiAuto v0.1.4](https://github.com/PiggyBackBayonet/MiAuto/tree/v0.1.4) 的运行时集成方式。MiAuto 的开源部分采用 [AGPL-3.0](https://github.com/PiggyBackBayonet/MiAuto/blob/v0.1.4/LICENSE)，另见其[项目致谢](https://github.com/PiggyBackBayonet/MiAuto/blob/v0.1.4/README.zh-CN.md)和 [Michael A. Reid 原版权说明](https://github.com/PiggyBackBayonet/MiAuto/blob/v0.1.4/COPYRIGHT_MICHAEL_REID_GPLv3AFFERO.txt)。

ICCOA CarLink 运行库由第三方提供。MiAuto [运行时说明](https://github.com/PiggyBackBayonet/MiAuto/blob/v0.1.4/app/libs/README.md)单独说明了编译期接口与专有运行库的区别。DriveLink 仓库仅提供 CarWith 桥接源码、测试和本地构建工具。输入文件由使用者另行提供。请自行确认使用和再分发权利。

## DiPlay

无线 CarPlay 由 [shihabal3amri/DiPlay 0.2.22](https://github.com/shihabal3amri/DiPlay/releases/tag/v0.2.22) 接收，详见[上游仓库和许可](https://github.com/shihabal3amri/DiPlay/tree/v0.2.22)。DriveLink CP 是单独的安卓应用，校验接收端包名与公开签名证书摘要后启动接收界面。它不包含 DiPlay 的接收协议栈或认证资料。

## 其他依赖

Android SDK、JDK、Python 及可选的 aiohttp、pyusb、libusb-package、Node.js、FFmpeg 由使用者按需安装。项目中的商标和产品名用于标识兼容目标。未取得厂商或协议组织的产品认证。
