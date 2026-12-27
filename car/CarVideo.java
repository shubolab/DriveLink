package io.shubolab.carbridge;

import android.media.MediaCodec;
import android.media.MediaFormat;
import android.view.Surface;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;
import java.util.Locale;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.Arrays;

/** Single decoder owner. Parameter sets are cached even while waiting for an IDR. */
final class CarVideo extends Thread {
    private static final String AVC = "video/avc";
    private final Surface surface;
    private final ArrayDeque<Frame> queue = new ArrayDeque<>();
    private int queued;
    private byte[] sps, pps;
    volatile boolean waitKey = true;
    private volatile boolean done;
    volatile int generation;
    private static final String TAG = "DriveLinkVideo";
    private final HandlerThread listener = new HandlerThread("Car-render");
    private Handler callbacks;
    private int pending;
    private long lastInputNs;
    volatile long received, submitted, rendered, ptsFixed;
    volatile String codecName = "none", rates = "等待采样";
    private volatile boolean tracking;
    // Only the render callback thread touches these counters and intervals.
    private final long[] intervals = new long[512];
    private int samples, priorEpoch = -1;
    private long lastRenderNs, lastTick, prevRx, prevDec, prevSubmit, prevRender;
    volatile int width = 1280, height = 720;
    volatile boolean visible;
    volatile long decoded, dropped;
    volatile String state = "USB 已连接，等待 H.264 关键帧";
    private final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
    private MediaCodec codec;

    CarVideo(Surface surface) {
        super("Car-AVC");
        this.surface = surface;
    }

    private void rendered(int epoch, long ns) {
        if (done) return;
        rendered++;
        if (epoch != priorEpoch) {
            lastRenderNs = 0;
            priorEpoch = epoch;
        }
        // Android may deliver a batch of callbacks. Measure the time supplied by
        // the codec, not the spacing between Handler invocations.
        if (ns > 0 && ns > lastRenderNs) {
            if (lastRenderNs > 0 && samples < intervals.length) intervals[samples++] = ns - lastRenderNs;
            lastRenderNs = ns;
        }
    }

    private void report() {
        if (done) return;
        long now = System.nanoTime(), elapsed = now - lastTick;
        long rx = received, dec = decoded, sub = submitted, rnd = rendered;
        long a = rx - prevRx, b = dec - prevDec, c = sub - prevSubmit, d = rnd - prevRender;
        double hz = 1e9 / Math.max(1L, elapsed);
        Arrays.sort(intervals, 0, samples);
        double p95 = samples == 0 ? -1 : intervals[(samples * 95 - 1) / 100] / 1e6;
        int backlog;
        synchronized (this) { backlog = queue.size(); }
        String mode = waitKey ? "wait_idr" : a > 0 ? "input" :
                (b + c + d > 0 ? "draining" : "idle");
        String timing = samples == 0 ? "—" : String.format(Locale.US, "%.1f ms", p95);
        String callback = !tracking || rnd == 0 ? "无回调"
                : String.format(Locale.US, "%.1f  P95 %s", d*hz, timing);
        rates = String.format(Locale.US, "接收 %.1f  解码 %.1f  提交 %.1f fps  渲染 %s",
                a*hz, b*hz, c*hz, callback);
        Log.i(TAG, String.format(Locale.US,
                "tNs=%d wallMs=%d dtMs=%.2f codec=%s size=%dx%d mode=%s listener=%s " +
                "rx=%d dec=%d submit=%d render=%d rxFps=%.2f decFps=%.2f submitFps=%.2f renderFps=%.2f " +
                "renderP95Ms=%.3f intervals=%d lastRenderNs=%d rxTotal=%d decTotal=%d submitTotal=%d renderTotal=%d " +
                "dropTotal=%d ptsFixed=%d q=%d epoch=%d plannedUs=%d peakUs=%d smooth=%s",
                now, System.currentTimeMillis(), elapsed / 1e6, codecName, width, height, mode, tracking,
                a,b,c,d, a*hz,b*hz,c*hz,d*hz, p95,samples,lastRenderNs,rx,dec,sub,rnd,
                dropped,ptsFixed,backlog,generation,plannedNs/1000,plannedPeakNs/1000,smooth));
        lastTick = now;
        prevRx = rx; prevDec = dec; prevSubmit = sub; prevRender = rnd;
        samples = 0;
        if (!done) callbacks.postDelayed(this::report, Math.max(1L, 1000L - (System.nanoTime()-now)/1000000L));
    }

    private static final class Frame {
        final int generation, w, h;
        final long pts, arrival = System.nanoTime();
        final boolean key;
        final byte[] sps, pps;
        byte[] data;
        Frame(int generation, int w, int h, long pts, boolean key, byte[] sps, byte[] pps, byte[] data) {
            this.generation = generation;
            this.w = w;
            this.h = h;
            this.pts = pts;
            this.key = key;
            this.sps = sps;
            this.pps = pps;
            this.data = data;
        }
    }

    private static int start(byte[] b, int i) {
        for (; i + 3 < b.length; i++) {
            if (b[i] != 0 || b[i+1] != 0) continue;
            if (b[i+2] == 1 || (b[i+2] == 0 && b[i+3] == 1)) return i;
        }
        return b.length;
    }

    private static byte[] csd(byte[] data, int offset, int end) {
        byte[] set = new byte[4 + end - offset];
        set[3] = 1;
        System.arraycopy(data, offset, set, 4, end - offset);
        return set;
    }

    synchronized void discontinuity() {
        dropped += queue.size();
        queue.clear();
        queued = 0;
        generation++;
        waitKey = true;
        visible = false;
        state = "等待 H.264 关键帧恢复";
        notifyAll();
    }

    synchronized void offer(byte[] b, long pts, int w, int h) {
        if (done) return;
        boolean key = false, vcl = false, first = false;
        int pos = start(b, 0);
        while (pos < b.length) {
            int header = pos + (b[pos + 2] == 1 ? 3 : 4);
            if (header >= b.length) break;
            int nal = b[header] & 31;
            pos = start(b, header + 1);
            if ((nal == 7 || nal == 8) && pos - header < 65536) {
                byte[] set = csd(b, header, pos), previous = nal == 7 ? sps : pps;
                if (previous != null && !Arrays.equals(previous, set)) discontinuity();
                if (nal == 7) sps = set; else pps = set;
            } else if ((nal == 1 || nal == 5) && header + 1 < pos) {
                key |= nal == 5;
                // first_mb_in_slice = 0 is the one-bit Exp-Golomb code "1".
                first |= (b[header + 1] & 128) != 0;
                vcl = true;
            }
        }
        if (!vcl) return;
        if (first) received++; // one picture start, excluding standalone config and continuation slices
        // Some senders burst one GOP before their first audible / interactive frame.
        // Retain reference pictures during decoder startup; submit all valid output.
        if ((first && queue.size() >= 40) || queued + b.length > 2 * CarSession.MAX) discontinuity();
        if (waitKey && (!key || !first || sps == null || pps == null)) {
            if (sps == null || pps == null) state = "等待视频参数 SPS / PPS";
            dropped++;
            return;
        }
        if (!first) {
            // A sender may split one picture over multiple same-timestamp DLB1 packets.
            Frame last = queue.peekLast();
            if (last == null || last.pts != pts || last.key != key) {
                dropped++;
                discontinuity();
                return;
            }
            byte[] joined = Arrays.copyOf(last.data, last.data.length + b.length);
            System.arraycopy(b, 0, joined, last.data.length, b.length);
            last.data = joined;
        } else {
            if (waitKey) state = "已收到关键帧，正在解码";
            waitKey = false;
            queue.add(new Frame(generation, w, h, pts, key, sps, pps, b));
        }
        queued += b.length;
        notifyAll();
    }

    private synchronized Frame poll() throws InterruptedException {
        if (done) return null;
        if (queue.isEmpty()) {
            boolean inFlight = pending > 0 && System.nanoTime() - lastInputNs < 150000000L;
            wait(inFlight ? 2 : 100);
        }
        Frame f = queue.peekFirst();
        // Short coalescing window for multi-slice senders. Complete access units
        // incur no extra whole frame of latency.
        if (f != null && queue.size() == 1 && System.nanoTime() - f.arrival < 800000L) wait(1);
        f = queue.pollFirst();
        if (f != null) queued -= f.data.length;
        return f;
    }

    private void open(Frame f) throws IOException {
        width = f.w;
        height = f.h;
        MediaFormat format = MediaFormat.createVideoFormat(AVC, width, height);
        format.setByteBuffer("csd-0", ByteBuffer.wrap(f.sps));
        format.setByteBuffer("csd-1", ByteBuffer.wrap(f.pps));
        format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, Math.max(1024 * 1024, f.data.length));
        format.setInteger(MediaFormat.KEY_PRIORITY, 0);
        codec = MediaCodec.createDecoderByType(AVC);
        codecName = codec.getName();
        codec.configure(format, surface, null, 0);
        codec.start();
        planNs = 0;
        try {
            int epoch = f.generation;
            codec.setOnFrameRenderedListener((owner, pts, ns) -> rendered(epoch, ns), callbacks);
            tracking = true;
        } catch (RuntimeException unsupported) {
            tracking = false;
            Log.w(TAG, "Render listener unavailable " + unsupported.getClass().getSimpleName());
        }
        pending = 0;
    }

    private void outputSize(MediaFormat f) {
        int w = f.getInteger(MediaFormat.KEY_WIDTH), h = f.getInteger(MediaFormat.KEY_HEIGHT);
        if (f.containsKey("crop-right") && f.containsKey("crop-left"))
            w = f.getInteger("crop-right") - f.getInteger("crop-left") + 1;
        if (f.containsKey("crop-bottom") && f.containsKey("crop-top"))
            h = f.getInteger("crop-bottom") - f.getInteger("crop-top") + 1;
        if (w > 0 && h > 0 && w <= 4096 && h <= 4096) {
            width = w;
            height = h;
        }
    }

    // De-jitter bursty arrivals. Never hold the first frame or a late frame.
    volatile boolean smooth = true;
    private long planNs, planPts;
    private volatile long plannedNs, plannedPeakNs;
    static long pace(long now, long previous, long stepUs, long limit) {
        if (previous == 0 || stepUs < 4000 || stepUs > 50000 || limit == 0) return now;
        long target = previous + stepUs * 1000L;
        return Math.max(now, Math.min(now + limit, target));
    }
    private void present(int out, long pts) {
        long now = System.nanoTime();
        planNs = pace(now, planNs, pts-planPts, smooth ? 50000000L : 0L);
        planPts = pts;
        long wait = planNs - now;
        plannedNs += wait;
        plannedPeakNs = Math.max(wait, plannedPeakNs);
        codec.releaseOutputBuffer(out, planNs);
    }
    private void drain(int epoch) {
        if (codec == null) return;
        while (!done) {
            int out = codec.dequeueOutputBuffer(info, 0);
            if (out == MediaCodec.INFO_TRY_AGAIN_LATER) break;
            if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) outputSize(codec.getOutputFormat());
            if (out < 0) continue;
            if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                codec.releaseOutputBuffer(out, false);
                continue;
            }
            if (pending > 0) pending--;
            decoded++;
            boolean render = !done && epoch == generation && surface.isValid();
            // Immediate release. SurfaceFlinger decides which buffers reach a refresh.
            // Never cap a moving stream or withhold a decoded reference on backlog.
            // Media PTS starts at one microsecond, unrelated to SurfaceFlinger time.
            if (render) present(out, info.presentationTimeUs);
            else codec.releaseOutputBuffer(out, false);
            if (render) {
                submitted++;
                if (epoch == generation) visible = true;
            } else dropped++;
        }
    }

    private void release() {
        if (codec == null) return;
        try { codec.release(); } catch (RuntimeException ignored) {}
        codec = null;
        pending = 0;
        tracking = false;
    }

    @Override public void run() {
        int epoch = -1;
        long lastPts = -1, lastArrival = 0, sourcePts = 0;
        listener.start();
        callbacks = new Handler(listener.getLooper());
        lastTick = System.nanoTime();
        callbacks.postDelayed(this::report, 1000);
        try {
            while (!done) {
                try {
                    if (epoch != generation) release();
                    drain(epoch);
                    Frame f = poll();
                    if (done || f == null || f.generation != generation) continue;
                    if (epoch != f.generation || codec == null) {
                        if (!f.key) continue;
                        release();
                        epoch = f.generation;
                        open(f);
                        lastPts = -1;
                    }
                    long until = System.nanoTime() + 300000000L;
                    while (!done && epoch == generation) {
                        drain(epoch);
                        int i = codec.dequeueInputBuffer(1500);
                        if (i >= 0) {
                            ByteBuffer buf = codec.getInputBuffer(i);
                            if (buf == null || buf.capacity() < f.data.length)
                                throw new IllegalStateException("AVC buffer");
                            buf.clear();
                            buf.put(f.data);
                            // Use a positive local epoch. Preserve good source spacing,
                            // fall back to elapsed arrival time on zero/backward timestamps.
                            long delta = f.pts - sourcePts;
                            boolean good = f.pts > 0 && sourcePts > 0 && delta > 0 && delta <= 5000000L;
                            if (f.pts <= 0 || (lastPts >= 0 && !good)) ptsFixed++;
                            lastPts = lastPts < 0 ? 1L : lastPts +
                                    (good ? delta : Math.max(1L, (f.arrival - lastArrival) / 1000));
                            sourcePts = f.pts;
                            lastArrival = f.arrival;
                            codec.queueInputBuffer(i, 0, f.data.length, lastPts,
                                    f.key ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0);
                            pending++;
                            lastInputNs = System.nanoTime();
                            break;
                        }
                        if (System.nanoTime() >= until) throw new IOException("AVC stalled");
                    }
                } catch (IOException | RuntimeException ex) {
                    Log.w(TAG, "Decoder reset " + codecName + " " + ex.getClass().getSimpleName());
                    release();
                    synchronized (this) {
                        discontinuity();
                        state = "解码异常 " + ex.getClass().getSimpleName() + "，等待关键帧重试";
                    }
                }
            }
        } catch (InterruptedException ignored) {
        } finally {
            release();
            listener.quitSafely();
        }
    }

    synchronized void finish() {
        done = true;
        queue.clear();
        notifyAll();
        interrupt();
    }
}
