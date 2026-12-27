package io.shubolab.bridge;

import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaFormat;
import android.media.projection.MediaProjection;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.view.Surface;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * One authorised capture interval. The foreground service owns the grant, the
 * projection callback, and the decision to allow capture. Stop on loss of
 * DiPlay foreground or rotation. Recreate on re-entry on Android 13 only.
 */
public final class MirrorVideo implements AutoCloseable {
    static final int W = 1280, H = 720, FPS = 30;
    private static final String AVC = MediaFormat.MIMETYPE_VIDEO_AVC;
    private static final String TAG = "MirrorVideo";
    private final MediaProjection projection;
    private final BridgeWire wire;
    private final Consumer<String> onError;
    private final AtomicBoolean sync = new AtomicBoolean(true);
    private volatile boolean closed;
    private Thread reader;
    private MediaCodec codec;
    private VirtualDisplay display;
    private Surface input;
    private boolean started;

    public MirrorVideo(MediaProjection projection, BridgeWire wire, Consumer<String> onError) {
        this.projection = projection;
        this.wire = wire;
        this.onError = onError;
    }

    /** Android 12L+ mirror fit, in output pixels. Right and bottom are exclusive. */
    public static int[] content(int width, int height) {
        if (width <= 0 || height <= 0) throw new IllegalArgumentException("无效屏幕尺寸");
        int w = W, h = H;
        if ((long) width * H >= (long) height * W)
            h = Math.max(1, (int) ((long) W * height / width));
        else
            w = Math.max(1, (int) ((long) H * width / height));
        int x = (W - w) / 2, y = (H - h) / 2;
        return new int[] {x, y, x + w, y + h};
    }

    private static String encoderName() throws IOException {
        for (MediaCodecInfo info : new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()) {
            if (!info.isEncoder() || !info.isHardwareAccelerated() || info.isAlias()) continue;
            for (String type : info.getSupportedTypes()) {
                if (!AVC.equalsIgnoreCase(type)) continue;
                MediaCodecInfo.CodecCapabilities caps = info.getCapabilitiesForType(type);
                if (!caps.getVideoCapabilities().areSizeAndRateSupported(W, H, FPS)) continue;
                for (int c : caps.colorFormats)
                    if (c == MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface) return info.getName();
            }
        }
        throw new IOException("未找到支持 1280×720 @30 Surface 输入的硬件 H.264 编码器");
    }

    public void start(int width, int height, int dpi) throws Exception {
        if (reader != null || closed) throw new IllegalStateException("编码器已启动或关闭");
        if (Build.VERSION.SDK_INT < 32) throw new IOException("等比录屏需要 Android 12L 及以上版本");
        int[] rect = content(width, height);
        if (dpi < 1) throw new IllegalArgumentException("无效屏幕密度");
        try {
            String name = encoderName();
            MediaFormat f = MediaFormat.createVideoFormat(AVC, W, H);
            f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
            f.setInteger(MediaFormat.KEY_BIT_RATE, 6000000);
            f.setInteger(MediaFormat.KEY_FRAME_RATE, FPS);
            f.setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, FPS);
            f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
            f.setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0);
            f.setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 200000L);
            codec = MediaCodec.createByCodecName(name);
            codec.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            input = codec.createInputSurface();
            codec.start();
            started = true;
            // Use output dimensions also for the virtual display. Android 12L+
            // centers the physical display in this surface, including its bars.
            display = projection.createVirtualDisplay("DriveLink-DiPlay", W, H, dpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, input, null, null);
            if (display == null) throw new IOException("创建投屏显示失败");
            wire.format(W, H);
            Log.i(TAG, name + " 1280x720 30fps cap; input " + width + "x" + height
                    + " offset " + rect[0] + "," + rect[1]);
            reader = new Thread(this::drain, "DiPlay-AVC");
            reader.start();
        } catch (Exception ex) {
            closed = true;
            release();
            throw ex;
        }
    }

    /** May be called on a USB reader or a queue overflow callback. */
    public void requestKey() {
        if (!closed) sync.set(true);
    }

    private void drain() {
        String error = null;
        try {
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            Output out = new Output(wire);
            long lastFrame = System.nanoTime(), start = lastFrame, lastRequest = 0;
            while (!closed) {
                long now = System.nanoTime();
                if (sync.get() && (lastRequest == 0 || now - lastRequest > 250000000L)) {
                    sync.set(false);
                    lastRequest = now;
                    Bundle b = new Bundle();
                    b.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
                    codec.setParameters(b);
                    // An idle UI may have produced its last buffer long before
                    // USB was attached. Reattach to retrigger a composite.
                    if (now - lastFrame > 500000000L && !closed) {
                        display.setSurface(null);
                        if (!closed) display.setSurface(input);
                    }
                }
                if (!out.live && now - start > 5000000000L)
                    throw new IOException("未收到完整的 H.264 SPS、PPS 和首个 IDR");
                int idx = codec.dequeueOutputBuffer(info, 15000);
                if (closed) break;
                if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat format = codec.getOutputFormat();
                    for (String k : new String[] {"csd-0", "csd-1"}) {
                        ByteBuffer data = format.getByteBuffer(k);
                        if (data != null) send(out, data.duplicate(), 0);
                    }
                } else if (idx >= 0) {
                    try {
                        if ((info.flags & MediaCodec.BUFFER_FLAG_PARTIAL_FRAME) != 0)
                            throw new IOException("硬件编码器输出了不完整帧");
                        if (info.size > 0) {
                            ByteBuffer data = codec.getOutputBuffer(idx);
                            if (data == null) throw new IOException("未取得编码缓冲区");
                            data.limit(info.offset + info.size).position(info.offset);
                            send(out, data, info.presentationTimeUs);
                            lastFrame = System.nanoTime();
                        }
                        if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0)
                            throw new IOException("硬件编码已停止");
                    } finally {
                        codec.releaseOutputBuffer(idx, false);
                    }
                }
            }
        } catch (Exception ex) {
            if (!closed) {
                error = "H.264 编码中断 · " + ex.getClass().getSimpleName() + " " + ex.getMessage();
                Log.e(TAG, error, ex);
            }
        } finally {
            release();
        }
        if (error != null && !closed) onError.accept(error);
    }

    private void send(Output out, ByteBuffer data, long pts) throws IOException {
        if (closed || !data.hasRemaining()) return;
        if (data.remaining() > BridgeWire.MAX - 4) throw new IOException("H.264 帧过大");
        byte[] sample = new byte[data.remaining()];
        data.get(sample);
        synchronized (wire) {
            if (!closed) out.packet(sample, pts);
        }
    }

    // Configuration may arrive in csd-0/1, BUFFER_FLAG_CODEC_CONFIG or in-band.
    // BridgeWire stores the actual SPS/PPS and sends them before a late peer's IDR.
    static final class Output {
        final BridgeWire wire;
        boolean sps, pps, live;
        Output(BridgeWire wire) { this.wire = wire; }

        void packet(byte[] sample, long pts) throws IOException {
            byte[] a = BridgeWire.annex(sample, sample.length);
            if (a == null) throw new IOException("无效的 AVC 数据");
            boolean idr = false, delta = false, config = false;
            for (int i = 0; i + 3 < a.length; i++) {
                if (a[i] != 0 || a[i+1] != 0 || a[i+2] != 1) continue;
                int nal = a[i+3] & 31;
                if (nal == 7) config = sps = true;
                if (nal == 8) config = pps = true;
                if (nal == 5) idr = true;
                if (nal == 1) delta = true;
                i += 3;
            }
            if (idr && !(sps && pps)) throw new IOException("IDR 缺少 SPS 或 PPS");
            if (idr) live = true;
            if (config || (live && (idr || delta))) wire.video(a, a.length, pts);
        }
    }

    @Override public void close() {
        closed = true;
        // Serialize with send(), flush pending access units and require a new IDR.
        // The codec owner releases its surfaces without draining the last GOP.
        synchronized (wire) { wire.reset(); }
        if (reader != null && reader != Thread.currentThread()) {
            try { reader.join(350); }
            catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
        }
    }

    private void release() {
        if (display != null) try { display.release(); } catch (RuntimeException ignored) {}
        if (started) try { codec.stop(); } catch (RuntimeException ignored) {}
        if (codec != null) try { codec.release(); } catch (RuntimeException ignored) {}
        if (input != null) try { input.release(); } catch (RuntimeException ignored) {}
    }
}
