package com.termux.compositor.customcontrols;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.graphics.Color;
import android.os.Looper;
import android.view.View;

import androidx.drawerlayout.widget.DrawerLayout;
import androidx.recyclerview.widget.RecyclerView;

import com.termux.compositor.R;
import com.termux.compositor.customcontrols.buttons.ControlDrawer;
import com.termux.compositor.customcontrols.buttons.ControlInterface;
import com.termux.compositor.customcontrols.compat.AnimButton;
import com.termux.compositor.customcontrols.compat.KeyboardDialog;
import com.termux.compositor.customcontrols.handleview.ActionRow;
import com.termux.compositor.customcontrols.handleview.ControlHandleView;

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
    public void selectingButtonShowsDeleteAndCloneActionsOnScreen() {
        CustomControlsActivity activity = Robolectric.buildActivity(CustomControlsActivity.class).setup().get();
        ControlLayout controls = activity.findViewById(R.id.customctrl_controllayout);
        ControlInterface selected = controls.getButtonChildren().stream()
                .filter(control -> "t".equals(control.getProperties().name))
                .findFirst().orElseThrow(AssertionError::new);

        selected.onLongClick(selected.getControlView());
        shadowOf(Looper.getMainLooper()).idle();

        ActionRow actions = controls.mActionRow;
        assertEquals(View.VISIBLE, actions.getVisibility());
        assertTrue(actions.isShown());
        assertEquals(View.VISIBLE, actions.getChildAt(0).getVisibility());
        assertEquals(View.VISIBLE, actions.getChildAt(1).getVisibility());
        assertTrue("width=" + actions.getWidth(), actions.getWidth() > 0);
        assertTrue("height=" + actions.getHeight(), actions.getHeight() > 0);
        assertTrue("x=" + actions.getX(), actions.getX() >= 0);
        assertTrue("y=" + actions.getY(), actions.getY() >= 0);
        assertTrue("right=" + (actions.getX() + actions.getWidth()),
                actions.getX() + actions.getWidth() <= controls.getWidth());
        assertTrue("bottom=" + (actions.getY() + actions.getHeight()),
                actions.getY() + actions.getHeight() <= controls.getHeight());

        boolean handleVisible = false;
        for (int i = 0; i < controls.getChildCount(); i++)
            if (controls.getChildAt(i) instanceof ControlHandleView && controls.getChildAt(i).isShown())
                handleVisible = true;
        assertTrue(handleVisible);
    }

    @Test
    public void selectingDrawerShowsWorkingAddSubButton() {
        CustomControlsActivity activity = Robolectric.buildActivity(CustomControlsActivity.class).setup().get();
        ControlLayout controls = activity.findViewById(R.id.customctrl_controllayout);
        ControlDrawer selected = (ControlDrawer) controls.getButtonChildren().stream()
                .filter(control -> control instanceof ControlDrawer)
                .findFirst().orElseThrow(AssertionError::new);

        selected.onLongClick(selected);
        shadowOf(Looper.getMainLooper()).idle();

        ActionRow actions = controls.mActionRow;
        assertTrue(actions.isShown());
        View addSub = actions.getChildAt(2);
        assertEquals(View.VISIBLE, addSub.getVisibility());
        int controlCount = controls.getButtonChildren().size();
        int drawerChildCount = selected.getDrawerData().buttonProperties.size();
        addSub.performClick();
        assertEquals(controlCount + 1, controls.getButtonChildren().size());
        assertEquals(drawerChildCount + 1, selected.getDrawerData().buttonProperties.size());
    }

    @Test
    public void keyPickerLabelsArePresentAndVisible() {
        CustomControlsActivity activity = Robolectric.buildActivity(CustomControlsActivity.class).setup().get();
        KeyboardDialog dialog = new KeyboardDialog(activity);
        dialog.show();
        AnimButton escape = dialog.findViewById(R.id.keyboard_esc);
        AnimButton keypadSeven = dialog.findViewById(R.id.keyboard_kp_7);

        assertEquals("Esc", escape.getText().toString());
        assertEquals("7", keypadSeven.getText().toString());
        assertTrue(escape.getTextSize() > 0);
        assertTrue(keypadSeven.getTextSize() > 0);
        assertTrue(Color.alpha(escape.getCurrentTextColor()) > 0);
        assertTrue(Color.alpha(keypadSeven.getCurrentTextColor()) > 0);
        activity.getWindow().getDecorView().setSystemUiVisibility(0);
        dialog.dismiss();
        int flags = activity.getWindow().getDecorView().getSystemUiVisibility();
        assertTrue((flags & View.SYSTEM_UI_FLAG_FULLSCREEN) != 0);
        assertTrue((flags & View.SYSTEM_UI_FLAG_HIDE_NAVIGATION) != 0);
    }

    @Test
    public void profileManagerListsBundledDefault() {
        ControlLayoutsActivity activity = Robolectric.buildActivity(ControlLayoutsActivity.class).setup().get();
        RecyclerView profiles = activity.findViewById(R.id.recycler_view);
        assertNotNull(profiles.getAdapter());
        assertEquals(1, profiles.getAdapter().getItemCount());
    }
}
