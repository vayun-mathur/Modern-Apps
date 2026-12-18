//! JBIG2 decoding using hayro-jbig2 (pure Rust, memory-safe).
//! Handles embedded organization with optional JBIG2Globals, with size guards.

use hayro_jbig2::{Decoder as Jbig2Trait, Image};

struct SimpleRgbaDecoder {
    width: usize,
    height: usize,
    /// Source-pixel step: only every `step`-th pixel/row is kept, so an
    /// oversized JBIG2 page decimates into the pixel budget instead of
    /// being dropped whole (issue #321 doesntrenderimages: a >16 MP fax
    /// page used to come back `None` and paint as transparency).
    step: usize,
    out_width: usize,
    rgba: Vec<u8>,
    current_row: usize,
    col_pos: usize,
}

impl SimpleRgbaDecoder {
    fn new(width: usize, height: usize, step: usize) -> Self {
        let step = step.max(1);
        let out_width = width.div_ceil(step);
        let out_height = height.div_ceil(step);
        Self {
            width,
            height,
            step,
            out_width,
            rgba: vec![0u8; out_width * out_height * 4],
            current_row: 0,
            col_pos: 0,
        }
    }

    fn set_pixel_at(&mut self, col: usize, black: bool) {
        if self.current_row >= self.height || col >= self.width {
            return;
        }
        if self.current_row % self.step != 0 || col % self.step != 0 {
            return;
        }
        let idx = ((self.current_row / self.step) * self.out_width + col / self.step) * 4;
        let v = if black { 0 } else { 255 };
        self.rgba[idx] = v;
        self.rgba[idx + 1] = v;
        self.rgba[idx + 2] = v;
        self.rgba[idx + 3] = 255;
    }
}

impl Jbig2Trait for SimpleRgbaDecoder {
    fn push_pixel(&mut self, black: bool) {
        if self.col_pos >= self.width {
            return;
        }
        self.set_pixel_at(self.col_pos, black);
        self.col_pos += 1;
    }

    fn push_pixel_chunk(&mut self, black: bool, chunk_count: u32) {
        let count = (chunk_count as usize * 8).min(self.width.saturating_sub(self.col_pos));
        // Only sampled columns do work; the rest of the run is skipped over.
        let start = self.col_pos;
        let mut col = start.div_ceil(self.step) * self.step;
        while col < start + count {
            self.set_pixel_at(col, black);
            col += self.step;
        }
        self.col_pos += count;
    }

    fn next_line(&mut self) {
        if self.current_row % self.step == 0 {
            let mut col = self.col_pos.div_ceil(self.step) * self.step;
            while col < self.width {
                self.set_pixel_at(col, false);
                col += self.step;
            }
        }
        self.current_row += 1;
        self.col_pos = 0;
    }
}

/// Strip a 9- or 13-byte JBIG2 file header (ITU-T T.88 Annex D.4) if present,
/// matching pdf.js `Jbig2Stream.stripFileHeader`.
pub(crate) fn strip_jbig2_file_header(bytes: &[u8]) -> &[u8] {
    const MAGIC: [u8; 8] = [0x97, 0x4A, 0x42, 0x32, 0x0D, 0x0A, 0x1A, 0x0A];
    if bytes.len() >= 9 && bytes[..8] == MAGIC {
        let header_len = if (bytes[8] & 2) == 0 { 13 } else { 9 };
        if bytes.len() >= header_len {
            return &bytes[header_len..];
        }
    }
    bytes
}

/// Decode JBIG2 data (embedded organization) with optional globals.
/// Returns (w,h,rgba) if successful.
pub fn decode_jbig2(
    data: &[u8],
    globals: Option<&[u8]>,
    _max_w: u32,
    _max_h: u32,
) -> Option<(u32, u32, Vec<u8>)> {
    if data.is_empty() {
        return None;
    }
    let data_stripped = strip_jbig2_file_header(data);
    let globals_stripped = globals.map(strip_jbig2_file_header);

    // Try variants while keeping owning buffer alive for lifetime.
    // Ordered: embedded with globals, standalone, embedded without globals, combined globals+data as standalone file.

    // Helper to attempt decode from Image reference that borrows from provided slice(s) alive in this closure.
    let try_decode_image = |img: &Image| -> Option<(u32, u32, Vec<u8>)> {
        let w = img.width();
        let h = img.height();
        if w == 0 || h == 0 {
            return None;
        }
        // Decimate instead of dropping: the decoder keeps every `step`-th
        // pixel, so its allocation stays within MAX_IMAGE_PIXELS however
        // large the source page is. The decoder's own internal bitmap is
        // one bit per source pixel, which is what bounds the input here —
        // past ~256 Mpx that bitmap alone would exceed 32 MB.
        let pixels = (w as usize).saturating_mul(h as usize);
        if pixels > 256 * 1024 * 1024 {
            return None;
        }
        let mut step = 1usize;
        while (w as usize).div_ceil(step) * (h as usize).div_ceil(step) > crate::MAX_IMAGE_PIXELS
            || w as usize / step > crate::MAX_IMAGE_DIM as usize
            || h as usize / step > crate::MAX_IMAGE_DIM as usize
        {
            step *= 2;
        }
        let mut decoder = SimpleRgbaDecoder::new(w as usize, h as usize, step);
        if img.decode(&mut decoder).is_err() {
            return None;
        }
        Some(((w as usize).div_ceil(step) as u32, (h as usize).div_ceil(step) as u32, decoder.rgba))
    };

    if let Some(g) = globals_stripped {
        // 1) embedded using header-stripped data + globals
        if let Ok(img) = Image::new_embedded(data_stripped, Some(g)) {
            if let Some(res) = try_decode_image(&img) {
                return Some(res);
            }
        }
        // 1b) raw embedded if headers were meaningful
        if let Some(g_raw) = globals {
            if g_raw.len() != g.len() || data.len() != data_stripped.len() {
                if let Ok(img) = Image::new_embedded(data, Some(g_raw)) {
                    if let Some(res) = try_decode_image(&img) {
                        return Some(res);
                    }
                }
            }
        }
        // 2) standalone file in data itself (ignores globals)
        if let Ok(img) = Image::new(data) {
            if let Some(res) = try_decode_image(&img) {
                return Some(res);
            }
        }
        // 3) try combined buffer as if globals stream prepended to data and entire thing is a single file
        let mut combined = Vec::with_capacity(g.len() + data_stripped.len());
        combined.extend_from_slice(g);
        combined.extend_from_slice(data_stripped);
        if let Ok(img) = Image::new(&combined) {
            if let Some(res) = try_decode_image(&img) {
                return Some(res);
            }
        }
        // 4) embedded without globals (data may already contain required dicts)
        if let Ok(img) = Image::new_embedded(data_stripped, None) {
            if let Some(res) = try_decode_image(&img) {
                return Some(res);
            }
        }
        None
    } else {
        if let Ok(img) = Image::new(data) {
            if let Some(res) = try_decode_image(&img) {
                return Some(res);
            }
        }
        if let Ok(img) = Image::new_embedded(data_stripped, None) {
            if let Some(res) = try_decode_image(&img) {
                return Some(res);
            }
        }
        None
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn empty_fails() {
        assert!(decode_jbig2(b"", None, 100, 100).is_none());
    }
    #[test]
    fn invalid_fails() {
        assert!(decode_jbig2(b"not jbig2", None, 100, 100).is_none());
    }
    #[test]
    fn strips_9_and_13_byte_jbig2_file_headers() {
        // bit 1 of flags byte == 1 => 9-byte header (no page count).
        let mut h9 = vec![0x97, 0x4A, 0x42, 0x32, 0x0D, 0x0A, 0x1A, 0x0A, 0x03];
        h9.extend_from_slice(b"PAYLOAD");
        assert_eq!(strip_jbig2_file_header(&h9), b"PAYLOAD");
        // bit 1 of flags byte == 0 => 13-byte header (4-byte page count included).
        let mut h13 = vec![0x97, 0x4A, 0x42, 0x32, 0x0D, 0x0A, 0x1A, 0x0A, 0x01, 0, 0, 0, 1];
        h13.extend_from_slice(b"PAYLOAD");
        assert_eq!(strip_jbig2_file_header(&h13), b"PAYLOAD");
    }
}
