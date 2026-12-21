package com.termux.compositor.wayland;

import android.view.Surface;

/**
 * Java (not Kotlin) bridge to libtermux_wayland.so so the app_process loader
 * does not depend on the Kotlin runtime.
 *
 * Handles returned by {@link #nativeCreate} are opaque registry ids owned by
 * the caller and must be released with {@link #nativeDestroy} exactly once.
 * The native library is loaded by the loader (from the APK) with
 * {@code System.load} before this class is used.
 */
public final class NativeCompositor {
    private NativeCompositor() {}

    /** Returns a version banner; also proves that the JNI library loaded. */
    public static native String nativeVersion();

    /** Starts the compositor and returns its handle (> 0). */
    public static native long nativeCreate(
            Object callback,
            String runtimeDir,
            String socketName,
            String outputName,
            double scale,
            String touchMode,
            String keyboardLayout,
            String keyboardModel);

    /** Attaches a Surface; width/height are physical pixels, scale is density. */
    public static native boolean nativeAttachOutput(
            long handle, Surface surface, int width, int height, double scale, boolean gles);

    /** Detaches the current Surface. */
    public static native boolean nativeDetachOutput(long handle);

    /** Generic input dispatch; see the input kind constants in the native bridge. */
    public static native boolean nativeInput(
            long handle, int kind, float x, float y, int a, int b, boolean pressed, String text);

    /** Pushes Android clipboard text into the Wayland selection. */
    public static native boolean nativeSetClipboard(long handle, String text);

    /** Releases the handle. Unknown handles are ignored. */
    public static native void nativeDestroy(long handle);
}
