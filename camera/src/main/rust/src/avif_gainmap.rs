//! AVIF Ultra HDR gain-map mux (ISO 21496-1 gain map, AVIF `tmap`).
//!
//! An Ultra HDR AVIF carries three image items: the SDR base (the
//! existing primary `av01` item), a hidden grayscale gain-map `av01`
//! item, and a derived `tmap` item. The `tmap` item's `dimg` reference
//! lists `[gain-map item, base item]` and its extent holds the
//! single-channel gain-map metadata as seven fractions
//! (min, max, gamma, offsetSdr, offsetHdr, hdrCapacityMin,
//! hdrCapacityMax), each an `i32`/`u32` numerator over a `u32`
//! denominator, followed by one byte `useBaseColourSpace` (1). A
//! viewer that understands `tmap` reconstructs HDR as
//! `hdr = sdr * 2^(min + gain^gamma * (max - min))` (per channel, in
//! linear light, scaled by the display headroom); every other viewer
//! shows the base item unchanged, which is the SDR fallback.
//!
//! The mux splices the gain-map image (encoded here with the same
//! ravif encoder as the base) into an already-encoded base AVIF,
//! following the same rebuild rules as the Exif mux in
//! [`crate::avif_mux`]: `iinf`/`iloc`/`iref`/`iprp` are rebuilt,
//! post-`meta` extents shift by the `meta` growth, and new item data
//! lands in a trailing `mdat`. Anything unrecognised returns `None`
//! so Kotlin falls back to JPEG_R rather than shipping a bad file.

use crate::avif::{encode_avif_with_depth, encode_avif_with_exif};
use crate::avif_gainmap_parse::{
    build_ipma, infe_id_and_type, parse_iprp, primary_id_of, GainMapParams, IpmaEntry,
};
use crate::avif_mux::{parse_boxes, read_uint, BoxSpan};
use jni_bridge::jni_fn;

use crate::avif_gainmap_parse::item_extents;
pub use crate::avif_gainmap_parse::{
    avif_gain_map, gain_map_metadata_bytes, parse_gain_map_metadata,
};

fn box_bytes(typ: &[u8; 4], payload: &[u8]) -> Option<Vec<u8>> {
    let size = u32::try_from(payload.len().checked_add(8)?).ok()?;
    let mut out = Vec::with_capacity(size as usize);
    out.extend_from_slice(&size.to_be_bytes());
    out.extend_from_slice(typ);
    out.extend_from_slice(payload);
    Some(out)
}

/// Muxes a grayscale gain map into an already-encoded base AVIF.
/// `gain_gray.len() == gain_width * gain_height` (one byte per pixel:
/// the encoded gain, see `GainMapParams`). Returns `None` on any
/// layout this mux does not understand.
pub fn mux_avif_gain_map(
    base_avif: &[u8],
    gain_gray: &[u8],
    gain_width: usize,
    gain_height: usize,
    params: &GainMapParams,
    quality: f32,
    speed: u8,
) -> Option<Vec<u8>> {
    if base_avif.len() < 12 || &base_avif[4..8] != b"ftyp" {
        return None;
    }
    if gain_width == 0 || gain_height == 0 || gain_gray.len() != gain_width * gain_height {
        return None;
    }
    if avif_gain_map(base_avif).is_some() {
        return None; // already Ultra HDR
    }
    // Encode the 8-bit grayscale gain map as its own 8-bit AVIF, then
    // harvest its bitstream and property boxes for splicing into the base file.
    let gain_rgba: Vec<u8> = gain_gray.iter().flat_map(|g| [*g, *g, *g, 255u8]).collect();
    let gain_avif = encode_avif_with_depth(
        &gain_rgba,
        gain_width,
        gain_height,
        quality,
        speed,
        None,
        ravif::BitDepth::Eight,
    )?;
    let (gain_bitstream, gain_props) = harvest_gain_item(&gain_avif)?;

    let top = parse_boxes(base_avif, 0..base_avif.len());
    let meta = top.iter().find(|b| &b.typ == b"meta")?;
    let children = parse_boxes(base_avif, (meta.payload.start + 4)..meta.payload.end);
    let raw_child = |b: &BoxSpan| base_avif[b.start..b.payload.end].to_vec();
    let primary_id = primary_id_of(base_avif, &children)?;

    // --- iinf: new ids, infe entries for gain (hidden av01) + tmap.
    let iinf = children.iter().find(|b| &b.typ == b"iinf")?;
    let iinf_version = *base_avif.get(iinf.payload.start)?;
    let (count_len, entry_count) = if iinf_version == 1 {
        (
            4usize,
            u32::from_be_bytes(
                base_avif.get(iinf.payload.start + 4..iinf.payload.start + 8)?.try_into().ok()?,
            ) as usize,
        )
    } else {
        (
            2usize,
            u16::from_be_bytes(
                base_avif.get(iinf.payload.start + 4..iinf.payload.start + 6)?.try_into().ok()?,
            ) as usize,
        )
    };
    let infes = parse_boxes(base_avif, (iinf.payload.start + 4 + count_len)..iinf.payload.end);
    let mut max_id: u32 = primary_id;
    for infe in &infes {
        let (id, typ) = infe_id_and_type(base_avif, infe)?;
        if &typ == b"tmap" {
            return None;
        }
        max_id = max_id.max(id);
    }
    let gain_id = max_id.checked_add(1)?;
    let tmap_id = max_id.checked_add(2)?;
    if tmap_id > u16::MAX as u32 {
        return None;
    }
    let make_infe = |id: u32, typ: &[u8; 4], hidden: bool| -> Option<Vec<u8>> {
        let mut payload = Vec::new();
        // FullBox header: version byte first, then 3 flag bytes (flag bit
        // 0 = hidden). A big-endian u32 here would encode version 0.
        payload.extend_from_slice(&[2, 0, 0, if hidden { 1 } else { 0 }]);
        payload.extend_from_slice(&(id as u16).to_be_bytes());
        payload.extend_from_slice(&0u16.to_be_bytes());
        payload.extend_from_slice(typ);
        payload.push(0);
        box_bytes(b"infe", &payload)
    };
    let mut iinf_payload = Vec::new();
    iinf_payload.extend_from_slice(base_avif.get(iinf.payload.start..iinf.payload.start + 4)?);
    if iinf_version == 1 {
        iinf_payload.extend_from_slice(&((entry_count + 2) as u32).to_be_bytes());
    } else {
        iinf_payload.extend_from_slice(&((entry_count + 2) as u16).to_be_bytes());
    }
    for infe in &infes {
        iinf_payload.extend_from_slice(&raw_child(infe));
    }
    iinf_payload.extend_from_slice(&make_infe(gain_id, b"av01", true)?);
    iinf_payload.extend_from_slice(&make_infe(tmap_id, b"tmap", false)?);
    let iinf_box = box_bytes(b"iinf", &iinf_payload)?;

    // --- iprp: append gain properties, add ipma entries.
    let iprp = children.iter().find(|b| &b.typ == b"iprp")?;
    let (mut ipco_boxes, mut ipma_entries, ipma_version, ipma_flags) = parse_iprp(base_avif, iprp)?;
    let base_ipco_count = ipco_boxes.len() as u16;
    let large_index = (ipma_flags & 1) != 0 || (base_ipco_count as usize + gain_props.len()) > 0x7F;
    let src_large_index = (ipma_flags & 1) != 0;
    let src_index_mask: u16 = if src_large_index { 0x7FFF } else { 0x7F };
    let src_essential_mask: u16 = if src_large_index { 0x8000 } else { 0x80 };
    let dst_essential_mask: u16 = if large_index { 0x8000 } else { 0x80 };
    if large_index && !src_large_index {
        for entry in &mut ipma_entries {
            for prop in &mut entry.properties {
                let ess = (*prop & 0x80) != 0;
                let idx = *prop & 0x7F;
                *prop = if ess { 0x8000 | idx } else { idx };
            }
        }
    }
    let mut gain_indices = Vec::new();
    for (i, (essential, box_data)) in gain_props.iter().enumerate() {
        ipco_boxes.push(box_data.clone());
        let idx = base_ipco_count + 1 + i as u16;
        gain_indices.push(if *essential { dst_essential_mask | idx } else { idx });
    }
    let _ = src_essential_mask;
    // tmap shares the base item's ispe (same dimensions).
    let base_entry = ipma_entries.iter().find(|e| e.item_id == primary_id)?;
    let dst_index_mask: u16 = if large_index { 0x7FFF } else { 0x7F };
    let mut tmap_indices = Vec::new();
    for raw_assoc in &base_entry.properties {
        let index = raw_assoc & dst_index_mask;
        let raw = ipco_boxes.get((index as usize).checked_sub(1)?)?;
        if raw.len() >= 8 && &raw[4..8] == b"ispe" {
            tmap_indices.push(*raw_assoc);
        }
    }
    if tmap_indices.is_empty() {
        return None;
    }
    ipma_entries.push(IpmaEntry { item_id: gain_id, properties: gain_indices });
    ipma_entries.push(IpmaEntry { item_id: tmap_id, properties: tmap_indices });
    let mut ipco_payload = Vec::new();
    for raw in &ipco_boxes {
        ipco_payload.extend_from_slice(raw);
    }
    let iprp_box = {
        let mut payload = Vec::new();
        payload.extend_from_slice(&box_bytes(b"ipco", &ipco_payload)?);
        payload.extend_from_slice(&build_ipma(&ipma_entries, ipma_version, large_index)?);
        box_bytes(b"iprp", &payload)?
    };
    let _ = src_index_mask;

    // --- iref: dimg tmap -> [gain, base]
    let make_dimg = |id_bytes: usize| -> Option<Vec<u8>> {
        // SingleItemTypeReferenceBox payload: from_item_ID,
        // reference_count, to_item_IDs — no version/flags of its own.
        let mut payload = Vec::new();
        if id_bytes == 4 {
            payload.extend_from_slice(&tmap_id.to_be_bytes());
            payload.extend_from_slice(&2u16.to_be_bytes());
            payload.extend_from_slice(&gain_id.to_be_bytes());
            payload.extend_from_slice(&primary_id.to_be_bytes());
        } else {
            payload.extend_from_slice(&(tmap_id as u16).to_be_bytes());
            payload.extend_from_slice(&2u16.to_be_bytes());
            payload.extend_from_slice(&(gain_id as u16).to_be_bytes());
            payload.extend_from_slice(&(primary_id as u16).to_be_bytes());
        }
        box_bytes(b"dimg", &payload)
    };
    let (iref_box, iref_is_new) = match children.iter().find(|b| &b.typ == b"iref") {
        Some(iref) => {
            let version = *base_avif.get(iref.payload.start)?;
            let id_bytes = if version == 1 { 4 } else { 2 };
            let mut payload = base_avif.get(iref.payload.start..iref.payload.end)?.to_vec();
            payload.extend_from_slice(&make_dimg(id_bytes)?);
            (box_bytes(b"iref", &payload)?, false)
        }
        None => {
            let mut payload = Vec::new();
            payload.extend_from_slice(&0u32.to_be_bytes());
            payload.extend_from_slice(&make_dimg(2)?);
            (box_bytes(b"iref", &payload)?, true)
        }
    };

    // --- iloc: rebuilt at fixed layout, existing extents shifted.
    let iloc_old = children.iter().find(|b| &b.typ == b"iloc")?;
    let iloc_items = parse_iloc_items(base_avif, iloc_old)?;
    if iloc_items.iter().any(|i| i.construction_method != 0) {
        return None;
    }
    let tmap_metadata = gain_map_metadata_bytes(params);
    let new_items_len = iloc_items.len() + 2;
    let iloc_payload_len = 8usize
        + iloc_items.iter().map(|i| 8 + i.extents.len() * 8).sum::<usize>()
        + (8 + 8) // gain item, one extent
        + (8 + 8); // tmap item, one extent
    let _ = new_items_len;
    let iloc_box_len = iloc_payload_len + 8;

    let mut meta_len = 4usize;
    for child in &children {
        meta_len += match &child.typ {
            b"iinf" => iinf_box.len(),
            b"iloc" => iloc_box_len,
            b"iref" => iref_box.len(),
            b"iprp" => iprp_box.len(),
            _ => child.payload.end - child.start,
        };
    }
    if iref_is_new {
        meta_len += iref_box.len();
    }
    let new_meta_total = meta_len + 8;
    let old_meta_total = meta.payload.end - meta.start;
    let delta = new_meta_total as i64 - old_meta_total as i64;
    let mdat_start = (base_avif.len() as i64 + delta) as usize;
    let gain_offset = mdat_start + 8;
    let tmap_offset = gain_offset + gain_bitstream.len();

    let mut iloc_payload = Vec::new();
    iloc_payload.extend_from_slice(&[1u8, 0, 0, 0]);
    iloc_payload.push((4 << 4) | 4);
    iloc_payload.push(0);
    iloc_payload.extend_from_slice(&((iloc_items.len() + 2) as u16).to_be_bytes());
    let shift = |offset: u64| -> Option<u32> {
        let adjusted =
            if offset as usize >= meta.payload.end { offset as i64 + delta } else { offset as i64 };
        u32::try_from(adjusted).ok()
    };
    for item in &iloc_items {
        iloc_payload.extend_from_slice(&(item.item_id as u16).to_be_bytes());
        iloc_payload.extend_from_slice(&0u16.to_be_bytes());
        iloc_payload.extend_from_slice(&0u16.to_be_bytes());
        iloc_payload.extend_from_slice(&(item.extents.len() as u16).to_be_bytes());
        for &(offset, length) in &item.extents {
            iloc_payload.extend_from_slice(&shift(offset)?.to_be_bytes());
            iloc_payload.extend_from_slice(&(length as u32).to_be_bytes());
        }
    }
    for (id, offset, len) in
        [(gain_id, gain_offset, gain_bitstream.len()), (tmap_id, tmap_offset, tmap_metadata.len())]
    {
        iloc_payload.extend_from_slice(&(id as u16).to_be_bytes());
        iloc_payload.extend_from_slice(&0u16.to_be_bytes());
        iloc_payload.extend_from_slice(&0u16.to_be_bytes());
        iloc_payload.extend_from_slice(&1u16.to_be_bytes());
        iloc_payload.extend_from_slice(&(offset as u32).to_be_bytes());
        iloc_payload.extend_from_slice(&(len as u32).to_be_bytes());
    }
    let iloc_box = box_bytes(b"iloc", &iloc_payload)?;
    debug_assert_eq!(iloc_box.len(), iloc_box_len);

    // --- Reassemble.
    let mut out = Vec::with_capacity(tmap_offset + tmap_metadata.len());
    out.extend_from_slice(&base_avif[..meta.start]);
    let meta_box = {
        let mut payload = Vec::with_capacity(meta_len);
        payload.extend_from_slice(base_avif.get(meta.payload.start..meta.payload.start + 4)?);
        for child in &children {
            match &child.typ {
                b"iinf" => payload.extend_from_slice(&iinf_box),
                b"iloc" => payload.extend_from_slice(&iloc_box),
                b"iref" => payload.extend_from_slice(&iref_box),
                b"iprp" => payload.extend_from_slice(&iprp_box),
                _ => payload.extend_from_slice(&raw_child(child)),
            }
        }
        if iref_is_new {
            payload.extend_from_slice(&iref_box);
        }
        box_bytes(b"meta", &payload)?
    };
    out.extend_from_slice(&meta_box);
    out.extend_from_slice(&base_avif[meta.payload.end..]);
    debug_assert_eq!(out.len(), mdat_start);
    let mut mdat_payload = Vec::with_capacity(gain_bitstream.len() + tmap_metadata.len());
    mdat_payload.extend_from_slice(&gain_bitstream);
    mdat_payload.extend_from_slice(&tmap_metadata);
    out.extend_from_slice(&box_bytes(b"mdat", &mdat_payload)?);
    Some(out)
}

/// Extracts (bitstream, (essential, property box)) of the primary item of a
/// standalone ravif-encoded gain-map AVIF.
fn harvest_gain_item(gain_avif: &[u8]) -> Option<(Vec<u8>, Vec<(bool, Vec<u8>)>)> {
    let top = parse_boxes(gain_avif, 0..gain_avif.len());
    let meta = top.iter().find(|b| &b.typ == b"meta")?;
    let children = parse_boxes(gain_avif, (meta.payload.start + 4)..meta.payload.end);
    let primary_id = primary_id_of(gain_avif, &children)?;
    let iloc = children.iter().find(|b| &b.typ == b"iloc")?;
    let bitstream = item_extents(gain_avif, iloc, primary_id)?;
    let iprp = children.iter().find(|b| &b.typ == b"iprp")?;
    let (ipco_boxes, ipma_entries, _, ipma_flags) = parse_iprp(gain_avif, iprp)?;
    let entry = ipma_entries.iter().find(|e| e.item_id == primary_id)?;
    let large_index = (ipma_flags & 1) != 0;
    let index_mask: u16 = if large_index { 0x7FFF } else { 0x7F };
    let essential_mask: u16 = if large_index { 0x8000 } else { 0x80 };
    let mut props = Vec::new();
    for raw in &entry.properties {
        let index = raw & index_mask;
        let essential = (raw & essential_mask) != 0;
        props.push((essential, ipco_boxes.get((index as usize).checked_sub(1)?)?.clone()));
    }
    Some((bitstream, props))
}

struct SimpleIlocItem {
    item_id: u32,
    construction_method: u16,
    extents: Vec<(u64, u64)>,
}

fn parse_iloc_items(bytes: &[u8], iloc: &BoxSpan) -> Option<Vec<SimpleIlocItem>> {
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
    let mut items = Vec::with_capacity(item_count);
    for _ in 0..item_count {
        let id_bytes = if version == 2 { 4 } else { 2 };
        let item_id = read_uint(bytes, &mut pos, id_bytes)? as u32;
        let construction =
            if version == 1 || version == 2 { read_uint(bytes, &mut pos, 2)? as u16 } else { 0 };
        read_uint(bytes, &mut pos, 2)?;
        let base_offset = read_uint(bytes, &mut pos, base_offset_size)?;
        let extent_count = read_uint(bytes, &mut pos, 2)? as usize;
        let mut extents = Vec::with_capacity(extent_count);
        for _ in 0..extent_count {
            if (version == 1 || version == 2) && index_size > 0 {
                read_uint(bytes, &mut pos, index_size)?;
            }
            let offset = read_uint(bytes, &mut pos, offset_size)?;
            let length = read_uint(bytes, &mut pos, length_size)?;
            extents.push((base_offset + offset, length));
        }
        items.push(SimpleIlocItem { item_id, construction_method: construction, extents });
    }
    Some(items)
}

/// Encodes an Ultra HDR AVIF in one call: SDR base (with Exif) plus
/// the gain map from `gain_gray`, muxed as a `tmap` item.
#[allow(clippy::too_many_arguments)]
pub fn encode_avif_ultra_hdr(
    rgba: &[u8],
    width: usize,
    height: usize,
    quality: f32,
    speed: u8,
    exif: Option<&[u8]>,
    gain_gray: &[u8],
    gain_width: usize,
    gain_height: usize,
    params: &GainMapParams,
) -> Option<Vec<u8>> {
    let base = encode_avif_with_exif(rgba, width, height, quality, speed, exif)?;
    mux_avif_gain_map(&base, gain_gray, gain_width, gain_height, params, quality, speed)
}

#[cfg(test)]
#[path = "avif_gainmap_tests.rs"]
mod avif_gainmap_tests;

jni_fn! { /// JNI entry for `StitchNative.encodeAvifUltraHdr`: base RGBA +
/// Exif TIFF (empty = none) + grayscale gain map + seven metadata
/// floats in, Ultra HDR AVIF bytes out; null on any failure so Kotlin
/// falls back to JPEG_R (never an SDR-only AVIF for an HDR shot).
Java_com_vayunmathur_camera_platform_StitchNative_encodeAvifUltraHdr -> jni::sys::jbyteArray; (_class: jni::objects::JClass<'l>, rgba: jni::objects::JByteArray<'l>, width: jni::sys::jint, height: jni::sys::jint, quality: jni::sys::jfloat, speed: jni::sys::jint, exif: jni::objects::JByteArray<'l>, gain_gray: jni::objects::JByteArray<'l>, gain_width: jni::sys::jint, gain_height: jni::sys::jint, gain_min: jni::sys::jfloat, gain_max: jni::sys::jfloat, gain_gamma: jni::sys::jfloat, offset_sdr: jni::sys::jfloat, offset_hdr: jni::sys::jfloat, hdr_capacity_min: jni::sys::jfloat, hdr_capacity_max: jni::sys::jfloat) |env| {
        let null = std::ptr::null_mut();
        if width <= 0 || height <= 0 || gain_width <= 0 || gain_height <= 0 {
            return Ok(null);
        }
        let bytes = match env.convert_byte_array(&rgba) { Ok(b) => b, Err(_) => return Ok(null) };
        let exif_bytes = match env.convert_byte_array(&exif) { Ok(b) => b, Err(_) => return Ok(null) };
        let gain_bytes = match env.convert_byte_array(&gain_gray) { Ok(b) => b, Err(_) => return Ok(null) };
        let exif_ref = if exif_bytes.is_empty() { None } else { Some(exif_bytes.as_slice()) };
        let params = GainMapParams { min: gain_min, max: gain_max, gamma: gain_gamma, offset_sdr, offset_hdr, hdr_capacity_min, hdr_capacity_max };
        let encoded = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
            encode_avif_ultra_hdr(&bytes, width as usize, height as usize, quality, speed.clamp(1, 10) as u8, exif_ref, &gain_bytes, gain_width as usize, gain_height as usize, &params)
        })).unwrap_or(None);
        match encoded {
            Some(b) => match env.byte_array_from_slice(&b) { Ok(arr) => Ok(arr.into_raw()), Err(_) => Ok(null) },
            None => Ok(null),
        }
    } }
