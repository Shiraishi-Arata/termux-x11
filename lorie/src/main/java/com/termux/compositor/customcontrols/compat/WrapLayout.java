package com.termux.compositor.customcontrols.compat;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;

/**
 * Minimal flow layout used for the keybind picker's special-key row: children
 * are laid out left to right and wrap onto a new line when the row is full.
 * Replaces the flexbox dependency YukariLauncher uses for the same job.
 */
public class WrapLayout extends ViewGroup {

    private int horizontalGap;
    private int verticalGap;

    public WrapLayout(Context context) {
        this(context, null);
    }

    public WrapLayout(Context context, AttributeSet attrs) {
        super(context, attrs);
        horizontalGap = dp(4);
        verticalGap = dp(4);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int maxWidth = MeasureSpec.getSize(widthMeasureSpec) - getPaddingStart() - getPaddingEnd();
        int widthMode = MeasureSpec.getMode(widthMeasureSpec);

        int x = getPaddingStart();
        int y = getPaddingTop();
        int rowHeight = 0;
        int maxRowWidth = 0;

        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child.getVisibility() == GONE) continue;

            measureChild(child, widthMeasureSpec, heightMeasureSpec);
            int childWidth = child.getMeasuredWidth();
            int childHeight = child.getMeasuredHeight();

            if (widthMode != MeasureSpec.UNSPECIFIED && x > getPaddingStart()
                    && x + childWidth > maxWidth) {
                x = getPaddingStart();
                y += rowHeight + verticalGap;
                rowHeight = 0;
            }

            x += childWidth + horizontalGap;
            maxRowWidth = Math.max(maxRowWidth, x - horizontalGap);
            rowHeight = Math.max(rowHeight, childHeight);
        }

        int width = Math.max(maxRowWidth + getPaddingEnd(), getSuggestedMinimumWidth());
        int height = y + rowHeight + getPaddingBottom();
        setMeasuredDimension(resolveSize(width, widthMeasureSpec),
                resolveSize(height, heightMeasureSpec));
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        int maxWidth = right - left - getPaddingStart() - getPaddingEnd();
        int x = getPaddingStart();
        int y = getPaddingTop();
        int rowHeight = 0;

        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child.getVisibility() == GONE) continue;

            int childWidth = child.getMeasuredWidth();
            int childHeight = child.getMeasuredHeight();

            if (x > getPaddingStart() && x + childWidth > maxWidth) {
                x = getPaddingStart();
                y += rowHeight + verticalGap;
                rowHeight = 0;
            }

            child.layout(x, y, x + childWidth, y + childHeight);
            x += childWidth + horizontalGap;
            rowHeight = Math.max(rowHeight, childHeight);
        }
    }

    private int dp(float value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }
}
