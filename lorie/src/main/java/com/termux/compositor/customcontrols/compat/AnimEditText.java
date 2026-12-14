package com.termux.compositor.customcontrols.compat;

import android.content.Context;
import android.util.AttributeSet;
import android.view.animation.Animation;
import android.view.animation.TranslateAnimation;

import androidx.appcompat.widget.AppCompatEditText;

/** Stand-in for ZalithLauncher's animated {@code AnimEditText}. */
public class AnimEditText extends AppCompatEditText {
    public AnimEditText(Context context) {
        super(context);
    }

    public AnimEditText(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public AnimEditText(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    @Override
    public void setError(CharSequence error, android.graphics.drawable.Drawable icon) {
        super.setError(error, icon);
        if (error != null) {
            Animation anim = new TranslateAnimation(-8f, 8f, 0f, 0f);
            anim.setDuration(40);
            anim.setRepeatCount(3);
            anim.setRepeatMode(Animation.REVERSE);
            startAnimation(anim);
        }
    }
}
