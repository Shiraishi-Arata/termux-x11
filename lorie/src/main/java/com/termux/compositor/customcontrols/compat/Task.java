package com.termux.compositor.customcontrols.compat;

import android.util.Log;

import java.util.concurrent.Callable;
import java.util.concurrent.Executor;

/** Minimal replacement for ZalithLauncher's {@code Task}. */
public class Task<V> {
    private static final String TAG = "CustomControlsTask";

    private final Executor executor;
    private final Callable<V> callable;

    private Task(Executor executor, Callable<V> callable) {
        this.executor = executor;
        this.callable = callable;
    }

    public static <V> Task<V> runTask(Executor executor, Callable<V> callable) {
        return new Task<>(executor, callable);
    }

    public static Task<Void> runTask(Runnable runnable) {
        return new Task<>(Runnable::run, () -> {
            runnable.run();
            return null;
        });
    }

    public void execute() {
        executor.execute(() -> {
            try {
                callable.call();
            } catch (Exception e) {
                Log.e(TAG, "Task failed", e);
            }
        });
    }
}
