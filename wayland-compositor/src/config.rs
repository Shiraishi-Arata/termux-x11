//! Immutable compositor configuration handed across the JNI boundary.

use std::path::PathBuf;

/// How Android touch events are translated for Wayland clients.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum TouchMode {
    /// Send real `wl_touch` events (direct touch screens).
    Direct,
    /// Emulate a pointer from the first touch (trackpad-style), with
    /// two-finger scrolling.
    Pointer,
}

impl TouchMode {
    pub fn parse(text: &str) -> Option<Self> {
        match text {
            "direct" => Some(Self::Direct),
            "pointer" => Some(Self::Pointer),
            _ => None,
        }
    }
}

/// Everything the native compositor needs to start.
#[derive(Debug, Clone)]
pub struct CompositorConfig {
    /// Base runtime directory (`XDG_RUNTIME_DIR`); the private socket
    /// directory is created below it.
    pub runtime_dir: PathBuf,
    /// Wayland socket name, normally `wayland-0`.
    pub socket_name: String,
    /// Name advertised for the single Android output.
    pub output_name: String,
    /// Fractional output scale (Android display density).
    pub scale: f64,
    /// Touch translation mode.
    pub touch_mode: TouchMode,
    /// Keyboard layout used to compile the keymap.
    pub keyboard_layout: String,
    /// Keyboard model used to compile the keymap.
    pub keyboard_model: String,
}

impl Default for CompositorConfig {
    fn default() -> Self {
        Self {
            runtime_dir: std::env::temp_dir(),
            socket_name: "wayland-0".into(),
            output_name: "android".into(),
            scale: 1.0,
            touch_mode: TouchMode::Direct,
            keyboard_layout: "us".into(),
            keyboard_model: "pc105".into(),
        }
    }
}

impl CompositorConfig {
    /// Clamps a scale to the range meaningful for an Android display.
    pub fn normalize_scale(scale: f64) -> f64 {
        if !scale.is_finite() || scale <= 0.0 {
            1.0
        } else {
            scale.clamp(0.5, 5.0)
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_touch_modes() {
        assert_eq!(TouchMode::parse("direct"), Some(TouchMode::Direct));
        assert_eq!(TouchMode::parse("pointer"), Some(TouchMode::Pointer));
        assert_eq!(TouchMode::parse("other"), None);
    }

    #[test]
    fn normalizes_scale() {
        assert_eq!(CompositorConfig::normalize_scale(0.0), 1.0);
        assert_eq!(CompositorConfig::normalize_scale(f64::NAN), 1.0);
        assert_eq!(CompositorConfig::normalize_scale(-2.0), 1.0);
        assert_eq!(CompositorConfig::normalize_scale(0.1), 0.5);
        assert_eq!(CompositorConfig::normalize_scale(2.625), 2.625);
        assert_eq!(CompositorConfig::normalize_scale(100.0), 5.0);
    }
}
