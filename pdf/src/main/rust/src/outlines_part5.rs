// Tricky TrueType font detection, `skrifa` TrueType bytecode hinting VM, and
// exact Bezier `PathOp` outline extraction (quadratic-to-cubic lossless elevation).

use crate::model::PathOp;
use skrifa::raw::TableProvider;

/// Substrings identifying FreeType / pdf.js "tricky" TrueType fonts whose glyphs
/// rely on TrueType bytecode instructions (`fpgm`/`prep`/glyph programs) to
/// position composite strokes (see pdf.js `tricky_fonts.js` and FreeType `ttobjs.c`).
/// Matched case-insensitively after stripping any 6-uppercase-letter PDF subset tag.
const TRICKY_FONT_NAMES_LOWER: &[&str] = &[
    "cpop",
    "dfgirl-w6-win-bf",
    "dfgothic-eb",
    "dfgyosho-lt",
    "dfhei",
    "dfhsgothic-w5",
    "dfhsmincho-w3",
    "dfhsmincho-w7",
    "dfkaisho-sb",
    "dfkaishu",
    "dfkai-sb",
    "dfming",
    "dlc",
    "huatiankaiti",
    "huatiansongti",
    "ming(for iso10646)",
    "mingliu",
    "mingmedium",
    "pmingliu",
    "mingli43",
    "fzkai",
    "fzsong",
    "stsong",
];

/// Strip a PDF subset prefix (`^[A-Z]{6}\+`) if present.
fn strip_pdf_subset_prefix(name: &str) -> &str {
    let b = name.as_bytes();
    if b.len() >= 7 && b[6] == b'+' && b[..6].iter().all(|c| c.is_ascii_uppercase()) {
        &name[7..]
    } else {
        name
    }
}

/// True if `name` matches any known tricky TrueType font family (case-insensitive,
/// PDF `ABCDEF+` subset prefix stripped).
pub(crate) fn is_tricky_font_name(name: &str) -> bool {
    if name.is_empty() {
        return false;
    }
    let stripped = strip_pdf_subset_prefix(name);
    if stripped.is_empty() {
        return false;
    }
    let lower = stripped.to_ascii_lowercase();
    TRICKY_FONT_NAMES_LOWER.iter().any(|needle| lower.contains(needle))
}

/// Heuristic for unnamed/subsetted TrueType fonts that carry non-empty `fpgm` +
/// `prep` tables AND at least one composite glyph with `WE_HAVE_INSTRUCTIONS`
/// whose components are piled at `(0, 0)` awaiting bytecode displacement.
fn has_tricky_composite_bytecode(font: &skrifa::FontRef<'_>) -> bool {
    let fpgm = font.data_for_tag(skrifa::Tag::new(b"fpgm")).map(|d| d.as_bytes()).unwrap_or(&[]);
    let prep = font.data_for_tag(skrifa::Tag::new(b"prep")).map(|d| d.as_bytes()).unwrap_or(&[]);
    if fpgm.is_empty() || prep.is_empty() {
        return false;
    }
    let Ok(head) = font.head() else { return false };
    let Ok(maxp) = font.maxp() else { return false };
    let Ok(loca) = font.loca(Some(head.index_to_loc_format() == 1)) else { return false };
    let Ok(glyf) = font.glyf() else { return false };
    let glyf_bytes = glyf.offset_data().as_bytes();
    let num_glyphs = maxp.num_glyphs() as usize;

    for gid in 0..num_glyphs {
        let (Some(start), Some(end)) = (loca.get_raw(gid), loca.get_raw(gid + 1)) else {
            continue;
        };
        let (start, end) = (start as usize, end as usize);
        if end <= start || end - start < 10 || end > glyf_bytes.len() {
            continue;
        }
        let g = &glyf_bytes[start..end];
        let num_contours = i16::from_be_bytes([g[0], g[1]]);
        if num_contours >= 0 {
            continue; // Simple glyph
        }
        if composite_has_stacked_origin_instructions(&g[10..]) {
            return true;
        }
    }
    false
}

/// Inspect a composite glyph's component list (starting after the 10-byte glyph
/// header). Returns true when `WE_HAVE_INSTRUCTIONS` is set with non-empty
/// bytecode AND at least two components are positioned at `(0, 0)` via XY offsets.
fn composite_has_stacked_origin_instructions(mut data: &[u8]) -> bool {
    const ARG_1_AND_2_ARE_WORDS: u16 = 0x0001;
    const ARGS_ARE_XY_VALUES: u16 = 0x0002;
    const WE_HAVE_A_SCALE: u16 = 0x0008;
    const MORE_COMPONENTS: u16 = 0x0020;
    const WE_HAVE_AN_X_AND_Y_SCALE: u16 = 0x0040;
    const WE_HAVE_A_TWO_BY_TWO: u16 = 0x0080;
    const WE_HAVE_INSTRUCTIONS: u16 = 0x0100;

    let mut has_instructions = false;
    let mut zero_xy_components = 0usize;

    for _ in 0..64 {
        if data.len() < 4 {
            return false;
        }
        let flags = u16::from_be_bytes([data[0], data[1]]);
        data = &data[4..]; // skip flags + glyphIndex

        let (arg1, arg2) = if (flags & ARG_1_AND_2_ARE_WORDS) != 0 {
            if data.len() < 4 {
                return false;
            }
            let a1 = i16::from_be_bytes([data[0], data[1]]) as i32;
            let a2 = i16::from_be_bytes([data[2], data[3]]) as i32;
            data = &data[4..];
            (a1, a2)
        } else {
            if data.len() < 2 {
                return false;
            }
            let a1 = data[0] as i8 as i32;
            let a2 = data[1] as i8 as i32;
            data = &data[2..];
            (a1, a2)
        };

        if (flags & ARGS_ARE_XY_VALUES) != 0 && arg1 == 0 && arg2 == 0 {
            zero_xy_components += 1;
        }

        let xform_bytes = if (flags & WE_HAVE_A_SCALE) != 0 {
            2
        } else if (flags & WE_HAVE_AN_X_AND_Y_SCALE) != 0 {
            4
        } else if (flags & WE_HAVE_A_TWO_BY_TWO) != 0 {
            8
        } else {
            0
        };
        if data.len() < xform_bytes {
            return false;
        }
        data = &data[xform_bytes..];

        if (flags & WE_HAVE_INSTRUCTIONS) != 0 {
            has_instructions = true;
        }
        if (flags & MORE_COMPONENTS) == 0 {
            break;
        }
    }

    if !has_instructions || zero_xy_components < 2 || data.len() < 2 {
        return false;
    }
    let instr_len = u16::from_be_bytes([data[0], data[1]]) as usize;
    instr_len > 0 && data.len() >= 2 + instr_len
}

/// Detect whether an sfnt TrueType font requires TrueType bytecode execution
/// (tricky font) via:
/// 1. PDF `/BaseFont` name (`is_tricky_font_name`),
/// 2. sfnt `name` table family/full/PostScript names (`is_tricky_font_name`),
/// 3. FreeType / pdf.js `cvt`/`fpgm`/`prep` checksums (`skrifa::require_interpreter`),
/// 4. Structural heuristic (`fpgm` + `prep` + composite glyphs with bytecode &
///    multiple components stacked at `(0, 0)`).
pub(crate) fn is_tricky_sfnt(data: &[u8], face_index: u32, base_font: &str) -> bool {
    use skrifa::outline::OutlineGlyphFormat;
    use skrifa::MetadataProvider;

    let Ok(font) = skrifa::FontRef::from_index(data, face_index) else {
        return false;
    };
    let outlines = font.outline_glyphs();
    if outlines.format() != Some(OutlineGlyphFormat::Glyf) {
        return false;
    }
    if is_tricky_font_name(base_font) {
        return true;
    }
    if outlines.require_interpreter() {
        return true;
    }
    // Check all `name` table family / full / PostScript strings (catches names
    // longer than skrifa's 18-byte internal buffer or non-default name IDs).
    if let Ok(face) = ttf_parser::Face::parse(data, face_index) {
        for rec in face.names() {
            if matches!(rec.name_id, 1 | 4 | 6 | 16) {
                if let Some(s) = rec.to_string() {
                    if is_tricky_font_name(&s) {
                        return true;
                    }
                }
            }
        }
    }
    has_tricky_composite_bytecode(&font)
}

/// Construct a `skrifa` TrueType bytecode `HintingInstance` running
/// `Engine::Interpreter` with `Target::Mono` at `Size::new(upm as f32)` (1 px ==
/// 1 font unit, backward-compatibility disabled so both X and Y bytecode
/// displacements execute). Returns `None` if `fpgm`/`prep` execution fails.
pub(crate) fn build_tricky_hinter(
    data: &[u8],
    face_index: u32,
    upm: f64,
) -> Option<skrifa::outline::HintingInstance> {
    use skrifa::instance::{LocationRef, Size};
    use skrifa::outline::{Engine, HintingInstance, HintingOptions, Target};
    use skrifa::MetadataProvider;

    if !(16.0..=16384.0).contains(&upm) {
        return None;
    }
    let font = skrifa::FontRef::from_index(data, face_index).ok()?;
    let outlines = font.outline_glyphs();
    let options = HintingOptions { engine: Engine::Interpreter, target: Target::Mono };
    HintingInstance::new(&outlines, Size::new(upm as f32), LocationRef::default(), options).ok()
}

/// Exact Bezier `PathOp` outline builder implementing both `skrifa::outline::OutlinePen`
/// and `ttf_parser::OutlineBuilder`. Quadratic TrueType curves `(p0, q, p2)` are
/// elevated losslessly to exact cubics:
/// `c1 = p0 + (2/3)*(q - p0)`, `c2 = p2 + (2/3)*(q - p2)`.
pub(crate) struct PathOpBuilder {
    ops: Vec<PathOp>,
    pos: (f64, f64),
    in_subpath: bool,
    subpath_has_segments: bool,
    subpath_start_idx: usize,
}

impl PathOpBuilder {
    pub(crate) fn new() -> Self {
        Self {
            ops: Vec::new(),
            pos: (0.0, 0.0),
            in_subpath: false,
            subpath_has_segments: false,
            subpath_start_idx: 0,
        }
    }

    pub(crate) fn move_to_f64(&mut self, x: f64, y: f64) {
        self.close_subpath();
        self.subpath_start_idx = self.ops.len();
        self.ops.push(PathOp::Move(x as f32, y as f32));
        self.pos = (x, y);
        self.in_subpath = true;
        self.subpath_has_segments = false;
    }

    pub(crate) fn line_to_f64(&mut self, x: f64, y: f64) {
        if !self.in_subpath {
            self.move_to_f64(self.pos.0, self.pos.1);
        }
        self.ops.push(PathOp::Line(x as f32, y as f32));
        self.pos = (x, y);
        self.subpath_has_segments = true;
    }

    pub(crate) fn quad_to_f64(&mut self, qx: f64, qy: f64, x: f64, y: f64) {
        if !self.in_subpath {
            self.move_to_f64(self.pos.0, self.pos.1);
        }
        let (x0, y0) = self.pos;
        let c1x = x0 + (2.0 / 3.0) * (qx - x0);
        let c1y = y0 + (2.0 / 3.0) * (qy - y0);
        let c2x = x + (2.0 / 3.0) * (qx - x);
        let c2y = y + (2.0 / 3.0) * (qy - y);
        self.ops.push(PathOp::Cubic(
            c1x as f32, c1y as f32, c2x as f32, c2y as f32, x as f32, y as f32,
        ));
        self.pos = (x, y);
        self.subpath_has_segments = true;
    }

    pub(crate) fn curve_to_f64(&mut self, c1x: f64, c1y: f64, c2x: f64, c2y: f64, x: f64, y: f64) {
        if !self.in_subpath {
            self.move_to_f64(self.pos.0, self.pos.1);
        }
        self.ops.push(PathOp::Cubic(
            c1x as f32, c1y as f32, c2x as f32, c2y as f32, x as f32, y as f32,
        ));
        self.pos = (x, y);
        self.subpath_has_segments = true;
    }

    pub(crate) fn close_subpath(&mut self) {
        if self.in_subpath {
            if self.subpath_has_segments {
                self.ops.push(PathOp::Close);
            } else {
                self.ops.truncate(self.subpath_start_idx);
            }
            self.in_subpath = false;
            self.subpath_has_segments = false;
        }
    }

    /// Append another `PathOpBuilder`'s finished operations translated by `(dx, dy)`
    /// (used by Type 1 `seac` accent composition).
    pub(crate) fn append_translated(&mut self, other: Self, dx: f64, dy: f64) {
        self.close_subpath();
        let (dx, dy) = (dx as f32, dy as f32);
        for op in other.finish() {
            let shifted = match op {
                PathOp::Move(x, y) => PathOp::Move(x + dx, y + dy),
                PathOp::Line(x, y) => PathOp::Line(x + dx, y + dy),
                PathOp::Cubic(x1, y1, x2, y2, x, y) => {
                    PathOp::Cubic(x1 + dx, y1 + dy, x2 + dx, y2 + dy, x + dx, y + dy)
                }
                PathOp::Close => PathOp::Close,
            };
            self.ops.push(shifted);
        }
    }

    pub(crate) fn finish(mut self) -> Vec<PathOp> {
        self.close_subpath();
        self.ops
    }
}

impl skrifa::outline::OutlinePen for PathOpBuilder {
    fn move_to(&mut self, x: f32, y: f32) {
        self.move_to_f64(x as f64, y as f64);
    }
    fn line_to(&mut self, x: f32, y: f32) {
        self.line_to_f64(x as f64, y as f64);
    }
    fn quad_to(&mut self, cx0: f32, cy0: f32, x: f32, y: f32) {
        self.quad_to_f64(cx0 as f64, cy0 as f64, x as f64, y as f64);
    }
    fn curve_to(&mut self, cx0: f32, cy0: f32, cx1: f32, cy1: f32, x: f32, y: f32) {
        self.curve_to_f64(cx0 as f64, cy0 as f64, cx1 as f64, cy1 as f64, x as f64, y as f64);
    }
    fn close(&mut self) {
        self.close_subpath();
    }
}

impl ttf_parser::OutlineBuilder for PathOpBuilder {
    fn move_to(&mut self, x: f32, y: f32) {
        self.move_to_f64(x as f64, y as f64);
    }
    fn line_to(&mut self, x: f32, y: f32) {
        self.line_to_f64(x as f64, y as f64);
    }
    fn quad_to(&mut self, x1: f32, y1: f32, x: f32, y: f32) {
        self.quad_to_f64(x1 as f64, y1 as f64, x as f64, y as f64);
    }
    fn curve_to(&mut self, x1: f32, y1: f32, x2: f32, y2: f32, x: f32, y: f32) {
        self.curve_to_f64(x1 as f64, y1 as f64, x2 as f64, y2 as f64, x as f64, y as f64);
    }
    fn close(&mut self) {
        self.close_subpath();
    }
}

/// Adapter so `skrifa` can emit hinted outlines into `ContourBuilder`.
struct ContourPen<'a>(&'a mut ContourBuilder);

impl skrifa::outline::OutlinePen for ContourPen<'_> {
    fn move_to(&mut self, x: f32, y: f32) {
        self.0.move_to(x as f64, y as f64);
    }
    fn line_to(&mut self, x: f32, y: f32) {
        self.0.line_to(x as f64, y as f64);
    }
    fn quad_to(&mut self, cx0: f32, cy0: f32, x: f32, y: f32) {
        self.0.quad_to(cx0 as f64, cy0 as f64, x as f64, y as f64);
    }
    fn curve_to(&mut self, cx0: f32, cy0: f32, cx1: f32, cy1: f32, x: f32, y: f32) {
        self.0.curve_to(cx0 as f64, cy0 as f64, cx1 as f64, cy1 as f64, x as f64, y as f64);
    }
    fn close(&mut self) {
        self.0.close();
    }
}

/// Draw a hinted glyph via `skrifa`'s TrueType bytecode VM into flattened contours.
/// Returns `Err(())` on any parse/hinting failure so callers fall back cleanly to
/// unhinted extraction.
fn draw_skrifa_hinted_contours(
    data: &[u8],
    face_index: u32,
    gid: u16,
    upm: f64,
    hinter: &skrifa::outline::HintingInstance,
) -> Result<Vec<Vec<(f64, f64)>>, ()> {
    use skrifa::outline::DrawSettings;
    use skrifa::MetadataProvider;

    let font = skrifa::FontRef::from_index(data, face_index).map_err(|_| ())?;
    let outlines = font.outline_glyphs();
    let glyph = outlines.get(skrifa::GlyphId::from(gid)).ok_or(())?;
    let mut cb = ContourBuilder::adaptive(upm);
    let mut pen = ContourPen(&mut cb);
    glyph.draw(DrawSettings::hinted(hinter, false), &mut pen).map_err(|_| ())?;
    Ok(cb.finish())
}

/// Draw a hinted glyph via `skrifa`'s TrueType bytecode VM into exact `PathOp`s.
/// Returns `Err(())` on any parse/hinting failure so callers fall back cleanly to
/// unhinted extraction.
fn draw_skrifa_hinted_ops(
    data: &[u8],
    face_index: u32,
    gid: u16,
    hinter: &skrifa::outline::HintingInstance,
) -> Result<Vec<PathOp>, ()> {
    use skrifa::outline::DrawSettings;
    use skrifa::MetadataProvider;

    let font = skrifa::FontRef::from_index(data, face_index).map_err(|_| ())?;
    let outlines = font.outline_glyphs();
    let glyph = outlines.get(skrifa::GlyphId::from(gid)).ok_or(())?;
    let mut builder = PathOpBuilder::new();
    glyph.draw(DrawSettings::hinted(hinter, false), &mut builder).map_err(|_| ())?;
    Ok(builder.finish())
}

/// Convert pre-flattened polyline contours (legacy `GlyphProgram::Type1`) to `PathOp`s.
fn contours_to_path_ops(contours: &[Vec<(f64, f64)>]) -> Vec<PathOp> {
    let mut ops = Vec::new();
    for c in contours {
        if c.len() < 2 {
            continue;
        }
        let first = c[0];
        ops.push(PathOp::Move(first.0 as f32, first.1 as f32));
        let last_idx = if c.len() >= 3 {
            let last = c[c.len() - 1];
            if (last.0 - first.0).abs() <= 1e-9 && (last.1 - first.1).abs() <= 1e-9 {
                c.len() - 1
            } else {
                c.len()
            }
        } else {
            c.len()
        };
        for &(x, y) in &c[1..last_idx] {
            ops.push(PathOp::Line(x as f32, y as f32));
        }
        ops.push(PathOp::Close);
    }
    ops
}
