/// Decode a mask stream into a gray 8-bit buffer of size sw*sh, attempting
/// compressed codecs (CCITT/JBIG2/DCT/JPX) via the same image pipeline.
/// Returns None only if the mask is truly undecodable.
///
/// The returned buffer is always in "alpha" terms — 255 keeps the base pixel,
/// 0 removes it — with `pol` selecting how a one-bit sample maps onto that.
/// Everything at >=2 bpc is a gray ramp and is polarity-independent.
fn decode_mask_stream_gray(
    doc: &Document,
    s: &lopdf::Stream,
    sw: usize,
    sh: usize,
    pol: MaskPolarity,
) -> Option<Vec<u8>> {
    // A decoded mask stream yields DeviceGray SAMPLES (0 = black, 255 = white) for
    // every codec below. Mapping a sample onto alpha is where the two conventions
    // diverge, and sharing one mapping between them is what inverted 1-bit soft masks:
    //   /SMask (§11.6.5.3): the sample IS the alpha, so white = opaque.
    //   stencil /Mask (§8.9.6.4 + §8.9.6.2): sample 1 (white) = masked out.
    let to_alpha = |sample: u8| -> u8 {
        match pol {
            MaskPolarity::GrayLuminance => sample,
            MaskPolarity::StencilMaskedIf1 => 255 - sample,
        }
    };
    // "Never masked", used where a codec produced no data. Correct in both
    // conventions because it bypasses `to_alpha`.
    const KEEP: u8 = 255;
    // A codec's own raster dimensions can differ from the mask dict's /Width x /Height
    // (a truncated codestream, or a dict that simply disagrees). Both callers resample
    // the returned buffer using `sw` as the ROW STRIDE, so handing back a differently
    // sized buffer shears the mask diagonally instead of scaling it. Fit it here.
    let fit = |buf: Vec<u8>, bw: usize, bh: usize| -> Vec<u8> {
        if bw == sw && bh == sh {
            return buf;
        }
        if bw == 0 || bh == 0 || sw == 0 || sh == 0 {
            return vec![KEEP; sw * sh];
        }
        let mut out = vec![KEEP; sw * sh];
        for y in 0..sh {
            let sy = (y * bh / sh).min(bh - 1);
            for x in 0..sw {
                let sx = (x * bw / sw).min(bw - 1);
                out[y * sw + x] = buf.get(sy * bw + sx).copied().unwrap_or(KEEP);
            }
        }
        out
    };
    // Try filter-aware decode chain first
    let specs = filters::filter_specs_from_dict(doc, &s.dict);
    let has_ccitt = specs.iter().any(|(k, _)| *k == filters::FilterKind::Ccitt);
    let has_jbig2 = specs.iter().any(|(k, _)| *k == filters::FilterKind::Jbig2);
    let has_dct = specs.iter().any(|(k, _)| *k == filters::FilterKind::Dct);
    let has_jpx = specs.iter().any(|(k, _)| *k == filters::FilterKind::Jpx);
    let sbpc = s.dict.get(b"BitsPerComponent").ok().and_then(|o| deref(doc, o)).and_then(num).unwrap_or(1.0) as u32;

    if has_jbig2 {
        // Attempt JBIG2 path
        let raw = s.content.clone();
        let chain = filters::decode_stream_chain(raw.clone(), &specs, doc).unwrap_or(raw.clone());
        // /JBIG2Globals holds the symbol dictionary shared across pages. Without it a
        // JBIG2 image decodes to nothing, and a failed JBIG2 mask renders as a silently
        // transparent region, so this is the single most common cause of total failure.
        // `jbig2_globals` is the same resolution the primary image path uses, so the two
        // cannot disagree about which shapes of /DecodeParms carry the globals.
        let globals = jbig2_globals(doc, &s.dict, &specs);
        if globals.is_none() {
            image_warn!("JBIG2 mask {}x{}: no /JBIG2Globals found - decode may fail", sw, sh);
        }
        if let Some((jw, jh, rgba)) = jbig2::decode_jbig2(&chain, globals.as_deref(), sw as u32, sh as u32)
            .or_else(|| jbig2::decode_jbig2(&s.content, globals.as_deref(), sw as u32, sh as u32))
        {
            // jbig2.rs emits DeviceGray samples (black = 0, white = 255) with alpha 255
            // only on pixels it actually decoded. alpha == 0 therefore means "never
            // decoded" (a truncated codestream leaves whole trailing rows untouched),
            // and those must not mask the base image at all.
            let mut gray = Vec::with_capacity((jw * jh) as usize);
            for chunk in rgba.chunks(4) {
                gray.push(if chunk.get(3).copied().unwrap_or(0) == 0 {
                    KEEP
                } else {
                    to_alpha(chunk[0])
                });
            }
            // Resample if jw*jh != sw*sh
            if jw as usize == sw && jh as usize == sh {
                return Some(gray);
            }
            // Nearest resample here for fallback then bilinear later maps final
            let mut out = vec![KEEP; sw * sh];
            for y in 0..sh {
                for x in 0..sw {
                    let sx = x * (jw as usize) / sw.max(1);
                    let sy = y * (jh as usize) / sh.max(1);
                    out[y * sw + x] = gray.get(sy * (jw as usize) + sx).copied().unwrap_or(KEEP);
                }
            }
            return Some(out);
        }
        // The bytes are a JBIG2 codestream we could not decode. `stream_data_with_doc`
        // hands image codecs back STILL ENCODED, so falling through to the raw-bit path
        // below would unpack the codestream itself as mask samples: noise, and for an
        // /SMask mostly alpha 0, i.e. the base image disappears. Leave it unmasked.
        image_warn!("mask /SMask or /Mask: JBIG2 {}x{} decode failed - leaving the image unmasked", sw, sh);
        return None;
    }
    if has_ccitt {
        let mut params = filters::parse_ccitt_params(
            doc,
            specs.iter().find(|(k, _)| *k == filters::FilterKind::Ccitt).and_then(|(_, d)| d.as_ref()),
        );
        let raw = s.content.clone();
        let chain = filters::decode_stream_chain(raw.clone(), &specs, doc).unwrap_or(raw);
        let decoded = if !params.columns_explicit && sw != 1728 {
            let mut try_w = params.clone();
            try_w.columns = sw as u32;
            if let Some(p) = filters::decode_ccitt(&chain, sw as u32, sh as u32, &try_w) {
                params.columns = sw as u32;
                Some(p)
            } else {
                filters::decode_ccitt(&chain, sw as u32, sh as u32, &params)
            }
        } else {
            filters::decode_ccitt(&chain, sw as u32, sh as u32, &params)
        };
        if let Some(packed) = decoded {
            let cols = if params.columns > 0 { params.columns as usize } else { sw };
            let rows = if params.rows > 0 { params.rows as usize } else { sh };
            let row_bytes = cols.div_ceil(8);
            let default_bit: u8 = if params.black_is1 { 0 } else { 1 };
            // Crop/pad to mask dict's `sw x sh` instead of stretching 1728 cols into `sw`.
            let mut gray = vec![KEEP; sw * sh];
            for y in 0..sh {
                for x in 0..sw {
                    let bit = if y < rows && x < cols {
                        let byte = packed.get(y * row_bytes + x / 8).copied().unwrap_or(if default_bit == 1 { 0xFF } else { 0x00 });
                        (byte >> (7 - (x % 8))) & 1
                    } else {
                        default_bit
                    };
                    gray[y * sw + x] = to_alpha(if bit == 1 { 255 } else { 0 });
                }
            }
            return Some(gray);
        }
        image_warn!("mask /SMask or /Mask: CCITT {}x{} decode failed - leaving the image unmasked", sw, sh);
        return None;
    }
    if has_dct {
        // NOT `stream_data`: that is lopdf's decoder, which implements only
        // Flate/LZW/ASCII85 and returns Err for DCTDecode — and `stream_data` maps that
        // Err to an EMPTY Vec whenever a /Filter is present. So every DCT-compressed
        // /SMask decoded to nothing, fell through to the generic unpack path below,
        // read absent bytes as sample 0, and produced alpha 0 for every pixel: the base
        // image became completely invisible. A JPEG soft mask beside a JPEG image is the
        // commonest /SMask there is, so this hid whole photographs. `stream_data_with_doc`
        // passes image codecs through untouched and unwraps any Ascii/Flate wrapper.
        let raw = stream_data_with_doc(doc, s);
        if let Some((jw, jh, gray)) = decode_jpeg_gray(&raw) {
            let fitted = fit(gray, jw as usize, jh as usize);
            return Some(fitted.into_iter().map(to_alpha).collect());
        }
        if let Some((jw, jh, rgba)) = decode_jpeg_rgba(&raw) {
            let gray: Vec<u8> = rgba.chunks(4).map(|c| c[0]).collect();
            let fitted = fit(gray, jw as usize, jh as usize);
            return Some(fitted.into_iter().map(to_alpha).collect());
        }
        image_warn!(
            "mask /SMask or /Mask: DCT {}x{} decode failed ({} bytes) - leaving the image unmasked",
            sw, sh, raw.len()
        );
        return None;
    }
    if has_jpx {
        // Same reasoning as the DCT branch: use the project's chain so an
        // Ascii85/Flate-wrapped JPX codestream is unwrapped first.
        let raw = stream_data_with_doc(doc, s);
        if let Some((jw, jh, rgba)) = jp2::decode(&raw) {
            let gray: Vec<u8> = rgba.chunks(4).map(|c| c[0]).collect();
            let fitted = fit(gray, jw as usize, jh as usize);
            return Some(fitted.into_iter().map(to_alpha).collect());
        }
        image_warn!(
            "mask /SMask or /Mask: JPX {}x{} decode failed ({} bytes) - leaving the image unmasked",
            sw, sh, raw.len()
        );
        return None;
    }
    // Plain bit path (1-bit masks without compression). The raw bit IS the DeviceGray
    // sample: 1 = white. Mapping bit 1 to black here inverted every uncompressed
    // 1-bit /SMask, making the image opaque exactly where it should have been clear.
    let data = stream_data_with_doc(doc, s);
    // No bytes at all means no mask. Falling through with an empty buffer made the
    // unpacker read every sample as 0, which for a /SMask is alpha 0 — an undecodable
    // mask deleted the whole image. `None` here leaves the base image unmasked, which
    // is wrong in a way you can see and fix rather than wrong by omission.
    if data.is_empty() {
        image_warn!(
            "mask stream {}x{} (bpc {}) decoded to 0 bytes - leaving the image unmasked",
            sw, sh, sbpc
        );
        return None;
    }
    if sbpc == 1 {
        let row_bytes = sw.div_ceil(8);
        let mut gray = vec![KEEP; sw * sh];
        for y in 0..sh {
            for x in 0..sw {
                if y * row_bytes + x / 8 >= data.len() {
                    break;
                }
                let byte = data[y * row_bytes + x / 8];
                let bit = (byte >> (7 - (x % 8))) & 1;
                gray[y * sw + x] = to_alpha(if bit == 1 { 255 } else { 0 });
            }
        }
        return Some(gray);
    }
    // Generic low-BPC unpack path: >=2 bpc is a gray ramp, so the sample value maps
    // onto alpha through the same `to_alpha` as the one-bit paths.
    let unpacked = unpack_samples_to_bytes(&data, sw, sh, 1, sbpc).or_else(|| {
        let bpp = sbpc as usize;
        let row_bits = sw * bpp;
        let row_bytes = row_bits.div_ceil(8);
        let mut gray = vec![255u8; sw * sh];
        for y in 0..sh {
            let base = y * row_bytes;
            if base + row_bytes > data.len() {
                break;
            }
            for x in 0..sw {
                gray[y * sw + x] = data.get(base + x).copied().unwrap_or(255);
            }
        }
        Some(gray)
    })?;
    Some(unpacked.into_iter().map(to_alpha).collect())
}

/// Decode a mask stream, decimating via `decimation_step` if its pixel count
/// exceeds `MAX_IMAGE_PIXELS` rather than dropping oversized masks outright.
fn decode_mask_stream_gray_bounded(
    doc: &Document,
    s: &lopdf::Stream,
    sw: usize,
    sh: usize,
    pol: MaskPolarity,
) -> Option<(usize, usize, Vec<u8>)> {
    let step = decimation_step(sw as u32, sh as u32);
    if step == 1 {
        let g = decode_mask_stream_gray(doc, s, sw, sh, pol)?;
        return Some((sw, sh, g));
    }
    let dw = sw.div_ceil(step);
    let dh = sh.div_ceil(step);
    // For uncompressed / Flate / LZW / etc. raw masks, unpack decimated directly so
    // we never allocate >MAX_IMAGE_PIXELS.
    let specs = filters::filter_specs_from_dict(doc, &s.dict);
    let has_codec = specs.iter().any(|(k, _)| {
        matches!(
            k,
            filters::FilterKind::Ccitt
                | filters::FilterKind::Jbig2
                | filters::FilterKind::Dct
                | filters::FilterKind::Jpx
        )
    });
    let to_alpha = |sample: u8| -> u8 {
        match pol {
            MaskPolarity::GrayLuminance => sample,
            MaskPolarity::StencilMaskedIf1 => 255 - sample,
        }
    };
    if !has_codec {
        let sbpc = s
            .dict
            .get(b"BitsPerComponent")
            .ok()
            .and_then(|o| deref(doc, o))
            .and_then(num)
            .unwrap_or(1.0) as u32;
        let data = stream_data_with_doc(doc, s);
        if data.is_empty() {
            return None;
        }
        let (ow, oh, unpacked) = unpack_samples_decimated(&data, sw, sh, 1, sbpc, step)?;
        return Some((ow, oh, unpacked.into_iter().map(to_alpha).collect()));
    }
    // For codec masks (JBIG2/DCT/JPX already decimate internally; CCITT is 1-bit packed).
    let full = decode_mask_stream_gray(doc, s, dw, dh, pol)?;
    Some((dw, dh, full))
}

/// Apply an affine `/Decode [dmin dmax]` array to an 8-bit `/SMask` buffer.
fn apply_smask_decode(doc: &Document, s_dict: &lopdf::Dictionary, gray: &mut [u8]) {
    let Some(Object::Array(a)) = s_dict.get(b"Decode").ok().and_then(|o| deref(doc, o)) else {
        return;
    };
    if a.len() < 2 {
        return;
    }
    let Some(dmin) = deref(doc, &a[0]).and_then(num) else { return };
    let Some(dmax) = deref(doc, &a[1]).and_then(num) else { return };
    if (dmin - 0.0).abs() <= 1e-9 && (dmax - 1.0).abs() <= 1e-9 {
        return;
    }
    for v in gray.iter_mut() {
        let mapped = (dmin + (*v as f64 / 255.0) * (dmax - dmin)).clamp(0.0, 1.0);
        *v = (mapped * 255.0).round() as u8;
    }
}

/// Decode an explicit stencil `/Mask` stream at its own (bounded) native resolution.
pub(crate) fn read_explicit_mask_native(
    doc: &Document,
    dict: &lopdf::Dictionary,
) -> Option<(u32, u32, Vec<u8>)> {
    let m = dict.get(b"Mask").ok().and_then(|o| deref(doc, o))?;
    let s = match m {
        Object::Stream(s) => s,
        _ => return None,
    };
    if !dict_true(doc, &s.dict, b"ImageMask") {
        image_warn!("/Mask stream is not an /ImageMask - mask ignored, image left unmasked");
        return None;
    }
    let sw = s.dict.get(b"Width").ok().and_then(|o| deref(doc, o)).and_then(num)? as usize;
    let sh = s.dict.get(b"Height").ok().and_then(|o| deref(doc, o)).and_then(num)? as usize;
    if sw == 0 || sh == 0 || sw > 20000 || sh > 20000 {
        image_warn!("/Mask stream {}x{} outside 1..20000 - mask ignored", sw, sh);
        return None;
    }
    let invert = matches!(
        s.dict.get(b"Decode").ok().and_then(|o| deref(doc, o)),
        Some(Object::Array(a)) if a.first().and_then(|o| deref(doc, o)).and_then(num) == Some(1.0)
    );
    let (ow, oh, mut mask_alpha) =
        decode_mask_stream_gray_bounded(doc, s, sw, sh, MaskPolarity::StencilMaskedIf1)?;
    if invert {
        for v in mask_alpha.iter_mut() {
            *v = 255 - *v;
        }
    }
    Some((ow as u32, oh as u32, mask_alpha))
}

/// Decode an explicit stencil `/Mask` image resampled to `w x h` using nearest-neighbor
/// so 1-bit stencil masks stay crisp without translucent fringes.
#[allow(dead_code)]
pub(crate) fn read_explicit_mask(doc: &Document, dict: &lopdf::Dictionary, w: u32, h: u32) -> Option<Vec<u8>> {
    let (sw, sh, mask_alpha) = read_explicit_mask_native(doc, dict)?;
    let (sw, sh, w_us, h_us) = (sw as usize, sh as usize, w as usize, h as usize);
    if sw == w_us && sh == h_us {
        return Some(mask_alpha);
    }
    Some(resample_mask_nearest(&mask_alpha, sw, sh, w_us, h_us))
}

