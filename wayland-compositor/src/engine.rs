//! Compositor engine: owns the calloop event loop, the Wayland display, the
//! compositor state and the output target on one dedicated thread.
//!
//! The engine is platform-independent (the output target is a trait), so the
//! full Wayland loop can be exercised by host integration tests.

use std::path::PathBuf;
use std::sync::Arc;
use std::sync::mpsc;
use std::thread::{self, JoinHandle};

use calloop::channel::{Channel, Event as ChannelEvent, Sender, channel};
use calloop::generic::Generic;
use calloop::{EventLoop, Interest, LoopSignal, Mode, PostAction};
use smithay::reexports::wayland_server::Display;
use smithay::reexports::wayland_server::ListeningSocket;
use smithay::utils::{Logical, Size};

use crate::config::CompositorConfig;
use crate::host::HostCallbacks;
use crate::runtime::{prepare_runtime_dir, socket_path};
use crate::state::InputEvent;
use crate::state::{ClientState, WaylandState};
use crate::target::OutputTarget;
use crate::xkb_data;

/// Commands accepted by the engine thread.
pub enum Command {
    /// New Android surface (or a test target) with its logical size/scale.
    AttachOutput {
        target: Box<dyn OutputTarget>,
        size: Size<i32, Logical>,
        scale: f64,
    },
    DetachOutput,
    Input(InputEvent),
    /// Text placed in the clipboard by the Android side.
    SetClipboard(String),
    /// Toggle touch mode and report the new mode through the status callback.
    ToggleTouchMode,
    Shutdown,
}

/// Handle to a running compositor engine.
pub struct Engine {
    tx: Sender<Command>,
    join: Option<JoinHandle<()>>,
}

impl Engine {
    /// Starts the engine thread and waits until the Wayland socket is bound.
    pub fn spawn(
        config: CompositorConfig,
        callbacks: Arc<dyn HostCallbacks>,
    ) -> Result<Self, String> {
        let (tx, rx): (Sender<Command>, Channel<Command>) = channel();
        let (ready_tx, ready_rx) = mpsc::sync_channel::<Result<(), String>>(1);
        let join = thread::Builder::new()
            .name("wayland-compositor".into())
            .spawn(move || run(config, callbacks, rx, ready_tx))
            .map_err(|error| format!("could not start compositor thread: {error}"))?;
        match ready_rx.recv() {
            Ok(Ok(())) => Ok(Self {
                tx,
                join: Some(join),
            }),
            Ok(Err(message)) => {
                let _ = join.join();
                Err(message)
            }
            Err(_) => {
                let _ = join.join();
                Err("compositor thread exited during startup".into())
            }
        }
    }

    pub fn sender(&self) -> Sender<Command> {
        self.tx.clone()
    }

    /// Synchronous shutdown, used by tests.
    pub fn shutdown(mut self) {
        let _ = self.tx.send(Command::Shutdown);
        if let Some(join) = self.join.take() {
            let _ = join.join();
        }
    }
}

impl Drop for Engine {
    fn drop(&mut self) {
        let _ = self.tx.send(Command::Shutdown);
        // Detach rather than join: Drop runs on a Binder/UI thread and must
        // not wait for the compositor. The thread exits after Shutdown.
        drop(self.join.take());
    }
}

struct LoopData {
    state: WaylandState,
    target: Option<Box<dyn OutputTarget>>,
    loop_signal: LoopSignal,
    callbacks: Arc<dyn HostCallbacks>,
}

fn run(
    config: CompositorConfig,
    callbacks: Arc<dyn HostCallbacks>,
    commands: Channel<Command>,
    ready: mpsc::SyncSender<Result<(), String>>,
) {
    match setup(config, callbacks, commands, &ready) {
        Ok(mut running) => {
            if let Err(error) = running.0.run(None, &mut running.1, |_| {}) {
                running
                    .1
                    .callbacks
                    .status(&format!("event loop failed: {error}"));
            }
        }
        Err(message) => {
            // The receiver may already be gone if the caller timed out.
            let _ = ready.send(Err(message));
        }
    }
}

type RunningLoop = (EventLoop<'static, LoopData>, LoopData);

fn setup(
    config: CompositorConfig,
    callbacks: Arc<dyn HostCallbacks>,
    commands: Channel<Command>,
    ready: &mpsc::SyncSender<Result<(), String>>,
) -> Result<RunningLoop, String> {
    let runtime = prepare_runtime_dir(&config.runtime_dir).map_err(|error| error.to_string())?;
    let xkb_root = xkb_data::materialize(&runtime)
        .map_err(|error| format!("could not extract XKB data: {error}"))?;
    // SAFETY: this runs once at compositor startup, before any XKB keymap is
    // compiled, and XKB_CONFIG_ROOT is only read by libxkbcommon. No other
    // thread in this process mutates it.
    unsafe {
        std::env::set_var("XKB_CONFIG_ROOT", &xkb_root);
    }

    let socket = socket_path(&runtime, &config.socket_name).map_err(|error| error.to_string())?;
    let event_loop: EventLoop<'static, LoopData> =
        EventLoop::try_new().map_err(|error| format!("could not create event loop: {error}"))?;
    let loop_signal = event_loop.get_signal();

    let display: Display<WaylandState> = Display::new().map_err(|error| error.to_string())?;
    let display_handle = display.handle();
    let state = WaylandState::new(display_handle.clone(), config.clone(), callbacks.clone())?;

    let listener = ListeningSocket::bind_absolute(socket.clone())
        .map_err(|error| format!("could not bind {}: {error}", socket.display()))?;

    event_loop
        .handle()
        .insert_source(
            Generic::new(listener, Interest::READ, Mode::Level),
            |_, listener, data: &mut LoopData| {
                while let Some(stream) = listener.accept()? {
                    data.state
                        .display_handle
                        .insert_client(stream, Arc::new(ClientState::default()))
                        .map_err(|error| std::io::Error::other(error.to_string()))?;
                }
                Ok(PostAction::Continue)
            },
        )
        .map_err(|error| format!("could not register socket source: {error}"))?;

    event_loop
        .handle()
        .insert_source(
            Generic::new(display, Interest::READ, Mode::Level),
            |_, display, data: &mut LoopData| {
                // SAFETY: the display is never dropped while the loop runs; the
                // source owns it for the lifetime of the event loop.
                unsafe {
                    display
                        .get_mut()
                        .dispatch_clients(&mut data.state)
                        .map_err(|error| std::io::Error::other(error.to_string()))?;
                }
                data.state.cleanup_windows();
                data.state.post_dispatch();
                render_if_needed(data);
                data.state
                    .display_handle
                    .flush_clients()
                    .map_err(|error| std::io::Error::other(error.to_string()))?;
                Ok(PostAction::Continue)
            },
        )
        .map_err(|error| format!("could not register display source: {error}"))?;

    event_loop
        .handle()
        .insert_source(commands, |event, _, data: &mut LoopData| {
            if let ChannelEvent::Msg(command) = event {
                handle_command(data, command);
                let _ = data.state.display_handle.flush_clients();
            }
        })
        .map_err(|error| format!("could not register command source: {error}"))?;

    let data = LoopData {
        state,
        target: None,
        loop_signal,
        callbacks: callbacks.clone(),
    };

    callbacks.wayland_ready(&socket.to_string_lossy());
    ready
        .send(Ok(()))
        .map_err(|_| "engine caller disappeared".to_string())?;
    Ok((event_loop, data))
}

fn handle_command(data: &mut LoopData, command: Command) {
    match command {
        Command::AttachOutput {
            target,
            size,
            scale,
        } => {
            data.target = Some(target);
            data.state.set_output_size(size, scale);
            data.state.dirty = true;
            render_if_needed(data);
        }
        Command::DetachOutput => {
            data.target = None;
            data.state.dirty = false;
        }
        Command::Input(event) => {
            data.state.handle_input(event);
            render_if_needed(data);
        }
        Command::SetClipboard(text) => {
            data.state.set_clipboard(&text);
            render_if_needed(data);
        }
        Command::ToggleTouchMode => {
            data.state.toggle_touch_mode();
        }
        Command::Shutdown => data.loop_signal.stop(),
    }
}

fn render_if_needed(data: &mut LoopData) {
    if !data.state.dirty {
        return;
    }
    let Some(target) = data.target.as_mut() else {
        // Without an output there is nowhere to present; keep clients idle
        // instead of spinning on frame callbacks.
        data.state.dirty = false;
        return;
    };
    let frame = data.state.render_frame();
    match target.present(&frame) {
        Ok(()) => {
            data.state.frames_presented += 1;
            data.state.send_frame_callbacks();
        }
        Err(error) => {
            data.callbacks.status(&format!("present failed: {error}"));
        }
    }
    data.state.dirty = false;
}

/// Convenience for hosts: absolute path of the default socket in a runtime dir.
pub fn default_socket(runtime_dir: &std::path::Path) -> Option<PathBuf> {
    socket_path(runtime_dir, crate::runtime::DEFAULT_SOCKET_NAME).ok()
}
