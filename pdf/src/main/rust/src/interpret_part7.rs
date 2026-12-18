impl MaskKey {
    fn of(mask: &SoftMask, blend: BlendMode) -> Self {
        let mut ctm = [0u64; 6];
        for (dst, src) in ctm.iter_mut().zip(mask.ctm.iter()) {
            *dst = src.to_bits();
        }
        MaskKey {
            group_id: mask.group_id,
            mask_type: mask.mask_type,
            ctm,
            backdrop: mask
                .backdrop
                .as_ref()
                .map(|b| b.iter().map(|v| v.to_bits()).collect()),
            tr: mask.tr,
            blend,
        }
    }
}

/// The soft-mask bracket most recently emitted into `prims`, so a following
/// NON-OVERLAPPING painting operation under the same Normal-blend mask can
/// extend it without re-expanding the mask group (`color` #20).
pub(crate) struct MaskBracket {
    key: MaskKey,
    /// Index of the `SoftMaskPush`.
    push: usize,
    /// Index of the `SoftMaskContent` separator.
    content: usize,
    /// `prims.len()` when the bracket was closed. Coalescing is only sound while
    /// the bracket is still the tail of `prims`.
    end: usize,
    /// Device-space bounding boxes of every operation already inside this
    /// bracket. A new operation coalesces ONLY when its bbox is disjoint from
    /// all of these so overlapping shapes under a partial-opacity soft mask are
    /// masked per-operation per ISO 32000-1 §11.6.5.1.
    content_bboxes: Vec<[f64; 4]>,
    union_bbox: Option<[f64; 4]>,
}

/// Render an ExtGState soft-mask group into `prims` as the mask content of a
/// SoftMaskPush/Content/Pop bracket. The group is placed at the CTM captured
/// when the mask was set.
///
/// `masked_extent` is the device-space clip extent the masked content is being
/// painted under. §11.6.5.2 composites the group against a FULLY OPAQUE backdrop
/// of `/BC` and converts the result to luminosity, so the mask value at every
/// point the group does not paint — including everywhere outside its `/BBox` —
/// is the luminosity of `/BC`, not zero. Painting the backdrop only over the
/// `/BBox` left the rest of the mask surface at luminosity 0, which for a bright
/// `/BC` HIDES content that the file asked to be revealed. Reported by
/// `a-shading`.
///
/// Returns `false` when the group could NOT be rendered — over the recursion or
/// primitive cap, or `/G` missing or not a stream. That is NOT the same as a group
/// that legitimately paints nothing, and the caller must tell them apart: §11.6.5.2
/// makes the mask value 0 wherever the group paints nothing, and the renderer
/// composites the mask with `DST_IN`, so a bracket left EMPTY deletes every
/// primitive inside it. "Too deeply nested to expand the mask" must degrade to
/// unmasked, not to erased.
pub(crate) fn render_soft_mask_group(
    doc: &Document,
    resources: Option<&lopdf::Dictionary>,
    mask: &SoftMask,
    prims: &mut Vec<Prim>,
    depth: u32,
    masked_extent: Option<[f64; 4]>,
) -> bool {
    if depth >= MAX_PATTERN_RECURSION || prims.len() >= MAX_PRIMITIVES {
        return false;
    }
    let mstream = match doc.get_object(mask.group_id) {
        Ok(Object::Stream(s)) => s.clone(),
        _ => return false,
    };
    let mmatrix = mstream.dict.get(b"Matrix").ok().and_then(|o| read_matrix_obj(deref(doc, o).unwrap_or(o))).unwrap_or(IDENTITY);
    let group_ctm = mat_mul(&mmatrix, &mask.ctm);
    let mres = mstream.dict.get(b"Resources").ok()
        .and_then(|o| deref(doc, o))
        .and_then(|o| o.as_dict().ok())
        .cloned();
    // §11.6.5.2 backdrop for luminosity masks. `/BC` is OPTIONAL and its default
    // is "the colour representing a zero luminosity in the group's colour space"
    // — BLACK, not "no backdrop at all". Gating the whole fill on `/BC` being
    // PRESENT treated a defaulted value as an absent feature.
    //
    // The clause says to composite the group against a FULLY OPAQUE backdrop and
    // take the result's luminosity, so the fill also supplies the alpha the
    // consumer's luminosity filter cannot: that filter is an affine ColorMatrix
    // whose alpha row has a 0 coefficient in the A column, and A_out = A_in x
    // luma(RGB) is not expressible as one, so this cannot be fixed on that side.
    // Worked by `hunt-wrong2`: a white group rect at `/ca 0.5` over no backdrop
    // reads as luminosity 1.0 under straight alpha — twice as opaque as the 0.5
    // the clause gives — while over an opaque black backdrop it reads 0.5. Under
    // premultiplied alpha the two already agree, so this is a no-op there and a
    // fix under straight alpha; it cannot make either worse.
    if mask.mask_type == 1 {
        let mres_for_cs = mres.as_ref().or(resources);
        let bc_cs_map = mres_for_cs
            .map(|r| colorspaces_from_resources(doc, r))
            .unwrap_or_default();
        let argb = match &mask.backdrop {
            Some(bc) => {
                let cs = mstream
                    .dict
                    .get(b"Group")
                    .ok()
                    .and_then(|o| deref(doc, o).or(Some(o)))
                    .and_then(|o| o.as_dict().ok())
                    .and_then(|gd| {
                        gd.get(b"CS").ok().and_then(|o| {
                            parse_named_cs(doc, o, mres_for_cs, &bc_cs_map)
                                .or_else(|| parse_cs_kind(doc, Some(o), &bc_cs_map))
                        })
                    });
                cs.as_ref()
                    .and_then(|k| eval_cs_to_rgb(doc, k, bc, &bc_cs_map))
                    .unwrap_or_else(|| match bc.len() {
                        1 => gray_to_argb(bc[0]),
                        3 => rgb_to_argb(bc[0], bc[1], bc[2]),
                        4 => cmyk_to_argb(bc[0], bc[1], bc[2], bc[3]),
                        _ => 0xFF00_0000,
                    })
            }
            None => 0xFF00_0000,
        };
        // The backdrop covers everything the mask is applied to, not just the
        // group's /BBox — see this function's doc comment. The /BBox quad is only
        // the FALLBACK for when there is no extent: that reproduces the OLD,
        // known-wrong behaviour in a case that already had it, whereas an
        // unbounded fill would flood the page with the backdrop colour, which is
        // a worse new failure.
        //
        // So the /BBox is required only on that fallback path. Gating the whole
        // block on it — which is what reading `rect` before this match did —
        // meant a group with no /BBox got no backdrop even when `masked_extent`
        // was Some and the extent needed to paint one was right there. §8.10.2
        // makes /BBox mandatory and a mask group is a form XObject, so that is
        // malformed input, but producers omit it. Residual found by `hunt-wrong2`
        // on the /BC fix below it.
        //
        // Capturing the extent at bracket creation is sound even though
        // `wrap_with_soft_mask` later splices more content into the SAME
        // bracket, because coalescing requires `b.end == start` — the
        // bracket must still be the tail of `prims`. The only operator
        // that can GROW the clip is `Q`, and it pushes a `Prim::ClipPop`
        // per level before restoring the saved bbox, so any growth emits
        // a prim, fails that check and forces a fresh bracket with a
        // freshly sized backdrop. The extent therefore cannot go stale
        // for anything that coalesces in. (Sizing it to the masked
        // CONTENT's extent has no such guarantee and silently
        // under-covers every operation after the first.)
        let poly: Option<Vec<(f64, f64)>> = match masked_extent {
            Some([x0, y0, x1, y1]) => Some(vec![(x0, y0), (x1, y0), (x1, y1), (x0, y1)]),
            None => mstream.dict.get(b"BBox").ok().and_then(|o| read_rect(doc, o)).map(|rect| {
                vec![
                    transform(&group_ctm, rect[0], rect[1]),
                    transform(&group_ctm, rect[2], rect[1]),
                    transform(&group_ctm, rect[2], rect[3]),
                    transform(&group_ctm, rect[0], rect[3]),
                ]
            }),
        };
        if let Some(poly) = poly {
            emit_fill(prims, std::slice::from_ref(&poly), argb, false, 1.0, BlendMode::Normal);
        }
    }
    let msub_ops = crate::content::stream_operations(doc, &mstream);
    if !msub_ops.is_empty() {
        let mgs = GraphicsState {
            ctm: group_ctm,
            soft_mask: None,
            blend_mode: BlendMode::Normal,
            alpha_fill: 1.0,
            alpha_stroke: 1.0,
            ..Default::default()
        };
        let mres_ref = mres.as_ref().or(resources);
        // Same §8.7.4.1 hazard as the `Do` arm: a mask group is a form XObject
        // (§11.6.5.2), so its `/BBox` is the clip its content is drawn under, and a
        // `sh` inside it paints nothing at all without that extent. A mask that
        // paints nothing is uniformly black, which for a luminosity mask hides
        // ALL of the masked content rather than merely mis-toning it.
        let bbox_corners = mstream
            .dict
            .get(b"BBox")
            .ok()
            .and_then(|o| read_rect(doc, o))
            .map(|bb| {
                [
                    transform(&group_ctm, bb[0], bb[1]),
                    transform(&group_ctm, bb[2], bb[1]),
                    transform(&group_ctm, bb[2], bb[3]),
                    transform(&group_ctm, bb[0], bb[3]),
                ]
            });
        let mask_clip_bbox = bbox_corners.as_ref().and_then(quad_device_bbox);
        // Seeding the extent only tells a `sh` how big to rasterize; it does not
        // BOUND anything the group paints. §11.6.5.2 makes the group a form
        // XObject, so §8.10.1's rule applies unchanged — content outside the
        // `/BBox` must read as backdrop — and the `Do` arm already emits this
        // clip. Without it a group whose content overruns its box put mask
        // luminosity where the file said there was none, revealing masked content
        // it should have hidden.
        //
        // Deliberately after the `/BC` backdrop fill above, which covers
        // everything the mask is applied to rather than just the `/BBox`.
        let mut bbox_clipped = false;
        if let Some(c) = bbox_corners {
            if prims.len() < MAX_PRIMITIVES {
                let pts: Vec<(f32, f32)> = c.iter().map(|&(x, y)| (x as f32, y as f32)).collect();
                let po = vec![
                    PathOp::Move(c[0].0 as f32, c[0].1 as f32),
                    PathOp::Line(c[1].0 as f32, c[1].1 as f32),
                    PathOp::Line(c[2].0 as f32, c[2].1 as f32),
                    PathOp::Line(c[3].0 as f32, c[3].1 as f32),
                    PathOp::Close,
                ];
                prims.push(Prim::ClipPush { even_odd: false, pts, path_ops: Some(po) });
                bbox_clipped = true;
            }
        }
        interpret_content_seeded(
            doc,
            &msub_ops,
            mres_ref,
            mgs,
            prims,
            depth + 1,
            false,
            mask_clip_bbox,
        );
        if bbox_clipped {
            // Balanced even if the prim cap was hit inside, to keep the clip stack sane.
            prims.push(Prim::ClipPop);
        }
    }
    true
}

/// Everything needed to wrap already-emitted primitives in a soft mask.
pub(crate) struct SoftMaskWrap<'a> {
    pub prims: &'a mut Vec<Prim>,
    pub start: usize,
    pub doc: &'a Document,
    pub resources: Option<&'a lopdf::Dictionary>,
    pub mask: &'a SoftMask,
    pub depth: u32,
    pub bracket: &'a mut Option<MaskBracket>,
    pub masked_extent: Option<[f64; 4]>,
    pub blend: BlendMode,
}

/// Everything needed to fill a region with a pattern (indirect ObjectId).
#[allow(dead_code)]
pub(crate) struct PatternFill<'a> {
    pub doc: &'a Document,
    pub pattern_id: ObjectId,
    pub polys: &'a [Vec<(f64, f64)>],
    pub even_odd: bool,
    pub pattern_base_ctm: &'a Mat,
    pub base_argb: u32,
    pub alpha_fill: f32,
    pub blend: BlendMode,
    pub cs_resources: &'a HashMap<Vec<u8>, ObjectId>,
    pub prims: &'a mut Vec<Prim>,
    pub depth: u32,
    pub clip_depth: usize,
}

/// Everything needed to fill a region with a pattern by ObjectId or inline Object.
pub(crate) struct PatternFillAny<'a> {
    pub doc: &'a Document,
    pub pattern_id: Option<ObjectId>,
    pub pattern_obj: Option<&'a Object>,
    pub polys: &'a [Vec<(f64, f64)>],
    pub even_odd: bool,
    pub pattern_base_ctm: &'a Mat,
    pub base_argb: u32,
    pub alpha_fill: f32,
    pub blend: BlendMode,
    pub cs_resources: &'a HashMap<Vec<u8>, ObjectId>,
    pub prims: &'a mut Vec<Prim>,
    pub depth: u32,
    pub clip_depth: usize,
}

/// Everything needed to stroke subpaths with a pattern.
pub(crate) struct PatternStroke<'a> {
    pub doc: &'a Document,
    pub pattern_id: Option<ObjectId>,
    pub pattern_obj: Option<&'a Object>,
    pub subpaths: &'a [Vec<(f64, f64)>],
    pub subpaths_user: Option<&'a [Vec<(f64, f64)>]>,
    pub closed_flags: &'a [bool],
    pub gs: &'a GraphicsState,
    pub pattern_base_ctm: &'a Mat,
    pub cs_resources: &'a HashMap<Vec<u8>, ObjectId>,
    pub prims: &'a mut Vec<Prim>,
    pub depth: u32,
    pub clip_depth: usize,
}

/// Everything needed to paint one tiling-pattern cell lattice.
pub(crate) struct TilingPattern<'a> {
    pub doc: &'a Document,
    pub obj: &'a Object,
    pub dict: &'a lopdf::Dictionary,
    pub pmat: &'a Mat,
    pub base_argb: u32,
    pub polys: &'a [Vec<(f64, f64)>],
    pub prims: &'a mut Vec<Prim>,
    pub depth: u32,
    pub alpha: f32,
    pub blend: BlendMode,
}

/// Bracket the primitives appended since `start` with the given soft mask so
/// they are drawn only where the mask is opaque/luminous. No-op if nothing was
/// emitted. Reuses the SoftMaskPush/Content/Pop wire prims.
///
/// §11.6.5.1 makes the soft mask a graphics-state PARAMETER: one mask covers
/// every operation painted while it is set. So when the bracket in `bracket` is
/// still the tail of `prims` and carries the same mask, this operation's
/// primitives are moved inside it instead of opening a second bracket. Opening
/// one per operation re-interprets the mask's whole content stream every time,
/// which on a page with one gradient mask over hundreds of shapes expands the
/// mask hundreds of times and pushes the page past [`MAX_PRIMITIVES`], dropping
/// real content.
///
/// The merge composites the coalesced operations against each other inside the
/// masked layer before the mask is applied, rather than masking each one
/// separately against the backdrop. Those agree exactly for a fully opaque or
/// fully transparent mask and for non-overlapping content — which is what a run
/// of shapes under one mask is in practice — and differ only in the alpha
/// arithmetic where partially-masked content overlaps itself.
pub(crate) fn wrap_with_soft_mask(wrap: SoftMaskWrap<'_>) {
    let SoftMaskWrap { prims, start, doc, resources, mask, depth, bracket, masked_extent, blend } = wrap;
    if start >= prims.len() || prims.len() >= MAX_PRIMITIVES {
        return;
    }
    let key = MaskKey::of(mask, blend);
    let new_bbox = prims_device_bbox(&prims[start..]);
    // Coalesce consecutive operations under the same mask ONLY when blend is
    // Normal AND the new operation's bbox is disjoint from every operation
    // already inside the bracket (`color` #20): overlapping shapes under a
    // partial-opacity mask MUST mask per operation per ISO 32000-1 §11.6.5.1.
    if blend == BlendMode::Normal {
        if let (Some(b), Some(nb)) = (bracket.as_mut(), new_bbox) {
            let disjoint = match b.union_bbox {
                Some(ub) if !bboxes_overlap(&ub, &nb) => true,
                _ => {
                    b.content_bboxes.len() < 64
                        && b.content_bboxes.iter().all(|eb| !bboxes_overlap(eb, &nb))
                }
            };
            if disjoint
                && b.key == key
                && b.end == start
                && b.push < b.content
                && b.content < b.end
                && matches!(prims.get(b.push), Some(Prim::SoftMaskPush { .. }))
                && matches!(prims.get(b.content), Some(Prim::SoftMaskContent))
                && matches!(prims.get(b.end - 1), Some(Prim::SoftMaskPop))
            {
                let added: Vec<Prim> = prims.drain(start..).collect();
                let n = added.len();
                prims.splice(b.content..b.content, added);
                b.content += n;
                b.end += n;
                if b.content_bboxes.len() < 64 {
                    b.content_bboxes.push(nb);
                }
                b.union_bbox = Some(match b.union_bbox {
                    Some(u) => [u[0].min(nb[0]), u[1].min(nb[1]), u[2].max(nb[2]), u[3].max(nb[3])],
                    None => nb,
                });
                return;
            }
        }
    }

    // Color #6: when a non-Normal blend mode is combined with an ExtGState
    // `/SMask`, draw the masked content into the transparent mask layer as
    // Normal (`SRC_OVER`), apply the mask, and composite the masked result
    // onto the page backdrop with `blend` via an outer isolated GroupPush.
    let saved_blends = if blend != BlendMode::Normal {
        reset_top_level_blends(&mut prims[start..])
    } else {
        Vec::new()
    };
    let wrapped_blend = blend != BlendMode::Normal;
    let mut push_idx = start;
    if wrapped_blend {
        prims.insert(
            start,
            Prim::GroupPush { isolated: true, knockout: false, alpha: 1.0, blend },
        );
        push_idx = start + 1;
    }
    prims.insert(push_idx, Prim::SoftMaskPush { mask_type: mask.mask_type });
    let tr_inserted = mask.tr.is_some();
    if let Some(lut) = mask.tr {
        prims.insert(push_idx + 1, Prim::SoftMaskTransfer(Box::new(lut)));
    }
    let content = prims.len();
    prims.push(Prim::SoftMaskContent);
    if !render_soft_mask_group(doc, resources, mask, prims, depth, masked_extent) {
        prims.truncate(content);
        if tr_inserted {
            prims.remove(push_idx + 1);
        }
        prims.remove(push_idx);
        if wrapped_blend {
            prims.remove(start);
            restore_blends(&mut prims[start..], &saved_blends);
        }
        *bracket = None;
        return;
    }
    prims.push(Prim::SoftMaskPop);
    if wrapped_blend {
        prims.push(Prim::GroupPop);
        // Non-Normal blend brackets never coalesce.
        *bracket = None;
    } else {
        let mut content_bboxes = Vec::new();
        if let Some(nb) = new_bbox {
            content_bboxes.push(nb);
        }
        *bracket = Some(MaskBracket {
            key,
            push: push_idx,
            content,
            end: prims.len(),
            content_bboxes,
            union_bbox: new_bbox,
        });
    }
}

/// Axis-aligned device-space bbox of a transformed `/BBox` quad, or `None` when the
/// quad is degenerate or non-finite.
///
/// §8.7.4.1 makes `sh` fill the whole current clip, and `rasterize_shading` paints
/// nothing rather than guess an extent, so every nested content stream has to hand
/// down the box its content is clipped to. Shared by the three that have one: a form
/// XObject's `/BBox` (§8.10.1), a soft-mask group's (§11.6.5.2), a tiling-pattern
/// cell's (§8.7.3.1) and an annotation appearance stream's (§12.5.5).
pub(crate) fn quad_device_bbox(c: &[(f64, f64); 4]) -> Option<[f64; 4]> {
    let xs = c.iter().map(|p| p.0);
    let ys = c.iter().map(|p| p.1);
    let b = [
        xs.clone().fold(f64::INFINITY, f64::min),
        ys.clone().fold(f64::INFINITY, f64::min),
        xs.fold(f64::NEG_INFINITY, f64::max),
        ys.fold(f64::NEG_INFINITY, f64::max),
    ];
    if b.iter().all(|v| v.is_finite()) && b[2] > b[0] && b[3] > b[1] {
        Some(b)
    } else {
        None
    }
}

/// Bounding box (device space) of a set of polygons, or `None` if empty.
fn polys_device_bbox(polys: &[Vec<(f64, f64)>]) -> Option<[f64;4]> {
    let mut x0 = f64::INFINITY; let mut y0 = f64::INFINITY;
    let mut x1 = f64::NEG_INFINITY; let mut y1 = f64::NEG_INFINITY;
    for poly in polys {
        for &(x,y) in poly.iter() {
            x0 = x0.min(x); y0 = y0.min(y); x1 = x1.max(x); y1 = y1.max(y);
        }
    }
    if x1 > x0 && y1 > y0 { Some([x0, y0, x1, y1]) } else { None }
}
