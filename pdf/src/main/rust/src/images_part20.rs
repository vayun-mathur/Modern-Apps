// Mask resampling, RGBA upsampling, `/Matte` color-space conversion, and
// unified `/SMask` + `/Mask` + `/Matte` composition. Included from `images.rs`.

fn resample_mask_nearest(src: &[u8], sw: usize, sh: usize, tw: usize, th: usize) -> Vec<u8> {
    if sw == 0 || sh == 0 || tw == 0 || th == 0 {
        return vec![255u8; tw * th];
    }
    let mut out = vec![255u8; tw * th];
    for y in 0..th {
        let sy = (y * sh / th).min(sh - 1);
        for x in 0..tw {
            let sx = (x * sw / tw).min(sw - 1);
            out[y * tw + x] = src.get(sy * sw + sx).copied().unwrap_or(255);
        }
    }
    out
}

fn resample_mask_bilinear(src: &[u8], sw: usize, sh: usize, tw: usize, th: usize) -> Vec<u8> {
    if sw == tw && sh == th {
        return src.to_vec();
    }
    let mut alpha = vec![255u8; tw * th];
    for y in 0..th {
        let sy = if th > 1 {
            ((y as f64 + 0.5) * sh as f64 / th as f64 - 0.5).clamp(0.0, (sh - 1) as f64)
        } else {
            0.0
        };
        for x in 0..tw {
            let sx = if tw > 1 {
                ((x as f64 + 0.5) * sw as f64 / tw as f64 - 0.5).clamp(0.0, (sw - 1) as f64)
            } else {
                0.0
            };
            alpha[y * tw + x] = bilinear_mask_sample(src, sw, sh, sx, sy);
        }
    }
    alpha
}

/// Resample an RGBA8888 base image from `(sw, sh)` to `(tw, th)` (used when a
/// higher-resolution `/SMask` or explicit `/Mask` requires upsampling the base).
fn resample_rgba(src: &[u8], sw: usize, sh: usize, tw: usize, th: usize, smooth: bool) -> Vec<u8> {
    if sw == tw && sh == th {
        return src.to_vec();
    }
    if sw == 0 || sh == 0 || tw == 0 || th == 0 {
        return vec![0u8; tw * th * 4];
    }
    let mut out = vec![0u8; tw * th * 4];
    if !smooth || (sw == 1 && sh == 1) {
        for y in 0..th {
            let sy = (y * sh / th).min(sh - 1);
            for x in 0..tw {
                let sx = (x * sw / tw).min(sw - 1);
                let si = (sy * sw + sx) * 4;
                let di = (y * tw + x) * 4;
                if si + 4 <= src.len() {
                    out[di..di + 4].copy_from_slice(&src[si..si + 4]);
                }
            }
        }
        return out;
    }
    for y in 0..th {
        let fy_full = ((y as f64 + 0.5) * sh as f64 / th as f64 - 0.5).clamp(0.0, (sh - 1) as f64);
        let y0 = fy_full.floor() as usize;
        let y1 = (y0 + 1).min(sh - 1);
        let fy = fy_full - y0 as f64;
        for x in 0..tw {
            let fx_full = ((x as f64 + 0.5) * sw as f64 / tw as f64 - 0.5).clamp(0.0, (sw - 1) as f64);
            let x0 = fx_full.floor() as usize;
            let x1 = (x0 + 1).min(sw - 1);
            let fx = fx_full - x0 as f64;
            let i00 = (y0 * sw + x0) * 4;
            let i10 = (y0 * sw + x1) * 4;
            let i01 = (y1 * sw + x0) * 4;
            let i11 = (y1 * sw + x1) * 4;
            let di = (y * tw + x) * 4;
            for ch in 0..4 {
                let s00 = src.get(i00 + ch).copied().unwrap_or(0) as f64;
                let s10 = src.get(i10 + ch).copied().unwrap_or(0) as f64;
                let s01 = src.get(i01 + ch).copied().unwrap_or(0) as f64;
                let s11 = src.get(i11 + ch).copied().unwrap_or(0) as f64;
                let top = s00 * (1.0 - fx) + s10 * fx;
                let bot = s01 * (1.0 - fx) + s11 * fx;
                out[di + ch] = (top * (1.0 - fy) + bot * fy).round().clamp(0.0, 255.0) as u8;
            }
        }
    }
    out
}

fn eval_matte_comps(
    doc: &Document,
    dict: &lopdf::Dictionary,
    resources: Option<&lopdf::Dictionary>,
    cs_resources: &HashMap<Vec<u8>, ObjectId>,
    comps: &[f64],
) -> Option<[f64; 3]> {
    if comps.is_empty() {
        return None;
    }
    if let Some(cs) = parse_image_cs(doc, dict, resources, cs_resources) {
        if let Some(argb) = eval_cs_to_rgb(doc, &cs, comps, cs_resources) {
            return Some([
                ((argb >> 16) & 0xFF) as f64 / 255.0,
                ((argb >> 8) & 0xFF) as f64 / 255.0,
                (argb & 0xFF) as f64 / 255.0,
            ]);
        }
    }
    match comps.len() {
        1 => Some([comps[0], comps[0], comps[0]]),
        3 => Some([comps[0], comps[1], comps[2]]),
        4 => {
            let (r, g, b) = cmyk_to_rgb_u8(comps[0], comps[1], comps[2], comps[3]);
            Some([r as f64 / 255.0, g as f64 / 255.0, b as f64 / 255.0])
        }
        _ => None,
    }
}

/// Read an SMask `/Matte` color as an RGB triple (0..1), evaluating it in the
/// base image's `/ColorSpace` (per PDF §11.6.5.3 & pdf.js `image.js:747`).
pub(crate) fn read_matte_with_cs(
    doc: &Document,
    dict: &lopdf::Dictionary,
    resources: Option<&lopdf::Dictionary>,
    cs_resources: &HashMap<Vec<u8>, ObjectId>,
) -> Option<[f64; 3]> {
    let sm = dict.get(b"SMask").ok().and_then(|o| deref(doc, o))?;
    let smd = match &sm {
        Object::Stream(s) => &s.dict,
        Object::Dictionary(d) => d,
        _ => return None,
    };
    let arr = smd.get(b"Matte").ok().and_then(|o| deref(doc, o))?;
    let comps: Vec<f64> = arr
        .as_array()
        .ok()?
        .iter()
        .filter_map(|o| deref(doc, o).and_then(num))
        .collect();
    eval_matte_comps(doc, dict, resources, cs_resources, &comps)
}

#[allow(dead_code)]
pub(crate) fn read_matte(doc: &Document, dict: &lopdf::Dictionary) -> Option<[f64; 3]> {
    read_matte_with_cs(doc, dict, None, &HashMap::new())
}

/// Read a `/Matte` array directly from `dict` (used by JPX `/SMaskInData 2`).
pub(crate) fn read_direct_matte_with_cs(
    doc: &Document,
    dict: &lopdf::Dictionary,
    resources: Option<&lopdf::Dictionary>,
    cs_resources: &HashMap<Vec<u8>, ObjectId>,
) -> Option<[f64; 3]> {
    let arr = dict.get(b"Matte").ok().and_then(|o| deref(doc, o))?;
    let comps: Vec<f64> = arr
        .as_array()
        .ok()?
        .iter()
        .filter_map(|o| deref(doc, o).and_then(num))
        .collect();
    eval_matte_comps(doc, dict, resources, cs_resources, &comps)
}

/// Un-premultiply an RGBA buffer premultiplied against `/Matte`: `c = matte + (c' - matte) / alpha`.
pub(crate) fn apply_matte(rgba: &mut [u8], matte: [f64; 3]) {
    let m = [matte[0] * 255.0, matte[1] * 255.0, matte[2] * 255.0];
    for px in rgba.chunks_exact_mut(4) {
        let a = px[3] as f64 / 255.0;
        if a <= 0.0 { continue; }
        for ch in 0..3 {
            let cp = px[ch] as f64;
            let un = m[ch] + (cp - m[ch]) / a;
            px[ch] = un.round().clamp(0.0, 255.0) as u8;
        }
    }
}

/// Decode an image's `/SMask` at its own (bounded) native resolution.
pub(crate) fn read_smask_native(
    doc: &Document,
    dict: &lopdf::Dictionary,
    fallback_w: u32,
    fallback_h: u32,
) -> Option<(u32, u32, Vec<u8>)> {
    let sm = dict.get(b"SMask").ok().and_then(|o| deref(doc, o))?;
    let s = match sm {
        Object::Stream(s) => s,
        _ => return None,
    };
    let sw = s.dict.get(b"Width").ok().and_then(|o| deref(doc, o)).and_then(num).unwrap_or(fallback_w as f64) as usize;
    let sh = s.dict.get(b"Height").ok().and_then(|o| deref(doc, o)).and_then(num).unwrap_or(fallback_h as f64) as usize;
    if sw == 0 || sh == 0 || sw > 20000 || sh > 20000 {
        image_warn!("/SMask stream {}x{} outside 1..20000 - mask ignored", sw, sh);
        return None;
    }
    let (ow, oh, mut gray) =
        decode_mask_stream_gray_bounded(doc, s, sw, sh, MaskPolarity::GrayLuminance)?;
    apply_smask_decode(doc, &s.dict, &mut gray);
    Some((ow as u32, oh as u32, gray))
}

#[allow(dead_code)]
pub(crate) fn read_smask(doc: &Document, dict: &lopdf::Dictionary, w: u32, h: u32) -> Option<Vec<u8>> {
    let (sw, sh, gray) = read_smask_native(doc, dict, w, h)?;
    let (sw, sh, w_us, h_us) = (sw as usize, sh as usize, w as usize, h as usize);
    if sw == w_us && sh == h_us {
        return Some(gray);
    }
    Some(resample_mask_bilinear(&gray, sw, sh, w_us, h_us))
}

fn combined_mask_dims(bw: u32, bh: u32, mw: u32, mh: u32) -> (usize, usize) {
    let mut tw = (bw.max(mw) as usize).max(1);
    let mut th = (bh.max(mh) as usize).max(1);
    if tw.saturating_mul(th) > MAX_IMAGE_PIXELS {
        let s = (MAX_IMAGE_PIXELS as f64 / (tw as f64 * th as f64)).sqrt();
        tw = ((tw as f64 * s).floor() as usize).max(1);
        th = ((th as f64 * s).floor() as usize).max(1);
    }
    (tw, th)
}

/// Unified `/SMask`, `/Matte`, and explicit stencil `/Mask` compositor.
#[allow(clippy::too_many_arguments)]
pub(crate) fn apply_masks_and_matte(
    doc: &Document,
    dict: &lopdf::Dictionary,
    resources: Option<&lopdf::Dictionary>,
    cs_resources: &HashMap<Vec<u8>, ObjectId>,
    w: u32,
    h: u32,
    mut rgba: Vec<u8>,
    bilevel_base: bool,
) -> (u32, u32, Vec<u8>) {
    if let Some((sw, sh, gray)) = read_smask_native(doc, dict, w, h) {
        let (tw, th) = combined_mask_dims(w, h, sw, sh);
        if tw != w as usize || th != h as usize {
            rgba = resample_rgba(&rgba, w as usize, h as usize, tw, th, !bilevel_base);
        }
        let alpha = if sw as usize == tw && sh as usize == th {
            gray
        } else {
            resample_mask_bilinear(&gray, sw as usize, sh as usize, tw, th)
        };
        apply_smask(&mut rgba, &Some(alpha));
        if let Some(matte) = read_matte_with_cs(doc, dict, resources, cs_resources) {
            apply_matte(&mut rgba, matte);
        }
        return (tw as u32, th as u32, rgba);
    }
    if let Some((mw, mh, mask_alpha)) = read_explicit_mask_native(doc, dict) {
        let (tw, th) = combined_mask_dims(w, h, mw, mh);
        if tw != w as usize || th != h as usize {
            rgba = resample_rgba(&rgba, w as usize, h as usize, tw, th, !bilevel_base);
        }
        let alpha = if mw as usize == tw && mh as usize == th {
            mask_alpha
        } else {
            resample_mask_nearest(&mask_alpha, mw as usize, mh as usize, tw, th)
        };
        apply_explicit_mask(&mut rgba, &alpha);
        return (tw as u32, th as u32, rgba);
    }
    (w, h, rgba)
}
