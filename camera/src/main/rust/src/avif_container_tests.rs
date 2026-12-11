use super::{build_avif, GainMapInput, MotionPhotoInput};
use crate::avif_av1c::parse_av1c;
use crate::avif_gainmap_parse::{avif_gain_map, GainMapParams};
use crate::avif_mux::{
    avif_item_data, avif_motion_video, mux_avif_exif, mux_avif_motion_photo, parse_boxes,
};

/// Minimal valid AV1 Sequence Header OBU (Main Profile 0, level 4.0, 8-bit,
/// 4:2:0, BT.709/sRGB full-range, 64x48) followed by a dummy frame OBU.
fn synthetic_av1_stream() -> Vec<u8> {
    // Sequence header payload bits:
    // seq_profile(3)=000, still_picture(1)=1, reduced(1)=1,
    // seq_level_idx_0(5)=01000 (level 4.0),
    // frame_width_bits_m1(4)=0101 (6 bits), frame_height_bits_m1(4)=0101 (6 bits),
    // max_frame_width_m1(6)=111111 (63 -> 64), max_frame_height_m1(6)=101111 (47 -> 48),
    // use_128x128_sb(1)=0, filter_intra(1)=0, intra_edge(1)=0,
    // superres(1)=0, cdef(1)=1, restoration(1)=0,
    // color_config: high_bitdepth(1)=0, mono_chrome(1)=0, color_desc_present(1)=1,
    // cp(8)=1 (BT.709), tc(8)=13 (sRGB), mc(8)=1 (BT.709),
    // color_range(1)=1 (full), chroma_sample_pos(2)=00,
    // separate_uv_delta_q(1)=0, film_grain(1)=0, trailing_one(1)=1.
    let mut bits: Vec<u8> = Vec::new();
    let mut push = |val: u32, n: usize| {
        for i in (0..n).rev() {
            bits.push(((val >> i) & 1) as u8);
        }
    };
    push(0, 3); // seq_profile = 0 (Main)
    push(1, 1); // still_picture
    push(1, 1); // reduced_still_picture_header
    push(8, 5); // seq_level_idx_0 = 8 (4.0)
    push(5, 4); // width_bits = 6
    push(5, 4); // height_bits = 6
    push(63, 6); // 64
    push(47, 6); // 48
    push(0, 3); // sb, filter_intra, intra_edge
    push(0, 1); // superres
    push(1, 1); // cdef
    push(0, 1); // restoration
    push(0, 1); // high_bitdepth = 0 (8-bit)
    push(0, 1); // monochrome = 0
    push(1, 1); // color_description_present = 1
    push(1, 8); // BT.709 primaries
    push(13, 8); // sRGB transfer
    push(1, 8); // BT.709 matrix
    push(1, 1); // full range
    push(0, 2); // chroma_sample_position = 0
    push(0, 2); // separate_uv_delta_q, film_grain
    push(1, 1); // trailing bit
    while bits.len() % 8 != 0 {
        bits.push(0);
    }
    let payload: Vec<u8> =
        bits.chunks(8).map(|c| c.iter().fold(0u8, |acc, &b| (acc << 1) | b)).collect();
    let mut out = Vec::new();
    // OBU_SEQUENCE_HEADER (type=1), has_size_field=1 -> (1 << 3) | 2 = 0x0A
    out.push(0x0A);
    out.push(payload.len() as u8);
    out.extend_from_slice(&payload);
    // Dummy OBU_FRAME (type=6), has_size_field=1 -> (6 << 3) | 2 = 0x32
    out.push(0x32);
    out.push(4);
    out.extend_from_slice(&[0xDE, 0xAD, 0xBE, 0xEF]);
    out
}

fn test_tiff() -> Vec<u8> {
    let mut tiff = Vec::new();
    tiff.extend_from_slice(b"II\x2a\0");
    tiff.extend_from_slice(&8u32.to_le_bytes());
    tiff.extend_from_slice(&1u16.to_le_bytes());
    tiff.extend_from_slice(&0x0112u16.to_le_bytes());
    tiff.extend_from_slice(&3u16.to_le_bytes());
    tiff.extend_from_slice(&1u32.to_le_bytes());
    tiff.extend_from_slice(&1u16.to_le_bytes());
    tiff.extend_from_slice(&[0, 0]);
    tiff.extend_from_slice(&0u32.to_le_bytes());
    tiff.extend_from_slice(b"GPSMARK");
    tiff
}

fn motion_xmp(mp4_len: usize) -> Vec<u8> {
    format!(
        "<x:xmpmeta xmlns:x=\"adobe:ns:meta/\"><rdf:RDF><rdf:Description \
         GCamera:MotionPhoto=\"1\" GCamera:MicroVideo=\"1\" \
         GCamera:MicroVideoOffset=\"{mp4_len}\"/></rdf:RDF></x:xmpmeta>"
    )
    .into_bytes()
}

#[test]
fn parses_sequence_header_obu_to_exact_av1c() {
    let stream = synthetic_av1_stream();
    let cfg = parse_av1c(&stream).expect("must parse sequence header");
    assert_eq!(cfg.seq_profile, 0);
    assert_eq!(cfg.seq_level_idx_0, 8);
    assert_eq!(cfg.bit_depth(), 8);
    assert_eq!(cfg.channel_count(), 3);
    assert_eq!(cfg.chroma_subsampling_x, 1);
    assert_eq!(cfg.chroma_subsampling_y, 1);
    assert!(cfg.full_range);
    assert_eq!(cfg.av1c_payload(), [0x81, 0x08, 0x0C, 0x00]);
}

#[test]
fn single_tile_avif_carries_exif_gainmap_and_motion_photo() {
    let tile = synthetic_av1_stream();
    let tiff = test_tiff();
    let mp4: Vec<u8> = b"\0\0\0\x18ftypmp42\0\0\0\0mp41mp42FAKE-CLIP".to_vec();
    let xmp = motion_xmp(mp4.len());
    let params = GainMapParams {
        min: -0.5,
        max: 2.5,
        gamma: 1.2,
        offset_sdr: 0.015625,
        offset_hdr: 0.015625,
        hdr_capacity_min: 0.0,
        hdr_capacity_max: 2.5,
    };

    let bytes = build_avif(
        &[tile.as_slice()],
        1,
        1,
        64,
        48,
        64,
        48,
        true,
        Some(&tiff),
        Some(GainMapInput { bitstream: &tile, width: 32, height: 24, params }),
        Some(MotionPhotoInput { xmp: &xmp, mp4: &mp4 }),
    )
    .expect("build must succeed");

    assert_eq!(&bytes[4..12], b"ftypavif");
    let exif_item = avif_item_data(&bytes, b"Exif", None).expect("Exif item present");
    assert_eq!(&exif_item[..4], &6u32.to_be_bytes());
    assert_eq!(&exif_item[4..10], b"Exif\0\0");
    assert_eq!(&exif_item[10..], tiff.as_slice());

    let gm = avif_gain_map(&bytes).expect("tmap gain map must parse");
    assert_eq!(gm.gain_width, 32);
    assert_eq!(gm.gain_height, 24);
    assert_eq!(gm.gain_bitstream_len, tile.len());
    assert!((gm.params.max - 2.5).abs() < 1e-4);
    assert!((gm.params.gamma - 1.2).abs() < 1e-4);

    assert_eq!(avif_motion_video(&bytes), Some(mp4.as_slice()));
}

#[test]
fn tiled_grid_avif_writes_primary_grid_and_hidden_tiles() {
    let tile = synthetic_av1_stream();
    let tiles = [tile.as_slice(); 4];
    let tiff = test_tiff();
    let bytes = build_avif(&tiles, 2, 2, 1536, 2040, 3060, 4080, true, Some(&tiff), None, None)
        .expect("grid build must succeed");

    assert_eq!(&bytes[4..12], b"ftypavif");
    let top = parse_boxes(&bytes, 0..bytes.len());
    let meta = top.iter().find(|b| &b.typ == b"meta").expect("meta");
    let children = parse_boxes(&bytes, (meta.payload.start + 4)..meta.payload.end);
    let iinf = children.iter().find(|b| &b.typ == b"iinf").expect("iinf");
    let infes = parse_boxes(&bytes, (iinf.payload.start + 6)..iinf.payload.end);
    // 1 primary grid + 4 hidden av01 tiles + 1 Exif = 6 items.
    assert_eq!(infes.len(), 6);
    assert_eq!(&bytes[infes[0].payload.start + 8..infes[0].payload.start + 12], b"grid");
    assert_eq!(bytes[infes[0].payload.start + 3], 0); // primary visible
    for tile_infe in &infes[1..5] {
        assert_eq!(&bytes[tile_infe.payload.start + 8..tile_infe.payload.start + 12], b"av01");
        assert_eq!(bytes[tile_infe.payload.start + 3], 1); // hidden tile
    }

    // Post-mux helpers (hardware image/avif fallback) also work on bare outputs.
    let bare = build_avif(&tiles, 2, 2, 1536, 2040, 3060, 4080, true, None, None, None)
        .expect("bare grid build");
    let muxed_exif = mux_avif_exif(&bare, &tiff).expect("exif post-mux");
    assert!(avif_item_data(&muxed_exif, b"Exif", None).is_some());
    let mp4: Vec<u8> = b"\0\0\0\x18ftypmp42\0\0\0\0mp41mp42CLIP".to_vec();
    let muxed_motion =
        mux_avif_motion_photo(&muxed_exif, &motion_xmp(mp4.len()), &mp4).expect("motion post-mux");
    assert_eq!(avif_motion_video(&muxed_motion), Some(mp4.as_slice()));
}

#[test]
fn rejects_invalid_inputs() {
    let tile = synthetic_av1_stream();
    assert!(build_avif(&[], 1, 1, 64, 48, 64, 48, true, None, None, None).is_none());
    assert!(build_avif(&[tile.as_slice()], 2, 2, 64, 48, 64, 48, true, None, None, None).is_none());
    assert!(build_avif(
        &[tile.as_slice()],
        1,
        1,
        64,
        48,
        64,
        48,
        true,
        Some(b"not tiff"),
        None,
        None
    )
    .is_none());
    assert!(build_avif(&[b"not obu"], 1, 1, 64, 48, 64, 48, true, None, None, None).is_none());
}

fn ffmpeg_encode_av1_obu(color: &str, w: u32, h: u32) -> Option<Vec<u8>> {
    let dir = std::env::temp_dir();
    let path = dir.join(format!("avif_test_{}_{w}x{h}_{color}.obu", std::process::id()));
    let status = std::process::Command::new("ffmpeg")
        .args([
            "-y",
            "-loglevel",
            "error",
            "-f",
            "lavfi",
            "-i",
            &format!("color=c={color}:s={w}x{h}:d=0.04"),
            "-frames:v",
            "1",
            "-c:v",
            "libaom-av1",
            "-still-picture",
            "1",
            "-cpu-used",
            "8",
            "-vf",
            "scale=out_color_matrix=bt709:out_range=full,setparams=color_primaries=bt709:color_trc=iec61966-2-1:colorspace=bt709:range=full",
            "-pix_fmt",
            "yuv420p",
            "-f",
            "obu",
        ])
        .arg(&path)
        .status()
        .ok()?;
    if !status.success() {
        let _ = std::fs::remove_file(&path);
        return None;
    }
    let bytes = std::fs::read(&path).ok()?;
    let _ = std::fs::remove_file(&path);
    Some(bytes)
}

fn ffprobe_stream_groups(avif: &[u8], tag: &str) -> String {
    let dir = std::env::temp_dir();
    let path = dir.join(format!("avif_test_{}_{tag}_probe.avif", std::process::id()));
    std::fs::write(&path, avif).expect("write temp avif");
    let out = std::process::Command::new("ffprobe")
        .args(["-v", "error", "-show_streams", "-show_stream_groups"])
        .arg(&path)
        .output()
        .expect("run ffprobe");
    let _ = std::fs::remove_file(&path);
    assert!(
        out.status.success(),
        "ffprobe failed on {tag}: {}",
        String::from_utf8_lossy(&out.stderr)
    );
    String::from_utf8_lossy(&out.stdout).into_owned()
}

fn ffmpeg_decode_avif_stream_rgb24(avif: &[u8], tag: &str, stream_idx: usize) -> Vec<u8> {
    let dir = std::env::temp_dir();
    let path = dir.join(format!("avif_test_{}_{tag}_s{stream_idx}.avif", std::process::id()));
    std::fs::write(&path, avif).expect("write temp avif");
    let out = std::process::Command::new("ffmpeg")
        .args(["-loglevel", "error", "-c:v", "libdav1d", "-i"])
        .arg(&path)
        .args(["-map", &format!("0:v:{stream_idx}"), "-f", "rawvideo", "-pix_fmt", "rgb24", "-"])
        .output()
        .expect("run ffmpeg decoder");
    let _ = std::fs::remove_file(&path);
    assert!(
        out.status.success(),
        "ffmpeg libdav1d failed on {tag} stream {stream_idx}: {}",
        String::from_utf8_lossy(&out.stderr)
    );
    out.stdout
}

#[test]
fn real_ffmpeg_av1_round_trips_single_and_2x2_grid_avif() {
    let Some(red) = ffmpeg_encode_av1_obu("red", 64, 64) else {
        eprintln!("skipping ffmpeg AVIF round-trip test: ffmpeg/libaom-av1 unavailable");
        return;
    };
    let green = ffmpeg_encode_av1_obu("lime", 64, 64).expect("green tile");
    let blue = ffmpeg_encode_av1_obu("blue", 64, 64).expect("blue tile");
    let white = ffmpeg_encode_av1_obu("white", 64, 64).expect("white tile");
    let tiff = test_tiff();

    // 1. Single-tile 1x1 AVIF (64x64)
    let single = build_avif(&[red.as_slice()], 1, 1, 64, 64, 64, 64, true, Some(&tiff), None, None)
        .expect("1x1 build");
    let single_probe = ffprobe_stream_groups(&single, "single_64x64");
    assert!(single_probe.contains("codec_name=av1"), "1x1 probe: {single_probe}");
    assert!(single_probe.contains("width=64"), "1x1 probe: {single_probe}");
    assert!(single_probe.contains("height=64"), "1x1 probe: {single_probe}");
    assert!(single_probe.contains("color_range=pc"), "1x1 full range: {single_probe}");
    assert!(single_probe.contains("color_primaries=bt709"), "1x1 bt709: {single_probe}");
    let single_rgb = ffmpeg_decode_avif_stream_rgb24(&single, "single_64x64", 0);
    assert_eq!(single_rgb.len(), 64 * 64 * 3);
    let mid = (32 * 64 + 32) * 3;
    assert!(
        single_rgb[mid] > 210 && single_rgb[mid + 1] < 40 && single_rgb[mid + 2] < 40,
        "1x1 red pixel mismatch: {:?}",
        &single_rgb[mid..mid + 3]
    );

    // 2. 2x2 grid AVIF (64x64 tiles cropped to 120x116 output)
    let grid = build_avif(
        &[red.as_slice(), green.as_slice(), blue.as_slice(), white.as_slice()],
        2,
        2,
        64,
        64,
        120,
        116,
        true,
        Some(&tiff),
        None,
        None,
    )
    .expect("2x2 grid build");
    let grid_probe = ffprobe_stream_groups(&grid, "grid_2x2_120x116");
    assert!(grid_probe.contains("type=Tile Grid"), "2x2 Tile Grid missing:\n{grid_probe}");
    assert!(grid_probe.contains("nb_tiles=4"), "2x2 nb_tiles:\n{grid_probe}");
    assert!(grid_probe.contains("coded_width=128"), "2x2 coded_width:\n{grid_probe}");
    assert!(grid_probe.contains("coded_height=128"), "2x2 coded_height:\n{grid_probe}");
    assert!(grid_probe.contains("\nwidth=120\n"), "2x2 output width:\n{grid_probe}");
    assert!(grid_probe.contains("\nheight=116\n"), "2x2 output height:\n{grid_probe}");
    assert!(grid_probe.contains("tile_horizontal_offset=64"), "2x2 col offset:\n{grid_probe}");
    assert!(grid_probe.contains("tile_vertical_offset=64"), "2x2 row offset:\n{grid_probe}");

    // Decode every tile stream via libdav1d and verify tile order (TL=red, TR=green, BL=blue, BR=white).
    type RgbCheck = fn(u8, u8, u8) -> bool;
    let expected: [(&str, RgbCheck); 4] = [
        ("TL red", |r, g, b| r > 210 && g < 40 && b < 40),
        ("TR green", |r, g, b| r < 40 && g > 210 && b < 40),
        ("BL blue", |r, g, b| r < 40 && g < 40 && b > 210),
        ("BR white", |r, g, b| r > 210 && g > 210 && b > 210),
    ];
    for (idx, (label, check)) in expected.iter().enumerate() {
        let rgb = ffmpeg_decode_avif_stream_rgb24(&grid, "grid_2x2_120x116", idx);
        assert_eq!(rgb.len(), 64 * 64 * 3, "{label} decoded size");
        let p = &rgb[mid..mid + 3];
        assert!(check(p[0], p[1], p[2]), "{label} pixel mismatch: {p:?}");
    }

    // 3. 1x1 padded tile cropped to smaller output (60x58) via 1x1 grid
    let cropped =
        build_avif(&[red.as_slice()], 1, 1, 64, 64, 60, 58, true, Some(&tiff), None, None)
            .expect("1x1 cropped build");
    let cropped_probe = ffprobe_stream_groups(&cropped, "cropped_60x58");
    assert!(cropped_probe.contains("type=Tile Grid"), "1x1 cropped grid:\n{cropped_probe}");
    assert!(cropped_probe.contains("coded_width=64"), "1x1 coded_width:\n{cropped_probe}");
    assert!(cropped_probe.contains("coded_height=64"), "1x1 coded_height:\n{cropped_probe}");
    assert!(cropped_probe.contains("\nwidth=60\n"), "1x1 output width:\n{cropped_probe}");
    assert!(cropped_probe.contains("\nheight=58\n"), "1x1 output height:\n{cropped_probe}");
    let cropped_rgb = ffmpeg_decode_avif_stream_rgb24(&cropped, "cropped_60x58", 0);
    assert_eq!(cropped_rgb.len(), 64 * 64 * 3);
}
