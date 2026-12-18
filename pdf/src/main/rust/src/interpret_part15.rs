use std::collections::HashSet;

/// Generous Form XObject recursion depth ceiling paired with cycle detection
/// (`ACTIVE_FORMS`), replacing the old arbitrary `depth < 10` cutoff.
pub(crate) const MAX_FORM_DEPTH: u32 = 64;

/// Maximum globally nested transparency group layers across recursive form calls.
pub(crate) const MAX_GLOBAL_GROUP_DEPTH: usize = 32;

thread_local! {
    /// Active ancestor Form XObject IDs on the current render call stack,
    /// preventing self-referential Form cycles immediately while allowing deep
    /// acyclic Form hierarchies up to [`MAX_FORM_DEPTH`].
    static ACTIVE_FORMS: std::cell::RefCell<HashSet<ObjectId>> = std::cell::RefCell::new(HashSet::new());
    /// Global transparency group nesting depth across recursive `interpret_content_seeded` calls.
    static GLOBAL_GROUP_DEPTH: std::cell::Cell<usize> = const { std::cell::Cell::new(0) };
}

pub(crate) struct ActiveFormGuard {
    id: ObjectId,
}

impl ActiveFormGuard {
    pub(crate) fn try_enter(id: ObjectId) -> Option<Self> {
        let inserted = ACTIVE_FORMS.with(|s| s.borrow_mut().insert(id));
        if inserted {
            Some(ActiveFormGuard { id })
        } else {
            None
        }
    }
}

impl Drop for ActiveFormGuard {
    fn drop(&mut self) {
        ACTIVE_FORMS.with(|s| {
            s.borrow_mut().remove(&self.id);
        });
    }
}

pub(crate) struct GlobalGroupGuard;

impl GlobalGroupGuard {
    pub(crate) fn try_enter() -> Option<Self> {
        GLOBAL_GROUP_DEPTH.with(|d| {
            let cur = d.get();
            if cur >= MAX_GLOBAL_GROUP_DEPTH {
                None
            } else {
                d.set(cur + 1);
                Some(GlobalGroupGuard)
            }
        })
    }
}

impl Drop for GlobalGroupGuard {
    fn drop(&mut self) {
        GLOBAL_GROUP_DEPTH.with(|d| d.set(d.get().saturating_sub(1)));
    }
}

/// True when a `/Group` dictionary declares a 1-component grayscale blending
/// color space (`/DeviceGray`, `/CalGray`, or 1-channel `/ICCBased`).
pub(crate) fn group_cs_is_gray(
    doc: &Document,
    gdict: &lopdf::Dictionary,
    resources: Option<&lopdf::Dictionary>,
    cs_map: &HashMap<Vec<u8>, ObjectId>,
) -> bool {
    let cs_obj = match gdict.get(b"CS").ok() {
        Some(o) => o,
        None => return false,
    };
    let kind = parse_named_cs(doc, cs_obj, resources, cs_map)
        .or_else(|| parse_cs_kind(doc, Some(cs_obj), cs_map));
    matches!(
        kind,
        Some(CsKind::DeviceGray | CsKind::CalGray { .. } | CsKind::ICCBased { n: 1, .. })
    )
}

#[inline]
fn argb_to_rec601_gray(argb: u32) -> u32 {
    let a = argb & 0xFF00_0000;
    let r = ((argb >> 16) & 0xFF) as f32;
    let g = ((argb >> 8) & 0xFF) as f32;
    let b = (argb & 0xFF) as f32;
    let y = (0.30 * r + 0.59 * g + 0.11 * b + 0.5).clamp(0.0, 255.0) as u32;
    a | (y << 16) | (y << 8) | y
}

/// Convert all primitives emitted inside a grayscale transparency group
/// (`/Group << /S /Transparency /CS /DeviceGray >>`) to PDF Rec.601 luminance.
pub(crate) fn desaturate_prims_rec601(prims: &mut [Prim]) {
    for p in prims.iter_mut() {
        match p {
            Prim::Fill { argb, .. } => *argb = argb_to_rec601_gray(*argb),
            Prim::Stroke { argb, .. } => *argb = argb_to_rec601_gray(*argb),
            Prim::Text { argb, stroke_argb, .. } => {
                *argb = argb_to_rec601_gray(*argb);
                if let Some(sa) = stroke_argb.as_mut() {
                    *sa = argb_to_rec601_gray(*sa);
                }
            }
            Prim::Image { format, data, w, h, .. } => {
                if *format == 0 {
                    for px in data.chunks_exact_mut(4) {
                        let y = (0.30 * px[0] as f32 + 0.59 * px[1] as f32 + 0.11 * px[2] as f32 + 0.5)
                            .clamp(0.0, 255.0) as u8;
                        px[0] = y;
                        px[1] = y;
                        px[2] = y;
                    }
                } else if *format == 1 {
                    // Decode JPEG passthrough to grayscale RGBA8888 when bounded.
                    let mut dec = jpeg_decoder::Decoder::new(Cursor::new(data.as_slice()));
                    if let Ok(pixels) = dec.decode() {
                        if let Some(info) = dec.info() {
                            let npix = (info.width as usize).saturating_mul(info.height as usize);
                            if npix > 0 && npix <= MAX_IMAGE_PIXELS {
                                let mut rgba = Vec::with_capacity(npix * 4);
                                match info.pixel_format {
                                    jpeg_decoder::PixelFormat::L8 => {
                                        for &v in &pixels {
                                            rgba.extend_from_slice(&[v, v, v, 255]);
                                        }
                                    }
                                    jpeg_decoder::PixelFormat::RGB24 => {
                                        for px in pixels.chunks_exact(3) {
                                            let y = (0.30 * px[0] as f32
                                                + 0.59 * px[1] as f32
                                                + 0.11 * px[2] as f32
                                                + 0.5)
                                                .clamp(0.0, 255.0)
                                                as u8;
                                            rgba.extend_from_slice(&[y, y, y, 255]);
                                        }
                                    }
                                    jpeg_decoder::PixelFormat::CMYK32 => {
                                        for px in pixels.chunks_exact(4) {
                                            let c = px[0] as f32 / 255.0;
                                            let m = px[1] as f32 / 255.0;
                                            let yk = px[2] as f32 / 255.0;
                                            let k = px[3] as f32 / 255.0;
                                            let r = (1.0 - c) * (1.0 - k) * 255.0;
                                            let g = (1.0 - m) * (1.0 - k) * 255.0;
                                            let b = (1.0 - yk) * (1.0 - k) * 255.0;
                                            let y = (0.30 * r + 0.59 * g + 0.11 * b + 0.5)
                                                .clamp(0.0, 255.0)
                                                as u8;
                                            rgba.extend_from_slice(&[y, y, y, 255]);
                                        }
                                    }
                                    _ => {}
                                }
                                if rgba.len() == npix * 4 {
                                    *w = info.width as u32;
                                    *h = info.height as u32;
                                    *format = 0;
                                    *data = rgba;
                                }
                            }
                        }
                    }
                }
            }
            Prim::ImageTiled { data, .. } => {
                for px in data.chunks_exact_mut(4) {
                    let y = (0.30 * px[0] as f32 + 0.59 * px[1] as f32 + 0.11 * px[2] as f32 + 0.5)
                        .clamp(0.0, 255.0) as u8;
                    px[0] = y;
                    px[1] = y;
                    px[2] = y;
                }
            }
            _ => {}
        }
    }
}

/// Compute the axis-aligned device-space bounding box of a slice of primitives,
/// returning `None` if unknown (unbounded/stateful primitives like images without
/// corners or clips) so soft-mask coalescing conservatively refuses to merge.
pub(crate) fn prims_device_bbox(prims: &[Prim]) -> Option<[f64; 4]> {
    let mut x0 = f64::INFINITY;
    let mut y0 = f64::INFINITY;
    let mut x1 = f64::NEG_INFINITY;
    let mut y1 = f64::NEG_INFINITY;
    let mut any = false;
    let mut extend_pt = |x: f64, y: f64| {
        if x.is_finite() && y.is_finite() {
            x0 = x0.min(x);
            y0 = y0.min(y);
            x1 = x1.max(x);
            y1 = y1.max(y);
            any = true;
        }
    };
    for p in prims {
        match p {
            Prim::Fill { contours, .. } => {
                for c in contours {
                    for &(x, y) in c {
                        extend_pt(x as f64, y as f64);
                    }
                }
            }
            Prim::Stroke { pts, width, .. } => {
                let pad = (*width as f64 * 0.5).max(1.0);
                for &(x, y) in pts {
                    extend_pt(x as f64 - pad, y as f64 - pad);
                    extend_pt(x as f64 + pad, y as f64 + pad);
                }
            }
            Prim::Text { x, y, size, advance, .. } => {
                let pad = (*size as f64).max(1.0);
                let adv = (*advance as f64).abs().max(pad);
                extend_pt(*x as f64 - pad, *y as f64 - pad);
                extend_pt(*x as f64 + adv + pad, *y as f64 + pad);
            }
            Prim::Image { ctm, .. } => {
                for (u, v) in [(0.0, 0.0), (1.0, 0.0), (1.0, 1.0), (0.0, 1.0)] {
                    let (dx, dy) = transform(ctm, u, v);
                    extend_pt(dx, dy);
                }
            }
            // Any bracket/tiled/state prim inside the slice -> treat as unknown
            // so we never wrongly coalesce overlapping groups or clips.
            _ => return None,
        }
    }
    if any && x1 >= x0 && y1 >= y0 {
        Some([x0, y0, x1, y1])
    } else {
        None
    }
}

#[inline]
pub(crate) fn bboxes_overlap(a: &[f64; 4], b: &[f64; 4]) -> bool {
    a[0] < b[2] && b[0] < a[2] && a[1] < b[3] && b[1] < a[3]
}

/// Reset the top-level `blend` field on newly emitted masked content primitives
/// to `BlendMode::Normal` (returning the original blend of each modified slot so
/// a failed mask unwind can restore them). Nested `GroupPush..GroupPop` contents
/// are untouched because only the group's outer push carries the blending step.
pub(crate) fn reset_top_level_blends(prims: &mut [Prim]) -> Vec<(usize, BlendMode)> {
    let mut saved = Vec::new();
    let mut gdepth = 0usize;
    for (i, p) in prims.iter_mut().enumerate() {
        match p {
            Prim::GroupPush { blend, .. } => {
                if gdepth == 0 && *blend != BlendMode::Normal {
                    saved.push((i, *blend));
                    *blend = BlendMode::Normal;
                }
                gdepth += 1;
            }
            Prim::GroupPop => {
                gdepth = gdepth.saturating_sub(1);
            }
            Prim::Fill { blend, .. }
            | Prim::Stroke { blend, .. }
            | Prim::Text { blend, .. }
            | Prim::Image { blend, .. }
            | Prim::ImageTiled { blend, .. }
                if gdepth == 0 =>
            {
                if *blend != BlendMode::Normal {
                    saved.push((i, *blend));
                    *blend = BlendMode::Normal;
                }
            }
            _ => {}
        }
    }
    saved
}

pub(crate) fn restore_blends(prims: &mut [Prim], saved: &[(usize, BlendMode)]) {
    for &(i, orig) in saved {
        if let Some(p) = prims.get_mut(i) {
            match p {
                Prim::GroupPush { blend, .. }
                | Prim::Fill { blend, .. }
                | Prim::Stroke { blend, .. }
                | Prim::Text { blend, .. }
                | Prim::Image { blend, .. }
                | Prim::ImageTiled { blend, .. } => *blend = orig,
                _ => {}
            }
        }
    }
}
