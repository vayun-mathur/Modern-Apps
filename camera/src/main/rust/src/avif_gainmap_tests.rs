use super::{
    avif_gain_map, encode_avif_ultra_hdr, gain_map_metadata_bytes, mux_avif_gain_map,
    parse_gain_map_metadata, GainMapParams,
};
use crate::avif::{avif_dimensions, avif_exif_tiff, encode_avif, has_avif_magic};
use crate::avif_mux::{avif_motion_video, mux_avif_motion_photo};

fn gradient(width: usize, height: usize) -> Vec<u8> {
    let mut px = Vec::with_capacity(width * height * 4);
    for y in 0..height {
        for x in 0..width {
            px.extend_from_slice(&[(x % 256) as u8, (y % 256) as u8, ((x + y) % 256) as u8, 255]);
        }
    }
    px
}

fn gain_map(width: usize, height: usize) -> Vec<u8> {
    (0..width * height).map(|i| (i % 256) as u8).collect()
}

#[test]
fn metadata_fractions_round_trip() {
    let params = GainMapParams {
        min: -0.5,
        max: 3.25,
        gamma: 1.5,
        offset_sdr: 0.0625,
        offset_hdr: 0.125,
        hdr_capacity_min: 0.0,
        hdr_capacity_max: 3.25,
    };
    let bytes = gain_map_metadata_bytes(&params);
    assert_eq!(bytes.len(), 57);
    let parsed = parse_gain_map_metadata(&bytes).expect("metadata must parse");
    assert!((parsed.min - params.min).abs() < 1e-5);
    assert!((parsed.max - params.max).abs() < 1e-5);
    assert!((parsed.gamma - params.gamma).abs() < 1e-5);
    assert!((parsed.hdr_capacity_max - params.hdr_capacity_max).abs() < 1e-5);
}

#[test]
fn gain_map_mux_round_trips_through_boxes() {
    let rgba = gradient(64, 48);
    let base = encode_avif(&rgba, 64, 48, 80.0, 10).expect("base encode");
    assert!(avif_gain_map(&base).is_none(), "plain AVIF has no gain map");
    let params = GainMapParams::default();
    let muxed = mux_avif_gain_map(&base, &gain_map(64, 48), 64, 48, &params, 80.0, 10)
        .expect("gain-map mux must succeed");
    assert!(has_avif_magic(&muxed));
    assert_eq!(avif_dimensions(&muxed), Some((64, 48)), "base item intact");
    let info = avif_gain_map(&muxed).expect("tmap must be found via iinf/iref/iloc");
    assert_eq!(info.tmap_refs, vec![info.gain_item_id, info.primary_id]);
    assert_ne!(info.gain_item_id, info.primary_id);
    assert_ne!(info.tmap_item_id, info.primary_id);
    assert_eq!((info.gain_width, info.gain_height), (64, 48));
    assert!(info.gain_bitstream_len > 0, "gain AV1 bitstream present");
    assert!((info.params.max - 2.0).abs() < 1e-5);
    assert!((info.params.hdr_capacity_max - 2.0).abs() < 1e-5);
    // Second mux refuses (already Ultra HDR); bad inputs refuse.
    assert!(mux_avif_gain_map(&muxed, &gain_map(64, 48), 64, 48, &params, 80.0, 10).is_none());
    assert!(mux_avif_gain_map(&base, &[0u8; 3], 64, 48, &params, 80.0, 10).is_none());
    assert!(mux_avif_gain_map(b"not an avif", &gain_map(4, 4), 4, 4, &params, 80.0, 10).is_none());
}

#[test]
fn gain_map_infe_headers_are_version2_with_hidden_flag_on_gain_only() {
    // A strict decoder reads the infe version byte first: version 2 is
    // the only layout carrying an item_type, and the hidden flag lives
    // in the low flag byte. Encoding either as a big-endian u32 makes
    // the gain/tmap items version-0 items a strict parser rejects.
    use crate::avif_mux::parse_boxes;
    let rgba = gradient(64, 48);
    let base = encode_avif(&rgba, 64, 48, 80.0, 10).expect("base encode");
    let muxed =
        mux_avif_gain_map(&base, &gain_map(64, 48), 64, 48, &GainMapParams::default(), 80.0, 10)
            .expect("gain-map mux must succeed");
    let top = parse_boxes(&muxed, 0..muxed.len());
    let meta = top.iter().find(|b| &b.typ == b"meta").expect("meta");
    let children = parse_boxes(&muxed, (meta.payload.start + 4)..meta.payload.end);
    let iinf = children.iter().find(|b| &b.typ == b"iinf").expect("iinf");
    let count_len = if muxed[iinf.payload.start] == 1 { 4 } else { 2 };
    let mut seen: Vec<([u8; 4], u8, u8)> = Vec::new(); // (type, version, flags)
    for infe in parse_boxes(&muxed, (iinf.payload.start + 4 + count_len)..iinf.payload.end) {
        let p = infe.payload.start;
        let typ: [u8; 4] = muxed[p + 8..p + 12].try_into().unwrap();
        seen.push((typ, muxed[p], muxed[p + 3]));
    }
    assert!(seen.iter().all(|(_, version, _)| *version == 2), "infe layout: {seen:?}");
    // Two av01 items: the visible base and the hidden gain map.
    let av01: Vec<u8> = seen.iter().filter(|(t, _, _)| t == b"av01").map(|(_, _, f)| *f).collect();
    assert_eq!(av01.len(), 2);
    assert!(av01.contains(&0), "base av01 must stay visible");
    assert!(av01.contains(&1), "gain av01 must be hidden");
    assert!(seen.iter().any(|(t, _, f)| t == b"tmap" && *f == 0), "tmap must be visible");
}

#[test]
fn ultra_hdr_encode_keeps_exif_and_gain_map() {
    let rgba = gradient(48, 32);
    let mut tiff = Vec::new();
    tiff.extend_from_slice(b"II\x2a\0");
    tiff.extend_from_slice(&8u32.to_le_bytes());
    tiff.extend_from_slice(&0u16.to_le_bytes());
    tiff.extend_from_slice(&0u32.to_le_bytes());
    let bytes = encode_avif_ultra_hdr(
        &rgba,
        48,
        32,
        80.0,
        10,
        Some(&tiff),
        &gain_map(48, 32),
        48,
        32,
        &GainMapParams::default(),
    )
    .expect("ultra hdr encode must succeed");
    assert!(has_avif_magic(&bytes));
    assert_eq!(avif_exif_tiff(&bytes).expect("exif survives"), tiff);
    let info = avif_gain_map(&bytes).expect("gain map survives beside exif");
    assert_eq!((info.gain_width, info.gain_height), (48, 32));
}

/// TIFF (little-endian) carrying ImageWidth/ImageLength + PixelX/Y tags.
fn tiff_with_dimensions(width: u32, height: u32) -> Vec<u8> {
    let mut tiff = Vec::new();
    tiff.extend_from_slice(b"II\x2a\0");
    tiff.extend_from_slice(&8u32.to_le_bytes()); // first IFD at 8
    tiff.extend_from_slice(&4u16.to_le_bytes()); // 4 entries
    for (tag, value) in [(256u16, width), (257, height), (40962, width), (40963, height)] {
        tiff.extend_from_slice(&tag.to_le_bytes());
        tiff.extend_from_slice(&4u16.to_le_bytes()); // LONG
        tiff.extend_from_slice(&1u32.to_le_bytes());
        tiff.extend_from_slice(&value.to_le_bytes());
    }
    tiff.extend_from_slice(&0u32.to_le_bytes()); // no next IFD
    tiff
}

fn tiff_long(tiff: &[u8], tag: u16) -> Option<u32> {
    if tiff.len() < 8 || &tiff[0..2] != b"II" {
        return None;
    }
    let ifd = u32::from_le_bytes(tiff[4..8].try_into().ok()?) as usize;
    let count = u16::from_le_bytes(tiff[ifd..ifd + 2].try_into().ok()?) as usize;
    for i in 0..count {
        let pos = ifd + 2 + i * 12;
        if u16::from_le_bytes(tiff[pos..pos + 2].try_into().ok()?) == tag {
            return Some(u32::from_le_bytes(tiff[pos + 8..pos + 12].try_into().ok()?));
        }
    }
    None
}

#[test]
fn ultra_hdr_motion_keeps_ispe_and_exif_dimension_tags() {
    // The 0x0 report path in full: gain-map encode first, motion mux
    // second. Both the primary ispe and the Exif item's dimension tags
    // must still describe the base image afterwards.
    let rgba = gradient(48, 32);
    let tiff = tiff_with_dimensions(48, 32);
    let ultra = encode_avif_ultra_hdr(
        &rgba,
        48,
        32,
        80.0,
        10,
        Some(&tiff),
        &gain_map(48, 32),
        48,
        32,
        &GainMapParams::default(),
    )
    .expect("ultra hdr encode must succeed");
    let mp4: Vec<u8> = (0..256u32).map(|i| (i % 251) as u8).collect();
    let xmp = format!(
        "<x:xmpmeta><rdf:RDF><rdf:Description GCamera:MotionPhoto=\"1\" \
         GCamera:MicroVideo=\"1\" GCamera:MicroVideoOffset=\"{}\"/></rdf:RDF></x:xmpmeta>",
        mp4.len()
    )
    .into_bytes();
    let combined = mux_avif_motion_photo(&ultra, &xmp, &mp4).expect("motion mux must succeed");
    assert_eq!(avif_dimensions(&combined), Some((48, 32)), "primary ispe must not be zeroed");
    let parsed_tiff = avif_exif_tiff(&combined).expect("exif item survives both muxes");
    assert_eq!(parsed_tiff, tiff);
    assert_eq!(tiff_long(&parsed_tiff, 256), Some(48), "EXIF ImageWidth");
    assert_eq!(tiff_long(&parsed_tiff, 257), Some(32), "EXIF ImageLength");
    assert_eq!(tiff_long(&parsed_tiff, 40962), Some(48), "EXIF PixelXDimension");
    assert_eq!(tiff_long(&parsed_tiff, 40963), Some(32), "EXIF PixelYDimension");
    let info = avif_gain_map(&combined).expect("gain map survives");
    assert_eq!((info.gain_width, info.gain_height), (48, 32));
}

#[test]
fn ultra_hdr_then_motion_mux_keeps_both() {
    // Combined Motion Photo + Ultra HDR, in production order: the
    // gain-map encode lands first, then the motion mux splices the
    // XMP item and appends the MP4 as the true EOF trailer. Both
    // detectors must still find their payload on the result — the
    // gain-map (tmap/iloc) walk and the motion (XMP iloc + trailer
    // counted back from EOF) walk the Photos parsers mirror.
    let rgba = gradient(48, 32);
    let ultra = encode_avif_ultra_hdr(
        &rgba,
        48,
        32,
        80.0,
        10,
        None,
        &gain_map(48, 32),
        48,
        32,
        &GainMapParams::default(),
    )
    .expect("ultra hdr encode must succeed");
    let before = avif_gain_map(&ultra).expect("gain map before motion mux");
    let mp4: Vec<u8> = (0..512u32).map(|i| (i % 251) as u8).collect();
    let xmp = format!(
        "<x:xmpmeta><rdf:RDF><rdf:Description GCamera:MotionPhoto=\"1\" \
         GCamera:MicroVideo=\"1\" GCamera:MicroVideoOffset=\"{}\"/></rdf:RDF></x:xmpmeta>",
        mp4.len()
    )
    .into_bytes();
    let combined = mux_avif_motion_photo(&ultra, &xmp, &mp4).expect("motion mux must succeed");
    assert!(has_avif_magic(&combined));
    assert_eq!(avif_dimensions(&combined), Some((48, 32)), "base item intact");
    let after = avif_gain_map(&combined).expect("tmap must survive the motion mux");
    assert_eq!(after.tmap_refs, before.tmap_refs);
    assert_eq!((after.gain_width, after.gain_height), (48, 32));
    assert!(after.gain_bitstream_len > 0);
    assert_eq!(
        avif_motion_video(&combined),
        Some(mp4.as_slice()),
        "clip is the trailing bytes, counted back from EOF"
    );
    assert!(combined.ends_with(&mp4));
}

#[test]
fn gain_map_ipma_writes_iso_u32_entry_count() {
    // ISO/IEC 23008-12 §9.3.2: ipma entry_count is always u32 (4 bytes),
    // regardless of flags. A strict parser must read the exact item count
    // from bytes 4..8 of the ipma payload.
    use crate::avif_mux::parse_boxes;
    let rgba = gradient(48, 32);
    let base = encode_avif(&rgba, 48, 32, 80.0, 10).expect("base encode");
    let muxed =
        mux_avif_gain_map(&base, &gain_map(48, 32), 48, 32, &GainMapParams::default(), 80.0, 10)
            .expect("gain-map mux must succeed");
    let top = parse_boxes(&muxed, 0..muxed.len());
    let meta = top.iter().find(|b| &b.typ == b"meta").expect("meta");
    let children = parse_boxes(&muxed, (meta.payload.start + 4)..meta.payload.end);
    let iprp = children.iter().find(|b| &b.typ == b"iprp").expect("iprp");
    let iprp_children = parse_boxes(&muxed, iprp.payload.clone());
    let ipma = iprp_children.iter().find(|b| &b.typ == b"ipma").expect("ipma");
    let p = ipma.payload.start;
    let entry_count = u32::from_be_bytes(muxed[p + 4..p + 8].try_into().unwrap());
    assert_eq!(entry_count, 3, "ipma must have u32 entry_count == 3 (base + gain + tmap)");
}
