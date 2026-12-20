package com.termux.compositor;

// Callbacks from the long-lived Wayland session host process to the display
// activity. Oneway: the host must never block on a dead or slow activity.
oneway interface IWaylandSessionListener {
    // The compositor is up and the socket at socketPath accepts clients.
    void onReady(String socketPath);
    // The session failed; the host keeps running so a later display can retry.
    void onFailed(String message);
    // Text copied inside the Wayland session, to be published to Android.
    void onClipboardText(String text);
    // The compositor wants the pointer captured (or released at x, y).
    void onPointerLockChanged(boolean locked, float x, float y);
}
