//! Parsing and serialisation helpers for AVIF gain-map (`tmap`) metadata.
//!
//! [`gain_map_metadata_bytes`] and [`GainMapParams`] are used by
//! [`crate::avif_container`] when muxing Ultra HDR stills; the parsing
//! helpers verify emitted containers in unit tests.

#[cfg(test)]
use crate::avif_mux::{parse_boxes, read_uint, BoxSpan};

/// Gain-map metadata (single channel), mirroring
/// `com.vayunmathur.camera.domain.GainMapParams` on the Kotlin side.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct GainMapParams {
    pub min: f32,
    pub max: f32,
    pub gamma: f32,
    pub offset_sdr: f32,
    pub offset_hdr: f32,
    pub hdr_capacity_min: f32,
    pub hdr_capacity_max: f32,
}

impl Default for GainMapParams {
    fn default() -> Self {
        Self {
            min: 0.0,
            max: 2.0,
            gamma: 1.0,
            offset_sdr: 0.0,
            offset_hdr: 0.0,
            hdr_capacity_min: 0.0,
            hdr_capacity_max: 2.0,
        }
    }
}

const FRACTION_DENOMINATOR: f32 = 1_000_000.0;

fn write_fraction(out: &mut Vec<u8>, value: f32, signed: bool) {
    let numerator = (value * FRACTION_DENOMINATOR).round();
    if signed {
        out.extend_from_slice(&(numerator as i32).to_be_bytes());
    } else {
        out.extend_from_slice(&(numerator.max(0.0) as u32).to_be_bytes());
    }
    out.extend_from_slice(&(FRACTION_DENOMINATOR as u32).to_be_bytes());
}

#[cfg(test)]
fn read_fraction(bytes: &[u8], pos: &mut usize, signed: bool) -> Option<f32> {
    let numerator = if signed {
        i32::from_be_bytes(bytes.get(*pos..*pos + 4)?.try_into().ok()?) as f32
    } else {
        u32::from_be_bytes(bytes.get(*pos..*pos + 4)?.try_into().ok()?) as f32
    };
    *pos += 4;
    let denominator = u32::from_be_bytes(bytes.get(*pos..*pos + 4)?.try_into().ok()?) as f32;
    *pos += 4;
    if denominator == 0.0 {
        return None;
    }
    Some(numerator / denominator)
}

/// Serialises the `tmap` item payload (57 bytes).
pub fn gain_map_metadata_bytes(params: &GainMapParams) -> Vec<u8> {
    let mut out = Vec::with_capacity(57);
    write_fraction(&mut out, params.min, true);
    write_fraction(&mut out, params.max, true);
    write_fraction(&mut out, params.gamma, false);
    write_fraction(&mut out, params.offset_sdr, true);
    write_fraction(&mut out, params.offset_hdr, true);
    write_fraction(&mut out, params.hdr_capacity_min, false);
    write_fraction(&mut out, params.hdr_capacity_max, false);
    out.push(1); // use_base_colour_space
    out
}

/// Parses a `tmap` item payload written by [`gain_map_metadata_bytes`].
#[cfg(test)]
pub fn parse_gain_map_metadata(bytes: &[u8]) -> Option<GainMapParams> {
    let mut pos = 0usize;
    let params = GainMapParams {
        min: read_fraction(bytes, &mut pos, true)?,
        max: read_fraction(bytes, &mut pos, true)?,
        gamma: read_fraction(bytes, &mut pos, false)?,
        offset_sdr: read_fraction(bytes, &mut pos, true)?,
        offset_hdr: read_fraction(bytes, &mut pos, true)?,
        hdr_capacity_min: read_fraction(bytes, &mut pos, false)?,
        hdr_capacity_max: read_fraction(bytes, &mut pos, false)?,
    };
    Some(params)
}

/// One parsed `iprp` association entry.
#[cfg(test)]
pub(crate) struct IpmaEntry {
    pub(crate) item_id: u32,
    pub(crate) properties: Vec<u16>, // raw associations, essential bit kept
}

#[cfg(test)]
pub(crate) struct ParsedIprp {
    pub(crate) ipco_boxes: Vec<Vec<u8>>,
    pub(crate) entries: Vec<IpmaEntry>,
    pub(crate) flags: u32,
}

/// Parses `ipco` (raw child boxes) and `ipma` (entries) of an `iprp`.
#[cfg(test)]
pub(crate) fn parse_iprp(bytes: &[u8], iprp: &BoxSpan) -> Option<ParsedIprp> {
    let children = parse_boxes(bytes, iprp.payload.clone());
    let ipco = children.iter().find(|b| &b.typ == b"ipco")?;
    let ipma = children.iter().find(|b| &b.typ == b"ipma")?;
    let ipco_boxes: Vec<Vec<u8>> = parse_boxes(bytes, ipco.payload.clone())
        .iter()
        .map(|b| bytes[b.start..b.payload.end].to_vec())
        .collect();
    let version = *bytes.get(ipma.payload.start)?;
    let flags =
        u32::from_be_bytes(bytes.get(ipma.payload.start..ipma.payload.start + 4)?.try_into().ok()?);
    let mut pos = ipma.payload.start + 4;
    // ISO/IEC 23008-12 §9.3.2 writes entry_count as u32; accept u16 fallback.
    let entry_count = if flags & 1 != 0 {
        read_uint(bytes, &mut pos, 4)? as usize
    } else {
        let as_u16 = read_uint(bytes, &mut pos, 2)? as usize;
        if as_u16 == 0 {
            read_uint(bytes, &mut pos, 2)? as usize
        } else {
            as_u16
        }
    };
    let mut entries = Vec::with_capacity(entry_count);
    for _ in 0..entry_count {
        let item_id = if version >= 1 {
            read_uint(bytes, &mut pos, 4)? as u32
        } else {
            read_uint(bytes, &mut pos, 2)? as u32
        };
        let count = read_uint(bytes, &mut pos, 1)? as usize;
        let large_index = (flags & 1) != 0;
        let mut properties = Vec::with_capacity(count);
        for _ in 0..count {
            let raw = if large_index {
                read_uint(bytes, &mut pos, 2)? as u16
            } else {
                read_uint(bytes, &mut pos, 1)? as u16
            };
            properties.push(raw);
        }
        entries.push(IpmaEntry { item_id, properties });
    }
    Some(ParsedIprp { ipco_boxes, entries, flags })
}

/// Locates one item's extents via `iloc` (absolute offset/length pairs).
#[cfg(test)]
pub(crate) fn item_extents(bytes: &[u8], iloc: &BoxSpan, want_id: u32) -> Option<Vec<u8>> {
    let mut pos = iloc.payload.start + 4;
    let version = *bytes.get(iloc.payload.start)?;
    let sizes = *bytes.get(pos)?;
    pos += 1;
    let offset_size = (sizes >> 4) as usize;
    let length_size = (sizes & 0x0F) as usize;
    let base_sizes = *bytes.get(pos)?;
    pos += 1;
    let base_offset_size = (base_sizes >> 4) as usize;
    let index_size = (base_sizes & 0x0F) as usize;
    let item_count = if version == 2 {
        read_uint(bytes, &mut pos, 4)? as usize
    } else {
        read_uint(bytes, &mut pos, 2)? as usize
    };
    for _ in 0..item_count {
        let id_bytes = if version == 2 { 4 } else { 2 };
        let item_id = read_uint(bytes, &mut pos, id_bytes)? as u32;
        if version == 1 || version == 2 {
            read_uint(bytes, &mut pos, 2)?;
        }
        read_uint(bytes, &mut pos, 2)?;
        let base_offset = read_uint(bytes, &mut pos, base_offset_size)?;
        let extent_count = read_uint(bytes, &mut pos, 2)? as usize;
        let mut data = Vec::new();
        let found = item_id == want_id;
        for _ in 0..extent_count {
            if (version == 1 || version == 2) && index_size > 0 {
                read_uint(bytes, &mut pos, index_size)?;
            }
            let offset = read_uint(bytes, &mut pos, offset_size)?;
            let length = read_uint(bytes, &mut pos, length_size)? as usize;
            if found {
                let start = (base_offset + offset) as usize;
                data.extend_from_slice(bytes.get(start..start + length)?);
            }
        }
        if found {
            return Some(data);
        }
    }
    None
}

#[cfg(test)]
pub(crate) fn primary_id_of(bytes: &[u8], children: &[BoxSpan]) -> Option<u32> {
    let pitm = children.iter().find(|b| &b.typ == b"pitm")?;
    let version = *bytes.get(pitm.payload.start)?;
    if version == 1 {
        Some(u32::from_be_bytes(
            bytes.get(pitm.payload.start + 4..pitm.payload.start + 8)?.try_into().ok()?,
        ))
    } else {
        Some(u16::from_be_bytes(
            bytes.get(pitm.payload.start + 4..pitm.payload.start + 6)?.try_into().ok()?,
        ) as u32)
    }
}

#[cfg(test)]
pub(crate) fn infe_id_and_type(bytes: &[u8], infe: &BoxSpan) -> Option<(u32, [u8; 4])> {
    let p = infe.payload.start + 4;
    let id = u16::from_be_bytes(bytes.get(p..p + 2)?.try_into().ok()?) as u32;
    let typ: [u8; 4] = bytes.get(p + 4..p + 8)?.try_into().ok()?;
    Some((id, typ))
}

/// What the gain-map parser found in a file (test proof).
#[cfg(test)]
#[derive(Debug, Clone, PartialEq)]
pub struct GainMapInfo {
    pub params: GainMapParams,
    pub gain_width: u32,
    pub gain_height: u32,
    pub gain_bitstream_len: usize,
}

/// Parses an AVIF for its `tmap` gain map. `None` when absent/broken.
#[cfg(test)]
pub fn avif_gain_map(bytes: &[u8]) -> Option<GainMapInfo> {
    let top = parse_boxes(bytes, 0..bytes.len());
    let meta = top.iter().find(|b| &b.typ == b"meta")?;
    let children = parse_boxes(bytes, (meta.payload.start + 4)..meta.payload.end);
    let primary_id = primary_id_of(bytes, &children)?;
    let iinf = children.iter().find(|b| &b.typ == b"iinf")?;
    let mut pos = iinf.payload.start + 4;
    let version = *bytes.get(iinf.payload.start)?;
    if version == 1 {
        read_uint(bytes, &mut pos, 4)?;
    } else {
        read_uint(bytes, &mut pos, 2)?;
    }
    let infes = parse_boxes(bytes, pos..iinf.payload.end);
    let mut tmap_item_id = None;
    for infe in &infes {
        let (id, typ) = infe_id_and_type(bytes, infe)?;
        if &typ == b"tmap" {
            tmap_item_id = Some(id);
        }
    }
    let tmap_item_id = tmap_item_id?;
    let iref = children.iter().find(|b| &b.typ == b"iref")?;
    let iref_version = *bytes.get(iref.payload.start)?;
    let id_bytes = if iref_version == 1 { 4 } else { 2 };
    let ref_boxes = parse_boxes(bytes, (iref.payload.start + 4)..iref.payload.end);
    let mut tmap_refs = Vec::new();
    for rb in &ref_boxes {
        if &rb.typ != b"dimg" {
            continue;
        }
        let mut p = rb.payload.start;
        let from = read_uint(bytes, &mut p, id_bytes)? as u32;
        if from != tmap_item_id {
            continue;
        }
        let count = read_uint(bytes, &mut p, 2)? as usize;
        for _ in 0..count {
            tmap_refs.push(read_uint(bytes, &mut p, id_bytes)? as u32);
        }
    }
    if tmap_refs.len() != 2 || tmap_refs[1] != primary_id {
        return None;
    }
    let gain_item_id = tmap_refs[0];
    let iloc = children.iter().find(|b| &b.typ == b"iloc")?;
    let tmap_data = item_extents(bytes, iloc, tmap_item_id)?;
    let params = parse_gain_map_metadata(&tmap_data)?;
    let gain_data = item_extents(bytes, iloc, gain_item_id)?;
    let iprp = children.iter().find(|b| &b.typ == b"iprp")?;
    let parsed_iprp = parse_iprp(bytes, iprp)?;
    let gain_entry = parsed_iprp.entries.iter().find(|e| e.item_id == gain_item_id)?;
    let index_mask: u16 = if (parsed_iprp.flags & 1) != 0 { 0x7FFF } else { 0x7F };
    let mut gain_width = 0u32;
    let mut gain_height = 0u32;
    for raw_assoc in &gain_entry.properties {
        let index = raw_assoc & index_mask;
        let raw = parsed_iprp.ipco_boxes.get((index as usize).checked_sub(1)?)?;
        if raw.len() >= 8 && &raw[4..8] == b"ispe" {
            gain_width = u32::from_be_bytes(raw.get(12..16)?.try_into().ok()?);
            gain_height = u32::from_be_bytes(raw.get(16..20)?.try_into().ok()?);
        }
    }
    Some(GainMapInfo { params, gain_width, gain_height, gain_bitstream_len: gain_data.len() })
}
