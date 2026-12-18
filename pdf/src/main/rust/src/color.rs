use crate::*;

pub(crate) fn rgb_to_argb(r: f64, g: f64, b: f64) -> u32 {
    let c = |v: f64| (v.clamp(0.0, 1.0) * 255.0).round() as u32;
    0xFF00_0000 | (c(r) << 16) | (c(g) << 8) | c(b)
}

pub(crate) fn gray_to_argb(v: f64) -> u32 {
    rgb_to_argb(v, v, v)
}

/// Convert DeviceCMYK (components in 0..=1) to sRGB bytes using pdf.js's
/// 14-term quadratic polynomial fitted to US Web Coated (SWOP) v2
/// (`colorspace.js:687-744`).
pub(crate) fn cmyk_to_rgb_u8(c: f64, m: f64, y: f64, k: f64) -> (u8, u8, u8) {
    let c = c.clamp(0.0, 1.0);
    let m = m.clamp(0.0, 1.0);
    let y = y.clamp(0.0, 1.0);
    let k = k.clamp(0.0, 1.0);
    let r = 255.0
        + c * (-4.387332384609988 * c
            + 54.48615194189176 * m
            + 18.82290502165302 * y
            + 212.25662451639585 * k
            - 285.2331026137004)
        + m * (1.7149763477362134 * m
            - 5.6096736904047315 * y
            - 17.873870861415444 * k
            - 5.497006427196366)
        + y * (-2.5217340131683033 * y
            - 21.248923337353073 * k
            + 17.5119270841813)
        + k * (-21.86122147463605 * k - 189.48180835922747);
    let g = 255.0
        + c * (8.841041422036149 * c
            + 60.118027045597366 * m
            + 6.871425592049007 * y
            + 31.159100130055922 * k
            - 79.2970844816548)
        + m * (-15.310361306967817 * m
            + 17.575251261109482 * y
            + 131.35250912493976 * k
            - 190.9453302588951)
        + y * (4.444339102852739 * y + 9.8632861493405 * k - 24.86741582555878)
        + k * (-20.737325471181034 * k - 187.80453709719578);
    let b = 255.0
        + c * (0.8842522430003296 * c
            + 8.078677503112928 * m
            + 30.89978309703729 * y
            - 0.23883238689178934 * k
            - 14.183576799673286)
        + m * (10.49593273432072 * m
            + 63.02378494754052 * y
            + 50.606957656360734 * k
            - 112.23884253719248)
        + y * (0.03296041114873217 * y
            + 115.60384449646641 * k
            - 193.58209356861505)
        + k * (-22.33816807309886 * k - 180.12613974708367);
    (
        r.round().clamp(0.0, 255.0) as u8,
        g.round().clamp(0.0, 255.0) as u8,
        b.round().clamp(0.0, 255.0) as u8,
    )
}

pub(crate) fn cmyk_to_argb(c: f64, m: f64, y: f64, k: f64) -> u32 {
    let (r, g, b) = cmyk_to_rgb_u8(c, m, y, k);
    0xFF00_0000 | ((r as u32) << 16) | ((g as u32) << 8) | (b as u32)
}

// ---------------------------------------------------------------------------
// Content-stream interpreter
// ---------------------------------------------------------------------------

#[derive(Clone, Default)]
pub(crate) enum CsKind {
    #[default]
    DeviceGray,
    DeviceRGB,
    DeviceCMYK,
    Lab {
        white: [f64; 3],
        range: [[f64; 2]; 2],
    },
    Separation {
        name: Vec<u8>,
        alt: Box<CsKind>,
        tint_fn: Option<PdfFunction>,
    },
    DeviceN {
        names: Vec<Vec<u8>>,
        alt: Box<CsKind>,
        tint_fn: Option<PdfFunction>,
    },
    Pattern {
        base: Option<Box<CsKind>>,
    },
    Indexed {
        base: Box<CsKind>,
        lookup: Vec<u8>,
        base_ncomp: u8,
        hival: u16,
    },
    ICCBased {
        n: u8,
        alt: Option<Box<CsKind>>,
        /// Parsed matrix/TRC transform from the profile stream, when the
        /// profile has that shape (see `icc.rs`). `None` for LUT profiles.
        icc: Option<IccTransform>,
    },
    CalRGB {
        white: [f64; 3],
        black: [f64; 3],
        gamma: [f64; 3],
        matrix: [[f64; 3]; 3],
    },
    /// CIE-based grey (§8.6.5.2). `/BlackPoint` is parsed by nobody and ignored: the
    /// conversion below adapts from `/WhitePoint` only, so a non-default black point
    /// shifts the darkest tones slightly. Recorded here rather than kept as an
    /// always-`None` field that reads as if the support were half-written.
    CalGray {
        white: [f64; 3],
        gamma: f64,
    },
}

pub(crate) fn colorspaces_from_resources(
    doc: &Document,
    res_dict: &lopdf::Dictionary,
) -> HashMap<Vec<u8>, ObjectId> {
    let mut out = HashMap::new();
    if let Some(Object::Dictionary(cs)) =
        res_dict.get(b"ColorSpace").ok().and_then(|o| deref(doc, o))
    {
        for (name, v) in cs.iter() {
            if let Ok(id) = v.as_reference() {
                out.insert(name.clone(), id);
            } else if let Object::Array(arr) = v {
                // Direct `[/ICCBased <stream_ref>]` entries have no outer ObjectId,
                // but the profile stream itself is always indirect (§8.6.5.5);
                // storing its ObjectId lets `parse_cs_kind_at` recognize it when
                // only `cs_resources` is passed (e.g. Image XObjects / inline images).
                if arr.first().and_then(|o| o.as_name().ok()) == Some(b"ICCBased") {
                    if let Some(Ok(stream_id)) = arr.get(1).map(|o| o.as_reference()) {
                        out.insert(name.clone(), stream_id);
                    }
                }
            }
        }
    }
    out
}

pub(crate) fn shadings_from_resources(
    doc: &Document,
    res_dict: &lopdf::Dictionary,
) -> HashMap<Vec<u8>, ObjectId> {
    let mut out = HashMap::new();
    if let Some(Object::Dictionary(sh)) = res_dict.get(b"Shading").ok().and_then(|o| deref(doc, o))
    {
        for (name, v) in sh.iter() {
            if let Ok(id) = v.as_reference() {
                out.insert(name.clone(), id);
            }
        }
    }
    out
}

/// Map `/Pattern` resource names to their object ids (mirrors
/// [`shadings_from_resources`]). Both tiling (PatternType 1) and shading
/// (PatternType 2) patterns are indirect objects.
pub(crate) fn patterns_from_resources(
    doc: &Document,
    res_dict: &lopdf::Dictionary,
) -> HashMap<Vec<u8>, ObjectId> {
    let mut out = HashMap::new();
    if let Some(Object::Dictionary(pat)) = res_dict.get(b"Pattern").ok().and_then(|o| deref(doc, o))
    {
        for (name, v) in pat.iter() {
            if let Ok(id) = v.as_reference() {
                out.insert(name.clone(), id);
            }
        }
    }
    out
}

/// The `&Object` a resource NAME denotes, whether the entry is an indirect
/// reference or written directly in the resource dictionary.
///
/// §7.3.8.1 requires only STREAMS to be indirect. §8.7.4.2 makes a `/Shading`
/// resource value "a dictionary or a stream", and ShadingTypes 1-3 are
/// dictionaries, so they are legally DIRECT; the same holds for a PatternType 2
/// dictionary (§8.7.3.3 Table 76). [`shadings_from_resources`] and
/// [`patterns_from_resources`] collect only `as_reference()` entries, so a
/// direct one misses the map entirely and `/Sh0 sh` paints nothing at all.
///
/// Mirrors the shape [`parse_named_cs`] already uses for `/ColorSpace`.
pub(crate) fn resolve_named_resource<'a>(
    doc: &'a Document,
    resources: Option<&'a lopdf::Dictionary>,
    key: &[u8],
    name: &[u8],
) -> Option<&'a Object> {
    let sub = resources?.get(key).ok().and_then(|o| deref(doc, o))?;
    let entry = sub.as_dict().ok()?.get(name).ok()?;
    deref(doc, entry)
}

// Parse a colorspace object (Name or Array) into CsKind, using resources map for named entries
/// Depth ceiling for colour-space nesting. §8.6 nests only a handful of levels deep in
/// practice (Indexed over ICCBased over an /Alternate, say), so this only ever stops a
/// cycle. `[/Indexed 5 0 R 255 <00FF00>]` stored AS object 5 makes the base resolve back
/// to the same array, and the plain per-name self-reference guard cannot see it because
/// the cycle runs through the array element rather than a name. That recursed until the
/// stack overflowed, which unlike a panic cannot be caught and takes the process with it.
const MAX_CS_DEPTH: u32 = 16;

pub(crate) fn parse_cs_kind(
    doc: &Document,
    cs_obj: Option<&Object>,
    cs_resources: &HashMap<Vec<u8>, ObjectId>,
) -> Option<CsKind> {
    parse_cs_kind_at(doc, cs_obj, cs_resources, 0)
}

fn parse_cs_kind_at(
    doc: &Document,
    cs_obj: Option<&Object>,
    cs_resources: &HashMap<Vec<u8>, ObjectId>,
    depth: u32,
) -> Option<CsKind> {
    if depth >= MAX_CS_DEPTH {
        return None;
    }
    let obj = cs_obj?;
    // If Name, check if it's a resource reference
    if let Object::Name(name) = obj {
        // A named colorspace from the resource dictionary. The resolved object is
        // normally an Array (e.g. [/ICCBased ...], [/Separation ...]); it may also
        // be an indirect reference to one. (The previous `get_dictionary` check
        // rejected arrays outright, silently dropping the colorspace to gray.)
        if let Some(&id) = cs_resources.get(name) {
            if let Ok(resolved) = doc.get_object(id) {
                match resolved {
                    Object::Array(arr) => {
                        return parse_cs_array_at(doc, arr, cs_resources, depth + 1)
                    }
                    // Guard against a name that resolves to itself.
                    Object::Name(n2) if n2 != name => {
                        return parse_cs_kind_at(doc, Some(resolved), cs_resources, depth + 1);
                    }
                    // Direct `[/ICCBased <stream_ref>]` registered by `colorspaces_from_resources`.
                    Object::Stream(_) => {
                        let syn = [Object::Name(b"ICCBased".to_vec()), Object::Reference(id)];
                        return parse_cs_array_at(doc, &syn, cs_resources, depth + 1);
                    }
                    _ => {}
                }
            }
        }
        // Builtin names
        return match name.as_slice() {
            b"DeviceRGB" | b"RGB" => Some(CsKind::DeviceRGB),
            b"DeviceCMYK" | b"CMYK" => Some(CsKind::DeviceCMYK),
            b"DeviceGray" | b"Gray" | b"G" => Some(CsKind::DeviceGray),
            b"Pattern" => Some(CsKind::Pattern { base: None }),
            _ => None,
        };
    }
    if let Object::Array(arr) = obj {
        return parse_cs_array_at(doc, arr, cs_resources, depth + 1);
    }
    // If Reference, deref
    if let Some(deref_obj) = deref(doc, obj) {
        return parse_cs_kind_at(doc, Some(deref_obj), cs_resources, depth + 1);
    }
    None
}

/// Resolve a colorspace operand for the `cs`/`CS` operators. Named entries in
/// the page `/Resources /ColorSpace` dict are honored whether they are stored as
/// a direct array (e.g. `/Cs0 [/ICCBased 5 0 R]`) or an indirect reference — the
/// pre-built id map only captures the reference form, so a direct array would
/// otherwise fall through to the DeviceGray default and render colors as gray.
pub(crate) fn parse_named_cs(
    doc: &Document,
    cs_obj: &Object,
    resources: Option<&lopdf::Dictionary>,
    cs_resources: &HashMap<Vec<u8>, ObjectId>,
) -> Option<CsKind> {
    if let Object::Name(name) = cs_obj {
        // Device builtins take precedence and never live in the resource dict.
        match name.as_slice() {
            b"DeviceRGB" | b"RGB" => return Some(CsKind::DeviceRGB),
            b"DeviceCMYK" | b"CMYK" => return Some(CsKind::DeviceCMYK),
            b"DeviceGray" | b"Gray" | b"G" => return Some(CsKind::DeviceGray),
            b"Pattern" => return Some(CsKind::Pattern { base: None }),
            _ => {}
        }
        if let Some(res) = resources {
            if let Some(Object::Dictionary(csd)) =
                res.get(b"ColorSpace").ok().and_then(|o| deref(doc, o))
            {
                if let Ok(entry) = csd.get(name) {
                    if let Some(k) = parse_cs_kind(doc, Some(entry), cs_resources) {
                        return Some(k);
                    }
                }
            }
        }
    }
    parse_cs_kind(doc, Some(cs_obj), cs_resources)
}

pub(crate) fn cs_kind_ncomp(kind: &CsKind) -> u8 {
    match kind {
        CsKind::DeviceGray => 1,
        CsKind::DeviceRGB => 3,
        CsKind::DeviceCMYK => 4,
        CsKind::Lab { .. } => 3,
        CsKind::CalRGB { .. } => 3,
        CsKind::CalGray { .. } => 1,
        CsKind::ICCBased { n, .. } => *n,
        CsKind::Indexed { base_ncomp, .. } => *base_ncomp,
        CsKind::Separation { .. } => 1,
        CsKind::DeviceN { names, .. } => names.len() as u8,
        CsKind::Pattern { .. } => 0,
    }
}

/// Component count for an IMAGE sample in this colour space. Identical to
/// [`cs_kind_ncomp`] except for Indexed, where one image sample is a single
/// palette index (§8.6.6.3), not `base_ncomp` colour components.
///
/// Deliberately separate from [`cs_kind_ncomp`], which reports the BASE arity for
/// Indexed because that is what the palette decode needs. Clamped to 1..=32 so a bogus
/// `/N` or a 255-name `/DeviceN` cannot turn `w*h*ncomp` into a huge allocation; Pattern
/// (0 components, illegal for an image per §8.9.5.1) recovers as 1.
pub(crate) fn cs_kind_image_ncomp(kind: &CsKind) -> u8 {
    let n = match kind {
        CsKind::Indexed { .. } => 1,
        other => cs_kind_ncomp(other),
    };
    n.clamp(1, 32)
}

/// Initial color value when a color space is selected via `cs`/`CS` (PDF 8.6.8):
/// black for device/CIE/ICC spaces, index 0 for Indexed, full tint (all 1.0) for
/// Separation/DeviceN. Returns `None` for Pattern (color unchanged).
pub(crate) fn cs_initial_color(
    doc: &Document,
    kind: &CsKind,
    resources: &HashMap<Vec<u8>, ObjectId>,
) -> Option<u32> {
    let comps: Vec<f64> = match kind {
        CsKind::Separation { .. } => vec![1.0],
        CsKind::DeviceN { names, .. } => vec![1.0; names.len().max(1)],
        CsKind::Indexed { .. } => vec![0.0],
        CsKind::Pattern { .. } => return None,
        _ => vec![0.0; cs_kind_ncomp(kind).max(1) as usize],
    };
    eval_cs_to_rgb(doc, kind, &comps, resources)
}

/// Default per-component value range for a color space, used to decode Indexed
/// palette bytes and image samples. All spaces use [0,1] except Lab, whose L is
/// [0,100] and a*/b* follow the space's /Range.
pub(crate) fn cs_kind_default_decode(kind: &CsKind) -> Vec<(f64, f64)> {
    match kind {
        CsKind::Lab { range, .. } => {
            vec![(0.0, 100.0), (range[0][0], range[0][1]), (range[1][0], range[1][1])]
        }
        _ => vec![(0.0, 1.0); cs_kind_ncomp(kind) as usize],
    }
}

/// The Cal*/Lab dictionary readers below all feed `.unwrap_or(<spec default>)` at their
/// call sites, so rejecting a malformed entry makes it mean exactly what an ABSENT one
/// means. That matters for NON-FINITE values specifically: a real like 1e40 overflows
/// the f32 `Object::Real` holds, and an infinite /WhitePoint or /Matrix propagates
/// through `adapt_to_d65` (inf/inf) into NaN, which `rgb_to_argb` saturates to 0 — a
/// CalRGB image rendering as a solid black rectangle. Falling back to the default
/// renders the picture instead.
fn all_finite(v: &[f64]) -> bool {
    v.iter().all(|x| x.is_finite())
}

include!("icc.rs");
include!("color_part1.rs");
include!("color_part2.rs");
include!("color_part3.rs");
include!("color_part4.rs");
