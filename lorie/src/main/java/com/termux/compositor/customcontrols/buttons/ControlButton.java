package com.termux.compositor.customcontrols.buttons;

import static com.termux.compositor.customcontrols.compat.LwjglGlfwKeycode.GLFW_KEY_UNKNOWN;

import android.annotation.SuppressLint;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.TextView;

import com.termux.compositor.customcontrols.compat.AllSettings;

import com.termux.compositor.customcontrols.compat.LwjglGlfwKeycode;
import com.termux.compositor.customcontrols.compat.MainActivity;
import com.termux.compositor.customcontrols.ControlData;
import com.termux.compositor.customcontrols.ControlLayout;
import com.termux.compositor.customcontrols.handleview.EditControlPopup;

import com.termux.compositor.customcontrols.compat.CallbackBridge;

@SuppressLint({"ViewConstructor", "AppCompatCustomView"})
public class ControlButton extends TextView implements ControlInterface {
    private final Paint mRectPaint = new Paint();
    protected ControlData mProperties;
    private final ControlLayout mControlLayout;

    /* Cache value from the ControlData radius for drawing purposes */
    private float mComputedRadius;

    protected boolean mIsToggled = false;
    protected boolean mIsPointerOutOfBounds = false;

    // YukariLauncher: long-press auto-repeat
    private final Handler mRepeatHandler = new Handler(Looper.getMainLooper());
    private final Runnable mRepeatRunnable = new Runnable() {
        @Override
        public void run() {
            if (!mProperties.repeatedlyEnabled) return;
            sendKeyPressesWithoutActivation(true);
            sendKeyPressesWithoutActivation(false);
            mRepeatHandler.postDelayed(this, getRepeatIntervalMs());
        }
    };

    public ControlButton(ControlLayout layout, ControlData properties) {
        super(layout.getContext());
        mControlLayout = layout;
        setGravity(Gravity.CENTER);
        setAllCaps(AllSettings.getButtonAllCaps().getValue());
        setTextColor(Color.WHITE);
        setPadding(4, 4, 4, 4);
        setTextSize(14); // Nullify the default size setting
        setOutlineProvider(null); // Disable shadow casting, removing one drawing pass

        //setOnLongClickListener(this);

        //When a button is created, the width/height has yet to be processed to fit the scaling.
        setProperties(preProcessProperties(properties, layout));

        injectBehaviors();
    }

    @Override
    public View getControlView() {return this;}

    public ControlData getProperties() {
        return mProperties;
    }

    public void setProperties(ControlData properties, boolean changePos) {
        mProperties = properties;
        ControlInterface.super.setProperties(properties, changePos);
        mComputedRadius = ControlInterface.super.computeCornerRadius(mProperties.cornerRadius);

        if (mProperties.isToggle) {
            //For the toggle layer
            final TypedValue value = new TypedValue();
            getContext().getTheme().resolveAttribute(androidx.appcompat.R.attr.colorAccent, value, true);
            mRectPaint.setColor(value.data);
            mRectPaint.setAlpha(128);
        } else {
            mRectPaint.setColor(Color.WHITE);
            mRectPaint.setAlpha(60);
        }

        setText(properties.name);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (mIsToggled || (!mProperties.isToggle && isActivated()))
            canvas.drawRoundRect(0, 0, getWidth(), getHeight(), mComputedRadius, mComputedRadius, mRectPaint);
    }


    public void loadEditValues(EditControlPopup editControlPopup){
        editControlPopup.loadValues(getProperties());
    }

    /** Add another instance of the ControlButton to the parent layout */
    public void cloneButton(){
        ControlData cloneData = new ControlData(getProperties());
        cloneData.dynamicX = "0.5 * ${screen_width}";
        cloneData.dynamicY = "0.5 * ${screen_height}";
        ((ControlLayout) getParent()).addControlButton(cloneData);
    }

    /** Remove any trace of this button from the layout */
    public void removeButton() {
        getControlLayoutParent().getLayout().mControlDataList.remove(getProperties());
        getControlLayoutParent().removeView(this);
    }


    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()){
            case MotionEvent.ACTION_MOVE:
                if(getProperties().passThruEnabled && CallbackBridge.isGrabbing()){
                    View gameSurface = getControlLayoutParent().getGameSurface();
                    if(gameSurface != null) gameSurface.dispatchTouchEvent(event);
                }

                // MotionEvent coordinates are local to this View.
                if(event.getX() < 0 || event.getX() > getWidth() ||
                        event.getY() < 0 || event.getY() > getHeight()){
                    if(getProperties().isSwipeable && !mIsPointerOutOfBounds){
                        if(!triggerToggle()) sendKeyPresses(false);
                    }
                    mIsPointerOutOfBounds = true;
                    getControlLayoutParent().onTouch(this, event);
                    break;
                }

                if(mIsPointerOutOfBounds) {
                    getControlLayoutParent().onTouch(this, event);
                    if(getProperties().isSwipeable && !getProperties().isToggle){
                        sendKeyPresses(true);
                    }
                }
                mIsPointerOutOfBounds = false;
                break;

            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN:
                if(!getProperties().isToggle){
                    if(getProperties().repeatedlyEnabled){
                        setActivated(true);
                        sendKeyPressesWithoutActivation(true);
                        sendKeyPressesWithoutActivation(false);
                        startButtonRepeat();
                    }else{
                        sendKeyPresses(true);
                    }
                }
                break;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP:
                if(getProperties().passThruEnabled){
                    View gameSurface = getControlLayoutParent().getGameSurface();
                    if(gameSurface != null) gameSurface.dispatchTouchEvent(event);
                }
                if(mIsPointerOutOfBounds) getControlLayoutParent().onTouch(this, event);
                mIsPointerOutOfBounds = false;

                if(!triggerToggle()) {
                    if(getProperties().repeatedlyEnabled){
                        stopButtonRepeat();
                        setActivated(false);
                    }else{
                        sendKeyPresses(false);
                    }
                }
                break;

            case MotionEvent.ACTION_CANCEL:
                if(getProperties().passThruEnabled){
                    View gameSurface = getControlLayoutParent().getGameSurface();
                    if(gameSurface != null) gameSurface.dispatchTouchEvent(event);
                }
                releaseAllInputs();
                break;

            default:
                return false;
        }

        return super.onTouchEvent(event);
    }



    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    public boolean triggerToggle(){
        //returns true a the toggle system is triggered
        if(mProperties.isToggle){
            mIsToggled = !mIsToggled;
            invalidate();
            sendKeyPresses(mIsToggled);
            return true;
        }
        return false;
    }

    public void sendKeyPresses(boolean isDown){
        setActivated(isDown);
        sendKeyPressesWithoutActivation(isDown);
    }

    private void sendKeyPressesWithoutActivation(boolean isDown){
        for(int keycode : mProperties.keycodes){
            if(keycode > GLFW_KEY_UNKNOWN){
                mControlLayout.sendKeyPress(keycode, mControlLayout.getCurrentMods(), isDown);
                mControlLayout.setModifiers(keycode, isDown);
            }else if (keycode < GLFW_KEY_UNKNOWN){
                sendSpecialKey(keycode, isDown);
            }
        }
    }

    // YukariLauncher: long-press auto-repeat
    private int getRepeatIntervalMs(){
        int cps = Math.max(1, mProperties.repeatCps);
        return Math.max(1, 1000 / cps);
    }

    private void startButtonRepeat(){
        stopButtonRepeat();
        mRepeatHandler.postDelayed(mRepeatRunnable, Math.max(0, mProperties.repeatLongPressDelayMs));
    }

    private void stopButtonRepeat(){
        mRepeatHandler.removeCallbacks(mRepeatRunnable);
    }

    private void sendSpecialKey(int keycode, boolean isDown){
        switch (keycode) {
            case ControlData.SPECIALBTN_KEYBOARD:
                if(isDown) MainActivity.showKeyboard(getContext());
                break;

            case ControlData.SPECIALBTN_TOGGLECTRL:
                if(isDown) getControlLayoutParent().toggleControlVisible();
                break;

            case ControlData.SPECIALBTN_VIRTUALMOUSE:
                if(isDown) MainActivity.toggleMouse(getContext());
                break;

            case ControlData.SPECIALBTN_MOUSEPRI:
                mControlLayout.sendMouseButton(LwjglGlfwKeycode.GLFW_MOUSE_BUTTON_LEFT, isDown);
                break;

            case ControlData.SPECIALBTN_MOUSEMID:
                mControlLayout.sendMouseButton(LwjglGlfwKeycode.GLFW_MOUSE_BUTTON_MIDDLE, isDown);
                break;

            case ControlData.SPECIALBTN_MOUSESEC:
                mControlLayout.sendMouseButton(LwjglGlfwKeycode.GLFW_MOUSE_BUTTON_RIGHT, isDown);
                break;

            case ControlData.SPECIALBTN_SCROLLDOWN:
                if (!isDown) mControlLayout.sendScroll(0, 1d);
                break;

            case ControlData.SPECIALBTN_SCROLLUP:
                if (!isDown) mControlLayout.sendScroll(0, -1d);
                break;
            case ControlData.SPECIALBTN_MENU:
                mControlLayout.notifyAppMenu();
                break;

            case ControlData.SPECIALBTN_SUPER:
                mControlLayout.sendKeyPress(LwjglGlfwKeycode.GLFW_KEY_LEFT_SUPER, mControlLayout.getCurrentMods(), isDown);
                mControlLayout.setModifiers(LwjglGlfwKeycode.GLFW_KEY_LEFT_SUPER, isDown);
                break;
        }
    }

    /** Cancel repeat and release every key without synthesizing scroll actions. */
    public void releaseAllInputs() {
        stopButtonRepeat();
        for (int keycode : mProperties.keycodes) {
            if (keycode > GLFW_KEY_UNKNOWN) {
                mControlLayout.sendKeyPress(keycode, mControlLayout.getCurrentMods(), false);
                mControlLayout.setModifiers(keycode, false);
            } else if (keycode == ControlData.SPECIALBTN_MOUSEPRI) {
                mControlLayout.sendMouseButton(LwjglGlfwKeycode.GLFW_MOUSE_BUTTON_LEFT, false);
            } else if (keycode == ControlData.SPECIALBTN_MOUSEMID) {
                mControlLayout.sendMouseButton(LwjglGlfwKeycode.GLFW_MOUSE_BUTTON_MIDDLE, false);
            } else if (keycode == ControlData.SPECIALBTN_MOUSESEC) {
                mControlLayout.sendMouseButton(LwjglGlfwKeycode.GLFW_MOUSE_BUTTON_RIGHT, false);
            } else if (keycode == ControlData.SPECIALBTN_SUPER) {
                mControlLayout.sendKeyPress(LwjglGlfwKeycode.GLFW_KEY_LEFT_SUPER, mControlLayout.getCurrentMods(), false);
                mControlLayout.setModifiers(LwjglGlfwKeycode.GLFW_KEY_LEFT_SUPER, false);
            }
        }
        mIsToggled = false;
        mIsPointerOutOfBounds = false;
        setActivated(false);
        invalidate();
    }

    @Override
    protected void onDetachedFromWindow() {
        releaseAllInputs();
        super.onDetachedFromWindow();
    }

    @Override
    public boolean hasOverlappingRendering() {
        return false;
    }
}
