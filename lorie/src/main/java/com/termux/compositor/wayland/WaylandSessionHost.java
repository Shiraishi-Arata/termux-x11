package com.termux.compositor.wayland;

import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Process;
import android.os.RemoteException;
import android.util.Log;
import android.view.Surface;

import com.termux.compositor.IWaylandSession;
import com.termux.compositor.IWaylandSessionListener;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Server side of {@link IWaylandSession}: runs in the long-lived entry point
 * process started from the Termux side, so the Wayland session, its socket
 * and its connected clients survive display activity restarts and
 * Termux:X11 app updates. All binder calls are marshalled to the main looper
 * because the compositor input API is single-threaded.
 */
public final class WaylandSessionHost extends IWaylandSession.Stub {
    private static final String TAG = "WaylandSessionHost";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private WaylandSessionCore core;
    private IWaylandSessionListener listener;
    private Surface currentSurface;
    private boolean hasSurface;
    private String cacheDir;
    private IBinder linkedListener;

    /**
     * Publishes the host state next to the socket so launcher scripts can tell
     * whether a running desktop is actually attached to this session or is
     * left over from a dead one.
     */
    public void writeStatus() {
        if (cacheDir == null)
            return;
        int clients = 0;
        WaylandSessionCore c = core;
        if (c != null)
            clients = c.getClientCount();
        File file = new File(new File(cacheDir, "wayland-runtime"), "session.status");
        try {
            FileOutputStream out = new FileOutputStream(file, false);
            try {
                out.write(("pid=" + Process.myPid() + "\nclients=" + clients + "\n")
                        .getBytes(StandardCharsets.UTF_8));
            } finally {
                out.close();
            }
        } catch (IOException ignored) {
        }
    }

    /** True while a display activity has an output attached. */
    public boolean hasSurface() {
        return hasSurface;
    }

    /**
     * True while the attached Surface is still usable. A dead display process
     * leaves an invalid Surface behind; that is treated as a detach so the
     * session is announced again and a new display can reconnect.
     */
    public boolean hasLiveSurface() {
        Surface surface = currentSurface;
        if (surface == null)
            return false;
        if (!surface.isValid()) {
            handler.post(() -> {
                if (currentSurface != surface)
                    return;
                currentSurface = null;
                hasSurface = false;
                if (core != null)
                    core.onSurfaceChanged(null, 1, 1);
            });
            return false;
        }
        return true;
    }

    private WaylandSessionCore core(String cacheDir) {
        if (core == null || core.isDestroyed()) {
            core = new WaylandSessionCore(new File(cacheDir));
            core.setCallback(new WaylandSessionCore.Callback() {
                @Override public void onReady(String socketPath) {
                    IWaylandSessionListener l = listener;
                    if (l != null) {
                        try {
                            l.onReady(socketPath);
                        } catch (RemoteException ignored) {
                        }
                    }
                }

                @Override public void onFailed(String message) {
                    IWaylandSessionListener l = listener;
                    if (l != null) {
                        try {
                            l.onFailed(message);
                        } catch (RemoteException ignored) {
                        }
                    }
                }

                @Override public void onClipboardText(String text) {
                    IWaylandSessionListener l = listener;
                    if (l != null) {
                        try {
                            l.onClipboardText(text);
                        } catch (RemoteException ignored) {
                        }
                    }
                }

                @Override public void onPointerLockChanged(boolean locked, float x, float y) {
                    IWaylandSessionListener l = listener;
                    if (l != null) {
                        try {
                            l.onPointerLockChanged(locked, x, y);
                        } catch (RemoteException ignored) {
                        }
                    }
                }
            });
        }
        return core;
    }

    @Override
    public void configure(String cacheDir, boolean clipboardEnabled) {
        handler.post(() -> {
            if (cacheDir == null)
                return;
            this.cacheDir = cacheDir;
            WaylandSessionCore c = core(cacheDir);
            c.configureClipboard(clipboardEnabled);
        });
    }

    @Override
    public void surfaceChanged(Surface surface, int width, int height) {
        handler.post(() -> {
            if (core == null)
                return;
            currentSurface = surface;
            hasSurface = surface != null;
            Log.i(TAG, "surface changed: " + (surface != null) + " " + width + "x" + height);
            core.onSurfaceChanged(surface, width, height);
        });
    }

    @Override
    public void setClipboardEnabled(boolean enabled) {
        handler.post(() -> {
            if (core != null)
                core.configureClipboard(enabled);
        });
    }

    @Override
    public void setClipboardText(String text) {
        handler.post(() -> {
            if (core != null)
                core.publishClipboard(text);
        });
    }

    @Override
    public void sendMouseEvent(float x, float y, int whichButton, boolean buttonDown, boolean relative) {
        handler.post(() -> {
            if (core != null)
                core.sendMouseEvent(x, y, whichButton, buttonDown, relative);
        });
    }

    @Override
    public void sendMouseWheelEvent(float deltaX, float deltaY) {
        handler.post(() -> {
            if (core != null)
                core.sendMouseWheelEvent(deltaX, deltaY);
        });
    }

    @Override
    public boolean sendKeyEvent(int scanCode, int keyCode, boolean keyDown) {
        handler.post(() -> {
            if (core != null)
                core.sendKeyEvent(scanCode, keyCode, keyDown);
        });
        return true;
    }

    @Override
    public void sendTextEvent(byte[] utf8Bytes) {
        handler.post(() -> {
            if (core != null)
                core.sendTextEvent(utf8Bytes);
        });
    }

    @Override
    public void sendTouchEvent(int action, int pointerId, int x, int y) {
        handler.post(() -> {
            if (core != null)
                core.sendTouchEvent(action, pointerId, x, y);
        });
    }

    @Override
    public void sendStylusEvent(float x, float y, int pressure, int tiltX, int tiltY,
                                int orientation, int buttons, boolean eraser, boolean mouseMode) {
        handler.post(() -> {
            if (core != null)
                core.sendStylusEvent(x, y, pressure, tiltX, tiltY, orientation, buttons,
                        eraser, mouseMode);
        });
    }

    @Override
    public void sendLockKeysState(int state) {
        handler.post(() -> {
            if (core != null)
                core.sendLockKeysState(state);
        });
    }

    @Override
    public void setListener(IWaylandSessionListener listener) {
        this.listener = listener;
        if (listener == null)
            return;
        IBinder binder = listener.asBinder();
        if (binder == linkedListener)
            return;
        linkedListener = binder;
        try {
            // The Surface can outlive its client process as a still-"valid"
            // object; the listener binder is the reliable death signal.
            binder.linkToDeath(() -> handler.post(this::onDisplayDied), 0);
        } catch (RemoteException ignored) {
            // Already dead: no display to attach.
        }
    }

    private void onDisplayDied() {
        listener = null;
        linkedListener = null;
        currentSurface = null;
        hasSurface = false;
        if (core != null)
            core.onSurfaceChanged(null, 1, 1);
    }

    @Override
    public String getSocketPath() {
        WaylandSessionCore c = core;
        return c == null ? null : c.getSocketPath();
    }

    @Override
    public boolean hasFailed() {
        WaylandSessionCore c = core;
        return c != null && c.hasFailed();
    }

    @Override
    public void close() {
        handler.post(() -> {
            listener = null;
            currentSurface = null;
            hasSurface = false;
            if (core != null)
                core.onSurfaceChanged(null, 1, 1);
        });
    }
}
