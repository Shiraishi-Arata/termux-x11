// Copyright 2015 The Chromium Authors
// Use of this source code is governed by a BSD-style license that can be
// found in the LICENSE file.

package com.termux.compositor.input;

import android.content.Context;
import android.graphics.PointF;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.ViewConfiguration;

/**
 * This interface defines the methods used to customize input handling for
 * a particular strategy.  The implementing class is responsible for sending
 * remote input events and defining implementation specific behavior.
 */
public interface InputStrategyInterface {
    /**
     * Called when a user tap has been detected.
     *
     * @param button The button value for the tap event.
     */
    void onTap(int button);

    /**
     * Called when the user has put one or more fingers down on the screen for a period of time.
     *
     * @param button The button value for the tap event.
     * @return A boolean representing whether the event was handled.
     */
    boolean onPressAndHold(int button, boolean force);

    /**
     * Called when a MotionEvent is received.  This method allows the input strategy to store or
     * react to specific MotionEvents as needed.
     *
     * @param event The original event for the current touch motion.
     */
    void onMotionEvent(MotionEvent event);

    /**
     * Called when the user is attempting to scroll/pan the remote UI.
     *
     * @param distanceX The distance moved along the x-axis.
     * @param distanceY The distance moved along the y-axis.
     */
    void onScroll(float distanceX, float distanceY);

    class NullInputStrategy implements InputStrategyInterface {
        @Override public void onTap(int button) {}
        @Override public boolean onPressAndHold(int button, boolean force) { return false; }
        @Override public void onScroll(float distanceX, float distanceY) {}
        @Override public void onMotionEvent(MotionEvent event) {}
    }

    /**
     * This class receives local touch events and translates them into the appropriate mouse based
     * events for the remote host.  The net result is that the local input method feels like a touch
     * interface but the remote host will be given mouse events to inject.
     */
    class SimulatedTouchInputStrategy implements InputStrategyInterface {
        /** Used to adjust the size of the region used for double tap detection. */
        private static final float DOUBLE_TAP_SLOP_SCALE_FACTOR = 0.25f;

        private final RenderData mRenderData;
        private final InputEventSender mInjector;

        /**
         * Stores the time of the most recent left button single tap processed.
         */
        private long mLastTapTimeInMs;

        /**
         * Stores the position of the last left button single tap processed.
         */
        private PointF mLastTapPoint;

        /**
         * The maximum distance, in pixels, between two points in order for them to be considered a
         * double tap gesture.
         */
        private final int mDoubleTapSlopSquareInPx;

        /**
         * The interval, measured in milliseconds, in which two consecutive left button taps must
         * occur in order to be considered a double tap gesture.
         */
        private final long mDoubleTapDurationInMs;

        /** Mouse-button currently held down, or BUTTON_UNDEFINED otherwise. */
        private int mHeldButton = InputStub.BUTTON_UNDEFINED;

        private final int mTouchSlop;
        private float mDownX, mDownY;
        private boolean mSingleFinger;

        public SimulatedTouchInputStrategy(
                RenderData renderData, InputEventSender injector, Context context) {
            if (injector == null)
                throw new NullPointerException();
            mRenderData = renderData;
            mInjector = injector;

            mDoubleTapDurationInMs = ViewConfiguration.getDoubleTapTimeout();

            // In order to detect whether the user is attempting to double tap a target, we define a
            // region around the first point within which the second tap must occur.  The standard way
            // to do this in an Android UI (meaning a UI comprised of UI elements which conform to the
            // visual guidelines for the platform which are 'Touch Friendly') is to use the
            // getScaledDoubleTapSlop() value for checking this distance (or use a GestureDetector).
            // Our scenario is a bit different as our UI consists of an image of a remote machine where
            // the UI elements were probably designed for mouse and keyboard (meaning smaller targets)
            // and the image itself which can be zoomed to change the size of the targets.  Ths adds up
            // to the target to be invoked often being either larger or much smaller than a standard
            // Android UI element.  Our approach to this problem is to make double-tap detection
            // consistent regardless of the zoom level or remote target size so that the user can rely
            // on their muscle memory when interacting with our UI.  With respect to the original
            // problem, getScaledDoubleTapSlop() gives a value which is optimized for an Android based
            // UI however this value is too large for interacting with remote elements in our app.
            // Our solution is to use the original value from getScaledDoubleTapSlop() (which includes
            // scaling to account for display differences between devices) and apply a fudge/scale
            // factor to make the interaction more intuitive and useful for our scenario.
            ViewConfiguration config = ViewConfiguration.get(context);
            int scaledDoubleTapSlopInPx = config.getScaledDoubleTapSlop();
            scaledDoubleTapSlopInPx = (int) (scaledDoubleTapSlopInPx * DOUBLE_TAP_SLOP_SCALE_FACTOR);
            mDoubleTapSlopSquareInPx = scaledDoubleTapSlopInPx * scaledDoubleTapSlopInPx;
            mTouchSlop = config.getScaledTouchSlop();
        }

        @Override
        public void onTap(int button) {
            PointF currentTapPoint = mRenderData.getCursorPosition();
            if (button == InputStub.BUTTON_LEFT) {
                // Left clicks are handled a little differently than the events for other buttons.
                // This is needed because translating touch events to mouse events has a problem with
                // location consistency for double clicks.  If you take the center location of each tap
                // and inject them as mouse clicks, the distance between those two points will often
                // cause the remote OS to recognize the gesture as two distinct clicks instead of a
                // double click.  In order to increase the success rate of double taps/clicks, we
                // squirrel away the time and coordinates of each single tap and if we detect the user
                // attempting a double tap, we use the original event's location for that second tap.
                long tapInterval = SystemClock.uptimeMillis() - mLastTapTimeInMs;
                if (isDoubleTap(currentTapPoint.x, currentTapPoint.y, tapInterval)) {
                    moveCursor(mLastTapPoint.x, mLastTapPoint.y);
                    mLastTapPoint = null;
                    mLastTapTimeInMs = 0;
                } else {
                    mLastTapPoint = currentTapPoint;
                    mLastTapTimeInMs = SystemClock.uptimeMillis();
                }
            } else {
                mLastTapPoint = null;
                mLastTapTimeInMs = 0;
            }

            mInjector.sendMouseClick(button, false);
        }

        @Override
        public boolean onPressAndHold(int button, boolean force) {
            mInjector.sendMouseDown(button, false);
            mHeldButton = button;
            return true;
        }

        @Override
        public void onScroll(float distanceX, float distanceY) {
            mInjector.sendMouseWheelEvent(distanceX, distanceY);
        }

        @Override
        public void onMotionEvent(MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    mDownX = event.getX();
                    mDownY = event.getY();
                    mSingleFinger = true;
                    break;

                case MotionEvent.ACTION_MOVE:
                    if (!mSingleFinger || event.getPointerCount() != 1)
                        break;

                    // Presses the left button once the finger leaves the touch slop and moves the cursor along with it.
                    if (mHeldButton == InputStub.BUTTON_UNDEFINED) {
                        if (Math.hypot(event.getX() - mDownX, event.getY() - mDownY) <= mTouchSlop)
                            break;

                        moveCursorToScreenPoint(mDownX, mDownY);
                        onPressAndHold(InputStub.BUTTON_LEFT, false);
                    }
                    moveCursorToScreenPoint(event.getX(), event.getY());
                    break;

                case MotionEvent.ACTION_POINTER_DOWN:
                    mSingleFinger = false;
                    // fall through
                case MotionEvent.ACTION_UP:
                    if (mHeldButton != InputStub.BUTTON_UNDEFINED) {
                        mInjector.sendMouseUp(mHeldButton, false);
                        mHeldButton = InputStub.BUTTON_UNDEFINED;
                    }
                    break;

                default:
                    break;
            }
        }

        private void moveCursorToScreenPoint(float screenX, float screenY) {
            PointF point = mRenderData.mapScreenPoint(screenX, screenY);
            moveCursor(point.x, point.y);
        }

        private void moveCursor(float x, float y) {
            if (mRenderData.setCursorPosition(x, y))
                mInjector.sendCursorMove((int) x, (int) y, false);
        }

        private boolean isDoubleTap(float currentX, float currentY, long tapInterval) {
            if (tapInterval > mDoubleTapDurationInMs || mLastTapPoint == null) {
                return false;
            }

            // Convert the image based coordinates back to screen coordinates so the user experiences
            // consistent double tap behavior regardless of zoom level.
            //
            float[] currentValues = {currentX * mRenderData.scale.x, currentY * mRenderData.scale.y};
            float[] previousValues = {mLastTapPoint.x * mRenderData.scale.x, mLastTapPoint.y * mRenderData.scale.y};

            int deltaX = (int) (currentValues[0] - previousValues[0]);
            int deltaY = (int) (currentValues[1] - previousValues[1]);
            return ((deltaX * deltaX + deltaY * deltaY) <= mDoubleTapSlopSquareInPx);
        }
    }

    /**
     * Defines a set of behavior and methods to simulate trackpad behavior when responding to
     * local input event data.  This class is also responsible for forwarding input event data
     * to the remote host for injection there.
     */
    class TrackpadInputStrategy implements InputStrategyInterface {
        private final InputEventSender mInjector;
        private final RenderData mRenderData;
        private final float[] mMapped = new float[2];
        private final float[] mLastMapped = new float[2];

        /** Mouse-button currently held down, or BUTTON_UNDEFINED otherwise. */
        private int mHeldButton = InputStub.BUTTON_UNDEFINED;

        /** Last single-finger raw screen position. The surface point is
         * recomputed with the current transform on every move, so a transform
         * change mid-gesture cannot leave a stale anchor and cause a jump. */
        private float mLastRawX, mLastRawY;
        private boolean mHasLast = false;

        /** Set when a finger goes up while another is down: the next
         * single-finger move must only re-anchor, never emit a delta.
         * Otherwise the delta is computed against the lifted finger's
         * (stale) anchor and injects a huge jump. */
        private boolean mPendingReanchor = false;

        public TrackpadInputStrategy(InputEventSender injector, RenderData renderData) {
            if ((mInjector = injector) == null)
                throw new NullPointerException();
            if ((mRenderData = renderData) == null)
                throw new NullPointerException();
        }

        @Override
        public void onTap(int button) {
            mInjector.sendMouseClick(button, true);
        }

        @Override
        public boolean onPressAndHold(int button, boolean force) {
            if (mInjector.tapToMove && !force)
                return false;

            mInjector.sendMouseDown(button, true);
            mHeldButton = button;
            return true;
        }

        @Override
        public void onScroll(float distanceX, float distanceY) {
            mInjector.sendMouseWheelEvent(distanceX, distanceY);
        }

        @Override
        public void onMotionEvent(MotionEvent event) {
            int action = event.getActionMasked();
            switch (action) {
                case MotionEvent.ACTION_DOWN:
                    mLastRawX = event.getX();
                    mLastRawY = event.getY();
                    mHasLast = true;
                    mPendingReanchor = false;
                    InputLog.logf("trackpad", "DOWN ptr=%d raw=%.2f,%.2f hasLast=%b", event.getPointerCount(), event.getX(), event.getY(), mHasLast);
                    break;

                case MotionEvent.ACTION_POINTER_DOWN:
                    mLastRawX = event.getX();
                    mLastRawY = event.getY();
                    mHasLast = true;
                    mPendingReanchor = false;
                    InputLog.logf("trackpad", "POINTER_DOWN ptr=%d raw=%.2f,%.2f hasLast=%b", event.getPointerCount(), event.getX(), event.getY(), mHasLast);
                    break;

                case MotionEvent.ACTION_MOVE:
                case MotionEvent.ACTION_HOVER_MOVE: {
                    if (mPendingReanchor && event.getPointerCount() == 1) {
                        // A finger went up while another was down. Re-anchor to
                        // the remaining finger and drop this event: emitting a
                        // delta here would measure from the lifted finger.
                        mLastRawX = event.getX();
                        mLastRawY = event.getY();
                        mRenderData.mapScreenPoint(mLastRawX, mLastRawY, mLastMapped);
                        mHasLast = true;
                        mPendingReanchor = false;
                        InputLog.logf("trackpad", "REANCHOR ptr=1 raw=%.2f,%.2f mapped=%.2f,%.2f",
                                mLastRawX, mLastRawY, mLastMapped[0], mLastMapped[1]);
                        break;
                    }

                    if (!mHasLast || event.getPointerCount() != 1) {
                        // No anchor (e.g. hover before a press) or a multi-finger
                        // gesture: the gesture detectors handle it, don't move the
                        // cursor here.
                        mLastRawX = event.getX();
                        mLastRawY = event.getY();
                        mHasLast = true;
                        break;
                    }

                    mRenderData.mapScreenPoint(mLastRawX, mLastRawY, mLastMapped);
                    mRenderData.mapScreenPoint(event.getX(), event.getY(), mMapped);
                    final float oldLastRawX = mLastRawX, oldLastRawY = mLastRawY;
                    final float oldLastMappedX = mLastMapped[0], oldLastMappedY = mLastMapped[1];
                    float dx = mMapped[0] - mLastMapped[0];
                    float dy = mMapped[1] - mLastMapped[1];
                    mLastRawX = event.getX();
                    mLastRawY = event.getY();

                    // Match the previous GestureListener.onScroll() -> moveCursorByOffset()
                    // net direction: onScroll distances are reversed, and
                    // moveCursorByOffset() negated them, so the cursor moved in
                    // the same direction as the finger. Doing it here (instead
                    // of only in onScroll) means one-finger trackpad movement
                    // works even when the gesture detector does not emit onScroll.
                    InputLog.logf("trackpad", "MOVE ptr=%d raw=%.2f,%.2f mapped=%.2f,%.2f lastRaw=%.2f,%.2f lastMapped=%.2f,%.2f d=%.2f,%.2f hasLast=%b",
                            event.getPointerCount(), event.getX(), event.getY(), mMapped[0], mMapped[1],
                            oldLastRawX, oldLastRawY, oldLastMappedX, oldLastMappedY, dx, dy, mHasLast);
                    mInjector.sendCursorMove(dx, dy, true);
                    break;
                }

                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (mHeldButton != InputStub.BUTTON_UNDEFINED) {
                        mInjector.sendMouseUp(mHeldButton, true);
                        mHeldButton = InputStub.BUTTON_UNDEFINED;
                    }
                    InputLog.logf("trackpad", "UP/CANCEL ptr=%d hasLast=%b", event.getPointerCount(), mHasLast);
                    mHasLast = false;
                    mPendingReanchor = false;
                    break;

                case MotionEvent.ACTION_POINTER_UP:
                    // Do not anchor to pointerCount - 1: that is the lifted
                    // finger, not the one that stays down. The remaining
                    // finger's position arrives with the next MOVE, so defer
                    // the re-anchor there (see REANCHOR above).
                    if (event.getPointerCount() > 1) {
                        mPendingReanchor = true;
                    } else {
                        mHasLast = false;
                        mPendingReanchor = false;
                    }
                    InputLog.logf("trackpad", "POINTER_UP ptr=%d pendingReanchor=%b hasLast=%b",
                            event.getPointerCount(), mPendingReanchor, mHasLast);
                    break;
            }
        }
    }
}
