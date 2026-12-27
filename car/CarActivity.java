package io.shubolab.carbridge;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/** USB host display. Only touches inside the visible video rectangle are forwarded. */
public final class CarActivity extends Activity implements SurfaceHolder.Callback {
    private FrameLayout root;
    private SurfaceView screen;
    private LinearLayout welcome;
    private TextView hint, details, controls;
    private Button connect;
    private volatile Surface surface;
    private volatile HostEvents events;
    private CarUsbHost host;
    private CarSession session;
    private boolean sound, diagnostics, smooth = true;
    private int active = -1, lastX, lastY, width = 1280, height = 720;

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private TextView label(String text, int size, int color) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextSize(size);
        v.setTextColor(color);
        v.setGravity(Gravity.CENTER);
        return v;
    }

    private void pill(View v, int color) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(12));
        v.setBackground(bg);
        v.setPadding(dp(16), dp(10), dp(16), dp(10));
    }

    private void immersive() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus) immersive();
    }

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        immersive();
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        screen = new SurfaceView(this);
        screen.getHolder().addCallback(this);
        screen.setOnTouchListener((v, e) -> touch(e));
        root.addView(screen, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        root.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> fit());

        welcome = new LinearLayout(this);
        welcome.setOrientation(LinearLayout.VERTICAL);
        welcome.setGravity(Gravity.CENTER);
        welcome.setBackgroundColor(0xFF0B1721);
        welcome.addView(label("DriveLink", 34, Color.WHITE));
        hint = label("请用数据线连接桥接手机，然后选择 USB 设备", 17, 0xFFB6CEDA);
        hint.setPadding(dp(18), dp(10), dp(18), dp(24));
        welcome.addView(hint);
        connect = new Button(this);
        connect.setText("选择 USB 设备");
        connect.setTextColor(0xFF0A282B);
        connect.setTextSize(18);
        pill(connect, 0xFF63E3D5);
        connect.setOnClickListener(v -> choose());
        welcome.addView(connect);
        root.addView(welcome, new FrameLayout.LayoutParams(-1, -1));
        details = label("", 13, Color.WHITE);
        details.setVisibility(View.GONE);
        pill(details, 0xCC0B1721);
        root.addView(details, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START));
        controls = label("•••", 18, Color.WHITE);
        controls.setContentDescription("声音、状态和断开连接");
        controls.setOnClickListener(v -> menu());
        pill(controls, 0x990B1721);
        root.addView(controls, new FrameLayout.LayoutParams(dp(58), dp(46), Gravity.TOP | Gravity.END));
        setContentView(root);
    }

    private void menu() {
        cancelGesture();
        PopupMenu menu = new PopupMenu(this, controls);
        menu.getMenu().add(0, 1, 0, sound ? "关闭声音" : "开启声音");
        menu.getMenu().add(0, 2, 1, diagnostics ? "隐藏状态" : "显示状态");
        menu.getMenu().add(0, 5, 2, smooth ? "切换到低延迟" : "切换到平滑显示");
        menu.getMenu().add(0, 3, 3, "断开 USB").setEnabled(host != null);
        menu.getMenu().add(0, 4, 4, "退出");
        menu.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 1:
                    sound = !sound;
                    if (session != null) session.audio.enable(sound);
                    break;
                case 2:
                    diagnostics = !diagnostics;
                    break;
                case 5:
                    smooth = !smooth;
                    if (session != null) session.video.smooth = smooth;
                    break;
                case 3:
                    disconnect("已断开，可重新选择 USB 设备");
                    break;
                case 4:
                    finish();
                    break;
            }
            refresh();
            return true;
        });
        menu.show();
    }

    private void fit() {
        int w = root.getWidth(), h = root.getHeight();
        if (w == 0 || h == 0) return;
        float scale = Math.min((float) w / width, (float) h / height);
        w = Math.round(width * scale);
        h = Math.round(height * scale);
        FrameLayout.LayoutParams p = (FrameLayout.LayoutParams) screen.getLayoutParams();
        if (p.width == w && p.height == h) return;
        cancelGesture();
        p.width = w;
        p.height = h;
        screen.setLayoutParams(p);
    }

    private static int norm(float p, int edge) {
        return Math.min(1000000, Math.max(0, Math.round(1000000f * p / Math.max(1, edge - 1))));
    }

    private void cancelGesture() {
        if (active != -1 && session != null) session.touch(3, lastX, lastY);
        active = -1;
    }

    private boolean touch(MotionEvent e) {
        if (session == null || !session.video.visible) {
            cancelGesture();
            return false;
        }
        int a = e.getActionMasked();
        if (a == MotionEvent.ACTION_CANCEL) {
            cancelGesture();
            return true;
        }
        if (a == MotionEvent.ACTION_DOWN) active = e.getPointerId(0);
        int i = e.findPointerIndex(active);
        if (i < 0 || a == MotionEvent.ACTION_POINTER_DOWN) return true;
        if (a == MotionEvent.ACTION_POINTER_UP) {
            if (i != e.getActionIndex()) return true;
            a = MotionEvent.ACTION_UP;
        }
        if (a > MotionEvent.ACTION_MOVE) return true;
        lastX = norm(e.getX(i), screen.getWidth());
        lastY = norm(e.getY(i), screen.getHeight());
        session.touch(a, lastX, lastY);
        if (a == MotionEvent.ACTION_UP) active = -1;
        return true;
    }

    private void choose() {
        if (session != null || surface == null || !surface.isValid()) return;
        if (host == null) {
            events = new HostEvents();
            host = new CarUsbHost(this, events);
        }
        host.start();
    }

    private final class HostEvents implements CarUsbHost.Listener {
        @Override public void status(String message) {
            runOnUiThread(() -> {
                if (events == this && session == null) hint.setText(message);
            });
        }

        @Override public void connected(InputStream in, OutputStream out) throws Exception {
            Surface target = surface;
            if (events != this || target == null || !target.isValid()) throw new IOException("Surface unavailable");
            CarSession next = new CarSession(target, in, out);
            runOnUiThread(() -> {
                if (events != this || target != surface || !target.isValid()) {
                    next.close();
                    return;
                }
                session = next;
                next.video.smooth = smooth;
                next.audio.enable(sound);
                refresh();
            });
            try {
                next.receive();
            } finally {
                next.close();
                runOnUiThread(() -> {
                    if (session == next) reset("USB 会话已结束");
                });
            }
        }
    }

    private void refresh() {
        root.removeCallbacks(refreshLater);
        CarSession s = session;
        boolean visible = s != null && s.video.visible;
        if (!visible) cancelGesture();
        welcome.setVisibility(visible ? View.GONE : View.VISIBLE);
        connect.setVisibility(s == null ? View.VISIBLE : View.GONE);
        details.setVisibility(diagnostics ? View.VISIBLE : View.GONE);
        if (s == null) {
            details.setText(sound ? "声音已开启" : "静音");
            return;
        }
        if (width != s.video.width || height != s.video.height) {
            width = s.video.width;
            height = s.video.height;
            fit();
        }
        if (!visible) hint.setText(s.video.state);
        if (diagnostics) details.setText((smooth ? "平滑　" : "低延迟　") + s.stats());
        root.postDelayed(refreshLater, visible ? 500 : 80);
    }

    private final Runnable refreshLater = this::refresh;

    private void reset(String message) {
        cancelGesture();
        if (session != null) session.close();
        session = null;
        hint.setText(message);
        refresh();
    }

    private void disconnect(String message) {
        events = null;
        if (host != null) host.close();
        host = null;
        reset(message);
    }

    @Override public void surfaceCreated(SurfaceHolder holder) {
        surface = holder.getSurface();
        connect.setEnabled(true);
    }

    @Override public void surfaceChanged(SurfaceHolder holder, int format, int w, int h) {}

    @Override public void surfaceDestroyed(SurfaceHolder holder) {
        surface = null;
        connect.setEnabled(false);
        if (session != null) disconnect("画面已关闭，请重新连接");
    }

    @Override protected void onPause() {
        cancelGesture();
        super.onPause();
    }

    @Override protected void onDestroy() {
        disconnect("已退出");
        super.onDestroy();
    }
}
