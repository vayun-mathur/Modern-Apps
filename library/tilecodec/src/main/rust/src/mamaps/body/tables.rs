use super::consts::{BODY_HEADER_LEN, CARRIAGEWAY_RECORD_LEN, LAYER_INDEX_LEN};
use super::model::{Carriageway, Heightmap, LaneTurns, Layer, MarkingConvention};
use crate::proto::{err, Result};

/// A per-layer table: `(layer id, records for that layer)` entries, ascending by layer id.
pub(crate) type LayerTable<T> = Vec<(u8, Vec<T>)>;

/// The unaligned end of the last layer payload, as the index declares it.
///
/// Payload offsets and lengths live in the body's layer index (`index_end` is where the index
/// itself - plus extended counts - ends). Payloads are laid out in index order from the aligned
/// `index_end`, so the trailing sections start at the aligned maximum of their ends.
///
/// Floored at `index_end`: an empty body (no layers) is header-only, and a trailing section -
/// when present - starts past the index, never inside it.
pub(crate) fn payloads_end(buf: &[u8], layer_count: usize, index_end: usize) -> Result<usize> {
    let mut end = index_end;
    for i in 0..layer_count {
        let at = BODY_HEADER_LEN + i * LAYER_INDEX_LEN;
        let offset =
            u32::from_le_bytes([buf[at + 4], buf[at + 5], buf[at + 6], buf[at + 7]]) as usize;
        let length =
            u32::from_le_bytes([buf[at + 8], buf[at + 9], buf[at + 10], buf[at + 11]]) as usize;
        let payload_end = offset
            .checked_add(length)
            .ok_or_else(|| crate::proto::Error("a .mamaps layer's extent overflows".to_string()))?;
        end = end.max(payload_end);
    }
    Ok(end)
}

/// Parse a v2 name table: `u16` count then length-prefixed UTF-8 strings. Returns the table and
/// the bytes consumed (including 4-byte alignment padding).
///
/// A 0xFF length byte is a continuation chunk of the *same* name (the writer splits names past
/// 255 bytes); any shorter chunk ends the name. An exact multiple of 255 carries a terminating
/// zero chunk, so the parser cannot mistake the next name's bytes for a continuation.
pub(crate) fn parse_names(buf: &[u8]) -> Result<(Vec<String>, usize)> {
    if buf.len() < 2 {
        return err("a .mamaps name table ends before its count");
    }
    let count = u16::from_le_bytes([buf[0], buf[1]]) as usize;
    let mut at = 2usize;
    let mut names = Vec::with_capacity(count);
    for _ in 0..count {
        let mut bytes = Vec::new();
        loop {
            if at >= buf.len() {
                return err("a .mamaps name table ends inside its names");
            }
            let len = buf[at] as usize;
            at += 1;
            if at + len > buf.len() {
                return err("a .mamaps name runs past the name table");
            }
            bytes.extend_from_slice(&buf[at..at + len]);
            at += len;
            // A full 255-byte chunk continues the same name; anything shorter ends it.
            if len < 255 {
                break;
            }
        }
        let name = std::str::from_utf8(&bytes)
            .map_err(|_| crate::proto::Error("a .mamaps name is not UTF-8".to_string()))?;
        names.push(name.to_string());
    }
    let aligned = align4(at);
    if aligned > buf.len() {
        return err("a .mamaps name table's padding runs past the body");
    }
    Ok((names, aligned))
}

/// Serialise a name table: `u16` count then `u8`-length-prefixed UTF-8, 4-byte aligned.
///
/// Names longer than 255 bytes are split into 255-byte continuation chunks (a 0xFF length byte
/// continues the current name). Byte contents are arbitrary UTF-8, split on byte — never char —
/// boundaries; the parser only needs the byte count to match.
pub fn serialize_names(names: &[String]) -> Vec<u8> {
    let mut out = Vec::new();
    out.extend_from_slice(&(names.len() as u16).to_le_bytes());
    for name in names {
        let bytes = name.as_bytes();
        let mut at = 0usize;
        // At least one chunk even for the empty string, so empty and missing stay distinct on
        // the wire (both parse back to "").
        loop {
            let take = (bytes.len() - at).min(255);
            out.push(take as u8);
            out.extend_from_slice(&bytes[at..at + take]);
            at += take;
            // A full 255-byte chunk continues; a short one ends the name. A name whose length
            // is an exact multiple of 255 needs a terminating zero chunk.
            if take < 255 {
                break;
            }
            if at >= bytes.len() {
                out.push(0);
                break;
            }
        }
    }
    while out.len() % 4 != 0 {
        out.push(0);
    }
    out
}

/// Round up to the next 4-byte boundary, so every section starts where a reader can slice it.
pub(crate) fn align4(at: usize) -> usize {
    (at + 3) & !3
}

/// Parse the feature id table: `u32` entry count, then per entry a `u8` layer id, three reserved
/// bytes, a `u32` id count and that many `u64` ids. Returns the table and the bytes consumed
/// (including 4-byte alignment padding).
///
/// Ids are fixed-width rather than varint because they are unsorted OSM element ids: within one
/// tile there is no ordering to delta against, and a varint over a ~35-bit tagged id averages
/// five bytes to save three off eight.
///
/// Validated against `layers`, which is already parsed by the time this runs: an entry must name
/// a layer the body actually carries, entries must be ascending and distinct by layer id, and a
/// layer's id vector must be exactly as long as its feature vector. A short or long vector would
/// silently misattribute every id after the first mismatch.
pub(crate) fn parse_ids(buf: &[u8], layers: &[Layer]) -> Result<(LayerTable<u64>, usize)> {
    if buf.len() < 4 {
        return err("a .mamaps id table ends before its count");
    }
    let count = u32::from_le_bytes([buf[0], buf[1], buf[2], buf[3]]) as usize;
    if count > layers.len() {
        return err(format!(
            "a .mamaps id table has {count} entries for a body with {} layer(s)",
            layers.len(),
        ));
    }
    let mut at = 4usize;
    let mut table = Vec::with_capacity(count);
    let mut previous: Option<u8> = None;
    for _ in 0..count {
        if at + 8 > buf.len() {
            return err("a .mamaps id table ends inside an entry header");
        }
        let layer_id = buf[at];
        if buf[at + 1] != 0 || u16::from_le_bytes([buf[at + 2], buf[at + 3]]) != 0 {
            return err("a .mamaps id table entry has non-zero reserved bytes");
        }
        let ids_len =
            u32::from_le_bytes([buf[at + 4], buf[at + 5], buf[at + 6], buf[at + 7]]) as usize;
        at += 8;
        if previous.is_some_and(|p| layer_id <= p) {
            return err("a .mamaps id table's entries are not ordered by layer id");
        }
        previous = Some(layer_id);
        let Some(layer) = layers.iter().find(|l| l.layer_id == layer_id) else {
            return err(format!(
                "a .mamaps id table names layer {layer_id}, which the body does not carry"
            ));
        };
        if ids_len != layer.features.len() {
            return err(format!(
                "a .mamaps id table gives layer {layer_id} {ids_len} id(s) for {} feature(s)",
                layer.features.len(),
            ));
        }
        // Bounded against the slice before allocating, so a corrupt count cannot ask for a
        // gigabyte of `Vec` — the same discipline `parse_layer` applies to its counts.
        let bytes = ids_len.checked_mul(8).ok_or_else(|| {
            crate::proto::Error("a .mamaps id table's entry overflows".to_string())
        })?;
        if at + bytes > buf.len() {
            return err("a .mamaps id table's ids run past the table");
        }
        let mut ids = Vec::with_capacity(ids_len);
        for i in 0..ids_len {
            let o = at + i * 8;
            ids.push(u64::from_le_bytes([
                buf[o],
                buf[o + 1],
                buf[o + 2],
                buf[o + 3],
                buf[o + 4],
                buf[o + 5],
                buf[o + 6],
                buf[o + 7],
            ]));
        }
        at += bytes;
        table.push((layer_id, ids));
    }
    let aligned = align4(at);
    if aligned > buf.len() {
        return err("a .mamaps id table's padding runs past the body");
    }
    Ok((table, aligned))
}

/// Serialise a feature id table, 4-byte aligned. The inverse of [`parse_ids`].
pub fn serialize_ids(ids: &[(u8, Vec<u64>)], out: &mut Vec<u8>) {
    out.extend_from_slice(&(ids.len() as u32).to_le_bytes());
    for (layer_id, entries) in ids {
        out.push(*layer_id);
        out.extend_from_slice(&[0u8; 3]);
        out.extend_from_slice(&(entries.len() as u32).to_le_bytes());
        for id in entries {
            out.extend_from_slice(&id.to_le_bytes());
        }
    }
    while out.len() % 4 != 0 {
        out.push(0);
    }
}

/// Parse the region-link table. Byte-identical in shape to the id table (see [`parse_ids`]): a
/// `u32` entry count, then per entry a `u8` layer id, three reserved bytes, a `u32` link count and
/// that many `u64` tagged relation ids. Kept a separate section (its own body flag) so the two are
/// independent — a `places` layer carries both an id table (node ids) and a region-link table
/// (boundary relation ids), and neither implies the other. Same validation as [`parse_ids`].
pub(crate) fn parse_region_links(buf: &[u8], layers: &[Layer]) -> Result<(LayerTable<u64>, usize)> {
    if buf.len() < 4 {
        return err("a .mamaps region-link table ends before its count");
    }
    let count = u32::from_le_bytes([buf[0], buf[1], buf[2], buf[3]]) as usize;
    if count > layers.len() {
        return err(format!(
            "a .mamaps region-link table has {count} entries for a body with {} layer(s)",
            layers.len(),
        ));
    }
    let mut at = 4usize;
    let mut table = Vec::with_capacity(count);
    let mut previous: Option<u8> = None;
    for _ in 0..count {
        if at + 8 > buf.len() {
            return err("a .mamaps region-link table ends inside an entry header");
        }
        let layer_id = buf[at];
        if buf[at + 1] != 0 || u16::from_le_bytes([buf[at + 2], buf[at + 3]]) != 0 {
            return err("a .mamaps region-link table entry has non-zero reserved bytes");
        }
        let links_len =
            u32::from_le_bytes([buf[at + 4], buf[at + 5], buf[at + 6], buf[at + 7]]) as usize;
        at += 8;
        if previous.is_some_and(|p| layer_id <= p) {
            return err("a .mamaps region-link table's entries are not ordered by layer id");
        }
        previous = Some(layer_id);
        let Some(layer) = layers.iter().find(|l| l.layer_id == layer_id) else {
            return err(format!(
                "a .mamaps region-link table names layer {layer_id}, which the body does not carry"
            ));
        };
        if links_len != layer.features.len() {
            return err(format!(
                "a .mamaps region-link table gives layer {layer_id} {links_len} link(s) for {} feature(s)",
                layer.features.len(),
            ));
        }
        let bytes = links_len.checked_mul(8).ok_or_else(|| {
            crate::proto::Error("a .mamaps region-link table's entry overflows".to_string())
        })?;
        if at + bytes > buf.len() {
            return err("a .mamaps region-link table's links run past the table");
        }
        let mut links = Vec::with_capacity(links_len);
        for i in 0..links_len {
            let o = at + i * 8;
            links.push(u64::from_le_bytes([
                buf[o],
                buf[o + 1],
                buf[o + 2],
                buf[o + 3],
                buf[o + 4],
                buf[o + 5],
                buf[o + 6],
                buf[o + 7],
            ]));
        }
        at += bytes;
        table.push((layer_id, links));
    }
    let aligned = align4(at);
    if aligned > buf.len() {
        return err("a .mamaps region-link table's padding runs past the body");
    }
    Ok((table, aligned))
}

/// Serialise a region-link table, 4-byte aligned. The inverse of [`parse_region_links`].
pub fn serialize_region_links(links: &[(u8, Vec<u64>)], out: &mut Vec<u8>) {
    out.extend_from_slice(&(links.len() as u32).to_le_bytes());
    for (layer_id, entries) in links {
        out.push(*layer_id);
        out.extend_from_slice(&[0u8; 3]);
        out.extend_from_slice(&(entries.len() as u32).to_le_bytes());
        for id in entries {
            out.extend_from_slice(&id.to_le_bytes());
        }
    }
    while out.len() % 4 != 0 {
        out.push(0);
    }
}

/// Parse the turn-lane table: `u32` entry count, then per entry a `u8` layer id, three reserved
/// bytes, a `u32` feature count and that many per-feature records. A per-feature record is a `u8`
/// forward lane count, a `u8` backward lane count, then that many `u16` masks each (forward then
/// backward), little-endian. Returns the table and the bytes consumed (including 4-byte padding).
///
/// The same shape and validation as [`parse_ids`]: an entry must name a layer the body carries,
/// entries ascend and are distinct by layer id, and a layer's turn vector is exactly as long as
/// its feature vector — a mismatch would misattribute every feature's lanes after the first.
pub(crate) fn parse_lanes(buf: &[u8], layers: &[Layer]) -> Result<(LayerTable<LaneTurns>, usize)> {
    if buf.len() < 4 {
        return err("a .mamaps turn-lane table ends before its count");
    }
    let count = u32::from_le_bytes([buf[0], buf[1], buf[2], buf[3]]) as usize;
    if count > layers.len() {
        return err(format!(
            "a .mamaps turn-lane table has {count} entries for a body with {} layer(s)",
            layers.len(),
        ));
    }
    let mut at = 4usize;
    let mut table = Vec::with_capacity(count);
    let mut previous: Option<u8> = None;
    for _ in 0..count {
        if at + 8 > buf.len() {
            return err("a .mamaps turn-lane table ends inside an entry header");
        }
        let layer_id = buf[at];
        if buf[at + 1] != 0 || u16::from_le_bytes([buf[at + 2], buf[at + 3]]) != 0 {
            return err("a .mamaps turn-lane table entry has non-zero reserved bytes");
        }
        let feat_len =
            u32::from_le_bytes([buf[at + 4], buf[at + 5], buf[at + 6], buf[at + 7]]) as usize;
        at += 8;
        if previous.is_some_and(|p| layer_id <= p) {
            return err("a .mamaps turn-lane table's entries are not ordered by layer id");
        }
        previous = Some(layer_id);
        let Some(layer) = layers.iter().find(|l| l.layer_id == layer_id) else {
            return err(format!(
                "a .mamaps turn-lane table names layer {layer_id}, which the body does not carry"
            ));
        };
        if feat_len != layer.features.len() {
            return err(format!(
                "a .mamaps turn-lane table gives layer {layer_id} {feat_len} record(s) for {} \
                 feature(s)",
                layer.features.len(),
            ));
        }
        let mut turns = Vec::with_capacity(feat_len);
        for _ in 0..feat_len {
            if at + 2 > buf.len() {
                return err("a .mamaps turn-lane record ends inside its counts");
            }
            let (fwd_len, bwd_len) = (buf[at] as usize, buf[at + 1] as usize);
            at += 2;
            // Bounded against the slice before allocating, so a corrupt count cannot ask for a
            // gigabyte of `Vec` — the same discipline `parse_ids` and `parse_layer` apply.
            let masks = fwd_len + bwd_len;
            let bytes = masks.checked_mul(2).ok_or_else(|| {
                crate::proto::Error("a .mamaps turn-lane record overflows".to_string())
            })?;
            if at + bytes > buf.len() {
                return err("a .mamaps turn-lane record's masks run past the table");
            }
            let read = |n: usize, at: &mut usize| -> Vec<u16> {
                let mut v = Vec::with_capacity(n);
                for _ in 0..n {
                    v.push(u16::from_le_bytes([buf[*at], buf[*at + 1]]));
                    *at += 2;
                }
                v
            };
            let forward = read(fwd_len, &mut at);
            let backward = read(bwd_len, &mut at);
            turns.push(LaneTurns { forward, backward });
        }
        table.push((layer_id, turns));
    }
    let aligned = align4(at);
    if aligned > buf.len() {
        return err("a .mamaps turn-lane table's padding runs past the body");
    }
    Ok((table, aligned))
}

/// Serialise a turn-lane table, 4-byte aligned. The inverse of [`parse_lanes`].
pub fn serialize_lanes(turn_lanes: &[(u8, Vec<LaneTurns>)], out: &mut Vec<u8>) {
    out.extend_from_slice(&(turn_lanes.len() as u32).to_le_bytes());
    for (layer_id, entries) in turn_lanes {
        out.push(*layer_id);
        out.extend_from_slice(&[0u8; 3]);
        out.extend_from_slice(&(entries.len() as u32).to_le_bytes());
        for turns in entries {
            out.push(turns.forward.len() as u8);
            out.push(turns.backward.len() as u8);
            for mask in turns.forward.iter().chain(&turns.backward) {
                out.extend_from_slice(&mask.to_le_bytes());
            }
        }
    }
    while out.len() % 4 != 0 {
        out.push(0);
    }
}

include!("tables_s1.rs");
