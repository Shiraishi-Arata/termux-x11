//! Software solid-colour fill used by the M0 renderer.
//!
//! The fill helper is pure so it can be exhaustively unit-tested on the build
//! host. The Android `ANativeWindow` wrapper lives in `android_window.rs`.

use std::fmt;

/// Indigo 700 (`#303F9F`), opaque. Written as R, G, B, A bytes, which matches
/// Android's `WINDOW_FORMAT_RGBA_8888` memory order.
pub const CLEAR_COLOR: [u8; 4] = [0x30, 0x3F, 0x9F, 0xFF];

/// Reasons the software fill rejected its input.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum FillError {
    ZeroWidth,
    ZeroHeight,
    StrideTooSmall { stride: usize, width: usize },
    SizeOverflow,
    BufferTooSmall { needed: usize, actual: usize },
}

impl fmt::Display for FillError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::ZeroWidth => write!(f, "width must be greater than zero"),
            Self::ZeroHeight => write!(f, "height must be greater than zero"),
            Self::StrideTooSmall { stride, width } => {
                write!(f, "stride {stride} is smaller than width {width}")
            }
            Self::SizeOverflow => write!(f, "buffer size overflows usize"),
            Self::BufferTooSmall { needed, actual } => {
                write!(f, "buffer holds {actual} bytes, need {needed}")
            }
        }
    }
}

impl std::error::Error for FillError {}

/// Fill a tightly/strided RGBA8888 pixel buffer with one colour.
///
/// `buffer` must be at least `stride * height * 4` bytes long. `stride` is
/// measured in pixels and may be larger than `width`; padding pixels between
/// the visible end of a row and the stride boundary are left untouched.
pub fn fill_rgba(
    buffer: &mut [u8],
    width: usize,
    height: usize,
    stride: usize,
    color: [u8; 4],
) -> Result<(), FillError> {
    if width == 0 {
        return Err(FillError::ZeroWidth);
    }
    if height == 0 {
        return Err(FillError::ZeroHeight);
    }
    if stride < width {
        return Err(FillError::StrideTooSmall { stride, width });
    }

    let row_bytes = stride.checked_mul(4).ok_or(FillError::SizeOverflow)?;
    let needed = row_bytes
        .checked_mul(height)
        .ok_or(FillError::SizeOverflow)?;
    if buffer.len() < needed {
        return Err(FillError::BufferTooSmall {
            needed,
            actual: buffer.len(),
        });
    }

    let visible_bytes = width.checked_mul(4).ok_or(FillError::SizeOverflow)?;
    for row in buffer.chunks_exact_mut(row_bytes).take(height) {
        for pixel in row[..visible_bytes].chunks_exact_mut(4) {
            pixel.copy_from_slice(&color);
        }
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn clear_colour_is_opaque_indigo() {
        assert_eq!(CLEAR_COLOR, [0x30, 0x3F, 0x9F, 0xFF]);
        assert_eq!(CLEAR_COLOR[3], 0xFF);
    }

    #[test]
    fn fills_every_visible_pixel() {
        let mut buffer = vec![0u8; 3 * 2 * 4];
        fill_rgba(&mut buffer, 3, 2, 3, CLEAR_COLOR).unwrap();
        for pixel in buffer.chunks_exact(4) {
            assert_eq!(pixel, CLEAR_COLOR);
        }
    }

    #[test]
    fn respects_stride_and_preserves_padding() {
        // 2 visible pixels per row, stride 4, 3 rows.
        let mut buffer = vec![0xAAu8; 4 * 4 * 3];
        fill_rgba(&mut buffer, 2, 3, 4, [1, 2, 3, 4]).unwrap();
        for row in buffer.chunks_exact(16) {
            assert_eq!(&row[0..4], &[1, 2, 3, 4]);
            assert_eq!(&row[4..8], &[1, 2, 3, 4]);
            assert!(
                row[8..16].iter().all(|&b| b == 0xAA),
                "padding was modified"
            );
        }
    }

    #[test]
    fn tolerates_oversized_buffer() {
        let mut buffer = vec![0u8; 100];
        fill_rgba(&mut buffer, 1, 1, 1, [9, 8, 7, 6]).unwrap();
        assert_eq!(&buffer[0..4], &[9, 8, 7, 6]);
        assert!(buffer[4..].iter().all(|&b| b == 0));
    }

    #[test]
    fn rejects_bad_dimensions() {
        let mut buffer = [0u8; 16];
        assert_eq!(
            fill_rgba(&mut buffer, 0, 1, 1, CLEAR_COLOR),
            Err(FillError::ZeroWidth)
        );
        assert_eq!(
            fill_rgba(&mut buffer, 1, 0, 1, CLEAR_COLOR),
            Err(FillError::ZeroHeight)
        );
        assert_eq!(
            fill_rgba(&mut buffer, 3, 1, 2, CLEAR_COLOR),
            Err(FillError::StrideTooSmall {
                stride: 2,
                width: 3
            })
        );
    }

    #[test]
    fn rejects_short_buffer_and_overflow() {
        let mut buffer = [0u8; 15];
        assert_eq!(
            fill_rgba(&mut buffer, 2, 2, 2, CLEAR_COLOR),
            Err(FillError::BufferTooSmall {
                needed: 16,
                actual: 15
            })
        );
        assert_eq!(
            fill_rgba(&mut buffer, usize::MAX, 2, usize::MAX, CLEAR_COLOR),
            Err(FillError::SizeOverflow)
        );
    }
}
