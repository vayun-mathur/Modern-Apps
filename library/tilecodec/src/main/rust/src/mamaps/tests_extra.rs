use super::*;
use crate::mamaps::body::{Feature, Layer, Part, DEFAULT_EXTENT, GEOM_LINE, WINDING_OUTER};
use crate::mamaps::write::{Options, StreamWriter};
use crate::pmtiles::{tile_id, zoom_base};
use crate::proto::Result;
use crate::stream::{RangeReader, OPEN_PREFIX_BYTES};
use std::cell::RefCell;

/// A [`RangeReader`] over bytes in memory that logs every range asked for, so a test can assert
/// on the **number of round trips** as well as on the bytes. The same shape `stream.rs` uses.
struct Counting {
    bytes: Vec<u8>,
    requests: RefCell<Vec<(u64, u32)>>,
}

impl RangeReader for Counting {
    fn read(&self, offset: u64, length: u32) -> Result<Vec<u8>> {
        self.requests.borrow_mut().push((offset, length));
        if offset >= self.bytes.len() as u64 {
            return Ok(Vec::new());
        }
        // Short rather than failing, as the trait specifies.
        let end = (offset + length as u64).min(self.bytes.len() as u64);
        Ok(self.bytes[offset as usize..end as usize].to_vec())
    }
}

/// A one-line body whose contents depend on `seed`, so two tiles differ unless asked not to.
fn body_for(seed: i16) -> Body {
    let mut roads = Layer::new(dict::LAYER_ROADS);
    roads.features.push(Feature {
        kind: 45,
        kind_detail: dict::NONE,
        geom_type: GEOM_LINE,
        flags: 0,
        name_idx: crate::mamaps::body::NAME_NONE,
        parts_offset: 0,
        part_count: 1,
        transit_color: 0,
        transit_ordinal: 0,
        transit_lanes: 0,
        transit_taper: 0,
        lane_count: 0,
    });
    roads.parts.push(Part { coord_start: 0, point_count: 2, winding: WINDING_OUTER });
    roads.coords = vec![(0, 0), (seed, seed)];
    Body {
        extent: DEFAULT_EXTENT,
        layers: vec![roads],
        names: Vec::new(),
        ids: Vec::new(),
        turn_lanes: Vec::new(),
        buildings: Vec::new(),
        heightmap: None,
        carriageways: Vec::new(),
        convention: None,
        region_links: Vec::new(),
    }
}

/// An archive of `(z, x, y, seed)` tiles, fed in ascending id order as the writer requires.
fn archive(tiles: &[(u8, u64, u64, i16)], options: Options) -> Vec<u8> {
    let mut rows: Vec<(u64, i16)> =
        tiles.iter().map(|(z, x, y, seed)| (tile_id(*z, *x, *y), *seed)).collect();
    rows.sort_by_key(|(id, _)| *id);
    let mut writer = StreamWriter::new(options).expect("options");
    for (id, seed) in rows {
        writer.append(id, &body_for(seed)).expect("append");
    }
    writer.finish().expect("finish")
}

fn open(bytes: Vec<u8>) -> MamapsArchive<Counting> {
    MamapsArchive::open(Counting { bytes, requests: RefCell::new(Vec::new()) }).expect("open")
}

/// **Invariant 5.** Byte-identical output for identical input, twice over. Nothing in the emit
/// path iterates a hash map: the dictionary is a constant table, layers are sorted by id and
/// the content bucket is only ever probed.
#[test]
fn two_builds_of_the_same_input_are_byte_identical() {
    let tiles: Vec<(u8, u64, u64, i16)> =
        (0..4u64).flat_map(|x| (0..4u64).map(move |y| (2u8, x, y, (x * 4 + y) as i16))).collect();
    let first = archive(&tiles, Options::default());
    let second = archive(&tiles, Options::default());
    assert_eq!(first, second);
    // And feeding the same tiles in a different order gives the same file, because `archive`
    // sorts by id and the writer's output depends on nothing else. This is what stands in for
    // "identical at 1/2/3/32 threads": a threaded producer differs only in arrival order.
    let mut shuffled = tiles.clone();
    shuffled.reverse();
    assert_eq!(first, archive(&shuffled, Options::default()));
}

/// The dictionary is the same bytes whatever the archive covers, which is what makes a diff of
/// two archives a diff of their tiles.
#[test]
fn a_small_archive_has_the_same_dictionary_as_a_large_one() {
    let small = archive(&[(0, 0, 0, 1)], Options::default());
    let large: Vec<(u8, u64, u64, i16)> =
        (0..8u64).flat_map(|x| (0..8u64).map(move |y| (3u8, x, y, (x * 8 + y) as i16))).collect();
    let large = archive(&large, Options::default());
    let dict_of = |bytes: &[u8]| {
        let h = Header::parse(bytes).expect("header");
        bytes[h.dict_offset as usize..(h.dict_offset + h.dict_len as u64) as usize].to_vec()
    };
    assert_eq!(dict_of(&small), dict_of(&large));
    assert_eq!(dict_of(&small), Dictionary::schema().serialize());
}

/// **Invariant 4.** Ids must ascend, and the writer refuses rather than sorting: the index is
/// built as bodies arrive, and a caller feeding them out of order is a caller whose bucketing
/// broke.
#[test]
fn appending_out_of_order_or_outside_the_zoom_range_is_refused() {
    let mut writer = StreamWriter::new(Options::default()).expect("options");
    writer.append(tile_id(1, 1, 1), &body_for(1)).expect("first");
    assert!(writer.append(tile_id(0, 0, 0), &body_for(2)).is_err(), "descending");
    assert!(writer.append(tile_id(1, 1, 1), &body_for(2)).is_err(), "repeated");

    let options = Options { min_zoom: 2, max_zoom: 3, ..Options::default() };
    let mut writer = StreamWriter::new(options).expect("options");
    assert!(writer.append(tile_id(0, 0, 0), &body_for(1)).is_err(), "shallower than min_zoom");
    assert!(writer.append(tile_id(4, 0, 0), &body_for(1)).is_err(), "deeper than max_zoom");
    assert!(writer.append(tile_id(2, 0, 0), &body_for(1)).is_ok());
}

/// And the ids the index is built on are the same zoom-major ones the generator's spill buckets
/// use, so its `zoom_base(z)..zoom_base(z + 1)` ranges are provably untouched by this format.
#[test]
fn stored_ids_are_ascending_and_land_in_their_own_zooms_range() {
    let mut tiles: Vec<(u8, u64, u64, i16)> = Vec::new();
    for z in 0..=3u8 {
        for x in 0..(1u64 << z) {
            tiles.push((z, x, 0, (z as i16 + 1) * 10));
        }
    }
    let bytes = archive(&tiles, Options { leaf_entry_capacity: 4, ..Options::default() });
    let stored = read::read_all(&bytes).expect("read_all");
    assert!(stored.windows(2).all(|p| p[1].0 > p[0].0), "ascending across leaves");
    for (id, _, _) in &stored {
        let (z, _, _) = crate::pmtiles::tile_zxy(*id);
        assert!((zoom_base(z)..zoom_base(z + 1)).contains(id), "id {id} is outside z{z}");
    }
    let addressed: u32 = stored.iter().map(|(_, run, _)| run).sum();
    assert_eq!(addressed as usize, tiles.len(), "every tile is addressed exactly once");
}

/// **Invariant 1, end to end.** A root that will not fit the opening prefix is a build failure,
/// and the escape is a bigger leaf rather than a bigger root — so a build that would have cost
/// every reader a third round trip instead grows its leaves and still opens in one.
#[test]
fn a_root_too_large_for_the_prefix_grows_its_leaves_instead() {
    // 4096 z6 tiles at one entry per leaf would need 4096 root entries, which is 128 KiB. The
    // writer must double the capacity until the root fits.
    let tiles: Vec<(u8, u64, u64, i16)> = (0..64u64)
        .flat_map(|x| (0..64u64).map(move |y| (6u8, x, y, (x * 64 + y) as i16)))
        .collect();
    let options = Options { leaf_entry_capacity: 1, max_zoom: 6, ..Options::default() };
    let bytes = archive(&tiles, options);
    let header = Header::parse(&bytes).expect("header");
    assert!(header.leaf_entry_capacity > 1, "the capacity grew to {}", header.leaf_entry_capacity);
    let prefix = header::HEADER_LEN as u64 + header.dict_len as u64 + header.root_len as u64;
    assert!(prefix <= OPEN_PREFIX_BYTES as u64, "the prefix is {prefix} bytes");
    // And it still opens in one request and reads back.
    let a = open(bytes);
    assert_eq!(a.reader.requests.borrow().len(), 1);
    assert_eq!(a.tile(6, 63, 63).expect("read").expect("present"), body_for(63 * 64 + 63));
}

#[test]
fn an_empty_archive_is_refused_rather_than_written() {
    let writer = StreamWriter::new(Options::default()).expect("options");
    assert!(writer.finish().is_err(), "an archive with no tiles addresses nothing");
}

#[test]
fn a_build_id_survives_the_round_trip_and_is_what_invalidates_a_cache() {
    let options = Options { build_id: 0xDEAD_BEEF_0BAD_F00D, ..Options::default() };
    let a = open(archive(&[(0, 0, 0, 1)], options));
    assert_eq!(a.header.build_id, 0xDEAD_BEEF_0BAD_F00D);
    // Republishing the same tiles under a new id gives a different header and the same data,
    // which is exactly what lets a reader notice without a second request.
    let options = Options { build_id: 1, ..Options::default() };
    let other = archive(&[(0, 0, 0, 1)], options);
    assert_ne!(Header::parse(&other).expect("header").build_id, a.header.build_id);
}

#[test]
fn the_rings_validated_flag_is_carried_so_the_renderer_can_gate_its_repair_pass() {
    let plain = open(archive(&[(0, 0, 0, 1)], Options::default()));
    assert!(!plain.header.rings_validated(), "not claimed unless the generator says so");
    let options = Options { rings_validated: true, ..Options::default() };
    let validated = open(archive(&[(0, 0, 0, 1)], options));
    assert!(validated.header.rings_validated());
}

/// An archive written against a different schema table must be refused on open, not rendered
/// with every kind meaning something else.
#[test]
fn an_archive_whose_dictionary_is_not_this_schema_is_refused_on_open() {
    let mut bytes = archive(&[(0, 0, 0, 1)], Options::default());
    let header = Header::parse(&bytes).expect("header");
    // `island` is the first kind name; corrupt one byte of it.
    let at = header.dict_offset as usize;
    let island = bytes[at..].windows(6).position(|w| w == b"island").expect("island") + at;
    bytes[island] = b'X';
    let opened = MamapsArchive::open(Counting { bytes, requests: RefCell::new(Vec::new()) });
    let failure = match opened {
        Ok(_) => panic!("an archive written against another schema should be refused"),
        Err(e) => e,
    };
    assert!(failure.0.contains("disagrees with this build's schema"), "{}", failure.0);
}

/// A zstd body round-trips through the reader: same framing as DEFLATE (raw
/// frame behind the uncompressed 16-byte header), decoded by `ruzstd`.
#[test]
fn a_zstd_body_decodes_to_the_bytes_it_was_encoded_from() {
    use crate::mamaps::body::serialize;
    use crate::mamaps::read::decompress;
    use crate::mamaps::write::{compress_body, compress_body_zstd};
    let raw = serialize(&body_for(7)).expect("serialize");
    let stored = compress_body_zstd(&raw);
    assert_eq!(&stored[..16], &raw[..16], "header stays outside the frame");
    let back = decompress(crate::mamaps::header::COMPRESSION_ZSTD, &stored).expect("decode");
    assert_eq!(back, raw);
    // And the DEFLATE path is untouched by the new arm.
    let d_stored = compress_body(&raw);
    let d_back =
        decompress(crate::mamaps::header::COMPRESSION_DEFLATE, &d_stored).expect("inflate");
    assert_eq!(d_back, raw);
}

/// Phase 5: each leaf is one raw-DEFLATE frame; the root stays raw at 32 B stride inside the
/// opening prefix. A compressed archive opens in one request, reads back exactly, and its leaf
/// section is smaller than the raw one — while the legacy all-raw layout still opens too.
#[test]
fn compressed_leaves_round_trip_and_keep_the_prefix_budget() {
    use crate::mamaps::index::{LEAF_ENTRY_LEN, ROOT_ENTRY_LEN};
    // Enough tiles for several leaves, with repeats so runs and content dedup both fire.
    let mut tiles: Vec<(u8, u64, u64, i16)> = Vec::new();
    for z in 0..=4u8 {
        for x in 0..(1u64 << z) {
            for y in 0..(1u64 << z) {
                tiles.push((z, x, y, ((x + y) % 3) as i16));
            }
        }
    }
    let options = Options { leaf_entry_capacity: 16, ..Options::default() };
    assert!(options.compress_leaves, "leaf compression is on by default");
    let bytes = archive(&tiles, Options { leaf_entry_capacity: 16, ..Options::default() });
    let header = Header::parse(&bytes).expect("header");
    assert!(header.leaves_compressed(), "the flag is set");
    assert_eq!(bytes[7], crate::mamaps::header::FORMAT_VERSION_V9, "a v9 version byte");
    assert!(header.leaf_count > 1, "this test needs several leaves");
    // The root is still raw fixed stride inside the opening prefix.
    let prefix = header::HEADER_LEN as u64 + header.dict_len as u64 + header.root_len as u64;
    assert!(prefix <= OPEN_PREFIX_BYTES as u64, "the prefix is {prefix} bytes");
    assert_eq!(header.root_len as usize % ROOT_ENTRY_LEN, 0, "raw 32 B stride");
    // Every leaf's stored length comes from its root entry, and inflates to count * 16.
    let (h2, _, root) = read::open_prefix(&bytes).expect("open_prefix");
    assert_eq!(h2.leaf_count as usize, root.len());
    let mut raw_total: u64 = 0;
    for e in &root {
        let raw_len = e.leaf_entry_count as usize * LEAF_ENTRY_LEN;
        raw_total += raw_len as u64;
        let at = (h2.leaf_offset + e.leaf_offset) as usize;
        if e.stored_len == 0 {
            assert_eq!(raw_len, bytes[at..at + raw_len].len());
        } else {
            let back = crate::mamaps::index::decompress_leaf(
                &bytes[at..at + e.stored_len as usize],
                raw_len,
            )
            .expect("leaf frame");
            assert_eq!(back.len(), raw_len, "exactly count * 16, allocated once");
        }
    }
    assert!(header.leaf_len < raw_total, "the stored section is smaller than the raw leaves");
    // And the whole archive reads back tile-for-tile through the range-reader path.
    let a = open(bytes);
    assert_eq!(a.reader.requests.borrow().len(), 1, "open is still one request");
    for (z, x, y, seed) in &tiles {
        let tile = a.tile(*z, *x as u32, *y as u32).expect("read").expect("present");
        assert_eq!(tile, body_for(*seed), "z{z}/{x}/{y}");
    }
}

/// Phase 5: `compress_leaves: false` is the legacy layout bit for bit — no flag, v8 version
/// byte, zero stored words — and it opens on the same reader.
#[test]
fn raw_leaves_stay_byte_identical_and_still_open() {
    let tiles: Vec<(u8, u64, u64, i16)> =
        (0..4u64).flat_map(|x| (0..4u64).map(move |y| (2u8, x, y, (x * 4 + y) as i16))).collect();
    let raw_opts = Options { compress_leaves: false, ..Options::default() };
    let raw = archive(&tiles, raw_opts);
    let header = Header::parse(&raw).expect("header");
    assert!(!header.leaves_compressed(), "no flag");
    assert_eq!(raw[7], crate::mamaps::header::FORMAT_VERSION, "a v8 version byte");
    let (_, _, root) = read::open_prefix(&raw).expect("open_prefix");
    assert!(root.iter().all(|e| e.stored_len == 0), "zero stored words");
    // Legacy determinism holds: two builds are still byte-identical.
    let raw2 = archive(&tiles, Options { compress_leaves: false, ..Options::default() });
    assert_eq!(raw, raw2);
    // And compressed builds are deterministic too.
    let c1 = archive(&tiles, Options::default());
    let c2 = archive(&tiles, Options::default());
    assert_eq!(c1, c2);
    // Both open and read on the same reader.
    for bytes in [raw, c1] {
        let a = open(bytes);
        assert_eq!(a.tile(2, 3, 3).expect("read").expect("present"), body_for(15));
    }
}

include!("tests_extra_s1.rs");
