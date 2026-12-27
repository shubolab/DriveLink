package io.shubolab.carbridge;

import android.view.Surface;
import android.util.Log;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;

/** One DLB1 connection. Neither decoder nor USB writes run on the reader or UI thread. */
final class CarSession {
    static final int MAX = 4 * 1024 * 1024;
    private static final int MAGIC = 0x444c4231;
    final CarVideo video;
    final CarAudio audio = new CarAudio();
    private final DataInputStream in;
    private final OutputStream out;
    private final ArrayDeque<Message> writes = new ArrayDeque<>();
    private volatile boolean closed;
    private volatile long packets, touches, gaps, unknownAudio, pongUs, rttUs;
    private volatile String link = "等待 8 SE 应答，请确认 USB 配件授权";

    CarSession(Surface target, InputStream in, OutputStream out) {
        this.in = new DataInputStream(new BufferedInputStream(in, 65536));
        this.out = out;
        video = new CarVideo(target);
        video.state = link;
    }

    String stats() {
        return video.rates + "\n" + video.width + "×" + video.height + "  " + video.codecName + "  丢弃 " + video.dropped
                + "  断序 " + gaps + "  触控 " + touches + "\n" + link + "   " + packets + " 包   " + audio.state
                + (unknownAudio == 0 ? "" : "   未识别音频 " + unknownAudio);
    }

    private static final class Message {
        final int kind, id;
        final long pts;
        final boolean move;
        final byte[] data;
        Message(int kind, int id, long pts, byte[] data, boolean move) {
            this.kind = kind;
            this.id = id;
            this.pts = pts;
            this.data = data;
            this.move = move;
        }
    }

    void touch(int action, int x, int y) {
        byte[] data = ByteBuffer.allocate(12).putInt(action).putInt(x).putInt(y).array();
        send(new Message(7, 0, System.nanoTime() / 1000, data, action == 2));
    }

    private synchronized void send(Message m) {
        if (closed) return;
        if (m.move && !writes.isEmpty() && writes.peekLast().move) writes.removeLast();
        if (writes.size() >= 32) {
            if (m.move || m.kind != 7) return;
            // A wedged cable should not replay old gestures or leave the sender pressed.
            writes.clear();
            writes.add(new Message(7, 0, m.pts, ByteBuffer.allocate(12).putInt(3).array(), false));
        }
        writes.add(m);
        notifyAll();
    }

    private void write() {
        int seq = 0, requestedEpoch = -1, attempts = 0;
        long began = System.nanoTime() / 1000, lastRequest = 0, lastPing = began;
        try {
            while (true) {
                Message msg;
                synchronized (this) {
                    while (true) {
                        if (closed) return;
                        long us = System.nanoTime() / 1000;
                        int epoch = video.generation;
                        // Don't write while the phone is waiting for USB accessory
                        // permission. A newly opened bridge sends META on its own.
                        if (packets == 0 && us - began < 3000000L) {
                            wait(200);
                            continue;
                        }
                        if (epoch != requestedEpoch) {
                            requestedEpoch = epoch;
                            attempts = 0;
                        }
                        if (video.waitKey && attempts < 3 && (lastRequest == 0 ||
                                us - lastRequest >= 4000000L)) {
                            msg = new Message(8, 0, us, new byte[0], false);
                            attempts++;
                            lastRequest = us;
                            break;
                        }
                        if (us - lastPing >= 1000000L) {
                            lastPing = us;
                            boolean live = pongUs != 0 && us - pongUs <= 3000000L;
                            if (packets > 0) link = live ? "USB 已通  RTT " + rttUs / 1000 + " ms"
                                    : "USB 已收数据，等待心跳应答";
                            if (video.waitKey && video.received == 0 && packets > 0)
                                video.state = link + "，等待主力手机 CarWith 关键帧";
                            Log.i("DriveLinkUSB", "tUs=" + us + " packets=" + packets + " pong=" + live
                                    + " rttUs=" + (live ? rttUs : -1) + " keyRequests=" + attempts
                                    + " waitKey=" + video.waitKey + " gaps=" + gaps + " touch=" + touches);
                            msg = new Message(5, 0, us, new byte[0], false);
                            break;
                        }
                        if (!writes.isEmpty()) {
                            msg = writes.remove();
                            break;
                        }
                        wait(Math.min(200L, Math.max(1L, (1000999L - (us - lastPing)) / 1000L)));
                    }
                }
                byte[] b = ByteBuffer.allocate(24 + msg.data.length).putInt(MAGIC)
                        .put((byte) msg.kind).put((byte) 0).putShort((short) msg.id)
                        .putInt(seq++).putLong(msg.pts).putInt(msg.data.length).put(msg.data).array();
                out.write(b);
                out.flush();
                if (msg.kind == 7) touches++;
            }
        } catch (IOException | InterruptedException ex) {
            close();
            try { in.close(); } catch (IOException ignored) {}
        }
    }

    void receive() throws IOException {
        if (closed) return;
        new Thread(this::write, "Car-controls").start();
        video.start();
        audio.start();
        int expected = 0;
        int width = 1280, height = 720;
        while (!closed) {
            int magic = in.readInt();
            boolean shift = false;
            // Catch a stream already running at attach time, including partial bytes.
            for (int skipped = 0; magic != MAGIC; skipped++) {
                if (skipped > MAX * 2) throw new IOException("DLB1 sync");
                magic = (magic << 8) | in.readUnsignedByte();
                shift = true;
            }
            int kind = in.readUnsignedByte(), flags = in.readUnsignedByte(), id = in.readUnsignedShort();
            int seq = in.readInt();
            long pts = in.readLong();
            int n = in.readInt();
            if (n < 0 || n > MAX) throw new IOException("DLB1 packet length");
            if (shift || (packets != 0 && seq != expected)) {
                gaps++;
                video.discontinuity();
            }
            expected = seq + 1;
            byte[] b = new byte[n];
            in.readFully(b);
            if (++packets == 1) {
                link = "USB 已收数据，等待心跳应答";
                video.state = "USB 已收数据，等待主力手机 CarWith 关键帧";
                synchronized (this) { notifyAll(); }
            }
            switch (kind) {
                case 1:
                    if (n > 8192) break;
                    try {
                        JSONObject meta = new JSONObject(new String(b, StandardCharsets.UTF_8));
                        int w = meta.optInt("width"), h = meta.optInt("height");
                        if (w >= 16 && w <= 4096 && h >= 16 && h <= 4096) {
                            width = w;
                            height = h;
                        }
                    } catch (JSONException ignored) {}
                    break;
                case 2:
                    video.offer(b, pts, width, height);
                    break;
                case 3:
                    audio.offer(id, flags, pts, b);
                    break;
                case 4:
                    unknownAudio++;
                    break;
                case 5:
                    if (n <= 4096) send(new Message(6, id, pts, b, false));
                    break;
                case 6:
                    long us = System.nanoTime() / 1000;
                    if (pts > 0 && pts <= us && us - pts < 10000000L) {
                        rttUs = us - pts;
                        pongUs = us;
                    }
                    break;
            }
        }
    }

    synchronized void close() {
        if (closed) return;
        closed = true;
        writes.clear();
        notifyAll();
        video.finish();
        audio.finish();
    }
}
