# 第一次接线

**简体中文** · [English](QUICKSTART.en.md)

先把车停稳，准备一根能传数据的 USB 线。旧手机要支持 Android Open Accessory（AOA），车机要允许普通应用使用 USB Host。首版只针对小米 8 SE 的 USB 模式做过适配，机型限制见 [USB Host 说明](../car/USB_HOST.md)。

## 先装在哪一端

1. 在安卓车机安装 [DriveLink Car](https://github.com/shubolab/DriveLink/releases/tag/v0.2.2)，打开应用。
2. 在旧手机上选择下方的一种接收模式。不要把车机 APK 装到旧手机。首次使用请解锁、打开蓝牙和 Wi-Fi，关闭会竞争同一条无线连接的其他接收程序。
3. 主力手机使用系统 CarWith 或无线 CarPlay。首次配对核对两边的设备名称和配对提示。

## 小米手机与 CarWith

1. 在旧手机安装[本地构建的 DriveLink Bridge](BUILD.md#carwith)，让原版 MiAuto 和 DiPlay 保持退出。用数据线连接车机，打开 DriveLink Bridge 并允许附近设备。接电后默认看到黑屏，长按约一秒再松开可以查看配对码和预览。
2. 主力小米在系统 CarWith 中选择 **MiAutoCar**。核对旧手机已出画。
3. 在车机点「选择 USB 设备」，只选这台旧手机。系统切到配件模式时会重新枚举，可能需要再次选择和授权。旧手机端允许 DriveLink Bridge 使用配件。
4. 先验证点按和拖图。右上角菜单可打开状态或声音。黑屏为亮屏遮罩，按电源键锁屏可能中断转发。更多状态见[电源管理](../bridge/POWER.md)。

## iPhone 与 CarPlay

1. 在旧手机上停止 DriveLink Bridge。单独安装并打开原版 [DiPlay 0.2.22](https://github.com/shihabal3amri/DiPlay/releases/tag/v0.2.22)，另装 [DriveLink CP](https://github.com/shubolab/DriveLink/releases/tag/v0.2.2)。CP 只支持 Android 13。
2. 选择 DiPlay 的无线接收模式，让旧手机保持亮屏横放。iPhone 保持 Wi-Fi 与蓝牙开启，按提示与旧手机配对。先确认 DiPlay 收到 CarPlay 画面。
3. 打开 DriveLink CP，从「无障碍设置」启用「DriveLink CP · DiPlay 车机反控」后返回。该权限允许服务检查窗口并执行手势。程序仅在前台目标、窗口状态和屏幕状态通过检查时尝试反控，系统窗口切换有时间差。
4. 连接车机 USB 数据口，在车机选择旧手机并确认切换前后的授权。若旧手机提示自动打开另一套 DriveLink Bridge，请取消，避免同时占用配件。
5. 在 DriveLink CP 点「开始转发」。确认系统的整屏共享和 DriveLink CP 的 USB 配件提示，回到全屏 DiPlay。通知等内容可能短暂入画。建议先保持「转发媒体声音」关闭。可选声音使用系统播放采集权限，仅尝试采集 DiPlay 允许共享的媒体或游戏音轨。
6. 试试打开高德、拖图、点左下角返回应用列表。离开 DiPlay 后转发会暂停，熄屏、USB 断开或长时间等待会结束会话。需要时手动重新开始。
7. 结束后点「停止」，在系统设置里关闭反控服务。切回 CarWith 前请退出 DiPlay，再手动打开 DriveLink Bridge。

## 卡在哪一步

| 现象 | 先检查 |
| --- | --- |
| 旧手机没有画面 | 检查配对、是否有其他接收应用运行、系统是否支持对应的 Wi-Fi Direct 频段 |
| 车机没有设备 | 先确认是数据线及 USB 数据口，再查看车机是否允许应用访问 USB Host |
| 切换后一直等待 | 核对两端重新授权。若已显示新配件，重新手选相同手机 |
| CP 连接时显示等待 CarWith 关键帧 | 首版车机两种方式共用这行文案。检查旧手机上的 CP 状态和 DiPlay 前台画面 |
| 车机有图无声 | 默认静音，可从右上角菜单开启声音。CP 独立导航语音、Siri 与通话仍未打通 |
| 拔插后没有恢复 | 车机重选 USB 设备。CP 需重新开始并按提示授权 |

测试时仅连接可信主机。反馈问题请写明系统版本、机型、接收模式、停在哪一步、是否有画面及触控。请勿上传配对码、设备序列号、私人路线、账号信息或完整系统日志。
