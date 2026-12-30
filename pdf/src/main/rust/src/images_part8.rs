/// Strip any leading junk bytes before the JPEG SOI marker (`0xFF 0xD8`),
/// matching pdf.js `jpeg_stream.js:73-85`.
pub(crate) fn strip_jpeg_leading_junk(data: &[u8]) -> &[u8] {
    if data.len() >= 2 && data[0] == 0xFF && data[1] == 0xD8 {
        return data;
    }
    for i in 0..data.len().saturating_sub(1) {
        if data[i] == 0xFF && data[i + 1] == 0xD8 {
            return &data[i..];
        }
    }
    data
}

/// True if a 3-component JPEG's SOF uses ASCII component IDs `'R'`, `'G'`, `'B'`.
fn jpeg_sof_is_ascii_rgb(data: &[u8]) -> bool {
    let data = strip_jpeg_leading_junk(data);
    if data.len() < 2 || data[0] != 0xFF || data[1] != 0xD8 { return false; }
    let mut i = 2;
    while i + 1 < data.len() {
        if data[i] != 0xFF { i += 1; continue; }
        let marker = data[i + 1];
        if marker == 0xFF { i += 1; continue; }
        if marker == 0x01 || (0xD0..=0xD9).contains(&marker) { i += 2; continue; }
        if marker == 0xDA { break; }
        if i + 4 > data.len() { break; }
        let len = ((data[i + 2] as usize) << 8) | data[i + 3] as usize;
        if len < 2 { break; }
        let seg_end = i + 2 + len;
        if seg_end > data.len() { break; }
        let is_sof = (0xC0..=0xCF).contains(&marker)
            && marker != 0xC4 && marker != 0xC8 && marker != 0xCC;
        if is_sof {
            let ncomp = data.get(i + 9).copied().unwrap_or(0);
            if ncomp == 3 && i + 10 + 9 <= seg_end {
                return data[i + 10] == b'R' && data[i + 13] == b'G' && data[i + 16] == b'B';
            }
            return false;
        }
        i = seg_end;
    }
    false
}

/// Prepare JPEG bytes for `jpeg-decoder`, honoring `/DecodeParms /ColorTransform`
/// when APP14 is absent (ISO 32000-1 §7.4.8 & pdf.js `jpg.js:1105-1135`):
/// - 3-comp with `ColorTransform == 0` and no APP14 -> inject APP14 transform 0 (raw RGB).
/// - 4-comp with `ColorTransform == 1` and no APP14 -> inject APP14 transform 2 (YCCK).
///
/// Returns `(prepared_bytes, effective_adobe_transform)`.
fn prepare_jpeg_for_color_transform(
    data: &[u8],
    color_transform: Option<i64>,
) -> (std::borrow::Cow<'_, [u8]>, Option<u8>) {
    let stripped = strip_jpeg_leading_junk(data);
    let existing_app14 = jpeg_adobe_transform(stripped);
    if existing_app14.is_some() || stripped.len() < 2 || stripped[0] != 0xFF || stripped[1] != 0xD8 {
        return (std::borrow::Cow::Borrowed(stripped), existing_app14);
    }
    let ncomp = jpeg_num_components(stripped).unwrap_or(0);
    let inject_transform = if ncomp == 3 && color_transform == Some(0) && !jpeg_sof_is_ascii_rgb(stripped) {
        Some(0u8)
    } else if ncomp == 4 && color_transform == Some(1) {
        Some(2u8)
    } else {
        None
    };
    if let Some(tr) = inject_transform {
        let mut out = Vec::with_capacity(stripped.len() + 16);
        out.extend_from_slice(&stripped[..2]); // SOI
        out.extend_from_slice(&[
            0xFF, 0xEE, 0x00, 0x0E, b'A', b'd', b'o', b'b', b'e', 0x00, 0x64, 0x00, 0x00, 0x00,
            0x00, tr,
        ]);
        out.extend_from_slice(&stripped[2..]);
        (std::borrow::Cow::Owned(out), Some(tr))
    } else {
        (std::borrow::Cow::Borrowed(stripped), None)
    }
}

/// Read JPEG header metadata and enforce dimension/pixel bounds BEFORE calling
/// `jpeg_decoder::Decoder::decode()`, preventing a tiny crafted SOF header (e.g.
/// 65535x65535) from allocating gigabytes inside the decoder.
fn decode_jpeg_bounded(data: &[u8]) -> Option<(jpeg_decoder::ImageInfo, Vec<u8>)> {
    let mut decoder = jpeg_decoder::Decoder::new(Cursor::new(data));
    decoder.read_info().ok()?;
    let info = decoder.info()?;
    let w = info.width as u32;
    let h = info.height as u32;
    if w == 0 || h == 0 || w > MAX_IMAGE_DIM || h > MAX_IMAGE_DIM {
        return None;
    }
    if (w as usize).saturating_mul(h as usize) > MAX_IMAGE_PIXELS {
        let _ = decoder.scale(4096, 4096);
        let scaled = decoder.info()?;
        if (scaled.width as usize).saturating_mul(scaled.height as usize) > 4 * MAX_IMAGE_PIXELS {
            return None;
        }
    }
    let pixels = decoder.decode().ok()?;
    let final_info = decoder.info()?;
    let fw = final_info.width as u32;
    let fh = final_info.height as u32;
    if fw == 0 || fh == 0 || fw > MAX_IMAGE_DIM || fh > MAX_IMAGE_DIM {
        return None;
    }
    Some((final_info, pixels))
}

/// Decode a JPEG into raw integer component samples (`0..=255` for 8-bit or
/// `0..=65535` for 16-bit L16), BEFORE PDF `/Decode` and `/ColorSpace` conversion,
/// honoring `/DecodeParms /ColorTransform` and Adobe YCCK polarity.
/// Returns `(dw, dh, ncomp, samples_u16, bpc)`.
pub(crate) fn decode_jpeg_raw_components(
    data: &[u8],
    color_transform: Option<i64>,
) -> Option<(u32, u32, usize, Vec<u16>, u32)> {
    let (prepared, app14) = prepare_jpeg_for_color_transform(data, color_transform);
    let (info, pixels) = decode_jpeg_bounded(prepared.as_ref())?;
    let w = info.width as u32;
    let h = info.height as u32;
    let step = decimation_step(w, h);
    let (dw, dh) = ((w as usize).div_ceil(step), (h as usize).div_ceil(step));
    if step > 1 {
        image_warn!(
            "JPEG codestream {}x{} over the {} pixel budget: decimated by {} to {}x{}",
            w, h, MAX_IMAGE_PIXELS, step, dw, dh
        );
    }
    let src = |x: usize, y: usize| (y * step) * (w as usize) + (x * step);
    match info.pixel_format {
        jpeg_decoder::PixelFormat::L8 => {
            let mut out = vec![0u16; dw * dh];
            for y in 0..dh {
                for x in 0..dw {
                    out[y * dw + x] = pixels.get(src(x, y)).copied().unwrap_or(0) as u16;
                }
            }
            Some((dw as u32, dh as u32, 1, out, 8))
        }
        jpeg_decoder::PixelFormat::L16 => {
            if pixels.len() < (w as usize * h as usize * 2) { return None; }
            let mut out = vec![0u16; dw * dh];
            for y in 0..dh {
                for x in 0..dw {
                    let s = src(x, y) * 2;
                    out[y * dw + x] = u16::from_le_bytes([pixels[s], pixels[s + 1]]);
                }
            }
            Some((dw as u32, dh as u32, 1, out, 16))
        }
        jpeg_decoder::PixelFormat::RGB24 => {
            if pixels.len() < (w as usize * h as usize * 3) { return None; }
            let mut out = vec![0u16; dw * dh * 3];
            for y in 0..dh {
                for x in 0..dw {
                    let s = src(x, y) * 3;
                    let o = (y * dw + x) * 3;
                    out[o] = pixels[s] as u16;
                    out[o + 1] = pixels[s + 1] as u16;
                    out[o + 2] = pixels[s + 2] as u16;
                }
            }
            Some((dw as u32, dh as u32, 3, out, 8))
        }
        jpeg_decoder::PixelFormat::CMYK32 => {
            if pixels.len() < (w as usize * h as usize * 4) { return None; }
            let invert_all = app14 == Some(2);
            let mut out = vec![0u16; dw * dh * 4];
            for y in 0..dh {
                for x in 0..dw {
                    let s = src(x, y) * 4;
                    let o = (y * dw + x) * 4;
                    for ch in 0..4 {
                        let v = pixels[s + ch];
                        out[o + ch] = (if invert_all { 255 - v } else { v }) as u16;
                    }
                }
            }
            Some((dw as u32, dh as u32, 4, out, 8))
        }
    }
}

/// As `decode_jpeg_rgba`, but with `invert_components` applying `255 - v` to every
/// COMPONENT of the decoded samples, i.e. the image dictionary's `/Decode [1 0 ...]`
/// (§8.9.5.2).
pub(crate) fn decode_jpeg_rgba_decoded(data: &[u8], invert_components: bool) -> Option<(u32,u32,Vec<u8>)> {
    let data = strip_jpeg_leading_junk(data);
    let inv = |v: u8| if invert_components { 255 - v } else { v };
    let (info, pixels) = decode_jpeg_bounded(data)?;
    let w = info.width as u32;
    let h = info.height as u32;
    // A dimension-only cap still allows 20000x20000 = 1.6 GB. The codestream's
    // dimensions can differ from the dict's /Width and /Height, so the caller's
    // guard does not cover this.
    //
    // DECIMATE, do not refuse. `decoder.decode()` above has already committed the
    // sample buffer, so returning None here spent the memory and then rendered
    // nothing — a >16 Mpx photo or scan simply vanished. Sampling every `step`th
    // pixel bounds the RGBA (4 bytes/px, the larger of the two buffers) and still
    // puts the image on the page. It does not bound the decoder's own allocation;
    // doing that needs jpeg-decoder's DCT-domain `scale()` before `decode()`, which
    // is a larger change to a path every JPEG takes.
    let step = decimation_step(w, h);
    let (dw, dh) = ((w as usize).div_ceil(step), (h as usize).div_ceil(step));
    if step > 1 {
        image_warn!(
            "JPEG codestream {}x{} over the {} pixel budget: decimated by {} to {}x{}",
            w, h, MAX_IMAGE_PIXELS, step, dw, dh
        );
    }
    // Source index of destination pixel (x, y).
    let src = |x: usize, y: usize| (y * step) * (w as usize) + (x * step);
    let rgba = match info.pixel_format {
        jpeg_decoder::PixelFormat::L8 => {
            // gray -> rgba
            let mut out = vec![0u8; dw * dh * 4];
            for y in 0..dh {
                for x in 0..dw {
                    let g = inv(pixels.get(src(x, y)).copied().unwrap_or(0));
                    let o = (y * dw + x) * 4;
                    out[o]=g; out[o+1]=g; out[o+2]=g; out[o+3]=255;
                }
            }
            out
        }
        jpeg_decoder::PixelFormat::RGB24 => {
            if pixels.len() < (w as usize * h as usize * 3) { return None; }
            let mut out = vec![0u8; dw * dh * 4];
            for y in 0..dh {
                for x in 0..dw {
                    let s = src(x, y) * 3;
                    let o = (y * dw + x) * 4;
                    out[o]=inv(pixels[s]);
                    out[o+1]=inv(pixels[s+1]);
                    out[o+2]=inv(pixels[s+2]);
                    out[o+3]=255;
                }
            }
            out
        }
        jpeg_decoder::PixelFormat::CMYK32 => {
            // The two Adobe transforms reach us in DIFFERENT polarities, verified
            // against real Photoshop/YCCK files (issue #924, the PETA certificate:
            // DeviceCMYK DCTDecode, APP14 transform 2):
            //  - transform 0 (`color_convert_line_cmyk`) emits 255 minus each stored
            //    sample, and Adobe stores CMYK inverted, so those bytes are already
            //    true ink amounts.
            //  - transform 2 (`color_convert_line_ycck`) converts the YCC triple —
            //    which Adobe computed FROM the inverted CMY — back to (255-C, 255-M,
            //    255-Y), and emits 255 minus the stored K, which is likewise the
            //    inverted K. All four bytes are therefore inverted ink amounts.
            // Inverting only CMY for YCCK (the previous code) left K in the wrong
            // polarity: RGB came out as A*(255-A_K)/255 instead of A*A_K/255 per
            // channel (A = inverted ink), which brightens every shadow toward a
            // solarised magenta — exactly the reported colour glitch. Invert all
            // four for YCCK so the CMYK->RGB conversion below sees true ink.
            if pixels.len() < (w as usize * h as usize * 4) { return None; }
            let invert_all = jpeg_adobe_transform(data) == Some(2);
            let mut out = vec![0u8; dw * dh * 4];
            for y in 0..dh {
                for x in 0..dw {
                    let s = src(x, y) * 4;
                    let (mut c, mut m, mut yy) = (pixels[s], pixels[s+1], pixels[s+2]);
                    let mut k = pixels[s+3];
                    if invert_all { c = 255 - c; m = 255 - m; yy = 255 - yy; k = 255 - k; }
                    // /Decode applies to the finished samples, so it comes after the
                    // Adobe/YCCK correction above and covers K as well as CMY.
                    if invert_components { c = 255 - c; m = 255 - m; yy = 255 - yy; k = 255 - k; }
                    let cf = c as f64 / 255.0;
                    let mf = m as f64 / 255.0;
                    let yf = yy as f64 / 255.0;
                    let kf = k as f64 / 255.0;
                    let (r, g, b) = cmyk_to_rgb_u8(cf, mf, yf, kf);
                    let o = (y * dw + x) * 4;
                    out[o] = r; out[o + 1] = g; out[o + 2] = b; out[o + 3] = 255;
                }
            }
            out
        }
        // 9..=16-bit precision (§7.4.8 permits 12-bit DCT). Previously fell into the
        // `_ =>` arm and the image vanished with no diagnostic.
        jpeg_decoder::PixelFormat::L16 => {
            if pixels.len() < (w as usize * h as usize * 2) { return None; }
            let mut out = vec![0u8; dw * dh * 4];
            for y in 0..dh {
                for x in 0..dw {
                    // Little-endian u16 pairs; the high byte is the 8-bit approximation.
                    let g = inv(pixels.get(src(x, y) * 2 + 1).copied().unwrap_or(0));
                    let o = (y * dw + x) * 4;
                    out[o]=g; out[o+1]=g; out[o+2]=g; out[o+3]=255;
                }
            }
            out
        }
        // All four PixelFormat variants are handled above; jpeg-decoder's enum has no
        // others, so an exhaustive match is preferable to a catch-all that drops images.
    };
    Some((dw as u32, dh as u32, rgba))
}

/// Read the component count from a JPEG's SOF marker (1 = gray, 3 = YCbCr/RGB,
/// 4 = CMYK/YCCK). Returns `None` if no SOF is found.
pub(crate) fn jpeg_num_components(data: &[u8]) -> Option<u8> {
    let data = strip_jpeg_leading_junk(data);
    if data.len() < 2 || data[0] != 0xFF || data[1] != 0xD8 { return None; }
    let mut i = 2;
    while i + 1 < data.len() {
        if data[i] != 0xFF { i += 1; continue; }
        let marker = data[i + 1];
        if marker == 0xFF { i += 1; continue; }
        if marker == 0x01 || (0xD0..=0xD9).contains(&marker) { i += 2; continue; }
        if marker == 0xDA { break; }
        if i + 4 > data.len() { break; }
        let len = ((data[i + 2] as usize) << 8) | data[i + 3] as usize;
        if len < 2 { break; }
        let seg_end = i + 2 + len;
        if seg_end > data.len() { break; }
        // SOF0..SOF15, excluding DHT(C4), JPG(C8), DAC(CC).
        let is_sof = (0xC0..=0xCF).contains(&marker)
            && marker != 0xC4 && marker != 0xC8 && marker != 0xCC;
        if is_sof {
            // payload: precision(1) height(2) width(2) ncomp(1)
            return data.get(i + 4 + 5).copied();
        }
        i = seg_end;
    }
    None
}

/// Scan JPEG markers for an APP14 "Adobe" segment, returning its transform flag
/// (0 = unknown/CMYK, 1 = YCbCr, 2 = YCCK) if present. Its mere presence signals
/// the Adobe inverted-CMYK convention. Returns `None` for non-Adobe JPEGs.
pub(crate) fn jpeg_adobe_transform(data: &[u8]) -> Option<u8> {
    let data = strip_jpeg_leading_junk(data);
    if data.len() < 2 || data[0] != 0xFF || data[1] != 0xD8 { return None; }
    let mut i = 2;
    while i + 1 < data.len() {
        if data[i] != 0xFF { i += 1; continue; }
        let marker = data[i + 1];
        // Padding fill bytes.
        if marker == 0xFF { i += 1; continue; }
        // Standalone markers (no length): TEM, RSTn, SOI, EOI.
        if marker == 0x01 || (0xD0..=0xD9).contains(&marker) { i += 2; continue; }
        // Start of scan: entropy-coded data follows; stop looking.
        if marker == 0xDA { break; }
        if i + 4 > data.len() { break; }
        let len = ((data[i + 2] as usize) << 8) | data[i + 3] as usize;
        if len < 2 { break; }
        let seg_start = i + 4;
        let seg_end = i + 2 + len;
        if seg_end > data.len() { break; }
        if marker == 0xEE {
            let seg = &data[seg_start..seg_end];
            if seg.len() >= 12 && &seg[0..5] == b"Adobe" {
                return Some(seg[11]);
            }
        }
        i = seg_end;
    }
    None
}

pub(crate) fn decode_jpeg_gray(data: &[u8]) -> Option<(u32,u32,Vec<u8>)> {
    let data = strip_jpeg_leading_junk(data);
    let (info, pixels) = decode_jpeg_bounded(data)?;
    let w = info.width as u32;
    let h = info.height as u32;
    // A dimension-only cap still permits 20000x20000. The codestream's dimensions can
    // differ from the dict's /Width and /Height, so the caller's guard misses this.
    // Decimated rather than refused, for the same reason as `decode_jpeg_rgba_decoded`:
    // the decode is already paid for above, and both callers resample the result to the
    // base image's raster anyway, so the smaller buffer is transparent to them.
    let step = decimation_step(w, h);
    let (dw, dh) = ((w as usize).div_ceil(step), (h as usize).div_ceil(step));
    if step > 1 {
        image_warn!(
            "JPEG (gray) codestream {}x{} over the {} pixel budget: decimated by {} to {}x{}",
            w, h, MAX_IMAGE_PIXELS, step, dw, dh
        );
    }
    let src = |x: usize, y: usize| (y * step) * (w as usize) + (x * step);
    let wh = w as usize * h as usize;
    let gray = match info.pixel_format {
        jpeg_decoder::PixelFormat::L8 => {
            if pixels.len() < wh { return None; }
            if step == 1 {
                pixels[..wh].to_vec()
            } else {
                let mut out = vec![0u8; dw * dh];
                for y in 0..dh {
                    for x in 0..dw {
                        out[y * dw + x] = pixels[src(x, y)];
                    }
                }
                out
            }
        }
        jpeg_decoder::PixelFormat::RGB24 => {
            if pixels.len() < wh * 3 { return None; }
            let mut out = vec![0u8; dw * dh];
            for y in 0..dh {
                for x in 0..dw {
                    let s = src(x, y) * 3;
                    let r = pixels[s] as u16;
                    let g = pixels[s+1] as u16;
                    let b = pixels[s+2] as u16;
                    out[y * dw + x] = ((r*30 + g*59 + b*11)/100) as u8;
                }
            }
            out
        }
        jpeg_decoder::PixelFormat::CMYK32 => {
            // A CMYK JPEG used as an /SMask previously fell into `_ =>`, and the caller's
            // RGBA fallback then took the R channel as luminance. Convert properly here.
            if pixels.len() < wh * 4 { return None; }
            // Same YCCK polarity as `decode_jpeg_rgba_decoded`: all four samples
            // are inverted ink for transform 2, so K is inverted too (issue #924).
            let invert_all = jpeg_adobe_transform(data) == Some(2);
            let mut out = vec![0u8; dw * dh];
            for y in 0..dh {
                for x in 0..dw {
                    let s = src(x, y) * 4;
                    let (mut c, mut m, mut yy) = (pixels[s], pixels[s+1], pixels[s+2]);
                    let mut k = pixels[s+3];
                    if invert_all { c = 255 - c; m = 255 - m; yy = 255 - yy; k = 255 - k; }
                    let (r, g, b) = cmyk_to_rgb_u8(
                        c as f64 / 255.0,
                        m as f64 / 255.0,
                        yy as f64 / 255.0,
                        k as f64 / 255.0,
                    );
                    out[y * dw + x] = ((r as u16 * 30 + g as u16 * 59 + b as u16 * 11) / 100) as u8;
                }
            }
            out
        }
        jpeg_decoder::PixelFormat::L16 => {
            if pixels.len() < wh * 2 { return None; }
            let mut out = vec![0u8; dw * dh];
            for y in 0..dh {
                for x in 0..dw {
                    out[y * dw + x] = pixels.get(src(x, y) * 2 + 1).copied().unwrap_or(0);
                }
            }
            out
        }
    };
    Some((dw as u32, dh as u32, gray))
}


