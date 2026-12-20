package com.termux.compositor.wayland;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.RemoteException;
import android.util.Log;
import android.view.Surface;
import android.widget.Toast;

import com.termux.compositor.IWaylandSession;
import com.termux.compositor.IWaylandSessionListener;
import com.termux.compositor.MainActivity;
import com.termux.compositor.x11.LorieView;

/**
 * Activity-side display attached to a long-lived {@link IWaylandSession} host.
 * Forwards the Surface and input over binder and bridges the Android
 * clipboard. Closing it only detaches; the host session keeps running.
 */
public final class RemoteWaylandSession implements WaylandDisplay {
    private static final String TAG = "RemoteWayland";

    private final MainActivity activity;
    private final IWaylandSession session;
    private final ClipboardManager clipboard;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean destroyed;
    private String suppressClipboardText;

    private final IWaylandSessionListener listener = new IWaylandSessionListener.Stub() {
        @Override public void onReady(String socketPath) {
            handler.post(() -> {
                if (!destroyed)
                    activity.onNativeWaylandReady();
            });
        }

        @Override public void onFailed(String message) {
            handler.post(() -> {
                if (!destroyed)
                    Toast.makeText(activity, message, Toast.LENGTH_LONG).show();
            });
        }

        @Override public void onClipboardText(String text) {
            handler.post(() -> {
                if (!destroyed)
                    onWaylandClipboard(text);
            });
        }

        @Override public void onPointerLockChanged(boolean locked, float x, float y) {
            handler.post(() -> {
                if (!destroyed)
                    handlePointerLock(locked, x, y);
            });
        }
    };

    public RemoteWaylandSession(MainActivity activity, IWaylandSession session) {
        this.activity = activity;
        this.session = session;
        clipboard = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
        activity.getLorieView().setWaylandClipboardListener(this::onAndroidClipboardChanged);
        try {
            session.setListener(listener);
        } catch (RemoteException e) {
            Log.w(TAG, "Unable to register listener", e);
        }
    }

    /** Whether this display is already attached to the given host binder. */
    public boolean isConnectedTo(IBinder binder) {
        return session.asBinder() == binder;
    }

    @Override
    public void onSurfaceChanged(Surface surface, int width, int height) {
        if (destroyed)
            return;
        try {
            if (surface != null) {
                session.configure(activity.getCacheDir().getAbsolutePath(),
                        activity.prefs.clipboardEnable.get());
                session.setListener(listener);
                if (activity.prefs.clipboardEnable.get())
                    onAndroidClipboardChanged();
            }
            session.surfaceChanged(surface, width, height);
        } catch (RemoteException e) {
            Log.w(TAG, "Unable to change surface", e);
        }
    }

    @Override
    public void onClipboardPreferenceChanged() {
        if (destroyed)
            return;
        boolean enabled = activity.prefs.clipboardEnable.get();
        try {
            session.setClipboardEnabled(enabled);
        } catch (RemoteException e) {
            Log.w(TAG, "Unable to change clipboard state", e);
        }
        if (enabled)
            onAndroidClipboardChanged();
    }

    @Override
    public boolean hasFailed() {
        try {
            return session.hasFailed();
        } catch (RemoteException e) {
            return true;
        }
    }

    @Override
    public void close() {
        if (destroyed)
            return;
        destroyed = true;
        activity.getLorieView().setWaylandClipboardListener(null);
        try {
            session.setListener(null);
            session.close();
        } catch (RemoteException e) {
            Log.w(TAG, "Unable to detach session", e);
        }
    }

    private String androidClipboardText() {
        try {
            ClipData clip = clipboard.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0)
                return null;
            return clip.getItemAt(0).coerceToText(activity).toString();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private void onAndroidClipboardChanged() {
        if (destroyed || !activity.prefs.clipboardEnable.get())
            return;
        String text = androidClipboardText();
        if (text == null)
            return;
        if (text.equals(suppressClipboardText)) {
            suppressClipboardText = null;
            return;
        }
        try {
            session.setClipboardText(text);
        } catch (RemoteException e) {
            Log.w(TAG, "Unable to publish clipboard", e);
        }
    }

    private void onWaylandClipboard(String text) {
        if (!activity.prefs.clipboardEnable.get())
            return;
        suppressClipboardText = text;
        try {
            clipboard.setPrimaryClip(ClipData.newPlainText("Wayland clipboard", text));
        } catch (RuntimeException e) {
            suppressClipboardText = null;
            Log.w(TAG, "Unable to write Android clipboard", e);
        }
    }

    private void handlePointerLock(boolean locked, float x, float y) {
        LorieView view = activity.getLorieView();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (locked && !view.hasPointerCapture())
                view.requestPointerCapture();
            else if (!locked && view.hasPointerCapture())
                view.releasePointerCapture();
        }
        if (!locked)
            sendMouseEvent(x, y, 0, false, false);
    }

    // InputStub

    @Override
    public void sendMouseEvent(float x, float y, int whichButton, boolean buttonDown, boolean relative) {
        try {
            session.sendMouseEvent(x, y, whichButton, buttonDown, relative);
        } catch (RemoteException ignored) {
        }
    }

    @Override
    public void sendMouseWheelEvent(float deltaX, float deltaY) {
        try {
            session.sendMouseWheelEvent(deltaX, deltaY);
        } catch (RemoteException ignored) {
        }
    }

    @Override
    public boolean sendKeyEvent(int scanCode, int keyCode, boolean keyDown) {
        try {
            return session.sendKeyEvent(scanCode, keyCode, keyDown);
        } catch (RemoteException e) {
            return false;
        }
    }

    @Override
    public void sendTextEvent(byte[] utf8Bytes) {
        try {
            session.sendTextEvent(utf8Bytes);
        } catch (RemoteException ignored) {
        }
    }

    @Override
    public void sendTouchEvent(int action, int pointerId, int x, int y) {
        try {
            session.sendTouchEvent(action, pointerId, x, y);
        } catch (RemoteException ignored) {
        }
    }

    @Override
    public void sendStylusEvent(float x, float y, int pressure, int tiltX, int tiltY,
                                int orientation, int buttons, boolean eraser, boolean mouseMode) {
        try {
            session.sendStylusEvent(x, y, pressure, tiltX, tiltY, orientation, buttons,
                    eraser, mouseMode);
        } catch (RemoteException ignored) {
        }
    }

    @Override
    public void sendLockKeysState(int state) {
        try {
            session.sendLockKeysState(state);
        } catch (RemoteException ignored) {
        }
    }
}
