package io.shubolab.bridge;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.app.KeyguardManager;
import android.content.Intent;
import android.graphics.Insets;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.Region;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.Display;
import android.view.MotionEvent;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.WindowMetrics;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.List;

/** Main-thread only. Inspect window metadata, never text or descendants.
 * Android does not expose an atomic gesture-to-window binding. Revalidate at release,
 * bound every stroke and never retry or enqueue a gesture behind another one. */
public final class DiTouch extends AccessibilityService {
    private static final String TARGET = "com.shihab.diplay";
    private static DiTouch service;
    private static Runnable onLoss;
    private Scope current;
    private Path stroke;
    private int x0, y0, points;
    private boolean moved, busy, tapOnly;
    private long downMs, holdUntil;

    private static final class Scope {
        final int id, width, height, rotation;
        final Rect safe;
        final Region taps;
        Scope(int id, int width, int height, int rotation, Rect safe, Region taps) {
            this.id = id; this.width = width; this.height = height;
            this.rotation = rotation; this.safe = safe; this.taps = taps;
        }
        boolean matches(Scope b) {
            return b != null && b.id == id && b.width == width && b.height == height
                    && b.rotation == rotation && safe.equals(b.safe);
        }
    }

    public static boolean connected() { return service != null; }

    public static void watch(Runnable callback) {
        reset();
        onLoss = callback;
    }

    public static void reset() {
        if (service != null) {
            service.current = null;
            service.stroke = null;
        }
    }

    @Override protected void onServiceConnected() {
        super.onServiceConnected();
        service = this;
    }

    private void lost() {
        if (service != this) return;
        reset();
        holdUntil = SystemClock.uptimeMillis() + 200;
        if (onLoss != null) onLoss.run();
    }

    private void disconnect() {
        if (service != this) return;
        reset();
        service = null;
        if (onLoss != null) onLoss.run();
    }

    @Override public void onInterrupt() { lost(); }
    @Override public boolean onUnbind(Intent intent) { disconnect(); return super.onUnbind(intent); }
    @Override public void onDestroy() { disconnect(); super.onDestroy(); }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        if (service != this || onLoss == null || current == null) return;
        if (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                && !TARGET.equals(event.getPackageName())) {
            lost();
            return;
        }
        if (!current.matches(check())) lost();
    }

    public static boolean allowed() {
        DiTouch s = service;
        if (s == null) return false;
        Scope next = s.check();
        if (next == null || (s.current != null && !s.current.matches(next))) {
            reset();
            return false;
        }
        s.current = next;
        return true;
    }

    private Scope check() {
        if (Build.VERSION.SDK_INT < 33 || SystemClock.uptimeMillis() < holdUntil) return null;
        try {
            KeyguardManager keyguard = getSystemService(KeyguardManager.class);
            if (keyguard.isDeviceLocked() || keyguard.isKeyguardLocked()
                    || !getSystemService(PowerManager.class).isInteractive()
                    || getSystemService(AccessibilityManager.class).isTouchExplorationEnabled()
                    || getMagnificationController().getScale() > 1f) return null;
            Display d = getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
            if (d == null || d.getState() != Display.STATE_ON) return null;
            WindowMetrics metrics = getSystemService(WindowManager.class).getMaximumWindowMetrics();
            Rect full = metrics.getBounds();
            if (full.left != 0 || full.top != 0 || full.isEmpty()) return null;
            WindowInsets wi = metrics.getWindowInsets();
            Insets bars = wi.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars()
                    | WindowInsets.Type.displayCutout());
            Rect work = new Rect(full);
            work.inset(bars);
            if (work.isEmpty() || work.width() < full.width()*0.7
                    || work.height() < full.height()*0.7) return null;

            List<AccessibilityWindowInfo> windows = getWindows();
            AccessibilityWindowInfo active = null;
            for (AccessibilityWindowInfo w : windows) {
                if (w.getDisplayId() != Display.DEFAULT_DISPLAY) continue;
                if (w.isActive() || w.isFocused()) {
                    if (active != null || !w.isActive() || !w.isFocused()
                            || w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION
                            || w.getParent() != null || w.getChildCount() != 0
                            || w.isInPictureInPictureMode()) return null;
                    active = w;
                }
            }
            if (active == null) return null;
            AccessibilityNodeInfo root = active.getRoot(0); // no descendant prefetch
            if (root == null || !TARGET.equals(root.getPackageName())
                    || root.getWindowId() != active.getId()) return null;
            Region visible = new Region();
            active.getRegionInScreen(visible);
            Region missing = new Region(work);
            if (missing.op(visible, Region.Op.DIFFERENCE)) return null;
            // DiPlay is immersive. A stationary tap on the lower dock is distinct from
            // a system swipe. Retain cutout, status bar and physical-edge exclusions.
            Rect tapBounds = new Rect(work);
            tapBounds.left = Math.max(tapBounds.left,24);
            tapBounds.right = Math.min(tapBounds.right,full.right-24);
            tapBounds.bottom = full.bottom - Math.max(24, wi.getInsetsIgnoringVisibility(
                    WindowInsets.Type.displayCutout()).bottom);
            visible.op(tapBounds, Region.Op.INTERSECT);
            for (AccessibilityWindowInfo w : windows) {
                if (w == active || w.getDisplayId() != Display.DEFAULT_DISPLAY
                        || w.getLayer() < active.getLayer()) continue;
                // Only tolerate non-intersecting system strips outside the usable area.
                Rect bounds = new Rect();
                w.getBoundsInScreen(bounds);
                if (w.getType() != AccessibilityWindowInfo.TYPE_SYSTEM
                        || Rect.intersects(work, bounds)) return null;
                visible.op(bounds, Region.Op.DIFFERENCE);
            }
            Rect safe = new Rect(full);
            safe.inset(wi.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars()
                    | WindowInsets.Type.displayCutout() | WindowInsets.Type.systemGestures()));
            return safe.isEmpty() ? null :
                    new Scope(active.getId(), full.width(), full.height(), d.getRotation(), safe, visible);
        } catch (RuntimeException unavailable) {
            return null;
        }
    }

    public static void touch(int action, int x, int y, int width, int height) {
        DiTouch s = service;
        if (s == null || onLoss == null || s.busy) return;
        if (action == MotionEvent.ACTION_CANCEL) { s.stroke = null; return; }
        if (action == MotionEvent.ACTION_DOWN) {
            if (s.stroke != null || !allowed()) { s.stroke = null; return; }
        } else if (s.stroke == null) return;
        Scope sc = s.current;
        if (sc == null || width != sc.width || height != sc.height || (!sc.safe.contains(x,y) && !sc.taps.contains(x,y))) {
            s.stroke = null;
            return;
        }
        long now = SystemClock.uptimeMillis();
        if (action == MotionEvent.ACTION_DOWN) {
            s.downMs = now;
            s.stroke = new Path();
            s.stroke.moveTo(x,y);
            s.points = 1;
            s.moved = false;
            s.tapOnly = !sc.safe.contains(x,y);
            s.x0 = x; s.y0 = y;
            return;
        }
        long duration = now - s.downMs;
        if ((action != MotionEvent.ACTION_MOVE && action != MotionEvent.ACTION_UP)
                || duration > 2500 || ++s.points > 384) {
            s.stroke = null;
            return;
        }
        if (Math.abs(x - s.x0) > 3 || Math.abs(y - s.y0) > 3) s.moved = true;
        if (!sc.safe.contains(x,y)) s.tapOnly = true;
        if (s.tapOnly && s.moved) { s.stroke = null; return; }
        if (s.moved) s.stroke.lineTo(x,y);
        if (action != MotionEvent.ACTION_UP) return;
        Path completed = s.stroke;
        s.stroke = null;
        if (!s.moved && duration > 500) return;
        Scope end = s.check();
        if (!sc.matches(end)) { s.lost(); return; }
        if (s.tapOnly && !end.taps.contains(s.x0, s.y0)) return;
        s.play(completed, s.moved ? Math.min(240, Math.max(75,duration)) : 55);
    }

    private void play(Path path, long ms) {
        try {
            GestureDescription gesture = new GestureDescription.Builder()
                    .setDisplayId(Display.DEFAULT_DISPLAY)
                    .addStroke(new GestureDescription.StrokeDescription(path,0,ms))
                    .build();
            busy = true;
            if (!dispatchGesture(gesture, new GestureResultCallback() {
                @Override public void onCompleted(GestureDescription g) { busy = false; }
                @Override public void onCancelled(GestureDescription g) { busy = false; }
            }, null)) busy = false;
        } catch (RuntimeException denied) {
            busy = false;
        }
    }
}
