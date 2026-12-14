package com.termux.compositor.customcontrols.compat;

import android.os.Handler;
import android.os.Looper;

import java.util.concurrent.Executor;

/** Shim for ZalithLauncher's {@code TaskExecutors}. */
public class TaskExecutors {
    private static final Executor ANDROID_UI = new Executor() {
        private final Handler handler = new Handler(Looper.getMainLooper());

        @Override
        public void execute(Runnable command) {
            handler.post(command);
        }
    };

    public static Executor getAndroidUI() {
        return ANDROID_UI;
    }
}
