package io.shubolab.bridge;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.projection.MediaProjection;
import android.os.Process;
import android.os.UserHandle;

import java.util.function.Consumer;

/** A single, user-approved DiPlay playback session. Never use a microphone fallback. */
final class DiAudio implements AutoCloseable {
    private static final int HZ = 48000, CHANNELS = 2, FRAME = 4;
    private static final int BLOCK = HZ / 50 * FRAME; // 20 ms of interleaved PCM16
    private static final int STREAM = 16;

    private final MediaProjection projection;
    private final BridgeWire wire;
    private final int uid;
    private final Consumer<String> status;
    private AudioRecord record;
    private volatile boolean closed;

    DiAudio(MediaProjection projection, BridgeWire wire, int uid, Consumer<String> onStatus) {
        this.projection = projection;
        this.wire = wire;
        this.uid = uid;
        this.status = onStatus;
    }

    synchronized void start() throws Exception {
        if (closed || record != null) throw new IllegalStateException("DiAudio already used");
        try {
            if (uid < Process.FIRST_APPLICATION_UID || uid == Process.myUid()
                    || !Process.myUserHandle().equals(UserHandle.getUserHandleForUid(uid))) {
                throw new IllegalArgumentException("DiPlay UID");
            }
            AudioPlaybackCaptureConfiguration policy =
                    new AudioPlaybackCaptureConfiguration.Builder(projection)
                            .addMatchingUid(uid)
                            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                            .addMatchingUsage(AudioAttributes.USAGE_GAME)
                            .build();
            int mask = AudioFormat.CHANNEL_IN_STEREO;
            int encoding = AudioFormat.ENCODING_PCM_16BIT;
            int min = AudioRecord.getMinBufferSize(HZ, mask, encoding);
            if (min <= 0) throw new IllegalStateException("48 kHz stereo unavailable");
            record = new AudioRecord.Builder()
                    .setAudioPlaybackCaptureConfig(policy)
                    .setAudioFormat(new AudioFormat.Builder()
                            .setSampleRate(HZ).setChannelMask(mask).setEncoding(encoding).build())
                    .setBufferSizeInBytes(Math.max(min, 3 * BLOCK))
                    .build();
            if (record.getState() != AudioRecord.STATE_INITIALIZED
                    || record.getChannelCount() != CHANNELS || record.getSampleRate() != HZ
                    || record.getAudioFormat() != encoding) {
                throw new IllegalStateException("PCM format");
            }
            record.startRecording();
            if (record.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                throw new IllegalStateException("playback capture denied");
            }
            final AudioRecord source = record;
            new Thread(() -> capture(source), "DLB-DiAudio").start();
        } catch (RuntimeException ex) {
            release();
            status.accept("DiPlay 媒体音频不可用，保留画面");
        }
    }

    private void capture(AudioRecord source) {
        short[] samples = new short[BLOCK / 2];
        byte[] pcm = new byte[BLOCK];
        long quietSince = System.nanoTime();
        boolean active = false, warned = false;
        try {
            while (!closed) {
                int count = source.read(samples, 0, samples.length, AudioRecord.READ_BLOCKING);
                if (closed) break;
                if (count < 0 || count % CHANNELS != 0) throw new IllegalStateException("PCM read");
                if (count == 0) {
                    Thread.sleep(10);
                    continue;
                }
                boolean sound = false;
                for (int i = 0; i < count; i++) {
                    int value = samples[i];
                    sound |= value != 0;
                    pcm[i * 2] = (byte) value;
                    pcm[i * 2 + 1] = (byte) (value >> 8);
                }
                long now = System.nanoTime();
                if (sound) {
                    quietSince = now;
                    if (!active && !closed) status.accept("已收到 DiPlay 媒体音频 · PCM 48 kHz 双声道");
                    active = true;
                } else {
                    long quiet = now - quietSince;
                    if (!warned && quiet >= 5000000000L && !closed) {
                        warned = true;
                        active = false;
                        status.accept("暂无 DiPlay 媒体音频，可能未播放或应用不允许采集");
                    }
                    // Drain playback locally while idle, but send only a short silence tail.
                    if (!active || quiet > 150000000L) continue;
                }
                send(pcm, count * 2);
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException ex) {
            if (!closed) status.accept("DiPlay 音频采集中断，保留画面");
        } finally {
            release();
        }
    }

    private synchronized void send(byte[] pcm, int length) {
        if (closed || wire.peers() == 0) return;
        // DLB1 auto-detects ADTS before consulting the MIME type. If a PCM
        // block happens to look like ADTS, split off the last stereo frame.
        if (length >= 8 && (pcm[0] & 255) == 255 && (pcm[1] & 246) == 240
                && (((pcm[3] & 3) << 11) | ((pcm[4] & 255) << 3)
                | ((pcm[5] & 224) >> 5)) == length) {
            wire.audio(STREAM, "audio/raw", HZ, CHANNELS, pcm, length - FRAME);
            System.arraycopy(pcm, length - FRAME, pcm, 0, FRAME);
            length = FRAME;
        }
        wire.audio(STREAM, "audio/raw", HZ, CHANNELS, pcm, length);
    }

    @Override public synchronized void close() {
        if (closed) return;
        closed = true;
        // Unblock read(). Only the reader releases its AudioRecord afterward.
        if (record != null) {
            try { record.stop(); } catch (RuntimeException ignored) {}
        }
    }

    private synchronized void release() {
        closed = true;
        if (record != null) {
            try { record.release(); } catch (RuntimeException ignored) {}
            record = null;
        }
    }
}
