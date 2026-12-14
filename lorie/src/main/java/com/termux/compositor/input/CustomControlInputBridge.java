package com.termux.compositor.input;

import android.util.SparseIntArray;
import android.view.KeyEvent;

import com.termux.compositor.customcontrols.compat.CallbackBridge;
import com.termux.compositor.customcontrols.compat.EfficientAndroidLWJGLKeycode;
import com.termux.compositor.customcontrols.compat.LwjglGlfwKeycode;

/** Routes GLFW-valued Yukari control bindings into Termux:X11's native input pipeline. */
public final class CustomControlInputBridge implements CallbackBridge.InputBridge {
    private static final float WHEEL_DELTA = 120.f;
    private static final SparseIntArray GLFW_TO_ANDROID = new SparseIntArray();

    static {
        for (int glfw = 0; glfw <= LwjglGlfwKeycode.GLFW_KEY_LAST; glfw++) {
            int android = EfficientAndroidLWJGLKeycode.getAndroidKeycodeByValue(glfw);
            if (android != KeyEvent.KEYCODE_UNKNOWN)
                GLFW_TO_ANDROID.put(glfw, android);
        }
        // Imported layouts are not limited to the launcher's original spinner entries.
        GLFW_TO_ANDROID.put(LwjglGlfwKeycode.GLFW_KEY_ESCAPE, KeyEvent.KEYCODE_ESCAPE);
        GLFW_TO_ANDROID.put(LwjglGlfwKeycode.GLFW_KEY_DELETE, KeyEvent.KEYCODE_FORWARD_DEL);
        GLFW_TO_ANDROID.put(LwjglGlfwKeycode.GLFW_KEY_SCROLL_LOCK, KeyEvent.KEYCODE_SCROLL_LOCK);
        GLFW_TO_ANDROID.put(LwjglGlfwKeycode.GLFW_KEY_PRINT_SCREEN, KeyEvent.KEYCODE_SYSRQ);
        GLFW_TO_ANDROID.put(LwjglGlfwKeycode.GLFW_KEY_LEFT_SUPER, KeyEvent.KEYCODE_META_LEFT);
        GLFW_TO_ANDROID.put(LwjglGlfwKeycode.GLFW_KEY_RIGHT_SUPER, KeyEvent.KEYCODE_META_RIGHT);
        GLFW_TO_ANDROID.put(LwjglGlfwKeycode.GLFW_KEY_MENU, KeyEvent.KEYCODE_MENU);
    }

    private final InputStub view;
    private final SparseIntArray pressedKeys = new SparseIntArray();
    private final int[] pressedMouseButtons = new int[3];

    public CustomControlInputBridge(InputStub view) {
        this.view = view;
    }

    @Override
    public void sendKeyPress(int keycode, int mods, boolean isDown) {
        int androidKeycode = GLFW_TO_ANDROID.get(keycode, KeyEvent.KEYCODE_UNKNOWN);
        if (androidKeycode == KeyEvent.KEYCODE_UNKNOWN)
            return;

        int index = pressedKeys.indexOfKey(androidKeycode);
        int count = index >= 0 ? pressedKeys.valueAt(index) : 0;
        if (isDown) {
            pressedKeys.put(androidKeycode, count + 1);
            if (count == 0)
                view.sendKeyEvent(0, androidKeycode, true);
        } else if (count > 0) {
            if (count == 1) {
                pressedKeys.removeAt(index);
                view.sendKeyEvent(0, androidKeycode, false);
            } else {
                pressedKeys.setValueAt(index, count - 1);
            }
        }
    }

    @Override
    public void sendMouseButton(int button, boolean isDown) {
        int x11Button;
        switch (button) {
            case LwjglGlfwKeycode.GLFW_MOUSE_BUTTON_LEFT:
                x11Button = InputStub.BUTTON_LEFT;
                break;
            case LwjglGlfwKeycode.GLFW_MOUSE_BUTTON_RIGHT:
                x11Button = InputStub.BUTTON_RIGHT;
                break;
            case LwjglGlfwKeycode.GLFW_MOUSE_BUTTON_MIDDLE:
                x11Button = InputStub.BUTTON_MIDDLE;
                break;
            default:
                return;
        }

        if (isDown) {
            if (pressedMouseButtons[button]++ == 0)
                view.sendMouseEvent(0, 0, x11Button, true, true);
        } else if (pressedMouseButtons[button] > 0 && --pressedMouseButtons[button] == 0) {
            view.sendMouseEvent(0, 0, x11Button, false, true);
        }
    }

    @Override
    public void sendScroll(double xoffset, double yoffset) {
        if (xoffset != 0 || yoffset != 0)
            view.sendMouseWheelEvent((float) xoffset * WHEEL_DELTA, (float) yoffset * WHEEL_DELTA);
    }

    @Override
    public void setModifiers(int keycode, boolean isDown) {
        // sendKeyPress delivers modifier keys themselves; X11 tracks their state.
    }

    /** Releases every input owned by this overlay without affecting hardware input. */
    public void releaseAll() {
        for (int i = pressedKeys.size() - 1; i >= 0; i--)
            view.sendKeyEvent(0, pressedKeys.keyAt(i), false);
        pressedKeys.clear();

        int[] buttons = {InputStub.BUTTON_LEFT, InputStub.BUTTON_RIGHT, InputStub.BUTTON_MIDDLE};
        for (int i = 0; i < pressedMouseButtons.length; i++) {
            if (pressedMouseButtons[i] > 0)
                view.sendMouseEvent(0, 0, buttons[i], false, true);
            pressedMouseButtons[i] = 0;
        }
    }
}
