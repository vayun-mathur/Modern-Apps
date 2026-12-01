#[cfg(test)]
mod tests {
    use super::*;
    use tile_build::mamaps::archive::ArchiveView;

    fn v7_tiles() -> Vec<u8> {
        // Minimal well-formed v7 prefix the Header parser accepts: header +
        // empty dict/root/leaves/data with consistent offsets. Built through
        // the real Header serializer so field positions stay honest.
        use tile_build::mamaps::header::{Header, COMPRESSION_NONE};
        let h = Header {
            flags: 0,
            compression: COMPRESSION_NONE,
            layer_count: 12,
            min_zoom: 0,
            max_zoom: 14,
            build_id: 7,
            file_len: 128,
            dict_offset: 128,
            dict_len: 0,
            leaf_entry_capacity: 4096,
            root_offset: 128,
            root_len: 0,
            leaf_count: 1,
            leaf_offset: 128,
            leaf_len: 0,
            data_offset: 128,
            data_len: 0,
            tiles_addressed: 0,
            bodies_written: 0,
            min_lon_e7: 0,
            min_lat_e7: 0,
            max_lon_e7: 0,
            max_lat_e7: 0,
        };
        let mut out = h.serialize();
        out.resize(128, 0);
        let mut h2 = Header::parse(&out).expect("fixture parses");
        h2.file_len = out.len() as u64;
        let b = h2.serialize();
        let mut full = b;
        full.resize(128, 0);
        full
    }

    fn graph_meta(n: u64, e: u64) -> Vec<u8> {
        let mut out = Vec::new();
        out.extend_from_slice(&0x4752_414Du32.to_le_bytes());
        out.extend_from_slice(&6u32.to_le_bytes());
        out.extend_from_slice(&n.to_le_bytes());
        out.extend_from_slice(&e.to_le_bytes());
        out.extend_from_slice(&0u64.to_le_bytes());
        out.extend_from_slice(&0u64.to_le_bytes());
        out
    }

    fn transit_pack() -> Vec<u8> {
        let mut out = vec![0u8; 80 + 20 * 16];
        out[0..4].copy_from_slice(&0x5452_4958u32.to_le_bytes());
        out[4..8].copy_from_slice(&6u32.to_le_bytes());
        out[8..12].copy_from_slice(&20u32.to_le_bytes());
        out
    }

    /// A v7 pack: 27 one-byte device sections, then an 8-byte host-only RAIL_LINES at the end.
    fn transit_pack_v7() -> Vec<u8> {
        let dir_end = 80 + 28 * 16;
        let mut out = vec![0u8; dir_end];
        out[0..4].copy_from_slice(&0x5452_4958u32.to_le_bytes());
        out[4..8].copy_from_slice(&7u32.to_le_bytes());
        out[8..12].copy_from_slice(&28u32.to_le_bytes());
        let mut at = dir_end as u64;
        for i in 0..28 {
            let len: u64 = if i == 27 { 8 } else { 1 };
            let e = 80 + i * 16;
            out[e..e + 8].copy_from_slice(&at.to_le_bytes());
            out[e + 8..e + 16].copy_from_slice(&len.to_le_bytes());
            at += len;
        }
        out.extend((0..27).map(|i| i as u8 + 1));
        out.extend_from_slice(b"RAILRAIL");
        out
    }

    #[test]
    fn the_host_only_rail_lines_stay_out_of_the_archive() {
        let (dir, poi) = overlay_fixture("hostonly");
        let transit_path = dir.join("world.transit");
        let source = transit_pack_v7();
        std::fs::write(&transit_path, &source).expect("fixture transit");
        let validated = load_sidecars(&dir, &poi, Some(&transit_path)).expect("stage fixtures");
        let out = dir.join("packed.mamaps");
        pack_streaming(&dir.join("tiles.mamaps"), &validated, 0xBEEF, &out).expect("pack");
        let packed = std::fs::read(&out).expect("read packed");
        let header = Header::parse(&packed).expect("packed header");
        let view = ArchiveView::parse(&packed, &header).expect("the archive validates");
        let entry =
            view.entries.iter().find(|e| e.kind == ARCHIVE_KIND_TRANSIT).expect("a transit entry");
        let shipped = &packed[entry.offset as usize..(entry.offset + entry.len) as usize];
        let _ = std::fs::remove_dir_all(&dir);
        assert_eq!(shipped.len(), source.len() - 8, "everything but RAIL_LINES");
        assert!(!shipped.windows(4).any(|w| w == b"RAIL"));
        let (rail_entry, data) = (80 + 27 * 16, 80 + 28 * 16);
        assert_eq!(
            &shipped[..rail_entry],
            &source[..rail_entry],
            "header and device entries unchanged"
        );
        assert_eq!(
            &shipped[rail_entry..rail_entry + 8],
            &(shipped.len() as u64).to_le_bytes(),
            "at the cut"
        );
        assert_eq!(&shipped[rail_entry + 8..data], &[0u8; 8], "and empty");
        assert_eq!(
            &shipped[data..],
            &source[data..source.len() - 8],
            "device sections byte-identical"
        );
    }

    #[test]
    fn pack_round_trips_and_rewrites_only_file_len_and_build_id() {
        // Through files, like production: tiles + sidecar payloads on disk, packed by
        // streaming, read back whole only for the assertions.
        let dir = std::env::temp_dir().join(format!(
            "mamaps_pack_{}_{}_roundtrip",
            std::process::id(),
            std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .expect("clock")
                .as_nanos(),
        ));
        std::fs::create_dir_all(&dir).expect("fixture dir");
        let tiles_path = dir.join("tiles.mamaps");
        std::fs::write(&tiles_path, v7_tiles()).expect("fixture tiles");
        // A 4-node, 2-edge graph with a valid edges layout: meta + nodes + edges +
        // intermediate (trailer G=1 <= E=2). The edges length must satisfy
        // `validate_sidecars`'s layout: rec(14) + pad(2) + escape_blocks(2)*4 + escapes(0)
        // + pad + rank(16) + present(1) + named(0)*4 = 41.
        std::fs::write(dir.join("metadata.bin"), graph_meta(4, 2)).expect("fixture meta");
        std::fs::write(dir.join("nodes.bin"), vec![0u8; 5 * 12]).expect("fixture nodes");
        std::fs::write(dir.join("edges.bin"), vec![0u8; 41]).expect("fixture edges");
        let mut inter = vec![0u8; 8];
        inter.extend_from_slice(&1u64.to_le_bytes());
        std::fs::write(dir.join("intermediate.bin"), inter).expect("fixture intermediate");
        let poi = dir.join("poi");
        std::fs::create_dir_all(&poi).expect("fixture poi");
        // POI index/names: one 14-byte index record + a non-empty names pool (empty files
        // stage as zero-length sidecars, which the pack rightly refuses).
        std::fs::write(poi.join("poi_index.bin"), vec![0u8; 14]).expect("fixture poi index");
        std::fs::write(poi.join("poi_names.bin"), vec![0u8; 8]).expect("fixture poi names");
        let transit_path = dir.join("feed.transit");
        std::fs::write(&transit_path, transit_pack()).expect("fixture transit");
        let before = Header::parse(&v7_tiles()).expect("fixture header");
        let validated = load_sidecars(&dir, &poi, Some(&transit_path)).expect("stage fixtures");
        assert_eq!(
            validated.staged.len(),
            7,
            "meta+nodes+edges+intermediate+poi-index+poi-names+transit"
        );
        let mut osm_id = [0u8; 8];
        osm_id.copy_from_slice(&v7_tiles()[16..24]);
        let id = derive_build_id(
            &osm_id,
            &validated.poi_attrs_digest().unwrap(),
            &validated.transit_prefix,
        );
        let out = dir.join("packed.mamaps");
        let final_len = pack_streaming(&tiles_path, &validated, 0xBEEF, &out).expect("pack");
        let packed = std::fs::read(&out).expect("read packed");
        assert_eq!(final_len, packed.len() as u64);
        let after = Header::parse(&packed).expect("packed header");
        assert_eq!(after.file_len as usize, packed.len(), "file_len covers the sidecar");
        assert_eq!(after.build_id, 0xBEEF, "build_id replaced");
        assert_eq!(after.dict_offset, before.dict_offset, "tile prefix untouched");
        assert_eq!(after.data_offset, before.data_offset, "tile prefix untouched");
        assert_eq!(after.data_len, before.data_len, "tile prefix untouched");
        assert_eq!(&packed[..128], &after.serialize()[..], "header bytes are the rewrite");
        let view = ArchiveView::parse(&packed, &after).expect("footer validates");
        assert_eq!(view.entries.len(), validated.staged.len());
        assert_eq!(view.footer.build_id, 0xBEEF, "footer binds the header id");
        let _ = std::fs::remove_dir_all(&dir);
        let _ = id;
    }
    /// The round-trip fixture's 4-node, 2-edge graph dir plus POI dir.
    fn overlay_fixture(tag: &str) -> (PathBuf, PathBuf) {
        let dir = std::env::temp_dir().join(format!("mamaps_pack_{}_{tag}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(dir.join("poi")).expect("fixture dir");
        std::fs::write(dir.join("tiles.mamaps"), v7_tiles()).expect("fixture tiles");
        std::fs::write(dir.join("metadata.bin"), graph_meta(4, 2)).expect("fixture meta");
        std::fs::write(dir.join("nodes.bin"), vec![0u8; 5 * 12]).expect("fixture nodes");
        std::fs::write(dir.join("edges.bin"), vec![0u8; 41]).expect("fixture edges");
        let mut inter = vec![0u8; 8];
        inter.extend_from_slice(&1u64.to_le_bytes());
        std::fs::write(dir.join("intermediate.bin"), inter).expect("fixture intermediate");
        std::fs::write(dir.join("poi").join("poi_index.bin"), vec![0u8; 14])
            .expect("fixture poi index");
        std::fs::write(dir.join("poi").join("poi_names.bin"), vec![0u8; 8])
            .expect("fixture poi names");
        let poi = dir.join("poi");
        (dir, poi)
    }
    fn overlay_head(nodes: u64, edges: u64) -> Vec<u8> {
        let mut out = Vec::new();
        out.extend_from_slice(&0x4C56_4F4Du32.to_le_bytes());
        out.extend_from_slice(&1u32.to_le_bytes());
        for v in [nodes, edges, 0, 0, 0, 0] {
            out.extend_from_slice(&v.to_le_bytes());
        }
        out
    }
    /// The inline digest is SHA-256 of the archive as it lands on disk -- transit head,
    /// padding, directory, footer and the rewritten header included -- at any pool size,
    /// and the sidecar file is `sha256sum`'s own line.
    #[test]
    fn the_inline_sha256_is_the_digest_of_the_written_archive() {
        use sha2::{Digest as _, Sha256};
        let (dir, poi) = overlay_fixture("inline_sha");
        std::fs::write(dir.join("overlay.bin"), overlay_head(4, 2)).expect("fixture overlay");
        let region = region_payload(7);
        std::fs::write(poi.join("poi_region.bin"), &region).expect("fixture region");
        let transit_path = dir.join("world.transit");
        std::fs::write(&transit_path, transit_pack_v7()).expect("fixture transit");
        let validated = load_sidecars(&dir, &poi, Some(&transit_path)).expect("stage fixtures");
        let out = dir.join("packed.mamaps");
        let mut seen = Vec::new();
        for threads in [1usize, 3, 8] {
            tile_build::par::set_threads(threads);
            let (len, id, digest) = pack_streaming_with(
                &dir.join("tiles.mamaps"),
                &validated,
                || Ok(0xBEEF),
                &out,
                true,
            )
            .expect("pack");
            let packed = std::fs::read(&out).expect("read packed");
            assert_eq!(len, packed.len() as u64);
            assert_eq!(id, 0xBEEF);
            let want: [u8; 32] = Sha256::digest(&packed).into();
            assert_eq!(digest, Some(want), "threads {threads}");
            seen.push(want);
        }
        // (`par::clear_threads` is test-only inside the lib; leaving the cap at 8 changes
        // nothing another test here asserts.)
        assert!(seen.windows(2).all(|w| w[0] == w[1]), "same archive at every pool size");
        let sha = dir.join("packed.mamaps.sha256");
        write_sha256_file(&sha, &out, &seen[0]).expect("sha file");
        let line = std::fs::read_to_string(&sha).expect("read sha file");
        let hex: String = seen[0].iter().map(|b| format!("{b:02x}")).collect();
        assert_eq!(line, format!("{hex}  packed.mamaps\n"));
        let (_, _, none) =
            pack_streaming_with(&dir.join("tiles.mamaps"), &validated, || Ok(0xBEEF), &out, false)
                .expect("pack without hash");
        assert!(none.is_none());
        let _ = std::fs::remove_dir_all(&dir);
    }
    #[test]
    fn an_overlay_is_packed_as_the_last_section() {
        let (dir, poi) = overlay_fixture("overlay");
        let overlay = overlay_head(4, 2);
        std::fs::write(dir.join("overlay.bin"), &overlay).expect("fixture overlay");
        let validated = load_sidecars(&dir, &poi, None).expect("stage fixtures");
        assert_eq!(validated.staged.last().map(|s| s.kind), Some(ARCHIVE_KIND_GRAPH_OVERLAY));
        let out = dir.join("packed.mamaps");
        pack_streaming(&dir.join("tiles.mamaps"), &validated, 0xBEEF, &out).expect("pack");
        let packed = std::fs::read(&out).expect("read packed");
        let header = Header::parse(&packed).expect("packed header");
        let view = ArchiveView::parse(&packed, &header).expect("packed archive opens");
        assert_eq!(view.section(&packed, ARCHIVE_KIND_GRAPH_OVERLAY), Some(&overlay[..]));
        let _ = std::fs::remove_dir_all(&dir);
    }
    fn region_payload(tagged: u64) -> Vec<u8> {
        // `poi_region.bin`: PRG1 + version + one u64 tagged id per index ordinal.
        // The round-trip fixture's POI dir stages one index record.
        let mut out = Vec::new();
        out.extend_from_slice(b"PRG1");
        out.extend_from_slice(&1u32.to_le_bytes());
        out.extend_from_slice(&1u32.to_le_bytes());
        out.extend_from_slice(&tagged.to_le_bytes());
        out
    }
    #[test]
    fn a_region_sidecar_packs_after_the_overlay() {
        let (dir, poi) = overlay_fixture("region");
        let region = region_payload((300u64 << 2) | 3);
        std::fs::write(poi.join("poi_region.bin"), &region).expect("fixture region");
        let validated = load_sidecars(&dir, &poi, None).expect("stage fixtures");
        assert_eq!(validated.staged.last().map(|s| s.kind), Some(ARCHIVE_KIND_POI_REGION));
        let out = dir.join("packed.mamaps");
        pack_streaming(&dir.join("tiles.mamaps"), &validated, 0xBEEF, &out).expect("pack");
        let packed = std::fs::read(&out).expect("read packed");
        let header = Header::parse(&packed).expect("packed header");
        // `ArchiveView::parse` requires ascending kinds, so this open also proves
        // kind 15 stages after the overlay's 14.
        let view = ArchiveView::parse(&packed, &header).expect("packed archive opens");
        assert_eq!(view.section(&packed, ARCHIVE_KIND_POI_REGION), Some(&region[..]));
        let _ = std::fs::remove_dir_all(&dir);
    }
    #[test]
    fn a_block_compressed_region_packs_validates_and_decodes_back() {
        let (dir, poi) = overlay_fixture("region-zsec");
        let region = region_payload((300u64 << 2) | 3);
        std::fs::write(poi.join("poi_region.bin"), &region).expect("fixture region");
        let mut validated = load_sidecars(&dir, &poi, None).expect("stage fixtures");
        let out = dir.join("packed.mamaps");
        let temps =
            block_compress_poi(&mut validated, &[ARCHIVE_KIND_POI_REGION], &out).expect("compress");
        assert_eq!(temps.len(), 1);
        pack_streaming(&dir.join("tiles.mamaps"), &validated, 0xBEEF, &out).expect("pack");
        let packed = std::fs::read(&out).expect("read packed");
        let header = Header::parse(&packed).expect("packed header");
        // The view validates the compressed section through its first decoded block.
        let view = ArchiveView::parse(&packed, &header).expect("packed archive opens");
        let sec = view.section(&packed, ARCHIVE_KIND_POI_REGION).expect("region section");
        let z = tilecodec::zsec::ZSec::parse(sec).expect("a ZSEC section");
        assert_eq!(z.codec(), tilecodec::zsec::ZSEC_CODEC_DEFLATE);
        let back: Vec<u8> = (0..z.block_count()).flat_map(|b| z.block(b).expect("block")).collect();
        assert_eq!(back, region);
        let _ = std::fs::remove_dir_all(&dir);
    }
    /// `poi_admin.bin`: PAD1 + version + one 32-byte entry + a 6-byte name pool.
    fn admin_payload() -> Vec<u8> {
        let mut out = Vec::new();
        out.extend_from_slice(b"PAD1");
        out.extend_from_slice(&1u32.to_le_bytes());
        out.extend_from_slice(&1u32.to_le_bytes());
        out.extend_from_slice(&6u32.to_le_bytes());
        out.extend_from_slice(&((300u64 << 2) | 3).to_le_bytes());
        out.extend_from_slice(&0u64.to_le_bytes());
        out.extend_from_slice(&0u32.to_le_bytes());
        out.extend_from_slice(&u32::MAX.to_le_bytes());
        out.push(8);
        out.extend_from_slice(&[0u8; 7]);
        out.extend_from_slice(b"Paris\0");
        out
    }
    #[test]
    fn an_admin_sidecar_packs_after_the_region_and_moves_the_build_id() {
        let (dir, poi) = overlay_fixture("admin");
        std::fs::write(poi.join("poi_region.bin"), region_payload((300u64 << 2) | 3))
            .expect("fixture region");
        let before = load_sidecars(&dir, &poi, None)
            .expect("stage without admin")
            .poi_attrs_digest()
            .unwrap();
        let admin = admin_payload();
        std::fs::write(poi.join("poi_admin.bin"), &admin).expect("fixture admin");
        let validated = load_sidecars(&dir, &poi, None).expect("stage fixtures");
        assert_eq!(validated.staged.last().map(|s| s.kind), Some(ARCHIVE_KIND_POI_ADMIN));
        let after = validated.poi_attrs_digest().unwrap();
        assert_ne!(before, after, "adding the hierarchy moves the build-id digest");
        assert!(before.is_empty(), "no attrs, no admin: the digest every old archive had");
        let out = dir.join("packed.mamaps");
        pack_streaming(&dir.join("tiles.mamaps"), &validated, 0xBEEF, &out).expect("pack");
        let packed = std::fs::read(&out).expect("read packed");
        let header = Header::parse(&packed).expect("packed header");
        // Ascending kinds again: 16 after the region's 15.
        let view = ArchiveView::parse(&packed, &header).expect("packed archive opens");
        assert_eq!(view.section(&packed, ARCHIVE_KIND_POI_ADMIN), Some(&admin[..]));
        let _ = std::fs::remove_dir_all(&dir);
    }
    #[test]
    fn a_truncated_admin_sidecar_fails_the_pack() {
        let (dir, poi) = overlay_fixture("admin_short");
        let admin = admin_payload();
        std::fs::write(poi.join("poi_admin.bin"), &admin[..admin.len() - 1])
            .expect("fixture admin");
        let err = load_sidecars(&dir, &poi, None).expect_err("a short admin table");
        assert!(err.contains("poi_admin.bin"), "{err}");
        let _ = std::fs::remove_dir_all(&dir);
    }
    #[test]
    fn a_stale_overlay_fails_the_pack() {
        let (dir, poi) = overlay_fixture("stale_overlay");
        std::fs::write(dir.join("overlay.bin"), overlay_head(5, 2)).expect("fixture overlay");
        let err = load_sidecars(&dir, &poi, None).expect_err("an overlay for another graph");
        assert!(err.contains("rerun road_overlay"), "{err}");
        let _ = std::fs::remove_dir_all(&dir);
    }
    #[test]
    fn pack_fails_closed_on_bad_magic() {
        let dir = std::env::temp_dir().join(format!(
            "mamaps_pack_{}_{}_badmagic",
            std::process::id(),
            std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .expect("clock")
                .as_nanos(),
        ));
        std::fs::create_dir_all(&dir).expect("fixture dir");
        let mut bad_meta = graph_meta(4, 2);
        bad_meta[0] = b'X';
        std::fs::write(dir.join("metadata.bin"), bad_meta).expect("fixture meta");
        std::fs::write(dir.join("nodes.bin"), vec![0u8; 5 * 12]).expect("fixture nodes");
        std::fs::write(dir.join("edges.bin"), vec![0u8; 41]).expect("fixture edges");
        let mut inter = vec![0u8; 8];
        inter.extend_from_slice(&1u64.to_le_bytes());
        std::fs::write(dir.join("intermediate.bin"), inter).expect("fixture intermediate");
        let poi = dir.join("poi");
        std::fs::create_dir_all(&poi).expect("fixture poi");
        std::fs::write(poi.join("poi_index.bin"), vec![0u8; 14]).expect("fixture poi index");
        std::fs::write(poi.join("poi_names.bin"), vec![0u8; 8]).expect("fixture poi names");
        let err = load_sidecars(&dir, &poi, None).expect_err("bad MARG magic refuses");
        assert!(err.contains("MARG"), "{err}");
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn pack_fails_closed_on_count_mismatch() {
        let dir = std::env::temp_dir().join(format!(
            "mamaps_pack_{}_{}_countmismatch",
            std::process::id(),
            std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .expect("clock")
                .as_nanos(),
        ));
        std::fs::create_dir_all(&dir).expect("fixture dir");
        std::fs::write(dir.join("metadata.bin"), graph_meta(4, 2)).expect("fixture meta");
        // Meta says 4 nodes (5 records = 60 bytes); stage 12 bytes instead.
        std::fs::write(dir.join("nodes.bin"), vec![0u8; 12]).expect("fixture nodes");
        std::fs::write(dir.join("edges.bin"), vec![0u8; 41]).expect("fixture edges");
        let mut inter = vec![0u8; 8];
        inter.extend_from_slice(&1u64.to_le_bytes());
        std::fs::write(dir.join("intermediate.bin"), inter).expect("fixture intermediate");
        let poi = dir.join("poi");
        std::fs::create_dir_all(&poi).expect("fixture poi");
        std::fs::write(poi.join("poi_index.bin"), vec![0u8; 14]).expect("fixture poi index");
        std::fs::write(poi.join("poi_names.bin"), vec![0u8; 8]).expect("fixture poi names");
        let err = load_sidecars(&dir, &poi, None).expect_err("nodes length mismatch refuses");
        assert!(err.contains("nodes.bin"), "{err}");
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn derive_build_id_moves_with_transit() {
        let tiles = v7_tiles();
        let mut osm_id = [0u8; 8];
        osm_id.copy_from_slice(&tiles[16..24]);
        let base = derive_build_id(&osm_id, &[], &[]);
        let with_transit =
            derive_build_id(&osm_id, &[], &transit_pack()[..1024.min(transit_pack().len())]);
        assert_ne!(base, with_transit, "adding a transit pack moves the derived id");
    }

    #[test]
    fn derive_build_id_moves_with_poi_attributes() {
        let tiles = v7_tiles();
        let mut osm_id = [0u8; 8];
        osm_id.copy_from_slice(&tiles[16..24]);
        let without = derive_build_id(&osm_id, &[], &[]);
        let a = derive_build_id(&osm_id, &1u64.to_le_bytes(), &[]);
        let b = derive_build_id(&osm_id, &2u64.to_le_bytes(), &[]);
        assert_ne!(without, a, "gaining an attrs sidecar moves the id");
        assert_ne!(a, b, "changed attributes (e.g. new review data) move the id");
        assert_eq!(a, derive_build_id(&osm_id, &1u64.to_le_bytes(), &[]), "stable");
    }

    #[test]
    fn the_attrs_digest_is_read_from_the_staged_file() {
        let (dir, poi) = overlay_fixture("attrs_digest");
        assert!(load_sidecars(&dir, &poi, None)
            .expect("no attrs")
            .poi_attrs_digest()
            .unwrap()
            .is_empty());
        let mut attrs = Vec::new();
        attrs.extend_from_slice(b"MAPA");
        attrs.extend_from_slice(&[1, 0, 0, 0]);
        attrs.extend_from_slice(&1u32.to_le_bytes());
        attrs.extend_from_slice(&u32::MAX.to_le_bytes());
        std::fs::write(poi.join("poi_attrs.bin"), &attrs).expect("fixture attrs");
        let digest =
            load_sidecars(&dir, &poi, None).expect("with attrs").poi_attrs_digest().unwrap();
        assert_eq!(digest, fnv64_file(&poi.join("poi_attrs.bin")).unwrap().to_vec());
        assert_eq!(digest.len(), 8);
        let _ = std::fs::remove_dir_all(&dir);
    }
}
