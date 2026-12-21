//! Rendering backends and pixel primitives.
//!
//! `frame` is the pure software compositor (host-tested). `android_window` is
//! the Android `ANativeWindow` output target.

pub mod frame;

#[cfg(target_os = "android")]
pub mod android_window;
