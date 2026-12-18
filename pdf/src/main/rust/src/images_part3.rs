fn extract_image_inner_res(
    doc: &Document,
    stream: &lopdf::Stream,
    fill_argb: u32,
    resources: Option<&lopdf::Dictionary>,
    cs_resources: &HashMap<Vec<u8>, ObjectId>,
) -> Option<ImageData> {
    let dict = &stream.dict;
    let (Some(w), Some(h)) = (
        dict.get(b"Width").ok().and_then(|o| deref(doc, o)).and_then(num),
        dict.get(b"Height").ok().and_then(|o| deref(doc, o)).and_then(num),
    ) else {
        image_warn!("image XObject has no usable /Width or /Height - dropped");
        return None;
    };
    let (w, h) = (w as u32, h as u32);
    if w == 0 || h == 0 || w > MAX_IMAGE_DIM || h > MAX_IMAGE_DIM {
        image_warn!("image {}x{} outside 1..{} - dropped", w, h, MAX_IMAGE_DIM);
        return None;
    }

    let specs = filters::filter_specs_from_dict(doc, dict);
    let has_kind = |k: filters::FilterKind| specs.iter().any(|(kind, _)| *kind == k);

    let legacy_filters = filter_names(doc, dict);
    let legacy_is_dct = legacy_filters
        .iter()
        .any(|f| f.eq_ignore_ascii_case("DCTDecode") || f.eq_ignore_ascii_case("DCT"));
    let legacy_is_jpx = legacy_filters.iter().any(|f| f.eq_ignore_ascii_case("JPXDecode"));
    let is_dct = has_kind(filters::FilterKind::Dct) || legacy_is_dct;
    let is_jpx = has_kind(filters::FilterKind::Jpx) || legacy_is_jpx;
    let is_ccitt = has_kind(filters::FilterKind::Ccitt);
    let is_jbig2 = has_kind(filters::FilterKind::Jbig2);

    let decode_inverts_1bit = matches!(
        dict.get(b"Decode").ok().and_then(|o| deref(doc, o)),
        Some(Object::Array(a)) if a.first().and_then(|o| deref(doc, o)).and_then(num) == Some(1.0)
    );
    let mask_stencil = dict_true(doc, dict, b"ImageMask");
    let mask_invert = mask_stencil && decode_inverts_1bit;
    let has_smask = dict.get(b"SMask").is_ok();

    // JBIG2: honor /ColorSpace, /Decode, pre-conversion color-key /Mask, /SMask + /Matte.
    if is_jbig2 {
        let globals_bytes = jbig2_globals(doc, dict, &specs);
        let decoded = jbig2::decode_jbig2(&stream.content, globals_bytes.as_deref(), w, h)
            .or_else(|| {
                let chain = filters::decode_stream_chain(stream.content.clone(), &specs, doc)?;
                jbig2::decode_jbig2(&chain, globals_bytes.as_deref(), w, h)
            });
        if let Some((jw, jh, mut rgba)) = decoded {
            if mask_stencil {
                stencilize(&mut rgba, fill_argb, mask_invert);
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
                doc,
                dict,
                resources,
                cs_resources,
                &raw_samples,
                (jw as usize, jh as usize),
                1,
                1,
                1,
                Some(CsKind::DeviceGray),
            );
            for (i, &v) in valid.iter().enumerate() {
                if !v {
                    out_rgba[i * 4 + 3] = 0;
                }
            }
            if !has_smask {
                if let Some(ranges_raw) = read_color_key_ranges_raw(doc, dict) {
                    apply_color_key_mask_u16(&mut out_rgba, &raw_samples, 1, &ranges_raw);
                }
            }
            let (fw, fh, frgba) =
                apply_masks_and_matte(doc, dict, resources, cs_resources, jw, jh, out_rgba, true);
            return Some(ImageData { w: fw, h: fh, format: 0, data: frgba });
        }
        image_warn!("JBIG2 {}x{} decode failed (globals: {}) - image dropped", w, h, globals_bytes.is_some());
        return None;
    }

    // JPEG2000 path: honor /Decode, non-device /ColorSpace, pre-conversion color-key, /Matte on /SMaskInData 2.
    if is_jpx {
        let smask_in_data = match dict.get(b"SMaskInData").ok().and_then(|o| deref(doc, o)).and_then(num) {
            Some(1.0) => 1u8,
            Some(2.0) => 2u8,
            _ => 0u8,
        };
        let pdf_cs = parse_image_cs(doc, dict, resources, cs_resources);
        let cs_hint = pdf_cs.as_ref().and_then(|k| match k {
            CsKind::DeviceGray | CsKind::CalGray { .. } | CsKind::Indexed { .. } | CsKind::Separation { .. } => {
                Some(jp2::Interp::Gray)
            }
            CsKind::DeviceRGB | CsKind::CalRGB { .. } | CsKind::Lab { .. } => Some(jp2::Interp::Rgb),
            CsKind::DeviceCMYK => Some(jp2::Interp::Cmyk),
            CsKind::ICCBased { n, .. } => match n {
                1 => Some(jp2::Interp::Gray),
                3 => Some(jp2::Interp::Rgb),
                4 => Some(jp2::Interp::Cmyk),
                _ => None,
            },
            _ => None,
        });
        let opts = jp2::JpxOpts { smask_in_data, cs_hint };
        let raw = stream_data_with_doc(doc, stream);
        let try_data = [&raw[..], &stream.content[..]];
        for d in try_data {
            if let Some(jpx) = jp2::decode_raw_with_opts(d, opts) {
                let fallback_cs = match jpx.interp {
                    jp2::Interp::Gray => CsKind::DeviceGray,
                    jp2::Interp::Rgb | jp2::Interp::Ycc => CsKind::DeviceRGB,
                    jp2::Interp::Cmyk => CsKind::DeviceCMYK,
                };
                // Only use the PDF dict's /ColorSpace if its sample arity matches the decoded JPX components.
                let use_pdf_dict = pdf_cs
                    .as_ref()
                    .map(|k| cs_kind_image_ncomp(k) as usize == jpx.ncolour)
                    .unwrap_or(false);
                let empty_dict = Dictionary::new();
                let mut eval_dict = if use_pdf_dict { dict.clone() } else { empty_dict };
                if !use_pdf_dict {
                    // Still preserve /Decode from the image dict when falling back to codestream CS.
                    if let Ok(dec) = dict.get(b"Decode") {
                        eval_dict.set("Decode", dec.clone());
                    }
                }
                let mut rgba = image_samples_u16_to_rgba(
                    doc,
                    &eval_dict,
                    resources,
                    cs_resources,
                    &jpx.comps,
                    (jpx.w as usize, jpx.h as usize),
                    jpx.ncolour,
                    jpx.bpc,
                    jpx.max_val,
                    Some(fallback_cs),
                );
                if smask_in_data == 0 && !has_smask {
                    if let Some(ranges_raw) = read_color_key_ranges_raw(doc, dict) {
                        apply_color_key_mask_u16(&mut rgba, &jpx.comps, jpx.ncolour, &ranges_raw);
                    }
                }
                if let Some(alpha) = jpx.alpha {
                    apply_smask(&mut rgba, &Some(alpha));
                    if jpx.unpremultiply {
                        let matte = read_direct_matte_with_cs(doc, dict, resources, cs_resources)
                            .unwrap_or([0.0, 0.0, 0.0]);
                        apply_matte(&mut rgba, matte);
                    }
                    return Some(ImageData { w: jpx.w, h: jpx.h, format: 0, data: rgba });
                }
                let (fw, fh, frgba) = apply_masks_and_matte(
                    doc, dict, resources, cs_resources, jpx.w, jpx.h, rgba, false,
                );
                return Some(ImageData { w: fw, h: fh, format: 0, data: frgba });
            }
        }
        image_warn!("JPX {}x{} decode failed ({} bytes) - image dropped", w, h, stream.content.len());
        return None;
    }

    // CCITTFax: honor all Table 11 params, /Columns vs /Width crop/pad, /ColorSpace, /Decode, masks.
    if is_ccitt {
        let params = specs
            .iter()
            .find(|(kind, _)| *kind == filters::FilterKind::Ccitt)
            .map(|(_, pd)| filters::parse_ccitt_params(doc, pd.as_ref()))
            .unwrap_or_else(|| {
                if let Some(Object::Dictionary(d)) =
                    dict.get(b"DecodeParms").ok().and_then(|o| deref(doc, o))
                {
                    filters::parse_ccitt_params(doc, Some(d))
                } else {
                    filters::CcittParams::default()
                }
            });
        let Some(chain_bytes) = filters::decode_stream_chain(stream.content.clone(), &specs, doc) else {
            image_warn!("CCITT {}x{}: filter chain before the codec failed to decode - image dropped", w, h);
            return None;
        };
        if let Some((decoded_cols, decoded_rows, packed)) =
            decode_ccitt_for_image(&chain_bytes, w, h, &params)
        {
            // Output raster matches the image dictionary's /Width x /Height (cropping or
            // white-padding when /Columns or /Rows differs from /Width or /Height).
            let target_w = w as usize;
            let target_h = h as usize;
            let step = decimation_step(target_w as u32, target_h as u32);
            let (out_w, out_h) = (target_w.div_ceil(step) as u32, target_h.div_ceil(step) as u32);
            let row_bytes = decoded_cols.div_ceil(8);
            let default_bit: u8 = if params.black_is1 { 0 } else { 1 };
            let default_byte: u8 = if default_bit == 1 { 0xFF } else { 0x00 };

            let mut raw_samples = vec![default_bit as u16; out_w as usize * out_h as usize];
            for y in 0..out_h as usize {
                let sy = y * step;
                if sy >= decoded_rows {
                    continue;
                }
                for x in 0..out_w as usize {
                    let sx = x * step;
                    if sx >= decoded_cols {
                        continue;
                    }
                    let byte = packed.get(sy * row_bytes + sx / 8).copied().unwrap_or(default_byte);
                    let bit = (byte >> (7 - (sx % 8))) & 1;
                    raw_samples[y * out_w as usize + x] = bit as u16;
                }
            }
            if mask_stencil {
                let fa = ((fill_argb >> 24) & 0xFF) as u8;
                let fr = ((fill_argb >> 16) & 0xFF) as u8;
                let fg = ((fill_argb >> 8) & 0xFF) as u8;
                let fb = (fill_argb & 0xFF) as u8;
                let paint_bit: u16 = if decode_inverts_1bit { 1 } else { 0 };
                let mut rgba = vec![0u8; out_w as usize * out_h as usize * 4];
                for (i, &bit) in raw_samples.iter().enumerate() {
                    if bit == paint_bit {
                        let idx = i * 4;
                        rgba[idx] = fr;
                        rgba[idx + 1] = fg;
                        rgba[idx + 2] = fb;
                        rgba[idx + 3] = fa;
                    }
                }
                return Some(ImageData { w: out_w, h: out_h, format: 0, data: rgba });
            }
            let mut rgba = image_samples_u16_to_rgba(
                doc,
                dict,
                resources,
                cs_resources,
                &raw_samples,
                (out_w as usize, out_h as usize),
                1,
                1,
                1,
                Some(CsKind::DeviceGray),
            );
            if !has_smask {
                if let Some(ranges_raw) = read_color_key_ranges_raw(doc, dict) {
                    apply_color_key_mask_u16(&mut rgba, &raw_samples, 1, &ranges_raw);
                }
            }
            let (fw, fh, frgba) =
                apply_masks_and_matte(doc, dict, resources, cs_resources, out_w, out_h, rgba, true);
            return Some(ImageData { w: fw, h: fh, format: 0, data: frgba });
        }
        image_warn!("CCITT {}x{} decode failed (k={}, cols={}) - image dropped", w, h, params.k, params.columns);
        return None;
    }

    // DCTDecode (JPEG): strip leading junk, handle /ImageMask, /ColorTransform,
    // non-device /ColorSpace, arbitrary /Decode, pre-conversion color-key, and masks.
    if is_dct {
        let Some(jpeg_chain) = filters::decode_stream_chain(stream.content.clone(), &specs, doc) else {
            image_warn!("DCT {}x{}: filter chain before the codec failed to decode - image dropped", w, h);
            return None;
        };
        let stripped = strip_jpeg_leading_junk(&jpeg_chain);
        let color_transform = read_dct_color_transform(doc, dict, &specs);

        // Handle `/ImageMask true` + DCT before passthrough so it renders stenciled, not opaque.
        if mask_stencil {
            if let Some((jw, jh, mut rgba)) = decode_jpeg_rgba_decoded(stripped, false) {
                stencilize(&mut rgba, fill_argb, mask_invert);
                return Some(ImageData { w: jw, h: jh, format: 0, data: rgba });
            }
            image_warn!("DCT stencil {}x{} decode failed - dropped", w, h);
            return None;
        }

        let smask_present = dict.get(b"SMask").is_ok();
        let mask_present = dict.get(b"Mask").is_ok();
        let mask_arm = smask_present || mask_present;
        let cs_kind = parse_image_cs(doc, dict, resources, cs_resources);
        let jpeg_ncomp = jpeg_num_components(stripped).unwrap_or(0) as usize;
        let app14 = jpeg_adobe_transform(stripped);
        let cmyk = jpeg_ncomp == 4 || app14 == Some(2) || matches!(cs_kind, Some(CsKind::DeviceCMYK));
        let cs_eval = cs_kind.as_ref().map(cs_needs_eval).unwrap_or(false);
        let non_default_decode = has_non_default_decode(doc, dict, cs_kind.as_ref(), jpeg_ncomp);
        let non_std_ct = app14.is_none()
            && ((jpeg_ncomp == 3 && color_transform == Some(0) && !jpeg_sof_is_ascii_rgb(stripped))
                || (jpeg_ncomp == 4 && color_transform == Some(1)));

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
                if !smask_present {
                    if let Some(ranges_raw) = read_color_key_ranges_raw(doc, dict) {
                        apply_color_key_mask_u16(&mut rgba, &raw_comps, nc, &ranges_raw);
                    }
                }
                let (fw, fh, frgba) = apply_masks_and_matte(
                    doc, dict, resources, cs_resources, jw, jh, rgba, false,
                );
                return Some(ImageData { w: fw, h: fh, format: 0, data: frgba });
            }
            if mask_arm {
                if let Some((jw, jh, gray)) = decode_jpeg_gray(stripped) {
                    let raw_u16: Vec<u16> = gray.iter().map(|&g| g as u16).collect();
                    let mut rgba = image_samples_u16_to_rgba(
                        doc,
                        dict,
                        resources,
                        cs_resources,
                        &raw_u16,
                        (jw as usize, jh as usize),
                        1,
                        8,
                        255,
                        Some(CsKind::DeviceGray),
                    );
                    if !smask_present {
                        if let Some(ranges_raw) = read_color_key_ranges_raw(doc, dict) {
                            apply_color_key_mask_u16(&mut rgba, &raw_u16, 1, &ranges_raw);
                        }
                    }
                    let (fw, fh, frgba) = apply_masks_and_matte(
                        doc, dict, resources, cs_resources, jw, jh, rgba, false,
                    );
                    return Some(ImageData { w: fw, h: fh, format: 0, data: frgba });
                }
                image_warn!(
                    "DCT {}x{} decode failed with mask present - passing through UNMASKED rather than dropping",
                    w, h
                );
            } else {
                image_warn!(
                    "DCT {}x{} Rust decode failed - passing through as fallback",
                    w, h
                );
            }
        }
        // Passthrough strictly for DeviceGray/DeviceRGB with default /Decode and standard ColorTransform.
        return Some(ImageData { w, h, format: 1, data: stripped.to_vec() });
    }

    let image_mask = dict_true(doc, dict, b"ImageMask");
    let bpc = if image_mask {
        1
    } else {
        dict.get(b"BitsPerComponent")
            .ok()
            .and_then(|o| deref(doc, o))
            .and_then(num)
            .unwrap_or(8.0) as u32
    };
    let samples = stream_data_with_doc(doc, stream);

    if image_mask {
        let invert = decode_inverts_1bit;
        let fa = ((fill_argb >> 24) & 0xFF) as u8;
        let fr = ((fill_argb >> 16) & 0xFF) as u8;
        let fg = ((fill_argb >> 8) & 0xFF) as u8;
        let fb = (fill_argb & 0xFF) as u8;
        let row_bytes = w.div_ceil(8) as usize;
        if samples.len() < row_bytes {
            image_warn!(
                "stencil /ImageMask {}x{}: {} bytes for {} per row - unusable, skipping",
                w, h, samples.len(), row_bytes
            );
            return None;
        }
        let absent: u8 = if invert { 0x00 } else { 0xFF };
        let step = decimation_step(w, h);
        let (ow, oh) = ((w as usize).div_ceil(step), (h as usize).div_ceil(step));
        if step > 1 {
            image_warn!("stencil /ImageMask {}x{} over pixel budget: decimated by {} to {}x{}", w, h, step, ow, oh);
        }
        let mut rgba = vec![0u8; ow * oh * 4];
        for oy in 0..oh {
            let y = oy * step;
            for ox in 0..ow {
                let x = ox * step;
                let byte = samples.get(y * row_bytes + x / 8).copied().unwrap_or(absent);
                let mut bit = (byte >> (7 - (x % 8))) & 1;
                if invert { bit ^= 1; }
                let idx = (oy * ow + ox) * 4;
                if bit == 0 {
                    rgba[idx] = fr;
                    rgba[idx + 1] = fg;
                    rgba[idx + 2] = fb;
                    rgba[idx + 3] = fa;
                }
            }
        }
        return Some(ImageData { w: ow as u32, h: oh as u32, format: 0, data: rgba });
    }

    let cs_obj = dict.get(b"ColorSpace").or_else(|_| dict.get(b"CS")).ok();
    let ncomp = match parse_image_cs(doc, dict, resources, cs_resources) {
        Some(k) => cs_kind_image_ncomp(&k),
        None => colorspace_info(doc, cs_obj).0.clamp(1, 32),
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
            "image {}x{} x {} comps at {} bpc: {} sample bytes for {} per row - unusable, dropped",
            w, h, ncomp, bpc, samples.len(), src_row_bytes
        );
        return None;
    }
    let step = decimation_step(w, h);
    let (dw, dh, raw_comps) = match unpack_samples_decimated_u16(
        &samples,
        w as usize,
        h as usize,
        ncomp as usize,
        eff_bpc,
        step,
    ) {
        Some(t) => t,
        None => {
            image_warn!(
                "image {}x{} x {} comps at {} bpc (step {}) could not be unpacked - dropped",
                w, h, ncomp, bpc, step
            );
            return None;
        }
    };
    let (out_w, out_h) = (dw as u32, dh as u32);
    if step > 1 {
        image_warn!("image {}x{} over pixel budget: decimated by {} to {}x{}", w, h, step, out_w, out_h);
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

    // Pre-conversion full-width color-key masking (skipped when /SMask is present per §11.6.5.3).
    if !has_smask {
        if let Some(ranges_raw) = read_color_key_ranges_raw(doc, dict) {
            apply_color_key_mask_u16(&mut rgba, &raw_comps, ncomp as usize, &ranges_raw);
        }
    }
    let bilevel = eff_bpc == 1;
    let (fw, fh, frgba) =
        apply_masks_and_matte(doc, dict, resources, cs_resources, out_w, out_h, rgba, bilevel);
    Some(ImageData { w: fw, h: fh, format: 0, data: frgba })
}
