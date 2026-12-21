//! Software frame buffer and `wl_shm` blitting.
//!
//! The output frame is always RGBA8888 (Android `WINDOW_FORMAT_RGBA_8888`
//! byte order: R, G, B, A). Wayland `wl_shm` buffers are little-endian
//! ARGB8888/XRGB8888 (memory order B, G, R, A), so blitting swaps channels.
//!
//! Everything here is pure and unit-tested on the build host.

use smithay::utils::{Buffer, Logical, Point, Rectangle, Scale, Size, Transform};

/// One RGBA8888 output frame.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Frame {
    pub width: u32,
    pub height: u32,
    /// Tightly packed RGBA8888 rows (`width * 4` bytes each).
    pub pixels: Vec<u8>,
}

impl Frame {
    pub fn new(width: u32, height: u32) -> Self {
        Self {
            width,
            height,
            pixels: vec![0; width as usize * height as usize * 4],
        }
    }

    pub fn with_color(width: u32, height: u32, color: [u8; 4]) -> Self {
        let mut frame = Self::new(width, height);
        frame.fill_rect(
            Rectangle::from_size((width as i32, height as i32).into()),
            color,
        );
        frame
    }

    pub fn width(&self) -> usize {
        self.width as usize
    }

    pub fn height(&self) -> usize {
        self.height as usize
    }

    /// Fills a rectangle (clipped to the frame) with an opaque colour.
    pub fn fill_rect(&mut self, rect: Rectangle<i32, Logical>, color: [u8; 4]) {
        let clip = self.bounds();
        let Some(rect) = rect.intersection(clip) else {
            return;
        };
        let row_bytes = self.width() * 4;
        for y in rect.loc.y..rect.loc.y + rect.size.h {
            let start = y as usize * row_bytes + rect.loc.x as usize * 4;
            let end = start + rect.size.w as usize * 4;
            for pixel in self.pixels[start..end].chunks_exact_mut(4) {
                pixel.copy_from_slice(&color);
            }
        }
    }

    pub fn bounds(&self) -> Rectangle<i32, Logical> {
        Rectangle::from_size((self.width as i32, self.height as i32).into())
    }

    /// Reads one pixel as RGBA, or `None` outside the frame.
    pub fn pixel(&self, x: i32, y: i32) -> Option<[u8; 4]> {
        if x < 0 || y < 0 || x >= self.width as i32 || y >= self.height as i32 {
            return None;
        }
        let offset = (y as usize * self.width() + x as usize) * 4;
        Some([
            self.pixels[offset],
            self.pixels[offset + 1],
            self.pixels[offset + 2],
            self.pixels[offset + 3],
        ])
    }
}

/// Pixel format of a mapped `wl_shm` buffer (little-endian).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ShmFormat {
    /// `WL_SHM_FORMAT_ARGB8888`: memory bytes B, G, R, A.
    Argb8888,
    /// `WL_SHM_FORMAT_XRGB8888`: memory bytes B, G, R, A (alpha ignored).
    Xrgb8888,
}

impl ShmFormat {
    pub fn has_alpha(self) -> bool {
        matches!(self, Self::Argb8888)
    }
}

/// A mapped `wl_shm` buffer.
#[derive(Debug, Clone, Copy)]
pub struct ShmImage<'a> {
    pub data: &'a [u8],
    pub width: u32,
    pub height: u32,
    /// Row stride in bytes.
    pub stride: usize,
    pub format: ShmFormat,
}

impl ShmImage<'_> {
    /// Number of bytes required for the described image.
    pub fn required_len(&self) -> Option<usize> {
        self.stride.checked_mul(self.height as usize)
    }

    pub fn is_valid(&self) -> bool {
        self.width > 0
            && self.height > 0
            && self.stride >= self.width as usize * 4
            && self
                .required_len()
                .is_some_and(|len| len <= self.data.len())
    }
}

/// Where and how a surface buffer is drawn on the output.
#[derive(Debug, Clone, Copy)]
pub struct Blit {
    /// Destination top-left in output pixels.
    pub dst_origin: Point<f64, Logical>,
    /// Destination size in output pixels.
    pub dst_size: Size<f64, Logical>,
    /// Visible source rectangle in surface logical coordinates.
    pub src: Rectangle<f64, Logical>,
    /// Full surface logical size (buffer size converted to logical).
    pub surface_size: Size<i32, Logical>,
    /// Client buffer scale (`wl_surface.set_buffer_scale`).
    pub buffer_scale: i32,
    /// Client buffer transform (`wl_surface.set_buffer_transform`).
    pub transform: Transform,
    /// Whether the source pixels carry meaningful alpha.
    pub has_alpha: bool,
}

/// Blits a `wl_shm` image into the output frame using nearest-neighbour
/// sampling for integer scales and bilinear sampling otherwise.
///
/// Returns the number of pixels touched (0 when fully clipped).
pub fn blit_shm(frame: &mut Frame, image: &ShmImage<'_>, blit: &Blit) -> usize {
    if !image.is_valid()
        || blit.dst_size.w <= 0.0
        || blit.dst_size.h <= 0.0
        || blit.src.size.w <= 0.0
        || blit.src.size.h <= 0.0
    {
        return 0;
    }
    let dst = Rectangle::new(
        Point::from((
            blit.dst_origin.x.floor() as i32,
            blit.dst_origin.y.floor() as i32,
        )),
        Size::from((blit.dst_size.w.ceil() as i32, blit.dst_size.h.ceil() as i32)),
    );
    let Some(dst) = dst.intersection(frame.bounds()) else {
        return 0;
    };

    let scale = Scale::from(blit.buffer_scale.max(1) as f64);
    let surface_size = blit.surface_size.to_f64();
    let bilinear = (blit.dst_size.w / blit.src.size.w - 1.0).abs() > 0.01
        || (blit.dst_size.h / blit.src.size.h - 1.0).abs() > 0.01;

    // Fast path: with the normal transform the mapped buffer coordinate of a
    // column depends only on x (and of a row only on y), so the f64 transform
    // math runs once per column/row instead of once per pixel.
    if blit.transform == Transform::Normal {
        let mut columns: Vec<(i32, f32)> = Vec::with_capacity(dst.size.w as usize);
        for x in dst.loc.x..dst.loc.x + dst.size.w {
            let u = (x as f64 + 0.5 - blit.dst_origin.x) / blit.dst_size.w;
            let logical_x = blit.src.loc.x + u * blit.src.size.w;
            let mapped_x = Point::from((logical_x, 0.0))
                .to_buffer(scale, blit.transform, &surface_size)
                .x;
            let base = mapped_x.floor();
            columns.push((base as i32, (mapped_x - base) as f32));
        }
        let mut touched = 0;
        for y in dst.loc.y..dst.loc.y + dst.size.h {
            let v = (y as f64 + 0.5 - blit.dst_origin.y) / blit.dst_size.h;
            let logical_y = blit.src.loc.y + v * blit.src.size.h;
            let mapped_y = Point::from((0.0, logical_y))
                .to_buffer(scale, blit.transform, &surface_size)
                .y;
            let base = mapped_y.floor();
            let y0 = base as i32;
            let fy = (mapped_y - base) as f32;
            touched += if bilinear {
                blit_row_bilinear(frame, image, dst.loc.x, y, &columns, y0, fy, blit.has_alpha)
            } else {
                blit_row_nearest(frame, image, dst.loc.x, y, &columns, y0, blit.has_alpha)
            };
        }
        return touched;
    }

    let mut touched = 0;
    for y in dst.loc.y..dst.loc.y + dst.size.h {
        for x in dst.loc.x..dst.loc.x + dst.size.w {
            let u = (x as f64 + 0.5 - blit.dst_origin.x) / blit.dst_size.w;
            let v = (y as f64 + 0.5 - blit.dst_origin.y) / blit.dst_size.h;
            let logical = Point::from((
                blit.src.loc.x + u * blit.src.size.w,
                blit.src.loc.y + v * blit.src.size.h,
            ));
            let sample = logical.to_buffer(scale, blit.transform, &surface_size);

            let color = if bilinear {
                sample_bilinear(image, sample)
            } else {
                sample_nearest(image, sample)
            };
            let Some(color) = color else {
                continue;
            };
            let color = if blit.has_alpha {
                color
            } else {
                [color[0], color[1], color[2], 0xFF]
            };
            blend_pixel(frame, x, y, color);
            touched += 1;
        }
    }
    touched
}

/// Blits one destination row with nearest sampling.
fn blit_row_nearest(
    frame: &mut Frame,
    image: &ShmImage<'_>,
    x0: i32,
    y: i32,
    columns: &[(i32, f32)],
    sy: i32,
    has_alpha: bool,
) -> usize {
    if sy < 0 || sy >= image.height as i32 {
        return 0;
    }
    let row = &image.data[sy as usize * image.stride..];
    let mut touched = 0;
    for (i, &(sx, _)) in columns.iter().enumerate() {
        if sx < 0 || sx >= image.width as i32 {
            continue;
        }
        let off = sx as usize * 4;
        let Some(pixel) = row.get(off..off + 4) else {
            continue;
        };
        let alpha = if has_alpha { pixel[3] } else { 255 };
        blend_pixel(frame, x0 + i as i32, y, [pixel[2], pixel[1], pixel[0], alpha]);
        touched += 1;
    }
    touched
}

/// Blits one destination row with bilinear sampling.
fn blit_row_bilinear(
    frame: &mut Frame,
    image: &ShmImage<'_>,
    x0: i32,
    y: i32,
    columns: &[(i32, f32)],
    y0: i32,
    fy: f32,
    has_alpha: bool,
) -> usize {
    let mut touched = 0;
    for (i, &(sx, fx)) in columns.iter().enumerate() {
        let Some(p00) = pixel_at(image, sx, y0) else {
            continue;
        };
        let p10 = pixel_at(image, sx + 1, y0).unwrap_or(p00);
        let p01 = pixel_at(image, sx, y0 + 1).unwrap_or(p00);
        let p11 = pixel_at(image, sx + 1, y0 + 1).unwrap_or(p00);

        let mut out = [0u8; 4];
        for channel in 0..4 {
            let top = p00[channel] as f32 * (1.0 - fx) + p10[channel] as f32 * fx;
            let bottom = p01[channel] as f32 * (1.0 - fx) + p11[channel] as f32 * fx;
            let value = top * (1.0 - fy) + bottom * fy;
            out[channel] = value.round().clamp(0.0, 255.0) as u8;
        }
        let color = if has_alpha {
            out
        } else {
            [out[0], out[1], out[2], 0xFF]
        };
        blend_pixel(frame, x0 + i as i32, y, color);
        touched += 1;
    }
    touched
}

fn pixel_at(image: &ShmImage<'_>, x: i32, y: i32) -> Option<[u8; 4]> {
    if x < 0 || y < 0 || x >= image.width as i32 || y >= image.height as i32 {
        return None;
    }
    let offset = y as usize * image.stride + x as usize * 4;
    let bytes = image.data.get(offset..offset + 4)?;
    // wl_shm is little-endian: bytes are B, G, R, A.
    Some([bytes[2], bytes[1], bytes[0], bytes[3]])
}

fn sample_nearest(image: &ShmImage<'_>, point: Point<f64, Buffer>) -> Option<[u8; 4]> {
    pixel_at(image, point.x.floor() as i32, point.y.floor() as i32)
}

fn sample_bilinear(image: &ShmImage<'_>, point: Point<f64, Buffer>) -> Option<[u8; 4]> {
    let x0 = point.x.floor();
    let y0 = point.y.floor();
    let fx = (point.x - x0) as f32;
    let fy = (point.y - y0) as f32;
    let x0 = x0 as i32;
    let y0 = y0 as i32;

    let p00 = pixel_at(image, x0, y0)?;
    let p10 = pixel_at(image, x0 + 1, y0).unwrap_or(p00);
    let p01 = pixel_at(image, x0, y0 + 1).unwrap_or(p00);
    let p11 = pixel_at(image, x0 + 1, y0 + 1).unwrap_or(p00);

    let mut out = [0u8; 4];
    for channel in 0..4 {
        let top = p00[channel] as f32 * (1.0 - fx) + p10[channel] as f32 * fx;
        let bottom = p01[channel] as f32 * (1.0 - fx) + p11[channel] as f32 * fx;
        let value = top * (1.0 - fy) + bottom * fy;
        out[channel] = value.round().clamp(0.0, 255.0) as u8;
    }
    Some(out)
}

/// Source-over blend of one RGBA pixel into the frame.
pub fn blend_pixel(frame: &mut Frame, x: i32, y: i32, color: [u8; 4]) {
    if x < 0 || y < 0 || x >= frame.width as i32 || y >= frame.height as i32 {
        return;
    }
    let offset = (y as usize * frame.width() + x as usize) * 4;
    let dst = &mut frame.pixels[offset..offset + 4];
    let alpha = color[3] as u32;
    if alpha == 0 {
        return;
    }
    if alpha == 255 {
        dst.copy_from_slice(&color);
        return;
    }
    let inv = 255 - alpha;
    for channel in 0..3 {
        dst[channel] =
            ((color[channel] as u32 * alpha + dst[channel] as u32 * inv + 127) / 255) as u8;
    }
    dst[3] = (alpha + dst[3] as u32 * inv / 255) as u8;
}

#[cfg(test)]
mod tests {
    use super::*;

    fn shm(width: u32, height: u32, pixels: &[[u8; 4]]) -> Vec<u8> {
        let mut data = Vec::new();
        for p in pixels.iter().take((width * height) as usize) {
            // Store as little-endian ARGB8888: B, G, R, A.
            data.extend_from_slice(&[p[2], p[1], p[0], p[3]]);
        }
        data
    }

    #[test]
    fn fills_and_reads_pixels() {
        let mut frame = Frame::new(4, 3);
        frame.fill_rect(Rectangle::new((1, 1).into(), (2, 1).into()), [1, 2, 3, 255]);
        assert_eq!(frame.pixel(0, 0), Some([0, 0, 0, 0]));
        assert_eq!(frame.pixel(1, 1), Some([1, 2, 3, 255]));
        assert_eq!(frame.pixel(2, 1), Some([1, 2, 3, 255]));
        assert_eq!(frame.pixel(3, 1), Some([0, 0, 0, 0]));
        assert_eq!(frame.pixel(4, 0), None);
    }

    #[test]
    fn clips_fill() {
        let mut frame = Frame::new(2, 2);
        frame.fill_rect(
            Rectangle::new((-2, -2).into(), (10, 10).into()),
            [9, 9, 9, 255],
        );
        for y in 0..2 {
            for x in 0..2 {
                assert_eq!(frame.pixel(x, y), Some([9, 9, 9, 255]));
            }
        }
    }

    #[test]
    fn blits_argb_swapping_channels() {
        // 2x1 source: red pixel and green pixel (RGBA in the test helper).
        let data = shm(2, 1, &[[255, 0, 0, 255], [0, 255, 0, 255]]);
        let image = ShmImage {
            data: &data,
            width: 2,
            height: 1,
            stride: 8,
            format: ShmFormat::Argb8888,
        };
        let mut frame = Frame::new(2, 1);
        let blit = Blit {
            dst_origin: (0.0, 0.0).into(),
            dst_size: (2.0, 1.0).into(),
            src: Rectangle::new((0.0, 0.0).into(), (2.0, 1.0).into()),
            surface_size: (2, 1).into(),
            buffer_scale: 1,
            transform: Transform::Normal,
            has_alpha: true,
        };
        assert_eq!(blit_shm(&mut frame, &image, &blit), 2);
        assert_eq!(frame.pixel(0, 0), Some([255, 0, 0, 255]));
        assert_eq!(frame.pixel(1, 0), Some([0, 255, 0, 255]));
    }

    #[test]
    fn blits_scaled_and_transformed() {
        // 2x1 source, draw at 4x2 destination (2x scale) with 90-degree
        // transform: logical surface is 1x2.
        let data = shm(2, 1, &[[10, 20, 30, 255], [40, 50, 60, 255]]);
        let image = ShmImage {
            data: &data,
            width: 2,
            height: 1,
            stride: 8,
            format: ShmFormat::Argb8888,
        };
        let surface_size = Size::<i32, Buffer>::from((2, 1)).to_logical(1, Transform::_90);
        assert_eq!(surface_size, (1, 2).into());
        let mut frame = Frame::new(4, 2);
        let blit = Blit {
            dst_origin: (0.0, 0.0).into(),
            dst_size: (4.0, 2.0).into(),
            src: Rectangle::new((0.0, 0.0).into(), (1.0, 2.0).into()),
            surface_size,
            buffer_scale: 1,
            transform: Transform::_90,
            has_alpha: true,
        };
        assert!(blit_shm(&mut frame, &image, &blit) > 0);
        // Every touched pixel comes from the source image.
        let mut seen = Vec::new();
        for y in 0..2 {
            for x in 0..4 {
                if let Some(p) = frame.pixel(x, y) {
                    if p[3] != 0 {
                        seen.push(p);
                    }
                }
            }
        }
        assert!(!seen.is_empty());
        assert!(seen.iter().all(|p| p[3] == 255));
    }

    #[test]
    fn blends_alpha() {
        let mut frame = Frame::with_color(1, 1, [0, 0, 0, 255]);
        blend_pixel(&mut frame, 0, 0, [255, 255, 255, 128]);
        let pixel = frame.pixel(0, 0).unwrap();
        assert!((127..=128).contains(&pixel[0]), "{pixel:?}");
        assert_eq!(pixel[3], 255);
    }

    #[test]
    fn rejects_invalid_images() {
        let data = [0u8; 4];
        let image = ShmImage {
            data: &data,
            width: 4,
            height: 1,
            stride: 4, // too small for 4 pixels
            format: ShmFormat::Xrgb8888,
        };
        assert!(!image.is_valid());
        let mut frame = Frame::new(4, 1);
        let blit = Blit {
            dst_origin: (0.0, 0.0).into(),
            dst_size: (4.0, 1.0).into(),
            src: Rectangle::new((0.0, 0.0).into(), (4.0, 1.0).into()),
            surface_size: (4, 1).into(),
            buffer_scale: 1,
            transform: Transform::Normal,
            has_alpha: false,
        };
        assert_eq!(blit_shm(&mut frame, &image, &blit), 0);
    }
}
