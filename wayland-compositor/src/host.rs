//! Callbacks from the compositor thread back to the host (JNI on Android,
//! a recorder in tests).

/// Host-side hooks invoked by the compositor worker thread.
///
/// Implementations must be cheap and must not call back into the compositor.
pub trait HostCallbacks: Send + Sync + 'static {
    /// The Wayland socket is ready; `path` is its absolute filesystem path.
    fn wayland_ready(&self, path: &str);

    /// The clipboard selection changed because a Wayland client set it.
    fn clipboard_changed(&self, text: &str);

    /// The focused surface started or stopped accepting text input.
    fn text_input_active(&self, active: bool);

    /// A human-readable status/fatal message for the host UI.
    fn status(&self, message: &str);
}

/// A callback sink that ignores every event (used by headless tests).
#[derive(Debug, Default, Clone, Copy)]
pub struct NullCallbacks;

impl HostCallbacks for NullCallbacks {
    fn wayland_ready(&self, _path: &str) {}
    fn clipboard_changed(&self, _text: &str) {}
    fn text_input_active(&self, _active: bool) {}
    fn status(&self, _message: &str) {}
}
