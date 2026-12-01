/// v8 payload: 24-byte records, 12-byte parts.
fn parse_layer_v8(layer_id: u8, feature_count: usize, buf: &[u8]) -> Result<Layer> {
    let features_len = feature_count * FEATURE_RECORD_LEN;
    if features_len > buf.len() {
        return err("a .mamaps layer's features run past its payload");
    }
    let mut features = Vec::with_capacity(feature_count);
    let mut parts_needed = 0usize;
    for i in 0..feature_count {
        let at = i * FEATURE_RECORD_LEN;
        let u16_at = |o: usize| u16::from_le_bytes([buf[at + o], buf[at + o + 1]]);
        let u32_at = |o: usize| {
            u32::from_le_bytes([buf[at + o], buf[at + o + 1], buf[at + o + 2], buf[at + o + 3]])
        };
        let geom_type = buf[at + 4];
        if !matches!(geom_type, GEOM_LINE | GEOM_POLYGON | GEOM_POINT) {
            return err(format!(
                "a .mamaps feature has geometry type {geom_type}, which this format does not carry"
            ));
        }
        let flags = buf[at + 5];
        if flags & !KNOWN_FEATURE_FLAGS != 0 {
            return err("a .mamaps feature sets unknown flags");
        }
        let feature = Feature {
            kind: u16_at(0),
            kind_detail: u16_at(2),
            geom_type,
            flags,
            name_idx: u16_at(6),
            parts_offset: u32_at(8),
            part_count: u32_at(12),
            transit_color: u32_at(16),
            transit_ordinal: buf[at + 20],
            transit_lanes: buf[at + 21],
            transit_taper: buf[at + 22],
            lane_count: buf[at + 23],
        };
        if feature.part_count == 0 {
            return err("a .mamaps feature has no geometry");
        }
        let end = (feature.parts_offset as usize)
            .checked_add(feature.part_count as usize)
            .ok_or_else(|| crate::proto::Error("a .mamaps feature's parts overflow".to_string()))?;
        parts_needed = parts_needed.max(end);
        features.push(feature);
    }

    let parts_at = features_len;
    let parts_len = parts_needed * PART_ENTRY_LEN;
    if parts_at + parts_len > buf.len() {
        return err("a .mamaps layer's parts run past its payload");
    }
    let mut parts = Vec::with_capacity(parts_needed);
    let mut coords_needed = 0usize;
    for i in 0..parts_needed {
        let at = parts_at + i * PART_ENTRY_LEN;
        let u32_at = |o: usize| {
            u32::from_le_bytes([buf[at + o], buf[at + o + 1], buf[at + o + 2], buf[at + o + 3]])
        };
        let winding = u16::from_le_bytes([buf[at + 8], buf[at + 9]]);
        if !matches!(winding, WINDING_OUTER | WINDING_HOLE) {
            return err(format!(
                "a .mamaps part has winding {winding}, which is neither outer nor hole"
            ));
        }
        if u16::from_le_bytes([buf[at + 10], buf[at + 11]]) != 0 {
            return err("a .mamaps part has a non-zero reserved half-word");
        }
        let part = Part { coord_start: u32_at(0), point_count: u32_at(4), winding };
        let end = (part.coord_start as usize).checked_add(part.point_count as usize).ok_or_else(
            || crate::proto::Error("a .mamaps part's coordinates overflow".to_string()),
        )?;
        coords_needed = coords_needed.max(end);
        parts.push(part);
    }

    let coords_at = align4(parts_at + parts_len);
    if coords_at > buf.len() {
        return err("a .mamaps layer's coordinate arena starts past its payload");
    }
    // Walked in parts-table order, because a varint arena has no random access: each part's points
    // are deltas from the one before it, restarting at every part.
    let mut coords = Vec::with_capacity(coords_needed);
    let mut reader = crate::proto::Reader::new(&buf[coords_at..]);
    for part in &parts {
        if part.coord_start as usize != coords.len() {
            return err(format!(
                "a .mamaps part claims to start at point {} but the arena is {} points in",
                part.coord_start,
                coords.len(),
            ));
        }
        let (mut x, mut y) = (0i32, 0i32);
        for _ in 0..part.point_count {
            x += zigzag(reader.uvarint()?);
            y += zigzag(reader.uvarint()?);
            let (Ok(x), Ok(y)) = (i16::try_from(x), i16::try_from(y)) else {
                return err("a .mamaps coordinate delta walks outside the extent an i16 holds");
            };
            coords.push((x, y));
        }
    }
    if coords.len() != coords_needed {
        return err(format!(
            "a .mamaps layer decoded {} points where its parts want {coords_needed}",
            coords.len(),
        ));
    }
    Ok(Layer { layer_id, features, parts, coords })
}

/// v10 payload: narrowed per-layer records, 4-byte parts, shared arena.
///
/// The class is a pure function of the layer id (see
/// `emit_extra::record_class`), so the reader derives the same layout the
/// writer used without a wire bit. Dropped fields read back as their defaults
/// (zero names/details/transit/lanes), and `coord_start` is reconstructed by
/// the arena walk — v10 parts are validated contiguous exactly as v8 requires.
pub(crate) fn parse_layer_v10(
    layer_id: u8,
    feature_count: usize,
    buf: &[u8],
    v12: bool,
) -> Result<Layer> {
    use super::consts::{FEATURE_RECORD_MIN_LEN, FEATURE_RECORD_ROAD_LEN, PART_ENTRY_V10_LEN};
    use super::emit_extra::{is_mixed_layer, record_class, RecordClass};
    let class = record_class(layer_id);
    let mixed = is_mixed_layer(layer_id);
    // Uniform layers stride fixed-width records; mixed layers walk a tag
    // byte per record (0 = Min, 1 = Road) so named lines keep their names.
    let mut features = Vec::with_capacity(feature_count);
    let mut parts_needed = 0usize;
    let mut at = 0usize;
    for _ in 0..feature_count {
        let feature_class = if mixed {
            if at + 1 > buf.len() {
                return err("a .mamaps mixed-layer record ends inside its class tag");
            }
            let wide = match buf[at] {
                0 => false,
                1 => true,
                t => {
                    return err(format!(
                        "a .mamaps mixed-layer record has class tag {t}, which this format does not carry"
                    ));
                }
            };
            at += 1;
            if wide {
                RecordClass::Road
            } else {
                RecordClass::Min
            }
        } else {
            class
        };
        let reclen = match feature_class {
            RecordClass::Min => FEATURE_RECORD_MIN_LEN,
            RecordClass::Road => FEATURE_RECORD_ROAD_LEN,
            RecordClass::Full => FEATURE_RECORD_LEN,
        };
        if at + reclen > buf.len() {
            return err("a .mamaps layer's features run past its payload");
        }
        let u16_at = |o: usize| u16::from_le_bytes([buf[at + o], buf[at + o + 1]]);
        let u32_at = |o: usize| {
            u32::from_le_bytes([buf[at + o], buf[at + o + 1], buf[at + o + 2], buf[at + o + 3]])
        };
        // Field offsets within the class. Min: kind(0) geom(2) flags(3)
        // off(4) cnt(8). Road adds detail(2 in v8 order...) — laid out in
        // emit order: kind, [detail,] geom, flags, [name,] off, cnt, [lane].
        let (kind_detail, name_idx, lane_count, transit);
        let (geom_type, flags, parts_offset, part_count);
        match feature_class {
            RecordClass::Min => {
                kind_detail = 0;
                name_idx = NAME_NONE;
                lane_count = 0;
                transit = (0u32, 0u8, 0u8, 0u8);
                geom_type = buf[at + 2];
                flags = buf[at + 3];
                parts_offset = u32_at(4);
                part_count = u32_at(8);
            }
            RecordClass::Road => {
                kind_detail = u16_at(2);
                name_idx = u16_at(6);
                lane_count = buf[at + 16];
                transit = (0u32, 0u8, 0u8, 0u8);
                geom_type = buf[at + 4];
                flags = buf[at + 5];
                parts_offset = u32_at(8);
                part_count = u32_at(12);
            }
            RecordClass::Full => {
                kind_detail = u16_at(2);
                name_idx = u16_at(6);
                lane_count = buf[at + 23];
                transit = (u32_at(16), buf[at + 20], buf[at + 21], buf[at + 22]);
                geom_type = buf[at + 4];
                flags = buf[at + 5];
                parts_offset = u32_at(8);
                part_count = u32_at(12);
            }
        }
        if !matches!(geom_type, GEOM_LINE | GEOM_POLYGON | GEOM_POINT) {
            return err(format!(
                "a .mamaps feature has geometry type {geom_type}, which this format does not carry"
            ));
        }
        if flags & !KNOWN_FEATURE_FLAGS != 0 {
            return err("a .mamaps feature sets unknown flags");
        }
        let feature = Feature {
            kind: u16_at(0),
            kind_detail,
            geom_type,
            flags,
            name_idx,
            parts_offset,
            part_count,
            transit_color: transit.0,
            transit_ordinal: transit.1,
            transit_lanes: transit.2,
            transit_taper: transit.3,
            lane_count,
        };
        if feature.part_count == 0 {
            return err("a .mamaps feature has no geometry");
        }
        let end = (feature.parts_offset as usize)
            .checked_add(feature.part_count as usize)
            .ok_or_else(|| crate::proto::Error("a .mamaps feature's parts overflow".to_string()))?;
        parts_needed = parts_needed.max(end);
        features.push(feature);
        at += reclen;
    }

    let parts_at = at;
    let parts_len = parts_needed * PART_ENTRY_V10_LEN;
    if parts_at + parts_len > buf.len() {
        return err("a .mamaps layer's parts run past its payload");
    }
    let mut parts = Vec::with_capacity(parts_needed);
    let mut token_parts: Vec<bool> = Vec::with_capacity(parts_needed);
    let mut coords_needed = 0usize;
    for i in 0..parts_needed {
        let at = parts_at + i * PART_ENTRY_V10_LEN;
        let point_count = u32::from(u16::from_le_bytes([buf[at], buf[at + 1]]));
        let pflags = buf[at + 2];
        let allowed = if v12 { 0x01 | super::emit_extra::PART_FLAG_SHARED_RUNS } else { 0x01 };
        if pflags & !allowed != 0 {
            return err(format!("a .mamaps part sets unknown flags {pflags:#04x}"));
        }
        if buf[at + 3] != 0 {
            return err("a .mamaps part has a non-zero reserved byte");
        }
        let winding = if pflags & 0x01 != 0 { WINDING_HOLE } else { WINDING_OUTER };
        // coord_start is reconstructed: v10 parts are contiguous by
        // construction (the writer validates), so the Nth part starts where
        // the arena walk ends.
        token_parts.push(pflags & super::emit_extra::PART_FLAG_SHARED_RUNS != 0);
        let part = Part { coord_start: coords_needed as u32, point_count, winding };
        let end = (part.coord_start as usize).checked_add(part.point_count as usize).ok_or_else(
            || crate::proto::Error("a .mamaps part's coordinates overflow".to_string()),
        )?;
        coords_needed = coords_needed.max(end);
        parts.push(part);
    }

    let coords_at = align4(parts_at + parts_len);
    if coords_at > buf.len() {
        return err("a .mamaps layer's coordinate arena starts past its payload");
    }
    // Identical arena walk to v8: varint deltas restarting at each part.
    let mut coords = Vec::with_capacity(coords_needed);
    let mut reader = crate::proto::Reader::new(&buf[coords_at..]);
    for (pi, part) in parts.iter().enumerate() {
        if part.coord_start as usize != coords.len() {
            return err(format!(
                "a .mamaps part claims to start at point {} but the arena is {} points in",
                part.coord_start,
                coords.len(),
            ));
        }
        if token_parts[pi] {
            decode_part_tokens(&mut reader, &parts, pi, &mut coords)?;
            continue;
        }
        let (mut x, mut y) = (0i32, 0i32);
        for _ in 0..part.point_count {
            x += zigzag(reader.uvarint()?);
            y += zigzag(reader.uvarint()?);
            let (Ok(x), Ok(y)) = (i16::try_from(x), i16::try_from(y)) else {
                return err("a .mamaps coordinate delta walks outside the extent an i16 holds");
            };
            coords.push((x, y));
        }
    }
    if coords.len() != coords_needed {
        return err(format!(
            "a .mamaps layer decoded {} points where its parts want {coords_needed}",
            coords.len(),
        ));
    }
    Ok(Layer { layer_id, features, parts, coords })
}

/// Decode one v12 shared-run part (see `emit_extra::encode_layer_shared_runs`) onto `coords`.
fn decode_part_tokens(
    reader: &mut crate::proto::Reader<'_>,
    parts: &[Part],
    pi: usize,
    coords: &mut Vec<(i16, i16)>,
) -> Result<()> {
    let want = parts[pi].point_count as usize;
    let start_len = coords.len();
    let (mut x, mut y) = (0i32, 0i32);
    while coords.len() - start_len < want {
        let t = reader.uvarint()?;
        let len = (t >> 1) as usize;
        if len == 0 || coords.len() - start_len + len > want {
            return err("a .mamaps shared-run token overruns its part");
        }
        if t & 1 == 0 {
            for _ in 0..len {
                x += zigzag(reader.uvarint()?);
                y += zigzag(reader.uvarint()?);
                let (Ok(xx), Ok(yy)) = (i16::try_from(x), i16::try_from(y)) else {
                    return err("a .mamaps coordinate delta walks outside the extent an i16 holds");
                };
                coords.push((xx, yy));
            }
        } else {
            let r = reader.uvarint()?;
            let back = (r >> 1) as usize;
            let reverse = r & 1 != 0;
            let start = reader.uvarint()? as usize;
            if back == 0 || back > pi {
                return err("a .mamaps shared-run copy names a part that is not earlier");
            }
            let q = &parts[pi - back];
            let qs = q.coord_start as usize;
            let qn = q.point_count as usize;
            let ok = if reverse { start < qn && start + 1 >= len } else { start + len <= qn };
            if !ok {
                return err("a .mamaps shared-run copy runs outside its source part");
            }
            for t in 0..len {
                let p = if reverse { coords[qs + start - t] } else { coords[qs + start + t] };
                coords.push(p);
            }
            let last = coords[coords.len() - 1];
            x = last.0 as i32;
            y = last.1 as i32;
        }
    }
    Ok(())
}

fn zigzag(v: u64) -> i32 {
    crate::proto::zigzag_decode(v) as i32
}
