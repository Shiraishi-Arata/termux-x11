//! The complete JNI surface of the compositor.
//!
//! Every entry point catches panics, logs failures through `android_logger`,
//! and reports errors to Java as `RuntimeException`s instead of unwinding
//! across the FFI boundary.
//!
//! Handles are opaque positive integers looked up in a registry; Java never
//! sees or owns a native pointer.

use std::collections::HashMap;
use std::ffi::c_void;
use std::panic::{self, AssertUnwindSafe};
use std::sync::atomic::{AtomicI64, Ordering};
use std::sync::{Mutex, Once, OnceLock};

use jni::JNIEnv;
use jni::JavaVM;
use jni::objects::{GlobalRef, JObject, JString, JValue};
use jni::sys::{
    JNI_FALSE, JNI_TRUE, JNI_VERSION_1_6, jboolean, jdouble, jfloat, jint, jlong, jstring,
};
use log::{error, info};
use ndk::native_window::NativeWindow;

use crate::VERSION;
use crate::android_target::AndroidOutputTarget;
use crate::config::{CompositorConfig, TouchMode};
use crate::engine::{Command, Engine};
use crate::gles_target::GlesTarget;
use crate::host::HostCallbacks;
use crate::runtime::DEFAULT_SOCKET_NAME;
use crate::state::{InputEvent, TouchPhase};

const LOG_TAG: &str = "TermuxWayland";

// Input kinds shared with NativeCompositor.kt.
const INPUT_MOTION: jint = 0;
const INPUT_BUTTON: jint = 1;
const INPUT_AXIS: jint = 2;
const INPUT_KEY: jint = 3;
const INPUT_TOUCH: jint = 4;
const INPUT_TEXT: jint = 5;
const INPUT_TOGGLE_TOUCH: jint = 6;

static NEXT_HANDLE: AtomicI64 = AtomicI64::new(1);
static LOGGER_INIT: Once = Once::new();

fn registry() -> &'static Mutex<HashMap<i64, Engine>> {
    static REGISTRY: OnceLock<Mutex<HashMap<i64, Engine>>> = OnceLock::new();
    REGISTRY.get_or_init(|| Mutex::new(HashMap::new()))
}

fn init_logging() {
    LOGGER_INIT.call_once(|| {
        android_logger::init_once(
            android_logger::Config::default()
                .with_max_level(log::LevelFilter::Debug)
                .with_tag(LOG_TAG),
        );
    });
}

fn lock_registry() -> std::sync::MutexGuard<'static, HashMap<i64, Engine>> {
    // A panic in another JNI call must not make the registry unusable.
    registry()
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner())
}

fn throw_runtime_exception(env: &mut JNIEnv<'_>, message: &str) {
    if let Err(error) = env.throw_new("java/lang/RuntimeException", message) {
        error!("could not throw RuntimeException({message:?}): {error}");
    }
}

fn sender_for(handle: i64) -> Option<calloop::channel::Sender<Command>> {
    lock_registry().get(&handle).map(Engine::sender)
}

/// Host callbacks that invoke methods on the loader's Java object.
struct JniCallbacks {
    vm: JavaVM,
    callback: GlobalRef,
}

impl JniCallbacks {
    fn call(&self, name: &str, signature: &str, args: &[JValue<'_, '_>]) {
        let mut env = match self.vm.attach_current_thread() {
            Ok(env) => env,
            Err(error) => {
                error!("could not attach JNI thread for {name}: {error}");
                return;
            }
        };
        if let Err(error) = env.call_method(self.callback.as_obj(), name, signature, args) {
            error!("callback {name} failed: {error}");
        }
        if env.exception_check().unwrap_or(false) {
            let _ = env.exception_describe();
            let _ = env.exception_clear();
        }
    }

    fn string_call(&self, name: &str, text: &str) {
        // The local JString reference is only valid in the JNIEnv that created
        // it, so the attach, string creation and call happen together.
        let Ok(mut env) = self.vm.attach_current_thread() else {
            return;
        };
        let Ok(value) = env.new_string(text) else {
            return;
        };
        if let Err(error) = env.call_method(
            self.callback.as_obj(),
            name,
            "(Ljava/lang/String;)V",
            &[JValue::Object(&value)],
        ) {
            error!("callback {name} failed: {error}");
        }
        if env.exception_check().unwrap_or(false) {
            let _ = env.exception_describe();
            let _ = env.exception_clear();
        }
    }
}

impl HostCallbacks for JniCallbacks {
    fn wayland_ready(&self, path: &str) {
        info!("Wayland socket ready at {path}");
        self.string_call("onWaylandReady", path);
    }

    fn clipboard_changed(&self, text: &str) {
        self.string_call("onClipboardChanged", text);
    }

    fn text_input_active(&self, active: bool) {
        self.call(
            "onTextInputActive",
            "(Z)V",
            &[JValue::Bool(if active { 1 } else { 0 })],
        );
    }

    fn status(&self, message: &str) {
        info!("{message}");
        self.string_call("onStatus", message);
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn JNI_OnLoad(_vm: JavaVM, _reserved: *mut c_void) -> jint {
    let result = panic::catch_unwind(|| {
        init_logging();
        info!("libtermux_wayland {VERSION} loaded");
    });
    if result.is_err() {
        error!("panic while initializing libtermux_wayland");
    }
    JNI_VERSION_1_6
}

fn version_impl(env: &mut JNIEnv<'_>) -> jni::errors::Result<jstring> {
    let text = format!("termux-wayland {VERSION} (M6)");
    Ok(env.new_string(text)?.into_raw())
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_termux_compositor_wayland_NativeCompositor_nativeVersion(
    mut env: JNIEnv<'_>,
    _class: JObject<'_>,
) -> jstring {
    match panic::catch_unwind(AssertUnwindSafe(|| version_impl(&mut env))) {
        Ok(Ok(value)) => value,
        Ok(Err(error)) => {
            error!("nativeVersion failed: {error}");
            throw_runtime_exception(&mut env, &format!("nativeVersion failed: {error}"));
            std::ptr::null_mut()
        }
        Err(_) => {
            error!("panic in nativeVersion");
            throw_runtime_exception(&mut env, "panic in nativeVersion");
            std::ptr::null_mut()
        }
    }
}

fn java_string(env: &mut JNIEnv<'_>, value: &JString<'_>) -> String {
    env.get_string(value)
        .map(|text| text.to_string_lossy().into_owned())
        .unwrap_or_default()
}

#[allow(clippy::too_many_arguments)]
fn create_impl(
    env: &mut JNIEnv<'_>,
    callback: JObject<'_>,
    runtime_dir: JString<'_>,
    socket_name: JString<'_>,
    output_name: JString<'_>,
    scale: jdouble,
    touch_mode: JString<'_>,
    keyboard_layout: JString<'_>,
    keyboard_model: JString<'_>,
) -> Result<jlong, String> {
    init_logging();
    let runtime_dir = java_string(env, &runtime_dir);
    if runtime_dir.is_empty() {
        return Err("runtime directory is required".into());
    }
    let socket_name = java_string(env, &socket_name);
    let socket_name = if socket_name.is_empty() {
        DEFAULT_SOCKET_NAME.to_string()
    } else {
        socket_name
    };
    let output_name = java_string(env, &output_name);
    let touch_mode = TouchMode::parse(&java_string(env, &touch_mode))
        .ok_or_else(|| "touch mode must be 'direct' or 'pointer'".to_string())?;
    let keyboard_layout = java_string(env, &keyboard_layout);
    let keyboard_model = java_string(env, &keyboard_model);

    let config = CompositorConfig {
        runtime_dir: runtime_dir.into(),
        socket_name,
        output_name: if output_name.is_empty() {
            "android".into()
        } else {
            output_name
        },
        scale,
        touch_mode,
        keyboard_layout: if keyboard_layout.is_empty() {
            "us".into()
        } else {
            keyboard_layout
        },
        keyboard_model: if keyboard_model.is_empty() {
            "pc105".into()
        } else {
            keyboard_model
        },
    };

    let vm = env.get_java_vm().map_err(|error| error.to_string())?;
    let callback = env
        .new_global_ref(callback)
        .map_err(|error| error.to_string())?;
    let callbacks = std::sync::Arc::new(JniCallbacks { vm, callback });

    let engine = Engine::spawn(config, callbacks)?;
    let handle = NEXT_HANDLE.fetch_add(1, Ordering::Relaxed);
    lock_registry().insert(handle, engine);
    info!("compositor engine created (handle {handle})");
    Ok(handle)
}

#[unsafe(no_mangle)]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_termux_compositor_wayland_NativeCompositor_nativeCreate(
    mut env: JNIEnv<'_>,
    _class: JObject<'_>,
    callback: JObject<'_>,
    runtime_dir: JString<'_>,
    socket_name: JString<'_>,
    output_name: JString<'_>,
    scale: jdouble,
    touch_mode: JString<'_>,
    keyboard_layout: JString<'_>,
    keyboard_model: JString<'_>,
) -> jlong {
    let result = panic::catch_unwind(AssertUnwindSafe(|| {
        create_impl(
            &mut env,
            callback,
            runtime_dir,
            socket_name,
            output_name,
            scale,
            touch_mode,
            keyboard_layout,
            keyboard_model,
        )
    }));
    match result {
        Ok(Ok(handle)) => handle,
        Ok(Err(message)) => {
            error!("nativeCreate failed: {message}");
            throw_runtime_exception(&mut env, &message);
            0
        }
        Err(_) => {
            error!("panic in nativeCreate");
            throw_runtime_exception(&mut env, "panic in nativeCreate");
            0
        }
    }
}

fn attach_impl(
    env: &mut JNIEnv<'_>,
    handle: jlong,
    surface: JObject<'_>,
    width: jint,
    height: jint,
    scale: jdouble,
    gles: jboolean,
) -> Result<(), String> {
    let width = u32::try_from(width)
        .ok()
        .filter(|&value| value > 0)
        .ok_or_else(|| format!("invalid surface width {width}"))?;
    let height = u32::try_from(height)
        .ok()
        .filter(|&value| value > 0)
        .ok_or_else(|| format!("invalid surface height {height}"))?;
    let scale = CompositorConfig::normalize_scale(scale);
    if surface.is_null() {
        return Err("surface is null".into());
    }

    // SAFETY: `env` is the valid JNIEnv of this call and `surface` is a
    // non-null local reference to android.view.Surface. The returned
    // NativeWindow owns an acquired ANativeWindow reference and is moved to
    // the compositor thread, which releases it exactly once.
    let window = unsafe { NativeWindow::from_surface(env.get_raw(), surface.as_raw()) }
        .ok_or_else(|| "ANativeWindow_fromSurface returned null".to_string())?;

    let size = smithay::utils::Size::<i32, smithay::utils::Logical>::from((
        (width as f64 / scale).round() as i32,
        (height as f64 / scale).round() as i32,
    ));
    let target: Box<dyn crate::target::OutputTarget> = if gles != JNI_FALSE {
        Box::new(GlesTarget::new(window))
    } else {
        Box::new(AndroidOutputTarget::new(window))
    };
    let sender = sender_for(handle).ok_or_else(|| format!("unknown compositor handle {handle}"))?;
    sender
        .send(Command::AttachOutput {
            target,
            size,
            scale,
        })
        .map_err(|_| "compositor worker is no longer running".to_string())
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_termux_compositor_wayland_NativeCompositor_nativeAttachOutput(
    mut env: JNIEnv<'_>,
    _class: JObject<'_>,
    handle: jlong,
    surface: JObject<'_>,
    width: jint,
    height: jint,
    scale: jdouble,
    gles: jboolean,
) -> jboolean {
    let result = panic::catch_unwind(AssertUnwindSafe(|| {
        attach_impl(&mut env, handle, surface, width, height, scale, gles)
    }));
    match result {
        Ok(Ok(())) => JNI_TRUE,
        Ok(Err(message)) => {
            error!("nativeAttachOutput failed: {message}");
            throw_runtime_exception(&mut env, &message);
            JNI_FALSE
        }
        Err(_) => {
            error!("panic in nativeAttachOutput");
            throw_runtime_exception(&mut env, "panic in nativeAttachOutput");
            JNI_FALSE
        }
    }
}

macro_rules! dispatch_command {
    ($env:ident, $handle:expr, $command:expr) => {{
        let result = panic::catch_unwind(AssertUnwindSafe(|| -> Result<(), String> {
            let sender = sender_for($handle)
                .ok_or_else(|| format!("unknown compositor handle {}", $handle))?;
            sender
                .send($command)
                .map_err(|_| "compositor worker is no longer running".to_string())
        }));
        match result {
            Ok(Ok(())) => JNI_TRUE,
            Ok(Err(message)) => {
                error!("native command failed: {message}");
                throw_runtime_exception(&mut $env, &message);
                JNI_FALSE
            }
            Err(_) => {
                error!("panic in native command");
                throw_runtime_exception(&mut $env, "panic in native command");
                JNI_FALSE
            }
        }
    }};
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_termux_compositor_wayland_NativeCompositor_nativeDetachOutput(
    mut env: JNIEnv<'_>,
    _class: JObject<'_>,
    handle: jlong,
) -> jboolean {
    dispatch_command!(env, handle, Command::DetachOutput)
}

#[unsafe(no_mangle)]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_termux_compositor_wayland_NativeCompositor_nativeInput(
    mut env: JNIEnv<'_>,
    _class: JObject<'_>,
    handle: jlong,
    kind: jint,
    x: jfloat,
    y: jfloat,
    a: jint,
    b: jint,
    pressed: jboolean,
    text: JString<'_>,
) -> jboolean {
    let text = if text.is_null() {
        String::new()
    } else {
        java_string(&mut env, &text)
    };
    let event = match kind {
        INPUT_MOTION => InputEvent::PointerMotion {
            x: x as f64,
            y: y as f64,
        },
        INPUT_BUTTON => InputEvent::PointerButton {
            button: a as u32,
            pressed: pressed != JNI_FALSE,
        },
        INPUT_AXIS => InputEvent::PointerAxis {
            horizontal: x as f64,
            vertical: y as f64,
            finger: pressed != JNI_FALSE,
        },
        INPUT_KEY => InputEvent::Key {
            android_keycode: a,
            pressed: pressed != JNI_FALSE,
        },
        INPUT_TOUCH => InputEvent::Touch {
            slot: a,
            x: x as f64,
            y: y as f64,
            phase: match b {
                0 => TouchPhase::Down,
                1 => TouchPhase::Motion,
                2 => TouchPhase::Up,
                _ => TouchPhase::Cancel,
            },
        },
        INPUT_TEXT => InputEvent::Text { text },
        INPUT_TOGGLE_TOUCH => InputEvent::ToggleTouchMode,
        other => {
            throw_runtime_exception(&mut env, &format!("unknown input kind {other}"));
            return JNI_FALSE;
        }
    };
    dispatch_command!(env, handle, Command::Input(event))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_termux_compositor_wayland_NativeCompositor_nativeSetClipboard(
    mut env: JNIEnv<'_>,
    _class: JObject<'_>,
    handle: jlong,
    text: JString<'_>,
) -> jboolean {
    let text = java_string(&mut env, &text);
    dispatch_command!(env, handle, Command::SetClipboard(text))
}

fn destroy_impl(handle: jlong) -> bool {
    if handle <= 0 {
        return false;
    }
    let engine = lock_registry().remove(&handle);
    match engine {
        Some(engine) => {
            drop(engine);
            info!("compositor engine destroyed (handle {handle})");
            true
        }
        None => false,
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_termux_compositor_wayland_NativeCompositor_nativeDestroy(
    mut env: JNIEnv<'_>,
    _class: JObject<'_>,
    handle: jlong,
) {
    match panic::catch_unwind(|| destroy_impl(handle)) {
        Ok(true) => {}
        Ok(false) => info!("nativeDestroy ignored for unknown handle {handle}"),
        Err(_) => {
            error!("panic in nativeDestroy");
            throw_runtime_exception(&mut env, "panic in nativeDestroy");
        }
    }
}
