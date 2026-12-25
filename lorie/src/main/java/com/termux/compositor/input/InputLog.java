package com.termux.compositor.input;

import android.content.Context;
import android.os.SystemClock;
import android.util.Log;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;

/**
 * Small append-only file logger for input debugging. The log is written to the
 * app's private files dir so it can be pulled with run-as on a debug build:
 *   adb exec-out run-as com.termux.compositor cat input/trackpad-input.log
 * Each line starts with elapsedRealtime so it can be correlated with the
 * browser/web-test timestamps and with logcat/native compositor output.
 */
public final class InputLog {
    private static final String TAG = "InputLog";
    private static FileWriter writer;

    private InputLog() {}

    public static synchronized void init(Context context) {
        if (writer != null) return;
        try {
            File dir = new File(context.getFilesDir(), "input");
            if (!dir.exists() && !dir.mkdirs())
                throw new IOException("mkdirs failed: " + dir);
            writer = new FileWriter(new File(dir, "trackpad-input.log"), true);
            writer.write("=== session " + System.currentTimeMillis() + " ===\n");
            writer.flush();
        } catch (Exception e) {
            Log.e(TAG, "Cannot open input log", e);
            writer = null;
        }
    }

    public static synchronized void log(String tag, String message) {
        if (writer == null) return;
        try {
            writer.write(SystemClock.elapsedRealtime() + " " + tag + " " + message + "\n");
            writer.flush();
        } catch (Exception e) {
            Log.e(TAG, "Write failed", e);
            writer = null;
        }
    }

    public static synchronized void logf(String tag, String format, Object... args) {
        log(tag, String.format(format, args));
    }
}