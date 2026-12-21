//! Software presentation into an Android `ANativeWindow`.
//!
//! `ANativeWindow_lock` hands us the next graphics buffer; we copy the
//! composed frame into it and hand it back with `ANativeWindow_unlockAndPost`.

use std::fmt;
use std::io;
use std::mem::MaybeUninit;

use ndk::native_window::NativeWindow;
use ndk_sys as ffi;

use crate::render::frame::Frame;

/// Pixel format constants from `<android/native_window.h>`.
const WINDOW_FORMAT_RGBA_8888: i32 = 1;
const WINDOW_FORMAT_RGBX_8888: i32 = 2;

/// Details of the frame that was just posted.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct FrameInfo {
    pub width: u32,
    pub height: u32,
    pub stride: u32,
    pub format: i32,
}

#[derive(Debug)]
pub enum RenderError {
    ZeroDimension,
    DimensionTooLarge,
    Geometry(io::Error),
    Lock(i32),
    InvalidBuffer(String),
    UnsupportedFormat(i32),
    Post(i32),
}

impl fmt::Display for RenderError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::ZeroDimension => write!(f, "surface has a zero dimension"),
            Self::DimensionTooLarge => write!(f, "surface dimension does not fit in i32"),
            Self::Geometry(error) => write!(f, "ANativeWindow_setBuffersGeometry failed: {error}"),
            Self::Lock(code) => write!(f, "ANativeWindow_lock failed with {code}"),
            Self::InvalidBuffer(reason) => write!(f, "invalid ANativeWindow buffer: {reason}"),
            Self::UnsupportedFormat(format) => {
                write!(f, "unsupported ANativeWindow buffer format {format}")
            }
            Self::Post(code) => write!(f, "ANativeWindow_unlockAndPost failed with {code}"),
        }
    }
}

impl std::error::Error for RenderError {}

/// Copies `frame` into the next `ANativeWindow` buffer and posts it.
pub fn present_frame(window: &NativeWindow, frame: &Frame) -> Result<FrameInfo, RenderError> {
    if frame.width == 0 || frame.height == 0 {
        return Err(RenderError::ZeroDimension);
    }
    let width_i32 = i32::try_from(frame.width).map_err(|_| RenderError::DimensionTooLarge)?;
    let height_i32 = i32::try_from(frame.height).map_err(|_| RenderError::DimensionTooLarge)?;
    let raw = window.ptr().as_ptr();

    let status = unsafe {
        ffi::ANativeWindow_setBuffersGeometry(raw, width_i32, height_i32, WINDOW_FORMAT_RGBA_8888)
    };
    if status != 0 {
        return Err(RenderError::Geometry(io::Error::from_raw_os_error(
            status.abs(),
        )));
    }

    let mut raw_buffer = MaybeUninit::<ffi::ANativeWindow_Buffer>::uninit();
    // SAFETY: `raw` is a valid acquired ANativeWindow and `raw_buffer` points
    // to writable, correctly sized storage.
    let status =
        unsafe { ffi::ANativeWindow_lock(raw, raw_buffer.as_mut_ptr(), std::ptr::null_mut()) };
    if status != 0 {
        return Err(RenderError::Lock(status));
    }
    // SAFETY: ANativeWindow_lock returned 0 and initialized the buffer.
    let mut buffer = unsafe { raw_buffer.assume_init() };

    let result = copy_into_locked(&mut buffer, frame);
    let post_status = unsafe { ffi::ANativeWindow_unlockAndPost(raw) };

    match (result, post_status) {
        (Err(error), _) => Err(error),
        (Ok(info), 0) => Ok(info),
        (Ok(_), code) => Err(RenderError::Post(code)),
    }
}

fn copy_into_locked(
    buffer: &mut ffi::ANativeWindow_Buffer,
    frame: &Frame,
) -> Result<FrameInfo, RenderError> {
    let width = u32::try_from(buffer.width)
        .ok()
        .filter(|&v| v > 0)
        .ok_or_else(|| RenderError::InvalidBuffer(format!("width {}", buffer.width)))?;
    let height = u32::try_from(buffer.height)
        .ok()
        .filter(|&v| v > 0)
        .ok_or_else(|| RenderError::InvalidBuffer(format!("height {}", buffer.height)))?;
    let stride = u32::try_from(buffer.stride)
        .ok()
        .filter(|&v| v >= width)
        .ok_or_else(|| RenderError::InvalidBuffer(format!("stride {}", buffer.stride)))?;

    if buffer.format != WINDOW_FORMAT_RGBA_8888 && buffer.format != WINDOW_FORMAT_RGBX_8888 {
        return Err(RenderError::UnsupportedFormat(buffer.format));
    }
    if buffer.bits.is_null() {
        return Err(RenderError::InvalidBuffer("null bits pointer".into()));
    }
    if frame.width != width || frame.height != height {
        return Err(RenderError::InvalidBuffer(format!(
            "frame {}x{} does not match buffer {}x{}",
            frame.width, frame.height, width, height
        )));
    }

    let dst_stride = stride as usize;
    let src_stride = frame.width() * 4;
    // SAFETY: ANativeWindow_lock guarantees `bits` points to a buffer of
    // `stride * height` pixels in `buffer.format` (4 bytes per pixel for both
    // accepted formats), valid until unlockAndPost.
    let dst = unsafe {
        std::slice::from_raw_parts_mut(buffer.bits.cast::<u8>(), dst_stride * height as usize * 4)
    };
    for (src_row, dst_row) in frame
        .pixels
        .chunks_exact(src_stride)
        .zip(dst.chunks_exact_mut(dst_stride * 4))
    {
        dst_row[..src_stride].copy_from_slice(src_row);
    }

    Ok(FrameInfo {
        width,
        height,
        stride,
        format: buffer.format,
    })
}
