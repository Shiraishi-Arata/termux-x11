//! Native compositor core for Termux:Wayland.
//!
//! The crate is split so that the Wayland state machine, software renderer,
//! input handling, and engine loop are target-independent and unit/integration
//! tested on the build host. Only the JNI surface and the `ANativeWindow`
//! output target are Android-specific.

pub mod config;
pub mod host;
pub mod render;
pub mod runtime;
pub mod state;
pub mod xkb_data;

pub mod engine;
pub mod target;

#[cfg(target_os = "android")]
mod android_target;
#[cfg(target_os = "android")]
mod gles_target;
#[cfg(target_os = "android")]
mod jni_bridge;

/// Crate version, surfaced to Kotlin through `NativeCompositor.nativeVersion()`.
pub const VERSION: &str = env!("CARGO_PKG_VERSION");
