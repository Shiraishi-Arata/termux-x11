package com.termux.compositor.input;

/**
 * Discards input while no Wayland session host is attached yet. The
 * NativeWayland activity can receive touches before the host announces itself,
 * and there is nothing to forward them to.
 */
public final class NullInputStub implements InputStub {
    public static final NullInputStub INSTANCE = new NullInputStub();

    private NullInputStub() {}

    @Override public void sendMouseEvent(float x, float y, int whichButton, boolean buttonDown, boolean relative) {}
    @Override public void sendMouseWheelEvent(float deltaX, float deltaY) {}
    @Override public boolean sendKeyEvent(int scanCode, int keyCode, boolean keyDown) { return false; }
    @Override public void sendTextEvent(byte[] utf8Bytes) {}
    @Override public void sendTouchEvent(int action, int pointerId, int x, int y) {}
    @Override public void sendStylusEvent(float x, float y, int pressure, int tiltX, int tiltY, int orientation, int buttons, boolean eraser, boolean mouseMode) {}
    @Override public void sendLockKeysState(int state) {}
}
