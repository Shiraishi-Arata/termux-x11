package com.termux.compositor.customcontrols.compat;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.ContextWrapper;

/** Dialog that restores the host editor's immersive state when it closes. */
public class ImmersiveDialog extends Dialog {
    public ImmersiveDialog(Context context, int themeResId) {
        super(context, themeResId);
    }

    @Override
    public void dismiss() {
        super.dismiss();
        Context context = getContext();
        while (context instanceof ContextWrapper && !(context instanceof Activity))
            context = ((ContextWrapper) context).getBaseContext();
        if (context instanceof Activity)
            Tools.hideSystemUI((Activity) context);
    }
}
