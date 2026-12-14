package com.termux.compositor.input;

import android.view.MotionEvent;

/** Gives an empty-screen pointer its own gesture when a control already owns another pointer. */
public final class OverlayPointerTracker {
    private boolean active;
    private long downTime;

    /**
     * Returns an independent gesture event, or {@code null} for movement without a gesture start.
     * The caller owns and must recycle the returned event.
     */
    public MotionEvent normalize(MotionEvent event) {
        final int actionMasked = event.getActionMasked();
        final boolean starts = !active && (actionMasked == MotionEvent.ACTION_DOWN
                || actionMasked == MotionEvent.ACTION_POINTER_DOWN);
        if (!active && !starts)
            return null;

        if (starts) {
            active = true;
            downTime = actionMasked == MotionEvent.ACTION_DOWN ? event.getDownTime() : event.getEventTime();
        }

        int action = event.getAction();
        boolean ends = actionMasked == MotionEvent.ACTION_UP || actionMasked == MotionEvent.ACTION_CANCEL;
        if (starts && actionMasked == MotionEvent.ACTION_POINTER_DOWN)
            action = MotionEvent.ACTION_DOWN;
        if (actionMasked == MotionEvent.ACTION_POINTER_UP && event.getPointerCount() == 1) {
            action = MotionEvent.ACTION_UP;
            ends = true;
        }

        int count = event.getPointerCount();
        MotionEvent.PointerProperties[] properties = new MotionEvent.PointerProperties[count];
        MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[count];
        for (int i = 0; i < count; i++) {
            properties[i] = new MotionEvent.PointerProperties();
            coords[i] = new MotionEvent.PointerCoords();
            event.getPointerProperties(i, properties[i]);
            event.getPointerCoords(i, coords[i]);
        }
        MotionEvent normalized = MotionEvent.obtain(downTime, event.getEventTime(), action, count,
                properties, coords, event.getMetaState(), event.getButtonState(),
                event.getXPrecision(), event.getYPrecision(), event.getDeviceId(),
                event.getEdgeFlags(), event.getSource(), event.getFlags());
        if (ends)
            active = false;
        return normalized;
    }

    public void reset() {
        active = false;
    }
}
