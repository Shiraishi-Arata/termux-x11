package com.termux.compositor.wayland;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;
import android.widget.Toast;

import com.termux.compositor.MainActivity;
import com.termux.compositor.input.InputStub;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import kotlin.coroutines.EmptyCoroutineContext;
import kotlinx.coroutines.BuildersKt;
import nu.shel.wldroid.compositor.CompositorConfig;
import nu.shel.wldroid.compositor.CompositorInput;
import nu.shel.wldroid.compositor.CompositorSession;
import nu.shel.wldroid.compositor.CompositorState;
import nu.shel.wldroid.compositor.XkbExtractor;

/** Owns the Android display/input compositor used by a nested Wayland desktop. */
public final class WaylandCompositor implements InputStub {
    private static final String TAG = "NativeWayland";
    private static WaylandCompositor active;

    public static boolean hasActiveSession() {
        return active != null;
    }

    private static final int XI_TOUCH_BEGIN = 18;
    private static final int XI_TOUCH_UPDATE = 19;
    private static final int XI_TOUCH_END = 20;
    private static final int BTN_LEFT = 0x110;
    private static final int BTN_RIGHT = 0x111;
    private static final int BTN_MIDDLE = 0x112;

    private MainActivity activity;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService preparation = Executors.newSingleThreadExecutor();
    private final CompositorSession session;
    private final File runtimeDir;

    private Surface surface;
    private int width;
    private int height;
    private boolean prepared;
    private boolean running;
    private boolean failed;
    private boolean destroyed;
    private boolean waitingForStop;

    private float pointerX;
    private float pointerY;
    private int lockState = -1;
    private boolean stylusLeft;
    private boolean stylusRight;
    private boolean stylusMiddle;

    public WaylandCompositor(MainActivity activity) {
        this.activity = activity;
        Context context = activity.getApplicationContext();
        File cacheDir = context.getCacheDir();
        runtimeDir = new File(cacheDir, "wayland-runtime");
        String xkbDir = new File(cacheDir, "xkb").getAbsolutePath();
        session = new CompositorSession(new CompositorConfig(
                cacheDir.getAbsolutePath(), xkbDir, false,
                "", "", "AUTO", false, ""));
        if (active != null && !active.destroyed) {
            preparation.shutdownNow();
            destroyed = true;
            running = active.running;
            return;
        }
        active = this;

        XkbExtractor extractor = new XkbExtractor(context);
        preparation.execute(() -> {
            try {
                if (!extractor.isExtracted(xkbDir)) {
                    BuildersKt.runBlocking(EmptyCoroutineContext.INSTANCE,
                            (scope, continuation) -> extractor.extract(xkbDir, continuation));
                }
                handler.post(() -> {
                    if (destroyed)
                        return;
                    prepared = true;
                    startOrResize();
                });
            } catch (Exception e) {
                Log.e(TAG, "Failed to extract XKB data", e);
                handler.post(() -> fail("XKB setup failed: " + e.getMessage()));
            }
        });
    }

    public boolean isRunning() {
        if (this != active && active != null)
            return active.running;
        return running;
    }

    public boolean hasFailed() {
        return failed;
    }

    public String getSocketPath() {
        WaylandCompositor owner = this == active ? this : active;
        if (owner == null)
            return null;
        String name = owner.session.getSocketPath().getValue();
        return name == null ? null : new File(owner.runtimeDir, name).getAbsolutePath();
    }

    public void onSurfaceChanged(Surface surface, int width, int height) {
        this.surface = surface != null && surface.isValid() ? surface : null;
        this.width = Math.max(1, width);
        this.height = Math.max(1, height);
        pointerX = Math.min(pointerX, this.width - 1);
        pointerY = Math.min(pointerY, this.height - 1);

        if (this.surface == null) {
            WaylandCompositor owner = this == active ? this : active;
            if (owner != null) {
                owner.running = false;
                owner.session.pause();
            }
            return;
        }
        startOrResize();
    }

    private void startOrResize() {
        if (this != active && active != null) {
            WaylandCompositor owner = active;
            owner.surface = surface;
            owner.width = Math.max(1, width);
            owner.height = Math.max(1, height);
            owner.activity = activity;
            owner.startOrResize();
            running = owner.running;
            return;
        }
        if (!prepared || failed || destroyed || surface == null || waitingForStop)
            return;

        CompositorState state = session.getState().getValue();
        if (state == CompositorState.STOPPING) {
            waitForStop();
            return;
        }

        try {
            if (state == CompositorState.PAUSED) {
                session.resume(surface);
                session.resizeOutput(width, height);
                running = true;
            } else if (running && state == CompositorState.RUNNING) {
                session.resume(surface);
                session.resizeOutput(width, height);
            } else if (state != CompositorState.STARTING && state != CompositorState.RUNNING) {
                session.start(surface);
                session.resizeOutput(width, height);
                running = true;
                centerPointer();
            }

            if (running) {
                Log.i(TAG, "Android Wayland socket: " + getSocketPath());
                activity.onNativeWaylandReady();
            }
        } catch (RuntimeException e) {
            Log.e(TAG, "Failed to start Android compositor", e);
            fail("Wayland compositor failed: " + e.getMessage());
        }
    }

    private void stop() {
        if (this != active) {
            running = false;
            return;
        }
        running = false;
        CompositorState state = session.getState().getValue();
        if (state == CompositorState.RUNNING || state == CompositorState.PAUSED) {
            session.stopAsync();
            waitForStop();
        }
    }

    private void waitForStop() {
        if (waitingForStop)
            return;
        waitingForStop = true;
        handler.postDelayed(new Runnable() {
            @Override public void run() {
                if (destroyed)
                    return;
                if (session.getState().getValue() == CompositorState.STOPPING) {
                    handler.postDelayed(this, 50);
                    return;
                }
                waitingForStop = false;
                startOrResize();
            }
        }, 50);
    }

    private void fail(String message) {
        failed = true;
        running = false;
        if (!destroyed)
            Toast.makeText(activity, message, Toast.LENGTH_LONG).show();
    }

    public void close() {
        if (this != active) {
            destroyed = true;
            preparation.shutdownNow();
            running = false;
            return;
        }
        destroyed = true;
        preparation.shutdownNow();
        stop();
        active = null;
    }

    private CompositorInput input() {
        WaylandCompositor owner = this == active ? this : active;
        return (owner != null ? owner : this).session.getInput();
    }

    private static long timestamp() {
        return SystemClock.uptimeMillis();
    }

    public void centerPointer() {
        if (this != active && active != null) {
            active.centerPointer();
            return;
        }
        if (width > 0 && height > 0)
            movePointer(width / 2f, height / 2f, false);
    }

    private void movePointer(float x, float y, boolean relative) {
        pointerX = relative ? pointerX + x : x;
        pointerY = relative ? pointerY + y : y;
        pointerX = Math.max(0, Math.min(pointerX, width - 1));
        pointerY = Math.max(0, Math.min(pointerY, height - 1));
        input().sendPointerMotion(pointerX, pointerY, timestamp());
    }

    private void sendPointerButton(int button, boolean down) {
        input().sendPointerButton(button, down ? MotionEvent.ACTION_DOWN : MotionEvent.ACTION_UP,
                timestamp());
    }

    @Override
    public void sendMouseEvent(float x, float y, int whichButton, boolean buttonDown, boolean relative) {
        if (whichButton == BUTTON_SCROLL) {
            sendMouseWheelEvent(x, y);
            return;
        }
        movePointer(x, y, relative);
        int button;
        switch (whichButton) {
            case BUTTON_LEFT: button = BTN_LEFT; break;
            case BUTTON_MIDDLE: button = BTN_MIDDLE; break;
            case BUTTON_RIGHT: button = BTN_RIGHT; break;
            default: return;
        }
        sendPointerButton(button, buttonDown);
    }

    @Override
    public void sendMouseWheelEvent(float deltaX, float deltaY) {
        input().sendPointerScroll(deltaX, deltaY, timestamp());
    }

    @Override
    public boolean sendKeyEvent(int scanCode, int keyCode, boolean keyDown) {
        if (keyCode == KeyEvent.KEYCODE_UNKNOWN)
            return false;
        input().sendKeyEvent(keyCode, keyDown ? KeyEvent.ACTION_DOWN : KeyEvent.ACTION_UP,
                timestamp());
        return true;
    }

    @Override
    public void sendTextEvent(byte[] utf8Bytes) {
        input().commitText(new String(utf8Bytes, StandardCharsets.UTF_8));
    }

    @Override
    public void sendTouchEvent(int action, int pointerId, int x, int y) {
        int androidAction;
        switch (action) {
            case XI_TOUCH_BEGIN: androidAction = MotionEvent.ACTION_DOWN; break;
            case XI_TOUCH_UPDATE: androidAction = MotionEvent.ACTION_MOVE; break;
            case XI_TOUCH_END: androidAction = MotionEvent.ACTION_UP; break;
            default: return;
        }
        input().sendTouchEvent(pointerId, androidAction, x, y, timestamp());
    }

    @Override
    public void sendStylusEvent(float x, float y, int pressure, int tiltX, int tiltY,
                                int orientation, int buttons, boolean eraser, boolean mouseMode) {
        movePointer(x, y, false);
        boolean left = pressure > 0 && !eraser;
        boolean right = pressure > 0 && eraser;
        boolean middle = (buttons & MotionEvent.BUTTON_TERTIARY) != 0;
        if ((buttons & MotionEvent.BUTTON_SECONDARY) != 0)
            right = true;
        if (left != stylusLeft) {
            sendPointerButton(BTN_LEFT, left);
            stylusLeft = left;
        }
        if (right != stylusRight) {
            sendPointerButton(BTN_RIGHT, right);
            stylusRight = right;
        }
        if (middle != stylusMiddle) {
            sendPointerButton(BTN_MIDDLE, middle);
            stylusMiddle = middle;
        }
    }

    @Override
    public void sendLockKeysState(int state) {
        int changed = lockState < 0 ? state : lockState ^ state;
        lockState = state;
        if ((changed & 1) != 0)
            toggleLockKey(KeyEvent.KEYCODE_CAPS_LOCK);
        if ((changed & 2) != 0)
            toggleLockKey(KeyEvent.KEYCODE_NUM_LOCK);
        if ((changed & 4) != 0)
            toggleLockKey(KeyEvent.KEYCODE_SCROLL_LOCK);
    }

    private void toggleLockKey(int keyCode) {
        sendKeyEvent(0, keyCode, true);
        sendKeyEvent(0, keyCode, false);
    }
}
