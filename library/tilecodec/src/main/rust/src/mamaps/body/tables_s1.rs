/// Parse the carriageway table: a `u8` [`MarkingConvention`] byte for the whole tile, three
/// reserved bytes, then the same framing [`parse_lanes`] uses — a `u32` entry count, then per entry
/// a `u8` layer id, three reserved bytes, a `u32` record count and that many fixed 6-byte records
/// (`u8` forward, `u8` backward, `u32` solid divider bits, little-endian).
///
/// The convention leads rather than trailing so it is readable without walking the entries, and it
/// is per tile rather than per record because a tile never meaningfully spans two conventions.
///
/// Validation matches [`parse_lanes`] exactly: an entry must name a layer the body carries, entries
/// ascend and are distinct by layer id, and a layer's record vector is exactly as long as its
/// feature vector — a mismatch would misattribute every road's carriageway after the first.
pub(crate) fn parse_carriageways(
    buf: &[u8],
    layers: &[Layer],
) -> Result<(LayerTable<Carriageway>, MarkingConvention, usize)> {
    if buf.len() < 8 {
        return err("a .mamaps carriageway table ends before its header");
    }
    let convention = MarkingConvention::from_byte(buf[0])?;
    if buf[1] != 0 || u16::from_le_bytes([buf[2], buf[3]]) != 0 {
        return err("a .mamaps carriageway table has non-zero reserved bytes");
    }
    let count = u32::from_le_bytes([buf[4], buf[5], buf[6], buf[7]]) as usize;
    if count > layers.len() {
        return err(format!(
            "a .mamaps carriageway table has {count} entries for a body with {} layer(s)",
            layers.len(),
        ));
    }
    let mut at = 8usize;
    let mut table = Vec::with_capacity(count);
    let mut previous: Option<u8> = None;
    for _ in 0..count {
        if at + 8 > buf.len() {
            return err("a .mamaps carriageway table ends inside an entry header");
        }
        let layer_id = buf[at];
        if buf[at + 1] != 0 || u16::from_le_bytes([buf[at + 2], buf[at + 3]]) != 0 {
            return err("a .mamaps carriageway table entry has non-zero reserved bytes");
        }
        let feat_len =
            u32::from_le_bytes([buf[at + 4], buf[at + 5], buf[at + 6], buf[at + 7]]) as usize;
        at += 8;
        if previous.is_some_and(|p| layer_id <= p) {
            return err("a .mamaps carriageway table's entries are not ordered by layer id");
        }
        previous = Some(layer_id);
        let Some(layer) = layers.iter().find(|l| l.layer_id == layer_id) else {
            return err(format!(
                "a .mamaps carriageway table names layer {layer_id}, which the body does not carry"
            ));
        };
        if feat_len != layer.features.len() {
            return err(format!(
                "a .mamaps carriageway table gives layer {layer_id} {feat_len} record(s) for {} \
                 feature(s)",
                layer.features.len(),
            ));
        }
        // Bounded against the slice before allocating, so a corrupt count cannot ask for a
        // gigabyte of `Vec` — the same discipline `parse_lanes` and `parse_layer` apply.
        let bytes = feat_len.checked_mul(CARRIAGEWAY_RECORD_LEN).ok_or_else(|| {
            crate::proto::Error("a .mamaps carriageway table overflows".to_string())
        })?;
        if at + bytes > buf.len() {
            return err("a .mamaps carriageway table's records run past the table");
        }
        let mut rows = Vec::with_capacity(feat_len);
        for _ in 0..feat_len {
            rows.push(Carriageway {
                forward: buf[at],
                backward: buf[at + 1],
                solid_dividers: u32::from_le_bytes([
                    buf[at + 2],
                    buf[at + 3],
                    buf[at + 4],
                    buf[at + 5],
                ]),
            });
            at += CARRIAGEWAY_RECORD_LEN;
        }
        table.push((layer_id, rows));
    }
    let aligned = align4(at);
    if aligned > buf.len() {
        return err("a .mamaps carriageway table's padding runs past the body");
    }
    Ok((table, convention, aligned))
}

/// Serialise a carriageway table, 4-byte aligned. The inverse of [`parse_carriageways`].
pub fn serialize_carriageways(
    carriageways: &[(u8, Vec<Carriageway>)],
    convention: MarkingConvention,
    out: &mut Vec<u8>,
) {
    out.push(convention.to_byte());
    out.extend_from_slice(&[0u8; 3]);
    out.extend_from_slice(&(carriageways.len() as u32).to_le_bytes());
    for (layer_id, entries) in carriageways {
        out.push(*layer_id);
        out.extend_from_slice(&[0u8; 3]);
        out.extend_from_slice(&(entries.len() as u32).to_le_bytes());
        for row in entries {
            out.push(row.forward);
            out.push(row.backward);
            out.extend_from_slice(&row.solid_dividers.to_le_bytes());
        }
    }
    while out.len() % 4 != 0 {
        out.push(0);
    }
}

/// Parse the per-tile heightmap: a `u16` grid side length `dim`, then `dim * dim` `u16` samples,
/// row-major. Returns the grid and the bytes consumed (including 4-byte alignment padding).
///
/// A zero `dim` is refused rather than read as an empty grid: an elevation-free tile omits the
/// section (the flag is clear) instead of writing a degenerate one, so a zero here is corruption.
pub(crate) fn parse_heightmap(buf: &[u8]) -> Result<(Heightmap, usize)> {
    if buf.len() < 2 {
        return err("a .mamaps heightmap ends before its dimension");
    }
    let dim = u16::from_le_bytes([buf[0], buf[1]]);
    if dim == 0 {
        return err("a .mamaps heightmap has a zero dimension");
    }
    let cells = dim as usize * dim as usize;
    let bytes = cells
        .checked_mul(2)
        .ok_or_else(|| crate::proto::Error("a .mamaps heightmap's grid overflows".to_string()))?;
    let mut at = 2usize;
    if at + bytes > buf.len() {
        return err("a .mamaps heightmap's samples run past the body");
    }
    let mut samples = Vec::with_capacity(cells);
    for i in 0..cells {
        let o = at + i * 2;
        samples.push(u16::from_le_bytes([buf[o], buf[o + 1]]));
    }
    at += bytes;
    let aligned = align4(at);
    if aligned > buf.len() {
        return err("a .mamaps heightmap's padding runs past the body");
    }
    Ok((Heightmap { dim, samples }, aligned))
}

/// Serialise a per-tile heightmap, 4-byte aligned. The inverse of [`parse_heightmap`].
pub fn serialize_heightmap(grid: &Heightmap, out: &mut Vec<u8>) {
    out.extend_from_slice(&grid.dim.to_le_bytes());
    for &s in &grid.samples {
        out.extend_from_slice(&s.to_le_bytes());
    }
    while out.len() % 4 != 0 {
        out.push(0);
    }
}

/// The MED (LOCO-I) prediction for sample `(r, c)` of a `d x d` grid from already-known
/// neighbours: left, up and up-left. First row predicts from the left, first column from above,
/// the first sample from sea level (32768). Shared by the encoder and the decoder so they agree.
#[inline]
fn med_predict(s: &[u16], d: usize, r: usize, c: usize) -> u16 {
    if r == 0 && c == 0 {
        return 32768;
    }
    if r == 0 {
        return s[c - 1];
    }
    if c == 0 {
        return s[(r - 1) * d];
    }
    let (l, u, ul) =
        (s[r * d + c - 1] as i32, s[(r - 1) * d + c] as i32, s[(r - 1) * d + c - 1] as i32);
    let (lo, hi) = (l.min(u), l.max(u));
    let p = if ul >= hi {
        lo
    } else if ul <= lo {
        hi
    } else {
        l + u - ul
    };
    p as u16
}

/// Serialise a heightmap as v11 MED residuals: the same `dim` + `dim*dim` u16 layout as
/// [`serialize_heightmap`], each sample replaced by `zigzag((sample - prediction) mod 2^16)`.
/// Flat or smoothly sloping ground becomes runs of tiny values, which is what zstd needs.
pub fn serialize_heightmap_residual(grid: &Heightmap, out: &mut Vec<u8>) {
    let d = grid.dim as usize;
    out.extend_from_slice(&grid.dim.to_le_bytes());
    for r in 0..d {
        for c in 0..d {
            let v = grid.samples[r * d + c];
            let e = v.wrapping_sub(med_predict(&grid.samples, d, r, c)) as i16;
            let zz = ((e << 1) ^ (e >> 15)) as u16;
            out.extend_from_slice(&zz.to_le_bytes());
        }
    }
    while out.len() % 4 != 0 {
        out.push(0);
    }
}

/// Undo [`serialize_heightmap_residual`] in place, in raster order so every prediction reads
/// samples already reconstructed.
pub(crate) fn unresidual_heightmap(grid: &mut Heightmap) {
    let d = grid.dim as usize;
    for r in 0..d {
        for c in 0..d {
            let zz = grid.samples[r * d + c];
            let e = ((zz >> 1) as i16) ^ -((zz & 1) as i16);
            let p = med_predict(&grid.samples, d, r, c);
            grid.samples[r * d + c] = p.wrapping_add(e as u16);
        }
    }
}
