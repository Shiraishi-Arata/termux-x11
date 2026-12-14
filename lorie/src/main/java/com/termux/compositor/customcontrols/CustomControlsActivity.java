package com.termux.compositor.customcontrols;

import android.content.Intent;
import android.os.Bundle;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;

import androidx.appcompat.app.AppCompatActivity;
import androidx.drawerlayout.widget.DrawerLayout;

import com.termux.compositor.R;
import com.termux.compositor.customcontrols.buttons.ControlDrawer;
import com.termux.compositor.customcontrols.buttons.ControlInterface;
import com.termux.compositor.customcontrols.buttons.ControlSubButton;
import com.termux.compositor.customcontrols.compat.AllSettings;
import com.termux.compositor.customcontrols.compat.ContextExecutor;
import com.termux.compositor.customcontrols.compat.PathManager;
import com.termux.compositor.customcontrols.compat.Task;
import com.termux.compositor.customcontrols.compat.TaskExecutors;
import com.termux.compositor.customcontrols.compat.Tools;

import java.io.IOException;

/**
 * Activity hosting the ported Zalith/Yukari control layout editor.
 * The host owns the in-game input pipeline; this activity edits layout JSON files.
 */
public class CustomControlsActivity extends AppCompatActivity implements EditorExitable {
    public static final String BUNDLE_CONTROL_PATH = "control_path";

    private ControlLayout controlLayout;
    private DrawerLayout drawerLayout;
    private FrameLayout drawerNavigationView;
    private String mControlPath = null;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        initCompat();

        setContentView(R.layout.activity_custom_controls);

        // Keep the editor edge-to-edge so its coordinate space matches the
        // in-game overlay.
        Tools.hideSystemUI(this);

        controlLayout = findViewById(R.id.customctrl_controllayout);
        drawerLayout = findViewById(R.id.customctrl_drawerlayout);
        drawerNavigationView = findViewById(R.id.customctrl_navigation_view);

        View menuView = getLayoutInflater().inflate(R.layout.view_control_menu, drawerNavigationView, false);
        drawerNavigationView.addView(menuView);
        ControlMenu controlMenu = new ControlMenu(this, this, controlLayout, menuView, true);
        controlMenu.setScaleChangeListener(this::applyControlScale);

        drawerLayout.setScrimColor(0x00000000);

        View menuButton = findViewById(R.id.menu_button);
        makeDraggable(menuButton);
        menuButton.setOnClickListener(v -> {
            if (drawerLayout.isDrawerOpen(drawerNavigationView)) {
                drawerLayout.closeDrawer(drawerNavigationView, false);
            } else {
                drawerLayout.openDrawer(drawerNavigationView, false);
            }
        });

        controlLayout.setModifiable(true);

        parseBundle();
        try {
            if (mControlPath == null) controlLayout.loadLayout((String) null);
            else controlLayout.loadLayout(mControlPath);
        } catch (IOException e) {
            Tools.showError(this, e);
        }
    }

    private void initCompat() {
        ContextExecutor.setContext(this);
        AllSettings.init(this);
        PathManager.init(this);
        Tools.initMetrics(this);
        AllSettings.prefsHolder.prefs = androidx.preference.PreferenceManager
                .getDefaultSharedPreferences(getApplicationContext());
    }

    private void parseBundle() {
        Bundle bundle = getIntent().getExtras();
        if (bundle != null) {
            mControlPath = bundle.getString(BUNDLE_CONTROL_PATH);
        }
    }

    /**
     * The gear behaves like Yukari's floating menu button: it can be dragged
     * anywhere on screen, and a plain tap (no drag) opens the editor menu.
     */
    private void makeDraggable(View view) {
        final int touchSlop = ViewConfiguration.get(this).getScaledTouchSlop();
        final float[] downRaw = new float[2];
        final float[] start = new float[2];
        final boolean[] dragged = {false};

        view.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downRaw[0] = event.getRawX();
                    downRaw[1] = event.getRawY();
                    start[0] = v.getX();
                    start[1] = v.getY();
                    dragged[0] = false;
                    return true;

                case MotionEvent.ACTION_MOVE:
                    float dx = event.getRawX() - downRaw[0];
                    float dy = event.getRawY() - downRaw[1];
                    if (!dragged[0] && Math.hypot(dx, dy) <= touchSlop) return true;
                    dragged[0] = true;

                    ViewGroup parent = (ViewGroup) v.getParent();
                    float maxX = parent.getWidth() - v.getWidth();
                    float maxY = parent.getHeight() - v.getHeight();
                    v.setX(Math.max(0, Math.min(start[0] + dx, maxX)));
                    v.setY(Math.max(0, Math.min(start[1] + dy, maxY)));
                    return true;

                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (!dragged[0]) v.performClick();
                    return true;

                default:
                    return false;
            }
        });
    }

    /**
     * Re-evaluates the layout formulas with the new control scale. The stored
     * data is left untouched, so unsaved edits survive a scale change.
     */
    private void applyControlScale() {
        for (ControlInterface button : controlLayout.getButtonChildren()) {
            if (button instanceof ControlSubButton) continue;
            button.setDynamicX(button.getProperties().dynamicX);
            button.setDynamicY(button.getProperties().dynamicY);
        }
        for (ControlInterface button : controlLayout.getButtonChildren()) {
            if (button instanceof ControlDrawer) ((ControlDrawer) button).syncButtons();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        Tools.hideSystemUI(this);
    }

    @Override
    public void onBackPressed() {
        controlLayout.askToExit(this);
    }

    @Override
    public void exitEditor() {
        finish();
    }
}
