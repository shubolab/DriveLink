# Local receiver for macOS

[简体中文](README.md) · **English**

The viewer receives DLB1 data from the Mi 8 SE through either the Android Open Accessory (AOA) host or a local ADB port forward during development. In both modes, the viewer connects to `127.0.0.1` on port `27487` by default. USB device management and launching the app on the phone are separate steps.

## Requirements and startup

Use Python 3.10 or newer. Command-line metrics use the Python standard library. To verify H.264 or AAC decoding independently, put FFmpeg 6 or newer on your `PATH`. The web viewer also needs aiohttp 3.9 or a newer 3.x release and a recent version of Chrome with WebCodecs H.264 support.

Run these commands from the `mac` directory. For a 30-second check without a browser, run

~~~sh
python3 -B -u viewer.py --headless --port 27487 --seconds 30
~~~

To start the local web viewer, run

~~~sh
python3 -B -u viewer.py --port 27487 --web-port 27488
~~~

Open http://127.0.0.1:27488/ in your browser. If aiohttp is missing, run `python3 -m pip install 'aiohttp>=3.9,<4'` in your project’s virtual environment.

Run only one viewer per bridge port. The viewer reconnects when the source disconnects. Press Ctrl+C to quit. Use `--once` to exit on the first disconnect. The `--seconds` limit includes time spent waiting for the source. Use `--no-verify` to disable background FFmpeg checks or `--no-ping` to disable round-trip probes.

## Video, touch and audio

- When the browser connects, it requests a video refresh. Playback starts when a keyframe and its parameter sets are available. The viewer preserves the original aspect ratio. Touch and sound start disabled.
- Select **开启反控** (Enable control) to send clicks and drags. Start with a reversible action and disable control when finished. Only the video area accepts input. The viewer ignores the black bars.
- Select **开启声音** (Enable sound) to play mono or stereo PCM16LE through Web Audio. ADTS AAC requires the browser’s `AudioDecoder`. The viewer decodes audio without recording it. Each track uses a short buffer based on arrival time. Cross-device clock alignment and audio/video drift compensation are still pending.
- The viewer listens only on localhost, checks Host and Origin, uses a random page token and blocks cross-site embedding. It accepts one WebSocket controller at a time. Use it only in a trusted local user environment. Keep the ports off the network and do not forward them through a proxy.
- The viewer assembles and decodes video in memory. It neither saves received media nor sends telemetry. Background FFmpeg checks use anonymous pipes and a null output.

## Reading the metrics

Video packet counts can differ from frame counts. `packets` groups DLB1 packets by type. Type 2 is video, 3 is recognized audio and 4 is unknown audio. In `nal`, types 7, 8 and 5 indicate SPS, PPS and IDR respectively. `decoded` counts video frames decoded by FFmpeg, and `dimensions` reports the decoded size. `decode_fps` divides decoded frames by the duration of the latest sampling window. The web UI’s **绘制** counter counts canvas draws. Measuring frames presented on the display requires a separate check.

Audio metrics are grouped by `streamId`. For PCM, `pcm_peak` is the largest absolute sample value and `nonzero_pcm_packets` counts packets containing nonzero samples. For AAC, `decoded` indicates successful decoding. Verify actual speaker output separately.

`ping_rtt_ms` reports the median and P95 of up to 120 recent application-level round trips. `video_packet_interval_ms` covers the latest 600 packet arrival intervals at most. `first_video_ms` and `first_idr_ms` start at TCP connection time. None measures end-to-end touch-to-display latency. `touches_sent` counts outgoing events. Confirm control by checking both the phone’s touch callbacks and visible responses.

## Offline tests

The tests use synthetic patterns, silence, in-memory samples and temporary loopback ports. They require FFmpeg. The web tests also need Node.js 18 or newer and aiohttp.

~~~sh
python3 -B -m unittest -v test_viewer test_webui
node test_screen.js
~~~

Coverage includes headers and fragmentation, resynchronization after partial packets, invalid lengths, H.264 decoding, PCM amplitude, AAC decoding, round trips, browser access checks, waiting for a keyframe after reconnecting, tap and drag coordinates, and gesture cancellation when leaving the page. Mock WebCodecs callbacks cover front-end logic only. Test hardware performance, real browser decoding and speaker playback separately.
