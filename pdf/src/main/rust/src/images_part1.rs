/// Whether a colorspace requires the full `eval_cs_to_rgb` path (vs the fast
/// `comps_to_rgb` device path which is equivalent for plain RGB/Gray/CMYK).
fn cs_needs_eval(k: &CsKind) -> bool {
    match k {
        CsKind::DeviceGray | CsKind::DeviceRGB | CsKind::DeviceCMYK | CsKind::Pattern { .. } => false,
        CsKind::ICCBased { alt, icc, .. } => {
            icc.is_some() || alt.as_ref().map(|a| cs_needs_eval(a)).unwrap_or(false)
        }
        CsKind::Lab { .. }
        | CsKind::Separation { .. }
        | CsKind::DeviceN { .. }
        | CsKind::CalRGB { .. }
        | CsKind::CalGray { .. }
        | CsKind::Indexed { .. } => true,
    }
}

/// Parse an image dictionary's `/ColorSpace` (or inline `/CS`), honoring direct-array
/// named entries in `resources` when provided as well as `cs_resources`.
fn parse_image_cs(
    doc: &Document,
    dict: &lopdf::Dictionary,
    resources: Option<&lopdf::Dictionary>,
    cs_resources: &HashMap<Vec<u8>, ObjectId>,
) -> Option<CsKind> {
    let cs_obj = dict.get(b"ColorSpace").or_else(|_| dict.get(b"CS")).ok()?;
    if resources.is_some() {
        parse_named_cs(doc, cs_obj, resources, cs_resources)
    } else {
        parse_cs_kind(doc, Some(cs_obj), cs_resources)
    }
}

/// True when the image has an explicit `/Decode` (or inline `/D`) array whose
/// bounds differ from the default `[0 1]` per component (or Lab's default range).
fn has_non_default_decode(
    doc: &Document,
    dict: &lopdf::Dictionary,
    cs_kind: Option<&CsKind>,
    ncomp: usize,
) -> bool {
    let Some(Object::Array(a)) = dict
        .get(b"Decode")
        .or_else(|_| dict.get(b"D"))
        .ok()
        .and_then(|o| deref(doc, o))
    else {
        return false;
    };
    if a.len() < ncomp * 2 || ncomp == 0 {
        return false;
    }
    let defaults = match cs_kind {
        Some(k) => default_decode_for(k, ncomp),
        None => vec![(0.0, 1.0); ncomp],
    };
    (0..ncomp).any(|c| {
        let Some(dmin) = deref(doc, &a[c * 2]).and_then(num) else { return false };
        let Some(dmax) = deref(doc, &a[c * 2 + 1]).and_then(num) else { return false };
        let (def_min, def_max) = defaults.get(c).copied().unwrap_or((0.0, 1.0));
        (dmin - def_min).abs() > 1e-6 || (dmax - def_max).abs() > 1e-6
    })
}

/// Default `/Decode` ranges per component for a colorspace (used when the image
/// has no explicit `/Decode`). Lab uses [0,100] for L and its a*/b* ranges.
fn default_decode_for(k: &CsKind, ncomp: usize) -> Vec<(f64, f64)> {
    match k {
        CsKind::Lab { range, .. } => vec![
            (0.0, 100.0),
            (range[0][0], range[0][1]),
            (range[1][0], range[1][1]),
        ],
        _ => vec![(0.0, 1.0); ncomp.max(1)],
    }
}

/// Convert full-precision unpacked integer samples (`0..=max_val`, w*h*ncomp)
/// into RGBA using the image's full `/ColorSpace` and `/Decode` array, preserving
/// 12-bit and 16-bit sample precision before `/Decode` and `ColorSpace` evaluation.
#[allow(clippy::too_many_arguments)]
fn image_samples_u16_to_rgba(
    doc: &Document,
    dict: &lopdf::Dictionary,
    resources: Option<&lopdf::Dictionary>,
    cs_resources: &HashMap<Vec<u8>, ObjectId>,
    raw_comps: &[u16],
    wh: (usize, usize),
    ncomp: usize,
    bpc: u32,
    max_val: u32,
    fallback_cs: Option<CsKind>,
) -> Vec<u8> {
    let (w, h) = wh;
    let mut rgba = vec![0u8; w * h * 4];
    let cs_kind = parse_image_cs(doc, dict, resources, cs_resources).or(fallback_cs);
    let max_f = max_val.max(1) as f64;

    let decode_arr: Vec<f64> = dict
        .get(b"Decode")
        .or_else(|_| dict.get(b"D"))
        .ok()
        .and_then(|o| deref(doc, o))
        .and_then(|o| o.as_array().ok())
        .map(|a| a.iter().filter_map(|o| deref(doc, o).and_then(num)).collect())
        .unwrap_or_default();

    let put = |rgba: &mut [u8], idx: usize, argb: u32| {
        rgba[idx] = ((argb >> 16) & 0xFF) as u8;
        rgba[idx + 1] = ((argb >> 8) & 0xFF) as u8;
        rgba[idx + 2] = (argb & 0xFF) as u8;
        rgba[idx + 3] = ((argb >> 24) & 0xFF) as u8;
    };

    let kind = match cs_kind {
        Some(k) if cs_needs_eval(&k) => k,
        other => {
            // Fast device path with full 12/16-bit precision through /Decode.
            let has_decode = decode_arr.len() >= ncomp * 2
                && (0..ncomp).any(|c| {
                    decode_arr[c * 2] != 0.0 || (decode_arr[c * 2 + 1] - 1.0).abs() > 1e-9
                });
            let is_cmyk = matches!(other, Some(CsKind::DeviceCMYK)) || ncomp == 4;
            for i in 0..w * h {
                let base = i * ncomp;
                if base + ncomp > raw_comps.len() {
                    continue;
                }
                let sample_f = |c: usize| -> f64 {
                    let v = raw_comps[base + c] as f64 / max_f;
                    if has_decode {
                        let dmin = decode_arr[c * 2];
                        let dmax = decode_arr[c * 2 + 1];
                        (dmin + v * (dmax - dmin)).clamp(0.0, 1.0)
                    } else {
                        v.clamp(0.0, 1.0)
                    }
                };
                let (r, g, b) = if is_cmyk && ncomp >= 4 {
                    cmyk_to_rgb_u8(sample_f(0), sample_f(1), sample_f(2), sample_f(3))
                } else if ncomp == 3 {
                    (
                        (sample_f(0) * 255.0).round() as u8,
                        (sample_f(1) * 255.0).round() as u8,
                        (sample_f(2) * 255.0).round() as u8,
                    )
                } else {
                    let v = (sample_f(0) * 255.0).round() as u8;
                    (v, v, v)
                };
                let idx = i * 4;
                rgba[idx] = r;
                rgba[idx + 1] = g;
                rgba[idx + 2] = b;
                rgba[idx + 3] = 255;
            }
            return rgba;
        }
    };

    // Indexed: build a palette LUT over the base colorspace.
    if let CsKind::Indexed { base, lookup, base_ncomp, hival: declared_hival } = &kind {
        let bn = (*base_ncomp as usize).max(1);
        let maxidx = if bpc >= 8 { max_val as usize } else { ((1usize << bpc) - 1).max(1) };
        if lookup.len() < bn {
            image_warn!("Indexed palette empty ({} bytes, {} per entry) - image dropped", lookup.len(), bn);
            return rgba;
        }
        // §8.6.6.3: hival is 0..=255; short non-empty tables zero-pad missing entries.
        let hival = (*declared_hival as usize).min(255);
        let base_ranges = cs_kind_default_decode(base);
        let mut palette = vec![0xFF00_0000u32; hival + 1];
        for (i, slot) in palette.iter_mut().enumerate() {
            let off = i * bn;
            let comps: Vec<f64> = (0..bn)
                .map(|c| {
                    let b = lookup.get(off + c).copied().unwrap_or(0);
                    let (lo, hi) = base_ranges.get(c).copied().unwrap_or((0.0, 1.0));
                    lo + (b as f64 / 255.0) * (hi - lo)
                })
                .collect();
            if let Some(argb) = eval_cs_to_rgb(doc, base, &comps, cs_resources) {
                *slot = argb;
            }
        }
        for i in 0..w * h {
            let raw = raw_comps.get(i * ncomp).copied().unwrap_or(0) as usize;
            let index = if decode_arr.len() >= 2 && maxidx > 0 {
                let (dmin, dmax) = (decode_arr[0], decode_arr[1]);
                let mapped = dmin + (raw as f64 / maxidx as f64) * (dmax - dmin);
                mapped.round().clamp(0.0, hival as f64) as usize
            } else {
                raw
            };
            let argb = palette.get(index.min(hival)).copied().unwrap_or(0xFF00_0000);
            put(&mut rgba, i * 4, argb);
        }
        return rgba;
    }

    let default_decode = default_decode_for(&kind, ncomp);
    let comp_range = |i: usize| -> (f64, f64) {
        if decode_arr.len() >= (i + 1) * 2 {
            (decode_arr[i * 2], decode_arr[i * 2 + 1])
        } else {
            default_decode.get(i).copied().unwrap_or((0.0, 1.0))
        }
    };

    // Single-component spaces with <=8-bit samples: fast LUT.
    if ncomp == 1 && max_val <= 255 {
        let (lo, hi) = comp_range(0);
        let lut_len = (max_val as usize) + 1;
        let mut lut = vec![0xFF00_0000u32; lut_len];
        for (v, slot) in lut.iter_mut().enumerate() {
            let comp = lo + (v as f64 / max_f) * (hi - lo);
            if let Some(argb) = eval_cs_to_rgb(doc, &kind, &[comp], cs_resources) {
                *slot = argb;
            }
        }
        for i in 0..w * h {
            let raw = (raw_comps.get(i).copied().unwrap_or(0) as usize).min(lut_len - 1);
            put(&mut rgba, i * 4, lut[raw]);
        }
        return rgba;
    }

    // General per-pixel evaluation with full 12/16-bit precision.
    let mut comps = vec![0.0f64; ncomp];
    for i in 0..w * h {
        let base = i * ncomp;
        let idx = i * 4;
        if base + ncomp <= raw_comps.len() {
            for (c, slot) in comps.iter_mut().enumerate() {
                let (lo, hi) = comp_range(c);
                *slot = lo + (raw_comps[base + c] as f64 / max_f) * (hi - lo);
            }
            if let Some(argb) = eval_cs_to_rgb(doc, &kind, &comps, cs_resources) {
                put(&mut rgba, idx, argb);
            } else {
                let tmp: Vec<u8> = (0..ncomp)
                    .map(|c| ((raw_comps[base + c] as f64 / max_f) * 255.0).round().clamp(0.0, 255.0) as u8)
                    .collect();
                let (r, g, b) = comps_to_rgb(&tmp, ncomp as u8);
                rgba[idx] = r;
                rgba[idx + 1] = g;
                rgba[idx + 2] = b;
                rgba[idx + 3] = 255;
            }
        }
    }
    rgba
}

/// Convert unpacked 8-bit component bytes (w*h*ncomp, each 0..=255) into RGBA.
/// Retained for existing callers/tests; delegates to [`image_samples_u16_to_rgba`].
#[allow(dead_code)]
fn image_samples_to_rgba(
    doc: &Document,
    dict: &lopdf::Dictionary,
    cs_resources: &HashMap<Vec<u8>, ObjectId>,
    decoded_comps: &[u8],
    wh: (usize, usize),
    ncomp: usize,
    bpc: u32,
) -> Vec<u8> {
    let max_val = if bpc >= 8 { 255u32 } else { ((1u32 << bpc) - 1).max(1) };
    let raw: Vec<u16> = if bpc >= 8 {
        decoded_comps.iter().map(|&b| b as u16).collect()
    } else {
        decoded_comps.iter().map(|&b| ((b as u32 * max_val + 127) / 255) as u16).collect()
    };
    image_samples_u16_to_rgba(doc, dict, None, cs_resources, &raw, wh, ncomp, bpc, max_val, None)
}

/// Turn a decoded 1-bit codec raster (black-on-white RGBA) into a stencil: dark
/// pixels are painted with `fill_argb` (honoring its alpha, so `/Separation /None`
/// paints transparent instead of opaque black), light pixels become transparent.
/// `invert` swaps the sense (for `/Decode [1 0]`).
fn stencilize(rgba: &mut [u8], fill_argb: u32, invert: bool) {
    let fa = ((fill_argb >> 24) & 0xFF) as u8;
    let fr = ((fill_argb >> 16) & 0xFF) as u8;
    let fg = ((fill_argb >> 8) & 0xFF) as u8;
    let fb = (fill_argb & 0xFF) as u8;
    for px in rgba.chunks_exact_mut(4) {
        if px[3] == 0 {
            continue;
        }
        let luma = (px[0] as u32 * 299 + px[1] as u32 * 587 + px[2] as u32 * 114) / 1000;
        let paint = if invert { luma >= 128 } else { luma < 128 };
        if paint {
            px[0] = fr; px[1] = fg; px[2] = fb; px[3] = fa;
        } else {
            px[3] = 0;
        }
    }
}

/// Invert the colour channels of an RGBA buffer, leaving alpha alone. Used where a
/// codec hands back finished RGB and the image dictionary's `/Decode [1 0]` (§8.9.5.2)
/// still has to be honoured.
#[allow(dead_code)]
fn invert_rgb(rgba: &mut [u8]) {
    for px in rgba.chunks_exact_mut(4) {
        px[0] = 255 - px[0];
        px[1] = 255 - px[1];
        px[2] = 255 - px[2];
    }
}

/// True when the image dictionary's `/Decode` is the fully inverted form `[1 0]`
/// repeated once per component.
///
/// §8.9.5.2 Table 89 puts `/Decode` on the image XObject dictionary and scopes it to
/// no particular filter, so it applies to DCTDecode too — but the JPEG passthrough
/// hands raw codestream bytes to the platform decoder, which cannot apply it. Only
/// this one array shape is detected: it is the form prepress and Distiller output
/// carries (`[1 0 1 0 1 0 1 0]` on CMYK JPEGs), and it is exactly the per-component
/// complement, so it can be honoured by inverting samples inside the codec decode
/// without building a general `Dmin + v(Dmax-Dmin)` mapping there. Any other array
/// keeps the existing passthrough.
///
/// Indexed and Lab are excluded: their `/Decode` operates on a palette index range
/// and on L*a*b* ranges respectively, so `1 - v` is not the complement there.
#[allow(dead_code)]
fn decode_array_is_inverted(
    doc: &Document,
    dict: &Dictionary,
    ncomp: usize,
    cs_resources: &HashMap<Vec<u8>, ObjectId>,
) -> bool {
    if ncomp == 0 {
        return false;
    }
    let Some(Object::Array(a)) = dict
        .get(b"Decode")
        .or_else(|_| dict.get(b"D"))
        .ok()
        .and_then(|o| deref(doc, o))
    else {
        return false;
    };
    let inverted = a.len() >= ncomp * 2
        && (0..ncomp).all(|c| {
            deref(doc, &a[c * 2]).and_then(num) == Some(1.0)
                && deref(doc, &a[c * 2 + 1]).and_then(num) == Some(0.0)
        });
    if !inverted {
        return false;
    }
    let cs = dict
        .get(b"ColorSpace")
        .or_else(|_| dict.get(b"CS"))
        .ok()
        .and_then(|o| parse_cs_kind(doc, Some(o), cs_resources));
    !matches!(cs, Some(CsKind::Indexed { .. }) | Some(CsKind::Lab { .. }))
}

/// Per-axis decimation factor that brings `w * h` inside `MAX_IMAGE_PIXELS`.
///
/// Returns 1 whenever the image already fits, which is all but a handful of images, so
/// the sampling loops that use it are unchanged for the common case. An oversized image
/// is DECIMATED rather than dropped: a 300 dpi A0 engineering scan is 9933 x 14043 =
/// 139 Mpx, which is legal, common, and was rendering as nothing at all.
fn decimation_step(w: u32, h: u32) -> usize {
    let px = (w as usize).saturating_mul(h as usize);
    let mut s = 1usize;
    while s < 64 && px / (s * s) > MAX_IMAGE_PIXELS {
        s += 1;
    }
    s
}
