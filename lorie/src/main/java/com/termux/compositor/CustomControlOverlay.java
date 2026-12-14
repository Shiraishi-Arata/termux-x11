package com.termux.compositor;

import android.content.Intent;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.Toast;

import com.termux.compositor.customcontrols.ControlLayout;
import com.termux.compositor.customcontrols.CustomControls;
import com.termux.compositor.customcontrols.CustomControlsActivity;
import com.termux.compositor.customcontrols.LayoutConverter;
import com.termux.compositor.customcontrols.compat.AllSettings;
import com.termux.compositor.customcontrols.compat.CallbackBridge;
import com.termux.compositor.customcontrols.compat.ContextExecutor;
import com.termux.compositor.customcontrols.compat.PathManager;
import com.termux.compositor.customcontrols.compat.Tools;
import com.termux.compositor.input.CustomControlInputBridge;

import java.io.File;

/** Owns the Yukari-compatible overlay for one {@link MainActivity} window. */
final class CustomControlOverlay {
    private static final String TAG = "CustomControls";

    private final MainActivity activity;
    private final ControlLayout layout;
    private final CustomControlTouchpad touchpad;
    private final CustomControlInputBridge inputBridge;
    private boolean paused;

    CustomControlOverlay(MainActivity activity) {
        this.activity = activity;

        ContextExecutor.setContext(activity);
        AllSettings.init(activity);
        PathManager.init(activity);
        Tools.initMetrics(activity);

        inputBridge = new CustomControlInputBridge(activity.getInputStub());
        CallbackBridge.setGrabbing(true);

        layout = new ControlLayout(activity);
        layout.setInputBridge(inputBridge);
        layout.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        layout.setFocusable(false);
        layout.setClickable(false);
        layout.setModifiable(false);
        layout.setGameSurface(activity.frm);
        layout.setMenuListener(this::openEditor);
        layout.setVisibility(View.GONE);

        touchpad = new CustomControlTouchpad(activity);
        touchpad.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        layout.addView(touchpad, 0);

        ViewGroup content = activity.findViewById(android.R.id.content);
        ViewGroup mainRoot = (ViewGroup) content.getChildAt(0);
        mainRoot.addView(layout);
        reload();
        update();
    }

    private void openEditor() {
        Intent intent = new Intent(activity, CustomControlsActivity.class);
        String path = AllSettings.getDefaultCtrl().getValue();
        if (path != null && !path.isEmpty())
            intent.putExtra(CustomControlsActivity.BUNDLE_CONTROL_PATH, path);
        activity.startActivity(intent);
    }

    /** Reloads the selected file and restores the bundled Yukari layout if that file is invalid. */
    final void reload() {
        release();
        Tools.initMetrics(activity);
        String path = AllSettings.getDefaultCtrl().getValue();
        if (path == null || path.isEmpty() || !new File(path).isFile())
            path = null;

        try {
            layout.loadLayout(path);
        } catch (Exception error) {
            Log.e(TAG, "Unable to load selected control layout", error);
            try {
                CustomControls bundled = LayoutConverter.loadFromAssets(activity, PathManager.DEFAULT_LAYOUT_ASSET);
                if (bundled == null)
                    throw error;
                layout.loadLayout(bundled);
                Toast.makeText(activity, R.string.custom_controls_load_failed, Toast.LENGTH_LONG).show();
            } catch (Exception fallbackError) {
                layout.setVisibility(View.GONE);
                Log.e(TAG, "Unable to load bundled control layout", fallbackError);
                Tools.showError(activity, activity.getString(R.string.custom_controls_load_failed), fallbackError);
                return;
            }
        }

        layout.setControlVisible(true);
        layout.fitToScreen();
        update();
    }

    /** Re-evaluates dynamic positions after a window/display metrics change. */
    final void refreshGeometry() {
        Tools.initMetrics(activity);
        layout.refreshControlButtonPositions();
        layout.fitToScreen();
    }

    final void onResume() {
        CallbackBridge.setGrabbing(true);
        if (paused)
            reload();
        paused = false;
        update();
    }

    final void onPause() {
        paused = true;
        release();
    }

    final void onDestroy() {
        release();
        ViewGroup parent = (ViewGroup) layout.getParent();
        if (parent != null)
            parent.removeView(layout);
    }

    final void update() {
        boolean show = activity.prefs.custom_controls_enabled.get()
                && activity.getLorieView().connected()
                && !activity.isInPictureInPictureMode();
        if (!show)
            release();
        layout.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    private void release() {
        touchpad.reset();
        if (layout.getLayout() != null)
            layout.releaseAllInputs();
        inputBridge.releaseAll();
    }
}
