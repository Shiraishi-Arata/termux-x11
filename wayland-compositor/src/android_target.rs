//! Android output target: wraps the `SurfaceView`'s `ANativeWindow`.

use log::warn;
use ndk::native_window::NativeWindow;

use crate::render::android_window::present_frame;
use crate::render::frame::Frame;
use crate::target::OutputTarget;

/// Presents frames into an Android surface.
pub struct AndroidOutputTarget {
    window: NativeWindow,
}

impl AndroidOutputTarget {
    pub fn new(window: NativeWindow) -> Self {
        Self { window }
    }
}

impl OutputTarget for AndroidOutputTarget {
    fn present(&mut self, frame: &Frame) -> Result<(), String> {
        match present_frame(&self.window, frame) {
            Ok(info) => {
                log::debug!(
                    "presented frame {}x{} stride={} format={}",
                    info.width,
                    info.height,
                    info.stride,
                    info.format
                );
                Ok(())
            }
            Err(error) => {
                warn!("ANativeWindow presentation failed: {error}");
                Err(error.to_string())
            }
        }
    }
}
