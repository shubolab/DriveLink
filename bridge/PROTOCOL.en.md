# DLB1 frame format

[简体中文](PROTOCOL.md) · **English**

Each direction has an independent 32-bit packet sequence counter. All header integers use network byte order. The 24-byte header corresponds to Python's `!4sBBHIQI`. A USB transfer may carry a partial frame or multiple frames. Reassemble frames by payload length. USB reads and writes use chunks up to 16 KiB. Media payloads are limited to 4 MiB, and the bridge accepts control payloads up to 4096 bytes.

| Offset | Field | Meaning |
| --- | --- | --- |
| 0 | 4 bytes | ASCII `DLB1` |
| 4 | u8 | Message type |
| 5 | u8 | Flags |
| 6 | u16 | Stream ID. The observed music stream used 16. |
| 8 | u32 | Packet sequence number |
| 12 | u64 | Timestamp in microseconds |
| 20 | u32 | Payload length in bytes |

| Type | Direction | Payload |
| --- | --- | --- |
| 1 | Mi 8 SE → host | UTF-8 JSON containing `version`, `codec`, `width` and `height`. |
| 2 | Mi 8 SE → host | H.264 Annex B. Flag bit 0 marks an IDR frame and bit 1 marks parameter sets. Both may be set. |
| 3 | Mi 8 SE → host | Eight bytes of metadata (`!IHH`) for sample rate, channel count and a reserved zero, followed by audio. Flag 1 indicates ADTS AAC and 0 indicates PCM16LE. |
| 4 | Mi 8 SE → host | Audio of unknown format. The receiver skips playback. |
| 5, 6 | Request and response | Ping and pong. The reply echoes the marker and source timestamp so the client can measure round-trip time. |
| 7 | Host → Mi 8 SE | Three big-endian signed 32-bit integers for action, normalized x and normalized y. Actions are 0 down, 1 up, 2 move and 3 cancel. Coordinates range from 0 to 1000000 and exclude black bars. |
| 8 | Host → Mi 8 SE | Empty video refresh request. CarWith sends metadata again. During active projection, if no new IDR arrives within 450 ms, Bridge briefly stops and rebinds the SDK preview. Refreshes are at least 3.2 seconds apart. CP requests a keyframe from the hardware encoder. |

The sender maps signed video timestamps in microseconds to a monotonic clock using offsets from the first packet. CarWith preserves differences between negative timestamps. Audio callbacks lack timestamps from the same clock, so audio currently uses arrival time. Drift correction based on sample counts, playback position and queued data remains future work. Touch input uses one pointer on a 1280 × 720 canvas.

The bridge queues up to 54 packets or 4 MiB per connection. On overload, it clears the queue and waits for a new keyframe. The head unit caches parameter sets and queues up to 40 video frames or 8 MiB. During brief backlogs it skips displaying older frames first. After a sequence gap, it waits for another IDR. Audio and touch use separate queues.

Use this protocol only on a trusted bench host. It provides no protection against malicious USB peers or isolation between local users.
