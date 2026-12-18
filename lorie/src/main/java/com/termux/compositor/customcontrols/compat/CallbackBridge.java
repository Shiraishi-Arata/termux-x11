package com.termux.compositor.customcontrols.compat;

import android.util.Log;

import java.util.ArrayList;
import java.util.List;

/**
 * Neutral input callback bridge.
 *
 * <p>When an {@link InputBridge} is installed (the in-game overlay does this),
 * key / mouse / scroll events are forwarded to it. While no bridge is set —
 * for example inside the layout editor — the calls only track state and log,
 * so editor code that references them behaves without crashing.
 */
public class CallbackBridge {
    private static final String TAG = "CustomControlsInput";

    /** Receives input events on behalf of the running game. */
    public interface InputBridge {
        void sendKeyPress(int keycode, int mods, boolean isDown);
        void sendMouseButton(int button, boolean isDown);
        void sendScroll(double xoffset, double yoffset);
        void setModifiers(int keycode, boolean isDown);
    }

    public static int physicalWidth = 1080;
    public static int physicalHeight = 1920;

    public static boolean holdingAlt = false;
    public static boolean holdingCapslock = false;
    public static boolean holdingCtrl = false;
    public static boolean holdingNumlock = false;
    public static boolean holdingShift = false;
    public static boolean holdingSuper = false;

    private static boolean grabbing = false;
    private static final List<GrabListener> grabListeners = new ArrayList<>();
    private static InputBridge inputBridge = null;

    public static void setInputBridge(InputBridge bridge) {
        inputBridge = bridge;
    }

    public static InputBridge getInputBridge() {
        return inputBridge;
    }

    public static boolean isGrabbing() {
        return grabbing;
    }

    public static void setGrabbing(boolean value) {
        grabbing = value;
        for (GrabListener listener : new ArrayList<>(grabListeners)) {
            listener.onGrabState(value);
        }
    }

    public static int getCurrentMods() {
        int mods = 0;
        if (holdingShift) mods |= 0x1;
        if (holdingCtrl) mods |= 0x2;
        if (holdingAlt) mods |= 0x4;
        if (holdingSuper) mods |= 0x8;
        return mods;
    }

    public static void setModifiers(int keycode, boolean isDown) {
        switch (keycode) {
            case LwjglGlfwKeycode.GLFW_KEY_LEFT_SHIFT:
            case LwjglGlfwKeycode.GLFW_KEY_RIGHT_SHIFT:
                holdingShift = isDown;
                break;
            case LwjglGlfwKeycode.GLFW_KEY_LEFT_CONTROL:
            case LwjglGlfwKeycode.GLFW_KEY_RIGHT_CONTROL:
                holdingCtrl = isDown;
                break;
            case LwjglGlfwKeycode.GLFW_KEY_LEFT_ALT:
            case LwjglGlfwKeycode.GLFW_KEY_RIGHT_ALT:
                holdingAlt = isDown;
                break;
            case LwjglGlfwKeycode.GLFW_KEY_CAPS_LOCK:
                holdingCapslock = isDown;
                break;
            case LwjglGlfwKeycode.GLFW_KEY_NUM_LOCK:
                holdingNumlock = isDown;
                break;
            case LwjglGlfwKeycode.GLFW_KEY_LEFT_SUPER:
            case LwjglGlfwKeycode.GLFW_KEY_RIGHT_SUPER:
                holdingSuper = isDown;
                break;
            default:
                break;
        }

        if (inputBridge != null) inputBridge.setModifiers(keycode, isDown);
    }

    public static void sendKeyPress(int keycode, int mods, boolean isDown) {
        if (inputBridge != null) {
            inputBridge.sendKeyPress(keycode, mods, isDown);
            return;
        }
        Log.d(TAG, "sendKeyPress keycode=" + keycode + " mods=" + mods + " down=" + isDown);
    }

    public static void sendKeyPress(int keycode) {
        sendKeyPress(keycode, getCurrentMods(), true);
    }

    public static void sendKeyPress(int keycode, char c, int mods, int scancode, boolean isDown) {
        if (inputBridge != null) {
            inputBridge.sendKeyPress(keycode, mods, isDown);
            return;
        }
        Log.d(TAG, "sendKeyPress keycode=" + keycode + " down=" + isDown);
    }

    public static void sendMouseButton(int button, boolean isDown) {
        if (inputBridge != null) {
            inputBridge.sendMouseButton(button, isDown);
            return;
        }
        Log.d(TAG, "sendMouseButton button=" + button + " down=" + isDown);
    }

    public static void sendScroll(double xoffset, double yoffset) {
        if (inputBridge != null) {
            inputBridge.sendScroll(xoffset, yoffset);
            return;
        }
        Log.d(TAG, "sendScroll x=" + xoffset + " y=" + yoffset);
    }

    public static void addGrabListener(GrabListener listener) {
        if (listener != null && !grabListeners.contains(listener)) grabListeners.add(listener);
    }

    public static void removeGrabListener(GrabListener listener) {
        grabListeners.remove(listener);
    }
}
