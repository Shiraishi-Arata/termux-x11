package com.termux.compositor;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

import android.content.Context;
import android.preference.PreferenceManager;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = LoriePreferencesTest.TestLorieApp.class)
public class LoriePreferencesTest {
    @Test
    public void preferencesActivityInflatesMainScreen() {
        LoriePreferences activity = Robolectric.buildActivity(LoriePreferences.class).setup().get();
        assertNotNull(activity.getSupportFragmentManager().findFragmentById(android.R.id.content));
    }

    @Test
    public void customControlsScreenInflates() {
        LoriePreferences activity = Robolectric.buildActivity(LoriePreferences.class).setup().get();
        LoriePreferences.LoriePreferenceFragment fragment = new LoriePreferences.LoriePreferenceFragment("controls");
        activity.getSupportFragmentManager().beginTransaction()
                .replace(android.R.id.content, fragment)
                .commit();
        activity.getSupportFragmentManager().executePendingTransactions();

        assertEquals("controls", fragment.getPreferenceScreen().getKey());
        assertEquals(3, fragment.getPreferenceScreen().getPreferenceCount());
    }

    public static final class TestLorieApp extends LorieApp {
        @Override
        public void onCreate() {
            builtInPrefs.attach(this, PreferenceManager.getDefaultSharedPreferences(this));
            secondaryPrefs.attach(this, getSharedPreferences("secondary", Context.MODE_PRIVATE));
        }
    }
}
