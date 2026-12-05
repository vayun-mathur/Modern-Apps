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
