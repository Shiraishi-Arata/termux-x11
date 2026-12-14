package com.termux.compositor;

import android.annotation.SuppressLint;
import android.view.MotionEvent;
import android.view.View;

import com.termux.compositor.input.OverlayPointerTracker;

/** Empty-screen child below control buttons; forwards an independent gesture to the normal X11 handler. */
final class CustomControlTouchpad extends View {
    private final MainActivity activity;
    private final OverlayPointerTracker tracker = new OverlayPointerTracker();

    CustomControlTouchpad(MainActivity activity) {
        super(activity);
        this.activity = activity;
        setClickable(true);
        setFocusable(false);
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event.getToolType(event.getActionIndex()) != MotionEvent.TOOL_TYPE_FINGER) {
            forward(event);
            return true;
        }

        MotionEvent normalized = tracker.normalize(event);
        if (normalized != null) {
            if (normalized.getActionMasked() == MotionEvent.ACTION_DOWN)
                activity.frm.requestUnbufferedDispatch(normalized);
            forward(normalized);
            normalized.recycle();
        }
        return true;
    }

    @Override
    public boolean onGenericMotionEvent(MotionEvent event) {
        forward(event);
        return true;
    }

    @Override
    public boolean onHoverEvent(MotionEvent event) {
        forward(event);
        return true;
    }

    private void forward(MotionEvent event) {
        activity.mInputHandler.handleTouchEvent(activity.frm, activity.getLorieView(), event);
    }

    void reset() {
        tracker.reset();
    }

    @Override
    protected void onDetachedFromWindow() {
        reset();
        super.onDetachedFromWindow();
    }
}
