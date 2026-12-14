package com.termux.compositor.utils;

import static org.junit.Assert.assertEquals;

import android.app.Application;

import androidx.core.graphics.Insets;
import androidx.core.view.WindowInsetsCompat;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class ImeHeightProviderTest {
    @Test
    public void navigationSpaceIsNotReportedAsKeyboard() {
        WindowInsetsCompat insets = new WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, 48))
                .build();

        assertEquals(0, ImeHeightProvider.resolveImeHeight(48, insets));
        assertEquals(300, ImeHeightProvider.resolveImeHeight(348, insets));
        assertEquals(48, ImeHeightProvider.resolveImeHeight(48, null));
    }
}
