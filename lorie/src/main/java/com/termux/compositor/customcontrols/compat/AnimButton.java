package com.termux.compositor.customcontrols.compat;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.util.AttributeSet;
import android.util.TypedValue;

import androidx.appcompat.widget.AppCompatButton;

/**
 * Flat keyboard-key style button, matching YukariLauncher's {@code AnimButton}.
 * Uses standard theme colours so it looks right in light and dark mode.
 */
public class AnimButton extends AppCompatButton {

    public AnimButton(Context context) {
        super(context);
        init();
    }

    public AnimButton(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public AnimButton(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init() {
        setAllCaps(false);
        setMinWidth(0);
        setMinimumWidth(0);
        setMinHeight(0);
        setMinimumHeight(0);
        setPadding(0, 0, 0, 0);
        setIncludeFontPadding(false);

        int fillColor = resolveColor(android.R.attr.colorBackground);
        int strokeColor = resolveColor(android.R.attr.listDivider);

        GradientDrawable shape = new GradientDrawable();
        shape.setShape(GradientDrawable.RECTANGLE);
        shape.setCornerRadius(dp(4));
        shape.setColor(fillColor);
        shape.setStroke(Math.max(1, Math.round(dp(1))), strokeColor);

        setBackground(new RippleDrawable(ColorStateList.valueOf(0x22FFFFFF), shape, null));
        int textColor = resolveColor(android.R.attr.textColor);
        if (Color.alpha(textColor) == 0 || textColor == fillColor) {
            boolean lightBackground = 0.299 * Color.red(fillColor) + 0.587 * Color.green(fillColor)
                    + 0.114 * Color.blue(fillColor) > 153;
            textColor = lightBackground ? Color.BLACK : Color.WHITE;
        }
        setTextColor(textColor);
        setTextSize(TypedValue.COMPLEX_UNIT_PX, dp(12));
    }

    private int resolveColor(int attr) {
        TypedValue value = new TypedValue();
        getContext().getTheme().resolveAttribute(attr, value, true);
        return value.data;
    }

    private float dp(float value) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                getResources().getDisplayMetrics());
    }
}
