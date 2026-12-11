//! Single-pass ISO/IEC 23008-12 / AVIF v1.1.0 container muxer.
//!
//! Wraps OS-MediaCodec-encoded AV1 keyframe OBU bitstreams (one tile, or a
//! `cols x rows` tiled `grid` for stills larger than the hardware encoder's
//! single-frame cap) with optional EXIF (`Exif` item), ISO 21496-1 Ultra HDR
//! gain map (`tmap` + hidden `av01` gain item), and Google Motion Photo
//! (`mime`/`application/rdf+xml` XMP item + EOF MP4 trailer).
//!
//! No AV1 software encoder lives here: all encoding comes from Android's OS
//! `MediaCodec`. Computing every box size before writing `iloc` eliminates
//! multi-pass offset patching bugs.

use crate::avif_av1c::{parse_av1c, Av1Config};
use crate::avif_gainmap_parse::{gain_map_metadata_bytes, GainMapParams};
use crate::avif_mux::looks_like_exif;
use jni::objects::JObjectArray;
use jni_bridge::jni_fn;

/// Optional Ultra HDR gain-map bitstream (already AV1-encoded by MediaCodec).
pub struct GainMapInput<'a> {
    pub bitstream: &'a [u8],
    pub width: u32,
    pub height: u32,
    pub params: GainMapParams,
}

/// Optional Motion Photo attachment (XMP packet + EOF MP4 clip).
pub struct MotionPhotoInput<'a> {
    pub xmp: &'a [u8],
    pub mp4: &'a [u8],
}

fn box_bytes(typ: &[u8; 4], payload: &[u8]) -> Option<Vec<u8>> {
    let size = u32::try_from(payload.len().checked_add(8)?).ok()?;
    let mut out = Vec::with_capacity(size as usize);
    out.extend_from_slice(&size.to_be_bytes());
    out.extend_from_slice(typ);
    out.extend_from_slice(payload);
    Some(out)
}

fn ispe_box(width: u32, height: u32) -> Option<Vec<u8>> {
    let mut p = Vec::with_capacity(12);
    p.extend_from_slice(&[0, 0, 0, 0]);
    p.extend_from_slice(&width.to_be_bytes());
    p.extend_from_slice(&height.to_be_bytes());
    box_bytes(b"ispe", &p)
}

fn pixi_box(bit_depth: u8, channels: u8) -> Option<Vec<u8>> {
    let mut p = Vec::with_capacity(5 + channels as usize);
    p.extend_from_slice(&[0, 0, 0, 0]);
    p.push(channels);
    for _ in 0..channels {
        p.push(bit_depth);
    }
    box_bytes(b"pixi", &p)
}

fn av1c_box(cfg: Av1Config) -> Option<Vec<u8>> {
    box_bytes(b"av1C", &cfg.av1c_payload())
}

fn colr_nclx_box(cfg: Av1Config, full_range_fallback: bool) -> Option<Vec<u8>> {
    // Use bitstream color tags when explicitly signalled; otherwise BT.709/sRGB.
    let primaries: u16 = if cfg.color_primaries != 2 { cfg.color_primaries as u16 } else { 1 };
    let transfer: u16 =
        if cfg.transfer_characteristics != 2 { cfg.transfer_characteristics as u16 } else { 13 };
    let matrix: u16 = if cfg.matrix_coefficients != 2 { cfg.matrix_coefficients as u16 } else { 1 };
    let full = if cfg.color_primaries != 2 || cfg.matrix_coefficients != 2 {
        cfg.full_range
    } else {
        full_range_fallback
    };
    let mut p = Vec::with_capacity(11);
    p.extend_from_slice(b"nclx");
    p.extend_from_slice(&primaries.to_be_bytes());
    p.extend_from_slice(&transfer.to_be_bytes());
    p.extend_from_slice(&matrix.to_be_bytes());
    p.push(if full { 0x80 } else { 0x00 });
    box_bytes(b"colr", &p)
}

fn infe_box(id: u16, typ: &[u8; 4], hidden: bool, mime_type: Option<&str>) -> Option<Vec<u8>> {
    let mut p = Vec::new();
    p.extend_from_slice(&[2, 0, 0, if hidden { 1 } else { 0 }]);
    p.extend_from_slice(&id.to_be_bytes());
    p.extend_from_slice(&0u16.to_be_bytes());
    p.extend_from_slice(typ);
    p.push(0); // empty item_name
    if let Some(mime) = mime_type {
        p.extend_from_slice(mime.as_bytes());
        p.push(0); // content_type terminator
        p.push(0); // empty content_encoding
    }
    box_bytes(b"infe", &p)
}

fn iref_entry(ref_type: &[u8; 4], from_id: u16, to_ids: &[u16]) -> Option<Vec<u8>> {
    let mut p = Vec::with_capacity(4 + to_ids.len() * 2);
    p.extend_from_slice(&from_id.to_be_bytes());
    p.extend_from_slice(&u16::try_from(to_ids.len()).ok()?.to_be_bytes());
    for &to in to_ids {
        p.extend_from_slice(&to.to_be_bytes());
    }
    box_bytes(ref_type, &p)
}

fn grid_descriptor(cols: u8, rows: u8, out_w: u32, out_h: u32) -> Option<Vec<u8>> {
    if cols == 0 || rows == 0 || out_w == 0 || out_h == 0 {
        return None;
    }
    let mut out = Vec::with_capacity(12);
    out.push(0); // version = 0
    if out_w < 65536 && out_h < 65536 {
        out.push(0); // flags = 0 (16-bit dimensions)
        out.push(rows - 1);
        out.push(cols - 1);
        out.extend_from_slice(&(out_w as u16).to_be_bytes());
        out.extend_from_slice(&(out_h as u16).to_be_bytes());
    } else {
        out.push(1); // flags = 1 (32-bit dimensions)
        out.push(rows - 1);
        out.push(cols - 1);
        out.extend_from_slice(&out_w.to_be_bytes());
        out.extend_from_slice(&out_h.to_be_bytes());
    }
    Some(out)
}

/// Builds a complete AVIF file from OS-encoded AV1 keyframe tiles plus optional
/// EXIF, Ultra HDR gain map, and Motion Photo attachments.
#[allow(clippy::too_many_arguments)]
pub fn build_avif(
    tiles: &[&[u8]],
    grid_cols: u8,
    grid_rows: u8,
    tile_w: u32,
    tile_h: u32,
    out_w: u32,
    out_h: u32,
    full_range_fallback: bool,
    exif: Option<&[u8]>,
    gain_map: Option<GainMapInput<'_>>,
    motion: Option<MotionPhotoInput<'_>>,
) -> Option<Vec<u8>> {
    let expected_tiles = (grid_cols as usize).checked_mul(grid_rows as usize)?;
    if expected_tiles == 0 || tiles.len() != expected_tiles || out_w == 0 || out_h == 0 {
        return None;
    }
    if tile_w == 0 || tile_h == 0 || tiles.iter().any(|t| t.is_empty()) {
        return None;
    }
    if tile_w.checked_mul(grid_cols as u32)? < out_w
        || tile_h.checked_mul(grid_rows as u32)? < out_h
    {
        return None;
    }
    if let Some(ex) = exif {
        if ex.is_empty() || !looks_like_exif(ex) {
            return None;
        }
    }
    if let Some(ref gm) = gain_map {
        if gm.bitstream.is_empty() || gm.width == 0 || gm.height == 0 {
            return None;
        }
    }
    if let Some(ref mo) = motion {
        if mo.xmp.is_empty() || mo.mp4.is_empty() {
            return None;
        }
    }

    let tile_cfg = parse_av1c(tiles[0])?;
    let gain_cfg = match gain_map {
        Some(ref gm) => Some(parse_av1c(gm.bitstream)?),
        None => None,
    };

    let is_grid = expected_tiles > 1 || tile_w != out_w || tile_h != out_h;
    let primary_id: u16 = 1;
    let mut next_id: u16 = 2;

    // --- Allocate item IDs, infe entries, iref entries, ipco/ipma, and mdat payloads.
    let mut infes: Vec<Vec<u8>> = Vec::new();
    let mut irefs: Vec<Vec<u8>> = Vec::new();
    let mut ipco_boxes: Vec<Vec<u8>> = Vec::new();
    let mut ipma_entries: Vec<(u16, Vec<u8>)> = Vec::new();
    let mut items_data: Vec<(u16, Vec<u8>)> = Vec::new();

    // Shared properties (1-indexed in ipma).
    ipco_boxes.push(ispe_box(out_w, out_h)?); // idx 1: output ispe
    let out_ispe_idx: u8 = 1;
    ipco_boxes.push(colr_nclx_box(tile_cfg, full_range_fallback)?); // idx 2: colr
    let colr_idx: u8 = 2;
    ipco_boxes.push(pixi_box(tile_cfg.bit_depth(), tile_cfg.channel_count())?); // idx 3: pixi
    let pixi_idx: u8 = 3;
    ipco_boxes.push(av1c_box(tile_cfg)?); // idx 4: av1C
    let av1c_idx: u8 = 4;

    if is_grid {
        infes.push(infe_box(primary_id, b"grid", false, None)?);
        let grid_bytes = grid_descriptor(grid_cols, grid_rows, out_w, out_h)?;
        items_data.push((primary_id, grid_bytes));
        ipma_entries.push((primary_id, vec![out_ispe_idx, pixi_idx, colr_idx]));

        ipco_boxes.push(ispe_box(tile_w, tile_h)?); // idx 5: tile ispe
        let tile_ispe_idx: u8 = 5;

        let mut tile_ids = Vec::with_capacity(tiles.len());
        for tile in tiles {
            let tid = next_id;
            next_id = next_id.checked_add(1)?;
            tile_ids.push(tid);
            infes.push(infe_box(tid, b"av01", true, None)?);
            ipma_entries.push((tid, vec![tile_ispe_idx, pixi_idx, 0x80 | av1c_idx, colr_idx]));
            items_data.push((tid, tile.to_vec()));
        }
        irefs.push(iref_entry(b"dimg", primary_id, &tile_ids)?);
    } else {
        infes.push(infe_box(primary_id, b"av01", false, None)?);
        ipma_entries.push((primary_id, vec![out_ispe_idx, pixi_idx, 0x80 | av1c_idx, colr_idx]));
        items_data.push((primary_id, tiles[0].to_vec()));
    }

    if let Some(ex) = exif {
        let exif_id = next_id;
        next_id = next_id.checked_add(1)?;
        infes.push(infe_box(exif_id, b"Exif", false, None)?);
        irefs.push(iref_entry(b"cdsc", exif_id, &[primary_id])?);
        let mut framed = Vec::with_capacity(4 + ex.len());
        framed.extend_from_slice(&0u32.to_be_bytes());
        framed.extend_from_slice(ex);
        items_data.push((exif_id, framed));
    }

    if let (Some(gm), Some(gcfg)) = (gain_map, gain_cfg) {
        let gain_id = next_id;
        let tmap_id = next_id.checked_add(1)?;
        next_id = tmap_id.checked_add(1)?;
        infes.push(infe_box(gain_id, b"av01", true, None)?);
        infes.push(infe_box(tmap_id, b"tmap", false, None)?);

        let gain_ispe_idx = u8::try_from(ipco_boxes.len() + 1).ok()?;
        ipco_boxes.push(ispe_box(gm.width, gm.height)?);
        let gain_pixi_idx = u8::try_from(ipco_boxes.len() + 1).ok()?;
        ipco_boxes.push(pixi_box(gcfg.bit_depth(), gcfg.channel_count())?);
        let gain_av1c_idx = u8::try_from(ipco_boxes.len() + 1).ok()?;
        ipco_boxes.push(av1c_box(gcfg)?);

        ipma_entries.push((gain_id, vec![gain_ispe_idx, gain_pixi_idx, 0x80 | gain_av1c_idx]));
        ipma_entries.push((tmap_id, vec![out_ispe_idx]));
        irefs.push(iref_entry(b"dimg", tmap_id, &[gain_id, primary_id])?);

        items_data.push((gain_id, gm.bitstream.to_vec()));
        items_data.push((tmap_id, gain_map_metadata_bytes(&gm.params)));
    }

    let mp4_trailer = if let Some(mo) = motion {
        let xmp_id = next_id;
        infes.push(infe_box(xmp_id, b"mime", false, Some("application/rdf+xml"))?);
        irefs.push(iref_entry(b"cdsc", xmp_id, &[primary_id])?);
        items_data.push((xmp_id, mo.xmp.to_vec()));
        Some(mo.mp4)
    } else {
        None
    };

    // --- Assemble ftyp and meta children before iloc.
    let mut ftyp_payload = Vec::with_capacity(28);
    ftyp_payload.extend_from_slice(b"avif");
    ftyp_payload.extend_from_slice(&0u32.to_be_bytes());
    ftyp_payload.extend_from_slice(b"avifmif1miaf");
    ftyp_payload.extend_from_slice(if tile_cfg.seq_profile == 1 { b"MA1A" } else { b"MA1B" });
    let ftyp = box_bytes(b"ftyp", &ftyp_payload)?;

    let mut hdlr_p = vec![0u8; 4 + 4]; // version/flags + pre_defined
    hdlr_p.extend_from_slice(b"pict");
    hdlr_p.extend_from_slice(&[0u8; 12]); // reserved
    hdlr_p.push(0); // empty name
    let hdlr = box_bytes(b"hdlr", &hdlr_p)?;

    let mut pitm_p = vec![0, 0, 0, 0];
    pitm_p.extend_from_slice(&primary_id.to_be_bytes());
    let pitm = box_bytes(b"pitm", &pitm_p)?;

    let mut iinf_p = vec![0, 0, 0, 0];
    iinf_p.extend_from_slice(&u16::try_from(infes.len()).ok()?.to_be_bytes());
    for infe in &infes {
        iinf_p.extend_from_slice(infe);
    }
    let iinf = box_bytes(b"iinf", &iinf_p)?;

    let iref = if irefs.is_empty() {
        None
    } else {
        let mut iref_p = vec![0, 0, 0, 0];
        for r in &irefs {
            iref_p.extend_from_slice(r);
        }
        Some(box_bytes(b"iref", &iref_p)?)
    };

    let mut ipco_p = Vec::new();
    for b in &ipco_boxes {
        ipco_p.extend_from_slice(b);
    }
    let ipco = box_bytes(b"ipco", &ipco_p)?;

    // ISO/IEC 23008-12 §9.3.2: ipma entry_count is u32.
    let mut ipma_p = vec![0, 0, 0, 0];
    ipma_p.extend_from_slice(&(ipma_entries.len() as u32).to_be_bytes());
    for (id, props) in &ipma_entries {
        ipma_p.extend_from_slice(&id.to_be_bytes());
        ipma_p.push(u8::try_from(props.len()).ok()?);
        ipma_p.extend_from_slice(props);
    }
    let ipma = box_bytes(b"ipma", &ipma_p)?;
    let mut iprp_p = Vec::with_capacity(ipco.len() + ipma.len());
    iprp_p.extend_from_slice(&ipco);
    iprp_p.extend_from_slice(&ipma);
    let iprp = box_bytes(b"iprp", &iprp_p)?;

    // iloc v1: header(8) + version/flags(4) + sizes(2) + count(2) + N * (item(8) + extent(8)).
    let iloc_box_len = 16 + items_data.len() * 16;
    let meta_payload_len = 4
        + hdlr.len()
        + pitm.len()
        + iinf.len()
        + iref.as_ref().map_or(0, Vec::len)
        + iprp.len()
        + iloc_box_len;
    let meta_total_len = 8 + meta_payload_len;
    let mdat_data_start = ftyp.len() + meta_total_len + 8;

    let mut iloc_p = Vec::with_capacity(iloc_box_len - 8);
    iloc_p.extend_from_slice(&[1, 0, 0, 0]); // version 1, flags 0
    iloc_p.push((4 << 4) | 4); // offset_size=4, length_size=4
    iloc_p.push(0); // base_offset_size=0, index_size=0
    iloc_p.extend_from_slice(&u16::try_from(items_data.len()).ok()?.to_be_bytes());
    let mut cur_offset = mdat_data_start;
    for (id, data) in &items_data {
        iloc_p.extend_from_slice(&id.to_be_bytes());
        iloc_p.extend_from_slice(&0u16.to_be_bytes()); // construction_method = file
        iloc_p.extend_from_slice(&0u16.to_be_bytes()); // data_reference_index
        iloc_p.extend_from_slice(&1u16.to_be_bytes()); // extent_count = 1
        iloc_p.extend_from_slice(&u32::try_from(cur_offset).ok()?.to_be_bytes());
        iloc_p.extend_from_slice(&u32::try_from(data.len()).ok()?.to_be_bytes());
        cur_offset = cur_offset.checked_add(data.len())?;
    }
    let iloc = box_bytes(b"iloc", &iloc_p)?;
    debug_assert_eq!(iloc.len(), iloc_box_len);

    let mut meta_p = Vec::with_capacity(meta_payload_len);
    meta_p.extend_from_slice(&[0, 0, 0, 0]);
    meta_p.extend_from_slice(&hdlr);
    meta_p.extend_from_slice(&pitm);
    meta_p.extend_from_slice(&iinf);
    if let Some(ref r) = iref {
        meta_p.extend_from_slice(r);
    }
    meta_p.extend_from_slice(&iprp);
    meta_p.extend_from_slice(&iloc);
    let meta = box_bytes(b"meta", &meta_p)?;
    debug_assert_eq!(meta.len(), meta_total_len);

    let mdat_payload_len: usize = items_data.iter().map(|(_, d)| d.len()).sum();
    let mdat_size = u32::try_from(mdat_payload_len.checked_add(8)?).ok()?;
    let total_len =
        ftyp.len() + meta.len() + mdat_size as usize + mp4_trailer.map_or(0, <[u8]>::len);
    let mut out = Vec::with_capacity(total_len);
    out.extend_from_slice(&ftyp);
    out.extend_from_slice(&meta);
    out.extend_from_slice(&mdat_size.to_be_bytes());
    out.extend_from_slice(b"mdat");
    debug_assert_eq!(out.len(), mdat_data_start);
    for (_, data) in &items_data {
        out.extend_from_slice(data);
    }
    if let Some(mp4) = mp4_trailer {
        out.extend_from_slice(mp4);
    }
    Some(out)
}

jni_fn! { /// JNI entry for `StitchNative.muxAvifStill`: wraps OS-MediaCodec AV1
/// keyframe tiles (`byte[][]`) into a single-pass AVIF container with optional
/// EXIF, Ultra HDR gain map, and Motion Photo XMP + MP4 trailer.
Java_com_vayunmathur_camera_platform_StitchNative_muxAvifStill -> jni::sys::jbyteArray; (
    _class: jni::objects::JClass<'l>,
    tiles: JObjectArray<'l>,
    grid_cols: jni::sys::jint,
    grid_rows: jni::sys::jint,
    tile_w: jni::sys::jint,
    tile_h: jni::sys::jint,
    out_w: jni::sys::jint,
    out_h: jni::sys::jint,
    full_range: jni::sys::jboolean,
    exif: jni::objects::JByteArray<'l>,
    gain_bitstream: jni::objects::JByteArray<'l>,
    gain_w: jni::sys::jint,
    gain_h: jni::sys::jint,
    gain_min: jni::sys::jfloat,
    gain_max: jni::sys::jfloat,
    gain_gamma: jni::sys::jfloat,
    offset_sdr: jni::sys::jfloat,
    offset_hdr: jni::sys::jfloat,
    hdr_cap_min: jni::sys::jfloat,
    hdr_cap_max: jni::sys::jfloat,
    motion_xmp: jni::objects::JByteArray<'l>,
    motion_mp4: jni::objects::JByteArray<'l>
) |env| {
    let null = std::ptr::null_mut();
    if grid_cols <= 0 || grid_rows <= 0 || tile_w <= 0 || tile_h <= 0 || out_w <= 0 || out_h <= 0 {
        return Ok(null);
    }
    let tile_count = match tiles.len(env) {
        Ok(n) if n > 0 => n,
        _ => return Ok(null),
    };
    let mut tile_vecs: Vec<Vec<u8>> = Vec::with_capacity(tile_count);
    for i in 0..tile_count {
        let obj = match tiles.get_element(env, i) {
            Ok(o) => o,
            Err(_) => return Ok(null),
        };
        let elem = match env.cast_local::<jni::objects::JByteArray<'l>>(obj) {
            Ok(b) => b,
            Err(_) => return Ok(null),
        };
        let bytes = match env.convert_byte_array(&elem) {
            Ok(b) => b,
            Err(_) => return Ok(null),
        };
        tile_vecs.push(bytes);
    }
    let opt_bytes = |arr: &jni::objects::JByteArray<'l>| -> Option<Vec<u8>> {
        if arr.is_null() {
            return None;
        }
        env.convert_byte_array(arr).ok().filter(|b| !b.is_empty())
    };
    let exif_vec = opt_bytes(&exif);
    let gain_vec = opt_bytes(&gain_bitstream);
    let xmp_vec = opt_bytes(&motion_xmp);
    let mp4_vec = opt_bytes(&motion_mp4);

    let muxed = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        let tile_refs: Vec<&[u8]> = tile_vecs.iter().map(Vec::as_slice).collect();
        let gain_input = match (&gain_vec, gain_w > 0 && gain_h > 0) {
            (Some(gb), true) => Some(GainMapInput {
                bitstream: gb.as_slice(),
                width: gain_w as u32,
                height: gain_h as u32,
                params: GainMapParams {
                    min: gain_min,
                    max: gain_max,
                    gamma: gain_gamma,
                    offset_sdr,
                    offset_hdr,
                    hdr_capacity_min: hdr_cap_min,
                    hdr_capacity_max: hdr_cap_max,
                },
            }),
            _ => None,
        };
        let motion_input = match (&xmp_vec, &mp4_vec) {
            (Some(x), Some(m)) => Some(MotionPhotoInput { xmp: x.as_slice(), mp4: m.as_slice() }),
            _ => None,
        };
        build_avif(
            &tile_refs,
            grid_cols.clamp(1, 255) as u8,
            grid_rows.clamp(1, 255) as u8,
            tile_w as u32,
            tile_h as u32,
            out_w as u32,
            out_h as u32,
            full_range,
            exif_vec.as_deref(),
            gain_input,
            motion_input,
        )
    }))
    .unwrap_or(None);

    match muxed {
        Some(b) => match env.byte_array_from_slice(&b) {
            Ok(arr) => Ok(arr.into_raw()),
            Err(_) => Ok(null),
        },
        None => Ok(null),
    }
} }

#[cfg(test)]
#[path = "avif_container_tests.rs"]
mod avif_container_tests;
