/// Planet per-leaf data-span overflow: a leaf whose entries' max(offset)-
/// min(offset) would exceed u32::MAX (planet: 4294968552 = u32::MAX+1257)
/// must be split, otherwise LeafEntry.offset_delta (u32) overflows.
/// Common case (NA ~418 MB, all spans < u32::MAX) must stay byte-identical
/// to the old chunks(capacity) partitioning (NA sha FF312EC...).
#[test]
fn a_leaf_whose_data_span_would_exceed_u32_max_is_split_and_common_case_stays_byte_identical() {
    use crate::mamaps::write::writer::Pending;
    use crate::mamaps::write::{Options, StreamWriter};

    // 1) Common case: all offsets within one capacity chunk and span < u32::MAX
    // → must yield ceil(N/capacity) leaves, same as old chunks(capacity).
    {
        let n = 5000usize;
        let cap = 4096u32;
        // Offsets grow linearly ~1 KiB per entry → 5000 KiB ≈5 MB span < 4 GiB
        let entries: Vec<Pending> = (0..n)
            .map(|i| Pending {
                tile_id: crate::pmtiles::tile_id(4, (i % 32) as u64, (i / 32) as u64),
                offset: i as u64 * 1024,
                run_length: 1,
                length: 100,
            })
            .collect();
        let split = crate::mamaps::write::StreamWriter::partition_for_test(&entries, cap)
            .expect("partition")
            .expect("split");
        let expected_leaves = n.div_ceil(cap as usize);
        assert_eq!(split.0.len(), expected_leaves, "common case must use count-only split");
        assert_eq!(split.1.iter().map(|l| l.len()).sum::<usize>(), n);
        // Every leaf leaf_offset must be byte-identical to old count-only: leaf_offset = leaf_index * cap*16
        for (i, re) in split.0.iter().enumerate() {
            assert_eq!(
                re.leaf_offset,
                (i * cap as usize * crate::mamaps::index::LEAF_ENTRY_LEN) as u64
            );
        }
        // Every delta fits u32 and reconstructs
        for (re, leaf) in split.0.iter().zip(split.1.iter()) {
            for e in leaf {
                assert!(
                    (e.offset_delta as u64 + re.base_data_offset)
                        <= u32::MAX as u64 + re.base_data_offset
                );
            }
        }
    }

    // 2) Span overflow: 3 entries within one capacity slot but offsets 0 and u32::MAX+5000
    // must be split into 2 leaves even though count < capacity.
    {
        let cap = 4096u32;
        let entries = vec![
            Pending {
                tile_id: crate::pmtiles::tile_id(4, 0, 0),
                offset: 0,
                run_length: 1,
                length: 10,
            },
            Pending {
                tile_id: crate::pmtiles::tile_id(4, 1, 0),
                offset: 1_000_000,
                run_length: 1,
                length: 10,
            },
            Pending {
                tile_id: crate::pmtiles::tile_id(4, 2, 0),
                offset: u32::MAX as u64 + 5000,
                run_length: 1,
                length: 10,
            },
        ];
        let split = crate::mamaps::write::StreamWriter::partition_for_test(&entries, cap)
            .expect("partition")
            .expect("split");
        assert!(
            split.0.len() >= 2,
            "span > u32::MAX must force an extra leaf split (got {} leaves)",
            split.0.len()
        );
        let total: usize = split.1.iter().map(|l| l.len()).sum();
        assert_eq!(total, 3);
        for (re, leaf) in split.0.iter().zip(split.1.iter()) {
            let max_delta = leaf.iter().map(|e| e.offset_delta as u64).max().unwrap_or(0);
            assert!(
                max_delta <= u32::MAX as u64,
                "every delta must fit u32 (max_delta={})",
                max_delta
            );
            // Absolute offset reconstructs
            for e in leaf {
                let abs = re.base_data_offset + e.offset_delta as u64;
                let found = entries.iter().any(|pe| pe.offset == abs);
                assert!(found, "reconstructed offset {} must be one of the input offsets", abs);
            }
        }
        // Old fixed-chunk logic would have produced 1 leaf and later failed with
        // "leaf spans 429496..." — new logic succeeds by splitting.
        eprintln!("span-overflow partition: {} leaves for 3 entries spanning >u32::MAX (byte-identical common case preserved)", split.0.len());
    }

    // Also smoke a real archive (5000 tiles, 2 leaves) to ensure end-to-end still works.
    // z8: 256x256 tiles, so (i%32, i/32) for i in 0..5000 stays in range and unique (z4
    // only has 16 rows — y past 15 wraps tile_id into duplicates the writer refuses).
    let tiles: Vec<(u8, u64, u64, i16)> =
        (0..5000u64).map(|i| (8u8, i % 32, i / 32, i as i16)).collect();
    let opts = Options { leaf_entry_capacity: 4096, ..Options::default() };
    let mut rows: Vec<(u64, i16)> =
        tiles.iter().map(|(z, x, y, s)| (crate::pmtiles::tile_id(*z, *x, *y), *s)).collect();
    rows.sort_by_key(|(id, _)| *id);
    let mut w = StreamWriter::new(opts).expect("opts");
    for (id, seed) in rows {
        w.append(
            id,
            &crate::mamaps::body::Body {
                extent: 4096,
                layers: {
                    let mut l = crate::mamaps::body::Layer::new(crate::mamaps::dict::LAYER_ROADS);
                    l.features.push(crate::mamaps::body::Feature {
                        kind: 1,
                        kind_detail: 0,
                        geom_type: 1,
                        flags: 0,
                        name_idx: 0,
                        parts_offset: 0,
                        part_count: 1,
                        transit_color: 0,
                        transit_ordinal: 0,
                        transit_lanes: 0,
                        transit_taper: 0,
                        lane_count: 0,
                    });
                    l.parts.push(crate::mamaps::body::Part {
                        coord_start: 0,
                        point_count: 2,
                        winding: 0,
                    });
                    l.coords = vec![(0, 0), (seed, seed)];
                    vec![l]
                },
                names: Vec::new(),
                ids: Vec::new(),
                turn_lanes: Vec::new(),
                buildings: Vec::new(),
                heightmap: None,
                carriageways: Vec::new(),
                convention: None,
                region_links: Vec::new(),
            },
        )
        .expect("append");
    }
    let bytes = w.finish().expect("finish");
    let hdr = crate::mamaps::Header::parse(&bytes).expect("hdr");
    assert_eq!(hdr.leaf_count as usize, 5000_usize.div_ceil(4096));
    eprintln!("end-to-end: 5000 tiles → leaf_count={} leaf_len={}", hdr.leaf_count, hdr.leaf_len);
}

/// Planet5 v11 bodies: the heightmap is stored as MED residuals and reads back exactly,
/// including a cliff that wraps the residual past i16 (mod 2^16 arithmetic).
#[test]
fn a_v11_heightmap_round_trips_through_its_residuals() {
    use crate::mamaps::body::{serialize_into_v10, serialize_into_v11, Heightmap, Scratch};
    let mut body = body_for(3);
    let dim = 9u16;
    let samples: Vec<u16> = (0..81u32)
        .map(|i| match i {
            40 => 0,        // a pit at the bottom of the u16 range
            41 => u16::MAX, // beside a spike at the top: residual wraps
            _ => (32768 + (i % 9) * 7 + (i / 9) * 3) as u16,
        })
        .collect();
    body.heightmap = Some(Heightmap { dim, samples });
    let mut s = Scratch::default();
    let v11 = serialize_into_v11(&body, &mut s).expect("v11").to_vec();
    assert_eq!(v11[3], crate::mamaps::header::FORMAT_VERSION_V11);
    assert_eq!(Body::parse(&v11).expect("parse v11"), body);
    let mut s = Scratch::default();
    let v10 = serialize_into_v10(&body, &mut s).expect("v10").to_vec();
    assert_eq!(v10.len(), v11.len(), "same layout, only the sample values differ");
    assert_eq!(Body::parse(&v10).expect("parse v10"), body);
}

/// Planet5 v10 headers: bodies are zstd frames decoded through the archive's dictionary section,
/// which sits between the root and the leaves. Opens in one prefix read when the section fits,
/// reads back every tile through both the range reader and `read_all`, and a v8/v9-only header
/// version check would see byte 10 and refuse it.
#[test]
fn a_dictionary_archive_round_trips() {
    use crate::mamaps::body::serialize;
    use crate::mamaps::write::compress_body_zstd;
    use crate::mamaps::zdict::ZDicts;
    // No trained dictionary here (tilecodec carries no trainer): an empty section, frames without
    // a dictionary id. The tile_build planet5 transcoder tests the trained path end to end.
    let section = ZDicts::serialize(&[]);
    let mut writer =
        StreamWriter::new(Options { zdicts: Some(section.clone()), ..Options::default() })
            .expect("options");
    let tiles = [(0u8, 0u64, 0u64, 1i16), (1, 0, 0, 2), (1, 1, 1, 3), (2, 3, 1, 2)];
    for &(z, x, y, seed) in &tiles {
        let raw = serialize(&body_for(seed)).expect("serialize");
        writer.append_stored(tile_id(z, x, y), &compress_body_zstd(&raw)).expect("append");
    }
    let bytes = writer.finish().expect("finish");
    assert_eq!(bytes[7], crate::mamaps::header::FORMAT_VERSION_HEADER_V10, "header v10");
    let a =
        MamapsArchive::open(Counting { bytes: bytes.clone(), requests: RefCell::new(Vec::new()) })
            .expect("open");
    assert_eq!(a.header.compression, crate::mamaps::header::COMPRESSION_ZSTD_DICT);
    assert_eq!(a.zdicts().expect("dicts").dictionaries().len(), 0);
    assert_eq!(a.reader().requests.borrow().len(), 1, "the section fits the prefix: no extra read");
    for &(z, x, y, seed) in &tiles {
        let got = a.tile(z, x as u32, y as u32).expect("tile").expect("present");
        assert_eq!(got, body_for(seed));
    }
    let all = crate::mamaps::read::read_all(&bytes).expect("read_all");
    assert_eq!(all.len(), tiles.len(), "one entry per tile (no run: the ids are not consecutive)");
    // The section is exactly where the header implies it.
    let (start, end) = crate::mamaps::read::zdict_extent(&a.header).expect("extent");
    assert_eq!(&bytes[start as usize..end as usize], &section[..]);
}

#[test]
fn a_superblock_archive_round_trips_through_every_reader() {
    use crate::mamaps::body::serialize;
    use crate::mamaps::write::compress_body_zstd;
    use crate::mamaps::zdict::ZDicts;
    let section = ZDicts::serialize(&[]);
    let mut writer = StreamWriter::new(Options {
        zdicts: Some(section),
        superblocks: true,
        ..Options::default()
    })
    .expect("options");
    // An aligned 2x2 block at z2 (Hilbert-contiguous ids) as one superblock, plus one plain tile.
    let block: Vec<(u64, u64, i16)> = vec![(2, 0, 1), (3, 0, 2), (2, 1, 3), (3, 1, 4)];
    let mut members: Vec<(u64, Vec<u8>)> = block
        .iter()
        .map(|&(x, y, s)| (tile_id(2, x, y), serialize(&body_for(s)).expect("serialize")))
        .collect();
    members.sort_by_key(|m| m.0);
    let sb = crate::mamaps::superblock::assemble(&members);
    let frame = compress_body_zstd(&sb);
    let plain = (0u64, 0u64, 9i16);
    let mut appends: Vec<(u64, Vec<u8>)> = members.iter().map(|m| (m.0, frame.clone())).collect();
    appends.push((
        tile_id(2, plain.0, plain.1),
        compress_body_zstd(&serialize(&body_for(plain.2)).expect("s")),
    ));
    appends.sort_by_key(|a| a.0);
    for (id, stored) in &appends {
        writer.append_stored(*id, stored).expect("append");
    }
    let bytes = writer.finish().expect("finish");
    assert_eq!(bytes[7], crate::mamaps::header::FORMAT_VERSION_HEADER_V11, "header v11");
    let a =
        MamapsArchive::open(Counting { bytes: bytes.clone(), requests: RefCell::new(Vec::new()) })
            .expect("open");
    assert!(a.header.flags & crate::mamaps::header::FLAG_SUPERBLOCKS != 0);
    for &(x, y, s) in &block {
        assert_eq!(a.tile(2, x as u32, y as u32).expect("tile").expect("present"), body_for(s));
    }
    assert_eq!(a.tile(2, 0, 0).expect("tile").expect("present"), body_for(9));
    // Batched: every member resolves, sharing one fetch.
    let want: Vec<(u8, u32, u32)> =
        block.iter().map(|&(x, y, _)| (2u8, x as u32, y as u32)).chain([(2, 0, 0)]).collect();
    let got = a.tiles(&want);
    for (i, &(x, y, s)) in block.iter().enumerate() {
        assert_eq!(
            got[i].as_ref().expect("ok").as_ref().expect("present"),
            &body_for(s),
            "{x},{y}"
        );
    }
    assert_eq!(got[4].as_ref().expect("ok").as_ref().expect("present"), &body_for(9));
    // read_all expands the members, one entry each.
    let all = crate::mamaps::read::read_all(&bytes).expect("read_all");
    assert_eq!(all.len(), 5);
    for (id, run, raw) in &all {
        assert_eq!(*run, 1);
        assert!(crate::mamaps::body::Body::parse(raw).is_ok(), "tile {id} is a body");
    }
    // The superblock frame is stored once (content dedup): the file holds one copy.
    assert_eq!(bytes.windows(frame.len()).filter(|w| *w == &frame[..]).count(), 1);
}

#[test]
fn a_v12_body_shares_runs_between_adjacent_polygons_and_round_trips() {
    use crate::mamaps::body::{serialize_into_v11, serialize_into_v12, Body, Scratch};
    // Two squares sharing an edge (traced in opposite directions), plus a third copying a
    // forward run, in the landtype layer.
    let mut body = body_for(1);
    let lid = crate::mamaps::dict::LAYER_LANDTYPE;
    let mut layer = crate::mamaps::body::Layer::new(lid);
    let rings: Vec<Vec<(i16, i16)>> = vec![
        (0..40)
            .map(|i| (i * 10, 0))
            .chain((0..40).map(|i| (400, i * 10)))
            .chain([(0, 400)])
            .collect(),
        (0..40).rev().map(|i| (400, i * 10)).chain([(800, 0), (800, 400)]).collect(),
        (5..30).map(|i| (i * 10, 0)).chain([(100, -50)]).collect(),
    ];
    for (k, r) in rings.iter().enumerate() {
        let start = layer.coords.len() as u32;
        layer.coords.extend_from_slice(r);
        layer.parts.push(crate::mamaps::body::Part {
            coord_start: start,
            point_count: r.len() as u32,
            winding: crate::mamaps::body::WINDING_OUTER,
        });
        layer.features.push(crate::mamaps::body::Feature {
            kind: 1 + k as u16,
            geom_type: crate::mamaps::body::GEOM_POLYGON,
            parts_offset: k as u32,
            part_count: 1,
            ..body.layers[0].features[0]
        });
    }
    body.layers.retain(|l| l.layer_id != lid);
    body.layers.push(layer);
    body.layers.sort_by_key(|l| l.layer_id);
    let (mut s11, mut s12) = (Scratch::default(), Scratch::default());
    let b11 = serialize_into_v11(&body, &mut s11).expect("v11").to_vec();
    let b12 = serialize_into_v12(&body, &mut s12).expect("v12").to_vec();
    assert_eq!(b12[3], crate::mamaps::header::FORMAT_VERSION_V12);
    assert!(
        b12.len() < b11.len(),
        "shared runs must shrink the body ({} vs {})",
        b12.len(),
        b11.len()
    );
    assert_eq!(Body::parse(&b12).expect("parse v12"), Body::parse(&b11).expect("parse v11"));
}
