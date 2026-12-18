fn parse_cs_array_at(
    doc: &Document,
    arr: &[Object],
    cs_resources: &HashMap<Vec<u8>, ObjectId>,
    depth: u32,
) -> Option<CsKind> {
    if depth >= MAX_CS_DEPTH {
        return None;
    }
    // Every nested colour space below goes through `parse_cs_kind_at` so the depth keeps
    // accumulating across the array/kind boundary; a cycle alternates between the two.
    let parse_cs_kind = |doc: &Document, o: Option<&Object>, r: &HashMap<Vec<u8>, ObjectId>| {
        parse_cs_kind_at(doc, o, r, depth + 1)
    };
    // arr head is name
    let head = arr.first().and_then(|o| o.as_name().ok()).unwrap_or(b"");
    match head {
        b"DeviceRGB" | b"RGB" => Some(CsKind::DeviceRGB),
        b"DeviceCMYK" | b"CMYK" => Some(CsKind::DeviceCMYK),
        b"DeviceGray" | b"G" | b"Gray" => Some(CsKind::DeviceGray),
        b"Pattern" => Some(CsKind::Pattern {
            // [ /Pattern baseColorSpace ] for uncolored (PaintType 2) patterns.
            base: arr.get(1).and_then(|o| parse_cs_kind(doc, Some(o), cs_resources)).map(Box::new),
        }),
        b"CalRGB" => {
            // [ /CalRGB dict ]
            let dict = arr.get(1).and_then(|o| deref(doc, o)).and_then(|o| o.as_dict().ok());
            if let Some(d) = dict {
                let white = read_white_point_doc(doc, d).unwrap_or([0.9505, 1.0, 1.0890]);
                let black = read_black_point_doc(doc, d).unwrap_or([0.0, 0.0, 0.0]);
                let gamma = read_gamma_rgb_doc(doc, d).unwrap_or([1.0, 1.0, 1.0]);
                let matrix = read_matrix_cal_doc(doc, d).unwrap_or([
                    [1.0, 0.0, 0.0],
                    [0.0, 1.0, 0.0],
                    [0.0, 0.0, 1.0],
                ]);
                Some(CsKind::CalRGB { white, black, gamma, matrix })
            } else {
                Some(CsKind::DeviceRGB)
            }
        }
        b"CalGray" => {
            let dict = arr.get(1).and_then(|o| deref(doc, o)).and_then(|o| o.as_dict().ok());
            if let Some(d) = dict {
                let white = read_white_point_doc(doc, d).unwrap_or([0.9505, 1.0, 1.0890]);
                let gamma = d
                    .get(b"Gamma")
                    .ok()
                    .and_then(|o| deref(doc, o))
                    .and_then(num)
                    .filter(|g| g.is_finite() && *g > 0.0)
                    .unwrap_or(1.0);
                Some(CsKind::CalGray { white, gamma })
            } else {
                Some(CsKind::DeviceGray)
            }
        }
        b"Lab" => {
            // [ /Lab dict ]
            let dict = arr.get(1).and_then(|o| deref(doc, o)).and_then(|o| o.as_dict().ok());
            if let Some(d) = dict {
                let white = read_white_point_doc(doc, d).unwrap_or([0.9505, 1.0, 1.0890]);
                let range = read_lab_range_doc(doc, d).unwrap_or([[-100.0, 100.0], [-100.0, 100.0]]);
                Some(CsKind::Lab { white, range })
            } else {
                Some(CsKind::Lab {
                    white: [0.9505, 1.0, 1.0890],
                    range: [[-100.0, 100.0], [-100.0, 100.0]],
                })
            }
        }
        b"ICCBased" => {
            let dict_obj = arr.get(1).and_then(|o| deref(doc, o));
            // alt colorspace in dict /Alternate
            let mut alt = match dict_obj {
                Some(Object::Stream(s)) => s
                    .dict
                    .get(b"Alternate")
                    .ok()
                    .and_then(|o| parse_cs_kind(doc, Some(o), cs_resources))
                    .map(Box::new),
                Some(Object::Dictionary(d)) => d
                    .get(b"Alternate")
                    .ok()
                    .and_then(|o| parse_cs_kind(doc, Some(o), cs_resources))
                    .map(Box::new),
                _ => None,
            };
            // /N is required (§8.6.5.5) and must be 1, 3 or 4. When it is missing or
            // bogus, infer from /Alternate rather than defaulting to 1.
            let declared = match dict_obj {
                Some(Object::Stream(s)) => s.dict.get(b"N").ok().and_then(|o| deref(doc, o)).and_then(num),
                Some(Object::Dictionary(d)) => d.get(b"N").ok().and_then(|o| deref(doc, o)).and_then(num),
                _ => None,
            };
            let n = match declared {
                Some(v) if matches!(v as u8, 1 | 3 | 4) => v as u8,
                _ => alt.as_ref().map(|a| cs_kind_ncomp(a)).unwrap_or(3),
            };
            // §8.6.5.5 & pdf.js colorspace_utils.js:240-243: ignore /Alternate if
            // its component count disagrees with /N.
            if alt.as_ref().is_some_and(|a| cs_kind_ncomp(a) != n) {
                alt = None;
            }
            // The profile itself lives in the stream bytes; parse matrix/TRC or LUT now.
            let icc = match dict_obj {
                Some(Object::Stream(s)) => parse_icc_profile(&stream_data_with_doc(doc, s)),
                _ => None,
            };
            Some(CsKind::ICCBased { n: n.max(1), alt, icc })
        }
        b"Indexed" | b"I" => {
            // [ /Indexed base hival lookup ]
            let base = arr
                .get(1)
                .and_then(|o| parse_cs_kind(doc, Some(o), cs_resources))
                .unwrap_or(CsKind::DeviceRGB);
            let base_n = cs_kind_ncomp(&base);
            // §8.6.6.3: hival shall be an integer in 0..=255.
            let hival = arr
                .get(2)
                .and_then(|o| deref(doc, o))
                .as_ref()
                .and_then(|o| o.as_i64().ok())
                .unwrap_or(255)
                .clamp(0, 255) as u16;
            let lookup = match arr.get(3).and_then(|o| deref(doc, o)) {
                Some(Object::String(s, _)) => s.clone(),
                Some(Object::Stream(s)) => stream_data_with_doc(doc, s),
                _ => Vec::new(),
            };
            Some(CsKind::Indexed { base: Box::new(base), lookup, base_ncomp: base_n, hival })
        }
        b"Separation" => {
            // [ /Separation name alt tintTransform ]
            let name = arr
                .get(1)
                .and_then(|o| deref(doc, o))
                .and_then(|o| o.as_name().ok())
                .unwrap_or(b"")
                .to_vec();
            let alt = arr
                .get(2)
                .and_then(|o| parse_cs_kind(doc, Some(o), cs_resources))
                .unwrap_or(CsKind::DeviceGray);
            let tint_fn = arr.get(3).and_then(|o| PdfFunction::parse(doc, o));
            Some(CsKind::Separation { name, alt: Box::new(alt), tint_fn })
        }
        b"DeviceN" => {
            let names = arr
                .get(1)
                .and_then(|o| deref(doc, o))
                .and_then(|o| o.as_array().ok())
                .map(|a| {
                    a.iter()
                        .filter_map(|obj| deref(doc, obj).and_then(|o| o.as_name().ok()).map(|n| n.to_vec()))
                        .collect()
                })
                .unwrap_or_default();
            let alt = arr
                .get(2)
                .and_then(|o| parse_cs_kind(doc, Some(o), cs_resources))
                .unwrap_or(CsKind::DeviceGray);
            let tint_fn = arr.get(3).and_then(|o| PdfFunction::parse(doc, o));
            Some(CsKind::DeviceN { names, alt: Box::new(alt), tint_fn })
        }
        _ => None,
    }
}

