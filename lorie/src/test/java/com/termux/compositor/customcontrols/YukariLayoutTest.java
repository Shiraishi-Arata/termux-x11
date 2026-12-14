package com.termux.compositor.customcontrols;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;
import android.view.MotionEvent;
import android.view.View;

import com.termux.compositor.customcontrols.buttons.ControlButton;
import com.termux.compositor.customcontrols.buttons.ControlInterface;
import com.termux.compositor.customcontrols.compat.AllSettings;
import com.termux.compositor.customcontrols.compat.CallbackBridge;
import com.termux.compositor.customcontrols.compat.ContextExecutor;
import com.termux.compositor.customcontrols.compat.PathManager;
import com.termux.compositor.customcontrols.compat.Tools;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class YukariLayoutTest {
    private Context context;

    @Before
    public void setUp() {
        context = RuntimeEnvironment.getApplication();
        ContextExecutor.setContext(context);
        AllSettings.init(context);
        PathManager.init(context);
        Tools.initMetrics(context);
    }

    @Test
    public void bundledProfileLoadsEveryControlAndExpression() {
        CustomControls data = LayoutConverter.loadFromAssets(context, PathManager.DEFAULT_LAYOUT_ASSET);
        assertNotNull(data);
        assertEquals(8, data.version);
        assertEquals(89, data.mControlDataList.size());
        assertEquals(1, data.mDrawerDataList.size());
        assertEquals(7, data.mDrawerDataList.get(0).buttonProperties.size());
        assertTrue(data.mJoystickDataList.isEmpty());

        ControlLayout controls = new ControlLayout(context);
        controls.loadLayout(data);
        assertEquals(97, controls.getButtonChildren().size());
        for (ControlInterface control : controls.getButtonChildren()) {
            View view = control.getControlView();
            assertTrue(control.getProperties().name, view.getLayoutParams().width > 0);
            assertTrue(control.getProperties().name, view.getLayoutParams().height > 0);
            assertTrue(control.getProperties().name, Float.isFinite(view.getX()));
            assertTrue(control.getProperties().name, Float.isFinite(view.getY()));
        }
    }

    @Test
    public void fittingAndRefreshingGeometryIsIdempotent() {
        ControlLayout controls = new ControlLayout(context);
        controls.loadLayout(LayoutConverter.loadFromAssets(context, PathManager.DEFAULT_LAYOUT_ASSET));
        controls.fitToScreen();
        float[][] expected = geometry(controls);

        controls.refreshControlButtonPositions();
        controls.fitToScreen();
        float[][] actual = geometry(controls);
        for (int i = 0; i < expected.length; i++)
            assertArrayEquals(controls.getButtonChildren().get(i).getProperties().name, expected[i], actual[i], 0.001f);
    }

    @Test
    public void buttonTouchUsesOnlyTheOwningLayoutsBridge() {
        ControlLayout first = new ControlLayout(context);
        ControlLayout second = new ControlLayout(context);
        first.loadLayout(LayoutConverter.loadFromAssets(context, PathManager.DEFAULT_LAYOUT_ASSET));
        second.loadLayout(LayoutConverter.loadFromAssets(context, PathManager.DEFAULT_LAYOUT_ASSET));
        RecordingBridge firstBridge = new RecordingBridge();
        RecordingBridge secondBridge = new RecordingBridge();
        first.setInputBridge(firstBridge);
        second.setInputBridge(secondBridge);

        touch(findT(first));
        assertEquals(Arrays.asList("key:84:down", "key:84:up"), firstBridge.events);
        assertTrue(secondBridge.events.isEmpty());

        touch(findT(second));
        assertEquals(Arrays.asList("key:84:down", "key:84:up"), secondBridge.events);
        assertEquals(2, firstBridge.events.size());
    }

    private static ControlButton findT(ControlLayout controls) {
        for (ControlInterface control : controls.getButtonChildren())
            if ("t".equals(control.getProperties().name)) return (ControlButton) control;
        throw new AssertionError("Yukari T button not found");
    }

    private static void touch(ControlButton button) {
        MotionEvent down = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, 1, 1, 0);
        MotionEvent up = MotionEvent.obtain(0, 1, MotionEvent.ACTION_UP, 1, 1, 0);
        button.onTouchEvent(down);
        button.onTouchEvent(up);
        down.recycle();
        up.recycle();
    }

    private static final class RecordingBridge implements CallbackBridge.InputBridge {
        final List<String> events = new ArrayList<>();

        @Override
        public void sendKeyPress(int keycode, int mods, boolean isDown) {
            events.add("key:" + keycode + (isDown ? ":down" : ":up"));
        }

        @Override public void sendMouseButton(int button, boolean isDown) {}
        @Override public void sendScroll(double xoffset, double yoffset) {}
        @Override public void setModifiers(int keycode, boolean isDown) {}
    }

    private static float[][] geometry(ControlLayout controls) {
        float[][] result = new float[controls.getButtonChildren().size()][];
        for (int i = 0; i < result.length; i++) {
            View view = controls.getButtonChildren().get(i).getControlView();
            result[i] = new float[]{view.getX(), view.getY(), view.getLayoutParams().width, view.getLayoutParams().height};
        }
        return result;
    }
}
