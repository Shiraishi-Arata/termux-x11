package com.termux.compositor;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.system.Os;

import com.termux.compositor.wayland.WaylandSessionHost;

/**
 * Wayland mode of the Termux-side entry point (termux-compositor -wayland).
 * <p>
 * Hosts the Wayland session in a process that does not belong to the display
 * activity, so the compositor socket and its clients survive activity
 * restarts and Termux:X11 app updates. The session is announced with the same
 * ACTION_START broadcast the X server uses; the app lists it as a pending
 * display and the NativeWayland activity attaches its Surface over binder.
 */
public final class WaylandEntryPoint {
    /** Bundle key carrying the {@link com.termux.compositor.IWaylandSession} binder. */
    public static final String WAYLAND_BINDER_KEY = "wayland";
    /** Display tag shared with the in-app session listing. */
    public static final String TAG = "native-wayland";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final WaylandSessionHost host = new WaylandSessionHost();
    private final Intent intent;

    public static boolean isWaylandMode(String[] args) {
        return args != null && args.length > 0 && "-wayland".equals(args[0]);
    }

    WaylandEntryPoint(String[] args) {
        Bundle bundle = new Bundle();
        bundle.putBinder(WAYLAND_BINDER_KEY, host);

        intent = new Intent(CmdEntryPoint.ACTION_START);
        intent.putExtra(null, bundle);
        intent.putExtra(CmdEntryPoint.EXTRA_DOCUMENT_TAG, TAG);
        intent.setPackage(BuildConfig.APPLICATION_ID);
        if (Os.getuid() == 0 || Os.getuid() == 2000)
            intent.setFlags(0x00400000 /* FLAG_RECEIVER_FROM_SHELL */);

        broadcastLoop();
    }

    /** Keeps announcing the session while no display is attached to it. */
    private void broadcastLoop() {
        host.writeStatus();
        if (!host.hasLiveSurface())
            CmdEntryPoint.sendBroadcast(intent);
        handler.postDelayed(this::broadcastLoop, 1000);
    }
}
