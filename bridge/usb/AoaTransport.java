package io.shubolab.bridge;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.usb.UsbAccessory;
import android.hardware.usb.UsbManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;

import java.io.Closeable;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.atomic.AtomicBoolean;

/** AOA accessory side. Own one instance for the lifetime of the bridge, not its Surface. */
public final class AoaTransport implements Closeable {
    public interface Listener {
        /** Runs on a worker. Keep the callback alive until the session ends. */
        void connected(InputStream in, OutputStream out) throws Exception;
        /** Runs on the main thread. */
        void status(String s);
    }

    private final Context app;
    private final String permissionAction;
    private final UsbManager manager;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private boolean started, registered, permissionRequested;
    private UsbAccessory current;
    private Session session;
    private String lastStatus;
    private long retryAt;
    private final Runnable poll = this::check;
    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (!started) return;
            if (UsbManager.ACTION_USB_ACCESSORY_DETACHED.equals(i.getAction())) {
                UsbAccessory removed = i.getParcelableExtra(UsbManager.EXTRA_ACCESSORY);
                if (removed == null || removed.equals(current)) {
                    unplug();
                    status("AOA disconnected");
                    schedule(600);
                    return;
                }
            }
            // Re-query UsbManager, never rely on permission extras.
            schedule(100);
        }
    };

    public AoaTransport(Activity a, Listener l) {
        app = a.getApplicationContext();
        permissionAction = app.getPackageName() + ".USB_ACCESSORY_PERMISSION";
        manager = (UsbManager) app.getSystemService(Context.USB_SERVICE);
        listener = l;
    }

    public void start() {
        if (Looper.myLooper() != main.getLooper()) { main.post(this::start); return; }
        if (started) return;
        started = true;
        if (manager == null) { status("USB service unavailable"); return; }
        IntentFilter filter = new IntentFilter(permissionAction);
        filter.addAction(UsbManager.ACTION_USB_ACCESSORY_ATTACHED);
        filter.addAction(UsbManager.ACTION_USB_ACCESSORY_DETACHED);
        if (Build.VERSION.SDK_INT >= 33)
            app.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
        else app.registerReceiver(receiver, filter);
        registered = true;
        check();
    }

    private void schedule(long delayMs) {
        main.removeCallbacks(poll);
        if (started) main.postDelayed(poll, delayMs);
    }

    private void status(String s) {
        if (!started || s.equals(lastStatus)) return;
        lastStatus = s;
        listener.status(s);
    }

    private void check() {
        if (!started) return;
        schedule(1500);
        try {
            UsbAccessory[] list = manager.getAccessoryList();
            UsbAccessory target = null;
            if (list != null) for (UsbAccessory a : list) {
                if ("DriveLink".equals(a.getManufacturer()) &&
                    "Bridge".equals(a.getModel()) && "1.0".equals(a.getVersion())) {
                    target = a;
                    break;
                }
            }
            if (target == null) {
                if (current != null) unplug();
                status("Waiting for DriveLink AOA");
                return;
            }
            if (!target.equals(current)) { unplug(); current = target; }
            if (!manager.hasPermission(target)) {
                if (session != null) { session.stop(); session = null; }
                if (!permissionRequested) {
                    PendingIntent pi = PendingIntent.getBroadcast(app, 61,
                        new Intent(permissionAction).setPackage(app.getPackageName()),
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                    manager.requestPermission(target, pi);
                    permissionRequested = true;
                }
                status("Allow USB accessory access on this phone");
                return;
            }
            permissionRequested = false;
            if (session == null && android.os.SystemClock.elapsedRealtime() >= retryAt) {
                session = new Session(target);
                session.thread.start();
            }
        } catch (RuntimeException e) { status("AOA: " + e.getClass().getSimpleName()); }
    }

    private void unplug() {
        current = null;
        permissionRequested = false;
        retryAt = 0;
        if (session != null) { session.stop(); session = null; }
    }

    @Override public void close() {
        if (Looper.myLooper() != main.getLooper()) { main.post(this::close); return; }
        started = false;
        main.removeCallbacks(poll);
        if (registered) { app.unregisterReceiver(receiver); registered = false; }
        unplug();
        lastStatus = null;
    }

    private final class Session implements Runnable {
        final Thread thread = new Thread(this, "AOA-session");
        final UsbAccessory target;
        final AtomicBoolean stopped = new AtomicBoolean();
        volatile ParcelFileDescriptor descriptor;
        Session(UsbAccessory t) { target = t; }

        void stop() {
            if (!stopped.compareAndSet(false, true)) return;
            ParcelFileDescriptor p = descriptor;
            if (p != null) try { p.close(); } catch (IOException ignored) {}
            if (Thread.currentThread() != thread) thread.interrupt();
        }

        @Override public void run() {
            String end = "AOA session ended";
            try (ParcelFileDescriptor p = manager.openAccessory(target)) {
                if (p == null) throw new IOException("openAccessory returned null");
                descriptor = p;
                if (stopped.get()) return;
                main.post(() -> { if (session == this) status("AOA connected"); });
                // One shared descriptor. Do not close either direction independently.
                InputStream src = new FileInputStream(p.getFileDescriptor());
                OutputStream dst = new FileOutputStream(p.getFileDescriptor());
                listener.connected(new AccessoryInput(src, this::stop),
                                   new AccessoryOutput(dst, this::stop));
            } catch (Exception e) {
                end = "AOA " + e.getClass().getSimpleName() + ": " + e.getMessage();
            } finally {
                descriptor = null;
                stopped.set(true);
                final String message = end;
                main.post(() -> {
                    if (session != this) return;
                    session = null;
                    retryAt = android.os.SystemClock.elapsedRealtime() + 800;
                    status(message);
                    schedule(900);
                });
            }
        }
    }

    // Android drops unused bytes from a short accessory read. Always fetch the entire
    // transfer first and present an ordinary buffered byte stream to the frame parser.
    static final class AccessoryInput extends InputStream {
        final InputStream raw;
        final Runnable shutdown;
        final byte[] buf = new byte[16384];
        int next, limit;
        AccessoryInput(InputStream r, Runnable f) { raw = r; shutdown = f; }
        private boolean fill() throws IOException {
            if (next < limit) return true;
            next = 0;
            do { limit = raw.read(buf, 0, buf.length); } while (limit == 0);
            return limit > 0;
        }
        @Override public int read() throws IOException {
            return fill() ? (buf[next++] & 255) : -1;
        }
        @Override public int read(byte[] b, int off, int n) throws IOException {
            if (off < 0 || n < 0 || n > b.length - off) throw new IndexOutOfBoundsException();
            if (n == 0) return 0;
            if (!fill()) return -1;
            int take = Math.min(n, limit-next);
            System.arraycopy(buf, next, b, off, take);
            next += take;
            return take;
        }
        @Override public int available() { return Math.max(0, limit-next); }
        @Override public void close() { shutdown.run(); }
    }

    static final class AccessoryOutput extends OutputStream {
        final OutputStream raw;
        final Runnable shutdown;
        AccessoryOutput(OutputStream r, Runnable f) { raw = r; shutdown = f; }
        @Override public synchronized void write(int value) throws IOException { raw.write(value); }
        @Override public synchronized void write(byte[] b, int off, int n) throws IOException {
            if (off < 0 || n < 0 || n > b.length - off) throw new IndexOutOfBoundsException();
            while (n > 0) {
                int size = Math.min(16384, n);
                // End partial transfers on a short USB packet, including full-speed devices.
                if (size < 16384 && size % 64 == 0) size--;
                raw.write(b, off, size);
                off += size;
                n -= size;
            }
        }
        @Override public synchronized void flush() throws IOException { raw.flush(); }
        @Override public void close() { shutdown.run(); }
    }
}
