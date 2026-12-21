package com.termux.compositor;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import android.util.Log;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.termux.compositor.wayland.WaylandCompositor;

/** Display manager shown by the app icon. Display activities open only on request. */
public final class LauncherActivity extends AppCompatActivity {
    private static final class DisplayEntry {
        final boolean nativeWayland;
        final String tag;
        final MainActivity activity;

        DisplayEntry(boolean nativeWayland, String tag, MainActivity activity) {
            this.nativeWayland = nativeWayland;
            this.tag = tag;
            this.activity = activity;
        }
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private LinearLayout displayList;
    private View emptyState;
    private String lastSignature = "";

    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            refreshDisplays();
            handler.postDelayed(this, 1000);
        }
    };

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_launcher);
        displayList = findViewById(R.id.display_list);
        emptyState = findViewById(R.id.empty_state);

        ImageButton settings = findViewById(R.id.settings_button);
        settings.setOnClickListener(v -> startActivity(new Intent(this, LoriePreferences.class)));
        ImageButton help = findViewById(R.id.help_button);
        help.setOnClickListener(v -> startActivity(new Intent(Intent.ACTION_VIEW,
                Uri.parse("https://github.com/Shiraishi-Arata/termux-x11"))));
        ImageButton refresh = findViewById(R.id.refresh_button);
        refresh.setOnClickListener(v -> {
            lastSignature = "";
            refreshDisplays();
        });
    }

    @Override protected void onResume() {
        super.onResume();
        lastSignature = "";
        handler.post(refresh);
    }

    @Override protected void onPause() {
        handler.removeCallbacks(refresh);
        super.onPause();
    }

    private void refreshDisplays() {
        List<DisplayEntry> displays = new ArrayList<>();
        Set<String> representedTags = new HashSet<>();
        for (MainActivity display : MainActivity.getInstances()) {
            if (display.isNativeWayland() || display.getLorieView().connected())
                displays.add(new DisplayEntry(display.isNativeWayland(), display.getTag(), display));
            representedTags.add(display.getTag());
        }
        if (WaylandCompositor.hasActiveSession() && representedTags.add("native-wayland"))
            displays.add(new DisplayEntry(true, "native-wayland", null));

        LorieApp app = (LorieApp) getApplication();
        if (app.hasLiveWaylandSession() && representedTags.add("native-wayland"))
            displays.add(new DisplayEntry(true, "native-wayland", null));
        for (String tag : app.getPendingWaylandConnectionTags()) {
            String displayTag = tag == null ? "" : tag;
            if (representedTags.add(displayTag))
                displays.add(new DisplayEntry(true, displayTag, null));
        }
        for (String tag : app.getPendingConnectionTags()) {
            String displayTag = tag == null ? "" : tag;
            if (representedTags.add(displayTag))
                displays.add(new DisplayEntry(false, displayTag, null));
        }
        displays.sort(Comparator
                .comparing((DisplayEntry display) -> !display.nativeWayland)
                .thenComparing(display -> display.tag));

        StringBuilder signature = new StringBuilder();
        for (DisplayEntry display : displays)
            signature.append(display.nativeWayland).append(':').append(display.tag)
                    .append(display.activity == null ? ":pending" : ":active").append(';');
        if (signature.toString().equals(lastSignature))
            return;
        lastSignature = signature.toString();
        Log.i("LauncherActivity", "displays: " + signature);

        displayList.removeAllViews();
        LayoutInflater inflater = getLayoutInflater();
        for (DisplayEntry display : displays) {
            View card = inflater.inflate(R.layout.launcher_display_item, displayList, false);
            TextView title = card.findViewById(R.id.display_title);
            TextView subtitle = card.findViewById(R.id.display_subtitle);
            if (display.nativeWayland) {
                title.setText(R.string.launcher_wayland_title);
                subtitle.setText(R.string.launcher_wayland_subtitle);
            } else {
                title.setText(display.tag.isEmpty() ? getString(R.string.launcher_x11_default_title)
                        : getString(R.string.launcher_x11_tagged_title, display.tag));
                subtitle.setText(display.activity == null ? getString(R.string.launcher_x11_pending_subtitle)
                        : display.tag.isEmpty() ? getString(R.string.launcher_x11_default_subtitle)
                        : getString(R.string.launcher_x11_tagged_subtitle, display.tag));
            }
            card.setOnClickListener(v -> openDisplay(display));
            displayList.addView(card);
        }
        emptyState.setVisibility(displays.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private void openDisplay(DisplayEntry display) {
        Class<?> target;
        if (display.nativeWayland) {
            target = MainActivity.NativeWayland.class;
        } else if (!display.tag.isEmpty()) {
            target = MainActivity.MainActivityTagged.class;
        } else {
            target = MainActivity.class;
        }
        Intent intent = new Intent(this, target).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (!display.nativeWayland && !display.tag.isEmpty())
            intent.setData(Uri.parse(display.tag));
        startActivity(intent);
    }
}
