package com.termux.compositor.customcontrols.buttons;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.View;

/** Small self-contained joystick used by the custom-control overlay. */
class JoystickView extends View {
    interface OnMoveListener {
        void onMove(int angle, int strength);
        void onForwardLock(boolean isLocked);
    }

    private static final int NO_POINTER = -1;
    private final Paint backgroundPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint knobPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private OnMoveListener listener;
    private int activePointerId = NO_POINTER;
    private int deadzone = 35;
    private int forwardLockDistance;
    private boolean fixedCenter = true;
    private boolean autoReCenterButton = true;
    private boolean forwardLocked;
    private float baseCenterX;
    private float baseCenterY;
    private float knobX;
    private float knobY;
    private float movementRadius = 1f;

    JoystickView(Context context) {
        super(context);
        backgroundPaint.setStyle(Paint.Style.FILL);
        backgroundPaint.setColor(Color.TRANSPARENT);
        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setColor(Color.TRANSPARENT);
        knobPaint.setStyle(Paint.Style.FILL);
        knobPaint.setColor(0x66FFFFFF);
        setClickable(true);
    }

    void setOnMoveListener(OnMoveListener listener) {
        this.listener = listener;
    }

    void setDeadzone(int deadzone) {
        this.deadzone = Math.max(0, Math.min(100, deadzone));
    }

    void setFixedCenter(boolean fixedCenter) {
        this.fixedCenter = fixedCenter;
        recenter();
    }

    void setAutoReCenterButton(boolean autoReCenter) {
        autoReCenterButton = autoReCenter;
    }

    void setForwardLockDistance(int distance) {
        forwardLockDistance = Math.max(0, distance);
        if (distance == 0) setForwardLocked(false);
    }

    void setBorderWidth(int width) {
        borderPaint.setStrokeWidth(Math.max(0, width));
        updateGeometry();
        invalidate();
    }

    void setBorderColor(int color) {
        borderPaint.setColor(color);
        invalidate();
    }

    @Override
    public void setBackgroundColor(int color) {
        backgroundPaint.setColor(color);
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        updateGeometry();
        recenter();
    }

    private void updateGeometry() {
        float centerX = getWidth() / 2f;
        float centerY = getHeight() / 2f;
        movementRadius = Math.max(1f, Math.min(getWidth(), getHeight()) * 0.375f
                - borderPaint.getStrokeWidth() / 2f);
        if (fixedCenter || activePointerId == NO_POINTER) {
            baseCenterX = centerX;
            baseCenterY = centerY;
        }
    }

    private void recenter() {
        baseCenterX = getWidth() / 2f;
        baseCenterY = getHeight() / 2f;
        knobX = baseCenterX;
        knobY = baseCenterY;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float centerX = getWidth() / 2f;
        float centerY = getHeight() / 2f;
        float radius = Math.min(getWidth(), getHeight()) * 0.375f;
        float knobRadius = Math.min(getWidth(), getHeight()) * 0.125f;
        canvas.drawCircle(centerX, centerY, Math.max(0f, radius - borderPaint.getStrokeWidth() / 2f), backgroundPaint);
        if (borderPaint.getStrokeWidth() > 0) canvas.drawCircle(centerX, centerY, radius, borderPaint);
        canvas.drawCircle(forwardLocked ? centerX : knobX,
                forwardLocked ? centerY - radius : knobY, knobRadius, knobPaint);
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled()) return false;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                float radius = Math.min(getWidth(), getHeight()) * 0.375f + borderPaint.getStrokeWidth();
                if (Math.hypot(event.getX() - getWidth() / 2f, event.getY() - getHeight() / 2f) > radius)
                    return false;
                activePointerId = event.getPointerId(event.getActionIndex());
                if (!fixedCenter) {
                    baseCenterX = event.getX();
                    baseCenterY = event.getY();
                }
                updateFromTouch(event.getX(), event.getY());
                return true;

            case MotionEvent.ACTION_POINTER_DOWN:
                if (activePointerId == NO_POINTER) {
                    activePointerId = event.getPointerId(event.getActionIndex());
                    if (!fixedCenter) {
                        baseCenterX = event.getX(event.getActionIndex());
                        baseCenterY = event.getY(event.getActionIndex());
                    }
                }
                return true;

            case MotionEvent.ACTION_MOVE:
                int index = event.findPointerIndex(activePointerId);
                if (index >= 0) updateFromTouch(event.getX(index), event.getY(index));
                return activePointerId != NO_POINTER;

            case MotionEvent.ACTION_POINTER_UP:
                if (event.getPointerId(event.getActionIndex()) == activePointerId) finishTouch();
                return true;

            case MotionEvent.ACTION_UP:
                finishTouch();
                return true;

            case MotionEvent.ACTION_CANCEL:
                release();
                return true;

            default:
                return false;
        }
    }

    private void updateFromTouch(float x, float y) {
        float dx = x - baseCenterX;
        float dy = y - baseCenterY;
        float distance = (float) Math.hypot(dx, dy);
        if (distance > movementRadius) {
            dx *= movementRadius / distance;
            dy *= movementRadius / distance;
            distance = movementRadius;
        }
        knobX = baseCenterX + dx;
        knobY = baseCenterY + dy;

        if (forwardLockDistance > 0) {
            // Match the reference control: dragging above the view latches forward motion.
            setForwardLocked(y < -forwardLockDistance);
        }
        if (forwardLocked) {
            notifyMove(90, 100);
        } else {
            int angle = (int) Math.toDegrees(Math.atan2(-dy, dx));
            if (angle < 0) angle += 360;
            int strength = Math.min(100, Math.round(distance * 100f / movementRadius));
            notifyMove(angle, strength < deadzone ? 0 : strength);
        }
        invalidate();
    }

    private void finishTouch() {
        activePointerId = NO_POINTER;
        if (autoReCenterButton) {
            knobX = baseCenterX;
            knobY = baseCenterY;
        }
        if (!forwardLocked) notifyMove(0, 0);
        else notifyMove(90, 100);
        invalidate();
    }

    private void setForwardLocked(boolean locked) {
        if (forwardLocked == locked) return;
        forwardLocked = locked;
        if (listener != null) listener.onForwardLock(locked);
    }

    private void notifyMove(int angle, int strength) {
        if (listener != null) listener.onMove(angle, strength);
    }

    /** Releases direction and forward-lock state, including a latched forward lock. */
    void release() {
        activePointerId = NO_POINTER;
        setForwardLocked(false);
        notifyMove(0, 0);
        recenter();
    }

    @Override
    protected void onDetachedFromWindow() {
        release();
        super.onDetachedFromWindow();
    }
}
