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

/// JPEG2000 (`JPXDecode`) decoding via the pure-Rust `openjp2` port of OpenJPEG.
pub(crate) mod jp2 {
    use openjp2::openjpeg::*;
    use std::ffi::c_void;

    /// How to interpret the codestream's colour components. §7.4.9 makes the PDF
    /// image dictionary's own `/ColorSpace`, when present, OVERRIDE the colour space
    /// recorded in the JPEG2000 data, so the caller can force one of these.
    #[derive(Copy, Clone, PartialEq)]
    pub enum Interp {
        Gray,
        Rgb,
        /// sYCC/eYCC. Not a PDF colour space: `opj_decode` leaves the components in
        /// YCC and the conversion to RGB below is mandatory, so a `/ColorSpace`
        /// override must not replace this — it would emit raw YCC as RGB.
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
    /// a PDF colour space — `opj_decode` returns YCC components and the conversion to
    /// RGB is mandatory, so a `/DeviceRGB` hint must not suppress it.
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
    /// Split out of `image_to_rgba` so the three cases are testable without a JPX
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

    struct Slice<'a> {
        off: usize,
        buf: &'a [u8],
    }
    impl<'a> Slice<'a> {
        fn seek(&mut self, n: usize) -> usize {
            self.off = self.buf.len().min(n);
            self.off
        }
        fn consume(&mut self, n: usize) -> usize {
            self.off = self.buf.len().min(self.off.saturating_add(n));
            self.off
        }
    }
    extern "C" fn free_fn(p: *mut c_void) {
        if p.is_null() {
            return;
        }
        drop(unsafe { Box::from_raw(p as *mut Slice) })
    }
    extern "C" fn read_fn(pb: *mut c_void, nb: usize, p: *mut c_void) -> usize {
        if pb.is_null() || p.is_null() || nb == 0 {
            return usize::MAX;
        }
        let s = unsafe { &mut *(p as *mut Slice) };
        let remaining = s.buf.len().saturating_sub(s.off);
        if remaining == 0 {
            return usize::MAX;
        }
        let n = remaining.min(nb);
        let out = unsafe { std::slice::from_raw_parts_mut(pb as *mut u8, n) };
        out.copy_from_slice(&s.buf[s.off..s.off + n]);
        s.off += n;
        n
    }
    extern "C" fn skip_fn(nb: i64, p: *mut c_void) -> i64 {
        if p.is_null() {
            return -1;
        }
        let s = unsafe { &mut *(p as *mut Slice) };
        s.consume(nb.max(0) as usize) as i64
    }
    extern "C" fn seek_fn(nb: i64, p: *mut c_void) -> i32 {
        if p.is_null() {
            return 0;
        }
        let s = unsafe { &mut *(p as *mut Slice) };
        let want = nb.max(0) as usize;
        if s.seek(want) == want {
            1
        } else {
            0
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

    /// Decode JP2/J2K bytes into raw components honoring `/SMaskInData` and a `/ColorSpace` hint.
    pub fn decode_raw_with_opts(bytes: &[u8], opts: JpxOpts) -> Option<JpxDecoded> {
        let fmt =
            if bytes.len() >= 8 && &bytes[4..8] == b"jP  " { OPJ_CODEC_JP2 } else { OPJ_CODEC_J2K };
        unsafe {
            decode_raw_with(bytes, fmt, opts)
                .or_else(|| decode_raw_with(bytes, OPJ_CODEC_JP2, opts))
        }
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
                Interp::Rgb | Interp::Ycc if raw.ncolour >= 3 => (
                    to_u8(raw.comps[base]),
                    to_u8(raw.comps[base + 1]),
                    to_u8(raw.comps[base + 2]),
                ),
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

    unsafe fn decode_raw_with(
        bytes: &[u8],
        fmt: OPJ_CODEC_FORMAT,
        opts: JpxOpts,
    ) -> Option<JpxDecoded> {
        let data = Box::new(Slice { off: 0, buf: bytes });
        let stream = opj_stream_default_create(1);
        if stream.is_null() {
            return None;
        }
        let p = Box::into_raw(data) as *mut c_void;
        opj_stream_set_read_function(stream, Some(read_fn));
        opj_stream_set_skip_function(stream, Some(skip_fn));
        opj_stream_set_seek_function(stream, Some(seek_fn));
        opj_stream_set_user_data_length(stream, bytes.len() as u64);
        opj_stream_set_user_data(stream, p, Some(free_fn));

        let codec = opj_create_decompress(fmt);
        if codec.is_null() {
            opj_stream_destroy(stream);
            return None;
        }
        let mut params = opj_dparameters_t::default();
        opj_set_default_decoder_parameters(&mut params);
        let mut out = None;
        if opj_setup_decoder(codec, &mut params) != 0 {
            let mut image = std::ptr::null_mut() as *mut opj_image_t;
            if opj_read_header(stream, codec, &mut image) != 0 && !image.is_null() {
                // Compute DWT resolution reduction factor for oversized JPX images
                // before decoding so >50 MP JP2 scans don't OOM inside OpenJPEG.
                if let Some(hdr) = image.as_ref() {
                    if let (Some(hw), Some(hh)) = (hdr.x1.checked_sub(hdr.x0), hdr.y1.checked_sub(hdr.y0)) {
                        let mut reduce = 0u32;
                        while reduce < 6
                            && ((hw as usize >> reduce).saturating_mul(hh as usize >> reduce))
                                > crate::MAX_IMAGE_PIXELS
                        {
                            reduce += 1;
                        }
                        if reduce > 0 {
                            let _ = opj_set_decoded_resolution_factor(codec, reduce);
                        }
                    }
                }
                if opj_decode(codec, stream, image) != 0
                    && opj_end_decompress(codec, stream) != 0
                {
                    if let Some(img) = image.as_ref() {
                        out = image_to_raw(img, opts);
                    }
                }
            }
            if !image.is_null() {
                opj_image_destroy(image);
            }
        }
        opj_destroy_codec(codec);
        opj_stream_destroy(stream);
        out
    }

    unsafe fn image_to_raw(img: &opj_image_t, opts: JpxOpts) -> Option<JpxDecoded> {
        let w = (img.x1.checked_sub(img.x0)?) as usize;
        let h = (img.y1.checked_sub(img.y0)?) as usize;
        if w == 0 || h == 0 || w > 20000 || h > 20000 || img.numcomps == 0 {
            return None;
        }
        if img.comps.is_null() {
            return None;
        }
        let comps = std::slice::from_raw_parts(img.comps, img.numcomps as usize);
        let n = img.numcomps as usize;
        // If `opj_set_decoded_resolution_factor` reduced the components, size the
        // output raster to the primary component's decoded dimensions.
        let (eff_w, eff_h, reduced) = if comps[0].factor > 0 && comps[0].w > 0 && comps[0].h > 0 {
            (comps[0].w as usize, comps[0].h as usize, true)
        } else {
            (w, h, false)
        };
        let step = super::decimation_step(eff_w as u32, eff_h as u32);
        let (dw, dh) = (eff_w.div_ceil(step), eff_h.div_ceil(step));

        // Sample component at output pixel `(x, y)` in `0..eff_w, 0..eff_h`,
        // returning `(raw_value_clamped, max_value_for_prec)`.
        let sample_raw = |c: &opj_image_comp_t, x: usize, y: usize| -> (u32, u32) {
            let cw = c.w as usize;
            let ch = c.h as usize;
            if cw == 0 || ch == 0 || c.data.is_null() {
                return (0, 255);
            }
            let (sx, sy) = if !reduced && c.dx > 0 && c.dy > 0 {
                let gx = img.x0.saturating_add(x as u32);
                let gy = img.y0.saturating_add(y as u32);
                (
                    ((gx / c.dx).saturating_sub(c.x0) as usize).min(cw - 1),
                    ((gy / c.dy).saturating_sub(c.y0) as usize).min(ch - 1),
                )
            } else {
                ((x * cw / eff_w).min(cw - 1), (y * ch / eff_h).min(ch - 1))
            };
            let mut v = *c.data.add(sy * cw + sx);
            let prec = (c.prec as u32).clamp(1, 31);
            if c.sgnd != 0 {
                v = v.saturating_add(1i32 << (prec - 1));
            }
            let max_v = ((1u64 << prec) - 1) as i64;
            let clamped = (v as i64).clamp(0, max_v) as u32;
            (clamped, max_v as u32)
        };
        let sample_u8 = |c: &opj_image_comp_t, x: usize, y: usize| -> u8 {
            let (v, max_v) = sample_raw(c, x, y);
            if max_v == 255 {
                v as u8
            } else if max_v == 0 {
                0
            } else {
                ((v as u64 * 255 + max_v as u64 / 2) / max_v as u64).min(255) as u8
            }
        };

        let codestream_interp = match img.color_space {
            OPJ_CLRSPC_GRAY => Some(Interp::Gray),
            OPJ_CLRSPC_CMYK => Some(Interp::Cmyk),
            OPJ_CLRSPC_SYCC | OPJ_CLRSPC_EYCC => Some(Interp::Ycc),
            OPJ_CLRSPC_SRGB => Some(Interp::Rgb),
            _ => None,
        };
        let interp = resolve_interp(codestream_interp, opts.cs_hint, n);
        let cdef_alpha = comps.iter().position(|c| c.alpha != 0);
        let ncolour = interp.ncolour().min(n);
        let (alpha_comp, unpremultiply) =
            resolve_alpha(opts.smask_in_data, n, ncolour, cdef_alpha);

        // Determine output bit precision (up to 16 bits, 8 for YCC->RGB).
        let raw_prec = (comps[0].prec as u32).clamp(1, 16);
        let all_same_prec = comps[..ncolour].iter().all(|c| (c.prec as u32).clamp(1, 31) == raw_prec);
        let (out_bpc, out_max): (u32, u32) = if interp == Interp::Ycc {
            (8, 255)
        } else if all_same_prec {
            (raw_prec, ((1u32 << raw_prec) - 1).max(1))
        } else {
            (8, 255)
        };

        let mut out_comps = vec![0u16; dw * dh * ncolour];
        let mut out_alpha = alpha_comp.map(|_| vec![255u8; dw * dh]);

        for dy in 0..dh {
            let y = dy * step;
            for dx in 0..dw {
                let x = dx * step;
                let pix = dy * dw + dx;
                let base = pix * ncolour;
                if interp == Interp::Ycc && n >= 3 {
                    let yy = sample_u8(&comps[0], x, y) as f32;
                    let cb = sample_u8(&comps[1], x, y) as f32 - 128.0;
                    let cr = sample_u8(&comps[2], x, y) as f32 - 128.0;
                    out_comps[base] = (yy + 1.402 * cr).round().clamp(0.0, 255.0) as u16;
                    out_comps[base + 1] =
                        (yy - 0.344136 * cb - 0.714136 * cr).round().clamp(0.0, 255.0) as u16;
                    out_comps[base + 2] = (yy + 1.772 * cb).round().clamp(0.0, 255.0) as u16;
                } else {
                    for ci in 0..ncolour {
                        let (v, mv) = sample_raw(&comps[ci], x, y);
                        out_comps[base + ci] = if mv == out_max {
                            v as u16
                        } else if mv == 0 {
                            0
                        } else {
                            ((v as u64 * out_max as u64 + mv as u64 / 2) / mv as u64)
                                .min(out_max as u64) as u16
                        };
                    }
                }
                if let (Some(ai), Some(al)) = (alpha_comp, out_alpha.as_mut()) {
                    al[pix] = sample_u8(&comps[ai], x, y);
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
