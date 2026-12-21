//! Output target abstraction: the software compositor hands complete
//! RGBA8888 frames to a platform target (Android `ANativeWindow` on device,
//! a recorder in tests).

use crate::render::frame::Frame;

/// A destination for composed frames.
///
/// `present` runs on the compositor worker thread and may block (for example
/// on SurfaceFlinger backpressure).
pub trait OutputTarget: Send {
    /// Presents one frame. Errors are reported to the host and do not stop the
    /// compositor.
    fn present(&mut self, frame: &Frame) -> Result<(), String>;
}
