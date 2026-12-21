//! End-to-end host test: a real Wayland client connects over the Unix socket,
//! maps an xdg toplevel with a solid `wl_shm` buffer, and the compositor
//! presents it through the `OutputTarget` path.

use std::os::fd::AsFd;
use std::os::unix::net::UnixStream;
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex, mpsc};
use std::time::{Duration, Instant};

use termux_wayland::config::{CompositorConfig, TouchMode};
use termux_wayland::engine::{Command, Engine};
use termux_wayland::host::HostCallbacks;
use termux_wayland::render::frame::Frame;
use termux_wayland::state::InputEvent;
use termux_wayland::target::OutputTarget;
use wayland_client::protocol::{
    wl_buffer, wl_compositor, wl_data_device, wl_data_device_manager, wl_data_offer,
    wl_data_source, wl_keyboard, wl_pointer, wl_registry, wl_seat, wl_shm, wl_shm_pool, wl_surface,
};
use wayland_client::{
    Connection, Dispatch, QueueHandle,
    globals::{GlobalListContents, registry_queue_init},
};
use wayland_protocols::xdg::shell::client::{
    xdg_popup, xdg_positioner, xdg_surface, xdg_toplevel, xdg_wm_base,
};

#[derive(Default)]
struct Callbacks {
    ready: Mutex<Option<String>>,
    ready_tx: Mutex<Option<mpsc::Sender<String>>>,
    status: Mutex<Vec<String>>,
    clipboard: Mutex<Vec<String>>,
}

impl HostCallbacks for Callbacks {
    fn wayland_ready(&self, path: &str) {
        *self.ready.lock().unwrap() = Some(path.to_string());
        if let Some(tx) = self.ready_tx.lock().unwrap().take() {
            let _ = tx.send(path.to_string());
        }
    }
    fn clipboard_changed(&self, text: &str) {
        self.clipboard.lock().unwrap().push(text.to_string());
    }
    fn text_input_active(&self, _active: bool) {}
    fn status(&self, message: &str) {
        self.status.lock().unwrap().push(message.to_string());
    }
}

struct RecordingTarget {
    last: Arc<Mutex<Option<Frame>>>,
    presented: Arc<AtomicBool>,
}

impl OutputTarget for RecordingTarget {
    fn present(&mut self, frame: &Frame) -> Result<(), String> {
        *self.last.lock().unwrap() = Some(frame.clone());
        self.presented.store(true, Ordering::Release);
        Ok(())
    }
}

#[derive(Clone, Default)]
struct InputRecord {
    keys: Arc<Mutex<Vec<(u32, u32)>>>,
    motions: Arc<Mutex<Vec<(f64, f64)>>>,
    selection_set: Arc<AtomicBool>,
    clipboard_out_written: Arc<AtomicBool>,
    clipboard_in: Arc<Mutex<String>>,
}

/// User data marker for the popup's xdg_surface.
struct PopupXdg;

struct ClientState {
    configured: Arc<AtomicBool>,
    configured_size: Arc<Mutex<Option<(i32, i32)>>>,
    input: InputRecord,
    serial: Arc<Mutex<Option<u32>>>,
    data_offer: Option<wl_data_offer::WlDataOffer>,
    data_mimes: Vec<String>,
    data_source: Option<wl_data_source::WlDataSource>,
    popup_configured: bool,
}

macro_rules! ignore_interface {
    ($($iface:ty),* $(,)?) => {
        $(
            impl Dispatch<$iface, ()> for ClientState {
                fn event(
                    _state: &mut Self,
                    _proxy: &$iface,
                    _event: <$iface as wayland_client::Proxy>::Event,
                    _data: &(),
                    _conn: &Connection,
                    _qh: &QueueHandle<Self>,
                ) {}
            }
        )*
    };
}

ignore_interface!(
    wl_compositor::WlCompositor,
    wl_surface::WlSurface,
    wl_shm::WlShm,
    wl_shm_pool::WlShmPool,
    wl_buffer::WlBuffer,
);

impl Dispatch<wl_seat::WlSeat, ()> for ClientState {
    fn event(
        _state: &mut Self,
        _proxy: &wl_seat::WlSeat,
        _event: <wl_seat::WlSeat as wayland_client::Proxy>::Event,
        _data: &(),
        _conn: &Connection,
        _qh: &QueueHandle<Self>,
    ) {
    }
}

impl Dispatch<wl_keyboard::WlKeyboard, ()> for ClientState {
    fn event(
        state: &mut Self,
        _proxy: &wl_keyboard::WlKeyboard,
        event: <wl_keyboard::WlKeyboard as wayland_client::Proxy>::Event,
        _data: &(),
        _conn: &Connection,
        _qh: &QueueHandle<Self>,
    ) {
        match event {
            wl_keyboard::Event::Key {
                key,
                state: key_state,
                ..
            } => {
                state
                    .input
                    .keys
                    .lock()
                    .unwrap()
                    .push((key, u32::from(key_state)));
            }
            wl_keyboard::Event::Enter { serial, .. } => {
                *state.serial.lock().unwrap() = Some(serial);
            }
            _ => {}
        }
    }
}

impl Dispatch<wl_data_device::WlDataDevice, ()> for ClientState {
    fn event_created_child(
        opcode: u16,
        qh: &QueueHandle<Self>,
    ) -> Arc<dyn wayland_client::backend::ObjectData> {
        if opcode == wl_data_device::EVT_DATA_OFFER_OPCODE {
            qh.make_data::<wl_data_offer::WlDataOffer, ()>(())
        } else {
            panic!("unexpected wl_data_device child opcode {opcode}")
        }
    }

    fn event(
        state: &mut Self,
        _proxy: &wl_data_device::WlDataDevice,
        event: <wl_data_device::WlDataDevice as wayland_client::Proxy>::Event,
        _data: &(),
        _conn: &Connection,
        _qh: &QueueHandle<Self>,
    ) {
        if let wl_data_device::Event::DataOffer { id } = event {
            state.data_offer = Some(id);
            state.data_mimes.clear();
        }
    }
}

impl Dispatch<wl_data_offer::WlDataOffer, ()> for ClientState {
    fn event(
        state: &mut Self,
        _proxy: &wl_data_offer::WlDataOffer,
        event: <wl_data_offer::WlDataOffer as wayland_client::Proxy>::Event,
        _data: &(),
        _conn: &Connection,
        _qh: &QueueHandle<Self>,
    ) {
        if let wl_data_offer::Event::Offer { mime_type } = event {
            state.data_mimes.push(mime_type);
        }
    }
}

impl Dispatch<wl_data_source::WlDataSource, ()> for ClientState {
    fn event(
        state: &mut Self,
        _proxy: &wl_data_source::WlDataSource,
        event: <wl_data_source::WlDataSource as wayland_client::Proxy>::Event,
        _data: &(),
        _conn: &Connection,
        _qh: &QueueHandle<Self>,
    ) {
        if let wl_data_source::Event::Send { fd, .. } = event {
            use std::io::Write;
            let mut file = std::fs::File::from(fd);
            file.write_all(b"from-client").unwrap();
            state
                .input
                .clipboard_out_written
                .store(true, Ordering::Release);
        }
    }
}

impl Dispatch<wl_data_device_manager::WlDataDeviceManager, ()> for ClientState {
    fn event(
        _state: &mut Self,
        _proxy: &wl_data_device_manager::WlDataDeviceManager,
        _event: <wl_data_device_manager::WlDataDeviceManager as wayland_client::Proxy>::Event,
        _data: &(),
        _conn: &Connection,
        _qh: &QueueHandle<Self>,
    ) {
    }
}

impl Dispatch<wl_pointer::WlPointer, ()> for ClientState {
    fn event(
        state: &mut Self,
        _proxy: &wl_pointer::WlPointer,
        event: <wl_pointer::WlPointer as wayland_client::Proxy>::Event,
        _data: &(),
        _conn: &Connection,
        _qh: &QueueHandle<Self>,
    ) {
        if let wl_pointer::Event::Motion {
            surface_x,
            surface_y,
            ..
        } = event
        {
            state
                .input
                .motions
                .lock()
                .unwrap()
                .push((surface_x, surface_y));
        }
    }
}

impl Dispatch<wl_registry::WlRegistry, GlobalListContents> for ClientState {
    fn event(
        _state: &mut Self,
        _proxy: &wl_registry::WlRegistry,
        _event: <wl_registry::WlRegistry as wayland_client::Proxy>::Event,
        _data: &GlobalListContents,
        _conn: &Connection,
        _qh: &QueueHandle<Self>,
    ) {
    }
}

impl Dispatch<xdg_wm_base::XdgWmBase, ()> for ClientState {
    fn event(
        _state: &mut Self,
        proxy: &xdg_wm_base::XdgWmBase,
        event: <xdg_wm_base::XdgWmBase as wayland_client::Proxy>::Event,
        _data: &(),
        _conn: &Connection,
        _qh: &QueueHandle<Self>,
    ) {
        if let xdg_wm_base::Event::Ping { serial } = event {
            proxy.pong(serial);
        }
    }
}

impl Dispatch<xdg_surface::XdgSurface, ()> for ClientState {
    fn event(
        state: &mut Self,
        proxy: &xdg_surface::XdgSurface,
        event: <xdg_surface::XdgSurface as wayland_client::Proxy>::Event,
        _data: &(),
        _conn: &Connection,
        _qh: &QueueHandle<Self>,
    ) {
        if let xdg_surface::Event::Configure { serial } = event {
            proxy.ack_configure(serial);
            state.configured.store(true, Ordering::Release);
        }
    }
}

impl Dispatch<xdg_surface::XdgSurface, PopupXdg> for ClientState {
    fn event(
        state: &mut Self,
        proxy: &xdg_surface::XdgSurface,
        event: <xdg_surface::XdgSurface as wayland_client::Proxy>::Event,
        _data: &PopupXdg,
        _conn: &Connection,
        _qh: &QueueHandle<Self>,
    ) {
        if let xdg_surface::Event::Configure { serial } = event {
            proxy.ack_configure(serial);
            state.popup_configured = true;
        }
    }
}

impl Dispatch<xdg_popup::XdgPopup, ()> for ClientState {
    fn event(
        _state: &mut Self,
        _proxy: &xdg_popup::XdgPopup,
        _event: <xdg_popup::XdgPopup as wayland_client::Proxy>::Event,
        _data: &(),
        _conn: &Connection,
        _qh: &QueueHandle<Self>,
    ) {
    }
}

impl Dispatch<xdg_positioner::XdgPositioner, ()> for ClientState {
    fn event(
        _state: &mut Self,
        _proxy: &xdg_positioner::XdgPositioner,
        _event: <xdg_positioner::XdgPositioner as wayland_client::Proxy>::Event,
        _data: &(),
        _conn: &Connection,
        _qh: &QueueHandle<Self>,
    ) {
    }
}

impl Dispatch<xdg_toplevel::XdgToplevel, ()> for ClientState {
    fn event(
        state: &mut Self,
        _proxy: &xdg_toplevel::XdgToplevel,
        event: <xdg_toplevel::XdgToplevel as wayland_client::Proxy>::Event,
        _data: &(),
        _conn: &Connection,
        _qh: &QueueHandle<Self>,
    ) {
        if let xdg_toplevel::Event::Configure { width, height, .. } = event {
            if width > 0 && height > 0 {
                *state.configured_size.lock().unwrap() = Some((width, height));
            }
        }
    }
}

fn solid_buffer(
    shm: &wl_shm::WlShm,
    qh: &QueueHandle<ClientState>,
    width: i32,
    height: i32,
    rgba: [u8; 4],
) -> wl_buffer::WlBuffer {
    use std::io::Write;
    let stride = width * 4;
    let size = (stride * height) as usize;
    let mut file = tempfile::tempfile().unwrap();
    let mut pixels = Vec::with_capacity(size);
    for _ in 0..(width * height) {
        pixels.extend_from_slice(&[rgba[2], rgba[1], rgba[0], rgba[3]]); // B,G,R,A
    }
    file.write_all(&pixels).unwrap();
    file.flush().unwrap();
    let pool = shm.create_pool(file.as_fd(), size as i32, qh, ());
    pool.create_buffer(0, width, height, stride, wl_shm::Format::Argb8888, qh, ())
}

fn spawn_client(
    socket: PathBuf,
    stop: Arc<AtomicBool>,
    mapped: mpsc::Sender<()>,
    input_ready: mpsc::Sender<InputRecord>,
) {
    std::thread::spawn(move || {
        let stream = UnixStream::connect(&socket).expect("connect to compositor");
        let connection = Connection::from_socket(stream).expect("wayland connection");
        let (globals, mut queue) = registry_queue_init::<ClientState>(&connection).unwrap();
        let qh = queue.handle();

        let compositor = globals
            .bind::<wl_compositor::WlCompositor, _, _>(&qh, 1..=6, ())
            .unwrap();
        let shm = globals.bind::<wl_shm::WlShm, _, _>(&qh, 1..=1, ()).unwrap();
        let wm_base = globals
            .bind::<xdg_wm_base::XdgWmBase, _, _>(&qh, 1..=6, ())
            .unwrap();

        let configured = Arc::new(AtomicBool::new(false));
        let configured_size = Arc::new(Mutex::new(None));
        let mut state = ClientState {
            configured: configured.clone(),
            configured_size: configured_size.clone(),
            input: InputRecord::default(),
            serial: Arc::new(Mutex::new(None)),
            data_offer: None,
            data_mimes: Vec::new(),
            data_source: None,
            popup_configured: false,
        };

        let surface = compositor.create_surface(&qh, ());
        let xdg_surface = wm_base.get_xdg_surface(&surface, &qh, ());
        let _toplevel = xdg_surface.get_toplevel(&qh, ());
        surface.commit();

        let deadline = Instant::now() + Duration::from_secs(10);
        while !configured.load(Ordering::Acquire) {
            assert!(Instant::now() < deadline, "no xdg configure received");
            queue
                .blocking_dispatch(&mut state)
                .expect("dispatch configure");
        }
        let (width, height) = configured_size
            .lock()
            .unwrap()
            .expect("configure carried a size");

        let buffer = solid_buffer(&shm, &qh, width, height, [255, 0, 0, 255]);
        surface.attach(Some(&buffer), 0, 0);
        surface.commit();
        queue.roundtrip(&mut state).expect("roundtrip after attach");

        // A small popup attached to the toplevel, positioned near its
        // top-left corner so it does not cover the centre pixel.
        let positioner = wm_base.create_positioner(&qh, ());
        positioner.set_size(64, 48);
        positioner.set_anchor_rect(20, 20, 10, 10);
        positioner.set_anchor(xdg_positioner::Anchor::BottomLeft);
        positioner.set_gravity(xdg_positioner::Gravity::BottomRight);
        let popup_surface = compositor.create_surface(&qh, ());
        let popup_xdg = wm_base.get_xdg_surface(&popup_surface, &qh, PopupXdg);
        let _popup = popup_xdg.get_popup(Some(&xdg_surface), &positioner, &qh, ());
        popup_surface.commit();
        while !state.popup_configured {
            queue
                .blocking_dispatch(&mut state)
                .expect("popup configure");
        }
        let popup_buffer = solid_buffer(&shm, &qh, 64, 48, [0, 0, 255, 255]);
        popup_surface.attach(Some(&popup_buffer), 0, 0);
        popup_surface.commit();
        queue.roundtrip(&mut state).expect("roundtrip after popup");

        // Bind a seat so the compositor's input path is exercised too.
        let seat = globals
            .bind::<wl_seat::WlSeat, _, _>(&qh, 1..=8, ())
            .unwrap();
        queue
            .roundtrip(&mut state)
            .expect("roundtrip after seat bind");
        let _keyboard = seat.get_keyboard(&qh, ());
        let _pointer = seat.get_pointer(&qh, ());
        let data_device_manager = globals
            .bind::<wl_data_device_manager::WlDataDeviceManager, _, _>(&qh, 1..=3, ())
            .unwrap();
        let data_device = data_device_manager.get_data_device(&seat, &qh, ());
        let data_source = data_device_manager.create_data_source(&qh, ());
        data_source.offer("text/plain;charset=utf-8".into());
        state.data_source = Some(data_source);
        queue.roundtrip(&mut state).expect("roundtrip after seat");

        // Advertise our selection once the keyboard told us a serial.
        let serial = loop {
            if let Some(serial) = *state.serial.lock().unwrap() {
                break serial;
            }
            queue
                .blocking_dispatch(&mut state)
                .expect("wait for keyboard enter");
        };
        data_device.set_selection(state.data_source.as_ref(), serial);
        queue
            .roundtrip(&mut state)
            .expect("roundtrip after selection");
        state.input.selection_set.store(true, Ordering::Release);

        mapped.send(()).unwrap();
        input_ready.send(state.input.clone()).unwrap();

        while !stop.load(Ordering::Acquire) {
            queue.blocking_dispatch(&mut state).ok();
            if let Some(offer) = state.data_offer.take() {
                if let Some(mime) = state
                    .data_mimes
                    .iter()
                    .find(|mime| mime.starts_with("text/plain"))
                    .cloned()
                {
                    let (mut reader, writer) = std::io::pipe().unwrap();
                    offer.receive(mime, writer.as_fd());
                    drop(writer);
                    queue
                        .roundtrip(&mut state)
                        .expect("roundtrip after receive");
                    let mut text = String::new();
                    use std::io::Read;
                    reader.read_to_string(&mut text).ok();
                    *state.input.clipboard_in.lock().unwrap() = text;
                }
            }
        }
    });
}

#[test]
fn client_roundtrip_compositing_input_and_clipboard() {
    let base = std::env::temp_dir().join(format!("termux-wayland-e2e-{}", std::process::id()));
    let _ = std::fs::remove_dir_all(&base);
    std::fs::create_dir_all(&base).unwrap();

    let callbacks = Arc::new(Callbacks::default());
    let (ready_tx, ready_rx) = mpsc::channel();
    *callbacks.ready_tx.lock().unwrap() = Some(ready_tx);

    let config = CompositorConfig {
        runtime_dir: base.clone(),
        socket_name: "wayland-0".into(),
        output_name: "test-output".into(),
        scale: 1.0,
        touch_mode: TouchMode::Direct,
        keyboard_layout: "us".into(),
        keyboard_model: "pc105".into(),
    };
    let engine = Engine::spawn(config, callbacks.clone()).expect("engine starts");
    let socket = ready_rx
        .recv_timeout(Duration::from_secs(10))
        .expect("socket ready callback");
    let socket = PathBuf::from(socket);

    let last = Arc::new(Mutex::new(None));
    let presented = Arc::new(AtomicBool::new(false));
    engine
        .sender()
        .send(Command::AttachOutput {
            target: Box::new(RecordingTarget {
                last: last.clone(),
                presented: presented.clone(),
            }),
            size: (640, 480).into(),
            scale: 1.0,
        })
        .unwrap();

    let stop = Arc::new(AtomicBool::new(false));
    let (mapped_tx, mapped_rx) = mpsc::channel();
    let (input_tx, input_rx) = mpsc::channel();
    spawn_client(socket, stop.clone(), mapped_tx, input_tx);
    mapped_rx
        .recv_timeout(Duration::from_secs(10))
        .expect("client mapped");

    let deadline = Instant::now() + Duration::from_secs(10);
    let pixel = loop {
        if let Some(frame) = last.lock().unwrap().clone() {
            let centre = frame.pixel(320, 240);
            let has_blue = frame
                .pixels
                .chunks_exact(4)
                .any(|p| p[0] < 40 && p[1] < 40 && p[2] > 200 && p[3] == 255);
            if let Some(pixel) = centre {
                if pixel != [0, 0, 0, 0] && has_blue {
                    break pixel;
                }
            }
        }
        assert!(
            Instant::now() < deadline,
            "no frame presented: {:?}",
            callbacks.status.lock().unwrap()
        );
        std::thread::sleep(Duration::from_millis(20));
    };
    assert_eq!(pixel, [255, 0, 0, 255], "toplevel red pixel at centre");
    // The blue popup is composited above the toplevel somewhere in the frame.
    assert!(presented.load(Ordering::Acquire));

    // Input forwarding: pointer motion and a key press reach the client.
    let input = input_rx
        .recv_timeout(Duration::from_secs(10))
        .expect("client input record");
    assert!(input.selection_set.load(Ordering::Acquire));
    engine
        .sender()
        .send(Command::Input(InputEvent::PointerMotion {
            x: 100.0,
            y: 120.0,
        }))
        .unwrap();
    // The first motion only enters the surface; a second one is a motion event.
    engine
        .sender()
        .send(Command::Input(InputEvent::PointerMotion {
            x: 110.0,
            y: 130.0,
        }))
        .unwrap();
    engine
        .sender()
        .send(Command::Input(InputEvent::Key {
            android_keycode: 29, // A
            pressed: true,
        }))
        .unwrap();

    let deadline = Instant::now() + Duration::from_secs(10);
    loop {
        let motion = input.motions.lock().unwrap().last().copied();
        let key = input.keys.lock().unwrap().first().copied();
        if let (Some(motion), Some(key)) = (motion, key) {
            assert_eq!(motion, (110.0, 130.0));
            // wl_keyboard carries the evdev keycode minus 8 (KEY_A = 30).
            assert_eq!(key.0, 22, "wl_keyboard KEY_A");
            break;
        }
        assert!(
            Instant::now() < deadline,
            "no input events: motion={motion:?} key={key:?}"
        );
        std::thread::sleep(Duration::from_millis(20));
    }

    // Clipboard: client selection reaches the host callback.
    let deadline = Instant::now() + Duration::from_secs(10);
    while callbacks.clipboard.lock().unwrap().is_empty() {
        assert!(
            Instant::now() < deadline,
            "host never received the client clipboard"
        );
        std::thread::sleep(Duration::from_millis(20));
    }
    assert_eq!(callbacks.clipboard.lock().unwrap()[0], "from-client");
    assert!(input.clipboard_out_written.load(Ordering::Acquire));

    // Clipboard: host selection is readable by the client.
    engine
        .sender()
        .send(Command::SetClipboard("from-server".into()))
        .unwrap();
    let deadline = Instant::now() + Duration::from_secs(10);
    loop {
        if input.clipboard_in.lock().unwrap().as_str() == "from-server" {
            break;
        }
        assert!(
            Instant::now() < deadline,
            "client never received the host clipboard: {:?}",
            input.clipboard_in.lock().unwrap()
        );
        std::thread::sleep(Duration::from_millis(20));
    }

    stop.store(true, Ordering::Release);
    engine.shutdown();
    let _ = std::fs::remove_dir_all(&base);
}
