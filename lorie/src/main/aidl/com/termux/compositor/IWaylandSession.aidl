package com.termux.compositor;

import android.view.Surface;
import com.termux.compositor.IWaylandSessionListener;

// Control channel for the long-lived Wayland session host. The host process is
// started from the Termux side (termux-compositor -wayland) and keeps the
// compositor and its socket alive across display activity restarts and
// Termux:X11 app updates. The display activity attaches its Surface, forwards
// input, and bridges the Android clipboard through this interface.
interface IWaylandSession {
    // Path owned by the app installation (cache dir; xkb/cursors live under
    // it). Passed on every attach so a display from a newer installation can
    // drive a host started by an older one.
    void configure(String cacheDir, boolean clipboardEnabled);

    // Display output. A null surface detaches the output but keeps the session
    // and its clients connected; a later call reattaches to a new Surface.
    void surfaceChanged(in Surface surface, int width, int height);

    void setClipboardEnabled(boolean enabled);
    // Android clipboard content to publish inside the session.
    void setClipboardText(String text);

    // Mirrors com.termux.compositor.input.InputStub.
    void sendMouseEvent(float x, float y, int whichButton, boolean buttonDown, boolean relative);
    void sendMouseWheelEvent(float deltaX, float deltaY);
    boolean sendKeyEvent(int scanCode, int keyCode, boolean keyDown);
    void sendTextEvent(in byte[] utf8Bytes);
    void sendTouchEvent(int action, int pointerId, int x, int y);
    void sendStylusEvent(float x, float y, int pressure, int tiltX, int tiltY, int orientation, int buttons, boolean eraser, boolean mouseMode);
    void sendLockKeysState(int state);

    void setListener(in IWaylandSessionListener listener);

    String getSocketPath();
    boolean hasFailed();
    // Releases the listener and detaches the output. The session itself stays
    // alive so another display can reconnect.
    void close();
}
