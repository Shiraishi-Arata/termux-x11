package com.termux.compositor.wayland;

import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructPollfd;
import android.util.Log;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;

import com.termux.compositor.input.InputStub;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

import nu.shel.wldroid.compositor.CompositorConfig;
import nu.shel.wldroid.compositor.CompositorInput;
import nu.shel.wldroid.compositor.CompositorSession;
import nu.shel.wldroid.compositor.CompositorState;

/**
 * Owns the wldroid compositor session, its Surface output, and the clipboard
 * and pointer-lock pipes. Shared by the in-app {@link WaylandCompositor} and
 * the long-lived {@link WaylandSessionHost} so both drive the native session
 * identically. The owner supplies the Android-specific pieces (clipboard
 * read/write, pointer capture, notifications) through {@link Callback}.
 */
public final class WaylandSessionCore implements InputStub {
    private static final String TAG = "WaylandSession";

    private static final int XI_TOUCH_BEGIN = 18;
    private static final int XI_TOUCH_UPDATE = 19;
    private static final int XI_TOUCH_END = 20;
    private static final int BTN_LEFT = 0x110;
    private static final int BTN_RIGHT = 0x111;
    private static final int BTN_MIDDLE = 0x112;
    private static final int MAX_CLIPBOARD_BYTES = 64 * 1024 * 1024;

    /** Android-specific work the core cannot do by itself. */
    public interface Callback {
        void onReady(String socketPath);
        void onFailed(String message);
        void onClipboardText(String text);
        void onPointerLockChanged(boolean locked, float x, float y);
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final CompositorSession session;
    private final File runtimeDir;

    private Callback callback;
    private Surface surface;
    private Surface attachedSurface;
    private int width;
    private int height;
    private float pointerX;
    private float pointerY;
    private boolean pointerInitialized = false;
    private boolean userPointerActivity;
    private boolean running;
    private boolean failed;
    private boolean destroyed;
    private boolean waitingForStop;
    private boolean clipboardConfigured;
    private boolean clipboardEnabled;

    private ParcelFileDescriptor pointerLockPipe;
    private Thread pointerLockReaderThread;
    private int lockState = -1;
    private boolean stylusLeft;
    private boolean stylusRight;
    private boolean stylusMiddle;

    private ParcelFileDescriptor clipboardPipe;
    private Thread clipboardReaderThread;

    public WaylandSessionCore(File cacheDir) {
        runtimeDir = new File(cacheDir, "wayland-runtime");
        session = new CompositorSession(new CompositorConfig(
                cacheDir.getAbsolutePath(), new File(cacheDir, "xkb").getAbsolutePath(), false,
                "", "", "AUTO", false, ""));
    }

    public void setCallback(Callback callback) {
        this.callback = callback;
    }

    public CompositorState getState() {
        return session.getState().getValue();
    }

    public boolean hasFailed() {
        return failed;
    }

    public boolean isDestroyed() {
        return destroyed;
    }

    public int getClientCount() {
        return session.readClientCount();
    }

    public String getSocketPath() {
        String name = session.getSocketPath().getValue();
        return name == null ? null : new File(runtimeDir, name).getAbsolutePath();
    }

    /** Attaches or detaches the display output; the session and clients stay connected. */
    public void onSurfaceChanged(Surface surface, int width, int height) {
        this.surface = surface != null && surface.isValid() ? surface : null;
        this.width = Math.max(1, width);
        this.height = Math.max(1, height);
        pointerX = Math.min(pointerX, this.width - 1);
        pointerY = Math.min(pointerY, this.height - 1);

        if (this.surface == null) {
            running = false;
            attachedSurface = null;
            session.pause();
            return;
        }
        startOrResize();
    }

    private void startOrResize() {
        if (failed || destroyed || surface == null || waitingForStop)
            return;

        CompositorState state = session.getState().getValue();
        if (state == CompositorState.STOPPING) {
            waitForStop();
            return;
        }

        try {
            if (state == CompositorState.PAUSED) {
                session.resume(surface);
                session.resizeOutput(width, height);
                attachedSurface = surface;
                startPointerLockReader();
                startClipboardReader();
                running = true;
                centerPointerAfterAttach();
            } else if (running && state == CompositorState.RUNNING) {
                // A recreated display can hand over a new Surface while the
                // session is RUNNING; resume() is a no-op there, so force the
                // native output onto the new surface.
                if (surface != attachedSurface) {
                    session.pause();
                    session.resume(surface);
                    attachedSurface = surface;
                    centerPointerAfterAttach();
                }
                session.resizeOutput(width, height);
            } else if (state != CompositorState.STARTING && state != CompositorState.RUNNING) {
                session.start(surface);
                attachedSurface = surface;
                configureSocketAccess();
                session.resizeOutput(width, height);
                startPointerLockReader();
                startClipboardReader();
                running = true;
                centerPointerAfterAttach();
            }

            if (running && callback != null) {
                Log.i(TAG, "Android Wayland socket: " + getSocketPath());
                callback.onReady(getSocketPath());
            }
        } catch (RuntimeException e) {
            Log.e(TAG, "Failed to start Android compositor", e);
            fail("Wayland compositor failed: " + e.getMessage());
        }
    }

    /** The root-managed chroot bind crosses Android UIDs; refresh access on every native start. */
    private void configureSocketAccess() {
        try {
            Os.chmod(runtimeDir.getAbsolutePath(), 0711);
            Os.chmod(getSocketPath(), 0666);
        } catch (ErrnoException e) {
            throw new IllegalStateException("Failed to expose the Wayland socket to the chroot", e);
        }
    }

    public void configureClipboard(boolean enabled) {
        clipboardConfigured = true;
        clipboardEnabled = enabled;
        session.getClipboard().setEnabled(enabled);
    }

    public boolean isClipboardConfigured() {
        return clipboardConfigured;
    }

    public boolean isClipboardEnabled() {
        return clipboardEnabled;
    }

    /** Publishes Android clipboard text inside the session. */
    public void publishClipboard(String text) {
        if (destroyed || !clipboardConfigured || !clipboardEnabled || text == null)
            return;
        session.getClipboard().setText(text);
    }

    private void startPointerLockReader() {
        if (pointerLockPipe != null || destroyed)
            return;
        int fd = input().getPointerLockPipeFd();
        if (fd < 0)
            return;
        try {
            pointerLockPipe = ParcelFileDescriptor.fromFd(fd);
        } catch (IOException e) {
            Log.w(TAG, "Unable to duplicate pointer lock pipe");
            return;
        }

        ParcelFileDescriptor pipe = pointerLockPipe;
        pointerLockReaderThread = new Thread(
                () -> readPointerLockPipe(pipe), "WaylandPointerLock");
        pointerLockReaderThread.setDaemon(true);
        pointerLockReaderThread.start();
    }

    private void stopPointerLockReader() {
        ParcelFileDescriptor pipe = pointerLockPipe;
        pointerLockPipe = null;
        if (pipe != null) {
            try {
                pipe.close();
            } catch (IOException ignored) {
            }
        }
        if (pointerLockReaderThread != null) {
            pointerLockReaderThread.interrupt();
            pointerLockReaderThread = null;
        }
    }

    private void readPointerLockPipe(ParcelFileDescriptor pipe) {
        StructPollfd pollFd = new StructPollfd();
        pollFd.fd = pipe.getFileDescriptor();
        pollFd.events = (short) OsConstants.POLLIN;
        StructPollfd[] pollFds = { pollFd };
        byte[] buffer = new byte[64];
        byte[] frame = new byte[12];
        int frameLength = 0;

        try {
            while (!destroyed && !Thread.currentThread().isInterrupted()) {
                pollFd.revents = 0;
                int ready;
                try {
                    ready = Os.poll(pollFds, 250);
                } catch (ErrnoException e) {
                    if (e.errno == OsConstants.EINTR)
                        continue;
                    throw e;
                }
                if (ready <= 0)
                    continue;
                int events = pollFd.revents;
                if ((events & (OsConstants.POLLERR | OsConstants.POLLNVAL)) != 0 ||
                        ((events & OsConstants.POLLHUP) != 0 && (events & OsConstants.POLLIN) == 0))
                    break;
                if ((events & OsConstants.POLLIN) == 0)
                    continue;

                int count;
                try {
                    count = Os.read(pipe.getFileDescriptor(), buffer, 0, buffer.length);
                } catch (ErrnoException e) {
                    if (e.errno == OsConstants.EAGAIN || e.errno == OsConstants.EINTR)
                        continue;
                    throw e;
                }
                if (count <= 0)
                    break;
                for (int i = 0; i < count; i++) {
                    frame[frameLength++] = buffer[i];
                    if (frameLength != frame.length)
                        continue;
                    ByteBuffer event = ByteBuffer.wrap(frame).order(ByteOrder.nativeOrder());
                    boolean locked = event.getInt() != 0;
                    float x = event.getFloat();
                    float y = event.getFloat();
                    frameLength = 0;
                    Callback cb = callback;
                    if (cb != null)
                        handler.post(() -> cb.onPointerLockChanged(locked, x, y));
                }
            }
        } catch (ErrnoException e) {
            if (!destroyed && e.errno != OsConstants.EAGAIN && e.errno != OsConstants.EINTR)
                Log.w(TAG, "Pointer lock pipe stopped: errno " + e.errno);
        } catch (IOException e) {
            if (!destroyed)
                Log.w(TAG, "Pointer lock pipe stopped: " + e.getClass().getSimpleName());
        } finally {
            try {
                pipe.close();
            } catch (IOException ignored) {
            }
        }
    }

    private void startClipboardReader() {
        if (clipboardPipe != null || destroyed)
            return;
        int fd = session.getClipboard().getPipeFd();
        if (fd < 0)
            return;
        try {
            clipboardPipe = ParcelFileDescriptor.fromFd(fd);
        } catch (IOException e) {
            Log.w(TAG, "Unable to duplicate clipboard pipe");
            return;
        }

        ParcelFileDescriptor pipe = clipboardPipe;
        clipboardReaderThread = new Thread(() -> readClipboardPipe(pipe), "WaylandClipboard");
        clipboardReaderThread.setDaemon(true);
        clipboardReaderThread.start();
    }

    private void stopClipboardReader() {
        ParcelFileDescriptor pipe = clipboardPipe;
        clipboardPipe = null;
        if (pipe != null) {
            try {
                pipe.close();
            } catch (IOException ignored) {
            }
        }
        if (clipboardReaderThread != null) {
            clipboardReaderThread.interrupt();
            clipboardReaderThread = null;
        }
    }

    private void readClipboardPipe(ParcelFileDescriptor pipe) {
        StructPollfd pollFd = new StructPollfd();
        pollFd.fd = pipe.getFileDescriptor();
        pollFd.events = (short) OsConstants.POLLIN;
        StructPollfd[] pollFds = { pollFd };
        byte[] buffer = new byte[16 * 1024];
        byte[] header = new byte[4];
        int headerLength = 0;
        byte[] payload = null;
        int payloadLength = 0;

        try {
            while (!destroyed && !Thread.currentThread().isInterrupted()) {
                pollFd.revents = 0;
                int ready;
                try {
                    ready = Os.poll(pollFds, 250);
                } catch (ErrnoException e) {
                    if (e.errno == OsConstants.EINTR)
                        continue;
                    throw e;
                }
                if (ready <= 0)
                    continue;
                int events = pollFd.revents;
                if ((events & (OsConstants.POLLERR | OsConstants.POLLNVAL)) != 0 ||
                        ((events & OsConstants.POLLHUP) != 0 && (events & OsConstants.POLLIN) == 0))
                    break;
                if ((events & OsConstants.POLLIN) == 0)
                    continue;

                int count;
                try {
                    count = Os.read(pipe.getFileDescriptor(), buffer, 0, buffer.length);
                } catch (ErrnoException e) {
                    if (e.errno == OsConstants.EAGAIN || e.errno == OsConstants.EINTR)
                        continue;
                    throw e;
                }
                if (count <= 0)
                    break;
                int offset = 0;
                while (offset < count) {
                    if (payload == null) {
                        int copied = Math.min(4 - headerLength, count - offset);
                        System.arraycopy(buffer, offset, header, headerLength, copied);
                        headerLength += copied;
                        offset += copied;
                        if (headerLength < 4)
                            continue;

                        int length = ((header[0] & 0xff) << 24) |
                                ((header[1] & 0xff) << 16) |
                                ((header[2] & 0xff) << 8) | (header[3] & 0xff);
                        if (length < 0 || length > MAX_CLIPBOARD_BYTES)
                            throw new IOException("Invalid clipboard frame length");
                        payload = new byte[length];
                        payloadLength = 0;
                        headerLength = 0;
                    } else {
                        int copied = Math.min(payload.length - payloadLength, count - offset);
                        System.arraycopy(buffer, offset, payload, payloadLength, copied);
                        payloadLength += copied;
                        offset += copied;
                    }

                    if (payload != null && payloadLength == payload.length) {
                        String text = new String(payload, StandardCharsets.UTF_8);
                        payload = null;
                        payloadLength = 0;
                        Callback cb = callback;
                        if (cb != null)
                            handler.post(() -> cb.onClipboardText(text));
                    }
                }
            }
        } catch (ErrnoException e) {
            if (!destroyed && e.errno != OsConstants.EAGAIN && e.errno != OsConstants.EINTR)
                Log.w(TAG, "Clipboard pipe stopped: errno " + e.errno);
        } catch (IOException e) {
            if (!destroyed)
                Log.w(TAG, "Clipboard pipe stopped: " + e.getClass().getSimpleName());
        } finally {
            try {
                pipe.close();
            } catch (IOException ignored) {
            }
        }
    }

    private void stop() {
        running = false;
        CompositorState state = session.getState().getValue();
        if (state == CompositorState.RUNNING || state == CompositorState.PAUSED) {
            session.stopAsync();
            waitForStop();
        }
    }

    private void waitForStop() {
        if (waitingForStop)
            return;
        waitingForStop = true;
        handler.postDelayed(new Runnable() {
            @Override public void run() {
                if (destroyed)
                    return;
                if (session.getState().getValue() == CompositorState.STOPPING) {
                    handler.postDelayed(this, 50);
                    return;
                }
                waitingForStop = false;
                startOrResize();
            }
        }, 50);
    }

    public void fail(String message) {
        failed = true;
        running = false;
        Callback cb = callback;
        if (cb != null)
            cb.onFailed(message);
    }

    public void close() {
        destroyed = true;
        clipboardEnabled = false;
        if (clipboardConfigured)
            session.getClipboard().setEnabled(false);
        stopPointerLockReader();
        stopClipboardReader();
        stop();
    }

    private CompositorInput input() {
        return session.getInput();
    }

    public void centerPointer() {
        if (width > 0 && height > 0)
            recenterPointer();
    }

    private void recenterPointer() {
        pointerX = width / 2f;
        pointerY = height / 2f;
        pointerInitialized = true;
        // Absolute centering only: do not synthesize a relative jump from the
        // previous pointer position.
        input().sendPointerMotion(pointerX, pointerY, 0f, 0f, timestamp());
    }

    private static final long RECENTER_INTERVAL_MS = 500;
    private static final long RECENTER_WINDOW_MS = 30000;
    private long attachTime;
    private int attachClientCount;

    private Runnable recenterPointer;

    private void recenterPointerTick() {
        if (userPointerActivity)
            return;
        // A client that has just connected can place the seat cursor in the
        // top-left corner; center again whenever the client set changed.
        int count = session.readClientCount();
        if (count != attachClientCount) {
            attachClientCount = count;
            centerPointer();
        }
        if (SystemClock.uptimeMillis() - attachTime < RECENTER_WINDOW_MS)
            handler.postDelayed(recenterPointer, RECENTER_INTERVAL_MS);
    }

    /**
     * Centers the pointer when an output is attached, then watches for the
     * client that maps afterwards and may reset the cursor to the corner. The
     * watch ends after a bounded window or as soon as the user moves the
     * pointer.
     */
    private void centerPointerAfterAttach() {
        userPointerActivity = false;
        attachTime = SystemClock.uptimeMillis();
        attachClientCount = session.readClientCount();
        centerPointer();
        if (recenterPointer == null)
            recenterPointer = this::recenterPointerTick;
        handler.removeCallbacks(recenterPointer);
        handler.postDelayed(recenterPointer, RECENTER_INTERVAL_MS);
    }

    private static long timestamp() {
        return SystemClock.uptimeMillis();
    }

    private void movePointer(float x, float y, boolean relative) {
        if (width <= 0 || height <= 0)
            return;

        float dx, dy;
        if (relative) {
            if (!pointerInitialized) {
                pointerX = width / 2f;
                pointerY = height / 2f;
                pointerInitialized = true;
            }
            dx = x;
            dy = y;
            pointerX += x;
            pointerY += y;
        } else if (!pointerInitialized) {
            // First absolute position: establish the reference without sending a
            // relative delta from (0, 0), which would look like a huge jump.
            pointerX = x;
            pointerY = y;
            pointerInitialized = true;
            input().sendPointerMotion(pointerX, pointerY, 0f, 0f, timestamp());
            return;
        } else {
            // Absolute motion also carries a delta so relative-pointer clients
            // (games using zwp_relative_pointer or pointer lock without a
            // captured Android pointer) receive movement. Previously this was
            // always zero for absolute events.
            dx = x - pointerX;
            dy = y - pointerY;
            pointerX = x;
            pointerY = y;
        }

        pointerX = Math.max(0, Math.min(pointerX, width - 1));
        pointerY = Math.max(0, Math.min(pointerY, height - 1));
        input().sendPointerMotion(pointerX, pointerY, dx, dy, timestamp());
    }

    private void sendPointerButton(int button, boolean down) {
        input().sendPointerButton(button, down ? MotionEvent.ACTION_DOWN : MotionEvent.ACTION_UP,
                timestamp());
    }

    // InputStub

    @Override
    public void sendMouseEvent(float x, float y, int whichButton, boolean buttonDown, boolean relative) {
        userPointerActivity = true;
        if (whichButton == BUTTON_SCROLL) {
            sendMouseWheelEvent(x, y);
            return;
        }
        movePointer(x, y, relative);
        int button;
        switch (whichButton) {
            case BUTTON_LEFT: button = BTN_LEFT; break;
            case BUTTON_MIDDLE: button = BTN_MIDDLE; break;
            case BUTTON_RIGHT: button = BTN_RIGHT; break;
            default: return;
        }
        sendPointerButton(button, buttonDown);
    }

    @Override
    public void sendCursorMoveAbsolute(float x, float y) {
        userPointerActivity = true;
        movePointerAbsolute(x, y);
    }

    private void movePointerAbsolute(float x, float y) {
        if (width <= 0 || height <= 0)
            return;
        // Re-anchor without a delta: relative-pointer clients must not see a
        // jump just because the trackpad gesture started at a new position.
        pointerX = Math.max(0, Math.min(x, width - 1));
        pointerY = Math.max(0, Math.min(y, height - 1));
        pointerInitialized = true;
        input().sendPointerMotion(pointerX, pointerY, 0f, 0f, timestamp());
    }

    @Override
    public void sendMouseWheelEvent(float deltaX, float deltaY) {
        input().sendPointerScroll(deltaX, deltaY, timestamp());
    }

    @Override
    public boolean sendKeyEvent(int scanCode, int keyCode, boolean keyDown) {
        if (keyCode == KeyEvent.KEYCODE_UNKNOWN)
            return false;
        input().sendKeyEvent(keyCode, keyDown ? KeyEvent.ACTION_DOWN : KeyEvent.ACTION_UP,
                timestamp());
        return true;
    }

    @Override
    public void sendTextEvent(byte[] utf8Bytes) {
        input().commitText(new String(utf8Bytes, StandardCharsets.UTF_8));
    }

    @Override
    public void sendTouchEvent(int action, int pointerId, int x, int y) {
        userPointerActivity = true;
        int androidAction;
        switch (action) {
            case XI_TOUCH_BEGIN: androidAction = MotionEvent.ACTION_DOWN; break;
            case XI_TOUCH_UPDATE: androidAction = MotionEvent.ACTION_MOVE; break;
            case XI_TOUCH_END: androidAction = MotionEvent.ACTION_UP; break;
            default: return;
        }
        input().sendTouchEvent(pointerId, androidAction, x, y, timestamp());
    }

    @Override
    public void sendStylusEvent(float x, float y, int pressure, int tiltX, int tiltY,
                                int orientation, int buttons, boolean eraser, boolean mouseMode) {
        userPointerActivity = true;
        movePointer(x, y, false);
        boolean left = pressure > 0 && !eraser;
        boolean right = pressure > 0 && eraser;
        boolean middle = (buttons & MotionEvent.BUTTON_TERTIARY) != 0;
        if ((buttons & MotionEvent.BUTTON_SECONDARY) != 0)
            right = true;
        if (left != stylusLeft) {
            sendPointerButton(BTN_LEFT, left);
            stylusLeft = left;
        }
        if (right != stylusRight) {
            sendPointerButton(BTN_RIGHT, right);
            stylusRight = right;
        }
        if (middle != stylusMiddle) {
            sendPointerButton(BTN_MIDDLE, middle);
            stylusMiddle = middle;
        }
    }

    @Override
    public void sendLockKeysState(int state) {
        int changed = lockState < 0 ? state : lockState ^ state;
        lockState = state;
        if ((changed & 1) != 0)
            toggleLockKey(KeyEvent.KEYCODE_CAPS_LOCK);
        if ((changed & 2) != 0)
            toggleLockKey(KeyEvent.KEYCODE_NUM_LOCK);
        if ((changed & 4) != 0)
            toggleLockKey(KeyEvent.KEYCODE_SCROLL_LOCK);
    }

    private void toggleLockKey(int keyCode) {
        sendKeyEvent(0, keyCode, true);
        sendKeyEvent(0, keyCode, false);
    }
}
