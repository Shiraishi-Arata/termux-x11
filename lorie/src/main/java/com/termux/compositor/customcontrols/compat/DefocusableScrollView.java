package com.termux.compositor.customcontrols.compat;

import android.content.Context;
import android.graphics.Rect;
import android.util.AttributeSet;
import android.widget.ScrollView;

/** Ported from PojavLauncher: a ScrollView that can ignore child focus requests. */
public class DefocusableScrollView extends ScrollView {
    private boolean mKeepFocusing = false;

    public DefocusableScrollView(Context context) {
        super(context);
    }

    public DefocusableScrollView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public DefocusableScrollView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public DefocusableScrollView(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
    }

    public void setKeepFocusing(boolean shouldKeepFocusing) {
        mKeepFocusing = shouldKeepFocusing;
    }

    public boolean isKeepFocusing() {
        return mKeepFocusing;
    }

    @Override
    protected boolean onRequestFocusInDescendants(int direction, Rect previouslyFocusedRect) {
        if (mKeepFocusing) return false;
        return super.onRequestFocusInDescendants(direction, previouslyFocusedRect);
    }
}
