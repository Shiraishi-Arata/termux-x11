package com.termux.compositor.customcontrols.compat;

import android.content.Context;
import android.util.Log;
import android.view.inputmethod.InputMethodManager;

/** Context-local host hooks for the special keyboard and virtual-mouse bindings. */
public final class MainActivity {
    private static final String TAG = "CustomControlsHost";

    /** Optional host for layouts containing SPECIALBTN_VIRTUALMOUSE. */
    public interface Host {
        void toggleVirtualMouse();
    }

    private MainActivity() {}

    public static void toggleMouse(Context context) {
        if (context instanceof Host) {
            ((Host) context).toggleVirtualMouse();
            return;
        }
        Log.d(TAG, "toggleMouse: no virtual-mouse host");
    }

    public static void showKeyboard(Context context) {
        if (context instanceof com.termux.compositor.MainActivity) {
            ((com.termux.compositor.MainActivity) context).toggleKeyboardVisibility();
            return;
        }
        if (context == null) return;
        InputMethodManager imm = (InputMethodManager) context.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.toggleSoftInput(InputMethodManager.SHOW_FORCED, 0);
    }
}
