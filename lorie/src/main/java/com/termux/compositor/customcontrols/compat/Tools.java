package com.termux.compositor.customcontrols.compat;

import android.app.Activity;
import android.content.Context;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Display;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.Toast;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Shim exposing the subset of PojavLauncher's {@code com.termux.compositor.customcontrols.compat.Tools}
 * used by the ported Zalith/Yukari control editor.
 */
public class Tools {
    private static final String TAG = "ControlEditor";

    public static final Gson GLOBAL_GSON = new GsonBuilder().setPrettyPrinting().create();

    /** Density-scaled metrics; initialized from the editor activity before use. */
    public static DisplayMetrics currentDisplayMetrics = new DisplayMetrics();

    /** Keeps the editor in the same edge-to-edge coordinate space as the overlay. */
    @SuppressWarnings("deprecation")
    public static void hideSystemUI(Activity activity) {
        activity.getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            activity.getWindow().setDecorFitsSystemWindows(false);
            WindowInsetsController controller = activity.getWindow().getInsetsController();
            if (controller != null) {
                controller.hide(WindowInsets.Type.systemBars());
                controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        }
    }

    /** Initialize the physical coordinate space used by dynamic position expressions. */
    public static void initMetrics(Context context) {
        if (context == null) return;

        DisplayMetrics metrics = new DisplayMetrics();
        DisplayManager displayManager = (DisplayManager) context.getSystemService(Context.DISPLAY_SERVICE);
        Display display = displayManager != null ? displayManager.getDisplay(Display.DEFAULT_DISPLAY) : null;
        if (display != null) display.getRealMetrics(metrics);
        else metrics = context.getResources().getDisplayMetrics();

        currentDisplayMetrics = metrics;
        CallbackBridge.physicalWidth = metrics.widthPixels;
        CallbackBridge.physicalHeight = metrics.heightPixels;
    }

    public static float dpToPx(float dp) {
        return dp * currentDisplayMetrics.density;
    }

    public static float pxToDp(float px) {
        return px / currentDisplayMetrics.density;
    }

    public static String read(String path) throws IOException {
        return read(new File(path));
    }

    public static String read(File path) throws IOException {
        try (FileInputStream input = new FileInputStream(path);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
            return new String(output.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    public static void write(String path, String content) throws IOException {
        File file = new File(path);
        File parent = file.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs() && !parent.isDirectory())
            throw new IOException("Could not create " + parent);
        try (FileOutputStream output = new FileOutputStream(file)) {
            output.write(content.getBytes(StandardCharsets.UTF_8));
        }
    }

    public static boolean isValidString(String string) {
        return string != null && !string.isEmpty();
    }

    public static void showToast(Context context, int textResource) {
        Toast.makeText(context, textResource, Toast.LENGTH_SHORT).show();
    }

    public static void showError(Context ctx, Throwable e) {
        showError(ctx, e != null ? e.getMessage() : null, e, false);
    }

    public static void showError(final Context ctx, final Throwable e, final boolean exitIfOk) {
        showError(ctx, e != null ? e.getMessage() : null, e, exitIfOk);
    }

    public static void showError(final Context ctx, final String rolledMessage, final Throwable e) {
        showError(ctx, rolledMessage, e, false);
    }

    public static void showError(final Context ctx, final int rolledMessage, final Throwable e) {
        showError(ctx, ctx != null ? ctx.getString(rolledMessage) : null, e, false);
    }

    public static void showError(final Context ctx, final String rolledMessage, final Throwable e, boolean exitIfOk) {
        Log.e(TAG, rolledMessage == null ? "Error" : rolledMessage, e);
        if (ctx != null) {
            String msg = rolledMessage == null && e != null ? e.getMessage() : rolledMessage;
            if (msg == null) msg = "Unknown error";
            Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show();
        }
    }
}
