//! Software scene composition: windows, popups, subsurfaces and cursor into
//! one RGBA8888 frame.

use std::os::fd::AsRawFd;
use std::time::Duration;

use smithay::backend::allocator::Buffer as AllocatorBuffer;
use smithay::backend::allocator::Fourcc;
use smithay::backend::allocator::dmabuf::Dmabuf;
use smithay::backend::renderer::utils::with_renderer_surface_state;
use smithay::desktop::PopupManager;
use smithay::input::pointer::{CursorIcon, CursorImageStatus};
use smithay::reexports::wayland_server::protocol::wl_shm;
use smithay::reexports::wayland_server::protocol::wl_surface::WlSurface;
use smithay::utils::{Logical, Point, Rectangle};
use smithay::wayland::compositor::get_children;
use smithay::wayland::dmabuf::get_dmabuf;
use smithay::wayland::shm::with_buffer_contents;

use crate::render::frame::{Blit, Frame, ShmFormat, ShmImage, blit_shm};

use super::WaylandState;

/// Background behind all windows (dark slate).
const BACKGROUND: [u8; 4] = [0x10, 0x14, 0x18, 0xFF];

impl WaylandState {
    /// Composites the whole scene into a new frame.
    pub fn render_frame(&self) -> Frame {
        let mut frame = Frame::with_color(
            self.output_size.w.max(1) as u32,
            self.output_size.h.max(1) as u32,
            BACKGROUND,
        );

        for entry in &self.windows {
            if entry.minimized {
                continue;
            }
            let Some(toplevel) = entry.window.toplevel() else {
                continue;
            };
            self.draw_surface_tree(&mut frame, toplevel.wl_surface(), entry.location.to_f64());

            for (popup, popup_offset) in PopupManager::popups_for_surface(toplevel.wl_surface()) {
                let offset = entry.window.geometry().loc + popup_offset - popup.geometry().loc;
                self.draw_surface_tree(
                    &mut frame,
                    popup.wl_surface(),
                    (entry.location + offset).to_f64(),
                );
            }
        }

        self.draw_cursor(&mut frame);
        frame
    }

    /// Sends `wl_callback.done` to every surface that asked for a frame.
    pub fn send_frame_callbacks(&self) {
        let time = self.start_time.elapsed();
        let output = &self.output;
        for entry in &self.windows {
            entry
                .window
                .send_frame(output, time, Some(Duration::ZERO), |_, _| {
                    Some(output.clone())
                });
        }
    }

    fn draw_surface_tree(
        &self,
        frame: &mut Frame,
        surface: &WlSurface,
        origin: Point<f64, Logical>,
    ) {
        let surface_data = with_renderer_surface_state(surface, |state| {
            let view = state.view()?;
            let buffer = state.buffer().cloned();
            let buffer_scale = state.buffer_scale();
            let transform = state.buffer_transform();
            let logical_size = state.buffer_size()?;
            Some((buffer, view, buffer_scale, transform, logical_size))
        })
        .flatten();

        if let Some((Some(buffer), view, buffer_scale, transform, logical_size)) = surface_data {
            let origin = origin + view.offset.to_f64();
            let dst_size = view.dst.to_f64();
            if dst_size.w > 0.0 && dst_size.h > 0.0 {
                if let Ok(dmabuf) = get_dmabuf(&buffer) {
                    // Blit straight from the mapped dmabuf: no intermediate copy.
                    let has_alpha = matches!(dmabuf.format().code, Fourcc::Argb8888);
                    with_dmabuf_image(dmabuf, |image| {
                        let blit = Blit {
                            dst_origin: origin,
                            dst_size,
                            src: view.src,
                            surface_size: logical_size,
                            buffer_scale,
                            transform,
                            has_alpha,
                        };
                        blit_shm(frame, &image, &blit)
                    });
                } else if let Some(copied) =
                    with_buffer_contents(&buffer, |ptr, len, data| copy_shm_pixels(ptr, len, data))
                        .unwrap_or(None)
                {
                    let image = ShmImage {
                        data: &copied.pixels,
                        width: copied.width,
                        height: copied.height,
                        stride: copied.stride,
                        format: copied.format,
                    };
                    let blit = Blit {
                        dst_origin: origin,
                        dst_size,
                        src: view.src,
                        surface_size: logical_size,
                        buffer_scale,
                        transform,
                        has_alpha: copied.format.has_alpha(),
                    };
                    blit_shm(frame, &image, &blit);
                }
            }
        }

        for child in get_children(surface) {
            self.draw_surface_tree(frame, &child, origin);
        }
    }

    fn draw_cursor(&self, frame: &mut Frame) {
        let position = self.pointer_location.to_i32_round();
        match &self.cursor_status {
            CursorImageStatus::Hidden => {}
            CursorImageStatus::Named(icon) => draw_named_cursor(frame, position, *icon),
            CursorImageStatus::Surface(surface) => {
                self.draw_surface_tree(frame, surface, position.to_f64());
            }
        }
    }
}

struct CopiedShm {
    pixels: Vec<u8>,
    width: u32,
    height: u32,
    stride: usize,
    format: ShmFormat,
}

/// `struct dma_buf_sync` ioctl: brackets a CPU access window.
const DMA_BUF_IOCTL_SYNC: u64 = 0x40086401;
const DMA_BUF_SYNC_READ: u64 = 1;
const DMA_BUF_SYNC_START: u64 = 0;
const DMA_BUF_SYNC_END: u64 = 4;

/// Runs `f` on a linear dmabuf mapped into this process.
///
/// The global only advertises linear modifiers, so plane 0 can be mapped
/// directly. Tiled buffers are rejected instead of being read wrong. The
/// mapping (and its CPU access window) only lives for the call.
fn with_dmabuf_image<R>(dmabuf: &Dmabuf, f: impl FnOnce(ShmImage<'_>) -> R) -> Option<R> {
    if dmabuf.has_modifier() {
        return None;
    }
    let size = AllocatorBuffer::size(dmabuf);
    if size.w <= 0 || size.h <= 0 {
        return None;
    }
    let format = match dmabuf.format().code {
        Fourcc::Argb8888 => ShmFormat::Argb8888,
        Fourcc::Xrgb8888 => ShmFormat::Xrgb8888,
        _ => return None,
    };
    let fd = dmabuf.handles().next()?;
    let offset = dmabuf.offsets().next()? as usize;
    let stride = dmabuf.strides().next()? as usize;
    let bytes = stride.checked_mul(size.h as usize)?;
    let map_len = offset.checked_add(bytes)?;
    // SAFETY: the fd is borrowed from the dmabuf for the whole call, the
    // mapping covers the region described by the image, and the image never
    // escapes `f`.
    unsafe {
        let map = libc::mmap(
            std::ptr::null_mut(),
            map_len,
            libc::PROT_READ,
            libc::MAP_SHARED,
            fd.as_raw_fd(),
            0,
        );
        if map == libc::MAP_FAILED {
            return None;
        }
        let mut sync = DMA_BUF_SYNC_READ | DMA_BUF_SYNC_START;
        libc::ioctl(fd.as_raw_fd(), DMA_BUF_IOCTL_SYNC as _, &mut sync);
        let data = std::slice::from_raw_parts((map as *const u8).add(offset), bytes);
        let image = ShmImage {
            data,
            width: size.w as u32,
            height: size.h as u32,
            stride,
            format,
        };
        let result = f(image);
        sync = DMA_BUF_SYNC_READ | DMA_BUF_SYNC_END;
        libc::ioctl(fd.as_raw_fd(), DMA_BUF_IOCTL_SYNC as _, &mut sync);
        libc::munmap(map, map_len);
        Some(result)
    }
}

/// Copies a shared-memory buffer into owned memory.
///
/// The client may mutate the mapping concurrently, so this uses a raw pointer
/// copy instead of creating a slice reference that would assume exclusive
/// access for its lifetime.
fn copy_shm_pixels(    pointer: *const u8,
    length: usize,
    data: smithay::wayland::shm::BufferData,
) -> Option<CopiedShm> {
    let format = match data.format {
        wl_shm::Format::Argb8888 => ShmFormat::Argb8888,
        wl_shm::Format::Xrgb8888 => ShmFormat::Xrgb8888,
        _ => return None,
    };
    if data.width <= 0 || data.height <= 0 || data.stride <= 0 {
        return None;
    }
    let stride = data.stride as usize;
    let bytes = stride.checked_mul(data.height as usize)?;
    let offset = data.offset as usize;
    if offset.checked_add(bytes)? > length {
        return None;
    }
    let mut pixels = vec![0u8; bytes];
    // SAFETY: the pool mapping is valid for `length` bytes for the duration of
    // this call and the bounds were checked above; the destination is an owned
    // allocation of exactly `bytes` bytes.
    unsafe {
        std::ptr::copy_nonoverlapping(pointer.add(offset), pixels.as_mut_ptr(), bytes);
    }
    Some(CopiedShm {
        pixels,
        width: data.width as u32,
        height: data.height as u32,
        stride,
        format,
    })
}

/// Minimal built-in cursor rendering for named cursor icons.
fn draw_named_cursor(frame: &mut Frame, position: Point<i32, Logical>, icon: CursorIcon) {
    match icon {
        CursorIcon::Text | CursorIcon::VerticalText => {
            frame.fill_rect(
                Rectangle::new(position + Point::from((4, 0)), (2, 16).into()),
                [0xFF, 0xFF, 0xFF, 0xFF],
            );
            frame.fill_rect(
                Rectangle::new(position + Point::from((2, 0)), (6, 2).into()),
                [0xFF, 0xFF, 0xFF, 0xFF],
            );
            frame.fill_rect(
                Rectangle::new(position + Point::from((2, 14)), (6, 2).into()),
                [0xFF, 0xFF, 0xFF, 0xFF],
            );
        }
        CursorIcon::Pointer => {
            // Hand-ish cursor: outline plus a small finger.
            for (x, y, w, h) in [(4, 0, 2, 10), (6, 0, 2, 4), (2, 8, 8, 2), (5, 10, 3, 5)] {
                frame.fill_rect(
                    Rectangle::new(position + Point::from((x, y)), (w, h).into()),
                    [0xFF, 0xFF, 0xFF, 0xFF],
                );
            }
        }
        CursorIcon::Wait | CursorIcon::Progress => {
            frame.fill_rect(
                Rectangle::new(position, (12, 12).into()),
                [0xEE, 0xEE, 0xEE, 0xFF],
            );
        }
        _ => {
            // Default arrow: a diagonal white wedge with a dark outline.
            for row in 0..14 {
                let width = row / 2 + 1;
                frame.fill_rect(
                    Rectangle::new(position + Point::from((1, row)), (width, 1).into()),
                    [0x10, 0x10, 0x10, 0xFF],
                );
                if width > 1 {
                    frame.fill_rect(
                        Rectangle::new(position + Point::from((2, row)), (width - 1, 1).into()),
                        [0xFF, 0xFF, 0xFF, 0xFF],
                    );
                }
            }
        }
    }
}
