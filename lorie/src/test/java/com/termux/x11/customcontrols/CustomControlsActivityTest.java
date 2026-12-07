package com.termux.x11.customcontrols;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.os.Looper;

import androidx.drawerlayout.widget.DrawerLayout;
import androidx.recyclerview.widget.RecyclerView;

import com.termux.x11.R;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.concurrent.TimeUnit;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class CustomControlsActivityTest {
    @Test
    public void editorOpensBundledLayoutAndSideMenu() {
        CustomControlsActivity activity = Robolectric.buildActivity(CustomControlsActivity.class).setup().get();
        ControlLayout controls = activity.findViewById(R.id.customctrl_controllayout);
        assertEquals(97, controls.getButtonChildren().size());
        assertTrue(controls.getModifiable());

        DrawerLayout drawer = activity.findViewById(R.id.customctrl_drawerlayout);
        boolean initiallyOpen = drawer.isDrawerOpen(activity.findViewById(R.id.customctrl_navigation_view));
        assertTrue(activity.findViewById(R.id.menu_button).performClick());
        shadowOf(Looper.getMainLooper()).idleFor(500, TimeUnit.MILLISECONDS);
        android.view.View navigation = activity.findViewById(R.id.customctrl_navigation_view);
        String state = "initiallyOpen=" + initiallyOpen + ", lock=" + drawer.getDrawerLockMode(navigation)
                + ", open=" + drawer.isDrawerOpen(navigation)
                + ", visibility=" + navigation.getVisibility()
                + ", laidOut=" + navigation.isLaidOut();
        assertTrue(state, drawer.isDrawerVisible(navigation));
    }

    @Test
    public void profileManagerListsBundledDefault() {
        ControlLayoutsActivity activity = Robolectric.buildActivity(ControlLayoutsActivity.class).setup().get();
        RecyclerView profiles = activity.findViewById(R.id.recycler_view);
        assertNotNull(profiles.getAdapter());
        assertEquals(1, profiles.getAdapter().getItemCount());
    }
}
