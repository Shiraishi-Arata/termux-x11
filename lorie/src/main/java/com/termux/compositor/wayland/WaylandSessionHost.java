package com.termux.compositor.wayland;

import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Process;
import android.os.RemoteException;
import android.util.Log;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;

import com.termux.compositor.IWaylandSession;
import com.termux.compositor.IWaylandSessionListener;
import com.termux.compositor.input.InputStub;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Server side of {@link IWaylandSession}: runs in the long-lived entry point
 * process started from the Termux side and drives the Smithay compositor in
 * libtermux_wayland.so through {@link NativeCompositor}. Keeping the session
 * out of the display activity lets the socket and its clients survive
 * activity restarts and app updates.
 */
public final class WaylandSessionHost extends IWaylandSession.Stub {
    private static final String TAG = "WaylandSessionHost";

    // Input kinds, shared with wayland-compositor/src/jni_bridge.rs.
    private static final int INPUT_MOTION = 0;
    private static final int INPUT_BUTTON = 1;
    private static final int INPUT_AXIS = 2;
    private static final int INPUT_KEY = 3;
    private static final int INPUT_TOUCH = 4;
    private static final int INPUT_TEXT = 5;

    // Matches the native XInput touch phases and Linux button codes.
    private static final int XI_TOUCH_BEGIN = 18;
    private static final int XI_TOUCH_UPDATE = 19;
    private static final int XI_TOUCH_END = 20;
    private static final int BTN_LEFT = 0x110;
    private static final int BTN_RIGHT = 0x111;
    private static final int BTN_MIDDLE = 0x112;

    private static final String SOCKET_NAME = "wayland-0";
    private static final String RUNTIME_SUBDIR = "wayland-runtime";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Callbacks callbacks = new Callbacks();
    private final Object creationLock = new Object();

    private long handle;
    private IWaylandSessionListener listener;
    private IBinder linkedListener;
    private IBinder.DeathRecipient listenerDeath;
    private Surface currentSurface;
    private boolean failed;
    private boolean clipboardEnabled;
    private String runtimeDir;
    private String socketPath;
    private float pointerX, pointerY;
    private int outputWidth = 1, outputHeight = 1;
    private int lockState = -1;
    private boolean stylusLeft, stylusRight, stylusMiddle;

    private interface ListenerCall {
        void run(IWaylandSessionListener listener) throws RemoteException;
    }

    private void post(ListenerCall call) {
        handler.post(() -> {
            IWaylandSessionListener current = listener;
            if (current == null)
                return;
            try {
                call.run(current);
            } catch (RemoteException ignored) {
            }
        });
    }

    /**
     * Methods called by the compositor thread. They must only post to the
     * main looper: the AIDL listener is a Binder proxy owned by the activity.
     */
    public final class Callbacks {
        public void onWaylandReady(String path) {
            synchronized (WaylandSessionHost.this) {
                socketPath = path;
            }
            post(l -> l.onReady(path));
        }

        public void onClipboardChanged(String text) {
            post(l -> l.onClipboardText(text));
        }

        public void onTextInputActive(boolean active) {
            Log.i(TAG, "text input active: " + active);
        }

        public void onStatus(String message) {
            Log.i(TAG, "status: " + message);
        }
    }

    /**
     * Publishes the host state next to the socket so launcher scripts can tell
     * whether a running desktop is actually attached to this session or is
     * left over from a dead one.
     */
    public void writeStatus() {
        String dir;
        synchronized (this) {
            dir = runtimeDir;
        }
        if (dir == null)
            return;
        File file = new File(new File(dir, RUNTIME_SUBDIR), "session.status");
        try (FileOutputStream out = new FileOutputStream(file, false)) {
            out.write(("pid=" + Process.myPid() + "\nclients=" + (handle != 0 ? 1 : 0) + "\n")
                    .getBytes(StandardCharsets.UTF_8));
        } catch (IOException ignored) {
        }
    }

    @Override
    public void configure(String cacheDir, boolean clipboardEnabled) {
        this.clipboardEnabled = clipboardEnabled;
        long h;
        synchronized (this) {
            runtimeDir = cacheDir;
            socketPath = new File(new File(cacheDir, RUNTIME_SUBDIR), SOCKET_NAME).getAbsolutePath();
            h = handle;
        }
        if (h == 0) {
            // Never create while holding the monitor: the compositor thread
            // reports readiness through onWaylandReady(), which needs it.
            synchronized (creationLock) {
                synchronized (this) {
                    h = handle;
                }
                if (h == 0) {
                    long created = 0;
                    try {
                        created = NativeCompositor.nativeCreate(callbacks, cacheDir, SOCKET_NAME,
                                "android", 1.0, "pointer", "us", "pc105");
                    } catch (RuntimeException e) {
                        Log.e(TAG, "Unable to start the compositor", e);
                    }
                    synchronized (this) {
                        if (handle == 0)
                            handle = created;
                        h = handle;
                    }
                    if (h == 0) {
                        failed = true;
                        post(l -> l.onFailed("Unable to start the Wayland compositor"));
                    }
                }
            }
        }
        writeStatus();
    }

    @Override
    public void surfaceChanged(Surface surface, int width, int height) {
        long h;
        synchronized (this) {
            h = handle;
            currentSurface = surface;
            if (surface != null) {
                outputWidth = Math.max(1, width);
                outputHeight = Math.max(1, height);
                pointerX = Math.max(0, Math.min(pointerX, outputWidth - 1));
                pointerY = Math.max(0, Math.min(pointerY, outputHeight - 1));
            }
        }
        if (h == 0)
            return;
        if (surface == null) {
            NativeCompositor.nativeDetachOutput(h);
        } else if (!NativeCompositor.nativeAttachOutput(h, surface, width, height, 1.0, false)) {
            Log.w(TAG, "Unable to attach the display surface");
        }
        writeStatus();
    }

    /** True while the attached display Surface is still valid. */
    public boolean hasLiveSurface() {
        Surface surface;
        synchronized (this) {
            surface = currentSurface;
        }
        return surface != null && surface.isValid();
    }

    @Override
    public void setClipboardEnabled(boolean enabled) {
        clipboardEnabled = enabled;
    }

    @Override
    public void setClipboardText(String text) {
        long h = handle;
        if (h != 0 && text != null)
            NativeCompositor.nativeSetClipboard(h, text);
    }

    @Override
    public void sendMouseEvent(float x, float y, int whichButton, boolean buttonDown, boolean relative) {
        Log.d("InputDbg", "host sendMouseEvent " + x + "," + y + " btn=" + whichButton
                + " down=" + buttonDown + " rel=" + relative);
        if (whichButton == InputStub.BUTTON_SCROLL) {
            sendMouseWheelEvent(x, y);
            return;
        }
        movePointer(x, y, relative);
        int button;
        switch (whichButton) {
            case InputStub.BUTTON_LEFT: button = BTN_LEFT; break;
            case InputStub.BUTTON_MIDDLE: button = BTN_MIDDLE; break;
            case InputStub.BUTTON_RIGHT: button = BTN_RIGHT; break;
            default: return;
        }
        sendPointerButton(button, buttonDown);
    }

    private void movePointer(float x, float y, boolean relative) {
        long h = handle;
        if (h == 0)
            return;
        if (relative) {
            pointerX += x;
            pointerY += y;
        } else {
            pointerX = x;
            pointerY = y;
        }
        pointerX = Math.max(0, Math.min(pointerX, outputWidth - 1));
        pointerY = Math.max(0, Math.min(pointerY, outputHeight - 1));
        NativeCompositor.nativeInput(h, INPUT_MOTION, pointerX, pointerY, 0, 0, false, null);
    }

    private void sendPointerButton(int button, boolean down) {
        long h = handle;
        if (h != 0)
            NativeCompositor.nativeInput(h, INPUT_BUTTON, 0, 0, button, 0, down, null);
    }

    @Override
    public void sendMouseWheelEvent(float deltaX, float deltaY) {
        long h = handle;
        if (h != 0)
            NativeCompositor.nativeInput(h, INPUT_AXIS, deltaX, deltaY, 0, 0, false, null);
    }

    @Override
    public boolean sendKeyEvent(int scanCode, int keyCode, boolean keyDown) {
        if (keyCode == KeyEvent.KEYCODE_UNKNOWN)
            return false;
        long h = handle;
        if (h != 0)
            NativeCompositor.nativeInput(h, INPUT_KEY, 0, 0, keyCode, 0, keyDown, null);
        return true;
    }

    @Override
    public void sendTextEvent(byte[] utf8Bytes) {
        long h = handle;
        if (h != 0)
            NativeCompositor.nativeInput(h, INPUT_TEXT, 0, 0, 0, 0, false,
                    new String(utf8Bytes, StandardCharsets.UTF_8));
    }

    @Override
    public void sendTouchEvent(int action, int pointerId, int x, int y) {
        int phase;
        switch (action) {
            case XI_TOUCH_BEGIN: phase = 0; break;
            case XI_TOUCH_UPDATE: phase = 1; break;
            case XI_TOUCH_END: phase = 2; break;
            default: return;
        }
        long h = handle;
        if (h != 0)
            NativeCompositor.nativeInput(h, INPUT_TOUCH, x, y, pointerId, phase, false, null);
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

    @Override
    public void setListener(IWaylandSessionListener newListener) {
        if (linkedListener != null) {
            linkedListener.unlinkToDeath(listenerDeath, 0);
            linkedListener = null;
            listenerDeath = null;
        }
        listener = newListener;
        if (newListener != null) {
            linkedListener = newListener.asBinder();
            listenerDeath = () -> {
                listener = null;
                linkedListener = null;
                listenerDeath = null;
            };
            try {
                linkedListener.linkToDeath(listenerDeath, 0);
            } catch (RemoteException ignored) {
                linkedListener = null;
                listenerDeath = null;
            }
            // The compositor may have become ready before this display
            // attached (the host is long-lived). Replay the ready callback so
            // the new display learns it is connected.
            String path;
            synchronized (this) {
                path = socketPath;
            }
            if (path != null)
                post(l -> l.onReady(path));
        }
    }

    @Override
    public String getSocketPath() {
        synchronized (this) {
            return socketPath != null ? socketPath : "";
        }
    }

    @Override
    public boolean hasFailed() {
        return failed;
    }

    @Override
    public void close() {
        listener = null;
        surfaceChanged(null, 0, 0);
    }
}
