package com.termux.compositor.customcontrols.compat;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/** Directories used by the ported control editor. */
public class PathManager {
    private static final String TAG = "PathManager";

    /** Layout shipped in assets and used as the default on first run. */
    public static final String DEFAULT_LAYOUT_ASSET = "yukari.json";

    /** Root directory for Zalith/Yukari style control layout JSON files. */
    public static String DIR_CTRLMAP_PATH = new File(
            System.getProperty("java.io.tmpdir", "/data/local/tmp"), "controls").getAbsolutePath();

    public static void init(Context context) {
        DIR_CTRLMAP_PATH = new File(context.getFilesDir(), "controls").getAbsolutePath();
        File dir = new File(DIR_CTRLMAP_PATH);
        if (!dir.isDirectory()) dir.mkdirs();

        File target = new File(dir, DEFAULT_LAYOUT_ASSET);
        if (!target.exists()) copyAsset(context, DEFAULT_LAYOUT_ASSET, target);

        // No default picked yet: use the shipped layout.
        if (AllSettings.getDefaultCtrl().getValue().isEmpty()) {
            AllSettings.getDefaultCtrl().put(target.getAbsolutePath()).save();
        }
    }

    private static void copyAsset(Context context, String assetName, File target) {
        try (InputStream in = context.getAssets().open(assetName);
             OutputStream out = new FileOutputStream(target)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
        } catch (Exception e) {
            Log.e(TAG, "Failed to copy the default control layout", e);
        }
    }

    public static File getDir() {
        return new File(DIR_CTRLMAP_PATH);
    }
}
