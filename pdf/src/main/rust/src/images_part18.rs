// Helper routines shared by XObject and inline image extraction:
// DCT /ColorTransform lookup, CCITT /Columns-vs-/Width decoding, and
// mesh shading /Background post-pass. Included from `images.rs`.

/// Map of XObject resource name -> object id from a resources dictionary.
pub(crate) fn xobjects_from_resources(
    doc: &Document,
    res_dict: &lopdf::Dictionary,
) -> HashMap<Vec<u8>, ObjectId> {
    let mut out = HashMap::new();
    if let Some(Object::Dictionary(xo)) = res_dict.get(b"XObject").ok().and_then(|o| deref(doc, o))
    {
        for (name, v) in xo.iter() {
            if let Ok(id) = v.as_reference() {
                out.insert(name.clone(), id);
            }
        }
    }
    out
}

/// Map of ExtGState resource name -> object id
pub(crate) fn extgstates_from_resources(
    doc: &Document,
    res_dict: &lopdf::Dictionary,
) -> HashMap<Vec<u8>, ObjectId> {
    let mut out = HashMap::new();
    if let Some(Object::Dictionary(eg)) =
        res_dict.get(b"ExtGState").ok().and_then(|o| deref(doc, o))
    {
        for (name, v) in eg.iter() {
            if let Ok(id) = v.as_reference() {
                out.insert(name.clone(), id);
            }
        }
    }
    out
}

/// Read `/ColorTransform` from a DCTDecode `/DecodeParms` (or `/DP`) dictionary.
fn read_dct_color_transform(
    doc: &Document,
    dict: &Dictionary,
    specs: &[(filters::FilterKind, Option<Dictionary>)],
) -> Option<i64> {
    let from_d = |d: &Dictionary| -> Option<i64> {
        d.get(b"ColorTransform")
            .ok()
            .and_then(|o| deref(doc, o))
            .and_then(num)
            .map(|v| v.round() as i64)
    };
    if let Some(ct) = specs
        .iter()
        .filter(|(k, _)| *k == filters::FilterKind::Dct)
        .find_map(|(_, pd)| pd.as_ref().and_then(&from_d))
    {
        return Some(ct);
    }
    match dict
        .get(b"DecodeParms")
        .ok()
        .or_else(|| dict.get(b"DP").ok())
        .and_then(|o| deref(doc, o))
    {
        Some(Object::Dictionary(d)) => from_d(d),
        Some(Object::Array(a)) => a
            .iter()
            .filter_map(|el| deref(doc, el).and_then(|o| o.as_dict().ok()))
            .find_map(from_d),
        _ => None,
    }
}

/// Decode CCITT fax stream handling omitted `/Columns` vs `/Width` cleanly.
/// Returns `(decoded_cols, decoded_rows, packed_bytes)`.
fn decode_ccitt_for_image(
    chain_bytes: &[u8],
    w: u32,
    h: u32,
    params: &filters::CcittParams,
) -> Option<(usize, usize, Vec<u8>)> {
    let rows_est = if params.rows > 0 { params.rows as usize } else { h as usize };
    if !params.columns_explicit && w > 0 && w != 1728 {
        let mut try_w = params.clone();
        try_w.columns = w;
        if let Some(packed) = filters::decode_ccitt(chain_bytes, w, h, &try_w) {
            return Some((w as usize, rows_est, packed));
        }
    }
    let cols = if params.columns > 0 { params.columns as usize } else { w as usize };
    let packed = filters::decode_ccitt(chain_bytes, w, h, params)?;
    Some((cols, rows_est, packed))
}

/// Fill every fully-transparent pixel of an already-rasterized shading with
/// `/Background` (used for mesh PatternType 2 shadings).
fn fill_background_outside(
    doc: &Document,
    dict: &lopdf::Dictionary,
    cs_resources: &HashMap<Vec<u8>, ObjectId>,
    rgba: &mut [u8],
) {
    let comps: Vec<f64> = match dict
        .get(b"Background")
        .ok()
        .and_then(|o| deref(doc, o))
        .and_then(|o| o.as_array().ok())
    {
        Some(a) => a.iter().filter_map(|o| deref(doc, o).and_then(num)).collect(),
        None => return,
    };
    if comps.is_empty() {
        return;
    }
    let cs = dict
        .get(b"ColorSpace")
        .ok()
        .and_then(|o| parse_cs_kind(doc, Some(o), cs_resources))
        .unwrap_or(CsKind::DeviceRGB);
    let argb = match eval_cs_to_rgb(doc, &cs, &comps, cs_resources) {
        Some(v) => v,
        None => return,
    };
    let (r, g, b, a) = (
        ((argb >> 16) & 0xFF) as u8,
        ((argb >> 8) & 0xFF) as u8,
        (argb & 0xFF) as u8,
        ((argb >> 24) & 0xFF) as u8,
    );
    if a == 0 {
        return;
    }
    for px in rgba.chunks_exact_mut(4) {
        if px[3] == 0 {
            px[0] = r;
            px[1] = g;
            px[2] = b;
            px[3] = a;
        }
    }
}
