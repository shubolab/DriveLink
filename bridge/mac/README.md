# Mac 本机接收器

**简体中文** · [English](README.en.md)

接收 8 SE 的 DLB1 数据，支持 AOA Host 或开发时的 ADB 本地端口转发。两种模式均由接收器主动连接 127.0.0.1，默认端口 27487。接收器不管理 USB 设备，不负责启动手机端应用。

## 依赖与运行

建议使用 Python 3.10 或更新版本。命令行统计使用 Python 标准库，若要独立验证 H.264 或 AAC 解码，请在 PATH 提供 FFmpeg 6 或更新版本。图形界面另需 aiohttp 3.9 或更新的 3.x 版本，以及支持 WebCodecs H.264 的新版 Chrome。以下命令在 mac 目录中运行。

单独检查 30 秒数据，不打开浏览器。

~~~sh
python3 -B -u viewer.py --headless --port 27487 --seconds 30
~~~

进入本地网页模式。

~~~sh
python3 -B -u viewer.py --port 27487 --web-port 27488
~~~

在浏览器地址栏直接输入 http://127.0.0.1:27488/ 。若提示缺少 aiohttp，可在项目虚拟环境中运行 python3 -m pip install 'aiohttp>=3.9,<4'。单个桥接端口只启动一个接收器。默认在来源断开后重连，使用 Ctrl+C 结束。加 --once 可在第一次断开时结束。--seconds 包含等待来源接入的时间。--no-verify 停止后台 FFmpeg 解码校验，--no-ping 停止主动探测往返时间。

## 画面、触控和声音

- 浏览器加入时会请求刷新视频，等到带参数集的关键帧后开始显示。视频以原始比例显示。默认关闭触控和声音。
- 点击“开启反控”后支持鼠标单击及拖动。先在可安全恢复的区域验证，停止时关闭反控。仅处理实际画面矩形，忽略黑边。
- 点击“开启声音”后通过 Web Audio 播放 PCM16LE 单声道或立体声。ADTS AAC 依赖浏览器 AudioDecoder。仅解码，不提供音频录制功能。不同音轨按到达时间各自短缓冲播放，尚未做跨设备时钟与音画漂移补偿。
- 仅监听本机，校验 Host 和 Origin，页面使用随机令牌且不允许跨站嵌入。一次只允许一个 WebSocket 控制端。信任边界是当前 Mac 的本地用户环境。勿把端口开放到网络，勿通过代理转发。
- 不写入接收的媒体数据，不向网络发送遥测。视频仅在内存中组帧并解码。后台 FFmpeg 使用匿名管道和 null 输出。

## 统计口径

视频包和视频帧数量可以不同。packets 按 DLB1 类型汇总，2 为视频、3 为已识别音频、4 为未知音频。nal 的 7、8、5 分别为 SPS、PPS、IDR。decoded 为 FFmpeg 已解码视频帧，dimensions 为实际解码尺寸。decode_fps 为最近统计窗内的解码数量除以时间。网页“绘制”按 canvas 绘制次数计算。两者均不能代替屏幕呈现测量。

音频按 streamId 分开。PCM 的 pcm_peak 是样本绝对峰值，nonzero_pcm_packets 标注有非零样本的包，AAC 的 decoded 只表示可以解码。未通过实际播放确认前不要将这些数字表述为扬声器效果。

ping_rtt_ms 是最近最多 120 个应用层回环的中位数和 P95。video_packet_interval_ms 统计最近最多 600 次收包间距。first_video_ms 和 first_idr_ms 从 TCP 连接开始计时。上述指标均不包含完整的触控到显示延迟。touches_sent 统计已下发事件，需要结合 8 SE 触控回调和可见画面变化确认反控。

## 离线验证

仅用合成图案、静音、内存样本和本机临时回环端口。需要 FFmpeg，网页测试还需 Node.js 18 或更高版本和 aiohttp。

~~~sh
python3 -B -m unittest -v test_viewer test_webui
node test_screen.js
~~~

覆盖头部和分片、半包重同步、非法包长、H.264 解码、PCM 幅度、AAC 解码、往返、浏览器访问校验、重接等待关键帧、单点和拖动坐标、离开页面取消手势。模拟的 WebCodecs 回调只验证前端逻辑。实体设备性能、浏览器实际解码与扬声器播放请另行实测。
