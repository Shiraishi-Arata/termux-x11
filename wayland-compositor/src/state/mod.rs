//! Wayland compositor state: Smithay protocol frontend plus our own window
//! management, Android-shaped output, and input translation.

mod handlers;
mod input;
mod render;

pub use input::{InputEvent, TouchPhase};

use std::collections::{HashMap, HashSet};
use std::os::fd::FromRawFd;
use std::sync::Arc;
use std::time::Instant;

use smithay::backend::allocator::{Format, Fourcc, Modifier};
use smithay::backend::allocator::dmabuf::Dmabuf;
use smithay::desktop::{PopupManager, Window};
use smithay::input::Seat;
use smithay::input::SeatState;
use smithay::input::keyboard::KeyboardHandle;
use smithay::input::pointer::{CursorImageStatus, PointerHandle};
use smithay::input::touch::TouchHandle;
use smithay::output::Output;
use smithay::reexports::wayland_server::DisplayHandle;
use smithay::reexports::wayland_server::Resource;
use smithay::reexports::wayland_server::backend::ClientData;
use smithay::reexports::wayland_server::protocol::wl_surface::WlSurface;
use smithay::utils::{IsAlive, Logical, Point, Size};
use smithay::wayland::buffer::BufferHandler;
use smithay::wayland::compositor::{CompositorClientState, CompositorState};
use smithay::wayland::cursor_shape::CursorShapeManagerState;
use smithay::wayland::dmabuf::{
    DmabufFeedbackBuilder, DmabufGlobal, DmabufHandler, DmabufState, ImportNotifier,
};
use smithay::wayland::fractional_scale::FractionalScaleManagerState;
use smithay::wayland::idle_inhibit::IdleInhibitManagerState;
use smithay::wayland::output::{OutputHandler, OutputManagerState};
use smithay::wayland::pointer_constraints::PointerConstraintsState;
use smithay::wayland::pointer_gestures::PointerGesturesState;
use smithay::wayland::relative_pointer::RelativePointerManagerState;
use smithay::wayland::selection::data_device::{
    ClientDndGrabHandler, DataDeviceHandler, DataDeviceState, ServerDndGrabHandler,
};
use smithay::wayland::selection::primary_selection::PrimarySelectionState;
use smithay::wayland::selection::{SelectionHandler, SelectionTarget};
use smithay::wayland::shell::xdg::decoration::XdgDecorationState;
use smithay::wayland::shell::xdg::{ToplevelSurface, XdgShellState};
use smithay::wayland::shm::{ShmHandler, ShmState};
use smithay::wayland::single_pixel_buffer::SinglePixelBufferState;
use smithay::wayland::viewporter::ViewporterState;
use smithay::wayland::virtual_keyboard::VirtualKeyboardManagerState;
use smithay::wayland::xdg_activation::XdgActivationState;

use crate::config::{CompositorConfig, TouchMode};
use crate::host::HostCallbacks;

/// Per-client Wayland state required by Smithay.
#[derive(Default)]
pub struct ClientState {
    pub compositor_state: CompositorClientState,
}

impl ClientData for ClientState {
    fn initialized(&self, _client_id: smithay::reexports::wayland_server::backend::ClientId) {}
    fn disconnected(
        &self,
        _client_id: smithay::reexports::wayland_server::backend::ClientId,
        _reason: smithay::reexports::wayland_server::backend::DisconnectReason,
    ) {
    }
}

/// One managed toplevel window.
pub struct WindowEntry {
    pub window: Window,
    /// Top-left in output logical coordinates.
    pub location: Point<i32, Logical>,
    /// Last size we configured (logical).
    pub size: Size<i32, Logical>,
    pub maximized: bool,
    pub fullscreen: bool,
    pub minimized: bool,
    /// Geometry to restore when leaving maximized/fullscreen.
    pub restore: Option<(Point<i32, Logical>, Size<i32, Logical>)>,
}

impl WindowEntry {
    pub fn surface(&self) -> Option<&WlSurface> {
        self.window.toplevel().map(|toplevel| toplevel.wl_surface())
    }

    pub fn toplevel(&self) -> Option<&ToplevelSurface> {
        self.window.toplevel()
    }
}

/// Interactive move started by a client's `xdg_toplevel.move` request.
#[derive(Debug, Clone)]
pub struct InteractiveMove {
    pub surface: WlSurface,
    pub pointer_start: Point<f64, Logical>,
    pub window_start: Point<i32, Logical>,
}

/// Interactive resize started by a client's `xdg_toplevel.resize` request.
#[derive(Debug, Clone)]
pub struct InteractiveResize {
    pub surface: WlSurface,
    pub pointer_start: Point<f64, Logical>,
    pub window_start: Point<i32, Logical>,
    pub size_start: Size<i32, Logical>,
    pub edges: u32,
}

/// The complete compositor state, owned by the event-loop thread.
pub struct WaylandState {
    pub display_handle: DisplayHandle,
    pub config: CompositorConfig,
    pub callbacks: Arc<dyn HostCallbacks>,
    pub start_time: Instant,

    // Wayland protocol state (Smithay).
    pub compositor_state: CompositorState,
    pub shm_state: ShmState,
    pub dmabuf_state: DmabufState,
    pub dmabuf_global: DmabufGlobal,
    pub xdg_shell_state: XdgShellState,
    pub xdg_decoration_state: XdgDecorationState,
    pub output_manager_state: OutputManagerState,
    pub seat_state: SeatState<Self>,
    pub data_device_state: DataDeviceState,
    pub primary_selection_state: PrimarySelectionState,
    pub cursor_shape_manager_state: CursorShapeManagerState,
    pub fractional_scale_manager_state: FractionalScaleManagerState,
    pub viewporter_state: ViewporterState,
    pub pointer_constraints_state: PointerConstraintsState,
    pub relative_pointer_manager_state: RelativePointerManagerState,
    pub virtual_keyboard_manager_state: VirtualKeyboardManagerState,
    pub xdg_activation_state: XdgActivationState,
    pub idle_inhibit_manager_state: IdleInhibitManagerState,
    pub single_pixel_buffer_state: SinglePixelBufferState,
    pub pointer_gestures_state: PointerGesturesState,

    // Input devices.
    pub seat: Seat<Self>,
    pub keyboard: KeyboardHandle<Self>,
    pub pointer: PointerHandle<Self>,
    pub touch: TouchHandle<Self>,

    // Output.
    pub output: Output,
    pub output_size: Size<i32, Logical>,
    pub output_scale: f64,

    // Window management.
    pub windows: Vec<WindowEntry>,
    pub focused: Option<usize>,
    pub popups: PopupManager,

    // Input state.
    pub pointer_location: Point<f64, Logical>,
    pub last_pointer_location: Point<f64, Logical>,
    pub cursor_status: CursorImageStatus,
    pub touch_mode: TouchMode,
    pub interactive_move: Option<InteractiveMove>,
    pub interactive_resize: Option<InteractiveResize>,
    pub pointer_button_down: bool,
    /// Keys consumed by a compositor binding (their release must be eaten).
    pub swallowed_keys: HashSet<u32>,
    /// First touch id when emulating a pointer.
    pub touch_pointer_id: Option<i32>,
    /// Active touch points in output coordinates.
    pub touch_points: HashMap<i32, Point<f64, Logical>>,
    /// Last averaged two-finger position for scroll emulation.
    pub touch_scroll_last: Option<Point<f64, Logical>>,

    // Frame scheduling.
    pub dirty: bool,
    pub last_frame: Instant,
    pub frames_presented: u64,

    // Clipboard.
    pub clipboard: Option<String>,
    /// A client selection that must be read after the current dispatch
    /// completes (Smithay installs the source after calling `new_selection`).
    pub pending_selection: Option<(Seat<Self>, Vec<String>)>,

    // Idle inhibition requested by clients.
    pub idle_inhibitors: HashSet<WlSurface>,
}

impl WaylandState {
    /// Creates the state and registers all globals on `display_handle`.
    ///
    /// `XKB_CONFIG_ROOT` must already point at usable XKB data (the engine
    /// extracts the bundled tree before calling this).
    pub fn new(
        display_handle: DisplayHandle,
        config: CompositorConfig,
        callbacks: Arc<dyn HostCallbacks>,
    ) -> Result<Self, String> {
        // v6: nested compositors (Hyprland/Aquamarine) bind wl_compositor 6.
        let compositor_state = CompositorState::new_v6::<Self>(&display_handle);
        let shm_state = ShmState::new::<Self>(
            &display_handle,
            [
                smithay::reexports::wayland_server::protocol::wl_shm::Format::Argb8888,
                smithay::reexports::wayland_server::protocol::wl_shm::Format::Xrgb8888,
            ],
        );
        let xdg_shell_state = XdgShellState::new::<Self>(&display_handle);
        // A software renderer can only read linear buffers, so advertise
        // exactly those. Nested compositors (Hyprland via Aquamarine) refuse
        // to start without this global.
        let dmabuf_formats = [
            Format {
                code: Fourcc::Argb8888,
                modifier: Modifier::Linear,
            },
            Format {
                code: Fourcc::Xrgb8888,
                modifier: Modifier::Linear,
            },
        ];
        let main_device = std::fs::metadata("/dev/dri/renderD128")
            .map(|meta| std::os::unix::fs::MetadataExt::rdev(&meta))
            .unwrap_or(0);
        let default_feedback = DmabufFeedbackBuilder::new(main_device, dmabuf_formats)
            .build()
            .map_err(|error| format!("could not build dmabuf feedback: {error}"))?;
        let mut dmabuf_state = DmabufState::new();
        let dmabuf_global = dmabuf_state
            .create_global_with_default_feedback::<Self>(&display_handle, &default_feedback);
        let xdg_decoration_state = XdgDecorationState::new::<Self>(&display_handle);
        let output_manager_state = OutputManagerState::new_with_xdg_output::<Self>(&display_handle);
        let data_device_state = DataDeviceState::new::<Self>(&display_handle);
        let primary_selection_state = PrimarySelectionState::new::<Self>(&display_handle);
        let cursor_shape_manager_state = CursorShapeManagerState::new::<Self>(&display_handle);
        let fractional_scale_manager_state =
            FractionalScaleManagerState::new::<Self>(&display_handle);
        let viewporter_state = ViewporterState::new::<Self>(&display_handle);
        let pointer_constraints_state = PointerConstraintsState::new::<Self>(&display_handle);
        let relative_pointer_manager_state =
            RelativePointerManagerState::new::<Self>(&display_handle);
        let virtual_keyboard_manager_state =
            VirtualKeyboardManagerState::new::<Self, _>(&display_handle, |_| true);
        let xdg_activation_state = XdgActivationState::new::<Self>(&display_handle);
        let idle_inhibit_manager_state = IdleInhibitManagerState::new::<Self>(&display_handle);
        let single_pixel_buffer_state = SinglePixelBufferState::new::<Self>(&display_handle);
        let pointer_gestures_state = PointerGesturesState::new::<Self>(&display_handle);

        let output = Output::new(
            config.output_name.clone(),
            smithay::output::PhysicalProperties {
                size: (0, 0).into(),
                subpixel: smithay::output::Subpixel::Unknown,
                make: "Termux".into(),
                model: "Wayland".into(),
            },
        );
        let initial_size = Size::from((800, 1280));
        let initial_mode = smithay::output::Mode {
            size: initial_size.to_physical(1),
            refresh: 60_000,
        };
        output.set_preferred(initial_mode);
        output.change_current_state(
            Some(initial_mode),
            Some(smithay::utils::Transform::Normal),
            Some(smithay::output::Scale::Fractional(
                CompositorConfig::normalize_scale(config.scale),
            )),
            Some(Point::from((0, 0))),
        );

        let mut seat_state = SeatState::new();
        let mut seat = seat_state.new_wl_seat(&display_handle, "seat0");
        let keyboard = seat
            .add_keyboard(
                smithay::input::keyboard::XkbConfig {
                    rules: "evdev",
                    model: &config.keyboard_model,
                    layout: &config.keyboard_layout,
                    variant: "",
                    options: None,
                },
                200,
                25,
            )
            .map_err(|error| format!("could not create keyboard: {error:?}"))?;
        let pointer = seat.add_pointer();
        let touch = seat.add_touch();

        let state = Self {
            display_handle,
            config: config.clone(),
            callbacks,
            start_time: Instant::now(),
            compositor_state,
            shm_state,
            dmabuf_state,
            dmabuf_global,
            xdg_shell_state,
            xdg_decoration_state,
            output_manager_state,
            seat_state,
            data_device_state,
            primary_selection_state,
            cursor_shape_manager_state,
            fractional_scale_manager_state,
            viewporter_state,
            pointer_constraints_state,
            relative_pointer_manager_state,
            virtual_keyboard_manager_state,
            xdg_activation_state,
            idle_inhibit_manager_state,
            single_pixel_buffer_state,
            pointer_gestures_state,
            seat,
            keyboard,
            pointer,
            touch,
            output,
            output_size: initial_size,
            output_scale: CompositorConfig::normalize_scale(config.scale),
            windows: Vec::new(),
            focused: None,
            popups: PopupManager::default(),
            pointer_location: Point::from((0.0, 0.0)),
            last_pointer_location: Point::from((0.0, 0.0)),
            cursor_status: CursorImageStatus::default_named(),
            touch_mode: config.touch_mode,
            interactive_move: None,
            interactive_resize: None,
            pointer_button_down: false,
            swallowed_keys: HashSet::new(),
            touch_pointer_id: None,
            touch_points: HashMap::new(),
            touch_scroll_last: None,
            dirty: true,
            last_frame: Instant::now(),
            frames_presented: 0,
            clipboard: None,
            pending_selection: None,
            idle_inhibitors: HashSet::new(),
        };

        state.output.create_global::<Self>(&state.display_handle);
        Ok(state)
    }

    pub fn time_msec(&self) -> u32 {
        self.start_time.elapsed().as_millis() as u32
    }

    pub fn output_rect(&self) -> smithay::utils::Rectangle<i32, Logical> {
        smithay::utils::Rectangle::from_size(self.output_size)
    }

    /// Updates the output mode and scale after an Android surface change.
    pub fn set_output_size(&mut self, size: Size<i32, Logical>, scale: f64) {
        let scale = CompositorConfig::normalize_scale(scale);
        self.output_size = size;
        self.output_scale = scale;
        let mode = smithay::output::Mode {
            size: size.to_physical(1),
            refresh: 60_000,
        };
        self.output.set_preferred(mode);
        self.output.change_current_state(
            Some(mode),
            None,
            Some(smithay::output::Scale::Fractional(scale)),
            None,
        );
        self.relayout_windows();
        self.update_fractional_scales();
        self.dirty = true;
    }

    /// Sends the current preferred fractional scale to every known surface.
    fn update_fractional_scales(&self) {
        fn visit(state: &WaylandState, surface: &WlSurface) {
            let scale = state.output_scale;
            smithay::wayland::compositor::with_states(surface, |states| {
                smithay::wayland::fractional_scale::with_fractional_scale(states, |data| {
                    data.set_preferred_scale(scale);
                });
            });
            for child in smithay::wayland::compositor::get_children(surface) {
                visit(state, &child);
            }
        }
        for entry in &self.windows {
            if let Some(toplevel) = entry.window.toplevel() {
                visit(self, toplevel.wl_surface());
            }
        }
    }

    /// Re-applies window geometry after an output resize.
    pub fn relayout_windows(&mut self) {
        let output = self.output_rect();
        for index in 0..self.windows.len() {
            if self.windows[index].fullscreen || self.windows[index].maximized {
                self.windows[index].size = output.size;
                self.windows[index].location = output.loc;
                self.configure_window(index);
            } else {
                let entry = &mut self.windows[index];
                entry.size = entry.size.clamp((160, 120), output.size);
                entry.location = clamp_location(entry.location, entry.size, output);
            }
        }
    }

    pub fn focused_entry(&self) -> Option<&WindowEntry> {
        self.focused.and_then(|index| self.windows.get(index))
    }

    /// Sets keyboard focus to the window at `index` (raising it).
    pub fn focus_window(&mut self, index: usize) {
        if index >= self.windows.len() {
            return;
        }
        self.raise_window(index);
        let index = self.windows.len() - 1;
        self.focused = Some(index);
        let surface = self.windows[index]
            .window
            .toplevel()
            .map(|toplevel| toplevel.wl_surface().clone());
        let serial = smithay::utils::SERIAL_COUNTER.next_serial();
        if let Some(surface) = surface {
            let keyboard = self.keyboard.clone();
            keyboard.set_focus(self, Some(surface.clone()), serial);
            let client = self.display_handle.get_client(surface.id()).ok();
            smithay::wayland::selection::data_device::set_data_device_focus(
                &self.display_handle,
                &self.seat,
                client,
            );
        }
        for index in 0..self.windows.len() {
            let active = Some(index) == self.focused;
            if let Some(toplevel) = self.windows[index].window.toplevel() {
                if toplevel.is_initial_configure_sent() {
                    toplevel.with_pending_state(|state| {
                        if active {
                            state.states.set(
                                smithay::reexports::wayland_protocols::xdg::shell::server::xdg_toplevel::State::Activated,
                            );
                        } else {
                            state.states.unset(
                                smithay::reexports::wayland_protocols::xdg::shell::server::xdg_toplevel::State::Activated,
                            );
                        }
                    });
                    toplevel.send_pending_configure();
                }
            }
        }
        self.dirty = true;
    }

    pub fn raise_window(&mut self, index: usize) {
        if index + 1 >= self.windows.len() {
            return;
        }
        let entry = self.windows.remove(index);
        self.windows.push(entry);
        // Fix up the focused index after reordering.
        if let Some(focused) = self.focused {
            self.focused = Some(if focused == index {
                self.windows.len() - 1
            } else if focused > index {
                focused - 1
            } else {
                focused
            });
        }
    }

    /// Cycles focus through live windows; `reverse` for Alt+Shift+Tab.
    pub fn cycle_focus(&mut self, reverse: bool) {
        let count = self.windows.len();
        if count < 2 {
            return;
        }
        let current = self.focused.unwrap_or(0);
        let next = if reverse {
            (current + count - 1) % count
        } else {
            (current + 1) % count
        };
        self.focus_window(next);
    }

    pub fn close_focused(&mut self) {
        if let Some(entry) = self.focused.and_then(|index| self.windows.get(index)) {
            if let Some(toplevel) = entry.window.toplevel() {
                toplevel.send_close();
            }
        }
    }

    pub fn toggle_maximize_focused(&mut self) {
        let Some(index) = self.focused else { return };
        let output = self.output_rect();
        let entry = &mut self.windows[index];
        entry.maximized = !entry.maximized;
        entry.fullscreen = false;
        if entry.maximized {
            entry.size = output.size;
            entry.location = output.loc;
        }
        self.configure_window(index);
        self.dirty = true;
    }

    pub fn toggle_fullscreen_focused(&mut self) {
        let Some(index) = self.focused else { return };
        let output = self.output_rect();
        let entry = &mut self.windows[index];
        entry.fullscreen = !entry.fullscreen;
        entry.maximized = false;
        if entry.fullscreen {
            entry.size = output.size;
            entry.location = output.loc;
        }
        self.configure_window(index);
        self.dirty = true;
    }

    /// Sends a configure for the current entry fields.
    pub fn configure_window(&self, index: usize) {
        let Some(entry) = self.windows.get(index) else {
            return;
        };
        let Some(toplevel) = entry.window.toplevel() else {
            return;
        };
        let active = Some(index) == self.focused;
        let size = entry.size;
        let maximized = entry.maximized;
        let fullscreen = entry.fullscreen;
        let bounds = self.output_size;
        toplevel.with_pending_state(|state| {
            use smithay::reexports::wayland_protocols::xdg::shell::server::xdg_toplevel::State;
            state.size = Some(size);
            state.bounds = Some(bounds);
            if maximized {
                state.states.set(State::Maximized);
            } else {
                state.states.unset(State::Maximized);
            }
            if fullscreen {
                state.states.set(State::Fullscreen);
            } else {
                state.states.unset(State::Fullscreen);
            }
            if active {
                state.states.set(State::Activated);
            } else {
                state.states.unset(State::Activated);
            }
        });
        toplevel.send_pending_configure();
    }

    /// Finds a window index by its toplevel surface.
    pub fn window_index_for_surface(&self, surface: &WlSurface) -> Option<usize> {
        self.windows.iter().position(|entry| {
            entry
                .surface()
                .is_some_and(|entry_surface| entry_surface == surface)
        })
    }

    /// Drops dead toplevels and fixes the focus.
    pub fn cleanup_windows(&mut self) {
        let before = self.windows.len();
        self.windows.retain(|entry| entry.window.alive());
        if self.windows.len() != before {
            self.focused = if self.windows.is_empty() {
                None
            } else {
                Some(self.windows.len() - 1)
            };
            if let Some(index) = self.focused {
                self.focus_window(index);
            }
            self.dirty = true;
        }
    }

    pub fn touch_mode(&self) -> TouchMode {
        self.touch_mode
    }

    pub fn toggle_touch_mode(&mut self) -> TouchMode {
        self.touch_mode = match self.touch_mode {
            TouchMode::Direct => TouchMode::Pointer,
            TouchMode::Pointer => TouchMode::Direct,
        };
        self.touch_mode
    }
}

fn clamp_location(
    location: Point<i32, Logical>,
    size: Size<i32, Logical>,
    output: smithay::utils::Rectangle<i32, Logical>,
) -> Point<i32, Logical> {
    let max_x = (output.loc.x + output.size.w - size.w).max(output.loc.x);
    let max_y = (output.loc.y + output.size.h - size.h).max(output.loc.y);
    Point::from((
        location.x.clamp(output.loc.x, max_x),
        location.y.clamp(output.loc.y, max_y),
    ))
}

/// Selection user data is the actual clipboard text for server-side offers.
pub type SelectionData = String;

impl SelectionHandler for WaylandState {
    type SelectionUserData = SelectionData;

    fn new_selection(
        &mut self,
        ty: SelectionTarget,
        source: Option<smithay::wayland::selection::SelectionSource>,
        _seat: Seat<Self>,
    ) {
        if ty != SelectionTarget::Clipboard {
            return;
        }
        let Some(source) = source else {
            self.clipboard = None;
            return;
        };
        // The seat's selection is only installed after this callback
        // returns, so remember the mime types and read them in
        // `post_dispatch`.
        self.pending_selection = Some((_seat, source.mime_types()));
    }

    fn send_selection(
        &mut self,
        _ty: SelectionTarget,
        _mime_type: String,
        fd: std::os::fd::OwnedFd,
        _seat: Seat<Self>,
        user_data: &Self::SelectionUserData,
    ) {
        use std::io::Write;
        let mut file = std::fs::File::from(fd);
        let _ = file.write_all(user_data.as_bytes());
    }
}

impl WaylandState {
    /// Runs deferred work that cannot happen inside a Wayland dispatch.
    pub fn post_dispatch(&mut self) {
        let Some((seat, mime_types)) = self.pending_selection.take() else {
            return;
        };
        let Some(mime) = pick_text_mime(&mime_types) else {
            return;
        };
        let mut fds = [0i32; 2];
        // SAFETY: fds points to two valid i32 slots; pipe2 does not retain it.
        if unsafe { libc::pipe2(fds.as_mut_ptr(), libc::O_CLOEXEC) } != 0 {
            return;
        }
        // SAFETY: pipe2 succeeded and returned two fresh owned descriptors.
        let (read_fd, write_fd) = unsafe {
            (
                std::os::fd::OwnedFd::from_raw_fd(fds[0]),
                std::os::fd::OwnedFd::from_raw_fd(fds[1]),
            )
        };
        if let Err(error) =
            smithay::wayland::selection::data_device::request_data_device_client_selection(
                &seat, mime, write_fd,
            )
        {
            self.callbacks
                .status(&format!("could not read client clipboard: {error}"));
            return;
        }
        let callbacks = self.callbacks.clone();
        std::thread::spawn(move || {
            use std::io::Read;
            let mut file = std::fs::File::from(read_fd);
            let mut bytes = Vec::new();
            if file.read_to_end(&mut bytes).is_ok() && !bytes.is_empty() {
                callbacks.clipboard_changed(&String::from_utf8_lossy(&bytes));
            }
        });
    }
}

impl WaylandState {
    /// Offers text to clients, replacing the current clipboard selection.
    pub fn set_clipboard(&mut self, text: &str) {
        self.clipboard = Some(text.to_owned());
        smithay::wayland::selection::data_device::set_data_device_selection(
            &self.display_handle,
            &self.seat,
            vec![
                "text/plain;charset=utf-8".into(),
                "text/plain".into(),
                "UTF8_STRING".into(),
                "STRING".into(),
            ],
            text.to_owned(),
        );
    }
}

fn pick_text_mime(mime_types: &[String]) -> Option<String> {
    const PREFERRED: [&str; 4] = [
        "text/plain;charset=utf-8",
        "text/plain",
        "UTF8_STRING",
        "STRING",
    ];
    PREFERRED
        .iter()
        .find(|wanted| mime_types.iter().any(|mime| mime == *wanted))
        .map(|wanted| wanted.to_string())
        .or_else(|| {
            mime_types
                .iter()
                .find(|mime| mime.starts_with("text/"))
                .cloned()
        })
}

impl DataDeviceHandler for WaylandState {
    fn data_device_state(&self) -> &DataDeviceState {
        &self.data_device_state
    }
}

impl ClientDndGrabHandler for WaylandState {}
impl ServerDndGrabHandler for WaylandState {}

impl OutputHandler for WaylandState {}

impl BufferHandler for WaylandState {
    fn buffer_destroyed(
        &mut self,
        _buffer: &smithay::reexports::wayland_server::protocol::wl_buffer::WlBuffer,
    ) {
    }
}

impl ShmHandler for WaylandState {
    fn shm_state(&self) -> &ShmState {
        &self.shm_state
    }
}

impl DmabufHandler for WaylandState {
    fn dmabuf_state(&mut self) -> &mut DmabufState {
        &mut self.dmabuf_state
    }

    fn dmabuf_imported(&mut self, _global: &DmabufGlobal, _dmabuf: Dmabuf, notifier: ImportNotifier) {
        // The software renderer reads linear dmabufs through the CPU at draw
        // time, so every import is accepted here.
        let _ = notifier.successful::<WaylandState>();
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn picks_text_mime_types_in_preference_order() {
        let offered = vec![
            "image/png".to_string(),
            "text/plain".to_string(),
            "UTF8_STRING".to_string(),
        ];
        assert_eq!(pick_text_mime(&offered).as_deref(), Some("text/plain"));
        assert_eq!(
            pick_text_mime(&[
                "text/plain;charset=utf-8".to_string(),
                "text/plain".to_string()
            ])
            .as_deref(),
            Some("text/plain;charset=utf-8")
        );
        assert_eq!(
            pick_text_mime(&["text/html".to_string()]).as_deref(),
            Some("text/html")
        );
        assert_eq!(pick_text_mime(&["image/png".to_string()]), None);
    }

    #[test]
    fn clamps_windows_into_the_output() {
        let output = smithay::utils::Rectangle::from_size((800, 600).into());
        assert_eq!(
            clamp_location(Point::from((-100, -50)), (200, 100).into(), output),
            Point::from((0, 0))
        );
        assert_eq!(
            clamp_location(Point::from((900, 700)), (200, 100).into(), output),
            Point::from((600, 500))
        );
        // An oversized window is pinned to the top-left, never negative.
        assert_eq!(
            clamp_location(Point::from((100, 100)), (1000, 800).into(), output),
            Point::from((0, 0))
        );
    }
}
