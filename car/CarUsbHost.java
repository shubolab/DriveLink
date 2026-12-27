package io.shubolab.carbridge;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.usb.*;
import android.os.Build;
import android.os.SystemClock;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** A single manually selected phone. No attach filter, auto-switch, driver detach or bus reset. */
public final class CarUsbHost implements Closeable {
    public interface Listener {
        void status(String s); // UI thread
        void connected(InputStream in, OutputStream out) throws Exception; // block on worker until done
    }

    private final Activity activity;
    private final UsbManager usb;
    private final Listener listener;
    private volatile Session active;
    private static final int WINDOW = 16384;

    public CarUsbHost(Activity activity, Listener listener) {
        this.activity = activity;
        this.listener = listener;
        usb = (UsbManager)activity.getSystemService(Context.USB_SERVICE);
    }

    public void start() {
        activity.runOnUiThread(() -> {
            if (active != null || activity.isFinishing() || activity.isDestroyed()) return;
            if (usb == null) { listener.status("车机没有 USB Host 服务"); return; }
            active = new Session();
            active.start();
        });
    }

    @Override public void close() {
        activity.runOnUiThread(() -> {
            Session s = active;
            active = null;
            if (s != null) { s.stopSession(); s.dismiss(); }
        });
    }

    static boolean aoa(int vid, int pid) {
        return vid == 0x18d1 && (pid == 0x2d00 || pid == 0x2d01);
    }

    static boolean eligible(int vid, int pid) {
        return aoa(vid, pid) || (vid == 0x18d1 && pid == 0x4ee7);
    }

    // A second phone can share the same MTP PID. Never probe it to identify it.
    static boolean eligible(UsbDevice d) {
        int vid = d.getVendorId();
        if (eligible(vid, d.getProductId())) return true;
        if (vid != 0x18d1 && vid != 0x2717) return false;
        String model = d.getProductName();
        if (model == null) return false;
        String normalized = model.toLowerCase(Locale.ROOT).replaceAll("[ _-]", "");
        if (!normalized.matches("(xiaomi)?mi8se|xiaomi8se|sirius")) return false;
        for (int i = 0; i < d.getInterfaceCount(); i++) {
            UsbInterface f = d.getInterface(i);
            if (f.getInterfaceClass() == 6 && f.getInterfaceSubclass() == 1
                    && f.getInterfaceProtocol() == 1) return true; // PTP / MTP with standard imaging class
        }
        return false;
    }

    static String inventory(Collection<UsbDevice> devices) {
        StringBuilder text = new StringBuilder("系统可见 ").append(devices.size()).append(" 个 USB 设备");
        int count = 0;
        for (UsbDevice d : devices) {
            if (++count > 5) { text.append(" …"); break; }
            text.append(String.format(Locale.ROOT, " %04x:%04x", d.getVendorId(), d.getProductId()));
        }
        return text.toString();
    }

    // Only an empty DLB1 ping or refresh can safely be repeated after an ambiguous
    // timeout. These 24 bytes fit in one full/high-speed bulk packet. Never retry touch.
    static boolean probe(byte[] b, int off, int n) {
        return n == 24 && b[off]=='D' && b[off+1]=='L' && b[off+2]=='B' && b[off+3]=='1'
                && (b[off+4]==5 || b[off+4]==8)
                && (b[off+20] | b[off+21] | b[off+22] | b[off+23])==0;
    }

    static boolean newNode(String original, String candidate, Set<String> previous) {
        return original.matches("/dev/bus/usb/[0-9]+/[0-9]+")
            && candidate.matches("/dev/bus/usb/[0-9]+/[0-9]+")
            && candidate.startsWith(original.substring(0, original.lastIndexOf('/')+1))
            && !candidate.equals(original) && !previous.contains(candidate);
    }

    static void verifySerial(String actual, String expected) throws IOException {
        if (actual == null || actual.trim().isEmpty() || (expected != null && !expected.equals(actual)))
            throw new IOException("USB 序列号缺失或已改变，已停止");
    }

    static int chunk(int length) {
        int n = Math.min(WINDOW, length);
        return n < WINDOW && n % 64 == 0 ? n-1 : n;
    }

    private final class Session extends Thread {
        private AlertDialog dialog; // UI thread only
        private volatile boolean stopped;

        Session() { super("Car-USB"); }
        void dismiss() { if (dialog != null) { dialog.dismiss(); dialog = null; } }
        void stopSession() { stopped = true; interrupt(); }
        void check() throws IOException {
            if (active != this || stopped) throw new InterruptedIOException("USB 已关闭");
        }
        void status(String text) {
            activity.runOnUiThread(() -> { if (active == this) listener.status(text); });
        }

        @Override public void run() {
            String result = "USB 已断开，可重新选择";
            try {
                List<UsbDevice> list = new ArrayList<>();
                Collection<UsbDevice> all = usb.getDeviceList().values();
                if (all.isEmpty()) throw new IOException("车机未列出 USB 设备，请检查数据口、数据线或系统 USB 限制");
                for (UsbDevice d : all) if (eligible(d)) list.add(d);
                if (list.isEmpty()) throw new IOException(inventory(all)
                        + "\n未识别 8 SE，请检查手机 USB 模式或换用数据口");
                UsbDevice d = choose(list, "仅选择 8 SE，切换会中断该机的 USB 调试");
                String serial = null;
                if (!aoa(d.getVendorId(), d.getProductId())) {
                    UsbDeviceConnection c = open(d);
                    Set<String> previous;
                    try {
                        serial = c.getSerial();
                        verifySerial(serial, null);
                        previous = new HashSet<>(usb.getDeviceList().keySet());
                        switchMode(c);
                    } finally { c.close(); }
                    status("等待同一台 8 SE 重新枚举");
                    UsbDevice next = reenumerate(d.getDeviceName(), previous);
                    d = choose(Collections.singletonList(next), "确认新出现的 USB 配件仍为这台 8 SE");
                }
                UsbDeviceConnection c = open(d);
                try { verifySerial(c.getSerial(), serial); transfer(d, c); }
                finally { c.close(); }
            } catch (Exception e) {
                result = e instanceof IOException ? e.getMessage() : "USB " + e.getClass().getSimpleName();
            } finally {
                stopped = true;
                String message = result;
                activity.runOnUiThread(() -> {
                    dismiss();
                    if (active == this) { active = null; listener.status(message); }
                });
            }
        }

        private UsbDevice choose(List<UsbDevice> list, String title) throws Exception {
            CountDownLatch reply = new CountDownLatch(1);
            UsbDevice[] chosen = new UsbDevice[1];
            String[] labels = new String[list.size()];
            for (int i=0; i<labels.length; i++) {
                UsbDevice d = list.get(i);
                labels[i] = String.format(Locale.ROOT, "%s  %04x:%04x  %s",
                    d.getProductName(), d.getVendorId(), d.getProductId(), d.getDeviceName());
            }
            activity.runOnUiThread(() -> {
                if (active != this || activity.isFinishing() || activity.isDestroyed()) {
                    reply.countDown();
                    return;
                }
                dialog = new AlertDialog.Builder(activity).setTitle(title)
                    .setItems(labels, (dlg, i) -> { chosen[0] = list.get(i); reply.countDown(); })
                    .setNegativeButton("取消", (dlg, i) -> reply.countDown())
                    .setOnCancelListener(dlg -> reply.countDown()).show();
            });
            if (!reply.await(90, TimeUnit.SECONDS) || chosen[0] == null)
                throw new IOException("未选择设备，可重试");
            check();
            return chosen[0];
        }

        private void attached(UsbDevice d) throws IOException {
            check();
            UsbDevice now = usb.getDeviceList().get(d.getDeviceName());
            if (now == null || now.getVendorId() != d.getVendorId() || now.getProductId() != d.getProductId())
                throw new IOException("所选 USB 设备已移除或改变");
        }

        private UsbDeviceConnection open(UsbDevice d) throws Exception {
            attached(d);
            if (!usb.hasPermission(d)) {
                status("请允许车机访问所选 USB 设备");
                String action = activity.getPackageName() + ".USB." + UUID.randomUUID();
                CountDownLatch reply = new CountDownLatch(1);
                BroadcastReceiver receiver = new BroadcastReceiver() {
                    @Override public void onReceive(Context ctx, Intent i) {
                        if (action.equals(i.getAction())) reply.countDown();
                    }
                };
                IntentFilter filter = new IntentFilter(action);
                if (Build.VERSION.SDK_INT >= 33)
                    activity.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
                else activity.registerReceiver(receiver, filter);
                PendingIntent pi = null;
                try {
                    pi = PendingIntent.getBroadcast(activity, 0, new Intent(action).setPackage(activity.getPackageName()),
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_ONE_SHOT);
                    attached(d);
                    usb.requestPermission(d, pi);
                    if (!reply.await(90, TimeUnit.SECONDS)) throw new IOException("USB 授权超时");
                } finally {
                    if (pi != null) pi.cancel();
                    activity.unregisterReceiver(receiver);
                }
            }
            // Never trust broadcast extras or reuse a grant from before re-enumeration.
            attached(d);
            if (!usb.hasPermission(d)) throw new IOException("USB 未授权，可重试");
            UsbDeviceConnection c = usb.openDevice(d);
            if (c == null) throw new IOException("USB 打开失败");
            return c;
        }

        private void switchMode(UsbDeviceConnection c) throws IOException {
            check();
            byte[] v = new byte[2];
            if (c.controlTransfer(0xc0, 51, 0, 0, v, 2, 1500) != 2 || v[1] != 0 || (v[0] != 1 && v[0] != 2))
                throw new IOException("设备未返回 AOA 1 或 2");
            String[] labels = {"DriveLink","Bridge","Local display bridge","1.0","","DriveLink-Car-1"};
            for (int i=0; i<labels.length; i++) {
                if (labels[i].isEmpty()) continue;
                check();
                byte[] data = (labels[i] + "\0").getBytes(StandardCharsets.UTF_8);
                if (c.controlTransfer(0x40, 52, 0, i, data, data.length, 1200) != data.length)
                    throw new IOException("AOA 标识发送失败");
            }
            check();
            // A phone may detach before acknowledging START. Never send it twice.
            c.controlTransfer(0x40, 53, 0, 0, null, 0, 1500);
        }

        private UsbDevice reenumerate(String original, Set<String> previous) throws Exception {
            long until = SystemClock.elapsedRealtime() + 15000;
            while (SystemClock.elapsedRealtime() < until) {
                check();
                Map<String,UsbDevice> all = usb.getDeviceList();
                UsbDevice found = null;
                if (!all.containsKey(original)) for (UsbDevice d : all.values()) {
                    if (!aoa(d.getVendorId(), d.getProductId()) ||
                        !newNode(original, d.getDeviceName(), previous)) continue;
                    if (found != null) throw new IOException("新出现多个 AOA 设备，请重新选择");
                    found = d;
                }
                if (found != null) return found;
                Thread.sleep(250);
            }
            throw new IOException("15 秒内未发现同总线的新 AOA 设备，请核对 8 SE 配件提示并重新选择\n"
                    + inventory(usb.getDeviceList().values()));
        }

        private void transfer(UsbDevice d, UsbDeviceConnection c) throws Exception {
            UsbInterface iface = null;
            for (int i=0; i<d.getInterfaceCount(); i++) {
                UsbInterface f = d.getInterface(i);
                if (f.getInterfaceClass()!=255 || f.getInterfaceSubclass()!=255 ||
                    f.getInterfaceProtocol()!=0 || f.getAlternateSetting()!=0) continue;
                if (iface != null) throw new IOException("多个 AOA 接口");
                iface = f;
            }
            if (iface == null || iface.getEndpointCount()!=2) throw new IOException("缺少 AOA 双向端点");
            UsbEndpoint a = iface.getEndpoint(0), b = iface.getEndpoint(1);
            if (a.getType()!=UsbConstants.USB_ENDPOINT_XFER_BULK ||
                b.getType()!=UsbConstants.USB_ENDPOINT_XFER_BULK || a.getDirection()==b.getDirection())
                throw new IOException("非 AOA bulk 端点");
            final UsbEndpoint in = a.getDirection()==UsbConstants.USB_DIR_IN ? a : b;
            final UsbEndpoint out = in==a ? b : a;
            attached(d);
            if (!c.claimInterface(iface, false)) throw new IOException("AOA 接口已占用或不可用");
            final Object writeLock = new Object();
            final AtomicBoolean ready = new AtomicBoolean();
            try {
                status("AOA 已连接，等待视频");
                InputStream source = new InputStream() {
                    @Override public int read() throws IOException {
                        byte[] one = new byte[1]; read(one, 0, 1); return one[0]&255;
                    }
                    @Override public int read(byte[] buf, int off, int n) throws IOException {
                        if (n==0) return 0;
                        int errors = 0, zeroes = 0;
                        while (true) {
                            check();
                            long t = SystemClock.elapsedRealtime();
                            int count = c.bulkTransfer(in, buf, off, Math.min(n,WINDOW), 500);
                            if (count>0) { ready.set(true); return count; }
                            attached(d);
                            // Some accessory drivers terminate an exact 16 KiB write with a ZLP.
                            if (count==0 && ++zeroes>=8) throw new IOException("USB 连续返回空传输");
                            if (count==0 || SystemClock.elapsedRealtime()-t >= 400) errors = 0;
                            else if (++errors >= 3) throw new IOException("USB 读取失败");
                        }
                    }
                    @Override public void close() { stopSession(); }
                };
                OutputStream sink = new OutputStream() {
                    @Override public void write(int value) throws IOException { write(new byte[]{(byte)value}); }
                    @Override public void write(byte[] buf, int off, int n) throws IOException {
                        if (off<0 || n<0 || n>buf.length-off) throw new IndexOutOfBoundsException();
                        synchronized (writeLock) {
                            // On first use, 8 SE may still be showing its permission prompt.
                            // Until the app opens the accessory, an OUT request can time out.
                            long deadline = SystemClock.elapsedRealtime() + 90000;
                            boolean canWait = !ready.get() && probe(buf, off, n);
                            while (n>0) {
                                check();
                                int len = chunk(n);
                                long before = SystemClock.elapsedRealtime();
                                int sent = c.bulkTransfer(out, buf, off, len, 1200);
                                long now = SystemClock.elapsedRealtime();
                                if (sent<=0 && canWait && now-before>=1000 && now<deadline) {
                                    attached(d);
                                    // Allow one last attempt if META arrived mid-timeout.
                                    canWait = !ready.get();
                                    continue;
                                }
                                if (sent<=0 || sent>len) { stopSession(); throw new IOException("USB 写入失败"); }
                                ready.set(true);
                                canWait = false;
                                n -= sent;
                                off += sent;
                            }
                        }
                    }
                    @Override public void close() { stopSession(); }
                };
                listener.connected(new BufferedInputStream(source, WINDOW), sink);
            } finally {
                stopped = true;
                synchronized (writeLock) { c.releaseInterface(iface); }
            }
        }
    }
}
