package com.termux.compositor.wayland;

import android.view.Surface;

import com.termux.compositor.input.InputStub;

/**
 * A Wayland display the NativeWayland activity can drive: either the
 * in-process {@link WaylandCompositor} or a {@link RemoteWaylandSession}
 * attached to the long-lived session host process.
 */
public interface WaylandDisplay extends InputStub {
    void onSurfaceChanged(Surface surface, int width, int height);

    boolean hasFailed();

    void onClipboardPreferenceChanged();

    /** Detaches this display; a remote session keeps running for a later reconnect. */
    void close();
}
