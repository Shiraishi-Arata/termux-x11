package com.termux.compositor.customcontrols.compat;

import android.content.Context;

/** Shim for ZalithLauncher's {@code ContextExecutor}. */
public class ContextExecutor {
    private static Context sContext;

    public static void setContext(Context context) {
        sContext = context != null ? context.getApplicationContext() : null;
    }

    public static Context getContext() {
        return sContext;
    }

    public static String getString(int resId) {
        return sContext != null ? sContext.getString(resId) : "";
    }

    public static String getString(int resId, Object... formatArgs) {
        return sContext != null ? sContext.getString(resId, formatArgs) : "";
    }
}
