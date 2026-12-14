package com.termux.compositor.customcontrols.compat;

import android.util.Log;

/** Shim for ZalithLauncher's {@code feature.log.Logging}. */
public class Logging {
    public static void d(String tag, String message) { Log.d(tag, message); }
    public static void i(String tag, String message) { Log.i(tag, message); }
    public static void w(String tag, String message) { Log.w(tag, message); }
    public static void e(String tag, String message) { Log.e(tag, message); }
    public static void e(String tag, String message, Throwable th) { Log.e(tag, message, th); }
}
