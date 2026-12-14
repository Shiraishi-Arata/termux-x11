package com.termux.compositor.input;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import android.app.Application;
import android.view.MotionEvent;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class OverlayPointerTrackerTest {
    @Test
    public void pointerDownAfterButtonStartsIndependentGesture() {
        OverlayPointerTracker tracker = new OverlayPointerTracker();
        MotionEvent secondFinger = event(100, 200, MotionEvent.ACTION_POINTER_DOWN, 7);
        MotionEvent normalized = tracker.normalize(secondFinger);
        assertEquals(MotionEvent.ACTION_DOWN, normalized.getActionMasked());
        assertEquals(200, normalized.getDownTime());
        assertEquals(7, normalized.getPointerId(0));
        normalized.recycle();

        MotionEvent move = tracker.normalize(event(100, 210, MotionEvent.ACTION_MOVE, 7));
        assertEquals(MotionEvent.ACTION_MOVE, move.getActionMasked());
        assertEquals(200, move.getDownTime());
        assertEquals(7, move.getPointerId(0));
        move.recycle();

        MotionEvent up = tracker.normalize(event(100, 220, MotionEvent.ACTION_POINTER_UP, 7));
        assertEquals(MotionEvent.ACTION_UP, up.getActionMasked());
        assertEquals(200, up.getDownTime());
        up.recycle();

        assertNull(tracker.normalize(event(100, 230, MotionEvent.ACTION_MOVE, 7)));
    }

    private static MotionEvent event(long downTime, long eventTime, int action, int pointerId) {
        MotionEvent.PointerProperties properties = new MotionEvent.PointerProperties();
        properties.id = pointerId;
        properties.toolType = MotionEvent.TOOL_TYPE_FINGER;
        MotionEvent.PointerCoords coords = new MotionEvent.PointerCoords();
        coords.x = 100;
        coords.y = 200;
        coords.pressure = 0.75f;
        return MotionEvent.obtain(downTime, eventTime, action, 1,
                new MotionEvent.PointerProperties[]{properties}, new MotionEvent.PointerCoords[]{coords},
                0, 0, 1, 1, 0, 0, 0, 0);
    }
}
