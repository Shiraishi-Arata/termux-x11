package com.termux.compositor;

// This interface is used by utility on termux side.
interface ICmdEntryInterface {
    ParcelFileDescriptor getXConnection();
    ParcelFileDescriptor getLogcatOutput();
    void reportFatalError(String message);
    void windowChanged(in Surface surface);
    void cursorWindowChanged(in Surface surface);
}