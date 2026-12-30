use crate::*;

/// Diagnostic for an image that was dropped or degraded, naming the reason.
///
/// Per lead's decision on P0-4 we deliberately do NOT substitute a placeholder for
/// a failed decode — a grey box is not the graphic either, and it would create a
/// fresh "renders things that shouldn't be there" bug. So a failure stays invisible
/// on the page, and this is the only way to find out why. The crate has no logging
/// dependency (and adding one would touch a shared Cargo.toml), and these fire at
/// most once per image, so a debug-build stderr line is the proportionate tool.
macro_rules! image_warn {
    ($($arg:tt)*) => {{
        if cfg!(debug_assertions) {
            eprintln!("[pdf_render/images] {}", format_args!($($arg)*));
        }
    }};
}

/// JPEG2000 (`JPXDecode`) decoding via the pure-Rust `#![forbid(unsafe_code)]`
/// `hayro-jpeg2000` crate.
pub(crate) mod jp2 {
    use hayro_jpeg2000::{ColorSpace, ComponentData, DecodeSettings, DecoderContext, Image};

    /// How to interpret the codestream's colour components. §7.4.9 makes the PDF
    /// image dictionary's own `/ColorSpace`, when present, OVERRIDE the colour space
    /// recorded in the JPEG2000 data, so the caller can force one of these.
    #[derive(Copy, Clone, PartialEq)]
    pub enum Interp {
        Gray,
        Rgb,
        /// sYCC/eYCC channel encoding (not a PDF colour space). `hayro-jpeg2000`
        /// converts sYCC->RGB and YCCK->CMYK internally during `decode()`, and
        /// [`resolve_interp`] keeps this variant so a `/ColorSpace` hint can never
        /// suppress YCC conversion.
        Ycc,
        Cmyk,
    }

    impl Interp {
        /// Number of COLOUR channels, i.e. the index at which an alpha channel would
        /// start when the codestream carries no `cdef` box to say where it is.
        fn ncolour(self) -> usize {
            match self {
                Interp::Gray => 1,
                Interp::Rgb | Interp::Ycc => 3,
                Interp::Cmyk => 4,
            }
        }
    }

    /// Choose the component interpretation. §7.4.9: the PDF's `/ColorSpace` overrides
    /// the codestream's, EXCEPT for sYCC/eYCC, which is a channel encoding rather than
    /// a PDF colour space — converting YCC to RGB is mandatory, so a `/DeviceRGB`
    /// hint must not suppress it.
    pub fn resolve_interp(
        codestream: Option<Interp>,
        hint: Option<Interp>,
        ncomp: usize,
    ) -> Interp {
        if codestream == Some(Interp::Ycc) {
            return Interp::Ycc;
        }
        hint.or(codestream).unwrap_or(match ncomp {
            1 => Interp::Gray,
            4 => Interp::Cmyk,
            _ => Interp::Rgb,
        })
    }

    /// Resolve `/SMaskInData` (§7.4.9 Table 89) against the codestream's channel
    /// layout, returning `(alpha component index, un-premultiply)`.
    ///
    /// `cdef_alpha` is the channel a JP2 `cdef` box names as opacity, if any.
    /// Split out of decoding so the three cases are testable without a JPX
    /// codestream, which is where the original bug hid: alpha was applied whenever the
    /// channel count merely suggested one, so value 0 (and an ABSENT entry, whose
    /// default is 0) wrongly made the image transparent, and value 2's premultiplication
    /// was never undone.
    pub fn resolve_alpha(
        smask_in_data: u8,
        ncomp: usize,
        ncolour: usize,
        cdef_alpha: Option<usize>,
    ) -> (Option<usize>, bool) {
        if smask_in_data == 0 {
            return (None, false);
        }
        let idx = cdef_alpha
            .filter(|i| *i >= ncolour && *i < ncomp)
            .or_else(|| (ncomp > ncolour).then_some(ncolour));
        (idx, idx.is_some() && smask_in_data == 2)
    }

    /// Decode a JPX codestream honouring the PDF image dictionary (§7.4.9).
    ///
    /// `smask_in_data` is `/SMaskInData` (Table 89): 0 = ignore any alpha channel in
    /// the codestream, 1 = the alpha channel IS the soft mask, 2 = the same but the
    /// colour data is PREMULTIPLIED by it and must be un-premultiplied.
    /// `cs_hint` is the PDF's own `/ColorSpace`, which overrides the codestream's.
    #[derive(Copy, Clone)]
    pub struct JpxOpts {
        pub smask_in_data: u8,
        pub cs_hint: Option<Interp>,
    }

    impl Default for JpxOpts {
        /// The spec default for `/SMaskInData` is 0, and 0 means "ignore the alpha
        /// channel". A mask stream decoded through this module wants exactly that: it
        /// reads the colour channels and supplies its own meaning.
        fn default() -> Self {
            JpxOpts { smask_in_data: 0, cs_hint: None }
        }
    }

    /// Raw decoded JPX image with full component precision (before PDF `/Decode`
    /// and `/ColorSpace` conversion).
    pub struct JpxDecoded {
        pub w: u32,
        pub h: u32,
        pub ncolour: usize,
        pub comps: Vec<u16>,
        pub bpc: u32,
        pub max_val: u32,
        pub alpha: Option<Vec<u8>>,
        pub unpremultiply: bool,
        pub interp: Interp,
    }

    /// Decode JP2/J2K bytes to `(width, height, RGBA8888)`, or `None`.
    ///
    /// Alpha is DISCARDED (`/SMaskInData` 0, the spec default). Callers that have the
    /// image dictionary should use [`decode_with_opts`] or [`decode_raw_with_opts`].
    pub fn decode(bytes: &[u8]) -> Option<(u32, u32, Vec<u8>)> {
        decode_with_opts(bytes, JpxOpts::default())
    }

    /// Upper bound on declared JPEG2000 tile count before invoking `hayro-jpeg2000::Image::decode`.
    /// `hayro-jpeg2000` eagerly allocates `Vec<Tile>` (cloning component infos per tile) for every
    /// declared tile, so a crafted 60-byte codestream with `XTsiz=1, YTsiz=1` or huge `Xsiz-XTOsiz`
    /// can trigger multi-million-tile hangs/OOM even for a 4x4 image.
    const MAX_JP2_TILES: u64 = 16_384;

    /// Extract the raw J2C codestream slice from either a raw `.j2c` or a `.jp2` box container.
    fn extract_j2c_codestream(bytes: &[u8]) -> Option<&[u8]> {
        if bytes.starts_with(b"\xFF\x4F\xFF\x51") {
            return Some(bytes);
        }
        if !bytes.starts_with(b"\x00\x00\x00\x0CjP  ") {
            return None;
        }
        let mut pos = 0usize;
        for _ in 0..256 {
            if pos + 8 > bytes.len() {
                break;
            }
            let lbox = u32::from_be_bytes(bytes[pos..pos + 4].try_into().ok()?) as usize;
            let tbox = &bytes[pos + 4..pos + 8];
            let (hdr, end) = match lbox {
                0 => (8usize, bytes.len()),
                1 => {
                    if pos + 16 > bytes.len() {
                        return None;
                    }
                    let xl = u64::from_be_bytes(bytes[pos + 8..pos + 16].try_into().ok()?);
                    let len = usize::try_from(xl).ok()?;
                    if len < 16 {
                        return None;
                    }
                    (16usize, pos.checked_add(len)?.min(bytes.len()))
                }
                n if n >= 8 => (8usize, pos.checked_add(n)?.min(bytes.len())),
                _ => return None,
            };
            if end <= pos {
                break;
            }
            if tbox == b"jp2c" {
                return (end > pos + hdr).then(|| &bytes[pos + hdr..end]);
            }
            pos = end;
        }
        None
    }

    /// Pre-validate the J2C `SIZ` marker's tile grid count (`num_x_tiles * num_y_tiles <= MAX_JP2_TILES`).
    fn jp2_tile_count_is_safe(bytes: &[u8]) -> bool {
        let Some(cs) = extract_j2c_codestream(bytes) else {
            return false;
        };
        if cs.len() < 42 || !cs.starts_with(b"\xFF\x4F\xFF\x51") {
            return false;
        }
        let u32_be = |off: usize| -> u32 {
            u32::from_be_bytes([cs[off], cs[off + 1], cs[off + 2], cs[off + 3]])
        };
        let xsiz = u32_be(8);
        let ysiz = u32_be(12);
        let xosiz = u32_be(16);
        let yosiz = u32_be(20);
        let xtsiz = u32_be(24);
        let ytsiz = u32_be(28);
        let xtosiz = u32_be(32);
        let ytosiz = u32_be(36);
        if xtsiz == 0
            || ytsiz == 0
            || xsiz <= xosiz
            || ysiz <= yosiz
            || xsiz < xtosiz
            || ysiz < ytosiz
        {
            return false;
        }
        let nx = (xsiz - xtosiz).div_ceil(xtsiz) as u64;
        let ny = (ysiz - ytosiz).div_ceil(ytsiz) as u64;
        let tiles = nx.saturating_mul(ny);
        tiles > 0 && tiles <= MAX_JP2_TILES
    }

    /// Decode JP2/J2K bytes into raw components honoring `/SMaskInData` and a `/ColorSpace` hint.
    pub fn decode_raw_with_opts(bytes: &[u8], opts: JpxOpts) -> Option<JpxDecoded> {
        if !jp2_tile_count_is_safe(bytes) {
            return None;
        }
        let mut image = Image::new(bytes, &DecodeSettings::default()).ok()?;
        let raw_w = image.width() as usize;
        let raw_h = image.height() as usize;
        if raw_w == 0 || raw_h == 0 || raw_w > 20000 || raw_h > 20000 {
            return None;
        }
        // Compute DWT resolution reduction for oversized JPX images before
        // decoding so >50 MP JP2 scans stay bounded inside `hayro-jpeg2000`.
        if raw_w.saturating_mul(raw_h) > crate::MAX_IMAGE_PIXELS {
            let mut reduce = 0u32;
            while reduce < 6
                && (raw_w >> reduce).saturating_mul(raw_h >> reduce) > crate::MAX_IMAGE_PIXELS
            {
                reduce += 1;
            }
            if reduce > 0 {
                let target = (((raw_w >> reduce) as u32).max(1), ((raw_h >> reduce) as u32).max(1));
                let settings =
                    DecodeSettings { target_resolution: Some(target), ..DecodeSettings::default() };
                image = Image::new(bytes, &settings).ok()?;
            }
        }
        let eff_w = image.width() as usize;
        let eff_h = image.height() as usize;
        if eff_w == 0 || eff_h == 0 || eff_w > 20000 || eff_h > 20000 {
            return None;
        }
        let expected_samples = eff_w.checked_mul(eff_h)?;
        // Enforce pixel/channel budget AFTER `target_resolution`: codestreams with 0 DWT levels
        // or palettized JP2s (which disable `target_resolution`) stay unreduced and would
        // otherwise allocate gigabytes of `f32` channel buffers inside `hayro-jpeg2000::decode`.
        let est_channels = (image.color_space().num_channels() as usize)
            .saturating_add(usize::from(image.has_alpha()))
            .max(1);
        if expected_samples > crate::MAX_IMAGE_PIXELS
            || expected_samples.saturating_mul(est_channels) > crate::MAX_IMAGE_PIXELS * 4
        {
            return None;
        }
        let codestream_interp = match image.color_space() {
            ColorSpace::Gray => Some(Interp::Gray),
            ColorSpace::RGB => Some(Interp::Rgb),
            ColorSpace::CMYK => Some(Interp::Cmyk),
            ColorSpace::Icc { num_channels, .. } | ColorSpace::Unknown { num_channels } => {
                match num_channels {
                    1 => Some(Interp::Gray),
                    3 => Some(Interp::Rgb),
                    4 => Some(Interp::Cmyk),
                    _ => None,
                }
            }
        };
        let has_alpha = image.has_alpha();

        let mut ctx = DecoderContext::default();
        let decoded = image.decode(&mut ctx).ok()?;
        let comps = decoded.components();
        let n = comps.len();
        if n == 0 || comps.iter().any(|c| c.samples().len() < expected_samples) {
            return None;
        }

        let interp = resolve_interp(codestream_interp, opts.cs_hint, n);
        // `hayro-jpeg2000` sorts any `cdef` opacity channel to the last component.
        let cdef_alpha = has_alpha.then_some(n - 1);
        let ncolour = interp.ncolour().min(n);
        let (alpha_comp, unpremultiply) = resolve_alpha(opts.smask_in_data, n, ncolour, cdef_alpha);

        let raw_prec = (comps[0].bit_depth() as u32).clamp(1, 16);
        let all_same_prec =
            comps[..ncolour].iter().all(|c| (c.bit_depth() as u32).clamp(1, 31) == raw_prec);
        let (out_bpc, out_max): (u32, u32) =
            if all_same_prec { (raw_prec, ((1u32 << raw_prec) - 1).max(1)) } else { (8, 255) };

        let sample_clamped = |c: &ComponentData, src_idx: usize| -> (u32, u32) {
            let prec = (c.bit_depth() as u32).clamp(1, 31);
            let max_v = ((1u64 << prec) - 1) as u32;
            let v = c.samples()[src_idx] as f64;
            let clamped = if v.is_finite() { v.round().clamp(0.0, max_v as f64) as u32 } else { 0 };
            (clamped, max_v)
        };
        let sample_u8 = |c: &ComponentData, src_idx: usize| -> u8 {
            let (v, max_v) = sample_clamped(c, src_idx);
            if max_v == 255 {
                v as u8
            } else if max_v == 0 {
                0
            } else {
                ((v as u64 * 255 + max_v as u64 / 2) / max_v as u64).min(255) as u8
            }
        };

        let step = super::decimation_step(eff_w as u32, eff_h as u32);
        let (dw, dh) = (eff_w.div_ceil(step), eff_h.div_ceil(step));
        let mut out_comps = vec![0u16; dw * dh * ncolour];
        let mut out_alpha = alpha_comp.map(|_| vec![255u8; dw * dh]);

        // `hayro-jpeg2000` already converts sYCC->RGB and YCCK->CMYK during `decode()`.
        for dy in 0..dh {
            let y = dy * step;
            for dx in 0..dw {
                let x = dx * step;
                let src_idx = y * eff_w + x;
                let pix = dy * dw + dx;
                let base = pix * ncolour;
                for ci in 0..ncolour {
                    let (v, mv) = sample_clamped(&comps[ci], src_idx);
                    out_comps[base + ci] = if mv == out_max {
                        v as u16
                    } else if mv == 0 {
                        0
                    } else {
                        ((v as u64 * out_max as u64 + mv as u64 / 2) / mv as u64)
                            .min(out_max as u64) as u16
                    };
                }
                if let (Some(ai), Some(al)) = (alpha_comp, out_alpha.as_mut()) {
                    al[pix] = sample_u8(&comps[ai], src_idx);
                }
            }
        }
        Some(JpxDecoded {
            w: dw as u32,
            h: dh as u32,
            ncolour,
            comps: out_comps,
            bpc: out_bpc,
            max_val: out_max,
            alpha: out_alpha,
            unpremultiply,
            interp,
        })
    }

    /// Decode JP2/J2K bytes honouring `/SMaskInData` and a `/ColorSpace` override.
    pub fn decode_with_opts(bytes: &[u8], opts: JpxOpts) -> Option<(u32, u32, Vec<u8>)> {
        let raw = decode_raw_with_opts(bytes, opts)?;
        let px_count = (raw.w as usize) * (raw.h as usize);
        let mut rgba = vec![0u8; px_count * 4];
        let mv = raw.max_val.max(1) as f64;
        let to_u8 = |v: u16| -> u8 { ((v as f64 / mv) * 255.0).round().clamp(0.0, 255.0) as u8 };
        for i in 0..px_count {
            let base = i * raw.ncolour;
            let (r, g, b) = match raw.interp {
                Interp::Gray => {
                    let v = to_u8(raw.comps[base]);
                    (v, v, v)
                }
                Interp::Rgb | Interp::Ycc if raw.ncolour >= 3 => {
                    (to_u8(raw.comps[base]), to_u8(raw.comps[base + 1]), to_u8(raw.comps[base + 2]))
                }
                Interp::Cmyk if raw.ncolour >= 4 => crate::cmyk_to_rgb_u8(
                    raw.comps[base] as f64 / mv,
                    raw.comps[base + 1] as f64 / mv,
                    raw.comps[base + 2] as f64 / mv,
                    raw.comps[base + 3] as f64 / mv,
                ),
                _ => {
                    let v = to_u8(raw.comps[base]);
                    (v, v, v)
                }
            };
            let a = raw.alpha.as_ref().map(|al| al[i]).unwrap_or(255);
            let (r, g, b) = if raw.unpremultiply && a > 0 && a < 255 {
                let s = 255.0 / a as f32;
                let un = |v: u8| (v as f32 * s).round().clamp(0.0, 255.0) as u8;
                (un(r), un(g), un(b))
            } else {
                (r, g, b)
            };
            let idx = i * 4;
            rgba[idx] = r;
            rgba[idx + 1] = g;
            rgba[idx + 2] = b;
            rgba[idx + 3] = a;
        }
        Some((raw.w, raw.h, rgba))
    }
}

pub(crate) struct ImageData {
    pub(crate) w: u32,
    pub(crate) h: u32,
    /// 0 = raw RGBA8888, 1 = JPEG bytes.
    pub(crate) format: u8,
    pub(crate) data: Vec<u8>,
}

include!("images_part1.rs");
include!("images_part2.rs");
include!("images_part3.rs");
include!("images_part4.rs");
include!("images_part5.rs");
include!("images_part6.rs");
include!("images_part7.rs");
include!("images_part8.rs");
include!("images_part9.rs");
include!("images_part10.rs");
include!("images_part11.rs");
include!("images_part12.rs");
include!("images_part13.rs");
include!("images_part14.rs");
include!("images_part15.rs");
include!("images_part16.rs");
include!("images_part17.rs");
include!("images_part18.rs");
include!("images_part19.rs");
include!("images_part20.rs");
include!("images_part21.rs");
