package com.termux.compositor.customcontrols.compat;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;

/**
 * Small replacement for the checkerboard drawable used behind color previews.
 * Draws an 8x8 checkerboard pattern in the current bounds.
 */
public class CheckerboardDrawable extends Drawable {
    private static final int CELL_SIZE = 8;
    private final Paint mPaint = new Paint();
    private final Rect mBounds = new Rect();

    public static CheckerboardDrawable create() {
        return new CheckerboardDrawable();
    }

    @Override
    protected void onBoundsChange(Rect bounds) {
        mBounds.set(bounds);
    }

    @Override
    public void draw(Canvas canvas) {
        Rect bounds = getBounds();
        mPaint.setColor(Color.LTGRAY);
        canvas.drawRect(bounds, mPaint);
        mPaint.setColor(Color.WHITE);
        int startY = bounds.top;
        int row = 0;
        while (startY < bounds.bottom) {
            int startX = bounds.left + (row % 2 == 0 ? 0 : CELL_SIZE);
            int col = 0;
            while (startX < bounds.right) {
                canvas.drawRect(startX, startY,
                        Math.min(startX + CELL_SIZE, bounds.right),
                        Math.min(startY + CELL_SIZE, bounds.bottom), mPaint);
                startX += CELL_SIZE * 2;
                col++;
            }
            startY += CELL_SIZE;
            row++;
        }
    }

    @Override
    public void setAlpha(int alpha) {
    }

    @Override
    public void setColorFilter(android.graphics.ColorFilter colorFilter) {
    }

    @Override
    public int getOpacity() {
        return android.graphics.PixelFormat.OPAQUE;
    }
}
