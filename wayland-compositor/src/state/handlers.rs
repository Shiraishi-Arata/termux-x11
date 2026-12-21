//! Smithay protocol handler implementations.

use smithay::backend::renderer::utils::on_commit_buffer_handler;
use smithay::delegate_compositor;
use smithay::delegate_cursor_shape;
use smithay::delegate_data_device;
use smithay::delegate_dmabuf;
use smithay::delegate_fractional_scale;
use smithay::delegate_idle_inhibit;
use smithay::delegate_output;
use smithay::delegate_pointer_constraints;
use smithay::delegate_pointer_gestures;
use smithay::delegate_primary_selection;
use smithay::delegate_relative_pointer;
use smithay::delegate_seat;
use smithay::delegate_shm;
use smithay::delegate_single_pixel_buffer;
use smithay::delegate_virtual_keyboard_manager;
use smithay::delegate_viewporter;
use smithay::delegate_xdg_activation;
use smithay::delegate_xdg_decoration;
use smithay::delegate_xdg_shell;
use smithay::desktop::{
    PopupKind, Window, find_popup_root_surface, get_popup_toplevel_coords,
};
use smithay::input::Seat;
use smithay::input::SeatHandler;
use smithay::input::SeatState;
use smithay::input::pointer::{CursorImageStatus, PointerHandle};
use smithay::reexports::wayland_protocols::xdg::shell::server::xdg_toplevel;
use smithay::reexports::wayland_server::Client;
use smithay::reexports::wayland_server::protocol::wl_seat;
use smithay::reexports::wayland_server::protocol::wl_surface::WlSurface;
use smithay::utils::{Logical, Point, Rectangle, SERIAL_COUNTER, Serial, Size};
use smithay::wayland::compositor::{
    CompositorHandler, CompositorState, SubsurfaceCachedState, get_children, get_parent,
    is_sync_subsurface, with_states,
};
use smithay::wayland::fractional_scale::{self, FractionalScaleHandler};
use smithay::wayland::idle_inhibit::IdleInhibitHandler;
use smithay::wayland::pointer_constraints::{
    PointerConstraintsHandler, with_pointer_constraint,
};
use smithay::wayland::selection::primary_selection::{
    PrimarySelectionHandler, PrimarySelectionState,
};
use smithay::reexports::wayland_protocols::xdg::decoration::zv1::server::zxdg_toplevel_decoration_v1::Mode as DecorationMode;
use smithay::wayland::shell::xdg::decoration::XdgDecorationHandler;
use smithay::wayland::tablet_manager::TabletSeatHandler;
use smithay::wayland::xdg_activation::{
    XdgActivationHandler, XdgActivationState, XdgActivationToken, XdgActivationTokenData,
};
use smithay::wayland::shell::xdg::{
    PopupSurface, PositionerState, ToplevelSurface, XdgShellHandler, XdgShellState,
};

use crate::state::{ClientState, InteractiveMove, InteractiveResize, WaylandState, WindowEntry};

impl CompositorHandler for WaylandState {
    fn compositor_state(&mut self) -> &mut CompositorState {
        &mut self.compositor_state
    }

    fn client_compositor_state<'a>(
        &self,
        client: &'a Client,
    ) -> &'a smithay::wayland::compositor::CompositorClientState {
        &client.get_data::<ClientState>().unwrap().compositor_state
    }

    fn new_surface(&mut self, surface: &WlSurface) {
        self.output.enter(surface);
    }

    fn commit(&mut self, surface: &WlSurface) {
        on_commit_buffer_handler::<Self>(surface);

        if !is_sync_subsurface(surface) {
            let mut root = surface.clone();
            while let Some(parent) = get_parent(&root) {
                root = parent;
            }
            if let Some(entry) = self
                .windows
                .iter_mut()
                .find(|entry| entry.surface().is_some_and(|s| *s == root))
            {
                entry.window.on_commit();
            }
        }

        // Initial configure for toplevels and popups is sent after the first
        // commit, as required by xdg-shell.
        if let Some(index) = self.window_index_for_surface(surface) {
            if let Some(toplevel) = self.windows[index].window.toplevel() {
                if !toplevel.is_initial_configure_sent() {
                    self.configure_window(index);
                }
            }
        }

        self.popups.commit(surface);
        if let Some(popup) = self.popups.find_popup(surface) {
            match popup {
                PopupKind::Xdg(ref xdg) => {
                    if !xdg.is_initial_configure_sent() {
                        let _ = xdg.send_configure();
                    }
                }
                PopupKind::InputMethod(ref _input_method) => {}
            }
        }

        self.dirty = true;
    }

    fn destroyed(&mut self, surface: &WlSurface) {
        self.output.leave(surface);
    }
}

delegate_compositor!(WaylandState);
delegate_shm!(WaylandState);
delegate_dmabuf!(WaylandState);
delegate_output!(WaylandState);
delegate_data_device!(WaylandState);

impl SeatHandler for WaylandState {
    type KeyboardFocus = WlSurface;
    type PointerFocus = WlSurface;
    type TouchFocus = WlSurface;

    fn seat_state(&mut self) -> &mut SeatState<Self> {
        &mut self.seat_state
    }

    fn focus_changed(&mut self, _seat: &Seat<Self>, _focused: Option<&WlSurface>) {}

    fn cursor_image(&mut self, _seat: &Seat<Self>, image: CursorImageStatus) {
        self.cursor_status = image;
        self.dirty = true;
    }
}

delegate_seat!(WaylandState);

impl XdgShellHandler for WaylandState {
    fn xdg_shell_state(&mut self) -> &mut XdgShellState {
        &mut self.xdg_shell_state
    }

    fn new_toplevel(&mut self, surface: ToplevelSurface) {
        let window = Window::new_wayland_window(surface);
        let output = self.output_rect();
        let maximized = self.windows.is_empty();
        let size = if maximized {
            output.size
        } else {
            Size::from((output.size.w * 3 / 4, output.size.h * 3 / 4))
        };
        let cascade = 48 * (self.windows.len() as i32 % 6);
        let location = Point::from((
            output.loc.x + (output.size.w - size.w) / 2 + cascade,
            output.loc.y + (output.size.h - size.h) / 2 + cascade,
        ));
        let location = clamp_location(location, size, output);
        self.windows.push(WindowEntry {
            window,
            location,
            size,
            maximized,
            fullscreen: false,
            minimized: false,
            restore: None,
        });
        let index = self.windows.len() - 1;
        // The initial configure is sent from `commit` after the client's
        // first (buffer-less) commit, as xdg-shell requires.
        self.focus_window(index);
    }

    fn new_popup(&mut self, surface: PopupSurface, _positioner: PositionerState) {
        self.unconstrain_popup(&surface);
        let _ = self.popups.track_popup(PopupKind::Xdg(surface));
    }

    fn grab(&mut self, _surface: PopupSurface, _seat: wl_seat::WlSeat, _serial: Serial) {
        // Popup grabs are approximated by dismissing popups on outside
        // clicks (see pointer_button); a full popup grab is TODO(M2).
    }

    fn reposition_request(
        &mut self,
        surface: PopupSurface,
        positioner: PositionerState,
        token: u32,
    ) {
        surface.with_pending_state(|state| {
            state.geometry = positioner.get_geometry();
            state.positioner = positioner;
        });
        self.unconstrain_popup(&surface);
        surface.send_repositioned(token);
    }

    fn move_request(&mut self, surface: ToplevelSurface, _seat: wl_seat::WlSeat, _serial: Serial) {
        if let Some(index) = self.window_index_for_surface(surface.wl_surface()) {
            self.focus_window(index);
            self.interactive_move = Some(InteractiveMove {
                surface: surface.wl_surface().clone(),
                pointer_start: self.pointer_location,
                window_start: self.windows[index].location,
            });
        }
    }

    fn resize_request(
        &mut self,
        surface: ToplevelSurface,
        _seat: wl_seat::WlSeat,
        _serial: Serial,
        edges: xdg_toplevel::ResizeEdge,
    ) {
        if let Some(index) = self.window_index_for_surface(surface.wl_surface()) {
            self.focus_window(index);
            self.interactive_resize = Some(InteractiveResize {
                surface: surface.wl_surface().clone(),
                pointer_start: self.pointer_location,
                window_start: self.windows[index].location,
                size_start: self.windows[index].size,
                edges: edges as u32,
            });
        }
    }

    fn maximize_request(&mut self, surface: ToplevelSurface) {
        if let Some(index) = self.window_index_for_surface(surface.wl_surface()) {
            let output = self.output_rect();
            let entry = &mut self.windows[index];
            if !entry.maximized {
                entry.restore = Some((entry.location, entry.size));
            }
            entry.maximized = true;
            entry.fullscreen = false;
            entry.size = output.size;
            entry.location = output.loc;
            self.configure_window(index);
            self.focus_window(index);
            self.dirty = true;
        }
    }

    fn unmaximize_request(&mut self, surface: ToplevelSurface) {
        if let Some(index) = self.window_index_for_surface(surface.wl_surface()) {
            let output = self.output_rect();
            let entry = &mut self.windows[index];
            entry.maximized = false;
            if let Some((location, size)) = entry.restore.take() {
                entry.location = clamp_location(location, size, output);
                entry.size = size;
            }
            self.configure_window(index);
            self.dirty = true;
        }
    }

    fn fullscreen_request(
        &mut self,
        surface: ToplevelSurface,
        _output: Option<smithay::reexports::wayland_server::protocol::wl_output::WlOutput>,
    ) {
        if let Some(index) = self.window_index_for_surface(surface.wl_surface()) {
            let output = self.output_rect();
            let entry = &mut self.windows[index];
            if !entry.fullscreen {
                entry.restore = Some((entry.location, entry.size));
            }
            entry.fullscreen = true;
            entry.maximized = false;
            entry.size = output.size;
            entry.location = output.loc;
            self.configure_window(index);
            self.focus_window(index);
            self.dirty = true;
        }
    }

    fn unfullscreen_request(&mut self, surface: ToplevelSurface) {
        if let Some(index) = self.window_index_for_surface(surface.wl_surface()) {
            let output = self.output_rect();
            let entry = &mut self.windows[index];
            entry.fullscreen = false;
            if let Some((location, size)) = entry.restore.take() {
                entry.location = clamp_location(location, size, output);
                entry.size = size;
            }
            self.configure_window(index);
            self.dirty = true;
        }
    }

    fn minimize_request(&mut self, surface: ToplevelSurface) {
        if let Some(index) = self.window_index_for_surface(surface.wl_surface()) {
            self.windows[index].minimized = true;
            let next = (0..self.windows.len())
                .rev()
                .find(|&other| other != index && !self.windows[other].minimized);
            match next {
                Some(next) => self.focus_window(next),
                None => {
                    self.focused = None;
                    let serial = SERIAL_COUNTER.next_serial();
                    let keyboard = self.keyboard.clone();
                    keyboard.set_focus(self, Option::<WlSurface>::None, serial);
                }
            }
            self.dirty = true;
        }
    }

    fn toplevel_destroyed(&mut self, surface: ToplevelSurface) {
        if let Some(index) = self.window_index_for_surface(surface.wl_surface()) {
            self.windows.remove(index);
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

    fn popup_destroyed(&mut self, _surface: PopupSurface) {}
}

delegate_xdg_shell!(WaylandState);

impl WaylandState {
    /// Adjusts a popup position so it stays inside the output.
    fn unconstrain_popup(&self, popup: &PopupSurface) {
        let Ok(root) = find_popup_root_surface(&PopupKind::Xdg(popup.clone())) else {
            return;
        };
        let Some(index) = self.window_index_for_surface(&root) else {
            return;
        };
        let entry = &self.windows[index];
        let output = self.output_rect();
        let window_geometry = entry.window.geometry();

        let mut target = output;
        target.loc -= get_popup_toplevel_coords(&PopupKind::Xdg(popup.clone()));
        target.loc -= window_geometry.loc;
        target.loc -= entry.location.to_f64().to_i32_round();

        popup.with_pending_state(|state| {
            state.geometry = state.positioner.get_unconstrained_geometry(target);
        });
    }

    /// Global output-space origin of a surface inside any window's tree.
    fn surface_origin(&self, target: &WlSurface) -> Option<Point<i32, Logical>> {
        for entry in &self.windows {
            let root = entry.window.toplevel()?.wl_surface();
            if let Some(origin) = surface_origin_in_tree(root, target, Point::from((0, 0))) {
                return Some(origin + entry.location);
            }
        }
        None
    }

    /// Closes popups of every window when the pointer clicks outside them.
    pub(crate) fn dismiss_popups_outside(&mut self, position: Point<f64, Logical>) {
        let mut dismissed = false;
        for entry in self.windows.iter().rev() {
            let Some(toplevel) = entry.window.toplevel() else {
                continue;
            };
            for (popup, popup_offset) in
                smithay::desktop::PopupManager::popups_for_surface(toplevel.wl_surface())
            {
                let offset = entry.window.geometry().loc + popup_offset - popup.geometry().loc;
                let rect = Rectangle::new(entry.location + offset, popup.geometry().size);
                if !rect.contains(position.to_i32_round()) {
                    let _ = smithay::desktop::PopupManager::dismiss_popup(
                        toplevel.wl_surface(),
                        &popup,
                    );
                    dismissed = true;
                }
            }
        }
        if dismissed {
            self.dirty = true;
        }
    }
}

impl XdgDecorationHandler for WaylandState {
    fn new_decoration(&mut self, toplevel: ToplevelSurface) {
        self.apply_decoration_mode(&toplevel);
    }

    fn request_mode(&mut self, toplevel: ToplevelSurface, _mode: DecorationMode) {
        // This compositor draws no server-side decorations, so always ask the
        // client to draw its own.
        self.apply_decoration_mode(&toplevel);
    }

    fn unset_mode(&mut self, toplevel: ToplevelSurface) {
        self.apply_decoration_mode(&toplevel);
    }
}

impl WaylandState {
    fn apply_decoration_mode(&self, toplevel: &ToplevelSurface) {
        toplevel.with_pending_state(|state| {
            state.decoration_mode = Some(DecorationMode::ClientSide);
        });
        if toplevel.is_initial_configure_sent() {
            toplevel.send_pending_configure();
        }
    }
}

delegate_xdg_decoration!(WaylandState);

impl PrimarySelectionHandler for WaylandState {
    fn primary_selection_state(&self) -> &PrimarySelectionState {
        &self.primary_selection_state
    }
}

delegate_primary_selection!(WaylandState);
impl TabletSeatHandler for WaylandState {}

delegate_cursor_shape!(WaylandState);

impl FractionalScaleHandler for WaylandState {
    fn new_fractional_scale(&mut self, surface: WlSurface) {
        let scale = self.output_scale;
        with_states(&surface, |states| {
            fractional_scale::with_fractional_scale(states, |state| {
                state.set_preferred_scale(scale);
            });
        });
    }
}

delegate_fractional_scale!(WaylandState);
delegate_viewporter!(WaylandState);

impl PointerConstraintsHandler for WaylandState {
    fn new_constraint(&mut self, surface: &WlSurface, pointer: &PointerHandle<Self>) {
        if pointer.current_focus().as_ref() == Some(surface) {
            with_pointer_constraint(surface, pointer, |constraint| {
                if let Some(constraint) = constraint {
                    constraint.activate();
                }
            });
        }
    }

    fn cursor_position_hint(
        &mut self,
        surface: &WlSurface,
        _pointer: &PointerHandle<Self>,
        location: Point<f64, Logical>,
    ) {
        if let Some(origin) = self.surface_origin(surface) {
            let position = origin.to_f64() + location;
            let output = self.output_rect();
            self.pointer_location = Point::from((
                position.x.clamp(0.0, (output.size.w - 1) as f64),
                position.y.clamp(0.0, (output.size.h - 1) as f64),
            ));
            self.dirty = true;
        }
    }
}

delegate_pointer_constraints!(WaylandState);
delegate_relative_pointer!(WaylandState);
delegate_virtual_keyboard_manager!(WaylandState);
delegate_pointer_gestures!(WaylandState);

impl XdgActivationHandler for WaylandState {
    fn activation_state(&mut self) -> &mut XdgActivationState {
        &mut self.xdg_activation_state
    }

    fn request_activation(
        &mut self,
        token: XdgActivationToken,
        _token_data: XdgActivationTokenData,
        surface: WlSurface,
    ) {
        if let Some(index) = self.window_index_for_surface(&surface) {
            self.focus_window(index);
        }
        self.xdg_activation_state.remove_token(&token);
    }
}

delegate_xdg_activation!(WaylandState);

impl IdleInhibitHandler for WaylandState {
    fn inhibit(&mut self, surface: WlSurface) {
        if self.idle_inhibitors.insert(surface) {
            self.callbacks.status("idle inhibition enabled");
        }
    }

    fn uninhibit(&mut self, surface: WlSurface) {
        if self.idle_inhibitors.remove(&surface) {
            self.callbacks.status("idle inhibition disabled");
        }
    }
}

delegate_idle_inhibit!(WaylandState);
delegate_single_pixel_buffer!(WaylandState);

fn surface_origin_in_tree(
    root: &WlSurface,
    target: &WlSurface,
    origin: Point<i32, Logical>,
) -> Option<Point<i32, Logical>> {
    if root == target {
        return Some(origin);
    }
    for child in get_children(root) {
        let offset = with_states(&child, |states| {
            states
                .cached_state
                .get::<SubsurfaceCachedState>()
                .current()
                .location
        });
        if let Some(found) = surface_origin_in_tree(&child, target, origin + offset) {
            return Some(found);
        }
    }
    None
}

fn clamp_location(
    location: Point<i32, Logical>,
    size: Size<i32, Logical>,
    output: Rectangle<i32, Logical>,
) -> Point<i32, Logical> {
    let max_x = (output.loc.x + output.size.w - size.w).max(output.loc.x);
    let max_y = (output.loc.y + output.size.h - size.h).max(output.loc.y);
    Point::from((
        location.x.clamp(output.loc.x, max_x),
        location.y.clamp(output.loc.y, max_y),
    ))
}
