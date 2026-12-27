# DriveLink CP 0.1 本地试验版

**简体中文** · [English](README.en.md)

接收端为运行 Android 13 的小米 8 SE。实测搭配单独安装的原版 DiPlay 0.2.22。此工程仅含屏幕转发、DLB1 通道和手势转发。应用校验接收端签名，不含第三方 APK、签名私钥或设备标识。车机沿用 DriveLink Car 0.2.1。

## 构建
使用 JDK 17、Android SDK Platform 34、Build Tools 35.0.0。将本目录放在可写的工作目录中，在本目录运行以下命令。

```sh
export BRIDGE_SDK="$HOME/Library/Android/sdk"
python3 -B tests/test_di_touch.py
bash tests/test_video.sh
python3 -B build.py
```

首次构建在同级的 cp8-local/build 下生成本地签名与 APK。请妥善保留自建签名。使用新签名生成的安装包无法直接覆盖本次设备上的测试版。

## 范围与边界
保持 DiPlay 在前台横屏。Android 13 的 MediaProjection 需要手动同意整屏采集，通知和切换界面可能短暂入画。仅连接可信 USB 主机。设备以硬件 AVC 编码 1280×720，目标上限 30 fps。无障碍服务检查前台窗口，通过单指手势回放反控，长拖动受时长和点数限制。窗口判断与系统分发存在时间差，使用后请停止并关闭无障碍授权。媒体采集默认关闭，只尝试 DiPlay 允许系统采集的媒体与游戏音轨。未验证声音。详见[连接与授权](../docs/QUICKSTART.md)。
