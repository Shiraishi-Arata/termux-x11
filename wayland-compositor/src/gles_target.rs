//! Optional EGL/GLES output target (Android only).
//!
//! The software compositor still produces the RGBA frame; this target uploads
//! it as a texture and presents it through an EGL window surface with a
//! full-screen textured quad. That exercises the real GPU presentation path
//! (`eglSwapBuffers`, driver-owned buffers) instead of `ANativeWindow_lock`.
//!
//! EGL and GLES state is created lazily on the compositor worker thread: an
//! EGL context is thread-bound, so it must never be created on the Binder
//! thread that hands the Surface over.
//!
//! Per-surface GPU composition and dmabuf import are *not* implemented here;
//! see docs/DECISIONS.md (ADR-007) for what remains.

use std::ffi::{CString, c_char, c_void};

use ndk::native_window::NativeWindow;

use crate::render::frame::Frame;
use crate::target::OutputTarget;

type EGLDisplay = *mut c_void;
type EGLConfig = *mut c_void;
type EGLSurface = *mut c_void;
type EGLContext = *mut c_void;
type EGLint = i32;
type EGLBoolean = u32;
type GLuint = u32;
type GLint = i32;
type GLenum = u32;
type GLsizei = i32;
type GLchar = c_char;
type GLboolean = u8;

const EGL_TRUE: EGLBoolean = 1;
const EGL_DEFAULT_DISPLAY: *mut c_void = std::ptr::null_mut();
const EGL_NO_CONTEXT: EGLContext = std::ptr::null_mut();
const EGL_NO_SURFACE: EGLSurface = std::ptr::null_mut();

const EGL_SURFACE_TYPE: EGLint = 0x3033;
const EGL_WINDOW_BIT: EGLint = 0x0004;
const EGL_RENDERABLE_TYPE: EGLint = 0x3040;
const EGL_OPENGL_ES2_BIT: EGLint = 0x0004;
const EGL_RED_SIZE: EGLint = 0x3024;
const EGL_GREEN_SIZE: EGLint = 0x3023;
const EGL_BLUE_SIZE: EGLint = 0x3022;
const EGL_ALPHA_SIZE: EGLint = 0x3021;
const EGL_NONE: EGLint = 0x3038;
const EGL_CONTEXT_CLIENT_VERSION: EGLint = 0x3098;
const EGL_WIDTH: EGLint = 0x3057;
const EGL_HEIGHT: EGLint = 0x3056;

const GL_TEXTURE_2D: GLenum = 0x0DE1;
const GL_RGBA: GLenum = 0x1908;
const GL_UNSIGNED_BYTE: GLenum = 0x1401;
const GL_TEXTURE_MIN_FILTER: GLenum = 0x2801;
const GL_TEXTURE_MAG_FILTER: GLenum = 0x2800;
const GL_TEXTURE_WRAP_S: GLenum = 0x2802;
const GL_TEXTURE_WRAP_T: GLenum = 0x2803;
const GL_LINEAR: GLint = 0x2601;
const GL_CLAMP_TO_EDGE: GLint = 0x812F;
const GL_COLOR_BUFFER_BIT: GLenum = 0x4000;
const GL_ARRAY_BUFFER: GLenum = 0x8892;
const GL_STATIC_DRAW: GLenum = 0x88E4;
const GL_FLOAT: GLenum = 0x1406;
const GL_VERTEX_SHADER: GLenum = 0x8B31;
const GL_FRAGMENT_SHADER: GLenum = 0x8B30;
const GL_COMPILE_STATUS: GLenum = 0x8B81;
const GL_LINK_STATUS: GLenum = 0x8B82;
const GL_TEXTURE0: GLenum = 0x84C0;
const GL_TRIANGLE_STRIP: GLenum = 0x0005;
const GL_FALSE: GLboolean = 0;

#[link(name = "EGL")]
unsafe extern "C" {
    fn eglGetDisplay(native_display: *mut c_void) -> EGLDisplay;
    fn eglInitialize(display: EGLDisplay, major: *mut EGLint, minor: *mut EGLint) -> EGLBoolean;
    fn eglChooseConfig(
        display: EGLDisplay,
        attribs: *const EGLint,
        configs: *mut EGLConfig,
        config_size: EGLint,
        num_config: *mut EGLint,
    ) -> EGLBoolean;
    fn eglCreateWindowSurface(
        display: EGLDisplay,
        config: EGLConfig,
        window: *mut c_void,
        attribs: *const EGLint,
    ) -> EGLSurface;
    fn eglCreateContext(
        display: EGLDisplay,
        config: EGLConfig,
        share: EGLContext,
        attribs: *const EGLint,
    ) -> EGLContext;
    fn eglMakeCurrent(
        display: EGLDisplay,
        draw: EGLSurface,
        read: EGLSurface,
        context: EGLContext,
    ) -> EGLBoolean;
    fn eglSwapBuffers(display: EGLDisplay, surface: EGLSurface) -> EGLBoolean;
    fn eglQuerySurface(
        display: EGLDisplay,
        surface: EGLSurface,
        attribute: EGLint,
        value: *mut EGLint,
    ) -> EGLBoolean;
    fn eglDestroySurface(display: EGLDisplay, surface: EGLSurface) -> EGLBoolean;
    fn eglDestroyContext(display: EGLDisplay, context: EGLContext) -> EGLBoolean;
    fn eglTerminate(display: EGLDisplay) -> EGLBoolean;
    fn eglGetError() -> EGLint;
}

#[link(name = "GLESv2")]
unsafe extern "C" {
    fn glViewport(x: GLint, y: GLint, width: GLsizei, height: GLsizei);
    fn glClearColor(red: f32, green: f32, blue: f32, alpha: f32);
    fn glClear(mask: GLenum);
    fn glGenTextures(n: GLsizei, textures: *mut GLuint);
    fn glBindTexture(target: GLenum, texture: GLuint);
    fn glTexParameteri(target: GLenum, name: GLenum, value: GLint);
    fn glTexImage2D(
        target: GLenum,
        level: GLint,
        internal: GLint,
        width: GLsizei,
        height: GLsizei,
        border: GLint,
        format: GLenum,
        kind: GLenum,
        pixels: *const c_void,
    );
    fn glTexSubImage2D(
        target: GLenum,
        level: GLint,
        xoffset: GLint,
        yoffset: GLint,
        width: GLsizei,
        height: GLsizei,
        format: GLenum,
        kind: GLenum,
        pixels: *const c_void,
    );
    fn glActiveTexture(texture: GLenum);
    fn glCreateShader(kind: GLenum) -> GLuint;
    fn glShaderSource(
        shader: GLuint,
        count: GLsizei,
        source: *const *const GLchar,
        length: *const GLint,
    );
    fn glCompileShader(shader: GLuint);
    fn glGetShaderiv(shader: GLuint, pname: GLenum, params: *mut GLint);
    fn glGetShaderInfoLog(
        shader: GLuint,
        buf_size: GLsizei,
        length: *mut GLsizei,
        log: *mut GLchar,
    );
    fn glCreateProgram() -> GLuint;
    fn glAttachShader(program: GLuint, shader: GLuint);
    fn glLinkProgram(program: GLuint);
    fn glGetProgramiv(program: GLuint, pname: GLenum, params: *mut GLint);
    fn glGetProgramInfoLog(
        program: GLuint,
        buf_size: GLsizei,
        length: *mut GLsizei,
        log: *mut GLchar,
    );
    fn glDeleteShader(shader: GLuint);
    fn glUseProgram(program: GLuint);
    fn glGetAttribLocation(program: GLuint, name: *const GLchar) -> GLint;
    fn glGenBuffers(n: GLsizei, buffers: *mut GLuint);
    fn glBindBuffer(target: GLenum, buffer: GLuint);
    fn glBufferData(target: GLenum, size: isize, data: *const c_void, usage: GLenum);
    fn glEnableVertexAttribArray(index: GLuint);
    fn glVertexAttribPointer(
        index: GLuint,
        size: GLint,
        kind: GLenum,
        normalized: GLboolean,
        stride: GLsizei,
        pointer: *const c_void,
    );
    fn glDrawArrays(mode: GLenum, first: GLint, count: GLsizei);
    fn glDeleteTextures(n: GLsizei, textures: *const GLuint);
    fn glDeleteBuffers(n: GLsizei, buffers: *const GLuint);
    fn glDeleteProgram(program: GLuint);
}

const VERTEX_SHADER: &str = "\
attribute vec2 a_pos;
attribute vec2 a_uv;
varying vec2 v_uv;
void main() {
    gl_Position = vec4(a_pos, 0.0, 1.0);
    v_uv = a_uv;
}
";

const FRAGMENT_SHADER: &str = "\
precision mediump float;
varying vec2 v_uv;
uniform sampler2D u_tex;
void main() {
    gl_FragColor = texture2D(u_tex, v_uv);
}
";

/// EGL/GLES presentation target.
///
/// The EGL context is created on the first `present` call, which always runs
/// on the compositor worker thread.
pub struct GlesTarget {
    window: NativeWindow,
    state: Option<GlesState>,
    failed: bool,
}

// SAFETY: the only non-Send values are the raw EGL/GL handles inside
// `GlesState`. That state is created, used and destroyed exclusively on the
// engine worker thread; the target itself is moved there (with `state == None`)
// before any EGL call happens.
unsafe impl Send for GlesTarget {}

impl GlesTarget {
    pub fn new(window: NativeWindow) -> Self {
        Self {
            window,
            state: None,
            failed: false,
        }
    }
}

impl OutputTarget for GlesTarget {
    fn present(&mut self, frame: &Frame) -> Result<(), String> {
        if self.state.is_none() {
            if self.failed {
                return Ok(());
            }
            match GlesState::new(&self.window) {
                Ok(state) => self.state = Some(state),
                Err(error) => {
                    self.failed = true;
                    return Err(error);
                }
            }
        }
        if let Some(state) = self.state.as_mut() {
            state.present(frame)?;
        }
        Ok(())
    }
}

struct GlesState {
    display: EGLDisplay,
    surface: EGLSurface,
    context: EGLContext,
    program: GLuint,
    texture: GLuint,
    vbo: GLuint,
    texture_size: (GLsizei, GLsizei),
}

impl GlesState {
    fn new(window: &NativeWindow) -> Result<Self, String> {
        let mut state = Self {
            display: std::ptr::null_mut(),
            surface: EGL_NO_SURFACE,
            context: EGL_NO_CONTEXT,
            program: 0,
            texture: 0,
            vbo: 0,
            texture_size: (0, 0),
        };
        match state.init(window) {
            Ok(()) => Ok(state),
            Err(error) => {
                state.cleanup();
                Err(error)
            }
        }
    }

    fn init(&mut self, window: &NativeWindow) -> Result<(), String> {
        unsafe {
            self.display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
            if self.display.is_null() {
                return Err("eglGetDisplay failed".into());
            }
            let mut major = 0;
            let mut minor = 0;
            if eglInitialize(self.display, &mut major, &mut minor) != EGL_TRUE {
                return Err(format!(
                    "eglInitialize failed (EGL error {:#x})",
                    eglGetError()
                ));
            }
            let config_attribs = [
                EGL_SURFACE_TYPE,
                EGL_WINDOW_BIT,
                EGL_RENDERABLE_TYPE,
                EGL_OPENGL_ES2_BIT,
                EGL_RED_SIZE,
                8,
                EGL_GREEN_SIZE,
                8,
                EGL_BLUE_SIZE,
                8,
                EGL_ALPHA_SIZE,
                8,
                EGL_NONE,
            ];
            let mut config: EGLConfig = std::ptr::null_mut();
            let mut num_configs = 0;
            if eglChooseConfig(
                self.display,
                config_attribs.as_ptr(),
                &mut config,
                1,
                &mut num_configs,
            ) != EGL_TRUE
                || num_configs == 0
            {
                return Err("eglChooseConfig found no RGBA8888 ES2 config".into());
            }
            self.surface = eglCreateWindowSurface(
                self.display,
                config,
                window.ptr().as_ptr().cast(),
                std::ptr::null(),
            );
            if self.surface == EGL_NO_SURFACE {
                return Err(format!(
                    "eglCreateWindowSurface failed (EGL error {:#x})",
                    eglGetError()
                ));
            }
            let context_attribs = [EGL_CONTEXT_CLIENT_VERSION, 2, EGL_NONE];
            self.context = eglCreateContext(
                self.display,
                config,
                EGL_NO_CONTEXT,
                context_attribs.as_ptr(),
            );
            if self.context == EGL_NO_CONTEXT {
                return Err(format!(
                    "eglCreateContext failed (EGL error {:#x})",
                    eglGetError()
                ));
            }
            if eglMakeCurrent(self.display, self.surface, self.surface, self.context) != EGL_TRUE {
                return Err(format!(
                    "eglMakeCurrent failed (EGL error {:#x})",
                    eglGetError()
                ));
            }

            self.program = create_program(VERTEX_SHADER, FRAGMENT_SHADER)?;

            glGenTextures(1, &mut self.texture);
            glBindTexture(GL_TEXTURE_2D, self.texture);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);

            let vertices: [f32; 16] = [
                // x, y, u, v (texture v flipped: frame row 0 is the top)
                -1.0, -1.0, 0.0, 1.0, 1.0, -1.0, 1.0, 1.0, -1.0, 1.0, 0.0, 0.0, 1.0, 1.0, 1.0, 0.0,
            ];
            glGenBuffers(1, &mut self.vbo);
            glBindBuffer(GL_ARRAY_BUFFER, self.vbo);
            glBufferData(
                GL_ARRAY_BUFFER,
                std::mem::size_of_val(&vertices) as isize,
                vertices.as_ptr().cast(),
                GL_STATIC_DRAW,
            );
        }
        Ok(())
    }

    fn present(&mut self, frame: &Frame) -> Result<(), String> {
        unsafe {
            let mut surface_width: EGLint = 0;
            let mut surface_height: EGLint = 0;
            eglQuerySurface(self.display, self.surface, EGL_WIDTH, &mut surface_width);
            eglQuerySurface(self.display, self.surface, EGL_HEIGHT, &mut surface_height);
            glViewport(0, 0, surface_width.max(1), surface_height.max(1));
            glClearColor(0.0, 0.0, 0.0, 1.0);
            glClear(GL_COLOR_BUFFER_BIT);

            glActiveTexture(GL_TEXTURE0);
            glBindTexture(GL_TEXTURE_2D, self.texture);
            let (width, height) = (frame.width as GLsizei, frame.height as GLsizei);
            if self.texture_size != (width, height) {
                glTexImage2D(
                    GL_TEXTURE_2D,
                    0,
                    GL_RGBA as GLint,
                    width,
                    height,
                    0,
                    GL_RGBA,
                    GL_UNSIGNED_BYTE,
                    std::ptr::null(),
                );
                self.texture_size = (width, height);
            }
            glTexSubImage2D(
                GL_TEXTURE_2D,
                0,
                0,
                0,
                width,
                height,
                GL_RGBA,
                GL_UNSIGNED_BYTE,
                frame.pixels.as_ptr().cast(),
            );

            glUseProgram(self.program);
            glBindBuffer(GL_ARRAY_BUFFER, self.vbo);
            let pos_name = CString::new("a_pos").unwrap();
            let uv_name = CString::new("a_uv").unwrap();
            let pos = glGetAttribLocation(self.program, pos_name.as_ptr());
            let uv = glGetAttribLocation(self.program, uv_name.as_ptr());
            if pos >= 0 {
                glEnableVertexAttribArray(pos as GLuint);
                glVertexAttribPointer(pos as GLuint, 2, GL_FLOAT, GL_FALSE, 16, std::ptr::null());
            }
            if uv >= 0 {
                glEnableVertexAttribArray(uv as GLuint);
                glVertexAttribPointer(
                    uv as GLuint,
                    2,
                    GL_FLOAT,
                    GL_FALSE,
                    16,
                    (2 * std::mem::size_of::<f32>()) as *const c_void,
                );
            }
            glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);

            if eglSwapBuffers(self.display, self.surface) != EGL_TRUE {
                return Err(format!(
                    "eglSwapBuffers failed (EGL error {:#x})",
                    eglGetError()
                ));
            }
        }
        Ok(())
    }

    fn cleanup(&mut self) {
        unsafe {
            if self.program != 0 {
                glDeleteProgram(self.program);
                self.program = 0;
            }
            if self.vbo != 0 {
                glDeleteBuffers(1, &self.vbo);
                self.vbo = 0;
            }
            if self.texture != 0 {
                glDeleteTextures(1, &self.texture);
                self.texture = 0;
            }
            if !self.display.is_null() {
                eglMakeCurrent(self.display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
                if !self.context.is_null() {
                    eglDestroyContext(self.display, self.context);
                    self.context = EGL_NO_CONTEXT;
                }
                if !self.surface.is_null() {
                    eglDestroySurface(self.display, self.surface);
                    self.surface = EGL_NO_SURFACE;
                }
                eglTerminate(self.display);
                self.display = std::ptr::null_mut();
            }
        }
    }
}

impl Drop for GlesState {
    fn drop(&mut self) {
        self.cleanup();
    }
}

unsafe fn create_program(vertex: &str, fragment: &str) -> Result<GLuint, String> {
    unsafe {
        let vs = compile_shader(GL_VERTEX_SHADER, vertex)?;
        let fs = compile_shader(GL_FRAGMENT_SHADER, fragment)?;
        let program = glCreateProgram();
        glAttachShader(program, vs);
        glAttachShader(program, fs);
        glLinkProgram(program);
        let mut status: GLint = 0;
        glGetProgramiv(program, GL_LINK_STATUS, &mut status);
        glDeleteShader(vs);
        glDeleteShader(fs);
        if status == 0 {
            let mut log = [0 as GLchar; 1024];
            let mut length: GLsizei = 0;
            glGetProgramInfoLog(program, log.len() as GLsizei, &mut length, log.as_mut_ptr());
            let message = String::from_utf8_lossy(std::slice::from_raw_parts(
                log.as_ptr().cast::<u8>(),
                length.max(0) as usize,
            ));
            glDeleteProgram(program);
            return Err(format!("program link failed: {message}"));
        }
        Ok(program)
    }
}

unsafe fn compile_shader(kind: GLenum, source: &str) -> Result<GLuint, String> {
    unsafe {
        let shader = glCreateShader(kind);
        let c_source = CString::new(source).unwrap();
        let pointer = c_source.as_ptr();
        glShaderSource(shader, 1, &pointer, std::ptr::null());
        glCompileShader(shader);
        let mut status: GLint = 0;
        glGetShaderiv(shader, GL_COMPILE_STATUS, &mut status);
        if status == 0 {
            let mut log = [0 as GLchar; 1024];
            let mut length: GLsizei = 0;
            glGetShaderInfoLog(shader, log.len() as GLsizei, &mut length, log.as_mut_ptr());
            let message = String::from_utf8_lossy(std::slice::from_raw_parts(
                log.as_ptr().cast::<u8>(),
                length.max(0) as usize,
            ));
            glDeleteShader(shader);
            return Err(format!("shader compile failed: {message}"));
        }
        Ok(shader)
    }
}
