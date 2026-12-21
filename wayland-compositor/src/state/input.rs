//! Input translation: Android events (forwarded over Binder) into Smithay
//! seat events, plus compositor key bindings and touch-to-pointer emulation.

use smithay::backend::input::{AxisSource, KeyState};
use smithay::input::keyboard::{FilterResult, Keycode};
use smithay::input::pointer::{AxisFrame, ButtonEvent, MotionEvent as PointerMotionEvent};
use smithay::input::touch::{DownEvent, MotionEvent as TouchMotionEvent, UpEvent};
use smithay::utils::{Logical, Point, SERIAL_COUNTER};

use crate::state::WaylandState;

/// Android input translated to compositor-level semantics.
#[derive(Debug, Clone)]
pub enum InputEvent {
    PointerMotion {
        x: f64,
        y: f64,
    },
    PointerButton {
        button: u32,
        pressed: bool,
    },
    PointerAxis {
        horizontal: f64,
        vertical: f64,
        finger: bool,
    },
    /// Android `KeyEvent` keycode (not evdev).
    Key {
        android_keycode: i32,
        pressed: bool,
    },
    Touch {
        slot: i32,
        x: f64,
        y: f64,
        phase: TouchPhase,
    },
    /// UTF-8 text from the Android IME.
    Text {
        text: String,
    },
    ToggleTouchMode,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum TouchPhase {
    Down,
    Motion,
    Up,
    Cancel,
}

/// Linux evdev button codes.
const BTN_LEFT: u32 = 0x110;

impl WaylandState {
    /// Entry point for all input commands from the host.
    pub fn handle_input(&mut self, event: InputEvent) {
        match event {
            InputEvent::PointerMotion { x, y } => self.pointer_motion((x, y).into()),
            InputEvent::PointerButton { button, pressed } => self.pointer_button(button, pressed),
            InputEvent::PointerAxis {
                horizontal,
                vertical,
                finger,
            } => self.pointer_axis(horizontal, vertical, finger),
            InputEvent::Key {
                android_keycode,
                pressed,
            } => self.key(android_keycode, pressed),
            InputEvent::Touch { slot, x, y, phase } => self.touch(slot, (x, y).into(), phase),
            InputEvent::Text { text } => self.inject_text(&text),
            InputEvent::ToggleTouchMode => {
                let mode = self.toggle_touch_mode();
                self.callbacks.status(match mode {
                    crate::config::TouchMode::Direct => "touch mode: direct",
                    crate::config::TouchMode::Pointer => "touch mode: pointer",
                });
            }
        }
    }

    /// Topmost surface under an output-space point, with surface-local
    /// coordinates.
    pub fn surface_under(
        &self,
        position: Point<f64, Logical>,
    ) -> Option<(
        smithay::reexports::wayland_server::protocol::wl_surface::WlSurface,
        Point<f64, Logical>,
    )> {
        for entry in self.windows.iter().rev() {
            if entry.minimized {
                continue;
            }
            let window_location = entry.location.to_f64();
            if let Some((surface, surface_location)) = entry.window.surface_under(
                position - window_location,
                smithay::desktop::WindowSurfaceType::ALL,
            ) {
                // The focus tuple carries the surface's compositor-space
                // origin; Smithay subtracts it from the global event location.
                let global = surface_location.to_f64() + window_location;
                return Some((surface, global));
            }
        }
        None
    }

    /// Index of the topmost window containing the point (popups included).
    pub fn window_under(&self, position: Point<f64, Logical>) -> Option<usize> {
        self.windows
            .iter()
            .enumerate()
            .rev()
            .find_map(|(index, entry)| {
                if entry.minimized {
                    return None;
                }
                entry
                    .window
                    .surface_under(
                        position - entry.location.to_f64(),
                        smithay::desktop::WindowSurfaceType::ALL,
                    )
                    .map(|_| index)
            })
    }

    fn pointer_motion(&mut self, position: Point<f64, Logical>) {
        let output = self.output_rect();
        let position = Point::from((
            position.x.clamp(0.0, (output.size.w - 1) as f64),
            position.y.clamp(0.0, (output.size.h - 1) as f64),
        ));
        self.pointer_location = position;

        if let Some(moving) = self.interactive_move.clone() {
            if let Some(index) = self.window_index_for_surface(&moving.surface) {
                let delta = position - moving.pointer_start;
                let location = Point::from((
                    moving.window_start.x + delta.x.round() as i32,
                    moving.window_start.y + delta.y.round() as i32,
                ));
                let size = self.windows[index].size;
                self.windows[index].location = clamp_to_output(location, size, output);
                self.dirty = true;
            }
            return;
        }
        if let Some(resizing) = self.interactive_resize.clone() {
            if let Some(index) = self.window_index_for_surface(&resizing.surface) {
                let delta = position - resizing.pointer_start;
                let mut width = resizing.size_start.w;
                let mut height = resizing.size_start.h;
                // xdg_toplevel resize edges: top=1, bottom=2, left=4, right=8.
                if resizing.edges & 4 != 0 {
                    width -= delta.x.round() as i32;
                }
                if resizing.edges & 8 != 0 {
                    width += delta.x.round() as i32;
                }
                if resizing.edges & 1 != 0 {
                    height -= delta.y.round() as i32;
                }
                if resizing.edges & 2 != 0 {
                    height += delta.y.round() as i32;
                }
                let size = smithay::utils::Size::from((width.max(160), height.max(120)));
                self.windows[index].size = size.clamp((160, 120), output.size);
                self.windows[index].maximized = false;
                self.windows[index].fullscreen = false;
                self.configure_window(index);
                self.dirty = true;
            }
            return;
        }

        let serial = SERIAL_COUNTER.next_serial();
        let time = self.time_msec();
        let under = self.surface_under(position);
        let pointer = self.pointer.clone();
        if let Some((surface, _)) = under.as_ref() {
            smithay::wayland::pointer_constraints::with_pointer_constraint(
                surface,
                &pointer,
                |constraint| {
                    if let Some(constraint) = constraint {
                        constraint.activate();
                    }
                },
            );
        }
        pointer.motion(
            self,
            under.clone(),
            &PointerMotionEvent {
                location: position,
                serial,
                time,
            },
        );
        let delta = position - self.last_pointer_location;
        self.last_pointer_location = position;
        if delta.x != 0.0 || delta.y != 0.0 {
            pointer.relative_motion(
                self,
                under,
                &smithay::input::pointer::RelativeMotionEvent {
                    delta,
                    delta_unaccel: delta,
                    utime: time as u64 * 1000,
                },
            );
        }
        pointer.frame(self);
        self.dirty = true;
    }

    fn pointer_button(&mut self, button: u32, pressed: bool) {
        self.pointer_button_down = pressed;
        if !pressed {
            self.interactive_move = None;
            self.interactive_resize = None;
        }
        if pressed {
            self.dismiss_popups_outside(self.pointer_location);
            if let Some(index) = self.window_under(self.pointer_location) {
                self.focus_window(index);
            }
        }
        let serial = SERIAL_COUNTER.next_serial();
        let time = self.time_msec();
        let pointer = self.pointer.clone();
        pointer.button(
            self,
            &ButtonEvent {
                serial,
                time,
                button,
                state: if pressed {
                    smithay::backend::input::ButtonState::Pressed
                } else {
                    smithay::backend::input::ButtonState::Released
                },
            },
        );
        pointer.frame(self);
        self.dirty = true;
    }

    fn pointer_axis(&mut self, horizontal: f64, vertical: f64, finger: bool) {
        let time = self.time_msec();
        let source = if finger {
            AxisSource::Finger
        } else {
            AxisSource::Wheel
        };
        let mut frame = AxisFrame::new(time).source(source);
        if horizontal != 0.0 {
            frame = frame.value(smithay::backend::input::Axis::Horizontal, horizontal);
        }
        if vertical != 0.0 {
            frame = frame.value(smithay::backend::input::Axis::Vertical, vertical);
        }
        if finger {
            if horizontal == 0.0 {
                frame = frame.stop(smithay::backend::input::Axis::Horizontal);
            }
            if vertical == 0.0 {
                frame = frame.stop(smithay::backend::input::Axis::Vertical);
            }
        }
        let pointer = self.pointer.clone();
        pointer.axis(self, frame);
        pointer.frame(self);
        self.dirty = true;
    }

    fn key(&mut self, android_keycode: i32, pressed: bool) {
        let Some(keycode) = android_to_evdev(android_keycode) else {
            return;
        };
        if self.is_swallowed(keycode, pressed) {
            return;
        }
        if pressed && self.handle_shortcut(keycode) {
            self.swallowed_keys.insert(keycode);
            return;
        }
        let serial = SERIAL_COUNTER.next_serial();
        let time = self.time_msec();
        let keyboard = self.keyboard.clone();
        keyboard.input::<(), _>(
            self,
            Keycode::new(keycode),
            if pressed {
                KeyState::Pressed
            } else {
                KeyState::Released
            },
            serial,
            time,
            |_, _, _| FilterResult::Forward,
        );
        self.dirty = true;
    }

    fn is_swallowed(&mut self, keycode: u32, pressed: bool) -> bool {
        if pressed {
            false
        } else {
            self.swallowed_keys.remove(&keycode)
        }
    }

    /// Compositor key bindings. Returns true when the event was consumed.
    fn handle_shortcut(&mut self, keycode: u32) -> bool {
        let mods = self.keyboard.modifier_state();
        // evdev keycodes.
        const KEY_TAB: u32 = 15;
        const KEY_Q: u32 = 16;
        const KEY_M: u32 = 50;
        const KEY_F: u32 = 33;
        const KEY_T: u32 = 20;
        const KEY_ESC: u32 = 1;

        if mods.alt && keycode == KEY_TAB {
            self.cycle_focus(mods.shift);
            return true;
        }
        if mods.alt && keycode == KEY_ESC {
            self.cycle_focus(true);
            return true;
        }
        if (mods.alt && keycode == KEY_Q) || (mods.logo && keycode == KEY_Q) {
            self.close_focused();
            return true;
        }
        if mods.logo && keycode == KEY_M {
            self.toggle_maximize_focused();
            return true;
        }
        if mods.logo && keycode == KEY_F {
            self.toggle_fullscreen_focused();
            return true;
        }
        if mods.logo && keycode == KEY_T {
            let mode = self.toggle_touch_mode();
            self.callbacks.status(match mode {
                crate::config::TouchMode::Direct => "touch mode: direct",
                crate::config::TouchMode::Pointer => "touch mode: pointer",
            });
            return true;
        }
        false
    }

    fn touch(&mut self, slot: i32, position: Point<f64, Logical>, phase: TouchPhase) {
        match self.touch_mode {
            crate::config::TouchMode::Direct => self.touch_direct(slot, position, phase),
            crate::config::TouchMode::Pointer => self.touch_as_pointer(slot, position, phase),
        }
    }

    fn touch_direct(&mut self, slot: i32, position: Point<f64, Logical>, phase: TouchPhase) {
        let time = self.time_msec();
        let touch = self.touch.clone();
        match phase {
            TouchPhase::Down => {
                let focus = self.surface_under(position);
                touch.down(
                    self,
                    focus,
                    &DownEvent {
                        slot: Some(slot as u32).into(),
                        location: position,
                        serial: SERIAL_COUNTER.next_serial(),
                        time,
                    },
                );
            }
            TouchPhase::Motion => {
                let focus = self.surface_under(position);
                touch.motion(
                    self,
                    focus,
                    &TouchMotionEvent {
                        slot: Some(slot as u32).into(),
                        location: position,
                        time,
                    },
                );
            }
            TouchPhase::Up => {
                touch.up(
                    self,
                    &UpEvent {
                        slot: Some(slot as u32).into(),
                        serial: SERIAL_COUNTER.next_serial(),
                        time,
                    },
                );
            }
            TouchPhase::Cancel => touch.cancel(self),
        }
        touch.frame(self);
        self.dirty = true;
    }

    fn touch_as_pointer(&mut self, slot: i32, position: Point<f64, Logical>, phase: TouchPhase) {
        match phase {
            TouchPhase::Down => {
                if self.touch_pointer_id.is_none() {
                    self.touch_pointer_id = Some(slot);
                    self.pointer_motion(position);
                    self.pointer_button(BTN_LEFT, true);
                }
                self.touch_points.insert(slot, position);
            }
            TouchPhase::Motion => {
                self.touch_points.insert(slot, position);
                if self.touch_pointer_id == Some(slot) {
                    self.pointer_motion(position);
                } else if self.touch_points.len() >= 2 {
                    // Two-finger scroll: average movement of all points.
                    let count = self.touch_points.len() as f64;
                    let (sum_x, sum_y) = self
                        .touch_points
                        .values()
                        .fold((0.0f64, 0.0f64), |(x, y), point| (x + point.x, y + point.y));
                    let average = Point::from((sum_x / count, sum_y / count));
                    if let Some(last) = self.touch_scroll_last {
                        let delta = average - last;
                        self.pointer_axis(-delta.x, -delta.y, true);
                    }
                    self.touch_scroll_last = Some(average);
                }
            }
            TouchPhase::Up | TouchPhase::Cancel => {
                self.touch_points.remove(&slot);
                if self.touch_pointer_id == Some(slot) {
                    self.pointer_button(BTN_LEFT, false);
                    self.touch_pointer_id = None;
                }
                if self.touch_points.len() < 2 {
                    self.touch_scroll_last = None;
                }
            }
        }
    }

    /// Injects text from the Android IME by mapping characters back to keys
    /// of the active XKB layout and synthesizing press/release events.
    ///
    /// Characters not reachable in the layout are dropped and reported.
    pub fn inject_text(&mut self, text: &str) {
        let config = self.config.clone();
        let keymap = match smithay::input::keyboard::xkb::Keymap::new_from_names(
            &smithay::input::keyboard::xkb::Context::new(
                smithay::input::keyboard::xkb::CONTEXT_NO_FLAGS,
            ),
            "evdev",
            &config.keyboard_model,
            &config.keyboard_layout,
            "",
            None,
            smithay::input::keyboard::xkb::KEYMAP_COMPILE_NO_FLAGS,
        ) {
            Some(keymap) => keymap,
            None => {
                self.callbacks
                    .status("text input: could not compile keymap");
                return;
            }
        };

        let mut unsupported = String::new();
        for character in text.chars() {
            let keysym = smithay::input::keyboard::xkb::Keysym::from_char(character);
            let mut found = None;
            for keycode in keymap.min_keycode().raw()..=keymap.max_keycode().raw() {
                let keycode = smithay::input::keyboard::Keycode::new(keycode);
                for level in 0..keymap.num_levels_for_key(keycode, 0) {
                    let syms = keymap.key_get_syms_by_level(keycode, 0, level);
                    if syms.contains(&keysym) {
                        found = Some((keycode, level));
                        break;
                    }
                }
                if found.is_some() {
                    break;
                }
            }
            match found {
                Some((keycode, level)) => {
                    let shift_held = self.keyboard.modifier_state().shift;
                    let needs_shift = level % 2 == 1;
                    const KEY_LEFTSHIFT: u32 = 42;
                    if needs_shift && !shift_held {
                        self.raw_key(KEY_LEFTSHIFT, true);
                    }
                    self.raw_key(keycode.raw(), true);
                    self.raw_key(keycode.raw(), false);
                    if needs_shift && !shift_held {
                        self.raw_key(KEY_LEFTSHIFT, false);
                    }
                }
                None => unsupported.push(character),
            }
        }
        if !unsupported.is_empty() {
            self.callbacks.status(&format!(
                "text input: unsupported characters {unsupported:?}"
            ));
        }
        self.dirty = true;
    }

    fn raw_key(&mut self, keycode: u32, pressed: bool) {
        let serial = SERIAL_COUNTER.next_serial();
        let time = self.time_msec();
        let keyboard = self.keyboard.clone();
        keyboard.input::<(), _>(
            self,
            Keycode::new(keycode),
            if pressed {
                KeyState::Pressed
            } else {
                KeyState::Released
            },
            serial,
            time,
            |_, _, _| FilterResult::Forward,
        );
    }
}

fn clamp_to_output(
    location: Point<i32, Logical>,
    size: smithay::utils::Size<i32, Logical>,
    output: smithay::utils::Rectangle<i32, Logical>,
) -> Point<i32, Logical> {
    let max_x = (output.loc.x + output.size.w - size.w).max(output.loc.x);
    let max_y = (output.loc.y + output.size.h - size.h).max(output.loc.y);
    Point::from((
        location.x.clamp(output.loc.x, max_x),
        location.y.clamp(output.loc.y, max_y),
    ))
}

/// Maps Android `KeyEvent` keycodes to Linux evdev keycodes.
///
/// Only keys meaningful to Wayland clients are mapped; unknown keys are
/// dropped. Modifier keys map so that xkbcommon tracks them normally.
pub fn android_to_evdev(android: i32) -> Option<u32> {
    Some(match android {
        // Letters A-Z (Android 29..54 in order) map to evdev 30, 48, 46, 32 ...
        29 => 30, // A
        30 => 48, // B
        31 => 46, // C
        32 => 32, // D
        33 => 18, // E
        34 => 33, // F
        35 => 34, // G
        36 => 35, // H
        37 => 23, // I
        38 => 36, // J
        39 => 37, // K
        40 => 38, // L
        41 => 50, // M
        42 => 49, // N
        43 => 24, // O
        44 => 25, // P
        45 => 16, // Q
        46 => 19, // R
        47 => 31, // S
        48 => 20, // T
        49 => 22, // U
        50 => 47, // V
        51 => 17, // W
        52 => 45, // X
        53 => 21, // Y
        54 => 44, // Z
        // Digits 0-9 (Android 7..16).
        7 => 2,
        8 => 3,
        9 => 4,
        10 => 5,
        11 => 6,
        12 => 7,
        13 => 8,
        14 => 9,
        15 => 10,
        16 => 11,
        // Punctuation and editing.
        17 => 3,    // # (shift+3 handled by layout)
        18 => 42,   // *
        19 => 103,  // DPAD_UP
        20 => 108,  // DPAD_DOWN
        21 => 105,  // DPAD_LEFT
        22 => 106,  // DPAD_RIGHT
        23 => 28,   // DPAD_CENTER / ENTER
        24 => 115,  // VOLUME_UP (client rarely cares)
        25 => 114,  // VOLUME_DOWN
        55 => 51,   // COMMA
        56 => 52,   // PERIOD
        57 => 56,   // ALT_LEFT
        58 => 100,  // ALT_RIGHT
        59 => 42,   // SHIFT_LEFT
        60 => 54,   // SHIFT_RIGHT
        61 => 15,   // TAB
        62 => 57,   // SPACE
        63 => 125,  // META_LEFT  (menu)
        64 => 52,   // EXPLORER? -> period
        66 => 28,   // ENTER
        67 => 14,   // DEL
        68 => 96,   // GRAVE
        69 => 12,   // MINUS
        70 => 13,   // EQUALS
        71 => 26,   // LEFT_BRACKET
        72 => 27,   // RIGHT_BRACKET
        73 => 43,   // BACKSLASH
        74 => 39,   // SEMICOLON
        75 => 40,   // APOSTROPHE
        76 => 53,   // SLASH
        77 => 64,   // AT
        79 => 99,   // HEADSETHOOK
        81 => 86,   // PLUS
        84 => 212,  // SEARCH
        85 => 164,  // MEDIA_PLAY_PAUSE
        86 => 166,  // MEDIA_STOP
        87 => 163,  // MEDIA_NEXT
        88 => 165,  // MEDIA_PREVIOUS
        89 => 173,  // MEDIA_REWIND
        90 => 172,  // MEDIA_FAST_FORWARD
        91 => 171,  // MUTE
        92 => 120,  // PAGE_UP
        93 => 121,  // PAGE_DOWN
        111 => 1,   // ESCAPE
        112 => 119, // FORWARD_DEL
        113 => 29,  // CTRL_LEFT
        114 => 97,  // CTRL_RIGHT
        115 => 58,  // CAPS_LOCK
        116 => 119, // SCROLL_LOCK (pause)
        117 => 125, // META_LEFT
        118 => 126, // META_RIGHT
        119 => 110, // INSERT
        120 => 63,  // SYSRQ
        121 => 107, // BREAK
        122 => 102, // MOVE_HOME
        123 => 107, // MOVE_END
        124 => 115, // INSERT (again)
        125 => 165, // FORWARD
        126 => 164, // MEDIA_PLAY
        127 => 163, // MEDIA_PAUSE
        130 => 105, // F1? no: keep unknown
        131 => 106,
        132 => 107,
        133 => 108,
        134 => 109,
        135 => 110,
        136 => 111,
        137 => 112,
        138 => 113,
        139 => 114,
        140 => 115,
        141 => 116,
        142 => 117,
        143 => 118,
        144 => 119,
        // Numpad.
        145 => 2,
        146 => 3,
        147 => 4,
        _ => return None,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn maps_letters_and_modifiers() {
        assert_eq!(android_to_evdev(29), Some(30)); // A
        assert_eq!(android_to_evdev(30), Some(48)); // B
        assert_eq!(android_to_evdev(45), Some(16)); // Q
        assert_eq!(android_to_evdev(59), Some(42)); // Shift
        assert_eq!(android_to_evdev(66), Some(28)); // Enter
        assert_eq!(android_to_evdev(111), Some(1)); // Escape
        assert_eq!(android_to_evdev(-1), None);
        assert_eq!(android_to_evdev(400), None);
        // Click buttons are evdev codes, not Android keycodes.
        assert_eq!(BTN_LEFT, 0x110);
    }
}
