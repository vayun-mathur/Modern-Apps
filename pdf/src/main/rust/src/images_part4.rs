#[cfg_attr(not(test), allow(dead_code))]
pub(crate) fn extract_inline_image(
    doc: &Document,
    stream: &lopdf::Stream,
    fill_argb: u32,
    cs_resources: &HashMap<Vec<u8>, ObjectId>,
) -> Option<ImageData> {
    extract_inline_image_with_resources(doc, stream, fill_argb, None, cs_resources)
}

pub(crate) fn extract_inline_image_with_resources(
    doc: &Document,
    stream: &lopdf::Stream,
    fill_argb: u32,
    resources: Option<&lopdf::Dictionary>,
    cs_resources: &HashMap<Vec<u8>, ObjectId>,
) -> Option<ImageData> {
    let mut img = extract_inline_image_inner_res(doc, stream, fill_argb, resources, cs_resources)?;
    if img.format == 0 {
        let bilevel = is_bilevel(doc, &stream.dict);
        if let Some((nw, nh, ndata)) =
            downscale_rgba(&img.data, img.w, img.h, IMAGE_DOWNSCALE_MAX_DIM, !bilevel)
        {
            img.w = nw;
            img.h = nh;
            img.data = ndata;
        }
    }
    Some(img)
}

#[allow(dead_code)]
fn extract_inline_image_inner(
    doc: &Document,
    stream: &lopdf::Stream,
    fill_argb: u32,
    cs_resources: &HashMap<Vec<u8>, ObjectId>,
) -> Option<ImageData> {
    extract_inline_image_inner_res(doc, stream, fill_argb, None, cs_resources)
}

fn extract_inline_image_inner_res(
    doc: &Document,
    stream: &lopdf::Stream,
    fill_argb: u32,
    resources: Option<&lopdf::Dictionary>,
    cs_resources: &HashMap<Vec<u8>, ObjectId>,
) -> Option<ImageData> {
    let dict = &stream.dict;
    let (Some(w), Some(h)) = (
        dict.get(b"Width").or_else(|_| dict.get(b"W")).ok().and_then(|o| deref(doc, o)).and_then(num),
        dict.get(b"Height").or_else(|_| dict.get(b"H")).ok().and_then(|o| deref(doc, o)).and_then(num),
    ) else {
        image_warn!("inline image has no usable /W or /H - dropped");
        return None;
    };
    let (w, h) = (w as u32, h as u32);
    if w == 0 || h == 0 || w > MAX_IMAGE_DIM || h > MAX_IMAGE_DIM {
        image_warn!("inline image {}x{} outside 1..{} - dropped", w, h, MAX_IMAGE_DIM);
        return None;
    }
    if (w as usize).saturating_mul(h as usize) > 4 * MAX_IMAGE_PIXELS {
        image_warn!("inline image {}x{} over 4x the {} pixel budget - dropped", w, h, MAX_IMAGE_PIXELS);
        return None;
    }

    let image_mask = dict_true(doc, dict, b"ImageMask") || dict_true(doc, dict, b"IM");
    let bpc = if image_mask {
        1
    } else {
        dict.get(b"BitsPerComponent")
            .or_else(|_| dict.get(b"BPC"))
            .ok()
            .and_then(|o| deref(doc, o))
            .and_then(num)
            .unwrap_or(8.0) as u32
    };

    let cs_obj = dict.get(b"ColorSpace").or_else(|_| dict.get(b"CS")).ok().cloned();
    let cs_kind = parse_image_cs(doc, dict, resources, cs_resources);
    let ncomp = if image_mask {
        1
    } else {
        match &cs_kind {
            Some(k) => cs_kind_image_ncomp(k),
            None => cs_obj.as_ref().map(|o| colorspace_info(doc, Some(o)).0).unwrap_or(1).clamp(1, 32),
        }
    };

    let specs = filters::filter_specs_from_dict(doc, dict);
    let Some(samples) = filters::decode_stream_chain(stream.content.clone(), &specs, doc) else {
        image_warn!("inline image {}x{}: filter chain failed to decode - dropped", w, h);
        return None;
    };

    let decode_inverts_1bit = matches!(
        dict.get(b"Decode").or_else(|_| dict.get(b"D")).ok().and_then(|o| deref(doc, o)),
        Some(Object::Array(a)) if a.first().and_then(|o| deref(doc, o)).and_then(num) == Some(1.0)
    );
    let has_smask = dict.get(b"SMask").is_ok();

    // DCT inline
    let legacy_filters = filter_names(doc, dict);
    let all_has_dct = specs.iter().any(|(k, _)| *k == filters::FilterKind::Dct)
        || legacy_filters
            .iter()
            .any(|f| f.eq_ignore_ascii_case("DCTDecode") || f.eq_ignore_ascii_case("DCT"));
    if all_has_dct {
        let stripped = strip_jpeg_leading_junk(&samples);
        let color_transform = read_dct_color_transform(doc, dict, &specs);
        if image_mask {
            if let Some((jw, jh, mut rgba)) = decode_jpeg_rgba_decoded(stripped, false) {
                stencilize(&mut rgba, fill_argb, decode_inverts_1bit);
                return Some(ImageData { w: jw, h: jh, format: 0, data: rgba });
            }
            return None;
        }
        let jpeg_ncomp = jpeg_num_components(stripped).unwrap_or(0) as usize;
        let app14 = jpeg_adobe_transform(stripped);
        let cmyk = jpeg_ncomp == 4 || app14 == Some(2) || matches!(cs_kind, Some(CsKind::DeviceCMYK));
        let cs_eval = cs_kind.as_ref().map(cs_needs_eval).unwrap_or(false);
        let non_default_decode = has_non_default_decode(doc, dict, cs_kind.as_ref(), jpeg_ncomp);
        let non_std_ct = app14.is_none()
            && ((jpeg_ncomp == 3 && color_transform == Some(0) && !jpeg_sof_is_ascii_rgb(stripped))
                || (jpeg_ncomp == 4 && color_transform == Some(1)));
        let mask_arm = has_smask || dict.get(b"Mask").is_ok();
        if mask_arm || cmyk || cs_eval || non_default_decode || non_std_ct {
            if let Some((jw, jh, nc, raw_comps, jbpc)) =
                decode_jpeg_raw_components(stripped, color_transform)
            {
                let max_val = if jbpc == 16 { 65535u32 } else { 255u32 };
                let fallback_cs = match nc {
                    1 => CsKind::DeviceGray,
                    4 => CsKind::DeviceCMYK,
                    _ => CsKind::DeviceRGB,
                };
                let mut rgba = image_samples_u16_to_rgba(
                    doc,
                    dict,
                    resources,
                    cs_resources,
                    &raw_comps,
                    (jw as usize, jh as usize),
                    nc,
                    jbpc,
                    max_val,
                    Some(fallback_cs),
                );
                if !has_smask {
                    if let Some(ranges_raw) = read_color_key_ranges_raw(doc, dict) {
                        apply_color_key_mask_u16(&mut rgba, &raw_comps, nc, &ranges_raw);
                    }
                }
                let (fw, fh, frgba) = apply_masks_and_matte(
                    doc, dict, resources, cs_resources, jw, jh, rgba, false,
                );
                return Some(ImageData { w: fw, h: fh, format: 0, data: frgba });
            }
        }
        return Some(ImageData { w, h, format: 1, data: stripped.to_vec() });
    }

    // Inline JBIG2 support.
    if specs.iter().any(|(k, _)| *k == filters::FilterKind::Jbig2) {
        let globals_bytes = jbig2_globals(doc, dict, &specs);
        if let Some((jw, jh, mut rgba)) = jbig2::decode_jbig2(&samples, globals_bytes.as_deref(), w, h) {
            if image_mask {
                stencilize(&mut rgba, fill_argb, decode_inverts_1bit);
                return Some(ImageData { w: jw, h: jh, format: 0, data: rgba });
            }
            let px_count = (jw as usize) * (jh as usize);
            let mut raw_samples = vec![1u16; px_count];
            let mut valid = vec![true; px_count];
            for i in 0..px_count {
                if rgba[i * 4 + 3] == 0 {
                    valid[i] = false;
                } else {
                    raw_samples[i] = u16::from(rgba[i * 4] >= 128);
                }
            }
            let mut out_rgba = image_samples_u16_to_rgba(
                doc, dict, resources, cs_resources, &raw_samples, (jw as usize, jh as usize),
                1, 1, 1, Some(CsKind::DeviceGray),
            );
            for (i, &v) in valid.iter().enumerate() {
                if !v { out_rgba[i * 4 + 3] = 0; }
            }
            if !has_smask {
                if let Some(ranges_raw) = read_color_key_ranges_raw(doc, dict) {
                    apply_color_key_mask_u16(&mut out_rgba, &raw_samples, 1, &ranges_raw);
                }
            }
            let (fw, fh, frgba) = apply_masks_and_matte(
                doc, dict, resources, cs_resources, jw, jh, out_rgba, true,
            );
            return Some(ImageData { w: fw, h: fh, format: 0, data: frgba });
        }
        image_warn!("inline JBIG2 {}x{} decode failed - dropped", w, h);
        return None;
    }

    // Inline JPX support.
    if specs.iter().any(|(k, _)| *k == filters::FilterKind::Jpx) {
        if let Some(jpx) = jp2::decode_raw_with_opts(&samples, jp2::JpxOpts::default()) {
            let fallback_cs = match jpx.interp {
                jp2::Interp::Gray => CsKind::DeviceGray,
                jp2::Interp::Rgb | jp2::Interp::Ycc => CsKind::DeviceRGB,
                jp2::Interp::Cmyk => CsKind::DeviceCMYK,
            };
            let mut rgba = image_samples_u16_to_rgba(
                doc, dict, resources, cs_resources, &jpx.comps, (jpx.w as usize, jpx.h as usize),
                jpx.ncolour, jpx.bpc, jpx.max_val, Some(fallback_cs),
            );
            if !has_smask {
                if let Some(ranges_raw) = read_color_key_ranges_raw(doc, dict) {
                    apply_color_key_mask_u16(&mut rgba, &jpx.comps, jpx.ncolour, &ranges_raw);
                }
            }
            let (fw, fh, frgba) = apply_masks_and_matte(
                doc, dict, resources, cs_resources, jpx.w, jpx.h, rgba, false,
            );
            return Some(ImageData { w: fw, h: fh, format: 0, data: frgba });
        }
        image_warn!("inline JPX {}x{} decode failed - dropped", w, h);
        return None;
    }

    // Inline CCITT: honor omitted /Columns vs /W (crop/pad to /W instead of dropping).
    let samples = if specs.iter().any(|(k, _)| *k == filters::FilterKind::Ccitt) {
        let params = filters::parse_ccitt_params(
            doc,
            specs
                .iter()
                .find(|(k, _)| *k == filters::FilterKind::Ccitt)
                .and_then(|(_, d)| d.as_ref()),
        );
        match decode_ccitt_for_image(&samples, w, h, &params) {
            Some((decoded_cols, decoded_rows, packed)) => {
                let dst_row_bytes = (w as usize).div_ceil(8);
                let src_row_bytes = decoded_cols.div_ceil(8);
                let white_byte: u8 = if params.black_is1 { 0x00 } else { 0xFF };
                if decoded_cols == w as usize {
                    let mut out = packed;
                    let want = dst_row_bytes.saturating_mul(h as usize);
                    if out.len() < want {
                        out.resize(want, white_byte);
                    }
                    out
                } else {
                    // Crop/pad each decoded scanline to /W pixels.
                    let mut out = vec![white_byte; dst_row_bytes.saturating_mul(h as usize)];
                    let copy_cols = (w as usize).min(decoded_cols);
                    let default_bit: u8 = if params.black_is1 { 0 } else { 1 };
                    for y in 0..(h as usize).min(decoded_rows) {
                        for x in 0..copy_cols {
                            let sb = packed.get(y * src_row_bytes + x / 8).copied().unwrap_or(white_byte);
                            let bit = (sb >> (7 - (x % 8))) & 1;
                            let mask = 1u8 << (7 - (x % 8));
                            let db = &mut out[y * dst_row_bytes + x / 8];
                            if bit == 1 { *db |= mask; } else { *db &= !mask; }
                        }
                        if default_bit == 0 {
                            for x in copy_cols..(w as usize) {
                                out[y * dst_row_bytes + x / 8] &= !(1u8 << (7 - (x % 8)));
                            }
                        }
                    }
                    out
                }
            }
            None => {
                image_warn!(
                    "inline CCITT image {}x{} decode failed (k={}, cols={}) - dropped",
                    w, h, params.k, params.columns
                );
                return None;
            }
        }
    } else {
        samples
    };

    let eff_bpc = match bpc {
        1 | 2 | 4 | 8 | 12 | 16 => bpc,
        _ => 8,
    };
    let src_row_bytes = (w as usize)
        .saturating_mul(ncomp as usize)
        .saturating_mul(eff_bpc as usize)
        .div_ceil(8);
    if samples.len() < src_row_bytes {
        image_warn!(
            "inline image {}x{}x{} at {} bpc: {} sample bytes for {} per row - unusable, dropped",
            w, h, ncomp, bpc, samples.len(), src_row_bytes
        );
        return None;
    }
    let decim_step = decimation_step(w, h);
    let (dw, dh, raw_comps) = match unpack_samples_decimated_u16(
        &samples,
        w as usize,
        h as usize,
        ncomp as usize,
        eff_bpc,
        decim_step,
    ) {
        Some(t) => t,
        None => {
            image_warn!("inline image {}x{}x{} at {} bpc could not be unpacked - dropped", w, h, ncomp, bpc);
            return None;
        }
    };
    if decim_step > 1 {
        image_warn!("inline image {}x{} decimated by {} to {}x{}", w, h, decim_step, dw, dh);
    }
    let (out_w, out_h) = (dw as u32, dh as u32);
    if image_mask {
        let invert = decode_inverts_1bit;
        let fa = ((fill_argb >> 24) & 0xFF) as u8;
        let (fr, fg, fb) = (
            ((fill_argb >> 16) & 0xFF) as u8,
            ((fill_argb >> 8) & 0xFF) as u8,
            (fill_argb & 0xFF) as u8,
        );
        let mut rgba = vec![0u8; dw * dh * 4];
        let rows_present = samples.len().checked_div(src_row_bytes).unwrap_or(0);
        for (i, px) in rgba.chunks_exact_mut(4).enumerate() {
            // Account for `decim_step` when comparing decimated row index against
            // un-decimated `rows_present` (fixes truncated decimated inline stencils).
            if (i / dw) * decim_step >= rows_present {
                continue;
            }
            let mut bit = raw_comps.get(i).copied().unwrap_or(1);
            if invert {
                bit ^= 1;
            }
            if bit == 0 {
                px[0] = fr;
                px[1] = fg;
                px[2] = fb;
                px[3] = fa;
            }
        }
        return Some(ImageData { w: out_w, h: out_h, format: 0, data: rgba });
    }
    let max_val = ((1u32 << eff_bpc) - 1).max(1);
    let mut rgba = image_samples_u16_to_rgba(
        doc,
        dict,
        resources,
        cs_resources,
        &raw_comps,
        (dw, dh),
        ncomp as usize,
        eff_bpc,
        max_val,
        None,
    );
    if !has_smask {
        if let Some(ranges_raw) = read_color_key_ranges_raw(doc, dict) {
            apply_color_key_mask_u16(&mut rgba, &raw_comps, ncomp as usize, &ranges_raw);
        }
    }
    let (fw, fh, frgba) = apply_masks_and_matte(
        doc, dict, resources, cs_resources, out_w, out_h, rgba, eff_bpc == 1,
    );
    Some(ImageData { w: fw, h: fh, format: 0, data: frgba })
}

/// Radial (Type 3) shading parameter at a point in shading space.
///
/// The gradient is defined by the family of circles C(s) centered at
/// c0 + s·(c1−c0) with radius r0 + s·(r1−r0), for `coords` = [x0 y0 r0 x1 y1 r1].
/// For a point (fx,fy) this returns the largest `s` such that the point lies on
/// C(s) with a non-negative radius, honoring the two `/Extend` flags (`e0` past
/// s<0, `e1` past s>1). Solving |p − c(s)| = r(s) yields the quadratic
/// a·s² − 2b·s + c = 0. Returns `None` when no circle covers the point (the
/// caller leaves that pixel transparent).
pub(crate) fn radial_shading_param(coords: &[f64], e0: bool, e1: bool, fx: f64, fy: f64) -> Option<f64> {
    if coords.len() < 6 { return None; }
    let (x0, y0, r0) = (coords[0], coords[1], coords[2]);
    let (x1, y1, r1) = (coords[3], coords[4], coords[5]);
    let dx = x1 - x0;
    let dy = y1 - y0;
    let dr = r1 - r0;
    let px = fx - x0;
    let py = fy - y0;
    let a = dx*dx + dy*dy - dr*dr;
    let b = px*dx + py*dy + r0*dr;
    let c = px*px + py*py - r0*r0;

    let mut best: Option<f64> = None;
    let mut consider = |s: f64| {
        // The interpolated circle radius must be non-negative.
        if r0 + s*dr < 0.0 { return; }
        // Respect the shading domain unless extended past an end.
        let in_range = (0.0..=1.0).contains(&s) || (s < 0.0 && e0) || (s > 1.0 && e1);
        if !in_range { return; }
        best = Some(match best { Some(cur) if cur >= s => cur, _ => s });
    };
    if a.abs() < 1e-9 {
        // Degenerate to a linear equation: -2b·s + c = 0.
        if b.abs() > 1e-12 { consider(c / (2.0*b)); }
    } else {
        let disc = b*b - a*c;
        if disc >= 0.0 {
            let sq = disc.sqrt();
            consider((b + sq)/a);
            consider((b - sq)/a);
        }
    }
    best
}

/// Whether a placement matrix can actually be drawn with.
///
/// A non-finite entry — from a `/BBox`, `/Matrix` or `/Domain` holding a real that
/// overflowed on parse, or from an inherited CTM that already went non-finite —
/// reaches `Canvas.drawBitmap` as a broken transform, where the bitmap silently does
/// not draw. Nothing downstream catches it: interpret.rs drops non-finite PATH
/// operands, but a shading's matrix travels to the wire by a different route.
fn mat_is_finite(m: &Mat) -> bool {
    m.iter().all(|v| v.is_finite())
}

pub(crate) fn rasterize_shading(doc: &Document, shading_obj: &Object, base_ctm: &Mat, cs_resources: &HashMap<Vec<u8>, ObjectId>, size: u32, clip_bbox_device: Option<[f64;4]>) -> Option<(Mat, u32, u32, Vec<u8>)> {
    rasterize_shading_inner(doc, shading_obj, base_ctm, cs_resources, size, clip_bbox_device, false)
}

/// As [`rasterize_shading`], but honouring `/Background`.
///
/// §8.7.4.3 Table 78: `/Background` fills the parts of the painted area that lie
/// outside the shading's own extent — and it "shall be ignored by the `sh`
/// operator", applying only when the shading is painted as a shading PATTERN.
/// `rasterize_shading` serves both callers and cannot tell them apart, so the
/// plain entry point takes the `sh` semantics (ignore it) and pattern painting
/// must opt in here. Applying it under `sh` floods the whole clip region with the
/// background colour instead of leaving it clear, which is the damaging direction.
///
/// Pattern painting (`paint_pattern_fill` / `paint_pattern_stroke`, PatternType 2)
/// calls this; the `sh` operator must keep calling [`rasterize_shading`]. The two
/// have IDENTICAL signatures, so nothing but a test stops an edit from swapping
/// them and it fails silently in both directions — `background_is_ignored_by_sh_but
/// _honoured_by_a_pattern` here, and `interpret::blind_reaudit_r4_tests::background
/// _applies_to_shading_patterns_but_not_to_the_sh_operator` at the call sites.
pub(crate) fn rasterize_shading_as_pattern(doc: &Document, shading_obj: &Object, base_ctm: &Mat, cs_resources: &HashMap<Vec<u8>, ObjectId>, size: u32, clip_bbox_device: Option<[f64;4]>) -> Option<(Mat, u32, u32, Vec<u8>)> {
    rasterize_shading_inner(doc, shading_obj, base_ctm, cs_resources, size, clip_bbox_device, true)
}
