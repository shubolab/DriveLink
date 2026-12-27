package io.shubolab.carbridge;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.media.MediaCodec;
import android.media.MediaFormat;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Iterator;

/** Opt-in sound. Keep audio backpressure isolated from video and control. */
final class CarAudio extends Thread {
    private static final int[] HZ = {96000,88200,64000,48000,44100,32000,24000,22050,16000,12000,11025,8000,7350};
    private final ArrayDeque<Sample> queue = new ArrayDeque<>();
    private final HashMap<Integer, Player> players = new HashMap<>();
    private volatile boolean done, enabled;
    private volatile int generation;
    volatile String state = "静音";

    CarAudio() { super("Car-audio"); }

    private static final class Sample {
        final int id, rate, channels, profile, offset;
        final long pts, arrival = System.nanoTime();
        final byte[] data;
        Sample(int id, long pts, byte[] b, int hz, int ch, int profile, int offset) {
            this.id = id;
            this.pts = pts;
            data = b;
            rate = hz;
            channels = ch;
            this.profile = profile;
            this.offset = offset;
        }
    }

    synchronized void enable(boolean value) {
        if (done || enabled == value) return;
        enabled = value;
        generation++;
        state = enabled ? "等待声音" : "静音";
        queue.clear();
        notifyAll();
    }

    synchronized void offer(int id, int flags, long pts, byte[] b) {
        if (!enabled || done || b.length <= 8 || b.length > 65536) return;
        ByteBuffer header = ByteBuffer.wrap(b);
        int rate = header.getInt(), channels = header.getShort() & 65535;
        int profile = 0, offset = 8;
        if (flags == 1) {
            if (b.length < 16 || (b[8] & 255) != 255 || (b[9] & 246) != 240) return;
            int idx = (b[10] >> 2) & 15;
            int length = ((b[11] & 3) << 11) | ((b[12] & 255) << 3) | ((b[13] & 224) >> 5);
            if (idx >= HZ.length || length != b.length - 8) return;
            profile = ((b[10] & 192) >> 6) + 1;
            rate = HZ[idx];
            channels = ((b[10] & 1) << 2) | ((b[11] & 192) >> 6);
            offset += (b[9] & 1) == 0 ? 9 : 7;
            if (offset >= b.length) return;
        } else if (flags != 0) return;
        if (rate < 7350 || rate > 96000 || channels < 1 || channels > 2) return;
        if (profile == 0 && (b.length - offset) % (2 * channels) != 0) return;
        if (queue.size() >= 16) queue.remove();
        queue.add(new Sample(id, pts, b, rate, channels, profile, offset));
        notifyAll();
    }

    private static final class Player {
        final int profile, rate, channels;
        final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        MediaCodec decoder;
        AudioTrack track;
        int outputRate, outputChannels;
        long last;

        Player(Sample s) {
            profile = s.profile;
            rate = s.rate;
            channels = s.channels;
        }

        void open() throws IOException {
            if (profile == 0) return;
            int index = 0;
            while (index < HZ.length && HZ[index] != rate) index++;
            if (index == HZ.length) throw new IOException("Hz");
            int config = (profile << 11) | (index << 7) | (channels << 3);
            MediaFormat fmt = MediaFormat.createAudioFormat("audio/mp4a-latm", rate, channels);
            fmt.setByteBuffer("csd-0", ByteBuffer.wrap(new byte[]{(byte)(config >> 8), (byte)config}));
            decoder = MediaCodec.createDecoderByType("audio/mp4a-latm");
            decoder.configure(fmt, null, null, 0);
            decoder.start();
        }

        void setup(int hz, int count) throws IOException {
            if (track != null && hz == outputRate && count == outputChannels) return;
            if (count < 1 || count > 2 || hz <= 0 || hz > 192000) throw new IOException("format");
            releaseTrack();
            int mask = count == 1 ? AudioFormat.CHANNEL_OUT_MONO : AudioFormat.CHANNEL_OUT_STEREO;
            int pcm = AudioFormat.ENCODING_PCM_16BIT;
            int min = AudioTrack.getMinBufferSize(hz, mask, pcm);
            if (min <= 0) throw new IOException("AudioTrack");
            track = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_UNKNOWN).build())
                    .setAudioFormat(new AudioFormat.Builder().setEncoding(pcm)
                            .setSampleRate(hz).setChannelMask(mask).build())
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setBufferSizeInBytes(Math.max(min, (hz / 25) * count * 2)).build();
            track.play();
            outputRate = hz;
            outputChannels = count;
        }

        void play(ByteBuffer pcm) throws IOException {
            if (track == null) setup(rate, channels);
            if (pcm.remaining() > outputRate * outputChannels / 2) return; // >250 ms
            while (pcm.hasRemaining()) {
                if (track.write(pcm, pcm.remaining(), AudioTrack.WRITE_BLOCKING) <= 0)
                    throw new IOException("AudioTrack write");
            }
        }

        void feed(Sample s) throws IOException {
            last = s.arrival;
            int length = s.data.length - s.offset;
            if (decoder == null) {
                play(ByteBuffer.wrap(s.data, s.offset, length));
                return;
            }
            drain();
            int i = decoder.dequeueInputBuffer(3000);
            if (i < 0) return;
            ByteBuffer in = decoder.getInputBuffer(i);
            if (in == null || in.capacity() < length) throw new IOException("AAC input");
            in.clear();
            in.put(s.data, s.offset, length);
            decoder.queueInputBuffer(i, 0, length, s.pts, 0);
        }

        void drain() throws IOException {
            if (decoder == null) return;
            while (true) {
                int i = decoder.dequeueOutputBuffer(info, 0);
                if (i == MediaCodec.INFO_TRY_AGAIN_LATER) return;
                if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat fmt = decoder.getOutputFormat();
                    if (fmt.containsKey(MediaFormat.KEY_PCM_ENCODING)
                            && fmt.getInteger(MediaFormat.KEY_PCM_ENCODING) != AudioFormat.ENCODING_PCM_16BIT)
                        throw new IOException("PCM encoding");
                    setup(fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE), fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT));
                }
                if (i < 0) continue;
                try {
                    ByteBuffer pcm = decoder.getOutputBuffer(i);
                    if (pcm != null && info.size > 0) {
                        pcm.position(info.offset);
                        pcm.limit(info.offset + info.size);
                        play(pcm);
                    }
                } finally {
                    decoder.releaseOutputBuffer(i, false);
                }
            }
        }

        void releaseTrack() {
            if (track == null) return;
            try {
                track.pause();
                track.flush();
            } catch (RuntimeException ignored) {}
            try { track.release(); } catch (RuntimeException ignored) {}
            track = null;
        }

        void close() {
            releaseTrack();
            if (decoder != null) try { decoder.release(); } catch (RuntimeException ignored) {}
        }
    }

    private void clear() {
        for (Player p : players.values()) p.close();
        players.clear();
    }

    @Override public void run() {
        int epoch = generation;
        try {
            while (!done) {
                Sample s;
                synchronized (this) {
                    if (epoch == generation && queue.isEmpty() && !done) wait(players.isEmpty() ? 0 : 8);
                    if (done) break;
                    s = queue.poll();
                }
                if (epoch != generation) {
                    clear();
                    epoch = generation;
                }
                if (!enabled) continue;
                try {
                    long now = System.nanoTime();
                    for (Iterator<Player> it = players.values().iterator(); it.hasNext();) {
                        Player p = it.next();
                        if (now - p.last > 2000000000L) {
                            p.close();
                            it.remove();
                        } else p.drain();
                    }
                    if (s == null || now - s.arrival > 150000000L) continue;
                    Player p = players.get(s.id);
                    if (p == null || p.profile != s.profile || p.rate != s.rate || p.channels != s.channels) {
                        if (p != null) p.close();
                        else if (players.size() >= 3) continue;
                        p = new Player(s);
                        players.put(s.id, p);
                        p.open();
                    }
                    p.feed(s);
                    if (enabled) state = (p.profile == 0 ? "PCM " : "AAC ") + p.rate + " Hz ×" + p.channels;
                } catch (IOException | RuntimeException ex) {
                    clear();
                    if (enabled) state = "音频异常 " + ex.getClass().getSimpleName();
                    Thread.sleep(200);
                }
            }
        } catch (InterruptedException ignored) {
        } finally {
            clear();
        }
    }

    synchronized void finish() {
        done = true;
        queue.clear();
        notifyAll();
        interrupt();
    }
}
