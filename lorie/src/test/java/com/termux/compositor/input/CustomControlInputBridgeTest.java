package com.termux.compositor.input;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

import android.app.Application;
import android.view.KeyEvent;

import com.termux.compositor.customcontrols.CustomControls;
import com.termux.compositor.customcontrols.ControlData;
import com.termux.compositor.customcontrols.ControlDrawerData;
import com.termux.compositor.customcontrols.LayoutConverter;
import com.termux.compositor.customcontrols.compat.ContextExecutor;
import com.termux.compositor.customcontrols.compat.LwjglGlfwKeycode;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class CustomControlInputBridgeTest {
    private RecordingInput input;
    private CustomControlInputBridge bridge;

    @Before
    public void setUp() {
        ContextExecutor.setContext(RuntimeEnvironment.getApplication());
        input = new RecordingInput();
        bridge = new CustomControlInputBridge(input);
    }

    @Test
    public void sharedKeyStaysDownUntilItsLastOwnerReleases() {
        bridge.sendKeyPress(LwjglGlfwKeycode.GLFW_KEY_A, 0, true);
        bridge.sendKeyPress(LwjglGlfwKeycode.GLFW_KEY_A, 0, true);
        bridge.sendKeyPress(LwjglGlfwKeycode.GLFW_KEY_A, 0, false);
        assertEquals(Arrays.asList("key:29:down"), input.events);

        bridge.sendKeyPress(LwjglGlfwKeycode.GLFW_KEY_A, 0, false);
        assertEquals(Arrays.asList("key:29:down", "key:29:up"), input.events);
    }

    @Test
    public void releaseAllReleasesKeysAndMouseExactlyOnce() {
        bridge.sendKeyPress(LwjglGlfwKeycode.GLFW_KEY_DELETE, 0, true);
        bridge.sendMouseButton(LwjglGlfwKeycode.GLFW_MOUSE_BUTTON_RIGHT, true);
        bridge.releaseAll();
        bridge.releaseAll();

        assertEquals(Arrays.asList(
                "key:" + KeyEvent.KEYCODE_FORWARD_DEL + ":down",
                "mouse:3:down",
                "key:" + KeyEvent.KEYCODE_FORWARD_DEL + ":up",
                "mouse:3:up"), input.events);
    }

    @Test
    public void yukariScrollUsesNativeWheelDeltaAndDirection() {
        bridge.sendScroll(0, -1);
        bridge.sendScroll(0.5, 0);

        assertEquals(Arrays.asList("wheel:0.0:-120.0", "wheel:60.0:0.0"), input.events);
    }

    @Test
    public void everyBundledKeyboardBindingHasANativeMapping() {
        CustomControls layout = LayoutConverter.loadFromAssets(RuntimeEnvironment.getApplication(), "yukari.json");
        assertNotNull(layout);
        Set<Integer> keycodes = new LinkedHashSet<>();
        for (ControlData button : layout.mControlDataList)
            for (int keycode : button.keycodes)
                if (keycode > 0) keycodes.add(keycode);
        for (ControlDrawerData drawer : layout.mDrawerDataList) {
            for (int keycode : drawer.properties.keycodes)
                if (keycode > 0) keycodes.add(keycode);
            for (ControlData button : drawer.buttonProperties)
                for (int keycode : button.keycodes)
                    if (keycode > 0) keycodes.add(keycode);
        }

        for (int keycode : keycodes) {
            int before = input.events.size();
            bridge.sendKeyPress(keycode, 0, true);
            assertEquals("Missing down mapping for GLFW " + keycode, before + 1, input.events.size());
            bridge.sendKeyPress(keycode, 0, false);
            assertEquals("Missing up mapping for GLFW " + keycode, before + 2, input.events.size());
        }
    }

    private static final class RecordingInput implements InputStub {
        final List<String> events = new ArrayList<>();

        @Override
        public void sendMouseEvent(float x, float y, int whichButton, boolean buttonDown, boolean relative) {
            events.add("mouse:" + whichButton + (buttonDown ? ":down" : ":up"));
        }

        @Override
        public void sendMouseWheelEvent(float deltaX, float deltaY) {
            events.add("wheel:" + deltaX + ":" + deltaY);
        }

        @Override
        public boolean sendKeyEvent(int scanCode, int keyCode, boolean keyDown) {
            events.add("key:" + keyCode + (keyDown ? ":down" : ":up"));
            return true;
        }

        @Override public void sendTextEvent(byte[] utf8Bytes) {}
        @Override public void sendTouchEvent(int action, int pointerId, int x, int y) {}
        @Override public void sendStylusEvent(float x, float y, int pressure, int tiltX, int tiltY,
                                              int orientation, int buttons, boolean eraser, boolean mouseMode) {}
        @Override public void sendLockKeysState(int state) {}
    }
}
